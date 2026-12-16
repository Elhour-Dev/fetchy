package app.fetchly.android

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import kotlin.concurrent.thread

/** Settings: cookies (log in again, import, remove) and tools (yt-dlp version, update). */
class SettingsActivity : ThemedActivity() {
    private lateinit var cookieInfo: TextView
    private lateinit var remove: android.widget.Button
    private lateinit var version: TextView
    private lateinit var update: android.widget.Button
    @Volatile private var updating = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = page(box)
        box.add(topBar(getString(R.string.common_settings)))

        val ap = card()
        ap.addView(label(getString(R.string.set_appearance), 18f, bold = true))
        val cur = Theme.mode(this)
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf("system" to getString(R.string.set_theme_system), "light" to getString(R.string.set_theme_light), "dark" to getString(R.string.set_theme_dark)).forEachIndexed { i, (m, n) ->
            row.addView(button(n, if (m == cur) Kind.PRIMARY else Kind.GHOST, 44) {
                Theme.set(this, m); recreate()
            }, LinearLayout.LayoutParams(0, dp(44), 1f).apply { if (i > 0) marginStart = dp(8) })
        }
        ap.add(row, 12)
        box.add(ap, 16)

        val nt = card()
        nt.addView(label(getString(R.string.set_notifications), 18f, bold = true))
        nt.add(android.widget.CheckBox(this).apply {
            text = getString(R.string.set_notify_done); textSize = 15f; setTextColor(col(R.color.text))
            isChecked = Quality.notifyDone(this@SettingsActivity)
            setOnCheckedChangeListener { _, on -> Quality.setNotifyDone(this@SettingsActivity, on) }
        }, 6)
        box.add(nt, 16)

        val yt = card()
        yt.addView(label(getString(R.string.set_downloads), 18f, bold = true))
        yt.add(android.widget.CheckBox(this).apply {
            text = getString(R.string.set_skip_sponsors); textSize = 15f; setTextColor(col(R.color.text))
            isChecked = Quality.sponsorsOn(this@SettingsActivity)
            setOnCheckedChangeListener { _, on -> Quality.setSponsorsOn(this@SettingsActivity, on) }
        }, 6)
        yt.add(label(getString(R.string.set_skip_sponsors_note), 14f, R.color.muted), 4)
        box.add(yt, 16)

        val ck = card()
        ck.addView(label(getString(R.string.set_cookies), 18f, bold = true))
        cookieInfo = label("", 14f, R.color.muted)
        ck.add(cookieInfo, 4)
        ck.add(label(getString(R.string.set_cookies_only_needed) + " " + getString(Help.COOKIE_NOTE), 14f, R.color.muted), 6)
        ck.add(button(getString(R.string.set_youtube_login), Kind.YOUTUBE) { login(Cookies.YOUTUBE_LOGIN) }, 14)
        ck.add(button(getString(R.string.set_instagram_login), Kind.INSTAGRAM) { login(Cookies.INSTAGRAM_LOGIN) }, 8)
        ck.add(button(getString(R.string.common_import_cookies), Kind.TONAL) {
            @Suppress("DEPRECATION") startActivityForResult(Cookies.pickIntent(), 20)
        }, 8)
        remove = button(getString(R.string.set_remove_cookies), Kind.DANGER) { Cookies.remove(this); refresh() } as android.widget.Button
        ck.add(remove, 8)
        box.add(ck, 16)

        val tl = card()
        tl.addView(label(getString(R.string.set_tools), 18f, bold = true))
        version = label(getString(R.string.set_ytdlp_starting), 14f, R.color.muted)
        tl.add(version, 4)
        update = button(getString(R.string.common_update_tools), Kind.TONAL) { updateTools() } as android.widget.Button
        tl.add(update, 14)
        box.add(tl, 16)

        setContentView(scroll)
        thread {
            try { Tools.init(this); val v = Tools.version(this); runOnUiThread { version.text = "yt-dlp: $v" } }
            catch (e: Exception) { runOnUiThread { version.text = getString(R.string.set_tools_failed) } }
        }
    }

    private fun login(url: String) = startActivity(Intent(this, LoginActivity::class.java).putExtra("url", url))

    override fun onResume() { super.onResume(); refresh() }

    private fun refresh() {
        val has = Tools.cookiesFile(this).exists()
        cookieInfo.text = if (has) getString(R.string.set_cookies_saved) else getString(R.string.set_cookies_none)
        remove.isEnabled = has; remove.alpha = if (has) 1f else 0.5f
        update.isEnabled = !updating && !State.busy()
        update.alpha = if (update.isEnabled) 1f else 0.5f
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != 20 || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        val err = Cookies.import(this, uri)
        if (err == null) State.cookiesSaved = true
        Toast.makeText(this, err ?: getString(R.string.common_cookies_imported), Toast.LENGTH_LONG).show()
        refresh()
    }

    // Keep the old yt-dlp if the update fails.
    private fun updateTools() {
        if (updating) return
        updating = true; refresh()
        version.text = getString(R.string.set_updating)
        thread {
            val msg = Tools.update(this).message
            runOnUiThread { updating = false; version.text = msg; refresh() }
        }
    }
}
