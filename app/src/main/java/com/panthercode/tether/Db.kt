package com.panthercode.tether

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.io.File

class Row(val c: Contact, val last: Msg?, val unread: Int)

class Db(ctx: Context) : SQLiteOpenHelper(ctx, "tether.db", null, 2), Store {
    override fun onConfigure(db: SQLiteDatabase) { db.enableWriteAheadLogging() }
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE kv(k TEXT PRIMARY KEY, v TEXT NOT NULL)")
        db.execSQL("CREATE TABLE contact(onion TEXT PRIMARY KEY, name TEXT, state INT, ckey TEXT, mine TEXT, theirs TEXT, token TEXT, muted INT, person INT)")
        db.execSQL("CREATE TABLE request(onion TEXT PRIMARY KEY, name TEXT, theirs TEXT, at INT)")
        db.execSQL("CREATE TABLE token(t TEXT PRIMARY KEY, expires INT)")
        db.execSQL("CREATE TABLE msg(n INTEGER PRIMARY KEY AUTOINCREMENT, onion TEXT, id TEXT, mine INT, body TEXT, at INT, sent INT, read INT, UNIQUE(onion, id))")
        db.execSQL("CREATE INDEX pend ON msg(onion, sent)")
        onUpgrade(db, 1, 2)
    }
    override fun onUpgrade(db: SQLiteDatabase, a: Int, b: Int) {
        if (a < 2) {   // 0.2: fotos y archivos
            db.execSQL("ALTER TABLE contact ADD COLUMN face TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE msg ADD COLUMN kind INT NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE msg ADD COLUMN size INT NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE msg ADD COLUMN hash TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE msg ADD COLUMN path TEXT NOT NULL DEFAULT ''")
        }
    }

    private fun <T> list(sql: String, vararg a: String, f: (Cursor) -> T): List<T> =
        readableDatabase.rawQuery(sql, a).use { c -> ArrayList<T>(c.count).apply { while (c.moveToNext()) add(f(c)) } }

    private fun contact(c: Cursor) = Contact(c.getString(0), c.getString(1), c.getInt(2), c.getString(3), c.getString(4), c.getString(5), c.getString(6), c.getInt(7) == 1, c.getInt(8) == 1, c.getString(9))
    private fun msg(c: Cursor) = Msg(c.getString(0), c.getString(1), c.getInt(2) == 1, c.getString(3), c.getLong(4), c.getInt(5) == 1, c.getInt(6) == 1, c.getInt(7), c.getLong(8), c.getString(9), c.getString(10))
    private val cols = "onion,name,state,ckey,mine,theirs,token,muted,person,face"
    private val mcols = "onion,id,mine,body,at,sent,read,kind,size,hash,path"

    override fun get(k: String) = list("SELECT v FROM kv WHERE k=?", k) { it.getString(0) }.firstOrNull()
    override fun set(k: String, v: String) = writableDatabase.execSQL("INSERT OR REPLACE INTO kv VALUES(?,?)", arrayOf(k, v))
    override fun contact(onion: String) = list("SELECT $cols FROM contact WHERE onion=?", onion, f = ::contact).firstOrNull()
    override fun contacts() = list("SELECT $cols FROM contact", f = ::contact)
    override fun save(c: Contact) = writableDatabase.execSQL("INSERT OR REPLACE INTO contact($cols) VALUES(?,?,?,?,?,?,?,?,?,?)",
        arrayOf<Any>(c.onion, c.name, c.state, c.key, c.mine, c.theirs, c.token, if (c.muted) 1 else 0, if (c.inPerson) 1 else 0, c.sentFace))
    override fun remove(onion: String) {
        list("SELECT path FROM msg WHERE onion=? AND path<>''", onion) { it.getString(0) }.forEach { File(it).delete() }
        writableDatabase.delete("contact", "onion=?", arrayOf(onion)); writableDatabase.delete("msg", "onion=?", arrayOf(onion))
    }
    override fun requests() = list("SELECT onion,name,theirs,at FROM request ORDER BY at DESC") { Request(it.getString(0), it.getString(1), it.getString(2), it.getLong(3)) }
    override fun saveRequest(r: Request) = writableDatabase.execSQL("INSERT OR REPLACE INTO request VALUES(?,?,?,?)", arrayOf<Any>(r.onion, r.name, r.theirs, r.at))
    override fun removeRequest(onion: String) { writableDatabase.delete("request", "onion=?", arrayOf(onion)) }
    override fun addToken(t: String, expires: Long) {
        writableDatabase.delete("token", "expires<?", arrayOf(System.currentTimeMillis().toString()))
        writableDatabase.execSQL("INSERT INTO token VALUES(?,?)", arrayOf<Any>(t, expires))
    }
    override fun useToken(t: String, now: Long) = writableDatabase.delete("token", "t=? AND expires>?", arrayOf(t, now.toString())) == 1
    override fun addMsg(m: Msg): Boolean {
        val v = ContentValues().apply {
            put("onion", m.onion); put("id", m.id); put("mine", m.mine); put("body", m.body); put("at", m.at); put("sent", m.sent); put("read", m.read)
            put("kind", m.kind); put("size", m.size); put("hash", m.hash); put("path", m.path)
        }
        return writableDatabase.insertWithOnConflict("msg", null, v, SQLiteDatabase.CONFLICT_IGNORE) != -1L
    }
    override fun pending(onion: String) = list("SELECT $mcols FROM msg WHERE onion=? AND mine=1 AND sent=0 ORDER BY n", onion, f = ::msg)
    override fun markSent(onion: String, id: String) = writableDatabase.execSQL("UPDATE msg SET sent=1 WHERE onion=? AND id=?", arrayOf(onion, id))

    override fun hasMsg(onion: String, id: String) = list("SELECT 1 FROM msg WHERE onion=? AND id=?", onion, id) { 1 }.isNotEmpty()
    fun msg(onion: String, id: String) = list("SELECT $mcols FROM msg WHERE onion=? AND id=?", onion, id, f = ::msg).firstOrNull()
    override fun removeMsg(onion: String, id: String) {
        msg(onion, id)?.let { if (it.path.isNotEmpty()) File(it.path).delete() }
        writableDatabase.delete("msg", "onion=? AND id=?", arrayOf(onion, id))
    }

    fun messages(onion: String) = list("SELECT * FROM (SELECT $mcols,n FROM msg WHERE onion=? ORDER BY n DESC LIMIT 1000) ORDER BY n", onion, f = ::msg)
    fun markRead(onion: String) = writableDatabase.compileStatement("UPDATE msg SET read=1 WHERE onion=? AND read=0").run { bindString(1, onion); executeUpdateDelete() }
    fun rows(): List<Row> = contacts().filter { it.state != St.BLOCKED }.map { c ->
        Row(c, list("SELECT $mcols FROM msg WHERE onion=? ORDER BY n DESC LIMIT 1", c.onion, f = ::msg).firstOrNull(),
            list("SELECT count(*) FROM msg WHERE onion=? AND read=0", c.onion) { it.getInt(0) }.first())
    }.sortedByDescending { it.last?.at ?: Long.MAX_VALUE }
}
