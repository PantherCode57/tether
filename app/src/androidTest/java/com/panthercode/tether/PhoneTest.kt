package com.panthercode.tether

import android.graphics.Bitmap
import android.graphics.Canvas
import android.util.Base64
import android.util.Log
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import java.io.File

@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class PhoneTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val app = inst.targetContext.applicationContext as App
    private val dir = File(app.getExternalFilesDir(null), "fotos").apply { mkdirs() }

    private fun until(sec: Int, what: String, f: () -> Boolean) {
        val end = System.currentTimeMillis() + sec * 1000L
        while (!f()) { if (System.currentTimeMillis() > end) fail("Tiempo agotado: $what"); Thread.sleep(300) }
    }

    private fun shot(sc: ActivityScenario<Main>, name: String, s: ((Main) -> Unit)? = null) {
        if (s != null) sc.onActivity(s)
        Thread.sleep(900)
        sc.onActivity { a ->
            val v = a.window.decorView; val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888); v.draw(Canvas(b))
            File(dir, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 90, it) }
        }
    }

    private val lu = "l".repeat(56); private val an = "a".repeat(56); private val pa = "p".repeat(56)

    @Test fun a_pantallas() {
        ActivityScenario.launch(Main::class.java).use { sc ->
            shot(sc, "01-bienvenida"); shot(sc, "02-perfil") { it.go(Profile(it, true)) }
            shot(sc, "03-recuperar") { it.back(); it.go(Recover(it)) }
            app.db.set("name", "Toni"); app.db.set("seed", app.seed.create().hex())
            shot(sc, "04-palabras") { it.back(); it.go(Words(it, true)) }
            shot(sc, "05-permisos") { it.go(Permits(it)) }
            shot(sc, "06-vacio") { it.root(Chats(it)) }
            val t = System.currentTimeMillis()
            app.db.save(Contact(lu, "Lucía", St.FRIEND, "11".repeat(32), "22".repeat(32), "33".repeat(32), inPerson = true))
            app.db.save(Contact(an, "Andrés", St.FRIEND, "11".repeat(32))); app.db.save(Contact(pa, "Papá", St.WAITING))
            app.db.addMsg(Msg(lu, "0", true, "¿Quedamos mañana?", t - 86_400_000, true, true))
            app.db.addMsg(Msg(lu, "1", false, "¡Hola! ¿Al final quedamos esta tarde?", t - 700_000, true, true))
            app.db.addMsg(Msg(lu, "2", true, "Sí, claro. ¿Dónde te viene mejor?", t - 600_000, true, true))
            app.db.addMsg(Msg(lu, "3", false, "En la plaza, donde la otra vez 😀", t - 500_000, true, false))
            app.db.addMsg(Msg(lu, "4", false, "¿Te viene bien a las seis?", t - 400_000, true, false))
            app.db.addMsg(Msg(an, "1", true, "Te he dejado las llaves en el buzón", t - 900_000, false, true))
            app.db.saveRequest(Request("c".repeat(56), "Carmen", "44".repeat(32), t))
            shot(sc, "07-mensajes") { it.root(Chats(it)) }
            shot(sc, "08-chat") { it.go(Chat(it, lu)) }
            shot(sc, "09-ficha") { it.go(Card(it, lu)) }
            app.missed[an] = t + 60_000
            shot(sc, "10-en-espera") { it.root(Chats(it)); it.go(Chat(it, an)) }
            shot(sc, "11-peticion") { it.root(Chats(it)); it.go(Ask(it, app.db.requests()[0])) }
            shot(sc, "12-ajustes") { it.root(Chats(it)); it.go(Prefs(it)) }
            if (app.db.get("onion") == null) app.db.set("onion", "z".repeat(56))
            shot(sc, "13-codigo") { it.go(Code(it)) }
            shot(sc, "14-enlace") { it.go(Far(it)) }
            sc.onActivity { it.back(); it.go(Profile(it, false)); it.back(); it.back(); it.back() }
            listOf(lu, an, pa).forEach { app.db.remove(it) }; app.db.removeRequest("c".repeat(56))
        }
    }

    /** Dos personas de verdad por la red Tor: la app y otra que vive en esta prueba. */
    @Test fun b_dos_personas_por_tor() {
        app.db.set("name", "Toni"); if (app.db.get("seed") == null) app.db.set("seed", app.seed.create().hex())
        val t0 = System.currentTimeMillis()
        ActivityScenario.launch(Main::class.java).use { sc ->
            until(240, "Tor listo") { app.tor == Tor.State.READY }
            Log.i(TAG, "PRUEBA tor listo en ${(System.currentTimeMillis() - t0) / 1000} s")
            val mem = Mem().apply { set("name", "Lucía") }; var lucia: Node? = null
            val srv = Tor.Server { lucia!!.receive(it) }
            val key = Seed.onionKey(app.seed.create())
            val addr = Tor.control!!.addOnion("ED25519-V3:" + Base64.encodeToString(key, Base64.NO_WRAP), mapOf(Tor.PORT to "127.0.0.1:${srv.port}")).getValue("onionAddress")
            lucia = Node(mem, { addr }, Tor::send, object : Node.Events {
                override fun changed(onion: String?) {}
                override fun message(c: Contact, m: Msg) {}
                override fun request(r: Request) {}
                override fun friend(c: Contact) {}
                override fun seen(onion: String) {}
            })
            fun retry(sec: Int, what: String, f: () -> Unit) = until(sec, what) { try { f(); true } catch (e: java.io.IOException) { Log.i(TAG, "PRUEBA reintento $what: ${e.message}"); Thread.sleep(3000); false } }

            val me = app.db.get("onion")!!
            assertTrue(Node.ONION.matches(me))
            lucia.add(Invite.parse(app.node.invite(false).link())!!)
            var t = System.currentTimeMillis()
            retry(240, "petición") { lucia.deliver(me) }
            assertEquals(St.WAITING, mem.contact(me)!!.state); assertEquals("Lucía", app.db.requests().single().name)
            Log.i(TAG, "PRUEBA petición entregada en ${System.currentTimeMillis() - t} ms")
            app.node.accept(addr); app.kick(addr)
            until(300, "aceptar") { mem.contact(me)!!.state == St.FRIEND && app.db.contact(addr)?.state == St.FRIEND }

            app.node.write(addr, "Hola Lucía, soy Toni 😀"); app.kick(addr)
            until(120, "mensaje de ida") { mem.ms.size == 1 && app.db.pending(addr).isEmpty() }
            assertEquals("Hola Lucía, soy Toni 😀", mem.ms[0].body)
            repeat(5) { n ->
                t = System.currentTimeMillis(); lucia.write(me, "respuesta $n"); retry(120, "mensaje de vuelta") { lucia.deliver(me) }
                Log.i(TAG, "PRUEBA mensaje $n entregado en ${System.currentTimeMillis() - t} ms")
            }
            assertEquals(6, app.db.messages(addr).size)
            shot(sc, "20-chat-por-tor") { it.root(Chats(it)); it.go(Chat(it, addr)) }

            // Lucía "se apaga": lo que se le escriba espera y sale solo al volver.
            Tor.control!!.delOnion(addr); srv.stop()
            app.node.write(addr, "¿Estás?"); app.kick(addr)
            until(120, "que falle") { app.missed[addr] != null }
            assertEquals(1, app.db.pending(addr).size)
            shot(sc, "21-en-espera-por-tor")
            assertFalse(app.node.receive(JSONObject().put("t", "msg").put("from", addr)).getBoolean("ok"))
        }
    }
}
