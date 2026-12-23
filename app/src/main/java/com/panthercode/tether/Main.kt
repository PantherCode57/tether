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
    open val bar = WHITE
    open val lightText = false
    /** Sin capturas ni miniatura en la lista de apps abiertas. */
    open val secret = false
    var view: View? = null
    abstract fun build(): View
    open fun show() {}
    open fun hide() {}
    open fun refresh(onion: String?) {}
}

class Main : Activity() {
    val app get() = application as App
    private val stack = ArrayList<Screen>()
    val top get() = stack.lastOrNull()
    private var front = false
    private var camera: ((Boolean) -> Unit)? = null

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        root(if (app.ready) Chats(this) else Welcome(this))
        open(intent)
    }

    override fun onNewIntent(i: Intent) { super.onNewIntent(i); open(i) }

    private fun open(i: Intent?) {
        if (!app.ready || i == null) return
        val link = i.data?.toString(); val chat = i.getStringExtra("chat")
        i.data = null; i.removeExtra("chat")
        if (link != null) join(link)
        else if (chat != null && app.db.contact(chat) != null) { root(Chats(this)); go(Chat(this, chat)) }
        else if (i.action == "abrir") root(Chats(this))
    }

    override fun onStart() { super.onStart(); front = true; app.screen = { top?.refresh(it) }; app.startLink(); app.kick(null); top?.show(); top?.refresh(null) }
    override fun onStop() {
        front = false; app.screen = null; top?.hide()
        if (!app.on("fondo")) stopService(Intent(this, Link::class.java))
        super.onStop()
    }

    private fun set(s: Screen) {
        val v = s.view ?: s.build().also { s.view = it }
        @Suppress("DEPRECATION") run {
            window.statusBarColor = s.bar
            var f = if (s.lightText) 0 else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
            if (Build.VERSION.SDK_INT >= 26) { window.navigationBarColor = if (s.lightText) s.bar else WHITE; if (!s.lightText) f = f or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR }
            window.decorView.systemUiVisibility = f
        }
        if (s.secret) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE) else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(window.decorView.windowToken, 0)
        setContentView(v)
        if (front) { s.show(); s.refresh(null) }
    }

    fun go(s: Screen) { if (front) top?.hide(); stack.add(s); set(s) }
    fun swap(s: Screen) { if (front) top?.hide(); stack.removeLast1(); stack.add(s); set(s) }
    fun root(s: Screen) { if (front) top?.hide(); stack.clear(); stack.add(s); set(s) }
    fun back() { if (stack.size <= 1) { moveTaskToBack(true); return }; if (front) top?.hide(); stack.removeLast1(); set(stack.last()) }
    private fun ArrayList<Screen>.removeLast1() { if (isNotEmpty()) removeAt(size - 1) }

    @Deprecated("Deprecated in Java") override fun onBackPressed() = back()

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

    fun pickFace() = wait("cara|", choose("image/*", false))
    fun pickPhotos(onion: String) = wait("fotos|$onion", choose("image/*", true))
    fun pickFile(onion: String) = wait("archivo|$onion", choose("*/*", true))
    fun takePhoto(onion: String) = withCamera {
        if (!it) { say("Sin permiso de cámara no se puede hacer la foto"); return@withCamera }
        shot.delete()
        val u = uri(shot, "foto.jpg")
        wait("camara|$onion", Intent(MediaStore.ACTION_IMAGE_CAPTURE).putExtra(MediaStore.EXTRA_OUTPUT, u).addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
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
