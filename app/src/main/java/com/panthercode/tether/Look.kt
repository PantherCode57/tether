package com.panthercode.tether

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Matrix
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.widget.ImageView

/** Una foto a pantalla completa. */
class Look(a: Main, private val m: Msg) : Screen(a) {
    override val bar get() = NAVY
    override val lightText = true
    override fun build(): View = a.col {
        setBackgroundColor(NAVY)
        put(context.row {
            put(context.iconBtn(R.drawable.i_back, "Volver", WHITE) { a.back() }, 48, 48)
            put(context.text("${day(m.at)}, ${hour(m.at)}", 16f, WHITE), 0, weight = 1f, l = 4)
            put(context.iconBtn(R.drawable.i_share, "Compartir", WHITE) { a.share(m) }, 48, 48)
            put(context.iconBtn(R.drawable.i_save, "Guardar en el móvil", WHITE) { a.save(m) }, 48, 48)
        }.pad(8, 8, 8, 8), h = 64)
        val z = Zoom(context).apply { contentDescription = "Foto" }
        put(z, h = 0, weight = 1f, g = Gravity.CENTER)
        app.look.execute { val b = app.pics.load(m.path, 1200); app.ui.post { if (b != null) z.setImageBitmap(b) else a.say("No se puede abrir esta foto") } }
    }
}

/** Pellizcar para ampliar, arrastrar para moverse y dos toques para volver. */
@SuppressLint("ClickableViewAccessibility", "AppCompatCustomView")
class Zoom(c: Context) : ImageView(c) {
    private val mx = Matrix(); private val v = FloatArray(9); private var fit = 1f
    private fun scale(): Float { mx.getValues(v); return v[Matrix.MSCALE_X] }
    init { scaleType = ScaleType.MATRIX }
    private val pinch = ScaleGestureDetector(c, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean { zoom(d.scaleFactor, d.focusX, d.focusY); return true }
    })
    private val drag = GestureDetector(c, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, x: Float, y: Float): Boolean { mx.postTranslate(-x, -y); settle(); return true }
        override fun onDoubleTap(e: MotionEvent): Boolean { if (scale() > fit * 1.1f) reset() else zoom(2.5f, e.x, e.y); return true }
    })
    override fun onTouchEvent(e: MotionEvent): Boolean { pinch.onTouchEvent(e); if (!pinch.isInProgress) drag.onTouchEvent(e); return true }
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { super.onSizeChanged(w, h, ow, oh); reset() }
    override fun setImageBitmap(b: android.graphics.Bitmap?) { super.setImageBitmap(b); reset() }
    private fun reset() {
        val d = drawable ?: return; if (width == 0) return
        fit = minOf(width.toFloat() / d.intrinsicWidth, height.toFloat() / d.intrinsicHeight); mx.setScale(fit, fit); settle()
    }
    private fun zoom(f: Float, x: Float, y: Float) { val s = scale(); val g = (s * f).coerceIn(fit, fit * 6) / s; mx.postScale(g, g, x, y); settle() }
    /** Que la foto no se pueda perder fuera de la pantalla. */
    private fun settle() {
        val d = drawable ?: return; val s = scale(); val w = d.intrinsicWidth * s; val h = d.intrinsicHeight * s
        fun fix(p: Float, size: Float, room: Int) = (if (size <= room) (room - size) / 2 else p.coerceIn(room - size, 0f)) - p
        mx.postTranslate(fix(v[Matrix.MTRANS_X], w, width), fix(v[Matrix.MTRANS_Y], h, height)); imageMatrix = mx
    }
}
