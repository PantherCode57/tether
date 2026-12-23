package com.panthercode.tether

import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import org.webrtc.RendererCommon
import org.webrtc.SurfaceViewRenderer

/** La pantalla de la llamada. */
class Talking(a: Main) : Screen(a) {
    override val bar get() = NAVY
    override val lightText = true
    private val calls get() = app.calls
    private val night = 0xFF2A3757.toInt()

    private lateinit var big: SurfaceViewRenderer
    private lateinit var small: SurfaceViewRenderer
    private lateinit var smallBox: View
    private lateinit var who: View
    private lateinit var title: TextView
    private lateinit var state: TextView
    private lateinit var pill: TextView
    private lateinit var flip: View
    private lateinit var keys: LinearLayout
    private lateinit var incoming: View
    private lateinit var ended: View
    private lateinit var sharing: View
    private var made = false

    private inner class Key(icon: Int, label: String, bg: Int, fg: Int, f: () -> Unit) {
        val img = a.icon(icon, fg).apply { background = round(bg, a.dp(29).toFloat()); pad(17, 17, 17, 17) }
        val txt = a.text(label, 13f, WHITE, 500).apply { gravity = Gravity.CENTER }
        val box = a.col { gravity = Gravity.CENTER_HORIZONTAL; put(img, 58, 58); put(txt, t = 7); isClickable = true; isFocusable = true; contentDescription = label; setOnClickListener { f() } }
        fun set(on: Boolean, icon: Int, label: String) {
            img.setImageResource(icon); img.setColorFilter(if (on) NAVY else WHITE); img.background = round(if (on) WHITE else night, a.dp(29).toFloat())
            txt.text = label; box.contentDescription = label
        }
    }
    private lateinit var kMic: Key
    private lateinit var kLoud: Key
    private lateinit var kCam: Key
    private lateinit var kScreen: Key

    override fun build(): View = FrameLayout(a).apply {
        setBackgroundColor(NAVY)
        big = SurfaceViewRenderer(a).apply { init(Peer.egl.eglBaseContext, null); setEnableHardwareScaler(true) }
        small = SurfaceViewRenderer(a).apply { init(Peer.egl.eglBaseContext, null); setZOrderMediaOverlay(true); setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FILL); setEnableHardwareScaler(true) }
        made = true
        val all = { FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT) }
        addView(big, all().apply { gravity = Gravity.CENTER; bottomMargin = a.dp(128) })
        who = a.col {
            gravity = Gravity.CENTER
            put(FrameLayout(context).apply {
                background = round(night, context.dp(92).toFloat())
                addView(context.avatar(calls.name, tone(calls.onion), 136).apply { face(app, calls.name, calls.onion) }, FrameLayout.LayoutParams(context.dp(136), context.dp(136), Gravity.CENTER))
            }, 184, 184)
            title = context.text(calls.name, 32f, WHITE, 700).apply { gravity = Gravity.CENTER }; put(title, t = 24, l = 24, r = 24)
            state = context.text("", 18f, 0xFFD3DBEA.toInt()).apply { gravity = Gravity.CENTER }; put(state, t = 8, l = 28, r = 28)
        }
        addView(who, all().apply { bottomMargin = a.dp(128) })
        pill = a.text("", 16f, WHITE, 500).apply { background = round(NAVY, a.dp(20).toFloat()); gravity = Gravity.CENTER; pad(16, 9, 16, 9) }
        addView(pill, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.START).apply { setMargins(a.dp(16), a.dp(16), 0, 0) })
        smallBox = FrameLayout(a).apply { setBackgroundColor(WHITE); pad(2, 2, 2, 2); addView(small, all()) }
        addView(smallBox, FrameLayout.LayoutParams(a.dp(100), a.dp(140), Gravity.TOP or Gravity.END).apply { setMargins(0, a.dp(16), a.dp(16), 0) })
        flip = a.iconBtn(R.drawable.i_flip, "Cambiar de cámara", WHITE, NAVY) { calls.flip() }
        addView(flip, FrameLayout.LayoutParams(a.dp(48), a.dp(48), Gravity.TOP or Gravity.END).apply { setMargins(0, a.dp(166), a.dp(16), 0) })

        sharing = a.row {
            background = round(BLUE, context.dp(24).toFloat())
            put(context.icon(R.drawable.i_screen, WHITE), 24, 24)
            put(context.text("Ve todo lo que haces en el móvil", 16f, WHITE, 500), 0, weight = 1f, l = 12, r = 10)
            put(context.text("Parar", 16f, NAVY, 600).apply { gravity = Gravity.CENTER; background = round(WHITE, context.dp(22).toFloat()); setOnClickListener { calls.unshare() } }, 84, 44)
        }.pad(18, 10, 10, 10)
        addView(sharing, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM).apply { setMargins(a.dp(16), 0, a.dp(16), a.dp(136)) })

        kMic = Key(R.drawable.i_mic, "Micro", night, WHITE) { calls.turnMic() }
        kLoud = Key(R.drawable.i_spk, "Altavoz", night, WHITE) { calls.turnLoud() }
        kCam = Key(R.drawable.i_vid, "Cámara", night, WHITE) { if (calls.cam) calls.camera(false) else a.withCamera { if (it) calls.camera(true) else a.say("Sin permiso de cámara no hay vídeo") } }
        kScreen = Key(R.drawable.i_screen, "Pantalla", night, WHITE) { if (calls.screen) calls.unshare() else a.askScreen() }
        keys = a.row { setBackgroundColor(NAVY); gravity = Gravity.CENTER; for (k in listOf(kMic, kLoud, kCam, kScreen, Key(R.drawable.i_hang, "Colgar", 0xFFD3293A.toInt(), WHITE) { calls.hang() })) put(k.box, 0, weight = 1f) }.pad(8, 16, 8, 20)
        addView(keys, FrameLayout.LayoutParams(MATCH_PARENT, a.dp(128), Gravity.BOTTOM))

        incoming = a.col {
            put(context.row {
                put(Key(R.drawable.i_hang, "Rechazar", 0xFFD3293A.toInt(), WHITE) { calls.decline() }.box, 0, weight = 1f)
                put(Key(if (calls.video) R.drawable.i_vid else R.drawable.i_tel, "Contestar", GOLD, NAVY) { a.pickUp(calls.video) }.box, 0, weight = 1f)
            })
            if (calls.video) put(context.button("Contestar solo con voz", Kind.PLAIN) { a.pickUp(false) }.apply { background = press(round(night, context.dp(27).toFloat()), context.dp(27).toFloat(), true); ((this as LinearLayout).getChildAt(0) as TextView).setTextColor(WHITE) }, t = 22)
        }.pad(24, 0, 24, 32)
        addView(incoming, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM))

        ended = a.col {
            val o = calls.onion; val v = calls.video
            put(context.button("Volver a llamar", Kind.YELLOW) { calls.close(); a.call(o, v) })
            put(context.button("Escribirle", Kind.PLAIN) { calls.close(); a.root(Chats(a)); a.go(Chat(a, o)) }.apply { ((this as LinearLayout).getChildAt(0) as TextView).setTextColor(WHITE) }, t = 6)
        }.pad(24, 0, 24, 20)
        addView(ended, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM))
    }

    private val tick = object : Runnable { override fun run() { clock(); app.ui.postDelayed(this, 1000) } }
    private fun clock() {
        val n = if (calls.since > 0) (System.currentTimeMillis() - calls.since) / 1000 else 0
        val t = if (calls.status.isNotEmpty()) calls.status else if (n >= 3600) "%d:%02d:%02d".format(n / 3600, n / 60 % 60, n % 60) else "%02d:%02d".format(n / 60, n % 60)
        state.text = if (calls.trouble == Calls.NOLINK) "Una de las dos redes no deja llamar directo. Prueba a cambiar de wifi a datos. Los mensajes siguen funcionando." else if (calls.s == Calls.S.LIVE && !calls.theirMic) "$t\nTiene el micro apagado" else t
        pill.text = "${calls.name}  $t"
    }

    private val change: () -> Unit = { draw() }
    override fun show() { calls.listeners.add(change); tick.run(); draw() }
    override fun hide() { calls.listeners.remove(change); app.ui.removeCallbacks(tick); calls.peer?.let { it.theirs.to = null; it.mine.to = null } }
    override fun gone() { if (made) { made = false; big.release(); small.release() } }

    private fun View.see(v: Boolean) { visibility = if (v) View.VISIBLE else View.GONE }

    private fun draw() {
        val c = calls
        if (c.s == Calls.S.IDLE) { if (a.top === this) a.leaveCall(); return }
        val live = c.s == Calls.S.LIVE; val seeing = live && c.theirView != "nada"
        c.peer?.let { it.theirs.to = big; it.mine.to = small }
        big.setScalingType(if (c.theirView == "pantalla") RendererCommon.ScalingType.SCALE_ASPECT_FIT else RendererCommon.ScalingType.SCALE_ASPECT_FILL)
        big.see(seeing); who.see(!seeing); pill.see(seeing); smallBox.see(c.cam && c.busy); flip.see(c.cam && c.busy); small.see(c.cam && c.busy); sharing.see(c.screen)
        title.text = if (c.trouble == Calls.NOLINK) c.trouble else c.name
        title.textSize = if (c.trouble == Calls.NOLINK) 26f else 32f
        kMic.set(!c.mic, if (c.mic) R.drawable.i_mic else R.drawable.i_mute, if (c.mic) "Micro" else "Apagado")
        kLoud.set(c.loud, R.drawable.i_spk, "Altavoz"); kCam.set(c.cam, R.drawable.i_vid, "Cámara"); kScreen.set(c.screen, R.drawable.i_screen, "Pantalla")
        kScreen.box.alpha = if (live) 1f else .4f; kScreen.box.isEnabled = live
        keys.see(c.busy && c.s != Calls.S.RINGING); incoming.see(c.s == Calls.S.RINGING); ended.see(c.s == Calls.S.OVER && c.trouble.isNotEmpty())
        view?.keepScreenOn = c.s == Calls.S.RINGING || c.cam || seeing
        clock()
    }
}
