package app.fetchly.android

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Small UI kit: same look as the web app (graphite neutrals, tennis-ball accent, Readex Pro). Light and dark follow the system. */

fun Context.dp(v: Int) = (v * resources.displayMetrics.density).toInt()
fun Context.col(id: Int) = getColor(id)

private var family: Typeface? = null

/** The app font in one weight (400, 500 or 600). */
fun Context.font(weight: Int): Typeface {
    val base = family ?: (try { resources.getFont(R.font.readex) } catch (_: Exception) { Typeface.DEFAULT }).also { family = it }
    return Typeface.create(base, weight, false)
}

fun Context.shape(fill: Int, radius: Int = 10, stroke: Int = 0, strokeColor: Int = 0) = GradientDrawable().apply {
    setColor(fill); cornerRadius = dp(radius).toFloat()
    if (stroke > 0) setStroke(dp(stroke), strokeColor)
}

fun Context.label(s: String, size: Float = 15f, color: Int = R.color.text, bold: Boolean = false, selectable: Boolean = false) =
    TextView(this).apply {
        text = s; textSize = size; setTextColor(col(color)); setLineSpacing(0f, 1.15f)
        typeface = font(if (bold) 500 else 400)
        if (selectable) setTextIsSelectable(true)
    }

enum class Kind { PRIMARY, TONAL, GHOST, QUIET, DANGER }

fun Context.button(text: String, kind: Kind = Kind.TONAL, height: Int = 48, onClick: () -> Unit) = Button(this).apply {
    this.text = text; isAllCaps = false; textSize = 15f; minHeight = 0; minimumHeight = 0; minWidth = 0
    typeface = font(500); setPadding(dp(12), 0, dp(12), 0)
    stateListAnimator = null; elevation = 0f
    val (fill, fg, stroke) = when (kind) {
        Kind.PRIMARY -> Triple(col(R.color.accent), col(R.color.on_accent), 0)
        Kind.TONAL -> Triple(col(R.color.tonal_bg), col(R.color.tonal_text), 0)
        Kind.GHOST -> Triple(col(R.color.card), col(R.color.text), col(R.color.border))
        Kind.QUIET -> Triple(0, col(R.color.muted), 0)
        Kind.DANGER -> Triple(col(R.color.card), col(R.color.err_text), col(R.color.err_border))
    }
    setTextColor(fg)
    val base = shape(fill, 10, if (stroke != 0) 1 else 0, stroke)
    background = RippleDrawable(ColorStateList.valueOf(0x33808080), base, shape(0xFFFFFFFF.toInt(), 10))
    layoutParams = LinearLayout.LayoutParams(-1, dp(height))
    setOnClickListener { onClick() }
}

/** A white (or dark) rounded card. Pass tone colors to make it red, green or amber. */
fun Context.card(bg: Int = R.color.card, border: Int = R.color.border, pad: Int = 16) = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
    setPadding(dp(pad), dp(pad), dp(pad), dp(pad))
    background = shape(col(bg), 16, 1, col(border))
}

fun Context.tintCard(v: LinearLayout, bg: Int, border: Int) {
    v.background = shape(col(bg), 16, 1, col(border))
}

/** Progress line with the ball at its head. A line thinner than 10 dp has no ball. Follows the reading direction. */
class BallBar(ctx: Context) : View(ctx) {
    var progress = 0
        set(v) { val p = v.coerceIn(0, 100); if (p != field) { field = p; invalidate() } }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val box = RectF()

    override fun getAccessibilityClassName(): CharSequence = "android.widget.ProgressBar"

    override fun onDraw(c: Canvas) {
        val h = height.toFloat()
        val ball = h >= context.dp(10)
        val line = if (ball) context.dp(4).toFloat() else h
        val r = if (ball) h / 2 else 0f
        val head = r + (width - 2 * r) * progress / 100f
        val top = (h - line) / 2
        c.save()
        if (layoutDirection == LAYOUT_DIRECTION_RTL) c.scale(-1f, 1f, width / 2f, 0f)
        paint.style = Paint.Style.FILL
        paint.color = context.col(R.color.track)
        box.set(0f, top, width.toFloat(), top + line); c.drawRoundRect(box, line / 2, line / 2, paint)
        paint.color = context.col(R.color.grass)
        box.set(0f, top, head, top + line); c.drawRoundRect(box, line / 2, line / 2, paint)
        if (ball) {
            c.rotate(head / r * 57.3f, head, h / 2)   // it rolls as far as it travels
            paint.color = context.col(R.color.ball); c.drawCircle(head, h / 2, r, paint)
            paint.style = Paint.Style.STROKE; paint.strokeWidth = r * 0.17f; paint.color = context.col(R.color.on_accent)
            for (side in intArrayOf(-1, 1)) {   // the two seams
                val x = head + side * r * 1.45f
                box.set(x - r, h / 2 - r, x + r, h / 2 + r)
                c.drawArc(box, if (side < 0) -46f else 134f, 92f, false, paint)
            }
        }
        c.restore()
    }
}

fun Context.progressBar() = BallBar(this)

/** One row of choices with one picked, like the web app's segments. */
fun Context.segmented(names: List<String>, picked: Int, onPick: (Int) -> Unit) = LinearLayout(this).apply {
    orientation = LinearLayout.HORIZONTAL
    background = shape(col(R.color.tonal_bg), 10); setPadding(dp(4), dp(4), dp(4), dp(4))
    names.forEachIndexed { i, n ->
        val on = i == picked
        addView(label(n, 14f, if (on) R.color.text else R.color.muted, bold = true).apply {
            gravity = Gravity.CENTER; maxLines = 1; isSelected = on; isFocusable = true
            background = RippleDrawable(ColorStateList.valueOf(0x33808080),
                if (on) shape(col(R.color.picked), 6, 1, col(R.color.border)) else null, shape(0xFFFFFFFF.toInt(), 6))
            setOnClickListener { onPick(i) }
        }, LinearLayout.LayoutParams(0, dp(40), 1f))
    }
}

/** A text field in the app's look. */
fun Context.field(hintText: String, size: Float = 15f) = android.widget.EditText(this).apply {
    hint = hintText; setHintTextColor(col(R.color.muted)); setTextColor(col(R.color.text)); typeface = font(400)
    setSingleLine(); textSize = size; setPadding(dp(12), 0, dp(12), 0)
    background = shape(col(R.color.card), 10, 1, col(R.color.border))
}

fun Context.check(textRes: Int) = android.widget.CheckBox(this).apply {
    text = getString(textRes); textSize = 15f; typeface = font(400); setTextColor(col(R.color.text)); minHeight = dp(48)
}

fun LinearLayout.add(v: View, top: Int = 0, w: Int = -1, h: Int = -2): View {
    addView(v, LinearLayout.LayoutParams(w, h).apply { topMargin = (top * resources.displayMetrics.density).toInt() })
    return v
}

/** Page column inside a scroll view that stays clear of the status bar, nav bar and keyboard. */
fun Activity.page(box: LinearLayout): ScrollView {
    box.setPadding(dp(20), dp(12), dp(20), dp(28))
    return ScrollView(this).apply {
        isFillViewport = true
        addView(box)
        setOnApplyWindowInsetsListener { v, ins ->
            if (Build.VERSION.SDK_INT >= 30) {
                val b = ins.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
                v.setPadding(0, b.top, 0, b.bottom)
            } else {
                @Suppress("DEPRECATION")
                v.setPadding(0, ins.systemWindowInsetTop, 0, ins.systemWindowInsetBottom)
            }
            ins
        }
    }
}

/** Top bar for the inner screens: Back button on the left, title next to it. */
fun Activity.topBar(title: String): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
    addView(button(getString(R.string.common_back), Kind.GHOST, 40) { finish() }.apply { setPadding(dp(16), 0, dp(16), 0) },
        LinearLayout.LayoutParams(-2, dp(40)))
    addView(label(title, 22f, bold = true), LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(14) })
}
