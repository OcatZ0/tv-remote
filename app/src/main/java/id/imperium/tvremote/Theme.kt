package id.imperium.tvremote

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.googlefonts.Font
import androidx.compose.ui.text.googlefonts.GoogleFont

val Background = Color(0xFF0D1016)
val Surface = Color(0xFF171C25)
val SurfaceHigh = Color(0xFF222936)
// The projector lamp in a dark room. White on this amber is hard to read, so content on it uses OnAccent.
val Accent = Color(0xFFF5B94A)
val OnAccent = Color(0xFF241703)
val TextDim = Color(0xFF8E97A8)
val Good = Color(0xFF4ADE80)
val Danger = Color(0xFFFF6B5E)

private val provider = GoogleFont.Provider(
    providerAuthority = "com.google.android.gms.fonts",
    providerPackage = "com.google.android.gms",
    certificates = R.array.com_google_android_gms_fonts_certs,
)

// Fetched once by Play services and cached by the system; the system font shows until then, or forever without Play services.
private val Jakarta = FontFamily(
    listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold)
        .map { Font(googleFont = GoogleFont("Plus Jakarta Sans"), fontProvider = provider, weight = it) },
)

private fun TextStyle.jakarta() = copy(fontFamily = Jakarta)

private val AppTypography = Typography().run {
    Typography(
        displayLarge.jakarta(), displayMedium.jakarta(), displaySmall.jakarta(),
        headlineLarge.jakarta(), headlineMedium.jakarta(), headlineSmall.jakarta(),
        titleLarge.jakarta(), titleMedium.jakarta(), titleSmall.jakarta(),
        bodyLarge.jakarta(), bodyMedium.jakarta(), bodySmall.jakarta(),
        labelLarge.jakarta(), labelMedium.jakarta(), labelSmall.jakarta(),
    )
}

@Composable
fun RemoteTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = darkColorScheme(
        primary = Accent,
        onPrimary = OnAccent,
        background = Background,
        surface = Surface,
        surfaceContainer = Surface,
        surfaceContainerHigh = SurfaceHigh,
        secondaryContainer = SurfaceHigh,
        onSurface = Color.White,
        onSurfaceVariant = TextDim,
        outline = Color(0xFF3A4252),
    ),
    typography = AppTypography,
    content = content,
)
