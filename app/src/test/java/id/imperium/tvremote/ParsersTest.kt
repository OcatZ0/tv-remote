package id.imperium.tvremote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ParsersTest {
    @Test
    fun isNewerComparesNumbersNotText() {
        assertTrue(isNewer("0.10", "0.9"))
        assertTrue(isNewer("1.0", "0.9.9"))
        assertFalse(isNewer("0.6", "0.6"))
        assertFalse(isNewer("0.5", "0.6"))
    }

    @Test
    fun isIPv4AcceptsOnlyFourOctets() {
        assertTrue(isIPv4("192.168.1.250"))
        assertTrue(isIPv4("0.0.0.0"))
        assertFalse(isIPv4("256.1.1.1"))
        assertFalse(isIPv4("192.168.1"))
        assertFalse(isIPv4("192.168.1.1.1"))
        assertFalse(isIPv4("a.b.c.d"))
        assertFalse(isIPv4("1..1.1"))
    }

    @Test
    fun parseNowPlayingPrefersThePlayingSession() {
        val out = """
            package=com.other
              state=PlaybackState {state=2, position=0}
              metadata: size=1, description=Paused song, Someone, null
            package=org.smarttube.stable
              state=PlaybackState {state=3, position=10}
              metadata: size=3, description=Never Gonna Give You Up, Rick Astley, null
        """.trimIndent()
        assertEquals(NowPlaying("Never Gonna Give You Up", "Rick Astley", true), parseNowPlaying(out))
    }

    @Test
    fun parseNowPlayingIgnoresEmptySessions() {
        assertNull(parseNowPlaying("package=x\n  state=PlaybackState {state=3}\n  metadata: size=0, description=null"))
    }

    @Test
    fun parseTopDividesByCoresAndDropsIdle() {
        val out = "first sample\n 50.0 10M a\n 400.0 300M com.foo\n  0.0 1M idle\n 8.0 2M bar"
        val stats = parseTop(out, 4)
        assertEquals(listOf("a", "com.foo", "bar"), stats.map { it.name })
        assertEquals(100.0, stats[1].cpuPercent, 0.0)
    }
}
