package com.panthercode.tether

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

const val INK = 0xFF17213B.toInt()
const val YEL = 0xFFFFD84D.toInt()
const val BLU = 0xFF2F4FD0.toInt()
const val SKY = 0xFFDFE9FF.toInt()
const val MUT = 0xFF4A546B.toInt()
const val RED = 0xFFB3261E.toInt()
const val WHITE = Color.WHITE

fun Context.dp(v: Number) = (v.toFloat() * resources.displayMetrics.density + .5f).toInt()

object Font {
    private val cache = HashMap<Int, Typeface>()
    fun of(c: Context, w: Int) = cache.getOrPut(w) { Typeface.createFromAsset(c.assets, "rubik$w.ttf") }
}

fun round(c: Int, r: Float) = GradientDrawable().apply { setColor(c); cornerRadius = r }
fun press(bg: Drawable?, r: Float, dark: Boolean = false): Drawable =
    RippleDrawable(ColorStateList.valueOf(if (dark) 0x33FFFFFF else 0x1F17213B), bg, round(WHITE, r))

fun Context.text(s: CharSequence, size: Float = 16f, color: Int = INK, weight: Int = 400) = TextView(this).apply {
    text = s; textSize = size; setTextColor(color); typeface = Font.of(context, weight); includeFontPadding = false
    setLineSpacing(0f, 1.2f)
}

fun Context.icon(id: Int, color: Int = INK) = ImageView(this).apply { setImageResource(id); setColorFilter(color); scaleType = ImageView.ScaleType.CENTER_INSIDE }

fun Context.iconBtn(id: Int, label: String, color: Int = INK, bg: Int? = null, f: () -> Unit) = icon(id, color).apply {
    contentDescription = label
    background = press(bg?.let { round(it, dp(26).toFloat()) }, dp(26).toFloat(), bg == INK)
    setOnClickListener { f() }
}

fun Context.col(f: LinearLayout.() -> Unit = {}) = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; f() }
fun Context.row(f: LinearLayout.() -> Unit = {}) = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; f() }

/** Medidas en dp; -1 y -2 son MATCH_PARENT y WRAP_CONTENT. */
fun LinearLayout.put(v: View, w: Int = MATCH_PARENT, h: Int = WRAP_CONTENT, weight: Float = 0f, l: Int = 0, t: Int = 0, r: Int = 0, b: Int = 0, g: Int = -1): View {
    val c = context
    addView(v, LinearLayout.LayoutParams(if (w < 0) w else c.dp(w), if (h < 0) h else c.dp(h), weight).apply {
        setMargins(c.dp(l), c.dp(t), c.dp(r), c.dp(b)); if (g >= 0) gravity = g
    })
    return v
}
fun View.pad(l: Int, t: Int, r: Int, b: Int) = apply { setPadding(context.dp(l), context.dp(t), context.dp(r), context.dp(b)) }

enum class Kind { DARK, SOFT, PLAIN, YELLOW }
fun Context.button(s: String, kind: Kind = Kind.DARK, icon: Int = 0, f: () -> Unit) = row {
    gravity = Gravity.CENTER
    val r = dp(27).toFloat()
    val fg = if (kind == Kind.DARK) WHITE else INK
    background = press(when (kind) { Kind.DARK -> round(INK, r); Kind.SOFT -> round(SKY, r); Kind.YELLOW -> round(YEL, r); Kind.PLAIN -> null }, r, kind == Kind.DARK)
    if (icon != 0) put(icon(icon, fg), 24, 24, r = 10)
    put(text(s, 17f, fg, 600), WRAP_CONTENT)
    minimumHeight = dp(54)
    contentDescription = s; isClickable = true; isFocusable = true
    setOnClickListener { f() }
}

private val tones = intArrayOf(0xFFFFC2B3.toInt(), 0xFFBFE3D2.toInt(), 0xFFD9CCFF.toInt(), 0xFFBCD4FF.toInt(), 0xFFFFE08A.toInt())
fun tone(onion: String) = tones[Math.floorMod(onion.hashCode(), tones.size)]

fun Context.avatar(name: String, color: Int, size: Int) = text(initial(name), size * .42f, INK, 600).apply {
    gravity = Gravity.CENTER; background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color) }
    setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, dp(size) * .42f)
    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
}
/** Pone la foto si la hay; si no, la inicial sobre su color. */
fun TextView.face(app: App, name: String, onion: String, color: Int = tone(onion)) {
    val b = app.pics.face(onion)
    if (b != null) { text = ""; background = android.graphics.drawable.BitmapDrawable(resources, b) }
    else { text = initial(name); background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color) } }
}
fun initial(name: String): String = name.trim().let { if (it.isEmpty()) "?" else String(Character.toChars(it.codePointAt(0))).uppercase() }

fun Context.field(hint: String, value: String = "") = EditText(this).apply {
    this.hint = hint; setText(value); textSize = 18f; setTextColor(INK); setHintTextColor(0xFF5B657C.toInt()); typeface = Font.of(context, 400)
    background = GradientDrawable().apply { setColor(WHITE); setStroke(dp(2), INK); cornerRadius = dp(16).toFloat() }
    pad(16, 0, 16, 0); minHeight = dp(56)
}

fun TextView.oneLine() = apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }

class Switch(c: Context, var on: Boolean, label: String, val f: (Boolean) -> Unit) : FrameLayout(c) {
    private val knob = View(c).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(WHITE) } }
    private val track = FrameLayout(c)
    init {
        addView(track, LayoutParams(c.dp(56), c.dp(32), Gravity.CENTER)); track.addView(knob, LayoutParams(c.dp(24), c.dp(24), Gravity.CENTER_VERTICAL))
        contentDescription = label; isClickable = true; isFocusable = true; draw(false)
        setOnClickListener { on = !on; draw(true); f(on) }
    }
    private fun draw(anim: Boolean) {
        track.background = round(if (on) BLU else 0xFF6B7488.toInt(), context.dp(16).toFloat())
        val x = context.dp(if (on) 28 else 4).toFloat()
        if (anim) knob.animate().translationX(x).setDuration(120).start() else knob.translationX = x
    }
    override fun onInitializeAccessibilityNodeInfo(i: android.view.accessibility.AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(i); i.className = "android.widget.Switch"; i.isCheckable = true
        @Suppress("DEPRECATION") i.isChecked = on
    }
}

fun bytes(n: Long): String = when { n < 1024 -> "$n B"; n < 1024 * 1024 -> "${n / 1024} KB"; else -> String.format(Locale("es", "ES"), "%.1f MB", n / 1048576.0) }

private val es = Locale("es", "ES")
fun hour(t: Long): String = SimpleDateFormat("HH:mm", es).format(Date(t))
private fun days(t: Long): Int {
    fun mid(x: Long) = Calendar.getInstance().apply { timeInMillis = x; set(Calendar.HOUR_OF_DAY, 12); set(Calendar.MINUTE, 0) }.timeInMillis
    return Math.round((mid(System.currentTimeMillis()) - mid(t)) / 86_400_000.0).toInt()
}
fun day(t: Long): String = when (days(t)) {
    0 -> "Hoy"; 1 -> "Ayer"; in 2..6 -> SimpleDateFormat("EEEE", es).format(Date(t)).replaceFirstChar { it.uppercase() }
    else -> SimpleDateFormat("d 'de' MMMM", es).format(Date(t))
}
fun short(t: Long): String = when (days(t)) { 0 -> hour(t); 1 -> "ayer"; in 2..6 -> SimpleDateFormat("EEEE", es).format(Date(t)); else -> SimpleDateFormat("d/M/yy", es).format(Date(t)) }
