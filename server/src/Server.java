import android.content.ComponentName;
import android.content.Context;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.net.LocalServerSocket;
import android.net.LocalSocket;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Base64;
import android.view.InputDevice;
import android.view.InputEvent;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

// Runs as shell via app_process and stays alive until reboot, so the phone never pays JVM startup per key.
// Protocol, big-endian: server sends 1 hello byte (its VERSION), then each message gets a 1 byte ack:
//   [0 or 1 = KeyEvent action][keycode i32][repeat i32]  injects one key
//   [2][length i32][utf-8 bytes]                          types text (chars without a key mapping are skipped)
//   [3][value i32]                                        sets picture brightness 0-100
//   [4]                                                   reads picture brightness: the ack byte is the value (255 = unavailable)
//   [5][buttons u8][dx i8][dy i8][wheel i8]              one virtual mouse report: the ack byte is 1, or 0 if /dev/uhid failed
// "icons <component>..." mode is a one-shot run that prints "component<TAB>label<TAB>base64 png" per line and exits.
public final class Server {
    private static final int VERSION = 7;
    private static final int TEXT = 2;
    private static final int BRIGHTNESS = 3;
    private static final int GET_BRIGHTNESS = 4;
    private static final int MOUSE = 5;
    private static final int UHID_CREATE2 = 11;
    private static final int UHID_INPUT2 = 12;
    private static final int BUS_USB = 3;
    // 3 buttons, relative X, Y and wheel as signed bytes; no report ID, so a report is exactly the 4 bytes the client sends.
    private static final byte[] MOUSE_DESCRIPTOR = {
        0x05, 0x01, 0x09, 0x02, (byte) 0xA1, 0x01, 0x09, 0x01, (byte) 0xA1, 0x00,
        0x05, 0x09, 0x19, 0x01, 0x29, 0x03, 0x15, 0x00, 0x25, 0x01, (byte) 0x95, 0x03, 0x75, 0x01, (byte) 0x81, 0x02,
        (byte) 0x95, 0x01, 0x75, 0x05, (byte) 0x81, 0x03,
        0x05, 0x01, 0x09, 0x30, 0x09, 0x31, 0x09, 0x38, 0x15, (byte) 0x81, 0x25, 0x7F, 0x75, 0x08, (byte) 0x95, 0x03, (byte) 0x81, 0x06,
        (byte) 0xC0, (byte) 0xC0,
    };
    // The kernel removes the virtual mouse when this closes, so it stays open for the server's lifetime.
    private static FileOutputStream uhid;
    private static Object inputManager;
    private static Method inject;

    private static final int ICON_SIZE = 128;

    public static void main(String[] args) throws Exception {
        if (args.length > 0 && args[0].equals("icons")) {
            dumpIcons(Arrays.copyOfRange(args, 1, args.length));
            System.exit(0);
        }
        Class<?> managerClass;
        try {
            // Android 14 moved injection here; InputManager.getInstance() there needs a Context and throws.
            managerClass = Class.forName("android.hardware.input.InputManagerGlobal");
        } catch (ClassNotFoundException e) {
            managerClass = Class.forName("android.hardware.input.InputManager");
        }
        inputManager = managerClass.getMethod("getInstance").invoke(null);
        inject = inputManager.getClass().getMethod("injectInputEvent", InputEvent.class, int.class);
        // The Hisilicon picture API takes seconds to load the first time; warm it up so a brightness read never stalls key presses.
        new Thread(() -> {
            try {
                brightness(-1);
            } catch (Throwable ignored) {
            }
        }).start();
        LocalServerSocket server = new LocalServerSocket("tvremote");
        System.out.println("tvremote ready");
        while (true) {
            LocalSocket client = server.accept();
            new Thread(() -> serve(client)).start();
        }
    }

    private static void serve(LocalSocket client) {
        try (LocalSocket s = client) {
            // only adbd (shell, or root on rooted builds) may drive input; other apps on the projector could reach this socket too
            int uid = s.getPeerCredentials().getUid();
            if (uid != 2000 && uid != 0) return;
            DataInputStream in = new DataInputStream(s.getInputStream());
            OutputStream out = s.getOutputStream();
            out.write(VERSION); // hello: adbd accepts a localabstract open even with no listener, so the client waits for this byte
            out.flush();
            long downTime = 0;
            while (true) {
                int action = in.read();
                if (action < 0) return;
                if (action == TEXT) {
                    byte[] text = new byte[in.readInt()];
                    in.readFully(text);
                    injectText(new String(text, StandardCharsets.UTF_8));
                    out.write(1);
                    out.flush();
                    continue;
                }
                if (action == BRIGHTNESS) {
                    int value = in.readInt();
                    try {
                        brightness(value);
                    } catch (Throwable e) { // keep the remote connection alive on devices without the Hisilicon API
                        System.err.println("brightness failed: " + e);
                    }
                    out.write(1);
                    out.flush();
                    continue;
                }
                if (action == GET_BRIGHTNESS) {
                    int value = 255;
                    try {
                        value = brightness(-1);
                    } catch (Throwable e) {
                        System.err.println("brightness failed: " + e);
                    }
                    out.write(value);
                    out.flush();
                    continue;
                }
                if (action == MOUSE) {
                    byte[] report = new byte[4];
                    in.readFully(report);
                    int ok = 1;
                    try {
                        mouse(report);
                    } catch (IOException e) {
                        System.err.println("mouse failed: " + e);
                        ok = 0;
                    }
                    out.write(ok);
                    out.flush();
                    continue;
                }
                int keyCode = in.readInt();
                int repeat = in.readInt();
                long now = SystemClock.uptimeMillis();
                if (action == KeyEvent.ACTION_DOWN && repeat == 0) downTime = now;
                KeyEvent event = new KeyEvent(downTime, now, action, keyCode, repeat, 0,
                        KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD);
                inject.invoke(inputManager, event, 0);
                out.write(1);
                out.flush();
            }
        } catch (Exception e) {
            System.err.println("client gone: " + e);
        }
    }

    // A real HID mouse, unlike injected MotionEvents, makes Android draw its pointer. Shell is in the uhid group.
    private static synchronized void mouse(byte[] report) throws IOException {
        if (uhid == null) {
            FileOutputStream f = new FileOutputStream("/dev/uhid");
            // struct uhid_event { u32 type; struct uhid_create2_req { name[128], phys[64], uniq[64], u16 rd_size, u16 bus,
            // u32 vendor, product, version, country, rd_data[] } }, packed little-endian; the kernel zero-fills the rest.
            ByteBuffer create = ByteBuffer.allocate(280 + MOUSE_DESCRIPTOR.length).order(ByteOrder.LITTLE_ENDIAN);
            create.putInt(UHID_CREATE2).put("TV Remote Mouse".getBytes(StandardCharsets.US_ASCII));
            create.position(260);
            create.putShort((short) MOUSE_DESCRIPTOR.length).putShort((short) BUS_USB)
                    .putInt(0x1209).putInt(0x0001).putInt(1).putInt(0).put(MOUSE_DESCRIPTOR);
            f.write(create.array());
            uhid = f;
        }
        ByteBuffer input = ByteBuffer.allocate(6 + report.length).order(ByteOrder.LITTLE_ENDIAN);
        input.putInt(UHID_INPUT2).putShort((short) report.length).put(report);
        uhid.write(input.array());
    }

    private static void injectText(String text) throws Exception {
        KeyCharacterMap map = KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD);
        for (char c : text.toCharArray()) {
            KeyEvent[] events = map.getEvents(new char[] {c});
            if (events == null) continue;
            for (KeyEvent e : events) {
                KeyEvent event = KeyEvent.changeTimeRepeat(e, SystemClock.uptimeMillis(), 0);
                event.setSource(InputDevice.SOURCE_KEYBOARD);
                inject.invoke(inputManager, event, 0);
            }
        }
    }

    private static void dumpIcons(String[] components) throws Exception {
        Looper.prepareMainLooper();
        Class<?> activityThread = Class.forName("android.app.ActivityThread");
        Object thread = activityThread.getMethod("systemMain").invoke(null);
        Context context = (Context) activityThread.getMethod("getSystemContext").invoke(thread);
        PackageManager pm = context.getPackageManager();
        for (String component : components) {
            try {
                ActivityInfo info = pm.getActivityInfo(ComponentName.unflattenFromString(component), 0);
                String label = info.loadLabel(pm).toString().replaceAll("\\s+", " ").trim();
                Drawable icon = info.loadIcon(pm);
                Bitmap bitmap = Bitmap.createBitmap(ICON_SIZE, ICON_SIZE, Bitmap.Config.ARGB_8888);
                icon.setBounds(0, 0, ICON_SIZE, ICON_SIZE);
                icon.draw(new Canvas(bitmap));
                ByteArrayOutputStream png = new ByteArrayOutputStream();
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, png);
                System.out.println(component + "\t" + label + "\t" +Base64.encodeToString(png.toByteArray(), Base64.NO_WRAP));
            } catch (Exception e) {
                System.err.println(component + ": " + e);
            }
        }
    }

    // Picture brightness is the projector lamp level, unlike Android screen_brightness which this device ignores.
    // HitvShare.jar must be on BOOTCLASSPATH, not CLASSPATH: its JNI library only links from the platform namespace.
    // Returns the value after the optional set.
    private static int brightness(int value) throws Exception {
        Object manager = Class.forName("com.hisilicon.android.tvapi.HitvManager").getMethod("getInstance").invoke(null);
        Object picture = manager.getClass().getMethod("getPicture").invoke(manager);
        if (value >= 0) picture.getClass().getMethod("setBrightness", int.class).invoke(picture, value);
        return (Integer) picture.getClass().getMethod("getBrightness").invoke(picture);
    }
}
