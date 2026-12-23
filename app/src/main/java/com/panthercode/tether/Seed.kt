package com.panthercode.tether

import java.security.MessageDigest
import java.security.SecureRandom
import java.text.Normalizer
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

fun sha256(b: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(b)

fun hmac(key: ByteArray, data: ByteArray): ByteArray =
    Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(key, "HmacSHA256")); doFinal(data) }

fun randomBytes(n: Int) = ByteArray(n).also { SecureRandom().nextBytes(it) }
fun ByteArray.hex() = joinToString("") { "%02x".format(it) }
fun String.unhex(): ByteArray {
    require(length % 2 == 0)
    return ByteArray(length / 2) { substring(it * 2, it * 2 + 2).toInt(16).toByte() }
}

/** La identidad: 128 bits al azar que se pueden escribir como 12 palabras (norma BIP39). */
class Seed(private val list: List<String>) {
    init { require(list.size == 2048) }

    private val index = HashMap<String, Int>().apply { list.forEachIndexed { i, w -> put(plain(w), i) } }

    fun create() = randomBytes(16)

    fun words(entropy: ByteArray): List<String> {
        require(entropy.size == 16)
        val bits = bits(entropy) + bits(sha256(entropy)).take(4)
        return bits.chunked(11).map { list[it.toInt(2)] }
    }

    /** Devuelve null si falta alguna palabra, no existe o no cuadra la comprobación. */
    fun entropy(text: String): ByteArray? {
        val idx = text.trim().split(Regex("[\\s,.;]+")).map { index[plain(it)] ?: return null }
        if (idx.size != 12) return null
        val bits = idx.joinToString("") { it.toString(2).padStart(11, '0') }
        val e = ByteArray(16) { bits.substring(it * 8, it * 8 + 8).toInt(2).toByte() }
        return e.takeIf { bits(sha256(e)).take(4) == bits.substring(128) }
    }

    companion object {
        /** Clave del servicio oculto de Tor (ed25519 expandida). De ella sale la dirección. */
        fun onionKey(entropy: ByteArray): ByteArray {
            val seed = hmac("tether identidad v1".toByteArray(), entropy)
            val k = MessageDigest.getInstance("SHA-512").digest(seed)
            k[0] = (k[0].toInt() and 248).toByte()
            k[31] = ((k[31].toInt() and 63) or 64).toByte()
            return k
        }

        fun plain(w: String) = Normalizer.normalize(w.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
        private fun bits(b: ByteArray) = b.joinToString("") { (it.toInt() and 255).toString(2).padStart(8, '0') }
    }
}
