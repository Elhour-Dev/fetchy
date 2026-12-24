package app.fetchly.android

import android.content.Context
import java.io.File

/** An error whose text is already written for the user, in their language. */
class ShownError(message: String) : Exception(message)

/** Fit to size: makes a finished video small enough for an app with a file limit. Same numbers as the desktop app (fetchy/fit.py). */
object Fit {
    val LIMITS = listOf(10, 16, 25)   // MB
    private const val MIN_VIDEO_KBPS = 80
    private const val TRIES = 3
    private val heights = listOf(2500 to 1080, 1200 to 720, 600 to 480, 220 to 360)
    private val durationRe = Regex("Duration: (\\d+):(\\d\\d):(\\d\\d(?:\\.\\d+)?)")

    data class Plan(val video: Int, val audio: Int, val height: Int)

    /** Bitrates (kbps) and picture size that fill the limit, or null when the video is too long for it. */
    fun plan(limitMb: Int, seconds: Double): Plan? {
        val total = limitMb * 8000 * 0.95 / seconds   // 5% is left for the container
        val audio = if (total >= 500) 96 else if (total >= 250) 64 else 48
        val video = (total - audio).toInt()
        if (video < MIN_VIDEO_KBPS) return null
        return Plan(minOf(video, 8000), audio, heights.firstOrNull { video >= it.first }?.second ?: 240)
    }

    fun seconds(ffmpegText: String): Double = durationRe.find(ffmpegText)?.let {
        val (h, m, s) = it.destructured
        h.toInt() * 3600 + m.toInt() * 60 + s.toDouble()
    } ?: 0.0

    fun args(source: String, target: String, p: Plan): List<String> {
        val side = p.height   // the short side, so upright videos keep their detail
        return listOf(
            "-hide_banner", "-loglevel", "error", "-y", "-i", source,
            "-map", "0:v:0", "-map", "0:a:0?", "-map", "0:s?",
            "-vf", "scale=w='if(gt(iw,ih),-2,trunc(min($side,iw)/2)*2)':h='if(gt(iw,ih),trunc(min($side,ih)/2)*2,-2)'", "-fpsmax", "30",
            "-c:v", "libx264", "-preset", "veryfast", "-pix_fmt", "yuv420p",
            "-b:v", "${p.video}k", "-maxrate", "${p.video * 3 / 2}k", "-bufsize", "${p.video * 2}k",
            "-c:a", "aac", "-ac", "2", "-b:a", "${p.audio}k", "-c:s", "mov_text",
            "-movflags", "+faststart", "-progress", "pipe:1", "-nostats", target)
    }

    /** The ffmpeg that comes with the download tools. */
    private fun ffmpeg(ctx: Context, args: List<String>): Process {
        val packages = File(ctx.noBackupFilesDir, "youtubedl-android/packages")
        return ProcessBuilder(listOf(File(ctx.applicationInfo.nativeLibraryDir, "libffmpeg.so").absolutePath) + args)
            .redirectErrorStream(true)
            .apply { environment()["LD_LIBRARY_PATH"] = "$packages/python/usr/lib:$packages/ffmpeg/usr/lib" }
            .start().also { it.outputStream.close() }
    }

    /** A file under the limit: [source] itself when it already is, or a smaller copy that replaces it. */
    fun shrink(ctx: Context, source: File, limitMb: Int, onPercent: (Int) -> Unit, stopped: () -> Boolean): File {
        val limit = limitMb * 1_000_000L
        if (source.length() <= limit) return source
        val probe = ffmpeg(ctx, listOf("-hide_banner", "-i", source.absolutePath))
        val secs = seconds(probe.inputStream.bufferedReader().use { it.readText() })
        if (secs <= 0) throw ShownError(ctx.getString(R.string.fit_failed))
        var p = plan(limitMb, secs) ?: throw ShownError(ctx.getString(R.string.fit_too_long, limitMb))
        val small = File(source.parentFile, source.nameWithoutExtension + ".fit.mp4")
        repeat(TRIES) {
            val run = ffmpeg(ctx, args(source.absolutePath, small.absolutePath, p))
            val notes = ArrayList<String>()
            run.inputStream.bufferedReader().useLines { lines ->
                for (line in lines) {   // ffmpeg reports twice a second
                    if (stopped()) { run.destroy(); throw IllegalStateException("Cancelled") }
                    if (line.startsWith("out_time_us=")) line.substringAfter('=').trim().toLongOrNull()
                        ?.let { t -> onPercent((t / 10_000 / secs).toInt().coerceIn(0, 99)) }
                    else if (' ' in line.substringBefore('=')) notes.add(line)
                }
            }
            if (run.waitFor() != 0) {
                if (stopped()) throw IllegalStateException("Cancelled")
                android.util.Log.w("Fetchy", "ffmpeg: " + notes.takeLast(3).joinToString(" | "))
                throw ShownError(ctx.getString(R.string.fit_failed))
            }
            if (small.length() <= limit) {
                source.delete()
                val final = File(source.parentFile, source.nameWithoutExtension + ".mp4")
                if (!small.renameTo(final)) throw ShownError(ctx.getString(R.string.fit_failed))
                return final
            }
            p = p.copy(video = maxOf(MIN_VIDEO_KBPS / 2, (p.video * limit / small.length() * 0.95).toInt()))
        }
        throw ShownError(ctx.getString(R.string.fit_too_long, limitMb))
    }
}
