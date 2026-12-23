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

    private fun paint(w: Int, h: Int, c: Int): File {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); val k = Canvas(b); k.drawColor(c); val p = android.graphics.Paint(1)
        p.color = YEL; k.drawCircle(w * .7f, h * .3f, h * .18f, p); p.color = INK; k.drawCircle(w * .35f, h * .75f, h * .3f, p); p.color = WHITE; k.drawCircle(w * .35f, h * .6f, h * .12f, p)
        return File(app.cacheDir, "p$w.jpg").apply { outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 90, it) } }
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
            val f1 = paint(1600, 1200, 0xFFE9A07C.toInt()); val f2 = paint(900, 1400, 0xFF2F4FD0.toInt())
            fun keep(f: File, n: String) = File(app.files, n).also { f.copyTo(it, true) }.path
            app.db.addMsg(Msg(lu, "5", false, "Foto", t - 300_000, true, true, Msg.PHOTO, 1, "", keep(f1, "a.jpg")))
            app.db.addMsg(Msg(lu, "6", true, "Foto", t - 200_000, true, true, Msg.PHOTO, 1, "", keep(f2, "b.jpg")))
            app.db.addMsg(Msg(lu, "7", false, "presupuesto de la reforma de la cocina enero.pdf", t - 100_000, true, true, Msg.FILE, 2_400_000, "", keep(f1, "c.pdf")))
            app.db.addMsg(Msg(lu, "8", true, "apuntes.zip", t - 50_000, false, true, Msg.FILE, 812_000, "", keep(f1, "d.zip"))); app.going["8"] = 42
            app.pics.setFace(lu, f1.readBytes()); app.pics.setMine(android.net.Uri.fromFile(f2)); app.node.let { }
            shot(sc, "08b-fotos-y-archivos") { it.back(); it.go(Chat(it, lu)) }
            app.going.clear()
            shot(sc, "08c-foto-grande") { it.go(Look(it, app.db.messages(lu).first { m -> m.kind == Msg.PHOTO })) }
            sc.onActivity { it.back() }
            shot(sc, "09-ficha") { it.go(Card(it, lu)) }
            app.missed[an] = t + 60_000
            shot(sc, "10-en-espera") { it.root(Chats(it)); it.go(Chat(it, an)) }
            shot(sc, "11-peticion") { it.root(Chats(it)); it.go(Ask(it, app.db.requests()[0])) }
            shot(sc, "12-ajustes") { it.root(Chats(it)); it.go(Prefs(it)) }
            if (app.db.get("onion") == null) app.db.set("onion", "z".repeat(56))
            shot(sc, "12b-perfil-con-foto") { it.go(Profile(it, false)) }; sc.onActivity { it.back() }
            shot(sc, "13-codigo") { it.go(Code(it)) }
            shot(sc, "14-enlace") { it.go(Far(it)) }
            sc.onActivity { it.back(); it.go(Profile(it, false)); it.back(); it.back(); it.back() }
            app.pics.setMine(null)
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
            val mem = Mem().apply { set("name", "Lucía") }; var lucia: Node? = null; var cara: ByteArray? = null
            val srv = Tor.Server { i, o -> lucia!!.serve(i, o) }
            val key = Seed.onionKey(app.seed.create())
            val addr = Tor.control!!.addOnion("ED25519-V3:" + Base64.encodeToString(key, Base64.NO_WRAP), mapOf(Tor.PORT to "127.0.0.1:${srv.port}")).getValue("onionAddress")
            lucia = Node(mem, { addr }, Tor::send, object : Node.Events {
                override fun changed(onion: String?) {}
                override fun message(c: Contact, m: Msg) {}
                override fun request(r: Request) {}
                override fun friend(c: Contact) {}
                override fun seen(onion: String) {}
                override fun face(onion: String, jpeg: ByteArray?) { cara = jpeg }
            }, { Tor.open(it) }, File(app.cacheDir, "lucia").apply { deleteRecursively(); mkdirs() })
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

            // Mi foto de perfil, una foto y un archivo de 3 MB por la red de verdad.
            app.pics.setMine(android.net.Uri.fromFile(paint(900, 700, 0xFF2F7A5B.toInt())))
            until(120, "foto de perfil") { cara != null }; assertNotNull(android.graphics.BitmapFactory.decodeByteArray(cara, 0, cara!!.size))
            t = System.currentTimeMillis()
            app.sendFile(addr, Msg.PHOTO, "", app.pics.shrink(android.net.Uri.fromFile(paint(3000, 2000, 0xFFE9A07C.toInt()))))
            until(180, "foto de ida") { mem.ms.any { it.kind == Msg.PHOTO } }
            Log.i(TAG, "PRUEBA foto (${mem.ms.last().size / 1024} KB) en ${System.currentTimeMillis() - t} ms")
            assertEquals(1600, app.pics.size(mem.ms.last().path).first)
            t = System.currentTimeMillis()
            val big = File(app.cacheDir, "g.bin").apply { writeBytes(randomBytes(3 * 1024 * 1024)) }; val h = big.inputStream().use(::hashOf)
            lucia.writeFile(me, Msg.FILE, "apuntes de mates.pdf", big, h)
            retry(400, "archivo") { lucia.deliverFiles(me) { _, _ -> } }
            Log.i(TAG, "PRUEBA archivo de 3 MB en ${System.currentTimeMillis() - t} ms")
            val got = app.db.messages(addr).last(); assertEquals("apuntes de mates.pdf", got.body); assertEquals(h, File(got.path).inputStream().use(::hashOf))
            shot(sc, "22-archivos-por-tor")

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
