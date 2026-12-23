package com.panthercode.tether

import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.graphics.drawable.GradientDrawable
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Barra con flecha de volver, contenido que se desliza si no cabe y botones abajo. */
fun Screen.page(title: String, body: LinearLayout.() -> Unit, foot: LinearLayout.() -> Unit = {}): View = a.col {
    setBackgroundColor(BG)
    put(context.row {
        put(context.iconBtn(R.drawable.i_back, "Volver") { a.back() }, 48, 48)
        put(context.text(title, 20f, INK, 600), WRAP_CONTENT, l = 4)
    }.pad(8, 8, 8, 8), h = 64)
    put(ScrollView(context).apply { isFillViewport = true; addView(context.col(body)) }, h = 0, weight = 1f)
    put(context.col(foot).pad(24, 12, 24, 20))
}
fun LinearLayout.heading(t: String, p: String) {
    put(context.text(t, 30f, INK, 700).apply { setLineSpacing(0f, 1.05f); letterSpacing = -.02f }, l = 24, r = 24)
    put(context.text(p, 16f, MUT), l = 24, r = 24, t = 10)
}

class Welcome(a: Main) : Screen(a) {
    override val bar get() = if (dark) SOFT else GOLD
    override fun build() = a.col {
        setBackgroundColor(bar)
        put(ImageView(context).apply { setImageResource(if (dark) R.drawable.hero_n else R.drawable.hero); scaleType = ImageView.ScaleType.CENTER_CROP }, h = 0, weight = 1f)
        put(context.col {
            background = android.graphics.drawable.GradientDrawable().apply { setColor(BG); val r = context.dp(28).toFloat(); cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f) }
            put(context.text("De tu móvil al suyo", 32f, INK, 700).apply { letterSpacing = -.02f })
            put(context.text("Los mensajes van directos y cifrados. Sin número de teléfono, sin correo y sin contraseñas.", 16f, MUT), t = 12)
            put(context.button("Empezar") { a.go(Profile(a, true)) }, t = 28)
            put(context.button("Ya tenía cuenta", Kind.PLAIN) { a.go(Recover(a)) }, t = 6)
        }.pad(24, 28, 24, 16))
    }
}

class Profile(a: Main, private val first: Boolean) : Screen(a) {
    private lateinit var av: TextView
    private lateinit var less: View
    private lateinit var name: EditText
    override fun refresh(onion: String?) { av.face(app, name.text.toString(), ME, YEL); less.visibility = if (app.pics.face(ME) != null) View.VISIBLE else View.INVISIBLE }
    override fun build(): View {
        name = a.field("Tu nombre", app.db.get("name") ?: "").apply {
            isSingleLine = true; filters = arrayOf(InputFilter.LengthFilter(40)); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            typeface = Font.of(a, 400); id = R.id.campo
        }
        return page("", {
            heading("¿Cómo te llamas?", "Solo lo verá la gente que añadas. Puedes cambiarlo cuando quieras.")
            av = context.avatar("", YEL, 132)
            put(FrameLayout(context).apply {
                addView(av, FrameLayout.LayoutParams(context.dp(132), context.dp(132), Gravity.CENTER))
                addView(context.icon(R.drawable.i_cam, ONBTN).apply {
                    background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(BTN); setStroke(context.dp(4), BG) }; pad(14, 14, 14, 14)
                }, FrameLayout.LayoutParams(context.dp(52), context.dp(52), Gravity.BOTTOM or Gravity.END))
                contentDescription = "Poner una foto"; setOnClickListener { a.pickFace() }
            }, 144, 136, t = 24, g = Gravity.CENTER_HORIZONTAL)
            less = context.text("Quitar foto", 15f, INK, 500).apply { gravity = Gravity.CENTER; background = press(null, context.dp(22).toFloat()); setOnClickListener { app.pics.setMine(null) } }
            put(less, 140, 44, t = 4, g = Gravity.CENTER_HORIZONTAL)
            name.addTextChangedListener(object : android.text.TextWatcher {
                override fun afterTextChanged(s: android.text.Editable) { av.face(app, s.toString(), ME, YEL) }
                override fun beforeTextChanged(s: CharSequence?, x: Int, y: Int, z: Int) {}
                override fun onTextChanged(s: CharSequence?, x: Int, y: Int, z: Int) {}
            })
            put(context.text("Tu nombre", 15f, INK, 500), t = 12, l = 24, r = 24)
            put(name, h = 56, t = 8, l = 24, r = 24)
        }, {
            put(context.button(if (first) "Continuar" else "Guardar") {
                val n = name.text.toString().trim()
                if (n.isEmpty()) { a.say("Escribe un nombre"); return@button }
                app.db.set("name", cleanName(n))
                if (!first) { a.back(); return@button }
                if (app.db.get("seed") == null) app.db.set("seed", app.seed.create().hex())
                a.go(if (app.db.get("recovered") == "1") Permits(a) else Words(a, true))
            })
        })
    }
}

class Words(a: Main, private val first: Boolean) : Screen(a) {
    override val secret = true
    override fun build() = page("", {
        heading("Apunta estas palabras", "Si pierdes el móvil, con ellas recuperas tu cuenta. Guárdalas en papel y no se las des a nadie.")
        val words = app.seed.words(app.db.get("seed")!!.unhex())
        put(context.col {
            background = round(YEL, context.dp(20).toFloat())
            words.withIndex().chunked(2).forEachIndexed { n, pair ->
                put(context.row {
                    pair.forEachIndexed { k, (i, w) ->
                        put(context.row {
                            background = round(CARD, context.dp(12).toFloat())
                            put(context.text("${i + 1}", 14f, MUT), 24)
                            put(context.text(w, 17f, INK, 500).oneLine(), 0, weight = 1f)
                        }.pad(12, 0, 8, 0), 0, 44, 1f, l = if (k == 1) 8 else 0)
                    }
                }, t = if (n > 0) 8 else 0)
            }
        }.pad(10, 10, 10, 10), l = 24, r = 24, t = 20)
    }, { put(context.button(if (first) "Ya las tengo apuntadas" else "Hecho") { if (first) a.go(Permits(a)) else a.back() }) })
}

class Permits(a: Main) : Screen(a) {
    override fun build() = page("", {
        heading("Para que te lleguen los mensajes", "Necesitamos que des permiso a dos cosas.")
        fun item(i: Int, t: String, d: String) = put(context.row {
            gravity = Gravity.TOP
            put(context.icon(i).apply { background = round(SOFT, context.dp(16).toFloat()); pad(13, 13, 13, 13) }, 52, 52)
            put(context.col { put(context.text(t, 18f, INK, 600)); put(context.text(d, 16f, MUT), t = 4) }, 0, weight = 1f, l = 16)
        }, l = 24, r = 24, t = 28)
        item(R.drawable.i_bell, "Avisos", "Para que el móvil suene cuando alguien te escriba.")
        item(R.drawable.i_bat, "Batería sin límite", "Así Android no cierra la app cuando la pantalla está apagada. Gasta algo más de batería.")
    }, {
        fun done(ask: Boolean) { app.startLink(); a.root(Chats(a)); if (ask) a.askAlerts() }
        put(context.button("Dar permiso") { done(true) }); put(context.button("Ahora no", Kind.PLAIN) { done(false) }, t = 6)
    })
}

class Recover(a: Main) : Screen(a) {
    override val secret = true
    override fun build(): View {
        val f = a.field("tus palabras…").apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            typeface = Font.of(a, 400); isSingleLine = false; gravity = Gravity.TOP; pad(16, 14, 16, 14)
        }
        return page("", {
            heading("Recupera tu cuenta", "Escribe tus 12 palabras en orden, separadas por espacios.")
            put(f, h = 160, l = 24, r = 24, t = 24)
            put(context.text("Recuperas tu dirección. Los mensajes y los contactos se quedaron en el otro móvil: tendrás que volver a añadirlos. No uses la misma cuenta en dos móviles a la vez.", 15f, MUT), l = 24, r = 24, t = 14)
        }, {
            put(context.button("Recuperar") {
                val e = app.seed.entropy(f.text.toString())
                if (e == null) { a.say("Hay alguna palabra mal o falta alguna. Revísalas."); return@button }
                app.db.set("seed", e.hex()); app.db.set("recovered", "1"); a.go(Profile(a, true))
            })
        })
    }
}
