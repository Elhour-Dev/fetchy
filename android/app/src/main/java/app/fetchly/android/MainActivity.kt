package app.fetchly.android

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.yausername.youtubedl_android.YoutubeDL
import kotlin.concurrent.thread

class MainActivity : ThemedActivity() {
    private lateinit var url: EditText
    private lateinit var download: android.widget.Button
    private lateinit var dlBox: LinearLayout              // one card per download, newest on top
    private val cards = HashMap<Int, DlCard>()
    @Volatile private var ready = false
    private fun links() = Links.all(url.text.toString()).take(Links.MAX)

    /** Puts the links in the box. Says so when there are more than one paste can take. */
    private fun fill(found: List<String>) {
        if (found.size > Links.MAX) Toast.makeText(this, getString(R.string.many_max, Links.MAX), Toast.LENGTH_LONG).show()
        url.setText(found.take(Links.MAX).joinToString(" "))
    }

    // Quality picker
    private var singleFor: String? = null   // a video+playlist link where "This video only" was chosen
    private lateinit var qCard: LinearLayout
    private lateinit var qNote: TextView
    private lateinit var qList: LinearLayout
    private var options: List<QOption>? = null
    private var subs: List<Sub> = emptyList()
    private lateinit var subsRow: LinearLayout
    private lateinit var clipRow: LinearLayout       // "Download only a part": start and end times
    private lateinit var clipOn: android.widget.CheckBox
    private lateinit var clipFields: LinearLayout
    private lateinit var clipStartIn: EditText
    private lateinit var clipEndIn: EditText
    private var selected = "best"
    private var loadedLink: String? = null
    private var loading = false
    private var failed = false
    private var failWhy = ""   // short reason the qualities could not be loaded (from the help topics)
    private var many: List<String> = emptyList()   // two or more links pasted: the ones that can be downloaded
    private var manySkipped = 0                    // and how many of them cannot (playlists, stories)
    private lateinit var fitRow: LinearLayout      // "Fit to size": a file limit for the finished video
    private var fitMb = 0                          // 0 = off
    private var notSupported = ""   // "Not supported: ..." for an Instagram story or a Snapchat link
    @Volatile private var loadSeq = 0
    private var loaded: Loaded? = null   // title, length and picture of the checked video
    private lateinit var preview: LinearLayout
    private lateinit var thumbBox: android.widget.FrameLayout
    private lateinit var thumb: ImageView
    private lateinit var durBadge: TextView
    private lateinit var pTitle: TextView
    private lateinit var pMeta: TextView
    private var slow = false   // the quality check is taking long: offer the Download button anyway
    private val slowTimer = Runnable { slow = true; renderQuality() }
    private val loader = Runnable { loadQualities() }

    // Start screen (update check) is shown first; pop-ups wait until the main page is up.
    private lateinit var scroll: android.widget.ScrollView
    private var starting = false
    private val afterStartQueue = ArrayList<() -> Unit>()
    private fun afterStart(f: () -> Unit) { if (starting) afterStartQueue.add(f) else f() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll = page(box)

        // Header: logo + name on the left, Help and Settings on the right (like the web header).
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        header.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_logo)
        }, LinearLayout.LayoutParams(dp(40), dp(40)))
        header.addView(label("Fetchy", 20f, bold = true), LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(12) })
        header.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))   // pushes Help and Settings to the far side
        header.addView(button(getString(R.string.common_help), Kind.QUIET, 40) { openHelp(null) },
            LinearLayout.LayoutParams(-2, dp(40)))
        header.addView(button(getString(R.string.common_settings), Kind.QUIET, 40) { startActivity(Intent(this, SettingsActivity::class.java)) },
            LinearLayout.LayoutParams(-2, dp(40)))
        box.add(header)

        box.add(label(getString(R.string.main_tagline), 28f, bold = true), 32)
        box.add(label(getString(R.string.main_works_with), 15f, R.color.muted), 8)

        // Big paste field + big download button.
        url = field(getString(R.string.main_paste_hint), 16f).apply {
            id = R.id.url_field
            inputType = InputType.TYPE_TEXT_VARIATION_URI or InputType.TYPE_CLASS_TEXT
            setSingleLine(); typeface = font(400); setPadding(dp(16), 0, dp(16), 0)
        }
        box.add(url, 24, -1, dp(56))
        val small = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        small.addView(button(getString(R.string.common_paste), Kind.TONAL, 44) { pasteFromClipboard() }, LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(8) })
        small.addView(button(getString(R.string.common_clear), Kind.QUIET, 44) { url.setText("") }, LinearLayout.LayoutParams(0, dp(44), 1f))
        box.add(small, 8)

        qCard = card().apply { visibility = View.GONE }
        // The video's picture, length and title, above the qualities (shown once they are loaded).
        preview = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE; setPadding(0, 0, 0, dp(16)) }
        thumbBox = object : android.widget.FrameLayout(this) {
            override fun onMeasure(w: Int, h: Int) =   // 16:9, like the desktop app
                super.onMeasure(w, MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(w) * 9 / 16, MeasureSpec.EXACTLY))
        }.apply { background = shape(col(R.color.track), 8); clipToOutline = true }
        thumb = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        thumbBox.addView(thumb, android.widget.FrameLayout.LayoutParams(-1, -1))
        durBadge = label("", 12f, bold = true).apply {
            setTextColor(android.graphics.Color.WHITE); setPadding(dp(6), dp(2), dp(6), dp(2))
            background = shape(0xB3000000.toInt(), 6)
        }
        thumbBox.addView(durBadge, android.widget.FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END).apply { marginEnd = dp(8); bottomMargin = dp(8) })
        preview.addView(thumbBox, LinearLayout.LayoutParams(-1, -2))
        pTitle = label("", 16f, bold = true).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END }
        preview.add(pTitle, 12)
        pMeta = label("", 13f, R.color.muted).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
        preview.add(pMeta, 4)
        qCard.addView(preview)
        qCard.addView(label(getString(R.string.main_quality), 13f, R.color.muted, bold = true))
        qNote = label("", 14f, R.color.muted)
        qCard.add(qNote, 4)
        qList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        qCard.add(qList, 8)
        subsRow = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        qCard.add(subsRow, 12)
        clipRow = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        clipFields = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        clipOn = check(R.string.clip_only_part).apply {
            setOnCheckedChangeListener { _, on -> show(clipFields, on) }
        }
        fun clipInput(hintRes: Int) = field(getString(hintRes)).apply { filters = arrayOf(android.text.InputFilter.LengthFilter(16)) }
        clipStartIn = clipInput(R.string.clip_start_hint)
        clipEndIn = clipInput(R.string.clip_end_hint)
        val clipLine = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        clipLine.addView(clipStartIn, LinearLayout.LayoutParams(0, dp(44), 1f))
        clipLine.addView(label(getString(R.string.clip_to), 14f, R.color.muted), LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(12); marginEnd = dp(12) })
        clipLine.addView(clipEndIn, LinearLayout.LayoutParams(0, dp(44), 1f))
        clipFields.addView(clipLine)
        clipFields.add(label(getString(R.string.clip_hint), 13f, R.color.muted), 8)
        clipRow.addView(clipOn)
        clipRow.add(clipFields, 4)
        qCard.add(clipRow, 8)
        fitRow = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        qCard.add(fitRow, 12)
        box.add(qCard, 16)
        url.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                url.removeCallbacks(loader); url.postDelayed(loader, 500) }
        })

        // Hidden until the qualities are loaded (or could not be loaded): see renderQuality().
        download = button(getString(R.string.common_download), Kind.PRIMARY, 56) { startDownload() }.apply { textSize = 17f; visibility = View.GONE }
        box.add(download, 16, -1, dp(56))

        // Downloads: one card each (progress, done, or error). Several can run; the box above stays free.
        dlBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        box.add(dlBox, 24)
        box.add(button(getString(R.string.main_history), Kind.GHOST) { startActivity(Intent(this, HistoryActivity::class.java)) }, 24)
        box.add(label(getString(R.string.main_saved_note), 13f, R.color.muted), 12)

        // Once per app start: the update check screen comes before the main page.
        if (State.appUpdateChecked) setContentView(scroll)
        else { State.appUpdateChecked = true; starting = true; showStartScreen { startDone() } }
        State.listener = { render() }

        // Get yt-dlp ready on a background thread (first start unpacks it).
        thread {
            try {
                Tools.init(this)
                ready = true
                // Once per app start: offer an update if the tools are old. It only updates after a tap.
                // Not on the very first start: a new user should see the app, not a pop-up. A failing download still offers it.
                val sp = getSharedPreferences("prefs", MODE_PRIVATE)
                val firstRun = !sp.getBoolean("started_before", false)
                if (firstRun) sp.edit().putBoolean("started_before", true).apply()
                val offer = !firstRun && !State.startupChecked && Tools.updateOld(this) && !Tools.updateSnoozed(this)
                State.startupChecked = true
                runOnUiThread {
                    if (offer) afterStart { showUpdateDialog(false) { startDownload() } }
                    render()
                    loadQualities()
                }
            } catch (e: Exception) {
                runOnUiThread { State.dls.add(0, Dl.problem(getString(R.string.main_tools_failed), e.message ?: e.toString())); render() }
            }
        }
        handleIntent(intent)
    }

    /** The start screen is done: show the main page, then anything that waited for it. */
    private fun startDone() {
        if (isFinishing || isDestroyed) return
        setContentView(scroll)
        scroll.requestApplyInsets()
        starting = false
        afterStartQueue.toList().forEach { it() }
        afterStartQueue.clear()
        loadQualities()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private val shownTheme by lazy { Theme.mode(this) }
    override fun onResume() {
        super.onResume()
        if (Theme.mode(this) != shownTheme) { recreate(); return }
        State.listener = { render() }; render()
        AppUpdate.installPending(this)   // an update that was waiting for the "install apps" permission
    }
    override fun onDestroy() { State.listener = null; super.onDestroy() }

    /** Share menu: a link shared to Fetchy fills the box and starts the download. */
    private fun handleIntent(i: Intent?) {
        if (i?.action != Intent.ACTION_SEND) return
        val shared = i.getStringExtra(Intent.EXTRA_TEXT) ?: return
        i.action = null
        val found = Links.all(shared)
        if (found.isEmpty()) { State.dls.add(0, Dl.problem(getString(R.string.main_no_link_shared), topic = "g_unsupported")); render(); return }
        fill(found)   // the quality picker loads; tap Download to start
    }

    private fun pasteFromClipboard() {
        val cm = getSystemService(ClipboardManager::class.java)
        val t = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()
        val found = Links.all(t.orEmpty())
        if (found.isNotEmpty()) fill(found) else Toast.makeText(this, getString(R.string.main_no_link_clipboard), Toast.LENGTH_SHORT).show()
    }

    private fun askNotifications() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 10)
    }

    /** The label of a download: "720p, under 10 MB". */
    private fun fitLabel(label: String, fit: Int) = if (fit > 0) getString(R.string.dl_label_fit, label, fit) else label

    /** Several links: one download each, all with the same quality. They wait for each other in the service. */
    private fun startMany() {
        val opt = options?.firstOrNull { it.key == selected } ?: return
        askNotifications()
        State.cookiesSaved = false
        Quality.remember(this, opt.key)
        val fit = if (opt.audio) 0 else fitMb
        many.forEachIndexed { i, link ->
            startDl(Dl(State.nextId(), link, opt.format, opt.audio, opt.codec, fitLabel(opt.label, fit),
                sponsors = Quality.sponsorsOn(this), fitMb = fit), i)
        }
        Toast.makeText(this, getString(R.string.many_started, many.size), Toast.LENGTH_LONG).show()
        url.setText("")
        loadQualities()
    }

    private fun startDownload() {
        val found = links()
        if (found.size > 1) { if (found.joinToString(" ") != loadedLink) loadQualities(); startMany(); return }
        val link = found.firstOrNull()
        if (link == null) { Toast.makeText(this, getString(R.string.main_bad_link), Toast.LENGTH_LONG).show(); return }
        Links.unsupported(this, link)?.let { Toast.makeText(this, it, Toast.LENGTH_LONG).show(); return }
        // Playlist links open the playlist screen. A link with a video and a list asks first.
        if (Pl.isList(link) && link != singleFor) {
            val open = { startActivity(Intent(this, PlaylistActivity::class.java).putExtra("url", link)) }
            if (!Pl.hasVideo(link)) open()
            else android.app.AlertDialog.Builder(this).setTitle(getString(R.string.main_video_and_list))
                .setItems(arrayOf(getString(R.string.main_this_video_only), getString(R.string.main_whole_playlist))) { _, i -> if (i == 0) { singleFor = link; startDownload() } else open() }
                .show()
            return
        }
        State.cookiesSaved = false
        val opt = if (loadedLink == link) options?.firstOrNull { it.key == selected } else null
        // "Download only a part": check the times before anything starts.
        var clipStart: Double? = null
        var clipEnd: Double? = null
        if (opt != null && clipOn.isChecked) {
            val problem = try {
                clipStart = Quality.parseClock(clipStartIn.text.toString())
                clipEnd = Quality.parseClock(clipEndIn.text.toString())
                val dur = loaded?.duration ?: 0.0
                val s = clipStart ?: 0.0
                val e = clipEnd ?: dur
                when {
                    clipStart == null && clipEnd == null -> null
                    dur > 0 && e > dur + 1 -> R.string.clip_after_end
                    (clipEnd != null || dur > 0) && e - s < 1 -> R.string.clip_too_short
                    dur <= 0 && clipEnd == null -> R.string.clip_need_end
                    else -> null
                }
            } catch (_: IllegalArgumentException) { R.string.clip_bad_time }
            if (problem != null) { Toast.makeText(this, getString(problem), Toast.LENGTH_LONG).show(); return }
            if ((clipStart ?: 0.0) <= 0.0 && clipEnd == null) clipStart = null   // from the start to the end: the whole video
        }
        val clip = clipStart != null || clipEnd != null
        val fit = if (opt == null || opt.audio) 0 else fitMb
        val length = loaded?.duration ?: 0.0
        val part = (clipEnd ?: length) - (clipStart ?: 0.0)
        if (fit > 0 && part > 0 && Fit.plan(fit, part) == null) {
            Toast.makeText(this, getString(R.string.fit_too_long, fit), Toast.LENGTH_LONG).show(); return
        }
        askNotifications()
        val sub = if (opt != null && !opt.audio && Quality.subsOn(this)) Quality.pickSub(this, subs) else null
        if (opt != null) Quality.remember(this, opt.key)
        // The picker's answer goes along in a file, so the site is not asked twice.
        val id = State.nextId()
        val info = if (opt == null) null else try {
            java.io.File(cacheDir, "info-$id.json").also { it.writeText(loaded!!.json.ifEmpty { throw IllegalStateException() }) }
        } catch (_: Exception) { null }
        val dlLabel = if (opt != null && clip) getString(R.string.dl_label_clip, opt.label,
            clipStartIn.text.toString().trim().ifEmpty { "0:00" }, clipEndIn.text.toString().trim().ifEmpty { getString(R.string.clip_end_hint) })
            else opt?.label.orEmpty()
        startDl(Dl(id, link, opt?.format ?: Quality.BEST, opt?.audio == true, opt?.codec ?: "mp3", fitLabel(dlLabel, fit),
            sub?.code, sub?.auto == true, info, if (opt != null) loaded?.title.orEmpty() else "",
            clipStart, clipEnd, Quality.sponsorsOn(this), fit, length))
        Toast.makeText(this, when {
            opt != null -> getString(R.string.main_started)
            failed -> getString(R.string.main_started_failed_q)
            else -> getString(R.string.main_started_best)
        }, Toast.LENGTH_LONG).show()
        url.setText("")   // free the box for the next link
        loadQualities()
    }

    /** Add a download to the list and hand it to the service (it waits if enough are running already). */
    private fun startDl(d: Dl, at: Int = 0) {
        State.dls.filter { !it.active }.drop(9).forEach { State.dls.remove(it) }   // keep the list short
        State.dls.add(at.coerceAtMost(State.dls.size), d)
        DownloadService.start(this, d)
        render()
    }

    /** Try a failed download again, as a new card in place of the old one. */
    private fun retry(old: Dl) {
        if (old.url.isEmpty()) return
        State.cookiesSaved = false
        State.dls.remove(old)
        startDl(old.again())
    }

    private fun cancelLoad() {
        url.removeCallbacks(loader); url.removeCallbacks(slowTimer); slow = false
        try { YoutubeDL.getInstance().destroyProcessById("formats-$loadSeq") } catch (_: Exception) {}
        if (loading) loadedLink = null   // an unfinished check does not count: it runs again after the download
        loadSeq++; loading = false
    }

    /** Ask yt-dlp what this video offers (runs after a link is pasted, and again when the link changes). */
    private fun loadQualities() {
        if (starting) return   // runs again when the main page shows
        val found = links()
        if (found.size > 1) { loadMany(found); return }
        many = emptyList()
        val link = found.firstOrNull()
        notSupported = link?.let { Links.unsupported(this, it) }.orEmpty()
        if (notSupported.isNotEmpty()) {   // say it at once, no check and no Download button
            cancelLoad(); loadedLink = null; options = null; failed = false; renderQuality(); return
        }
        // A pure playlist link has its own screen with its own quality choice.
        if (link == null || (Pl.isList(link) && !Pl.hasVideo(link))) { cancelLoad(); loadedLink = null; options = null; failed = false; renderQuality(); return }
        if (link == loadedLink) return
        cancelLoad()
        options = null; subs = emptyList(); failed = false; loading = true; loaded = null; fitMb = 0
        clipOn.isChecked = false; clipStartIn.setText(""); clipEndIn.setText("")
        if (!ready) { renderQuality(); return }   // starts again when the tools are ready
        loadedLink = link
        url.postDelayed(slowTimer, 40_000)
        renderQuality()
        val seq = loadSeq
        thread {
            var why = ""
            val res: Loaded? = try { Quality.fetch(this, link, "formats-$seq") { seq != loadSeq } } catch (e: Exception) {
                val t = Help.find((e.message ?: e.toString()).trim(), link)
                why = if (t?.id == "g_update" && Tools.recentlyUpdated(this)) getString(R.string.common_site_unreadable) else t?.let { getString(it.simple) }.orEmpty(); null }
            runOnUiThread {
                if (seq != loadSeq) return@runOnUiThread
                loading = false; slow = false; url.removeCallbacks(slowTimer)
                options = res?.options?.takeIf { it.isNotEmpty() }
                subs = if (options != null) res?.subs.orEmpty() else emptyList()
                failed = options == null
                failWhy = if (failed) why else ""
                val want = Quality.remembered(this)
                selected = if (options?.any { it.key == want } == true) want else "best"
                loaded = res?.takeIf { options != null }
                loaded?.let { showPreview(it, link, seq) }
                renderQuality()
            }
        }
    }

    /** Several links: nothing is checked up front, one quality counts for all of them. */
    private fun loadMany(found: List<String>) {
        val key = found.joinToString(" ")
        if (key == loadedLink) return
        cancelLoad()
        loadedLink = key; failed = false; loaded = null; subs = emptyList(); fitMb = 0
        many = found.filter { Links.unsupported(this, it) == null && (!Pl.isList(it) || Pl.hasVideo(it)) }
        manySkipped = found.size - many.size
        options = Quality.playlistOptions(this).takeIf { many.isNotEmpty() }
        notSupported = if (many.isEmpty()) getString(R.string.many_none) else ""
        val want = Quality.remembered(this)
        selected = if (options?.any { it.key == want } == true) want else "best"
        clipOn.isChecked = false
        renderQuality()
    }

    /** Fill in the picture, length and title above the qualities. The picture loads on its own thread. */
    private fun showPreview(l: Loaded, link: String, seq: Int) {
        pTitle.text = l.title.ifEmpty { getString(R.string.main_untitled) }
        pMeta.text = listOf(l.uploader, Cookies.hostOf(link).removePrefix("www.")).filter { it.isNotEmpty() }.joinToString(" · ")
        show(pMeta, pMeta.text.isNotEmpty())
        val secs = l.duration.toLong()
        durBadge.text = if (secs <= 0) "" else if (secs >= 3600) "%d:%02d:%02d".format(secs / 3600, secs / 60 % 60, secs % 60)
            else "%d:%02d".format(secs / 60, secs % 60)
        show(durBadge, secs > 0)
        thumb.setImageDrawable(null)
        val pic = l.thumbnail.takeIf { it.startsWith("https://") || it.startsWith("http://") }
        show(thumbBox, pic != null)
        if (pic == null) return
        val width = resources.displayMetrics.widthPixels
        thread {
            val bmp = loadPicture(pic, width)
            runOnUiThread {
                if (seq != loadSeq) return@runOnUiThread
                if (bmp != null) thumb.setImageBitmap(bmp) else show(thumbBox, false)
            }
        }
    }

    /** Download a thumbnail, scaled down to about [maxWidth] pixels. Null when it cannot be loaded. */
    private fun loadPicture(link: String, maxWidth: Int): android.graphics.Bitmap? = try {
        val c = java.net.URL(link).openConnection() as java.net.HttpURLConnection
        c.connectTimeout = 8000; c.readTimeout = 8000
        c.setRequestProperty("User-Agent", "Mozilla/5.0")
        val bytes = c.inputStream.use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            while (true) { val n = input.read(buf); if (n < 0) break; out.write(buf, 0, n); if (out.size() > 8_000_000) error("too big") }
            out.toByteArray()
        }
        c.disconnect()
        val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        var sample = 1
        while (o.outWidth / (sample * 2) >= maxWidth) sample *= 2
        android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample })
    } catch (_: Exception) { null }

    private fun renderQuality() {
        val has = loading || options != null || failed || notSupported.isNotEmpty()
        show(qCard, has)
        show(preview, options != null && loaded != null)
        // The Download button appears with the qualities. If they could not be loaded it appears alone and
        // downloads the best quality. A playlist-only link gets it at once: the playlist screen has its own choice.
        val link = links().singleOrNull()
        val listOnly = link != null && Pl.isList(link) && !Pl.hasVideo(link)
        show(download, options != null || failed || listOnly || (loading && slow))
        qList.removeAllViews()
        qNote.text = when {
            notSupported.isNotEmpty() -> notSupported
            loading -> if (!ready) getString(R.string.q_getting_ready) else if (slow) getString(R.string.q_still_checking)
                else getString(R.string.q_checking)
            failed -> getString(R.string.q_failed_note, if (failWhy.isNotEmpty()) failWhy else getString(R.string.q_load_failed))
            many.isNotEmpty() -> getString(R.string.many_links, many.size) +
                (if (manySkipped > 0) "\n" + getString(R.string.many_skipped, manySkipped) else "") + "\n" + getString(R.string.many_quality_note)
            else -> ""
        }
        qNote.setTextColor(col(if (notSupported.isNotEmpty()) R.color.err_text else R.color.muted))
        show(qNote, qNote.text.isNotEmpty())
        options?.forEach { o ->
            val on = o.key == selected
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(56); setPadding(dp(16), dp(8), dp(16), dp(8))
                background = shape(col(if (on) R.color.tonal_bg else R.color.card), 10, if (on) 2 else 1, col(if (on) R.color.ink else R.color.border))
                setOnClickListener { selected = o.key; renderQuality() }
            }
            row.addView(View(this).apply {
                background = android.graphics.drawable.GradientDrawable().apply {
                    shape = android.graphics.drawable.GradientDrawable.OVAL
                    if (on) setColor(col(R.color.ball))
                    setStroke(dp(2), col(if (on) R.color.ink else R.color.border))
                }
            }, LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(12) })
            val names = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            names.addView(label(o.label, 15f, bold = true))
            if (o.detail.isNotEmpty()) names.addView(label(o.detail, 13f, R.color.muted))
            row.addView(names, LinearLayout.LayoutParams(0, -2, 1f))
            o.size?.let { row.addView(label("~" + Quality.size(it), 14f, R.color.muted)) }
            qList.add(row, if (qList.childCount == 0) 0 else 8)
        }
        renderSubs()
        show(clipRow, options != null && many.isEmpty())
        renderFit()
    }

    /** "Fit to size": Off or a file limit, with what the limit is good for. Not for audio. */
    private fun renderFit() {
        fitRow.removeAllViews()
        val sel = options?.firstOrNull { it.key == selected }
        show(fitRow, sel != null && !sel.audio)
        if (sel == null || sel.audio) return
        fitRow.addView(label(getString(R.string.fit_title), 13f, R.color.muted, bold = true))
        val limits = listOf(0) + Fit.LIMITS
        fitRow.add(segmented(limits.map { if (it == 0) getString(R.string.fit_off) else getString(R.string.fit_mb, it) }, limits.indexOf(fitMb)) { i ->
            fitMb = limits[i]; renderFit()
        }, 8)
        fitRow.add(label(getString(when (fitMb) {
            10 -> R.string.fit_hint_10
            16 -> R.string.fit_hint_16
            25 -> R.string.fit_hint_25
            else -> R.string.fit_hint_off
        }), 13f, R.color.muted), 8)
    }

    /** "Embed subtitles" switch and language button; only for video qualities of a video that has subtitles. */
    private fun renderSubs() {
        subsRow.removeAllViews()
        val sel = options?.firstOrNull { it.key == selected }
        val has = sel != null && !sel.audio && subs.isNotEmpty()
        show(subsRow, has)
        if (!has) return
        subsRow.addView(check(R.string.subs_embed).apply {
            isChecked = Quality.subsOn(this@MainActivity)
            setOnCheckedChangeListener { _, on -> Quality.setSubsOn(this@MainActivity, on) }
        })
        val cur = Quality.pickSub(this, subs)!!
        subsRow.add(button(getString(R.string.subs_language, cur.name), Kind.GHOST, 40) {
            android.app.AlertDialog.Builder(this).setTitle(getString(R.string.subs_pick_title))
                .setItems(subs.map { if (it.name == it.code) it.code else "${it.name} (${it.code})" }.toTypedArray()) { _, i ->
                    Quality.setSubLang(this, subs[i].code); renderSubs()
                }.show()
        }, 4, -1, dp(40))
    }

    private fun show(v: View, on: Boolean) { v.visibility = if (on) View.VISIBLE else View.GONE }

    private fun render() {
        val list = State.dls.toList()
        cards.keys.filter { id -> list.none { it.id == id } }.forEach { id -> cards.remove(id)?.let { dlBox.removeView(it.root) } }
        list.forEachIndexed { i, d ->
            val c = cards.getOrPut(d.id) { DlCard(d) }
            if (dlBox.indexOfChild(c.root) != i) { dlBox.removeView(c.root); dlBox.addView(c.root, i, LinearLayout.LayoutParams(-1, -2)) }
            (c.root.layoutParams as LinearLayout.LayoutParams).topMargin = if (i == 0) 0 else dp(12)
            c.bind()
        }
        show(dlBox, list.isNotEmpty())
    }

    /** One download's card: progress, done, or error, with its own buttons. */
    private inner class DlCard(val d: Dl) {
        val root = card()
        val name = label("", 13f, R.color.muted, bold = true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
        val title = label("", 16f, bold = true)
        val sub = label("", 14f)
        val bar = progressBar()
        val spin = android.widget.ProgressBar(this@MainActivity).apply {
            isIndeterminate = true
            indeterminateTintList = android.content.res.ColorStateList.valueOf(col(R.color.ink))
        }
        val cancel = button(getString(R.string.dl_cancel), Kind.GHOST) { DownloadService.cancel(d) }
        val logIn = button(getString(R.string.common_log_in), Kind.PRIMARY) {
            State.loginFor = d.id
            @Suppress("DEPRECATION")
            startActivityForResult(Intent(this@MainActivity, LoginActivity::class.java).putExtra("url", Cookies.loginUrl(d.url)), 21)
        }
        val retryBtn = button(getString(R.string.common_retry), Kind.PRIMARY) { retry(d) }
        val fix = button(getString(R.string.dl_how_fix), Kind.TONAL) { openHelp(d.helpTopic) }
        val copy = button(getString(R.string.dl_copy_details), Kind.GHOST) { copyErrorDetails(d) }
        val close = button(getString(R.string.common_close), Kind.GHOST) { State.dls.remove(d); render() }
        private var autoClose = false

        init {
            root.addView(name); root.add(title, 4); root.add(sub, 4)
            root.add(bar, 12, -1, dp(16)); root.add(spin, 12, dp(28), dp(28))
            root.add(cancel, 16); root.add(logIn, 16); root.add(retryBtn, 16)
            root.add(fix, 8); root.add(copy, 8); root.add(close, 8)
        }

        fun bind() {
            val p = d.phase
            val running = p == Dl.Phase.RUNNING
            val waiting = p == Dl.Phase.QUEUED
            name.text = d.name.ifEmpty { Cookies.hostOf(d.url).removePrefix("www.") }
            show(name, name.text.isNotEmpty())
            val downloading = running && (d.stage == State.Stage.DOWNLOAD || d.fitting)
            show(bar, downloading)                            // a real progress bar only while bytes are coming in
            show(spin, (running && !downloading) || waiting)  // spinner while waiting, fetching info, or finishing
            show(cancel, running || waiting)
            bar.progress = d.percent
            val err = p == Dl.Phase.ERROR
            val retryMode = err && State.cookiesSaved && d.url.isNotEmpty()
            val login = err && d.needsLogin && !retryMode
            when (p) {
                Dl.Phase.QUEUED -> {
                    tint(R.color.card, R.color.border, R.color.text, R.color.muted)
                    title.text = getString(R.string.dl_waiting); sub.text = getString(R.string.dl_waiting_sub)
                }
                Dl.Phase.RUNNING -> {
                    tint(R.color.card, R.color.border, R.color.text, R.color.muted)
                    if (d.fitting) { title.text = getString(R.string.fit_working, d.fitMb); sub.text = "${d.percent}%" }
                    else when (d.stage) {
                        State.Stage.FETCH -> { title.text = getString(R.string.dl_fetching); sub.text = "" }
                        State.Stage.DOWNLOAD -> { title.text = getString(R.string.common_downloading); sub.text = d.item + "${d.percent}%" }
                        else -> { title.text = getString(R.string.common_finishing); sub.text = getString(R.string.dl_merging) }
                    }
                }
                Dl.Phase.DONE -> {
                    tint(R.color.ok_bg, R.color.ok_border, R.color.ok_text, R.color.ok_text)
                    title.text = getString(R.string.common_done)
                    sub.text = d.text
                    // A finished card closes by itself after a while, to make room (the file is in History).
                    if (!autoClose) { autoClose = true; root.postDelayed({ if (State.dls.remove(d)) render() }, 10_000) }
                }
                Dl.Phase.ERROR -> {
                    tint(R.color.err_bg, R.color.err_border, R.color.err_text, R.color.err_text)
                    if (retryMode) { title.text = getString(R.string.dl_cookies_saved); sub.text = getString(R.string.dl_tap_retry) }
                    else {
                        val fresh = d.helpTopic == "g_update" && Tools.recentlyUpdated(this@MainActivity)
                        title.text = if (fresh) getString(R.string.common_site_unreadable) else d.errorShort
                        val at = if (d.errorShort == d.errorDetails) "" else d.failedStage?.let { failedWhile(it) } ?: ""
                        val base = Cookies.baseDomain(Cookies.hostOf(d.url))
                        val loggedIn = Cookies.sessionNames(base) != null && Cookies.savedHasSession(this@MainActivity, base)
                        sub.text = (if (fresh) getString(R.string.err_fresh) + " "
                        else if (login && loggedIn) when (d.sessionCode) {
                            200 -> getString(R.string.err_ig_200) + " "
                            401, 403 -> getString(R.string.err_ig_401) + " "
                            429 -> getString(R.string.err_ig_429) + " "
                            else -> getString(R.string.err_has_login, base) + " "
                        }
                        else if (login) getString(R.string.err_ask_login) + " " else "") + at
                    }
                }
            }
            if (err && !d.updateOffered && d.helpTopic in Tools.updateTopics && !Tools.updateSnoozed(this@MainActivity)) {
                d.updateOffered = true
                showUpdateDialog(true) { retry(d) }
            }
            show(sub, sub.text.isNotEmpty())
            show(logIn, login); show(retryBtn, retryMode)
            show(fix, err && d.helpTopic != null && (!login || loggedInNow(d)))
            show(copy, err)   // always on an error, also when a login is asked (so a failed login can be reported)
            close.text = getString(if (login) R.string.common_cancel else R.string.common_close)
            show(close, p == Dl.Phase.DONE || err)
        }

        private fun tint(bg: Int, border: Int, t: Int, s: Int) {
            tintCard(root, bg, border)
            title.setTextColor(col(t)); sub.setTextColor(col(s)); name.setTextColor(col(s))
        }
    }

    private fun failedWhile(s: State.Stage) = getString(when (s) {
        State.Stage.FETCH -> R.string.err_failed_fetch
        State.Stage.DOWNLOAD -> R.string.err_failed_download
        State.Stage.FINISH -> R.string.err_failed_finish
    })

    private fun openHelp(topic: String?) =
        startActivity(Intent(this, HelpActivity::class.java).putExtra("topic", topic))

    private fun loggedInNow(d: Dl): Boolean {
        val base = Cookies.baseDomain(Cookies.hostOf(d.url))
        return Cookies.sessionNames(base) != null && Cookies.savedHasSession(this, base)
    }

    private fun copyErrorDetails(d: Dl) {
        val link = d.url.substringBefore('?')
        val text = buildString {
            appendLine("Fetchy Android " + packageManager.getPackageInfo(packageName, 0).versionName)
            appendLine("yt-dlp: " + Tools.version(this@MainActivity))
            appendLine("Android " + Build.VERSION.RELEASE + ", " + Build.MANUFACTURER + " " + Build.MODEL)
            appendLine("Cookies saved: " + Tools.cookiesFile(this@MainActivity).exists())
            val base = Cookies.baseDomain(Cookies.hostOf(d.url))
            if (Cookies.sessionNames(base) != null) appendLine("Login cookie for $base in file: " + Cookies.savedHasSession(this@MainActivity, base))
            if (d.sessionCode != 0) appendLine("Instagram login check: HTTP " + d.sessionCode)
            appendLine("Link: $link")
            appendLine("Failed while: " + (d.failedStage?.failedAt ?: "unknown"))
            appendLine("Error:")
            append(d.errorDetails.ifEmpty { d.errorShort })
        }
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Fetchy error", text))
        Toast.makeText(this, getString(R.string.main_error_copied), Toast.LENGTH_SHORT).show()
    }

    // The user picked a cookies.txt: copied to private app storage, never logged.
    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 21) {   // login page
            when (resultCode) {
                RESULT_OK -> State.dls.firstOrNull { it.id == State.loginFor }?.let {
                    Toast.makeText(this, getString(R.string.main_logged_in_retry), Toast.LENGTH_SHORT).show(); retry(it)
                }
                LoginActivity.RESULT_IMPORT -> @Suppress("DEPRECATION") startActivityForResult(Cookies.pickIntent(), 20)
            }
            return
        }
        if (requestCode != 20) return
        if (resultCode != RESULT_OK) { loadQualities(); return }
        val uri = data?.data ?: return
        val err = Cookies.import(this, uri)
        if (err == null) State.cookiesSaved = true
        val base = Cookies.baseDomain(Cookies.hostOf(State.dls.firstOrNull { it.id == State.loginFor }?.url ?: ""))
        val noLogin = err == null && Cookies.sessionNames(base) != null && !Cookies.savedHasSession(this, base)
        Toast.makeText(this, err ?: if (noLogin) getString(R.string.main_imported_no_login, base)
            else getString(R.string.common_cookies_imported), Toast.LENGTH_LONG).show()
        render()
        loadQualities()
    }
}
