package com.panthercode.tether

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.drawable.GradientDrawable
import android.text.InputFilter
import android.text.InputType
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
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

class Hold(v: View, val bind: (Any) -> Unit) : RecyclerView.ViewHolder(v)

class Chats(a: Main) : Screen(a) {
    private var items = emptyList<Any>()
    private lateinit var list: RecyclerView
    private lateinit var empty: View
    private lateinit var add: View
    private lateinit var status: TextView

    private val adapter = object : RecyclerView.Adapter<Hold>() {
        override fun getItemCount() = items.size
        override fun getItemViewType(p: Int) = if (items[p] is Request) 1 else 0
        override fun onBindViewHolder(h: Hold, p: Int) = h.bind(items[p])
        override fun onCreateViewHolder(p: ViewGroup, t: Int) = if (t == 1) requestRow() else chatRow()
    }

    override fun build(): View = FrameLayout(a).apply {
        setBackgroundColor(BG)
        addView(a.col {
            put(context.row {
                put(context.col {
                    put(context.text("Mensajes", 28f, INK, 700).apply { letterSpacing = -.02f })
                    status = context.text("", 14f, MUT); put(status, t = 2)
                }, 0, weight = 1f)
                put(context.iconBtn(R.drawable.i_gear, "Ajustes") { a.go(Prefs(a)) }, 48, 48)
            }.pad(20, 8, 8, 4), h = 76)
            list = RecyclerView(context).apply { layoutManager = LinearLayoutManager(context); adapter = this@Chats.adapter; itemAnimator = null; setHasFixedSize(true); clipToPadding = false; pad(0, 0, 0, 96) }
            put(list, h = 0, weight = 1f)
            empty = context.col {
                gravity = Gravity.CENTER
                put(ImageView(context).apply { setImageResource(if (dark) R.drawable.vacio_n else R.drawable.vacio) }, WRAP_CONTENT)
                put(context.text("Añade a tu primera persona", 24f, INK, 700).apply { gravity = Gravity.CENTER }, t = 20)
                put(context.text("Si está contigo, escanea su código. Si está lejos, mándale un enlace.", 16f, MUT).apply { gravity = Gravity.CENTER }, t = 10)
                put(context.button("Añadir a alguien") { a.go(Code(a)) }, t = 32)
            }.pad(24, 0, 24, 24)
            put(empty, h = 0, weight = 1f); empty.visibility = View.GONE
        }, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        add = context.button("Añadir", Kind.YELLOW, R.drawable.i_plus) { a.go(Code(a)) }.pad(18, 0, 24, 0)
        addView(add, FrameLayout.LayoutParams(WRAP_CONTENT, a.dp(58), Gravity.BOTTOM or Gravity.END).apply { setMargins(0, 0, a.dp(20), a.dp(20)) })
    }

    override fun refresh(onion: String?) {
        app.io.execute {
            val l = app.db.requests() + app.db.rows()
            app.ui.post {
                items = l; adapter.notifyDataSetChanged()
                list.visibility = if (l.isEmpty()) View.GONE else View.VISIBLE
                empty.visibility = if (l.isEmpty()) View.VISIBLE else View.GONE
                add.visibility = list.visibility
            }
        }
        status.text = when (app.tor) { Tor.State.READY -> "Listo para recibir"; Tor.State.STARTING -> "Conectando…"; Tor.State.OFF -> "Sin conexión" }
    }

    private fun full(v: View, h: Int) = v.apply { layoutParams = RecyclerView.LayoutParams(MATCH_PARENT, a.dp(h)) }

    private fun chatRow(): Hold {
        val av = a.avatar("", SKY, 52); val name = a.text("", 18f, INK, 600).oneLine(); val time = a.text("", 14f, MUT); val last = a.text("", 16f, MUT).oneLine()
        val wait = a.icon(R.drawable.i_clock, MUT)
        val n = a.text("", 14f, WHITE, 600).apply { gravity = Gravity.CENTER; background = round(BLUE, a.dp(12).toFloat()); minWidth = a.dp(24); pad(7, 0, 7, 0) }
        val v = a.row {
            background = press(null, 0f)
            put(av, 52, 52)
            put(context.col {
                put(context.row { put(name, 0, weight = 1f); put(time, WRAP_CONTENT, l = 8) })
                put(context.row { put(wait, 16, 16, r = 6); put(last, 0, weight = 1f); put(n, WRAP_CONTENT, 24, l = 8) }, h = 26, t = 3)
            }, 0, weight = 1f, l = 14)
        }.pad(20, 0, 20, 0)
        return Hold(full(v, 80)) { r ->
            r as Row
            av.face(app, r.c.name, r.c.onion); name.text = r.c.name
            time.text = r.last?.let { short(it.at) } ?: ""
            val m = r.last
            last.text = when {
                r.c.state == St.EXPIRED -> "El enlace ya no vale"
                r.c.state == St.ASKING -> "Mandando la petición…"
                r.c.state == St.WAITING -> "Esperando a que acepte"
                r.c.state == St.ACCEPTING -> "Conectando por primera vez…"
                m == null -> "Ya podéis escribiros"
                m.kind == Msg.CALL -> m.body
                m.mine -> "Tú: " + m.body.replace('\n', ' ')
                else -> m.body.replace('\n', ' ')
            }
            wait.visibility = if (m != null && m.mine && !m.sent) View.VISIBLE else View.GONE
            n.visibility = if (r.unread > 0) View.VISIBLE else View.GONE; n.text = "${r.unread}"
            last.setTextColor(if (r.unread > 0) INK else MUT); last.typeface = Font.of(a, if (r.unread > 0) 500 else 400)
            v.setOnClickListener { a.go(Chat(a, r.c.onion)) }
        }
    }

    private fun requestRow(): Hold {
        val name = a.text("", 17f, INK, 600).apply { maxLines = 2 }
        val v = a.row {
            background = press(round(YEL, a.dp(20).toFloat()), a.dp(20).toFloat())
            put(context.icon(R.drawable.i_plus), 28, 28)
            put(context.col { put(name); put(context.text("Toca para contestar", 15f, INK), t = 2) }, 0, weight = 1f, l = 14)
        }.pad(18, 0, 18, 0)
        val box = FrameLayout(a).apply { pad(16, 4, 16, 8); addView(v, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)) }
        return Hold(full(box, 88)) { r -> r as Request; name.text = "${r.name} quiere hablar contigo"; v.setOnClickListener { a.go(Ask(a, r)) } }
    }
}

class Ask(a: Main, private val r: Request) : Screen(a) {
    override fun build(): View = a.col {
        setBackgroundColor(BG); app.unnote("r" + r.onion)
        put(context.col {
            gravity = Gravity.CENTER
            put(context.avatar(r.name, tone(r.onion), 120), 120, 120)
            put(context.text("${r.name} quiere hablar contigo", 28f, INK, 700).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.05f) }, t = 28)
            put(context.text("Ha usado una invitación tuya. Acéptala solo si sabes quién es: el nombre lo ha escrito esa persona.", 16f, MUT).apply { gravity = Gravity.CENTER }, t = 12)
        }.pad(24, 0, 24, 0), h = 0, weight = 1f)
        put(context.col {
            put(context.button("Aceptar") { app.node.accept(r.onion); app.kick(r.onion); a.swap(Chat(a, r.onion)) })
            put(context.button("Rechazar", Kind.PLAIN) { app.node.reject(r.onion); a.back() }, t = 6)
        }.pad(24, 12, 24, 20))
    }
}

class Chat(a: Main, private val onion: String) : Screen(a) {
    private var items = emptyList<Any>()       // Msg o String (separador de día)
    private lateinit var list: RecyclerView
    private lateinit var name: TextView
    private lateinit var state: TextView
    private lateinit var av: TextView
    private lateinit var writer: View
    private lateinit var info: TextView
    private lateinit var input: EditText
    private lateinit var tel: View
    private lateinit var vid: View
    private var draft = ""
    override fun gone() { if (::input.isInitialized) draft = input.text.toString() }

    private val adapter = object : RecyclerView.Adapter<Hold>() {
        override fun getItemCount() = items.size
        override fun getItemViewType(p: Int) = when (val i = items[p]) { is Msg -> i.kind * 10 + if (i.mine) 1 else 0; else -> 2 }
        override fun onBindViewHolder(h: Hold, p: Int) = h.bind(items[p])
        override fun onCreateViewHolder(p: ViewGroup, t: Int) = when (t) { 2 -> dayRow(); 0, 1 -> bubble(t == 1); 10, 11 -> photo(t == 11); 30, 31 -> callRow(); else -> file(t == 21) }
    }

    override fun build(): View = a.col {
        setBackgroundColor(BG)
        av = context.avatar("", tone(onion), 44); name = context.text("", 18f, INK, 600).oneLine(); state = context.text("", 14f, MUT).oneLine()
        put(context.row {
            put(context.iconBtn(R.drawable.i_back, "Volver a mensajes") { a.back() }, 48, 48)
            put(context.row {
                background = press(null, context.dp(16).toFloat())
                put(av, 44, 44); put(context.col { put(name); put(state, t = 2) }, 0, weight = 1f, l = 12)
                setOnClickListener { a.go(Card(a, onion)) }
            }.pad(4, 0, 4, 0), 0, 56, 1f)
            tel = context.iconBtn(R.drawable.i_tel, "Llamar") { a.call(onion, false) }; put(tel, 46, 48)
            vid = context.iconBtn(R.drawable.i_vid, "Videollamada") { a.call(onion, true) }; put(vid, 46, 48)
        }.pad(4, 0, 4, 0), h = 68)
        list = RecyclerView(context).apply {
            setBackgroundColor(SKY); layoutManager = LinearLayoutManager(context).apply { stackFromEnd = true }
            adapter = this@Chat.adapter; itemAnimator = null; clipToPadding = false; pad(14, 12, 14, 12)
            addOnLayoutChangeListener { _, _, t, _, b, _, ot, _, ob -> if (b - t < ob - ot && items.isNotEmpty()) post { scrollToPosition(items.size - 1) } }
        }
        put(list, h = 0, weight = 1f)
        info = context.text("", 15f, WHITE).apply { background = round(BOX, context.dp(18).toFloat()); pad(16, 14, 16, 14) }
        put(FrameLayout(context).apply { setBackgroundColor(SKY); pad(14, 0, 14, 12); addView(info) })
        input = EditText(context).apply {
            hint = "Mensaje"; setText(draft); setHintTextColor(MUT); textSize = 17f; setTextColor(INK); typeface = Font.of(context, 400)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT
            typeface = Font.of(context, 400); maxLines = 5; filters = arrayOf(InputFilter.LengthFilter(4000)); background = round(FIELD, context.dp(26).toFloat())
            pad(20, 10, 20, 10); minHeight = context.dp(52); id = R.id.campo
        }
        writer = context.row {
            gravity = Gravity.BOTTOM
            put(context.iconBtn(R.drawable.i_clip, "Enviar foto o archivo", f = ::attach), 48, 52); put(input, 0, weight = 1f, l = 4); put(context.iconBtn(R.drawable.i_send, "Enviar", ONBTN, BTN, ::send), 52, 52, l = 8)
        }.pad(8, 10, 12, 12)
        put(writer)
    }

    private fun send() {
        val t = input.text.toString().trim(); if (t.isEmpty()) return
        input.setText("")
        app.io.execute { app.node.write(onion, t); app.kick(onion) }
    }

    private val beat = object : Runnable { override fun run() { app.ping(onion); app.ui.postDelayed(this, 40_000) } }
    override fun show() { app.openChat = onion; app.unnote(onion); beat.run(); app.kick(onion) }
    override fun hide() { app.openChat = null; app.ui.removeCallbacks(beat) }

    override fun refresh(onion: String?) {
        if (onion != null && onion != this.onion) return
        app.io.execute {
            val c = app.db.contact(this.onion); val ms = app.db.messages(this.onion); if (app.openChat == this.onion) app.db.markRead(this.onion)
            for (m in ms) if (m.kind == Msg.PHOTO && !ratio.containsKey(m.path)) ratio[m.path] = app.pics.size(m.path)
            val moving = ms.mapNotNull { app.going[it.id] }.toString() + app.node.isOld(this.onion)
            val l = ArrayList<Any>(ms.size + 8); var d = ""
            for (m in ms) { val x = day(m.at); if (x != d) { l.add(x); d = x }; l.add(m) }
            app.ui.post {
                if (c == null) { if (a.top === this) a.back(); return@post }
                val grew = l.size != items.size
                if (l != items) { items = l; adapter.notifyDataSetChanged(); if (grew && l.isNotEmpty()) list.scrollToPosition(l.size - 1) }
                else if (moving != wasMoving) adapter.notifyDataSetChanged()
                wasMoving = moving
                name.text = c.name; av.face(app, c.name, c.onion)
                val p = app.presence(c.onion); val waiting = ms.any { it.mine && !it.sent }
                state.text = if (c.state == St.FRIEND) p else if (c.state == St.BLOCKED) "Bloqueado" else "Aún no sois contactos"
                tel.visibility = if (c.state == St.FRIEND) View.VISIBLE else View.GONE; vid.visibility = tel.visibility
                writer.visibility = if (c.state == St.FRIEND) View.VISIBLE else View.GONE
                val t = when (c.state) {
                    St.ASKING -> "Buscando el móvil de ${c.name}. Si lo tiene apagado, la petición le llegará cuando los dos estéis conectados."
                    St.WAITING -> "A ${c.name} le ha llegado tu petición. Cuando la acepte, podréis escribiros."
                    St.ACCEPTING -> "Conectando con ${c.name}. La primera vez puede tardar un minuto."
                    St.EXPIRED -> "Esa invitación ya se usó o ha caducado. Pide a ${c.name} otra nueva."
                    St.BLOCKED -> "Has bloqueado a ${c.name}."
                    else -> app.coming[c.onion] ?: if (app.node.isOld(c.onion) && ms.any { it.mine && !it.sent && it.kind != Msg.TEXT }) "${c.name} tiene que actualizar Tether para recibir fotos y archivos. Se enviarán solos cuando lo haga." else if (waiting && p == "Sin conexión ahora") "Tu mensaje está guardado aquí. Saldrá solo cuando ${c.name} vuelva a tener conexión, si tu móvil también está encendido." else ""
                }
                info.text = t; (info.parent as View).visibility = if (t.isEmpty()) View.GONE else View.VISIBLE
            }
        }
    }

    private val ratio = java.util.concurrent.ConcurrentHashMap<String, Pair<Int, Int>>()
    private var wasMoving = ""

    private fun attach() {
        val d = android.app.Dialog(a)
        fun pick(i: Int, t: String, f: () -> Unit) = a.row {
            put(context.icon(i).apply { background = round(SOFT, context.dp(24).toFloat()); pad(12, 12, 12, 12) }, 48, 48)
            put(context.text(t, 18f, INK, 500), 0, weight = 1f, l = 16)
            background = press(null, 0f); isClickable = true; setOnClickListener { d.dismiss(); f() }
        }.pad(20, 0, 20, 0)
        d.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        d.setContentView(a.col {
            val r = context.dp(28).toFloat(); background = GradientDrawable().apply { setColor(BG); cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f) }
            put(pick(R.drawable.i_photo, "Elegir de la galería") { a.pickPhotos(onion) }, h = 68)
            put(pick(R.drawable.i_cam, "Hacer una foto") { a.takePhoto(onion) }, h = 68)
            put(pick(R.drawable.i_file, "Archivo") { a.pickFile(onion) }, h = 68)
            put(context.text("Hasta 100 MB. Por Tor, los archivos grandes tardan.", 14f, MUT), l = 20, r = 20, t = 6)
        }.pad(0, 14, 0, 22))
        d.window?.run { setBackgroundDrawable(android.graphics.drawable.ColorDrawable(0)); setLayout(MATCH_PARENT, WRAP_CONTENT); setGravity(Gravity.BOTTOM) }
        d.show()
    }

    private fun menu(m: Msg): Boolean {
        val pending = m.mine && !m.sent
        val o = arrayListOf<Pair<String, () -> Unit>>("Guardar en el móvil" to { a.save(m) }, "Compartir" to { a.share(m) })
        o.add((if (pending) "Cancelar el envío" else "Borrar de este móvil") to { if (app.going.containsKey(m.id)) app.stop.add(m.id); app.io.execute { app.db.removeMsg(m.onion, m.id); app.changed(m.onion) } })
        a.dialog().setItems(o.map { it.first }.toTypedArray()) { _, i -> o[i].second() }.show()
        return true
    }

    private fun frame(mine: Boolean, b: View) = a.col { pad(0, 4, 0, 4); layoutParams = RecyclerView.LayoutParams(MATCH_PARENT, WRAP_CONTENT); put(b, WRAP_CONTENT, g = if (mine) Gravity.END else Gravity.START) }
    private fun shape(mine: Boolean) = GradientDrawable().apply {
        val r = a.dp(20).toFloat(); val s = a.dp(6).toFloat(); setColor(if (mine) YEL else CARD)
        cornerRadii = if (mine) floatArrayOf(r, r, r, r, s, s, r, r) else floatArrayOf(r, r, r, r, r, r, s, s)
    }
    private fun foot(m: Msg) = (app.going[m.id]?.let { if (it >= 100) "Terminando…  " else "$it %  " } ?: "") + hour(m.at)
    private fun mark(v: ImageView, m: Msg) { v.setImageResource(if (m.sent) R.drawable.i_check else R.drawable.i_clock); v.contentDescription = if (m.sent) "Entregado" else "En espera" }

    private fun photo(mine: Boolean): Hold {
        val img = ImageView(a).apply { scaleType = ImageView.ScaleType.CENTER_CROP; background = round(SKY, a.dp(15).toFloat()); clipToOutline = true; contentDescription = "Foto" }
        val time = a.text("", 13f, MUT); val mk = a.icon(R.drawable.i_check)
        val b = a.col {
            background = shape(mine); put(img, 240, 180)
            put(context.row { put(time, WRAP_CONTENT); if (mine) put(mk, 15, 15, l = 4) }, WRAP_CONTENT, t = 5, r = 9, g = Gravity.END)
        }.pad(5, 5, 5, 7)
        return Hold(frame(mine, b)) { m ->
            m as Msg; time.text = foot(m); if (mine) mark(mk, m)
            val (w, h) = ratio[m.path] ?: (4 to 3)
            val dh = a.dp((240f * h / w).coerceIn(110f, 320f)); if (img.layoutParams.height != dh) { img.layoutParams.height = dh; img.requestLayout() }
            val c = app.pics.cached(m.path); img.tag = m.path; img.setImageBitmap(c)
            if (c == null) app.look.execute { val x = app.pics.thumb(m.path, a.dp(240)); app.ui.post { if (img.tag == m.path) img.setImageBitmap(x) } }
            b.setOnClickListener { a.go(Look(a, m)) }; b.setOnLongClickListener { menu(m) }
        }
    }

    private fun file(mine: Boolean): Hold {
        val name = a.text("", 16f, INK, 500).apply { maxLines = 3 }; val size = a.text("", 14f, MUT)
        val time = a.text("", 13f, MUT); val mk = a.icon(R.drawable.i_check)
        val b = a.col {
            background = shape(mine)
            put(context.row {
                put(context.icon(R.drawable.i_file).apply { background = round(if (mine) BG else SOFT, context.dp(14).toFloat()); pad(11, 11, 11, 11) }, 46, 46)
                put(context.col { put(name); put(size, t = 2) }, 0, weight = 1f, l = 12)
            }, 226)
            put(context.row { put(time, WRAP_CONTENT); if (mine) put(mk, 15, 15, l = 4) }, WRAP_CONTENT, t = 4, g = Gravity.END)
        }.pad(12, 12, 12, 8)
        return Hold(frame(mine, b)) { m ->
            m as Msg; name.text = if (m.body.length > 36) m.body.take(23) + "…" + m.body.takeLast(12) else m.body; size.text = bytes(m.size); time.text = foot(m); if (mine) mark(mk, m)
            b.setOnClickListener { a.openFile(m) }; b.setOnLongClickListener { menu(m) }
        }
    }

    private fun callRow(): Hold {
        val i = a.icon(R.drawable.i_tel); val t = a.text("", 15f, INK, 500)
        val v = a.row { background = press(round(SOFT, a.dp(18).toFloat()), a.dp(18).toFloat()); put(i, 18, 18); put(t, WRAP_CONTENT, l = 9) }.pad(14, 8, 16, 8)
        val box = a.col { pad(0, 5, 0, 5); layoutParams = RecyclerView.LayoutParams(MATCH_PARENT, WRAP_CONTENT); put(v, WRAP_CONTENT, g = Gravity.CENTER_HORIZONTAL) }
        return Hold(box) { m ->
            m as Msg; val bad = m.body.endsWith("perdida"); val film = m.body.startsWith("Video")
            t.text = "${m.body} · ${hour(m.at)}"; t.setTextColor(if (bad) RED else INK); i.setColorFilter(if (bad) RED else INK); i.setImageResource(if (film) R.drawable.i_vid else R.drawable.i_tel)
            v.setOnClickListener { a.call(onion, film) }
        }
    }

    private fun dayRow(): Hold {
        val t = a.text("", 14f, MUT).apply { gravity = Gravity.CENTER; pad(0, 8, 0, 8); layoutParams = RecyclerView.LayoutParams(MATCH_PARENT, WRAP_CONTENT) }
        return Hold(t) { t.text = it as String }
    }

    private fun bubble(mine: Boolean): Hold {
        val body = a.text("", 17f).apply { maxWidth = a.dp(236) }; val time = a.text("", 13f, MUT); val mark = a.icon(R.drawable.i_check)
        val b = a.col {
            val r = a.dp(20).toFloat(); val s = a.dp(6).toFloat()
            background = GradientDrawable().apply { setColor(if (mine) YEL else CARD); cornerRadii = if (mine) floatArrayOf(r, r, r, r, s, s, r, r) else floatArrayOf(r, r, r, r, r, r, s, s) }
            put(body, WRAP_CONTENT)
            put(context.row { put(time, WRAP_CONTENT); if (mine) put(mark, 15, 15, l = 4) }, WRAP_CONTENT, t = 4, g = Gravity.END)
        }.pad(14, 10, 14, 8)
        val box = a.col { pad(0, 4, 0, 4); layoutParams = RecyclerView.LayoutParams(MATCH_PARENT, WRAP_CONTENT); put(b, WRAP_CONTENT, g = if (mine) Gravity.END else Gravity.START) }
        return Hold(box) { m ->
            m as Msg; body.text = m.body; time.text = hour(m.at)
            if (mine) { mark.setImageResource(if (m.sent) R.drawable.i_check else R.drawable.i_clock); mark.contentDescription = if (m.sent) "Entregado" else "En espera" }
            b.setOnLongClickListener { copy(a, "Mensaje", m.body); a.say("Mensaje copiado"); true }
        }
    }
}

fun copy(a: Main, label: String, s: String) = a.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(label, s))

fun LinearLayout.line(i: Int, t: String, d: String, end: View? = null, f: (() -> Unit)? = null) = put(context.row {
    minimumHeight = context.dp(68)
    put(context.icon(i), 24, 24)
    put(context.col { put(context.text(t, 17f, INK, 500)); if (d.isNotEmpty()) put(context.text(d, 14f, MUT), t = 2) }, 0, weight = 1f, l = 16, r = 12)
    if (end is Switch) put(end, 56, 48) else put(end ?: context.icon(R.drawable.i_next), 20, 20)
    if (f != null) { background = press(null, 0f); setOnClickListener { f() } }
}.pad(20, 10, 20, 10))

class Card(a: Main, private val onion: String) : Screen(a) {
    override val bar get() = tone(onion)
    private lateinit var state: TextView
    override fun build(): View {
        val c = app.db.contact(onion) ?: return View(a)
        return a.col {
            setBackgroundColor(BG)
            put(context.col {
                setBackgroundColor(tone(onion)); gravity = Gravity.CENTER_HORIZONTAL
                put(context.iconBtn(R.drawable.i_back, "Volver") { a.back() }, 48, 48, g = Gravity.START)
                put(context.avatar(c.name, CARD, 96).apply { face(app, c.name, onion, CARD) }, 96, 96)
                put(context.text(c.name, 28f, INK, 700).apply { gravity = Gravity.CENTER }, t = 16)
                state = context.text("", 16f).apply { gravity = Gravity.CENTER }; put(state, t = 4)
            }.pad(8, 8, 8, 20))
            put(android.widget.ScrollView(context).apply { addView(context.col {
            if (c.state == St.FRIEND) put(context.row {
                fun quick(i: Int, t: String, f: () -> Unit) = context.col { gravity = Gravity.CENTER; background = press(round(SOFT, context.dp(20).toFloat()), context.dp(20).toFloat()); put(context.icon(i), 24, 24); put(context.text(t, 15f, INK, 500).apply { gravity = Gravity.CENTER }, t = 6); setOnClickListener { f() } }
                put(quick(R.drawable.i_tel, "Llamar") { a.call(onion, false) }, 0, 74, 1f); put(quick(R.drawable.i_vid, "Vídeo") { a.call(onion, true) }, 0, 74, 1f, l = 10)
            }.pad(20, 16, 20, 0))
            put(context.col {
                line(R.drawable.i_bell, "Avisos", "Suena cuando te escribe", Switch(context, !c.muted, "Avisos de ${c.name}") { v -> app.db.contact(onion)?.let { app.db.save(it.copy(muted = !v)) } })
                line(R.drawable.i_lock, if (c.inPerson) "Añadido con su código" else "Añadido por enlace",
                    if (c.inPerson) "Lo escaneaste de su pantalla" else "Asegúrate de que es quien dice ser", if (c.inPerson) context.icon(R.drawable.i_check, BLU) else View(context))
            }.pad(0, 12, 0, 8))
            }) }, h = 0, weight = 1f)
            put(context.col {
                if (c.state == St.BLOCKED) put(context.button("Desbloquear", Kind.SOFT) { app.db.save(c.copy(state = if (c.key.isEmpty()) St.EXPIRED else St.FRIEND)); a.back() })
                else {
                    put(context.button("Escribir") { a.back() })
                    put(red("Bloquear a ${c.name}") {
                        sure("¿Bloquear a ${c.name}?", "No podrá escribirte y desaparecerá de tu lista.", "Bloquear") { app.db.contact(onion)?.let { app.db.save(it.copy(state = St.BLOCKED)) }; a.root(Chats(a)) }
                    }, h = 46, t = 4)
                }
                put(red("Borrar conversación y contacto") {
                    sure("¿Borrar a ${c.name}?", "Se borran sus mensajes de este móvil y no se pueden recuperar.", "Borrar") { app.db.remove(onion); app.pics.setFace(onion, null); a.root(Chats(a)) }
                }, h = 46)
            }.pad(24, 8, 24, 12))
        }
    }
    private fun red(t: String, f: () -> Unit) = a.text(t, 16f, RED, 500).apply { gravity = Gravity.CENTER; background = press(null, a.dp(23).toFloat()); setOnClickListener { f() } }
    private fun sure(t: String, d: String, ok: String, f: () -> Unit) { a.dialog().setTitle(t).setMessage(d).setPositiveButton(ok) { _, _ -> f() }.setNegativeButton("Cancelar", null).show() }
    override fun refresh(onion: String?) { if (::state.isInitialized) state.text = app.presence(this.onion) }
}
