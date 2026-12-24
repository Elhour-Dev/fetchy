package app.fetchly.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SecondWayTest {
    private val packed = """{"playbackMp4s":{"duration":12,"permutations":[
        {"source":{"url":"https://packaged-media.redd.it/a.mp4?m=1&v=2","bitrateBps":500000,"dimensions":{"height":480,"width":270}}},
        {"source":{"url":"file:///etc/passwd"}}]}}""".replace("&", "&amp;").replace("\"", "&quot;")
    private val player = "<shreddit-player poster=\"p\" src=\"https://v.redd.it/x/HLSPlaylist.m3u8?a=1&amp;b=2\""

    @Test fun redditFilesAndTitle() {
        val i = SecondWay.redditInfo("<h1 class=\"x\">\n A &amp; <b>B</b> </h1>$player packaged-media-json=\"$packed\">", "id1", "videos", "L")!!
        assertEquals("A & B", i.getString("title"))
        assertEquals("r/videos", i.getString("uploader"))
        assertEquals(1, i.getJSONArray("formats").length())   // only https files
        val f = i.getJSONArray("formats").getJSONObject(0)
        assertEquals("https://packaged-media.redd.it/a.mp4?m=1&v=2", f.getString("url"))
        assertEquals(480, f.getInt("height"))
        assertEquals(12.0, i.getDouble("duration"), 0.0)
    }

    @Test fun redditStreamWhenThereAreNoFiles() {
        val f = SecondWay.redditInfo("$player>", "id1", "videos", "L")!!.getJSONArray("formats").getJSONObject(0)
        assertEquals("https://v.redd.it/x/HLSPlaylist.m3u8?a=1&b=2", f.getString("url"))
        assertEquals("m3u8", f.getString("protocol"))
    }

    @Test fun redditPostWithoutVideo() = assertNull(SecondWay.redditInfo("<h1>Just text</h1>", "id1", "videos", "L"))

    @Test fun rumbleFiles() {
        val i = SecondWay.rumbleInfo("""{"title":"Dog &amp; snow","duration":103,"i":"https://x/t.jpg","author":{"name":"Me"},
            "ua":{"mp4":{"360":{"url":"https://c/a.mp4","meta":{"bitrate":600,"size":1000,"w":640,"h":360}}}}}""", "vb0ofn", "L")!!
        assertEquals("Dog & snow", i.getString("title"))
        assertEquals(360, i.getJSONArray("formats").getJSONObject(0).getInt("height"))
        assertEquals(1000, i.getJSONArray("formats").getJSONObject(0).getInt("filesize"))
    }

    @Test fun rumbleRefused() = assertNull(SecondWay.rumbleInfo("<html>Checking your browser</html>", "v1", "L"))

    @Test fun rumbleEmbedId() {
        assertEquals("vb0ofn", SecondWay.rumbleId("src=https://rumble.com/embed/vb0ofn/?pub=4"))
        assertNull(SecondWay.rumbleId("https://rumble.com/vdmum1-moose.html"))
    }

    @Test fun vimeoPublicPlayer() {
        assertEquals("https://player.vimeo.com/video/76979871", Links.vimeoPlayer("https://vimeo.com/76979871"))
        assertEquals("https://player.vimeo.com/video/76979871?h=abcdef1234", Links.vimeoPlayer("https://vimeo.com/76979871/abcdef1234?x=1"))
        assertEquals("https://player.vimeo.com/video/76979871?h=0123456789", Links.vimeoPlayer("https://vimeo.com/76979871/0123456789"))
        assertEquals("https://player.vimeo.com/video/76979871?h=abcdef1234", Links.vimeoPlayer("https://vimeo.com/76979871?h=abcdef1234"))
        for (path in listOf("channels/staffpicks", "showcase/7654321", "album/7654321", "event/1234567", "groups/1234567"))
            assertNull(path, Links.vimeoPlayer("https://vimeo.com/$path"))
        assertNull(Links.vimeoPlayer("https://example.com/76979871"))
    }
}
