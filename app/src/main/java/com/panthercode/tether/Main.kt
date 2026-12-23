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
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.Toast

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
