package com.panthercode.tether

/** Almacén en memoria, para las pruebas. */
class Mem : Store {
    val kv = HashMap<String, String>(); val cs = LinkedHashMap<String, Contact>(); val rs = LinkedHashMap<String, Request>()
    val ts = HashMap<String, Long>(); val ms = ArrayList<Msg>()
    override fun get(k: String) = kv[k]
    override fun set(k: String, v: String) { kv[k] = v }
    override fun contact(onion: String) = cs[onion]
    override fun contacts() = cs.values.toList()
    override fun save(c: Contact) { cs[c.onion] = c }
    override fun remove(onion: String) { cs.remove(onion) }
    override fun requests() = rs.values.toList()
    override fun saveRequest(r: Request) { rs[r.onion] = r }
    override fun removeRequest(onion: String) { rs.remove(onion) }
    override fun addToken(t: String, expires: Long) { ts[t] = expires }
    override fun useToken(t: String, now: Long) = (ts[t] ?: 0) > now && ts.remove(t) != null
    override fun addMsg(m: Msg) = ms.none { it.onion == m.onion && it.id == m.id }.also { if (it) ms.add(m) }
    override fun hasMsg(onion: String, id: String) = ms.any { it.onion == onion && it.id == id }
    override fun removeMsg(onion: String, id: String) { ms.removeAll { it.onion == onion && it.id == id } }
    override fun pending(onion: String) = ms.filter { it.onion == onion && it.mine && !it.sent }
    override fun markSent(onion: String, id: String) { ms.replaceAll { if (it.onion == onion && it.id == id) it.copy(sent = true) else it } }
}

