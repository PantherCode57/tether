package com.panthercode.tether

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.io.IOException

class NodeTest {
    /** Red de mentira: lleva cada trama a su dueño. */
    val net = HashMap<String, Node>(); var down = HashSet<String>(); var loseReply = false
    val silent = object : Node.Events {
        override fun changed(onion: String?) {}
        override fun message(c: Contact, m: Msg) {}
        override fun request(r: Request) {}
        override fun friend(c: Contact) {}
        override fun seen(onion: String) {}
    }
    fun addr(c: Char) = c.toString().repeat(56)
    fun node(c: Char, name: String) = Node(Mem().apply { set("name", name) }, { addr(c) }, { to, j ->
        if (to in down) throw IOException("apagado")
        val r = net[to]!!.receive(JSONObject(j.toString()))
        if (loseReply) { loseReply = false; throw IOException("se cortó") }
        r
    }, silent).also { net[addr(c)] = it }

    val a = node('a', "Ana"); val b = node('b', "Beto")
    fun pair() { b.add(a.invite(false)); b.deliver(addr('a')); a.accept(addr('b')); a.deliver(addr('b')) }

    @Test fun `dos personas se hacen contactos y se escriben`() {
        pair()
        assertEquals(St.FRIEND, a.store.contact(addr('b'))!!.state); assertEquals("Beto", a.store.contact(addr('b'))!!.name)
        assertEquals(St.FRIEND, b.store.contact(addr('a'))!!.state)
        assertEquals(a.store.contact(addr('b'))!!.key, b.store.contact(addr('a'))!!.key)
        a.write(addr('b'), "¡Hola! 😀"); a.deliver(addr('b')); b.write(addr('a'), "Buenas"); b.deliver(addr('a'))
        assertEquals("¡Hola! 😀", (b.store as Mem).ms[0].body); assertEquals("Buenas", (a.store as Mem).ms[1].body)
        assertTrue(a.ping(addr('b')))
    }

    @Test fun `si esta apagado el mensaje espera y sale despues`() {
        pair(); down.add(addr('b')); a.write(addr('b'), "uno"); a.write(addr('b'), "dos")
        assertThrows(IOException::class.java) { a.deliver(addr('b')) }
        assertEquals(2, a.store.pending(addr('b')).size)
        down.clear(); a.deliver(addr('b'))
        assertEquals(listOf("uno", "dos"), (b.store as Mem).ms.map { it.body }); assertTrue(a.store.pending(addr('b')).isEmpty())
    }

    @Test fun `si se pierde la respuesta no se duplica`() {
        pair(); a.write(addr('b'), "una vez"); loseReply = true
        assertThrows(IOException::class.java) { a.deliver(addr('b')) }
        a.deliver(addr('b')); assertEquals(1, (b.store as Mem).ms.size)
    }

    @Test fun `el emparejamiento aguanta respuestas perdidas`() {
        b.add(a.invite(false)); loseReply = true
        assertThrows(IOException::class.java) { b.deliver(addr('a')) }
        b.deliver(addr('a')); assertEquals(1, a.store.requests().size)
        a.accept(addr('b')); loseReply = true
        assertThrows(IOException::class.java) { a.deliver(addr('b')) }
        b.write(addr('a'), "ya te escribo"); b.deliver(addr('a'))
        assertEquals("ya te escribo", (a.store as Mem).ms[0].body)
        a.deliver(addr('b')); assertEquals(St.FRIEND, a.store.contact(addr('b'))!!.state)
    }

    @Test fun `la invitacion vale una vez`() {
        val i = a.invite(false); val c = node('c', "Caro")
        b.add(i); b.deliver(addr('a')); c.add(i); c.deliver(addr('a'))
        assertEquals(St.EXPIRED, c.store.contact(addr('a'))!!.state); assertEquals(1, a.store.requests().size)
    }

    @Test fun `la invitacion caduca`() {
        val old = Node(a.store, a.me, a.send, silent) { 0L }
        b.add(old.invite(false)); b.deliver(addr('a')); assertEquals(St.EXPIRED, b.store.contact(addr('a'))!!.state)
    }

    @Test fun `nadie puede hacerse pasar por otro`() {
        pair()
        val falso = JSONObject().put("t", "msg").put("from", addr('b')).put("id", "x").put("at", 1L).put("body", "soy Beto").put("name", "Beto").put("mac", "00".repeat(32))
        assertFalse(a.receive(falso).getBoolean("ok")); assertTrue((a.store as Mem).ms.isEmpty())
        // Con una invitación de verdad, un tercero dice ser Beto. Ana acepta, pero el Beto real lo rechaza.
        val key = a.store.contact(addr('b'))!!.key
        a.receive(JSONObject().put("t", "hello").put("from", addr('b')).put("name", "Beto").put("tok", a.invite(false).token).put("k", "11".repeat(32)))
        a.accept(addr('b')); a.deliver(addr('b'))
        assertEquals(St.FRIEND, a.store.contact(addr('b'))!!.state); assertEquals(key, a.store.contact(addr('b'))!!.key)
    }

    @Test fun `un mensaje cambiado por el camino no entra`() {
        pair(); val real = a.send; var body: JSONObject? = null
        val espia = Node(a.store, a.me, { _, j -> body = j; throw IOException() }, silent)
        espia.write(addr('b'), "quedamos a las 6"); runCatching { espia.deliver(addr('b')) }
        assertFalse(b.receive(JSONObject(body.toString()).put("body", "quedamos a las 9")).getBoolean("ok"))
        assertTrue(b.receive(JSONObject(body.toString())).getBoolean("ok")); assertNotNull(real)
    }

    @Test fun `añadirse los dos a la vez funciona`() {
        val ia = a.invite(true); val ib = b.invite(true); a.add(ib); b.add(ia)
        a.deliver(addr('b')); b.deliver(addr('a')); a.deliver(addr('b'))
        assertEquals(St.FRIEND, a.store.contact(addr('b'))!!.state); assertEquals(St.FRIEND, b.store.contact(addr('a'))!!.state)
        assertEquals(a.store.contact(addr('b'))!!.key, b.store.contact(addr('a'))!!.key); assertTrue(b.store.requests().isEmpty())
    }

    @Test fun `un bloqueado no entra`() {
        pair(); a.store.save(a.store.contact(addr('b'))!!.copy(state = St.BLOCKED)); b.write(addr('a'), "hola")
        assertThrows(IOException::class.java) { b.deliver(addr('a')) }; assertTrue((a.store as Mem).ms.isEmpty())
    }

    @Test fun `las doce palabras van y vuelven`() {
        val s = Seed(File("src/main/res/raw/palabras.txt").readLines().filter { it.isNotBlank() })
        repeat(300) { val e = s.create(); assertArrayEquals(e, s.entropy(s.words(e).joinToString(" "))) }
        val e = ByteArray(16); val w = s.words(e)
        assertEquals("ábaco", w[0]); assertEquals("abierto", w[11])   // vector oficial de BIP39 en español
        assertArrayEquals(e, s.entropy("  ABACO " + w.drop(1).joinToString("  ") + "\n"))
        assertNull(s.entropy(w.take(11).joinToString(" "))); assertNull(s.entropy(w.take(11).joinToString(" ") + " ábaco"))
        val k = Seed.onionKey(e); assertEquals(64, k.size); assertEquals(0, k[0].toInt() and 7); assertEquals(64, k[31].toInt() and 192)
    }

    @Test fun `el enlace se lee aunque venga con texto`() {
        val i = a.invite(false); assertEquals(i, Invite.parse("Añádeme: ${i.link()} , venga")); assertNull(Invite.parse("https://hola"))
    }
}
