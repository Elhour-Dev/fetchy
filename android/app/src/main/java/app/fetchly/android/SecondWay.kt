package app.fetchly.android

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Reddit and Rumble refuse yt-dlp on a phone, but show their videos to every visitor. When that happens, their public
 * page is opened in a hidden browser (no login) and the addresses of the video files are read from it.
 */
object SecondWay {
    private val postRe = Regex("(?:/r/(\\w+))?/comments/(\\w+)")

    /** Writes the video's details to [out], in the form yt-dlp saves them. False: no other way for this link. Call on a background thread; it gives up when [stopped]. */
    fun find(ctx: Context, link: String, out: File, stopped: () -> Boolean = { false }): Boolean {
        val host = Cookies.hostOf(link).lowercase()
        fun on(site: String) = host == site || host.endsWith(".$site")
        val reddit = on("reddit.com") || on("redd.it")
        if (stopped() || !reddit && !on("rumble.com")) return false
        val page = Page(ctx, stopped)
        val info = try { if (reddit) reddit(page, link) else rumble(page, link) } catch (_: Exception) { null } finally { page.close() }
        if (info == null || stopped()) return false
        out.writeText(info.toString())
        return true
    }

    private fun reddit(page: Page, link: String): JSONObject? {
        var post = postRe.find(link)?.let { it.groupValues[1] to it.groupValues[2] }
            ?: Regex("//redd\\.it/(\\w+)").find(link)?.let { "" to it.groupValues[1] }
        if (post == null) {   // share links lead to the post
            page.open(link)
            post = page.until { postRe.find(page.address())?.let { it.groupValues[1] to it.groupValues[2] } } ?: return null
        }
        var sub = post.first
        val id = post.second
        if (sub.isEmpty()) {   // short links don't name the community, and only its own address shows the player
            page.open("https://embed.reddit.com/r/all/comments/$id/")
            sub = page.until { Regex("/r/(\\w+)/comments/$id").find(page.html())?.groupValues?.get(1)
                ?: Regex("href=\"[^\"]*/r/(?!all/)(\\w+)/").find(page.html())?.groupValues?.get(1) } ?: return null
        }
        page.open("https://embed.reddit.com/r/$sub/comments/$id/")
        var empty = 0
        return page.until {
            val html = page.html()
            // The post is there but has no video (looked at three times, the player may come late): stop waiting.
            redditInfo(html, id, sub, link) ?: null.also { if (html.contains("<h1") && ++empty == 3) page.stop() }
        }
    }

    private fun rumble(page: Page, link: String): JSONObject? {
        page.open(link)
        val id = page.until { rumbleId(link) ?: rumbleId(page.html()) } ?: return null
        return page.until { rumbleInfo(page.fetch("/embedJS/u3/?request=video&ver=2&v=$id"), id, link) }
    }

    fun rumbleId(text: String) = Regex("rumble\\.com/embed/(?:\\w+\\.)?(v\\w+)").find(text)?.groupValues?.get(1)

    private fun plain(s: String) = s.replace("&quot;", "\"").replace("&#39;", "'").replace("&#x27;", "'")
        .replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")

    private fun details(id: String, title: String, site: String, link: String, seconds: Double, formats: JSONArray) =
        JSONObject().put("_type", "video").put("id", id).put("title", title.ifEmpty { "$site $id" }).put("formats", formats)
            .put("extractor", site.lowercase()).put("extractor_key", site).put("webpage_url", link).put("original_url", link)
            .apply { if (seconds > 0) put("duration", seconds) }

    private fun file(name: String, url: String, size: JSONObject?, w: String, h: String, kbps: Double) =
        JSONObject().put("format_id", name).put("url", url).put("ext", "mp4").put("vcodec", "h264").put("acodec", "aac")
            .apply {
                size?.optInt(h)?.takeIf { it > 0 }?.let { put("height", it) }
                size?.optInt(w)?.takeIf { it > 0 }?.let { put("width", it) }
                if (kbps > 0) put("tbr", kbps)
            }

    /** The video in Reddit's embed page. null: none there (yet). */
    fun redditInfo(html: String, id: String, sub: String, link: String): JSONObject? {
        val formats = JSONArray()
        val mp4s = Regex("packaged-media-json=\"([^\"]+)\"").find(html)
            ?.let { try { JSONObject(plain(it.groupValues[1])).optJSONObject("playbackMp4s") } catch (_: Exception) { null } }
        val list = mp4s?.optJSONArray("permutations")
        for (i in 0 until (list?.length() ?: 0)) {
            val s = list!!.optJSONObject(i)?.optJSONObject("source") ?: continue
            val url = s.optString("url")
            if (url.startsWith("https://")) formats.put(file("mp4-$i", url, s.optJSONObject("dimensions"), "width", "height", s.optDouble("bitrateBps", 0.0) / 1000))
        }
        if (formats.length() == 0) {   // no ready-made files: the stream itself, put together by ffmpeg
            val src = Regex("<shreddit-player\\b[^>]*?\\ssrc=\"(https://[^\"]+)\"").find(html)?.groupValues?.get(1) ?: return null
            formats.put(file("stream", plain(src), null, "", "", 0.0).put("protocol", "m3u8"))
        }
        val title = Regex("<h1[^>]*>(.*?)</h1>", RegexOption.DOT_MATCHES_ALL).find(html)
            ?.let { plain(it.groupValues[1].replace(Regex("(?:<[^>]+>|\\s)+"), " ")).trim() } ?: ""
        return details(id, title, "Reddit", link, mp4s?.optDouble("duration", 0.0) ?: 0.0, formats).put("uploader", "r/$sub")
    }

    /** The video in the answer Rumble's own player gets. null: not a usable answer. */
    fun rumbleInfo(json: String, id: String, link: String): JSONObject? {
        val j = try { JSONObject(json) } catch (_: Exception) { return null }
        val mp4 = j.optJSONObject("ua")?.optJSONObject("mp4") ?: return null
        val formats = JSONArray()
        for (key in mp4.keys()) {
            val f = mp4.optJSONObject(key) ?: continue
            val url = f.optString("url")
            val meta = f.optJSONObject("meta")
            if (url.startsWith("https://")) formats.put(file("mp4-$key", url, meta, "w", "h", meta?.optDouble("bitrate", 0.0) ?: 0.0)
                .apply { meta?.optLong("size")?.takeIf { it > 0 }?.let { put("filesize", it) } })
        }
        if (formats.length() == 0) return null
        return details(id, plain(j.optString("title")).trim(), "Rumble", link, j.optDouble("duration", 0.0), formats).apply {
            j.optString("i").takeIf { it.startsWith("https://") }?.let { put("thumbnail", it) }
            j.optJSONObject("author")?.optString("name")?.takeIf { it.isNotEmpty() }?.let { put("uploader", it) }
        }
    }

    /** A browser page nobody sees. Every call waits for its answer, so never call it on the main thread. */
    @SuppressLint("SetJavaScriptEnabled")
    private class Page(ctx: Context, private val stopped: () -> Boolean) {
        private val main = Handler(Looper.getMainLooper())
        @Volatile private var end = System.currentTimeMillis() + 40_000
        @Volatile private var web: WebView? = null

        init {
            wait<Unit> { done ->
                web = WebView(ctx.applicationContext).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.blockNetworkImage = true
                    settings.userAgentString = WebSettings.getDefaultUserAgent(ctx).replace("; wv", "").replace(Regex("Version/\\S+ "), "")
                }
                done(Unit)
            }
        }

        private fun <T> wait(seconds: Long = 12, run: ((T?) -> Unit) -> Unit): T? {
            val gate = CountDownLatch(1)
            var answer: T? = null
            main.post { try { run { answer = it; gate.countDown() } } catch (_: Exception) { gate.countDown() } }
            val limit = System.currentTimeMillis() + seconds * 1000
            while (!stopped() && System.currentTimeMillis() < limit) if (gate.await(300, TimeUnit.MILLISECONDS)) break
            return answer
        }

        fun open(url: String) {
            wait<Unit> { done ->
                web?.webViewClient = object : WebViewClient() { override fun onPageFinished(v: WebView, u: String) = done(Unit) }
                web?.loadUrl(url)
            }
        }

        fun address() = wait<String> { it(web?.url) } ?: ""

        private fun js(code: String): String {
            val raw = wait<String> { done -> web?.evaluateJavascript(code) { done(it) } ?: done(null) } ?: return ""
            return (try { JSONTokener(raw).nextValue() } catch (_: Exception) { null }) as? String ?: ""
        }

        /** What the site sends for an address of the page's own site ("" = nothing). */
        fun fetch(path: String): String {
            js("window.fetchy='';fetch(${JSONObject.quote(path)}).then(r=>r.text()).then(t=>{window.fetchy='>'+t}).catch(()=>{window.fetchy='>'});''")
            repeat(30) {
                if (stopped()) return ""
                val got = js("window.fetchy||''")
                if (got.isNotEmpty()) return got.drop(1)
                Thread.sleep(300)
            }
            return ""
        }

        /** The page as the site sent it; else as the browser sees it now. */
        fun html() = fetch(address()).ifEmpty { js("document.documentElement.outerHTML") }

        /** Tries again until there is an answer (the site may first show a "checking your browser" page). */
        fun <T> until(get: () -> T?): T? {
            while (!stopped() && System.currentTimeMillis() < end) { get()?.let { return it }; Thread.sleep(1200) }
            return null
        }

        fun stop() { end = 0 }

        fun close() { main.post { web?.destroy(); web = null } }
    }
}
