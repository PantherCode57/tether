package com.panthercode.tether

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.media.ExifInterface
import android.net.Uri
import android.provider.OpenableColumns
import android.util.LruCache
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.UUID

const val ME = "yo"

/** Fotos: reducirlas, enderezarlas y tenerlas a mano sin llenar la memoria. */
class Pics(private val app: App) {
    private val faces = File(app.filesDir, "caras").apply { mkdirs() }
    private val round = HashMap<String, Bitmap?>()
    private val cache = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 8).toInt()) { override fun sizeOf(k: String, b: Bitmap) = b.byteCount }

    fun faceFile(onion: String) = File(faces, "$onion.jpg")

    /** La cara recortada en círculo, o null si no tiene. */
    @Synchronized fun face(onion: String): Bitmap? = round.getOrPut(onion) {
        val f = faceFile(onion); if (!f.exists()) return@getOrPut null
        val b = load(f.path, 512) ?: return@getOrPut null
        val s = minOf(b.width, b.height); val o = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val sh = BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(Matrix().apply { setTranslate(-(b.width - s) / 2f, -(b.height - s) / 2f) }) }
        Canvas(o).drawCircle(s / 2f, s / 2f, s / 2f, Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = sh })
        o
    }

    @Synchronized fun setFace(onion: String, jpeg: ByteArray?) {
        val f = faceFile(onion)
        if (jpeg == null) f.delete() else { val t = File(faces, "$onion.tmp"); t.writeBytes(jpeg); t.renameTo(f) }
        round.remove(onion)
    }

    /** Mi foto: cuadrada y pequeña, para que quepa en un solo envío. */
    fun setMine(u: Uri?) {
        if (u == null) { setFace(ME, null); app.db.set("face", "") }
        else {
            val b = open(u, 640); val s = minOf(b.width, b.height)
            val q = Bitmap.createScaledBitmap(Bitmap.createBitmap(b, (b.width - s) / 2, (b.height - s) / 2, s, s), 320, 320, true)
            var j: ByteArray; var k = 85
            do { j = jpeg(q, k); k -= 12 } while (j.size > 40_000 && k > 10)
            setFace(ME, j); app.db.set("face", sha256(j).hex())
        }
        app.changed(); app.kick(null)
    }

    private fun jpeg(b: Bitmap, q: Int) = ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, q, it) }.toByteArray()

    /** Al volver a guardarla se queda sin datos ocultos, como el lugar donde se hizo. */
    fun shrink(u: Uri): File {
        val b = open(u, 1600)
        return File(app.files, UUID.randomUUID().toString() + ".jpg").apply { writeBytes(jpeg(b, 82)) }
    }

    private fun open(u: Uri, max: Int): Bitmap {
        val r = app.contentResolver
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        r.openInputStream(u)!!.use { BitmapFactory.decodeStream(it, null, o) }
        if (o.outWidth <= 0) throw IOException("no es una foto")
        val turn = try { r.openInputStream(u)!!.use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1) } } catch (e: Exception) { 1 }
        val d = BitmapFactory.Options().apply { inSampleSize = sample(o, max) }
        val b = r.openInputStream(u)!!.use { BitmapFactory.decodeStream(it, null, d) } ?: throw IOException("no se puede leer")
        val m = Matrix()
        val z = max.toFloat() / maxOf(b.width, b.height); if (z < 1) m.postScale(z, z)
        when (turn) {
            2 -> m.postScale(-1f, 1f); 3 -> m.postRotate(180f); 4 -> m.postScale(1f, -1f)
            5 -> { m.postRotate(90f); m.postScale(-1f, 1f) }; 6 -> m.postRotate(90f); 7 -> { m.postRotate(-90f); m.postScale(-1f, 1f) }; 8 -> m.postRotate(-90f)
        }
        val t = if (m.isIdentity) b else Bitmap.createBitmap(b, 0, 0, b.width, b.height, m, true)
        if (!t.hasAlpha()) return t
        return Bitmap.createBitmap(t.width, t.height, Bitmap.Config.ARGB_8888).also { Canvas(it).apply { drawColor(WHITE); drawBitmap(t, 0f, 0f, null) } }
    }

    /** Deja el lado mayor entre max y 2·max. Sirve también de freno a imágenes gigantes. */
    private fun sample(o: BitmapFactory.Options, max: Int): Int { var s = 1; while (maxOf(o.outWidth, o.outHeight) / (s * 2) >= max) s *= 2; return s }

    fun size(path: String): Pair<Int, Int> {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeFile(path, o)
        return if (o.outWidth > 0) o.outWidth to o.outHeight else 4 to 3
    }

    fun cached(path: String): Bitmap? = cache.get(path)
    fun load(path: String, max: Int): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeFile(path, o)
        if (o.outWidth <= 0) return null
        return try { BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample(o, max); inPreferredConfig = Bitmap.Config.RGB_565 }) } catch (e: OutOfMemoryError) { null }
    }
    fun thumb(path: String, max: Int): Bitmap? = cache.get(path) ?: load(path, max)?.also { cache.put(path, it) }

    /** Copia un archivo elegido por la persona a la carpeta privada. */
    fun take(u: Uri): Pair<File, String> {
        val name = cleanFile(app.contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "archivo")
        val ext = extOf(name).lowercase(); val f = File(app.files, UUID.randomUUID().toString() + if (ext.isEmpty()) "" else ".$ext")
        try {
            var n = 0L; val b = ByteArray(64 * 1024)
            app.contentResolver.openInputStream(u)!!.use { i -> f.outputStream().use { o ->
                while (true) { val k = i.read(b); if (k < 0) break; n += k; if (n > Node.MAX_FILE) throw TooBig(); o.write(b, 0, k) }
            } }
            if (n == 0L) throw IOException("vacío")
        } catch (e: Exception) { f.delete(); throw e }
        return f to name
    }
    class TooBig : IOException("demasiado grande")
}
