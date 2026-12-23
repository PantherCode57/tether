package com.panthercode.tether

object St {
    const val ASKING = 1     // le he pedido hablar y aún no le ha llegado
    const val WAITING = 2    // le ha llegado; falta que acepte
    const val ACCEPTING = 3  // le he aceptado y aún no lo sabe
    const val FRIEND = 4
    const val BLOCKED = 5
    const val EXPIRED = 6    // el enlace ya no valía
}

data class Contact(
    val onion: String,
    val name: String,
    val state: Int,
    val key: String = "",      // clave compartida (hex)
    val mine: String = "",     // mi mitad
    val theirs: String = "",   // su mitad
    val token: String = "",
    val muted: Boolean = false,
    val inPerson: Boolean = false,
    val sentFace: String = "", // qué foto mía tiene ya (su huella)
)

data class Request(val onion: String, val name: String, val theirs: String, val at: Long)

data class Msg(
    val onion: String,
    val id: String,
    val mine: Boolean,
    val body: String,
    val at: Long,
    val sent: Boolean,
    val read: Boolean,
    val kind: Int = TEXT,
    val size: Long = 0,
    val hash: String = "",
    val path: String = "",    // dónde está en este móvil
) {
    companion object { const val TEXT = 0; const val PHOTO = 1; const val FILE = 2; const val CALL = 3 }
}

interface Store {
    fun get(k: String): String?
    fun set(k: String, v: String)
    fun contact(onion: String): Contact?
    fun contacts(): List<Contact>
    fun save(c: Contact)
    fun remove(onion: String)
    fun requests(): List<Request>
    fun saveRequest(r: Request)
    fun removeRequest(onion: String)
    fun addToken(t: String, expires: Long)
    /** Gasta la invitación. true solo la primera vez y si no ha caducado. */
    fun useToken(t: String, now: Long): Boolean
    /** false si ya estaba. */
    fun addMsg(m: Msg): Boolean
    fun pending(onion: String): List<Msg>
    fun markSent(onion: String, id: String)
    fun hasMsg(onion: String, id: String): Boolean
    fun removeMsg(onion: String, id: String)
}
