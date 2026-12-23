package com.panthercode.tether

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.provider.MediaStore
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File

abstract class Screen(val a: Main) {
    val app get() = a.app
    open val bar get() = BG
    open val lightText = false
    /** Sin capturas ni miniatura en la lista de apps abiertas. */
    open val secret = false
    var view: View? = null
    abstract fun build(): View
    open fun show() {}
    open fun hide() {}
    open fun refresh(onion: String?) {}
    /** Ya no se va a volver a esta pantalla. */
    open fun gone() {}
}

class Main : Activity() {
    val app get() = application as App
    private val stack = ArrayList<Screen>()
    val top get() = stack.lastOrNull()
    private var front = false
    private var camera: ((Boolean) -> Unit)? = null

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        dark = night(); window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(BG))
        root(if (app.ready) Chats(this) else Welcome(this))
        open(intent)
    }

    override fun onNewIntent(i: Intent) { super.onNewIntent(i); open(i) }

    private fun open(i: Intent?) {
        if (!app.ready || i == null) return
        if (i.action == "llamada" || i.action == "contestar") {
            val yes = i.action == "contestar"; i.action = ""
            if (app.calls.busy) { ring(); if (yes) pickUp(app.calls.video) } else root(Chats(this))
            return
        }
        val link = i.data?.toString(); val chat = i.getStringExtra("chat")
        i.data = null; i.removeExtra("chat")
        if (link != null) join(link)
        else if (chat != null && app.db.contact(chat) != null) { root(Chats(this)); go(Chat(this, chat)) }
        else if (i.action == "abrir") root(Chats(this))
    }

    override fun onStart() { super.onStart(); front = true; app.front = this; app.calls.listeners.add(bar); app.screen = { top?.refresh(it) }; app.startLink(); app.kick(null); top?.show(); top?.refresh(null) }
    override fun onStop() {
        front = false; app.front = null
        if (app.calls.s == Calls.S.RINGING) app.db.contact(app.calls.onion)?.let { app.unring(); if (!it.muted && app.on("avisos")) app.ringing(it, app.calls.video) }
        app.calls.listeners.remove(bar); app.screen = null; top?.hide()
        if (!app.on("fondo") && !app.calls.busy) stopService(Intent(this, Link::class.java))
        super.onStop()
    }

    // --- Llamadas -------------------------------------------------------------------------------------

    /** Con una llamada en marcha, en las demás pantallas hay una barra para volver a ella. */
    private var barred = false
    private val bar: () -> Unit = { if ((app.calls.busy && top !is Talking) != barred) top?.let(::set); if (app.calls.s == Calls.S.RINGING) ring() }

    fun ring() { if (top !is Talking) go(Talking(this)) }
    fun leaveCall() { val o = app.calls.onion; if (stack.size > 1) back() else { root(Chats(this)); if (app.db.contact(o) != null) go(Chat(this, o)) } }

    fun call(onion: String, video: Boolean) {
        if (app.calls.busy) { ring(); return }
        if (app.db.get("ipok") == null) {
            dialog().setTitle("Antes de llamar").setMessage("Los mensajes van por Tor, pero las llamadas van directas de móvil a móvil, porque Tor es demasiado lento para hablar.\n\nEso hace que la otra persona pueda ver tu dirección de internet (IP). También la ven Google y Cloudflare, que ayudan a los dos móviles a encontrarse, pero no pueden oír ni ver la llamada.")
                .setPositiveButton("Entendido") { _, _ -> app.db.set("ipok", "1"); call(onion, video) }.setNegativeButton("Cancelar", null).show()
            return
        }
        withCall(video) { val c = app.db.contact(onion); if (it && c != null) { app.calls.call(c, video); if (top is Talking) swap(Talking(this)) else go(Talking(this)) } }
    }
    fun pickUp(video: Boolean) = withCall(video) { if (it) app.calls.answer(video) }

    private fun withCall(video: Boolean, f: (Boolean) -> Unit) {
        val need = listOfNotNull(Manifest.permission.RECORD_AUDIO, if (video) Manifest.permission.CAMERA else null).filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (need.isEmpty()) { f(true); return }
        camera = { _ ->
            val mic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            if (!mic) say("Sin permiso de micrófono no se puede hablar"); f(mic)
        }
        requestPermissions(need.toTypedArray(), 2)
    }

    fun askScreen(sure: Boolean = false) {
        if (!sure) {
            dialog().setTitle("Compartir pantalla").setMessage("${app.calls.name} verá todo lo que salga en tu pantalla, también los avisos que te lleguen, hasta que toques Parar.\n\nNo abras el banco ni escribas contraseñas mientras compartes.")
                .setPositiveButton("Compartir") { _, _ -> askScreen(true) }.setNegativeButton("Cancelar", null).show()
            return
        }
        val m = getSystemService(android.media.projection.MediaProjectionManager::class.java)
        @Suppress("DEPRECATION") startActivityForResult(if (Build.VERSION.SDK_INT >= 34) m.createScreenCaptureIntent(android.media.projection.MediaProjectionConfig.createConfigForDefaultDisplay()) else m.createScreenCaptureIntent(), 10)
    }

    private fun set(s: Screen) {
        val v = s.view ?: s.build().also { s.view = it }
        @Suppress("DEPRECATION") run {
            window.statusBarColor = s.bar
            val light = s.lightText || dark
            var f = if (light) 0 else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
            if (Build.VERSION.SDK_INT >= 26) { window.navigationBarColor = if (s.lightText) s.bar else BG; if (!light) f = f or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR }
            window.decorView.systemUiVisibility = f
        }
        if (s.secret) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE) else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(window.decorView.windowToken, 0)
        val talk = s is Talking; barred = app.calls.busy && !talk
        if (Build.VERSION.SDK_INT >= 27) { setShowWhenLocked(talk); setTurnScreenOn(talk) }
        else @Suppress("DEPRECATION") { val f = WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON; if (talk) window.addFlags(f) else window.clearFlags(f) }
        (v.parent as? android.view.ViewGroup)?.removeView(v)
        setContentView(if (!barred) v else col {
            put(row {
                setBackgroundColor(BLUE); put(context.icon(if (app.calls.screen) R.drawable.i_screen else R.drawable.i_tel, WHITE), 20, 20)
                put(context.text(if (app.calls.screen) "${app.calls.name} ve tu pantalla" else "En llamada con ${app.calls.name}", 15f, WHITE, 500).oneLine(), 0, weight = 1f, l = 10); put(context.text("Volver", 15f, WHITE, 600), -2)
                setOnClickListener { ring() }
            }.pad(20, 0, 20, 0), h = 46)
            put(v, h = 0, weight = 1f)
        })
        if (front) { s.show(); s.refresh(null) }
    }

    fun go(s: Screen) { if (front) top?.hide(); stack.add(s); set(s) }
    fun swap(s: Screen) { if (front) top?.hide(); stack.lastOrNull()?.gone(); stack.removeLast1(); stack.add(s); set(s) }
    fun root(s: Screen) { if (front) top?.hide(); stack.forEach { it.gone() }; stack.clear(); stack.add(s); set(s) }
    fun back() { if (stack.size <= 1) { moveTaskToBack(true); return }; if (front) top?.hide(); stack.last().gone(); stack.removeLast1(); set(stack.last()) }
    private fun ArrayList<Screen>.removeLast1() { if (isNotEmpty()) removeAt(size - 1) }

    @Deprecated("Deprecated in Java") override fun onBackPressed() = back()

    private fun night(): Boolean = when (app.db.get("tema")) {
        "1" -> false; "2" -> true
        else -> resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK == android.content.res.Configuration.UI_MODE_NIGHT_YES
    }
    /** Vuelve a dibujar todo si ha cambiado el modo noche. */
    fun paint() {
        val n = night(); if (n == dark) { top?.let { if (it is Prefs) { it.view = null; set(it) } }; return }
        dark = n; window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(BG))
        if (front) top?.hide(); stack.forEach { it.gone(); it.view = null }; top?.let(::set)
    }
    override fun onConfigurationChanged(c: android.content.res.Configuration) { super.onConfigurationChanged(c); paint() }
    fun dialog(): android.app.AlertDialog.Builder = android.app.AlertDialog.Builder(this, if (dark) android.R.style.Theme_Material_Dialog_Alert else android.R.style.Theme_Material_Light_Dialog_Alert)

    fun say(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    /** Añade a quien venga en un enlace o un código. */
    fun join(text: String): Boolean {
        val i = Invite.parse(text) ?: run { say("Ese enlace no es de Tether"); return false }
        when (app.node.add(i)) {
            Node.Added.SELF -> { say("Ese código es el tuyo"); return false }
            Node.Added.ALREADY -> say("${i.name} ya está en tus contactos")
            Node.Added.OK -> app.kick(i.onion)
        }
        root(Chats(this)); go(Chat(this, i.onion))
        return true
    }

    override fun onDestroy() { stack.forEach { it.gone() }; super.onDestroy() }

    fun withCamera(f: (Boolean) -> Unit) {
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) f(true)
        else { camera = f; requestPermissions(arrayOf(Manifest.permission.CAMERA), 2) }
    }

    // --- Elegir, guardar y abrir -------------------------------------------------------------
    // Lo que se está esperando se apunta en disco: en móviles con poca memoria, Android puede
    // cerrar la app mientras la cámara está abierta.

    private fun wait(what: String, i: Intent) {
        app.db.set("espera", what)
        try { @Suppress("DEPRECATION") startActivityForResult(i, 9) } catch (e: Exception) { app.db.set("espera", ""); say("Este móvil no tiene ninguna app para hacer eso") }
    }
    private fun choose(type: String, many: Boolean) = Intent(Intent.ACTION_GET_CONTENT).setType(type).addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_ALLOW_MULTIPLE, many)
    private val shot get() = File(File(cacheDir, "camara").apply { mkdirs() }, "foto.jpg")

    /** La galería del móvil: en Android 13 o más, el selector del sistema; antes, la app de galería. */
    private fun gallery(many: Boolean): Intent {
        if (Build.VERSION.SDK_INT >= 33) return Intent(MediaStore.ACTION_PICK_IMAGES).setType("image/*").apply { if (many) putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, 20) }
        val i = Intent(Intent.ACTION_PICK).setDataAndType(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "image/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, many)
        return if (i.resolveActivity(packageManager) != null) i else choose("image/*", many)
    }
    fun pickFace() = dialog().setTitle("Foto de perfil").setItems(arrayOf("Hacer una foto", "Elegir de la galería")) { _, n -> if (n == 0) snap("caracam|") else wait("cara|", gallery(false)) }.show()
    fun pickPhotos(onion: String) = wait("fotos|$onion", gallery(true))
    fun pickFile(onion: String) = wait("archivo|$onion", choose("*/*", true))
    fun takePhoto(onion: String) = snap("camara|$onion")
    private fun snap(what: String) = withCamera {
        if (!it) { say("Sin permiso de cámara no se puede hacer la foto"); return@withCamera }
        shot.delete()
        val u = uri(shot, "foto.jpg")
        wait(what, Intent(MediaStore.ACTION_IMAGE_CAPTURE).putExtra(MediaStore.EXTRA_OUTPUT, u).addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            .apply { clipData = android.content.ClipData.newRawUri("", u) })
    }

    fun uri(f: File, name: String): Uri = FileProvider.getUriForFile(this, "$packageName.archivos", f, name)
    private fun nameOf(m: Msg) = if (m.kind == Msg.PHOTO) "Tether ${java.text.SimpleDateFormat("yyyy-MM-dd HH.mm", java.util.Locale.ROOT).format(java.util.Date(m.at))}.jpg" else m.body
    private fun mime(n: String) = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extOf(n).lowercase()) ?: "application/octet-stream"

    fun save(m: Msg) { val n = nameOf(m); wait("guardar|${m.onion}|${m.id}", Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(mime(n)).putExtra(Intent.EXTRA_TITLE, n)) }
    fun share(m: Msg) {
        val n = nameOf(m); val u = uri(File(m.path), n)
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType(mime(n)).putExtra(Intent.EXTRA_STREAM, u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).apply { clipData = android.content.ClipData.newRawUri("", u) }, "Compartir"))
    }
    fun openFile(m: Msg) {
        val n = nameOf(m)
        // Una app no se instala desde aquí: que la guarde y decida la persona.
        if (extOf(n).lowercase() == "apk") { save(m); return }
        try { startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri(File(m.path), n), mime(n)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }
        catch (e: Exception) { say("No tienes ninguna app que abra este archivo. Puedes guardarlo en el móvil.") }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, res: Int, d: Intent?) {
        if (req == 10) { if (res == RESULT_OK && d != null) app.calls.share(d); return }
        if (req != 9) return
        val w = (app.db.get("espera") ?: "").split('|'); app.db.set("espera", "")
        if (res != RESULT_OK || w.size < 2) return
        val us = d?.clipData?.let { c -> List(c.itemCount) { c.getItemAt(it).uri } } ?: listOfNotNull(d?.data)
        val onion = w[1]
        fun work(bad: String, f: () -> Unit) = app.disk.execute {
            try { f() } catch (e: Throwable) { android.util.Log.w(TAG, "archivo", e); app.ui.post { say(if (e is Pics.TooBig) "Es demasiado grande: el máximo son 100 MB" else bad) } }
        }
        when (w[0]) {
            "cara" -> us.firstOrNull()?.let { u -> work("No se puede usar esa foto") { app.pics.setMine(u) } }
            "caracam" -> work("No ha salido la foto") { app.pics.setMine(Uri.fromFile(shot)); shot.delete() }
            "fotos" -> us.take(20).forEach { u -> work("No se puede leer esa foto") { app.sendFile(onion, Msg.PHOTO, "", app.pics.shrink(u)) } }
            "camara" -> work("No ha salido la foto") { app.sendFile(onion, Msg.PHOTO, "", app.pics.shrink(Uri.fromFile(shot))); shot.delete() }
            "archivo" -> us.take(20).forEach { u -> work("No se puede leer ese archivo") { val (f, n) = app.pics.take(u); app.sendFile(onion, Msg.FILE, n, f) } }
            "guardar" -> us.firstOrNull()?.let { u -> work("No se ha podido guardar") {
                val m = app.db.msg(onion, w[2])!!
                contentResolver.openOutputStream(u)!!.use { o -> File(m.path).inputStream().use { it.copyTo(o) } }
                app.ui.post { say("Guardado") }
            } }
        }
        if (w[0] in listOf("fotos", "camara", "archivo") && top !is Chat && app.db.contact(onion) != null) { root(Chats(this)); go(Chat(this, onion)) }
    }

    fun askAlerts() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        else askBattery()
    }

    fun askBattery() {
        if (getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)) return
        try { startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))) }
        catch (e: Exception) { runCatching { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))) } }
    }

    override fun onRequestPermissionsResult(code: Int, p: Array<out String>, r: IntArray) {
        if (code == 1) askBattery()
        if (code == 2) { val f = camera; camera = null; f?.invoke(r.firstOrNull() == PackageManager.PERMISSION_GRANTED) }
    }
}
