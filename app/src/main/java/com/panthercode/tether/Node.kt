package com.panthercode.tether

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.UUID

/** Cada petición es una trama: 4 bytes de longitud y un JSON. La respuesta, igual. */
object Wire {
    const val MAX = 64 * 1024
    fun write(o: DataOutputStream, j: JSONObject) {
        val b = j.toString().toByteArray()
        if (b.size > MAX) throw IOException("trama demasiado grande")
        o.writeInt(b.size); o.write(b); o.flush()
    }
    fun read(i: DataInputStream): JSONObject {
        val n = i.readInt()
        if (n < 2 || n > MAX) throw IOException("trama no válida")
        val b = ByteArray(n); i.readFully(b)
        return try { JSONObject(String(b)) } catch (e: Exception) { throw IOException("no es JSON") }
    }
}

/** Una conexión abierta con otro móvil. */
interface Pipe : java.io.Closeable {
    val input: DataInputStream
    val output: DataOutputStream
    fun ask(j: JSONObject): JSONObject { Wire.write(output, j); return Wire.read(input) }
}

fun hashOf(i: InputStream): String {
    val d = MessageDigest.getInstance("SHA-256"); val b = ByteArray(64 * 1024)
    while (true) { val n = i.read(b); if (n < 0) break; d.update(b, 0, n) }
    return d.digest().hex()
}

/** El nombre lo elige el otro: fuera rutas, puntos al principio y caracteres raros. */
fun cleanFile(s: String): String {
    val n = s.substringAfterLast('/').substringAfterLast('\\').filter { !it.isISOControl() && it !in "<>:\"|?*" && it !in '\u202a'..'\u202e' && it !in '\u2066'..'\u2069' }.trim().trimStart('.')
    val ext = extOf(n); val base = if (ext.isEmpty()) n else n.dropLast(ext.length + 1)
    return (base.take(80) + if (ext.isEmpty()) "" else ".$ext").ifEmpty { "archivo" }
}
fun extOf(n: String) = n.substringAfterLast('.', "").takeIf { Regex("[A-Za-z0-9]{1,8}").matches(it) } ?: ""

data class Invite(val onion: String, val token: String, val name: String, val inPerson: Boolean) {
    fun link() = "tether://add/$onion/$token?n=" + URLEncoder.encode(name, "UTF-8") + if (inPerson) "&p=1" else ""

    companion object {
        private val re = Regex("tether://add/([a-z2-7]{56})/([0-9a-f]{32})(?:\\?n=([^&\\s]*)(&p=1)?)?")
        fun parse(s: String): Invite? {
            val m = re.find(s) ?: return null
            val n = try { URLDecoder.decode(m.groupValues[3], "UTF-8") } catch (e: Exception) { "" }
            return Invite(m.groupValues[1], m.groupValues[2], cleanName(n), m.groupValues[4].isNotEmpty())
        }
    }
}

fun cleanName(s: String) = s.filter { !it.isISOControl() }.trim().take(40).ifEmpty { "Sin nombre" }

/**
 * La lógica de la app, sin red ni pantallas (por eso se puede probar sola).
 *
 * Tor garantiza que quien contesta en una dirección es su dueño, pero NO dice quién llama.
 * Así que al hacerse contactos cada uno manda su mitad de una clave a la dirección del otro:
 * quien mienta sobre su dirección nunca recibe la mitad que le falta. Con esa clave se firma
 * (HMAC) todo lo que viene después. El cifrado de punta a punta lo pone el servicio oculto de Tor.
 */
class Node(
    val store: Store,
    val me: () -> String,
    val send: (String, JSONObject) -> JSONObject,
    val on: Events,
    val open: (String) -> Pipe = { throw IOException("sin conexión directa") },
    /** Carpeta privada donde se guardan las fotos y los archivos. */
    val dir: File? = null,
    val now: () -> Long = System::currentTimeMillis,
) {
    interface Events {
        fun changed(onion: String?)
        fun message(c: Contact, m: Msg)
        fun request(r: Request)
        fun friend(c: Contact)
        /** El otro acaba de dar señales de vida. */
        fun seen(onion: String)
        /** Ha cambiado su foto de perfil (null: la ha quitado). */
        fun face(onion: String, jpeg: ByteArray?) {}
        /** Mi foto de perfil, ya reducida. */
        fun myFace(): ByteArray? = null
        /** Recado de una llamada. Devuelve el motivo si no se puede atender. */
        fun call(c: Contact, op: String, id: String, video: Boolean, sdp: String): String? = "bad"
        fun arriving(onion: String, id: String, name: String, done: Long, size: Long) {}
    }

    /** Móviles con una versión de Tether que aún no entiende fotos ni archivos. Se vuelve a mirar cada 10 minutos. */
    private val old = java.util.concurrent.ConcurrentHashMap<String, Long>()
    fun isOld(onion: String) = (old[onion] ?: 0) > now() - 600_000L

    private val myFace get() = store.get("face") ?: ""
    private fun owesFace(c: Contact) = c.sentFace != myFace && !isOld(c.onion)

    private val myName get() = store.get("name") ?: ""

    fun invite(inPerson: Boolean): Invite {
        val t = randomBytes(16).hex()
        store.addToken(t, now() + 24 * 3600_000L)
        return Invite(me(), t, myName, inPerson)
    }

    enum class Added { OK, SELF, ALREADY }

    @Synchronized fun add(i: Invite): Added {
        if (i.onion == me()) return Added.SELF
        val c = store.contact(i.onion)
        if (c != null && c.state == St.FRIEND && !i.inPerson) return Added.ALREADY
        store.save(Contact(i.onion, i.name, St.ASKING, c?.key ?: "", randomBytes(32).hex(), "", i.token, c?.muted ?: false, i.inPerson))
        on.changed(i.onion)
        return Added.OK
    }

    @Synchronized fun accept(onion: String) {
        val r = store.requests().find { it.onion == onion } ?: return
        val c = store.contact(onion)
        store.save(Contact(onion, r.name, St.ACCEPTING, c?.key ?: "", randomBytes(32).hex(), r.theirs, "", c?.muted ?: false, c?.inPerson ?: false))
        store.removeRequest(onion)
        on.changed(onion)
    }

    @Synchronized fun reject(onion: String) { store.removeRequest(onion); on.changed(onion) }

    @Synchronized fun write(onion: String, body: String): Msg {
        val m = Msg(onion, UUID.randomUUID().toString(), true, body, now(), sent = false, read = true)
        store.addMsg(m); on.changed(onion)
        return m
    }

    fun hasWork(c: Contact) = when (c.state) {
        St.ASKING, St.ACCEPTING -> true
        St.FRIEND -> owesFace(c) || store.pending(c.onion).any { it.kind == Msg.TEXT }
        else -> false
    }

    fun hasFiles(c: Contact) = c.state == St.FRIEND && !isOld(c.onion) && store.pending(c.onion).any { it.kind != Msg.TEXT }

    @Synchronized fun writeFile(onion: String, kind: Int, name: String, f: File, hash: String): Msg {
        val m = Msg(onion, UUID.randomUUID().toString(), true, if (kind == Msg.PHOTO) "Foto" else cleanFile(name), now(), false, true, kind, f.length(), hash, f.path)
        store.addMsg(m); on.changed(onion)
        return m
    }

    /**
     * Manda las fotos y archivos pendientes. Van por su propia conexión para no frenar los mensajes,
     * y si se corta siguen por donde iban.
     */
    fun deliverFiles(onion: String, step: (Msg, Long) -> Unit) {
        val c = store.contact(onion) ?: return
        if (c.state != St.FRIEND) return
        for (m in store.pending(onion)) {
            if (m.kind == Msg.TEXT) continue
            val f = File(m.path)
            if (f.length() != m.size) { store.removeMsg(onion, m.id); on.changed(onion); continue }
            open(onion).use { p ->
                step(m, 0)
                val r = p.ask(JSONObject().put("t", "file").put("from", me()).put("id", m.id).put("at", m.at).put("kind", m.kind).put("file", m.body)
                    .put("size", m.size).put("hash", m.hash).put("mac", mac(c.key, "file", me(), onion, m.id, m.at.toString(), m.kind.toString(), m.body, m.size.toString(), m.hash)))
                if (!r.optBoolean("ok")) {
                    if (r.optString("e") == "bad") { old[onion] = now(); on.changed(onion); return }
                    throw IOException("no lo ha aceptado: ${r.optString("e")}")
                }
                if (!r.optBoolean("done")) {
                    var n = r.optLong("have").coerceIn(0, m.size)
                    f.inputStream().use { i ->
                        i.channel.position(n); val b = ByteArray(32 * 1024)
                        while (n < m.size) {
                            val k = i.read(b); if (k < 0) throw IOException("el archivo ha cambiado")
                            p.output.write(b, 0, k); n += k; step(m, n)
                        }
                    }
                    p.output.flush()
                    if (!Wire.read(p.input).optBoolean("ok")) throw IOException("no ha llegado bien")
                }
            }
            store.markSent(onion, m.id); on.seen(onion); on.changed(onion)
        }
    }

    /** Atiende una visita entera. */
    fun serve(i: DataInputStream, o: DataOutputStream) {
        val j = Wire.read(i)
        if (j.optString("t") == "file") fetch(j, i, o) else Wire.write(o, receive(j))
    }

    private val fetching = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    private fun fetch(j: JSONObject, i: DataInputStream, o: DataOutputStream) {
        val from: String; val id: String; val at: Long; val kind: Int; val name: String; val size: Long; val hash: String; val c: Contact
        try {
            from = j.getString("from"); id = j.getString("id"); at = j.getLong("at"); kind = j.getInt("kind"); name = j.getString("file"); size = j.getLong("size"); hash = j.getString("hash")
            if (!ONION.matches(from) || !HALF.matches(hash) || (kind != Msg.PHOTO && kind != Msg.FILE)) return Wire.write(o, no("bad"))
            c = store.contact(from) ?: return Wire.write(o, no("who"))
            if (!checks(c, j, "file", from, me(), id, at.toString(), kind.toString(), name, size.toString(), hash)) return Wire.write(o, no("who"))
        } catch (e: org.json.JSONException) { return Wire.write(o, no("bad")) }
        val d = dir ?: return Wire.write(o, no("full"))
        if (size !in 1..MAX_FILE) return Wire.write(o, no("big"))
        if (store.hasMsg(from, id)) return Wire.write(o, ok().put("done", true))
        // El nombre en disco sale de una huella, nunca de lo que diga el otro.
        val tag = sha256("$from/$id/$hash".toByteArray()).hex()
        val part = File(d, "llega-$tag")
        if (d.usableSpace < size - part.length() + 30L * 1024 * 1024) return Wire.write(o, no("full"))
        if (!fetching.add(tag)) return Wire.write(o, no("busy"))
        try {
            if (part.length() > size) part.delete()
            var n = part.length()
            Wire.write(o, ok().put("have", n))
            java.io.FileOutputStream(part, true).use { w ->
                val b = ByteArray(32 * 1024)
                while (n < size) {
                    val k = i.read(b, 0, minOf(b.size.toLong(), size - n).toInt()); if (k < 0) throw IOException("se cortó")
                    w.write(b, 0, k); n += k; on.arriving(from, id, name, n, size)
                }
            }
            if (part.inputStream().use(::hashOf) != hash) { part.delete(); return Wire.write(o, no("hash")) }
            val clean = if (kind == Msg.PHOTO) "Foto" else cleanFile(name)
            val ext = if (kind == Msg.PHOTO) "jpg" else extOf(clean).lowercase()
            val f = File(d, tag + if (ext.isEmpty()) "" else ".$ext")
            if (!part.renameTo(f)) throw IOException("no se pudo guardar")
            val m = Msg(from, id, false, clean, minOf(at, now()), true, false, kind, size, hash, f.path)
            if (store.contact(from)?.state != St.FRIEND) { f.delete(); return Wire.write(o, no("who")) }
            if (store.addMsg(m)) on.message(c, m)
            Wire.write(o, ok())
            on.seen(from)
        } finally { fetching.remove(tag); on.arriving(from, id, name, -1, size); on.changed(from) }
    }

    /** Entrega lo que haya pendiente para un contacto. Lanza IOException si no se le encuentra. */
    fun deliver(onion: String) {
        val c = store.contact(onion) ?: return
        when (c.state) {
            St.ASKING -> {
                val r = send(onion, JSONObject().put("t", "hello").put("from", me()).put("name", myName).put("tok", c.token).put("k", c.mine))
                synchronized(this) {
                    val n = store.contact(onion) ?: return
                    if (n.state != St.ASKING || n.mine != c.mine) return   // mientras tanto ya aceptó
                    store.save(n.copy(state = if (r.optBoolean("ok")) St.WAITING else St.EXPIRED))
                }
                on.seen(onion); on.changed(onion)
            }
            St.ACCEPTING -> {
                val r = send(onion, JSONObject().put("t", "accept").put("from", me()).put("name", myName).put("k", c.mine)
                    .put("mac", mac(c.theirs, "accept", me(), onion, c.mine, myName)))
                val friend: Contact?
                synchronized(this) {
                    val n = store.contact(onion) ?: return
                    if (n.state != St.ACCEPTING || n.mine != c.mine) return
                    friend = if (r.optBoolean("ok")) n.copy(state = St.FRIEND, key = shared(c.mine, c.theirs, me(), onion)) else null
                    when {
                        friend != null -> store.save(friend)
                        n.key.isNotEmpty() -> store.save(n.copy(state = St.FRIEND))  // no era él: todo como estaba
                        else -> store.remove(onion)
                    }
                }
                on.seen(onion); on.changed(onion)
                if (friend != null) on.friend(friend)
            }
            St.FRIEND -> { for (m in store.pending(onion)) {
                if (m.kind != Msg.TEXT) continue
                val r = send(onion, JSONObject().put("t", "msg").put("from", me()).put("id", m.id).put("at", m.at).put("body", m.body)
                    .put("name", myName).put("mac", mac(c.key, "msg", me(), onion, m.id, m.at.toString(), m.body, myName)))
                if (!r.optBoolean("ok")) throw IOException("no lo ha aceptado")
                store.markSent(onion, m.id)
                on.seen(onion); on.changed(onion)
            }; if (owesFace(c)) sendFace(c) }
        }
    }

    private fun sendFace(c: Contact) {
        val h = myFace; val b = if (h.isEmpty()) null else on.myFace()
        val data = b?.let { B64.encode(it) } ?: ""; val at = now().toString()
        val r = send(c.onion, JSONObject().put("t", "face").put("from", me()).put("at", at).put("data", data).put("mac", mac(c.key, "face", me(), c.onion, at, data)))
        if (r.optBoolean("ok")) synchronized(this) { store.contact(c.onion)?.let { if (it.state == St.FRIEND) store.save(it.copy(sentFace = h)) } }
        else if (r.optString("e") == "bad") { old[c.onion] = now(); on.changed(c.onion) }
        else throw IOException("no ha aceptado la foto")
    }

    /** Recados para organizar una llamada: ring, answer, no, hang. La voz y la imagen no pasan por aquí. */
    fun call(onion: String, op: String, id: String, video: Boolean, sdp: String): JSONObject {
        val c = store.contact(onion) ?: throw IOException("no es un contacto")
        return send(onion, JSONObject().put("t", "call").put("from", me()).put("op", op).put("id", id).put("video", video).put("sdp", sdp)
            .put("mac", mac(c.key, "call", me(), onion, op, id, video.toString(), sdp)))
    }

    /** ¿Está ahí ahora mismo? */
    fun ping(onion: String): Boolean {
        val c = store.contact(onion) ?: return false
        if (c.state != St.FRIEND) return false
        val at = now().toString()
        return send(onion, JSONObject().put("t", "ping").put("from", me()).put("at", at).put("mac", mac(c.key, "ping", me(), onion, at))).optBoolean("ok")
    }

    fun receive(j: JSONObject): JSONObject = try {
        val from = j.getString("from")
        if (!ONION.matches(from) || from == me()) no("bad") else when (j.getString("t")) {
            "hello" -> hello(from, j)
            "accept" -> accepted(from, j)
            "msg" -> message(from, j)
            "face" -> {
                val c = store.contact(from); val data = j.getString("data")
                if (c == null || !checks(c, j, "face", from, me(), j.getString("at"), data)) no("who")
                else { on.face(from, if (data.isEmpty()) null else B64.decode(data)); on.changed(from); ok() }
            }
            "call" -> {
                val c = store.contact(from); val op = j.getString("op"); val id = j.getString("id"); val v = j.getBoolean("video"); val sdp = j.getString("sdp")
                if (c == null || !checks(c, j, "call", from, me(), op, id, v.toString(), sdp)) no("who")
                else { on.seen(from); on.call(c, op, id.take(64), v, sdp)?.let(::no) ?: ok() }
            }
            "ping" -> {
                val c = store.contact(from)
                if (c != null && checks(c, j, "ping", from, me(), j.getString("at"))) { on.seen(from); ok() } else no("who")
            }
            else -> no("bad")
        }
    } catch (e: Exception) { no("bad") }

    private fun hello(from: String, j: JSONObject): JSONObject {
        val k = j.getString("k"); if (!HALF.matches(k)) return no("bad")
        val r = Request(from, cleanName(j.optString("name")), k, now())
        var auto = false
        synchronized(this) {
            val c = store.contact(from)
            if (c?.state == St.BLOCKED) return no("tok")
            // Reintento porque se perdió nuestra respuesta.
            if (c?.theirs == k || store.requests().any { it.onion == from && it.theirs == k }) return ok()
            if (!store.useToken(j.getString("tok"), now())) return no("tok")
            store.saveRequest(r)
            // Los dos nos hemos añadido a la vez: acepta solo uno, el de dirección menor.
            auto = c != null && (c.state == St.ASKING || c.state == St.WAITING) && me() < from
        }
        if (auto) accept(from) else on.request(r)
        on.changed(from)
        return ok()
    }

    private fun accepted(from: String, j: JSONObject): JSONObject {
        val k = j.getString("k"); if (!HALF.matches(k)) return no("bad")
        val name = j.getString("name")
        val f: Contact
        synchronized(this) {
            val c = store.contact(from) ?: return no("who")
            if (c.mine.isEmpty() || !same(j.getString("mac"), mac(c.mine, "accept", from, me(), k, name))) return no("who")
            if (c.state == St.FRIEND && c.theirs == k) return ok()
            if (c.state != St.ASKING && c.state != St.WAITING) return no("who")
            f = c.copy(state = St.FRIEND, name = cleanName(name), theirs = k, token = "", key = shared(k, c.mine, from, me()))
            store.save(f); store.removeRequest(from)
        }
        on.seen(from); on.friend(f); on.changed(from)
        return ok()
    }

    private fun message(from: String, j: JSONObject): JSONObject {
        val c = store.contact(from) ?: return no("who")
        val id = j.getString("id"); val at = j.getLong("at"); val body = j.getString("body"); val name = j.getString("name")
        if (!checks(c, j, "msg", from, me(), id, at.toString(), body, name)) return no("who")
        // Una hora del futuro descolocaría la conversación.
        val m = Msg(from, id, false, body, minOf(at, now()), sent = true, read = false)
        if (store.addMsg(m)) {
            synchronized(this) {
                val n = store.contact(from)
                if (n != null && n.name != cleanName(name)) store.save(n.copy(name = cleanName(name)))
            }
            on.message(c, m)
        }
        on.seen(from); on.changed(from)
        return ok()
    }

    private fun checks(c: Contact, j: JSONObject, vararg parts: String): Boolean {
        if (c.state == St.BLOCKED) return false
        val got = j.getString("mac")
        if (c.key.isNotEmpty() && same(got, mac(c.key, *parts))) return true
        // Ya usa la clave nueva, pero su confirmación se perdió por el camino.
        return c.state == St.ACCEPTING && same(got, mac(shared(c.mine, c.theirs, me(), c.onion), *parts))
    }

    companion object {
        const val MAX_FILE = 100L * 1024 * 1024
        val ONION = Regex("[a-z2-7]{56}")
        private val HALF = Regex("[0-9a-f]{64}")
        private fun ok() = JSONObject().put("ok", true)
        private fun no(e: String) = JSONObject().put("ok", false).put("e", e)
        private fun same(a: String, b: String) = MessageDigest.isEqual(a.toByteArray(), b.toByteArray())

        /** Cada parte lleva delante su longitud, para que no se puedan mover trozos de una a otra. */
        fun mac(key: String, vararg parts: String): String {
            val o = ByteArrayOutputStream(); val d = DataOutputStream(o)
            parts.forEach { val b = it.toByteArray(); d.writeInt(b.size); d.write(b) }
            return hmac(key.unhex(), o.toByteArray()).hex()
        }

        fun shared(accepter: String, asker: String, accepterOnion: String, askerOnion: String) =
            mac(accepter + asker, "tether clave v1", accepterOnion, askerOnion)
    }
}

/** Base64 propio: java.util.Base64 no existe en Android 7 y android.util.Base64 no existe en las pruebas. */
object B64 {
    private const val A = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+-"
    fun encode(b: ByteArray): String {
        val s = StringBuilder(b.size * 4 / 3 + 4); var acc = 0; var n = 0
        for (x in b) { acc = (acc shl 8) or (x.toInt() and 255); n += 8; while (n >= 6) { n -= 6; s.append(A[(acc shr n) and 63]) }; acc = acc and ((1 shl n) - 1) }
        if (n > 0) s.append(A[(acc shl (6 - n)) and 63])
        return s.toString()
    }
    fun decode(s: String): ByteArray {
        val o = ByteArrayOutputStream(s.length); var acc = 0; var n = 0
        for (ch in s) { val v = A.indexOf(ch); require(v >= 0); acc = (acc shl 6) or v; n += 6; if (n >= 8) { n -= 8; o.write((acc shr n) and 255) }; acc = acc and ((1 shl n) - 1) }
        return o.toByteArray()
    }
}
