package com.panthercode.tether

import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.journeyapps.barcodescanner.BarcodeCallback
import com.journeyapps.barcodescanner.BarcodeResult
import com.journeyapps.barcodescanner.BarcodeView
import com.journeyapps.barcodescanner.DefaultDecoderFactory

fun qr(s: String): Bitmap {
    val m = QRCodeWriter().encode(s, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 0, EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.L))
    val px = IntArray(m.width * m.height) { if (m[it % m.width, it / m.width]) NAVY else WHITE }
    return Bitmap.createBitmap(px, m.width, m.height, Bitmap.Config.ARGB_8888)
}

class Code(a: Main) : Screen(a) {
    private lateinit var img: ImageView
    private lateinit var wait: TextView
    private var made = false
    override fun build() = page("Añadir a alguien", {
        gravity = Gravity.CENTER_HORIZONTAL
        put(context.col {
            gravity = Gravity.CENTER_HORIZONTAL; background = round(YEL, context.dp(28).toFloat())
            put(FrameLayout(context).apply {
                background = round(WHITE, context.dp(20).toFloat()); pad(16, 16, 16, 16)
                img = ImageView(context).apply { contentDescription = "Tu código QR" }; addView(img, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
                wait = context.text("Preparando tu código…", 16f, NAVY).apply { gravity = Gravity.CENTER }; addView(wait, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            }, 248, 248)
            put(context.text(app.db.get("name") ?: "", 22f, INK, 700).apply { gravity = Gravity.CENTER }, t = 14)
        }.pad(20, 22, 20, 18), l = 24, r = 24)
        put(context.text("Enséñale este código a la otra persona, o escanea tú el suyo.", 16f, MUT).apply { gravity = Gravity.CENTER }, l = 24, r = 24, t = 16)
    }, {
        put(context.button("Escanear su código", Kind.DARK, R.drawable.i_scan) { a.withCamera { if (it) a.go(Scan(a)) else a.say("Sin permiso de cámara no se puede escanear") } })
        put(context.button("Mandar un enlace", Kind.SOFT, R.drawable.i_link) { a.go(Far(a)) }, t = 8)
        put(context.button("Tengo un enlace suyo", Kind.PLAIN) {
            val t = a.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.coerceToText(a)?.toString() ?: ""
            if (Invite.parse(t) == null) a.say("Copia primero el enlace que te han mandado y vuelve a tocar aquí") else a.join(t)
        }, t = 2)
    })
    override fun refresh(onion: String?) {
        if (made || app.db.get("onion").isNullOrEmpty()) return
        made = true; wait.visibility = View.GONE
        img.setImageDrawable(BitmapDrawable(a.resources, qr(app.node.invite(true).link())).apply { isFilterBitmap = false; setAntiAlias(false) })
    }
}

class Far(a: Main) : Screen(a) {
    private var link = ""
    private lateinit var t: TextView
    override fun build() = page("", {
        heading("Invita a alguien que está lejos", "Mándale este enlace por donde quieras. Al abrirlo, te llegará su petición.")
        put(context.col {
            background = round(SOFT, context.dp(20).toFloat())
            t = context.text("Preparando…", 17f, INK, 600); put(t)
            put(context.text("Vale para una sola persona y caduca en 24 horas.", 15f, MUT), t = 8)
        }.pad(20, 20, 20, 20), l = 24, r = 24, t = 24)
        put(context.row {
            gravity = Gravity.TOP; put(context.icon(R.drawable.i_lock), 22, 22)
            put(context.text("Nadie podrá escribirte hasta que tú le aceptes. La otra persona necesita tener Tether instalado.", 15f, MUT), 0, weight = 1f, l = 12)
        }, l = 24, r = 24, t = 20)
    }, {
        put(context.button("Compartir enlace") {
            if (link.isEmpty()) return@button
            a.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "Hablemos por Tether. Copia este enlace y, en la app, toca Añadir y «Tengo un enlace suyo»:\n$link"), "Compartir enlace"))
        })
        put(context.button("Copiar", Kind.SOFT) { if (link.isNotEmpty()) { copy(a, "Enlace de Tether", link); a.say("Enlace copiado") } }, t = 8)
    })
    override fun refresh(onion: String?) {
        if (link.isNotEmpty() || app.db.get("onion").isNullOrEmpty()) return
        link = app.node.invite(false).link(); t.text = link.take(26) + "…" + link.substringBefore('?').takeLast(6)
    }
}

class Scan(a: Main) : Screen(a) {
    override val bar get() = NAVY
    override val lightText = true
    private lateinit var cam: BarcodeView
    override fun build(): View = a.col {
        setBackgroundColor(NAVY)
        put(context.row { put(context.iconBtn(R.drawable.i_back, "Volver", WHITE) { a.back() }, 48, 48); put(context.text("Escanear", 20f, WHITE, 600), WRAP_CONTENT, l = 4) }.pad(8, 8, 8, 8), h = 64)
        put(context.col {
            gravity = Gravity.CENTER
            cam = BarcodeView(context).apply { decoderFactory = DefaultDecoderFactory(listOf(BarcodeFormat.QR_CODE)) }
            put(FrameLayout(context).apply {
                clipToOutline = true; background = round(0xFF2A3757.toInt(), context.dp(28).toFloat())
                foreground = android.graphics.drawable.GradientDrawable().apply { setStroke(context.dp(6), GOLD); cornerRadius = context.dp(28).toFloat() }
                addView(cam, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            }, 288, 288)
            put(context.text("Apunta la cámara al código de la otra persona", 18f, WHITE).apply { gravity = Gravity.CENTER }, 280, t = 28)
        }, h = 0, weight = 1f)
        put(context.button("Enseñar mi código", Kind.YELLOW) { a.back() }, l = 24, r = 24, b = 20)
    }
    private var warned = 0L
    override fun show() {
        cam.resume()
        cam.decodeContinuous(object : BarcodeCallback {
            override fun barcodeResult(r: BarcodeResult) {
                val s = r.text ?: return
                if (Invite.parse(s) == null) { if (System.currentTimeMillis() - warned > 4000) { warned = System.currentTimeMillis(); a.say("Ese código no es de Tether") }; return }
                cam.stopDecoding(); if (!a.join(s)) a.back()
            }
        })
    }
    override fun hide() { cam.stopDecoding(); cam.pause() }
}

class Prefs(a: Main) : Screen(a) {
    private lateinit var status: TextView
    private lateinit var dot: View
    override fun build() = page("Ajustes", {
        val n = app.db.get("name") ?: ""
        put(context.row {
            background = press(round(YEL, context.dp(24).toFloat()), context.dp(24).toFloat())
            put(context.avatar(n, CARD, 60).apply { face(app, n, ME, CARD) }, 60, 60)
            put(context.col { put(context.text(n, 20f, INK, 700).oneLine()); put(context.text("Nombre y foto", 15f), t = 2) }, 0, weight = 1f, l = 14)
            put(context.icon(R.drawable.i_next), 22, 22)
            setOnClickListener { view = null; a.go(Profile(a, false)) }
        }.pad(16, 16, 16, 16), l = 16, r = 16, b = 12)
        line(R.drawable.i_scan, "Mi código", "Para que te añadan") { a.go(Code(a)) }
        line(R.drawable.i_key, "Palabras de seguridad", "Para recuperar tu cuenta") { a.go(Words(a, false)) }
        line(R.drawable.i_bell, "Avisos", "", Switch(context, app.on("avisos"), "Avisos") { app.turn("avisos", it); if (it) a.askAlerts() })
        line(R.drawable.i_bat, "Recibir con la pantalla apagada", "Gasta algo más de batería", Switch(context, app.on("fondo"), "Recibir con la pantalla apagada") { app.turn("fondo", it); if (it) a.askBattery() })
        val names = arrayOf("Como el móvil", "Claro", "Oscuro"); val now = (app.db.get("tema") ?: "0").toInt()
        line(R.drawable.i_moon, "Modo noche", names[now]) {
            a.dialog().setTitle("Modo noche").setSingleChoiceItems(names, now) { d, i -> d.dismiss(); app.db.set("tema", "$i"); a.paint() }.show()
        }
        put(context.text("Tether ${BuildConfig.VERSION_NAME} · versión de pruebas", 14f, MUT).apply { gravity = Gravity.CENTER }, t = 16)
    }, {
        put(context.row {
            background = round(SOFT, context.dp(18).toFloat())
            dot = View(context); put(dot, 12, 12); status = context.text("", 16f, INK, 500); put(status, 0, weight = 1f, l = 12)
        }.pad(16, 16, 16, 16))
    })
    override fun refresh(onion: String?) {
        val (t, c) = when (app.tor) { Tor.State.READY -> "Listo para recibir mensajes" to BLU; Tor.State.STARTING -> "Conectando a la red Tor…" to GOLD; Tor.State.OFF -> "Sin conexión" to RED }
        status.text = t; dot.background = round(c, a.dp(6).toFloat())
    }
}
