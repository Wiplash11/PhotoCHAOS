package ch.rm.photomaster.app

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import ch.rm.photomaster.core.FolderDef
import ch.rm.photomaster.core.Gazetteer
import ch.rm.photomaster.core.Geo
import ch.rm.photomaster.core.PhotoEmb
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Ein Foto im Index (ohne die großen Blobs). Die Datei selbst bleibt unverändert in der Galerie. */
class Photo(
    val id: Long, val uri: String, val name: String, val date: String?, val category: String?, val tags: String?,
    val sharpLabel: String?, val sharp: Double, val manualQ: Boolean, val dupGroup: Int, val dupKind: String?, val dupBest: Boolean,
    val hasEmb: Boolean, val analyzed: Boolean, val size: Long, val w: Int, val h: Int, val bucket: String?, val conf: Double, val error: String?,
)

fun FloatArray.toBlob(): ByteArray {
    val bb = ByteBuffer.allocate(size * 4).order(ByteOrder.LITTLE_ENDIAN)
    for (f in this) bb.putFloat(f)
    return bb.array()
}

fun ByteArray.toFloats(): FloatArray {
    val bb = ByteBuffer.wrap(this).order(ByteOrder.LITTLE_ENDIAN)
    return FloatArray(size / 4) { bb.getFloat(it * 4) }
}

class Db(ctx: Context) : SQLiteOpenHelper(ctx, "photomaster.db", null, 2) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE photos(
 id INTEGER PRIMARY KEY AUTOINCREMENT, uri TEXT UNIQUE NOT NULL, name TEXT, size INTEGER DEFAULT 0, date TEXT, w INTEGER DEFAULT 0, h INTEGER DEFAULT 0,
 sha TEXT, phash TEXT, sharp REAL DEFAULT 0, sharp_label TEXT, manualq INTEGER DEFAULT 0, motion INTEGER DEFAULT 0,
 tags TEXT, category TEXT, conf REAL DEFAULT 0, emb BLOB, thumb BLOB, dup_group INTEGER DEFAULT 0, dup_kind TEXT, dup_best INTEGER DEFAULT 0,
 error TEXT, bucket TEXT, analyzed INTEGER DEFAULT 0, lat REAL, lon REAL)"""
        )
        db.execSQL("CREATE TABLE folders(name TEXT PRIMARY KEY, keywords TEXT DEFAULT '', rel TEXT DEFAULT '')")
        db.execSQL("CREATE TABLE manual(photo_id INTEGER PRIMARY KEY, folder TEXT)")
        db.execSQL("CREATE TABLE textcache(prompt TEXT PRIMARY KEY, vec BLOB)")
    }

    override fun onUpgrade(db: SQLiteDatabase, o: Int, n: Int) {
        if (o < 2) { db.execSQL("ALTER TABLE photos ADD COLUMN lat REAL"); db.execSQL("ALTER TABLE photos ADD COLUMN lon REAL") }
    }

    private val cols = "id, uri, name, date, category, tags, sharp_label, sharp, manualq, dup_group, dup_kind, dup_best, (emb IS NOT NULL), analyzed, size, w, h, bucket, conf, error"

    fun photos(): List<Photo> {
        val out = ArrayList<Photo>()
        readableDatabase.rawQuery("SELECT $cols FROM photos ORDER BY COALESCE(date,'0000') DESC, id DESC", null).use { c ->
            while (c.moveToNext()) {
                out.add(
                    Photo(
                        c.getLong(0), c.getString(1), c.getString(2) ?: "", c.getString(3), c.getString(4), c.getString(5), c.getString(6), c.getDouble(7),
                        c.getInt(8) == 1, c.getInt(9), c.getString(10), c.getInt(11) == 1, c.getInt(12) == 1, c.getInt(13) == 1, c.getLong(14),
                        c.getInt(15), c.getInt(16), c.getString(17), c.getDouble(18), c.getString(19),
                    )
                )
            }
        }
        return out
    }

    fun knownUris(): Set<String> {
        val s = HashSet<String>()
        readableDatabase.rawQuery("SELECT uri FROM photos", null).use { c -> while (c.moveToNext()) s.add(c.getString(0)) }
        return s
    }

    fun insertPhoto(uri: String, name: String, size: Long, date: String?, w: Int, h: Int, bucket: String?, thumb: ByteArray?) {
        val v = ContentValues().apply {
            put("uri", uri); put("name", name); put("size", size); put("date", date); put("w", w); put("h", h); put("bucket", bucket); put("thumb", thumb)
        }
        writableDatabase.insertWithOnConflict("photos", null, v, SQLiteDatabase.CONFLICT_IGNORE)
    }

    fun thumb(id: Long): ByteArray? =
        readableDatabase.rawQuery("SELECT thumb FROM photos WHERE id=?", arrayOf(id.toString())).use { if (it.moveToFirst()) it.getBlob(0) else null }

    fun pendingAnalysis(): List<Pair<Long, String>> {
        val out = ArrayList<Pair<Long, String>>()
        readableDatabase.rawQuery("SELECT id, uri FROM photos WHERE analyzed=0 AND error IS NULL ORDER BY id", null).use { c ->
            while (c.moveToNext()) out.add(Pair(c.getLong(0), c.getString(1)))
        }
        return out
    }

    class Analysis(
        val sha: String, val date: String?, val w: Int, val h: Int, val phash: String, val sharp: Double, val sharpLabel: String,
        val manualQ: Boolean, val motion: Boolean, val emb: FloatArray, val thumb: ByteArray,
        val lat: Double? = null, val lon: Double? = null,
    )

    fun saveAnalysis(id: Long, a: Analysis) {
        val v = ContentValues().apply {
            put("sha", a.sha); if (a.date != null) put("date", a.date); put("w", a.w); put("h", a.h); put("phash", a.phash); put("sharp", a.sharp)
            put("sharp_label", a.sharpLabel); put("manualq", if (a.manualQ) 1 else 0); put("motion", if (a.motion) 1 else 0)
            put("emb", a.emb.toBlob()); put("thumb", a.thumb); put("analyzed", 1)
            if (a.lat != null && a.lon != null) { put("lat", a.lat); put("lon", a.lon) }
        }
        writableDatabase.update("photos", v, "id=?", arrayOf(id.toString()))
    }

    /** Viele Ergebnisse in einer einzigen Transaktion speichern (viel schneller als einzeln). */
    fun saveAnalysisBatch(list: List<Pair<Long, Analysis>>) {
        if (list.isEmpty()) return
        val d = writableDatabase
        d.beginTransaction()
        try { for ((id, a) in list) saveAnalysis(id, a); d.setTransactionSuccessful() } finally { d.endTransaction() }
    }

    fun markError(id: Long, msg: String) {
        val v = ContentValues().apply { put("error", msg); put("analyzed", 1) }
        writableDatabase.update("photos", v, "id=?", arrayOf(id.toString()))
    }

    class DupRow(val id: Long, val sha: String?, val phash: Long?, val emb: FloatArray?, val pixels: Long, val sharp: Double, val size: Long)

    fun dupRows(): List<DupRow> {
        val out = ArrayList<DupRow>()
        readableDatabase.rawQuery(
            "SELECT id, sha, phash, emb, w, h, sharp, size FROM photos WHERE analyzed=1 AND error IS NULL ORDER BY COALESCE(date,'0000'), id", null
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    DupRow(
                        c.getLong(0), c.getString(1), c.getString(2)?.let { java.lang.Long.parseUnsignedLong(it, 16) }, c.getBlob(3)?.toFloats(),
                        c.getLong(4) * c.getLong(5), c.getDouble(6), c.getLong(7),
                    )
                )
            }
        }
        return out
    }

    fun saveDupGroups(groups: List<Triple<Long, Int, Pair<String, Boolean>>>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.execSQL("UPDATE photos SET dup_group=0, dup_kind=NULL, dup_best=0")
            for ((id, g, kb) in groups) {
                db.execSQL("UPDATE photos SET dup_group=?, dup_kind=?, dup_best=? WHERE id=?", arrayOf<Any>(g, kb.first, if (kb.second) 1 else 0, id))
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    fun embeddings(): List<PhotoEmb> {
        val out = ArrayList<PhotoEmb>()
        readableDatabase.rawQuery("SELECT id, emb, lat, lon FROM photos WHERE emb IS NOT NULL AND error IS NULL ORDER BY id", null).use { c ->
            while (c.moveToNext()) out.add(PhotoEmb(c.getLong(0), c.getBlob(1).toFloats(), if (c.isNull(2)) null else c.getDouble(2), if (c.isNull(3)) null else c.getDouble(3)))
        }
        return out
    }

    fun saveTags(rows: List<Triple<Long, String, Pair<String, Double>>>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            for ((id, tags, cc) in rows) db.execSQL("UPDATE photos SET tags=?, category=?, conf=? WHERE id=?", arrayOf<Any>(tags, cc.first, cc.second, id))
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    // ---- Ordner -----------------------------------------------------------------------------------------------
    fun folders(): List<FolderDef> {
        val out = ArrayList<FolderDef>()
        readableDatabase.rawQuery("SELECT name, keywords FROM folders ORDER BY rowid", null).use { c ->
            while (c.moveToNext()) out.add(FolderDef(c.getString(0), c.getString(1) ?: ""))
        }
        return out
    }

    /** rel: Pfad eines schon vorhandenen Galerie-Albums (z. B. "Pictures/Garten/"); dorthin werden sortierte Fotos kopiert. */
    fun addFolder(name: String, keywords: String, rel: String = "") {
        val v = ContentValues().apply { put("name", name); put("keywords", keywords); put("rel", rel) }
        writableDatabase.insertWithOnConflict("folders", null, v, SQLiteDatabase.CONFLICT_IGNORE)
    }

    fun folderRels(): Map<String, String> {
        val m = HashMap<String, String>()
        readableDatabase.rawQuery("SELECT name, rel FROM folders", null).use { c -> while (c.moveToNext()) m[c.getString(0)] = c.getString(1) ?: "" }
        return m
    }

    /** Ordner entfernen: Fotos darin gehen zurück auf den Stapel (Dateien bleiben unverändert). */
    fun deleteFolder(name: String) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.execSQL("DELETE FROM folders WHERE name=?", arrayOf<Any>(name))
            db.execSQL("DELETE FROM manual WHERE folder=?", arrayOf<Any>(name))
            db.execSQL("UPDATE photos SET category=NULL WHERE category=?", arrayOf<Any>(name))
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    fun assign(ids: Collection<Long>, folder: String?) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (id in ids) {
                if (folder == null) db.execSQL("DELETE FROM manual WHERE photo_id=?", arrayOf<Any>(id))
                else db.execSQL("INSERT OR REPLACE INTO manual(photo_id, folder) VALUES(?,?)", arrayOf<Any>(id, folder))
                db.execSQL("UPDATE photos SET category=? WHERE id=?", arrayOf<Any?>(folder ?: "Nicht zugeordnet", id))
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }


    /** Zustand vor einer Verschiebung (Ordner + manuelle Zuordnung), damit „Rückgängig“ alles genau zurücksetzen kann. */
    class Snap(val category: String?, val manual: String?)

    fun snapshot(ids: Collection<Long>): Map<Long, Snap> {
        val out = HashMap<Long, Snap>()
        for (id in ids) {
            val cat = readableDatabase.rawQuery("SELECT category FROM photos WHERE id=?", arrayOf(id.toString())).use { if (it.moveToFirst()) it.getString(0) else null }
            val man = readableDatabase.rawQuery("SELECT folder FROM manual WHERE photo_id=?", arrayOf(id.toString())).use { if (it.moveToFirst()) it.getString(0) else null }
            out[id] = Snap(cat, man)
        }
        return out
    }

    fun restore(snap: Map<Long, Snap>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            for ((id, s) in snap) {
                if (s.manual == null) db.execSQL("DELETE FROM manual WHERE photo_id=?", arrayOf<Any>(id))
                else db.execSQL("INSERT OR REPLACE INTO manual(photo_id, folder) VALUES(?,?)", arrayOf<Any>(id, s.manual))
                db.execSQL("UPDATE photos SET category=? WHERE id=?", arrayOf<Any?>(s.category, id))
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    /** Orte, an denen deine Fotos entstanden sind (aus den GPS-Daten im Foto, nächster Ort im Ortsverzeichnis). */
    fun placeCounts(gaz: Gazetteer?): List<Pair<String, Int>> {
        if (gaz == null) return emptyList()
        val counts = HashMap<String, Int>()
        readableDatabase.rawQuery("SELECT lat, lon FROM photos WHERE lat IS NOT NULL AND lon IS NOT NULL AND error IS NULL", null).use { c ->
            while (c.moveToNext()) {
                val n = Geo.nearestPlace(c.getDouble(0), c.getDouble(1), gaz) ?: continue
                counts[n] = (counts[n] ?: 0) + 1
            }
        }
        return counts.entries.sortedByDescending { it.value }.map { Pair(it.key, it.value) }
    }

    /** Alle Fotos eines Galerie-Albums gehören fest in den gleichnamigen Ordner (sie sind ja schon dort einsortiert). */
    fun assignBucket(bucket: String, folder: String) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.execSQL("INSERT OR REPLACE INTO manual(photo_id, folder) SELECT id, ? FROM photos WHERE bucket=?", arrayOf<Any>(folder, bucket))
            db.execSQL("UPDATE photos SET category=? WHERE bucket=?", arrayOf<Any>(folder, bucket))
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    /** Manuelle Zuordnungen haben Vorrang vor der KI (auch nach erneutem Sortieren). */
    fun applyManual() {
        writableDatabase.execSQL("UPDATE photos SET category=(SELECT folder FROM manual WHERE photo_id=photos.id) WHERE id IN (SELECT photo_id FROM manual WHERE folder IN (SELECT name FROM folders))")
    }

    /** Löst die manuelle Zuordnung eines Ordners auf (Fotos liegen wieder auf dem Stapel) und gibt ihre Ids zurück. Nichts wird gelöscht. */
    fun releaseFolder(name: String): List<Long> {
        val ids = ArrayList<Long>()
        readableDatabase.rawQuery("SELECT id FROM photos WHERE category=?", arrayOf(name)).use { while (it.moveToNext()) ids.add(it.getLong(0)) }
        val d = writableDatabase
        d.beginTransaction()
        try {
            d.execSQL("DELETE FROM manual WHERE folder=?", arrayOf<Any>(name))
            d.execSQL("UPDATE photos SET category=NULL, conf=0 WHERE category=?", arrayOf<Any>(name))
            d.setTransactionSuccessful()
        } finally { d.endTransaction() }
        return ids
    }

    /** Foto zeigt nach dem Kopieren auf die neue Datei im Galerie-Ordner (Analyse, Ordner und Duplikat-Info bleiben). */
    fun repointPhoto(id: Long, uri: String, bucket: String) {
        writableDatabase.execSQL("UPDATE photos SET uri=?, bucket=? WHERE id=?", arrayOf<Any>(uri, bucket, id))
    }

    fun removePhotos(ids: Collection<Long>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (id in ids) { db.execSQL("DELETE FROM manual WHERE photo_id=?", arrayOf<Any>(id)); db.execSQL("DELETE FROM photos WHERE id=?", arrayOf<Any>(id)) }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    /** ALLES LÖSCHEN: Fotoliste, Ordner und Zuordnungen. Die Originalfotos in der Galerie bleiben unberührt. */
    fun wipe() {
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (t in listOf("manual", "photos", "folders")) db.execSQL("DELETE FROM $t")
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        db.execSQL("VACUUM")
    }

    fun resetSorting() {
        writableDatabase.execSQL("UPDATE photos SET category=NULL, tags=NULL, conf=0")
        writableDatabase.execSQL("DELETE FROM manual")
    }

    // ---- Text-Cache (KI-Vektoren der Suchbegriffe) ------------------------------------------------------------
    fun cachedText(p: String): FloatArray? =
        readableDatabase.rawQuery("SELECT vec FROM textcache WHERE prompt=?", arrayOf(p)).use { if (it.moveToFirst()) it.getBlob(0).toFloats() else null }

    fun cacheTexts(m: Map<String, FloatArray>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            for ((k, v) in m) db.execSQL("INSERT OR REPLACE INTO textcache(prompt, vec) VALUES(?,?)", arrayOf<Any>(k, v.toBlob()))
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }
}
