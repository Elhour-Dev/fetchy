package app.fetchly.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FitTest {
    @Test fun planFitsTheLimit() {
        for ((limit, secs, height) in listOf(Triple(10, 20.0, 1080), Triple(10, 60.0, 480), Triple(10, 120.0, 360), Triple(16, 60.0, 720), Triple(10, 500.0, 240))) {
            val p = Fit.plan(limit, secs)!!
            assertEquals(height, p.height)
            assertTrue((p.video + p.audio) * secs / 8 <= limit * 1000)
        }
    }

    @Test fun tooLongIsRefused() = assertNull(Fit.plan(10, 3600.0))

    @Test fun lengthIsReadFromFfmpeg() {
        assertEquals(3723.5, Fit.seconds("  Duration: 01:02:03.50, start: 0.000000, bitrate: 1 kb/s"), 0.001)
        assertEquals(0.0, Fit.seconds("no such file"), 0.0)
    }

    @Test fun linksAreFoundOnceAndTrimmed() {
        val text = "Look: https://a.com/1, (https://b.com/2) and\nhttps://a.com/1\nhttps://c.com/watch?v=x&t=1."
        assertEquals(listOf("https://a.com/1", "https://b.com/2", "https://c.com/watch?v=x&t=1"), Links.all(text))
        assertEquals(emptyList<String>(), Links.all("nothing here"))
    }
}
