package com.panthercode.tether

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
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
    val now: () -> Long = System::currentTimeMillis,
) {
    interface Events {
        fun changed(onion: String?)
        fun message(c: Contact, m: Msg)
        fun request(r: Request)
        fun friend(c: Contact)
        /** El otro acaba de dar señales de vida. */
        fun seen(onion: String)
    }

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
        St.FRIEND -> store.pending(c.onion).isNotEmpty()
        else -> false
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
            St.FRIEND -> for (m in store.pending(onion)) {
                val r = send(onion, JSONObject().put("t", "msg").put("from", me()).put("id", m.id).put("at", m.at).put("body", m.body)
                    .put("name", myName).put("mac", mac(c.key, "msg", me(), onion, m.id, m.at.toString(), m.body, myName)))
                if (!r.optBoolean("ok")) throw IOException("no lo ha aceptado")
                store.markSent(onion, m.id)
                on.seen(onion); on.changed(onion)
            }
        }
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
