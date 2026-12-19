package ch.rm.photomaster.app

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.IntentSender
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import ch.rm.photomaster.core.ClipPreprocess
import ch.rm.photomaster.core.Data
import ch.rm.photomaster.core.Dates
import ch.rm.photomaster.core.Duplicates
import ch.rm.photomaster.core.FolderDef
import ch.rm.photomaster.core.Gazetteer
import ch.rm.photomaster.core.ImageMetrics
import ch.rm.photomaster.core.PhotoEmb
import ch.rm.photomaster.core.Scoring
import ch.rm.photomaster.core.Tagger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.util.Calendar
import java.util.concurrent.Executors
import java.util.Date
import java.text.SimpleDateFormat
import java.util.Locale

data class Progress(val stage: String, val done: Int, val total: Int)
const val DUP_ALBUM = "Duplikate"
const val BLUR_ALBUM = "Fotos unscharf"
class FolderIdea(val name: String, val count: Int, val kind: String)
class ExportItem(val name: String, val count: Int, val total: Int)
class ExportResult(val copied: Int, val already: Int, val failed: Int, val firstError: String?, val copiedTo: Map<Long, Pair<String, String>> = emptyMap())   // id -> (neue Uri, Zielordner)

data class Album(val name: String, val count: Int, val rel: String)

class Repo(val ctx: Context) {
    val db = Db(ctx)
    private var clip: ClipEngine? = null

    private var gaz: Gazetteer? = null
    /** Ortsverzeichnis (liegt in der App, offline). */
    @Synchronized fun gazetteer(): Gazetteer? {
        if (gaz == null) gaz = try { ctx.assets.open("places.tsv.gz").use { Gazetteer.load(it) } } catch (e: Exception) { null }
        return gaz
    }

    /** Nur wenn schon geladen (für die Oberfläche, damit nichts hängt). */
    fun gazetteerIfLoaded(): Gazetteer? = gaz

    @Synchronized fun engine(): ClipEngine = clip ?: ClipEngine(ModelStore.dir(ctx), db).also { clip = it }

    // ---- Import ------------------------------------------------------------------------------------------------
    fun listAlbums(): List<Album> {
        val counts = LinkedHashMap<String, Int>()
        val rels = HashMap<String, String>()
        ctx.contentResolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI, arrayOf(MediaStore.Images.Media.BUCKET_DISPLAY_NAME, MediaStore.Images.Media.RELATIVE_PATH),
            "${MediaStore.Images.Media.RELATIVE_PATH} NOT LIKE ?", arrayOf("Pictures/PhotoMaster/%"), null,
        )?.use { c ->
            while (c.moveToNext()) {
                val n = c.getString(0) ?: "Unbenannt"
                counts[n] = (counts[n] ?: 0) + 1
                if (n !in rels) rels[n] = c.getString(1) ?: ""
            }
        }
        return counts.map { Album(it.key, it.value, rels[it.key] ?: "") }.sortedByDescending { it.count }
    }

    private val dayFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)

    /** buckets == null: alle Alben. Liest nur Verweise und Vorschaubilder; die Fotos bleiben unverändert in der Galerie. */
    suspend fun importAlbums(buckets: Set<String>?, progress: (Progress) -> Unit): Int = withContext(Dispatchers.IO) {
        val known = db.knownUris()
        val year = Calendar.getInstance().get(Calendar.YEAR)
        val sel = StringBuilder("${MediaStore.Images.Media.RELATIVE_PATH} NOT LIKE ?")
        val args = ArrayList<String>(); args.add("Pictures/PhotoMaster/%")
        if (buckets != null && buckets.isNotEmpty()) {
            sel.append(" AND ${MediaStore.Images.Media.BUCKET_DISPLAY_NAME} IN (${buckets.joinToString(",") { "?" }})")
            args.addAll(buckets)
        }
        class Row(val uri: Uri, val name: String, val size: Long, val date: String?, val w: Int, val h: Int, val bucket: String?)
        val rows = ArrayList<Row>()
        ctx.contentResolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            arrayOf(
                MediaStore.Images.Media._ID, MediaStore.Images.Media.DISPLAY_NAME, MediaStore.Images.Media.SIZE, MediaStore.Images.Media.DATE_TAKEN,
                MediaStore.Images.Media.WIDTH, MediaStore.Images.Media.HEIGHT, MediaStore.Images.Media.BUCKET_DISPLAY_NAME, MediaStore.Images.Media.RELATIVE_PATH,
            ),
            sel.toString(), args.toTypedArray(), "${MediaStore.Images.Media.DATE_TAKEN} DESC",
        )?.use { c ->
            while (c.moveToNext()) {
                val uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, c.getLong(0))
                if (uri.toString() in known) continue
                val name = c.getString(1) ?: "foto"
                val taken = c.getLong(3)
                val date = if (taken > 0) dayFmt.format(Date(taken)).takeIf { it.substring(0, 4).toInt() in 1990..(year + 1) } else Dates.fromFilename(name, year)
                rows.add(Row(uri, name, c.getLong(2), date, c.getInt(4), c.getInt(5), (c.getString(6) ?: "").let { b -> if ((c.getString(7) ?: "").lowercase().contains("whatsapp") && !b.lowercase().contains("whatsapp")) "WhatsApp" else b }))
            }
        }
        var done = 0
        progress(Progress("Fotos werden eingelesen …", 0, rows.size))
        for (chunk in rows.chunked(16)) {
            val thumbs = coroutineScope { chunk.map { r -> async { ImageLoader.quickThumb(ctx, r.uri) } }.awaitAll() }
            for ((i, r) in chunk.withIndex()) db.insertPhoto(r.uri.toString(), r.name, r.size, r.date, r.w, r.h, r.bucket, thumbs[i])
            done += chunk.size
            progress(Progress("Fotos werden eingelesen …", done, rows.size))
        }
        rows.size
    }

    suspend fun importUris(uris: List<Uri>, progress: (Progress) -> Unit): Int = withContext(Dispatchers.IO) {
        val known = db.knownUris()
        val year = Calendar.getInstance().get(Calendar.YEAR)
        var n = 0
        for ((i, u) in uris.withIndex()) {
            progress(Progress("Fotos werden eingelesen …", i, uris.size))
            if (u.toString() in known) continue
            var name = "foto"
            var size = 0L
            ctx.contentResolver.query(u, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME, android.provider.OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) { name = c.getString(0) ?: name; size = c.getLong(1) }
            }
            db.insertPhoto(u.toString(), name, size, Dates.fromFilename(name, year), 0, 0, "Auswahl", ImageLoader.quickThumb(ctx, u))
            n++
        }
        progress(Progress("Fotos werden eingelesen …", uris.size, uris.size))
        n
    }

    /** WhatsApp (oder ein anderer Messenger-Ordner) direkt einlesen: geht in alle Unterordner (Images, Sent, Private ...) und nimmt jedes Bild auf,
     *  auch wenn die Galerie es nicht anzeigt. Originale bleiben liegen. Doppelte und dreifache Bilder erkennt danach dieselbe Analyse wie bei allen Fotos. */
    suspend fun importTree(tree: Uri, progress: (Progress) -> Unit): Int = withContext(Dispatchers.IO) {
        val known = db.knownUris()
        val year = Calendar.getInstance().get(Calendar.YEAR)
        val found = ArrayList<Triple<Uri, String, Pair<Long, Long>>>()   // uri, name, (size, geaendert)
        val skip = listOf("sticker", "profile", "statuses", "avatar", "backup", "databases")
        fun walk(docId: String, depth: Int) {
            if (depth > 8) return
            val kids = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId)
            val subs = ArrayList<String>()
            ctx.contentResolver.query(kids, arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_SIZE, DocumentsContract.Document.COLUMN_LAST_MODIFIED), null, null, null,
            )?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getString(0); val nm = c.getString(1) ?: continue; val mime = c.getString(2) ?: ""
                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        if (skip.none { nm.lowercase().contains(it) }) subs.add(id)
                    } else if (mime.startsWith("image/") && mime != "image/gif" && !nm.startsWith(".")) {
                        found.add(Triple(DocumentsContract.buildDocumentUriUsingTree(tree, id), nm, Pair(c.getLong(3), c.getLong(4))))
                    }
                }
            }
            for (s in subs) walk(s, depth + 1)
        }
        walk(DocumentsContract.getTreeDocumentId(tree), 0)
        var n = 0
        for ((i, f) in found.withIndex()) {
            progress(Progress("WhatsApp-Bilder werden eingelesen …", i, found.size))
            if (f.first.toString() in known) continue
            val date = Dates.fromFilename(f.second, year) ?: if (f.third.second > 0) dayFmt.format(Date(f.third.second)) else null
            db.insertPhoto(f.first.toString(), f.second, f.third.first, date, 0, 0, "WhatsApp", ImageLoader.quickThumb(ctx, f.first))
            n++
        }
        progress(Progress("WhatsApp-Bilder werden eingelesen …", found.size, found.size))
        n
    }

    // ---- Analyse + Sortieren -----------------------------------------------------------------------------------
    /** Kompletter Ablauf: Fotos analysieren -> Duplikate -> Motive erkennen und in DEINE Ordner sortieren. */
    suspend fun analyzeAndSort(progress: (Progress) -> Unit, cancelled: () -> Boolean, allowed: Set<String>? = null, srcIds: Set<Long> = emptySet()): Map<String, Int> = withContext(Dispatchers.Default) {
        val clip = engine()
        if (!analyzePending(clip, progress, cancelled)) { clip.closeVision(); return@withContext emptyMap() }
        progress(Progress("Duplikate werden gesucht …", 0, 1))
        clip.closeVision()                                  // Speicher freigeben, bevor das Text-Modell geladen wird
        findDuplicates()
        if (cancelled()) return@withContext emptyMap()
        progress(Progress("Motive werden erkannt und in deine Ordner sortiert …", 0, 1))
        val fill = tagAll(allowed, srcIds)
        clip.closeText()
        progress(Progress("Fertig", 1, 1))
        fill
    }

    /** Analysiert alle Fotos, die noch nicht analysiert sind. false = abgebrochen. Vorbereiten (3 Kerne) und KI-Modell laufen gleichzeitig; das Ergebnis jedes Fotos ist dasselbe wie nacheinander. */
    private suspend fun analyzePending(clip: ClipEngine, progress: (Progress) -> Unit, cancelled: () -> Boolean): Boolean = coroutineScope {
        val todo = db.pendingAnalysis()
        if (todo.isEmpty()) return@coroutineScope true
        val pool = Executors.newFixedThreadPool(3)
        val disp = pool.asCoroutineDispatcher()
        try {
            val chunks = todo.chunked(6)
            suspend fun prep(ch: List<Pair<Long, String>>): List<Prepared> = coroutineScope {
                ch.map { async(disp) { prepare(it.first, Uri.parse(it.second)) } }.awaitAll()
            }
            var next = async { prep(chunks[0]) }
            var done = 0
            for (k in chunks.indices) {
                val cur = next.await()
                if (k + 1 < chunks.size) next = async { prep(chunks[k + 1]) }
                val ok = ArrayList<Pair<Long, Db.Analysis>>()
                for (p in cur) {
                    if (cancelled()) { db.saveAnalysisBatch(ok); next.cancel(); return@coroutineScope false }
                    progress(Progress("Foto ${done + 1} von ${todo.size} wird analysiert", done, todo.size))
                    if (p.x == null || p.build == null) db.markError(p.id, p.err ?: "Unbekannter Fehler")
                    else try { ok.add(Pair(p.id, p.build.invoke(clip.encodePrepared(p.x)))) }
                    catch (e: Exception) { db.markError(p.id, "${e.javaClass.simpleName}: ${e.message}") }
                    catch (e: OutOfMemoryError) { db.markError(p.id, "Zu wenig Speicher für dieses Foto") }
                    done++
                }
                db.saveAnalysisBatch(ok)
            }
            true
        } finally { disp.close(); pool.shutdown() }
    }

    /** Nur analysieren (ohne Ordner): damit die KI danach Ordner vorschlagen kann. */
    suspend fun analyzeOnly(progress: (Progress) -> Unit, cancelled: () -> Boolean): Boolean = withContext(Dispatchers.Default) {
        val clip = engine()
        val ok = analyzePending(clip, progress, cancelled)
        clip.closeVision()
        ok
    }

    /** Schlägt Ordner vor: häufige Themen in deinen Fotos (Essen, Hunde, Autos, Strand …) und Orte aus den GPS-Daten. Nichts wird angelegt, bevor du wählst. */
    fun suggestFolders(places: List<Pair<String, Int>>): List<FolderIdea> {
        val embs = db.embeddings()
        if (embs.isEmpty()) return emptyList()
        val clip = engine()
        val tax = Data.TAXONOMY
        val text = clip.textEncoder.encode(tax.map { it.second } + Data.NEUTRAL)
        val probs = Scoring.scoreLabels(embs.map { it.emb }, text)
        clip.closeText()
        val counts = IntArray(tax.size)
        for (p in probs) {
            var b = 0
            for (j in 1 until p.size) if (p[j] > p[b]) b = j
            if (b < tax.size && p[b] >= Tagger.ACCEPT) counts[b]++
        }
        val have = db.folders().map { it.name.lowercase() }.toSet()
        val themes = tax.indices.filter { counts[it] >= 5 && tax[it].first.lowercase() !in have }
            .sortedByDescending { counts[it] }.take(14).map { FolderIdea(tax[it].first, counts[it], "Thema") }
        val orte = places.filter { it.second >= 5 && it.first.lowercase() !in have }.take(8).map { FolderIdea(it.first, it.second, "Ort") }
        return themes + orte
    }

    /** Alles, was ohne das KI-Modell geht (Lesen, Dekodieren, Schärfe, Hash, Vorschaubild, GPS). Läuft parallel auf mehreren Kernen, während das Modell das vorige Foto rechnet. */
    private class Prepared(val id: Long, val x: FloatArray?, val build: ((FloatArray) -> Db.Analysis)?, val err: String?)

    private fun prepare(id: Long, uri: Uri): Prepared = try {
        val bytes = ImageLoader.readBytes(ctx.contentResolver, uri)
        val sha = ImageLoader.sha256(bytes)
        val (bmp, info) = ImageLoader.decode(bytes) ?: throw IllegalStateException("Format nicht lesbar")
        val argb = ImageLoader.pixels(bmp)
        val x = ClipPreprocess.fromArgb(argb, bmp.width, bmp.height)
        val small = ImageLoader.scaleLong(bmp, 800)
        val g = ImageLoader.gray(if (small === bmp) argb else ImageLoader.pixels(small))
        val q = ImageMetrics.quality(g, small.width, small.height)
        val ph = ImageMetrics.hex(ImageMetrics.phash(g, small.width, small.height))
        val thumb = ImageLoader.thumbBytes(bmp)
        val gps = ImageLoader.gps(bytes)
        Prepared(id, x, { emb -> Db.Analysis(sha, info.third, info.first, info.second, ph, q.score, q.label, q.manual, q.motion, emb, thumb, gps?.first, gps?.second) }, null)
    } catch (e: Exception) {
        Prepared(id, null, null, "${e.javaClass.simpleName}: ${e.message}")
    } catch (e: OutOfMemoryError) {
        Prepared(id, null, null, "Zu wenig Speicher für dieses Foto")
    }

    fun findDuplicates() {
        val rows = db.dupRows()
        val groups = Duplicates.find(
            rows.map { it.sha }, rows.map { it.phash }, rows.map { it.emb }, rows.map { it.pixels }, rows.map { it.sharp }, rows.map { it.size },
            window = if (rows.size > 3000) 400 else Int.MAX_VALUE,
        )
        val out = ArrayList<Triple<Long, Int, Pair<String, Boolean>>>()
        for ((gi, g) in groups.withIndex()) for (m in g.members) out.add(Triple(rows[m].id, gi + 1, Pair(g.kind, m == g.best)))
        db.saveDupGroups(out)
    }

    private fun tagsJson(tags: List<Pair<String, Float>>): String {
        val a = JSONArray()
        for ((n, v) in tags) a.put(JSONArray().put(n).put(v.toDouble()))
        return a.toString()
    }

    /** allowed/srcIds: Fotos aus den gewählten Quell-Ordnern dürfen nur in die gewählten Ziel-Ordner (sonst „Unsicher“). Der KI-Filter selbst bleibt unverändert. */
    fun tagAll(allowed: Set<String>? = null, srcIds: Set<Long> = emptySet()): Map<String, Int> {
        val clip = engine()
        val folders: List<FolderDef> = db.folders().filter { !isSourceName(it.name) }   // Messenger-Ordner (WhatsApp ...) sind Quellen: dorthin sortiert die KI nichts
        val embs = db.embeddings()
        val out = Tagger.tag(embs, folders, clip.textEncoder, onlyOwn = true, gaz = gazetteer())
        val low = allowed?.map { it.lowercase() }?.toSet()
        db.saveTags(out.results.map {
            val cat = if (low != null && it.id in srcIds && it.category != UNASSIGNED && it.category.lowercase() !in low) UNASSIGNED else it.category
            Triple(it.id, tagsJson(it.tags), Pair(cat, it.conf.toDouble()))
        })
        db.applyManual()
        return out.fill
    }

    // ---- Auf dem Handy speichern / löschen ---------------------------------------------------------------------
    /** In welchen Galerie-Ordner ein Foto beim Export kommt: stark unscharfe -> "Fotos unscharf", überzählige Duplikate -> "Duplikate", sonst sein Ordner. */
    /** Prüft, dass die Kopie wirklich lesbar im Zielordner liegt (gleiche Größe wie das Original), bevor ein Original entfernt werden darf. */
    fun verifyCopy(src: String, dst: String): Boolean = try {
        val a = ctx.contentResolver.openInputStream(Uri.parse(src))?.use { ins -> var n = 0L; val b = ByteArray(65536); while (true) { val r = ins.read(b); if (r < 0) break; n += r }; n } ?: -1L
        val c = ctx.contentResolver.openInputStream(Uri.parse(dst))?.use { ins -> var n = 0L; val b = ByteArray(65536); while (true) { val r = ins.read(b); if (r < 0) break; n += r }; n } ?: -2L
        a > 0 && a == c
    } catch (e: Exception) { false }

    fun isMessengerName(n: String): Boolean = listOf("whatsapp", "telegram", "signal", "messenger").any { n.lowercase().contains(it) }
    /** Quell-Ordner: Messenger und „Duplikate“. Dorthin sortiert die KI von selbst nichts; ihre Fotos werden beim Sortieren auf die anderen Ordner verteilt. */
    fun isSourceName(n: String): Boolean = isMessengerName(n) || n.trim().equals(DUP_ALBUM, true)

    fun isWhatsApp(p: Photo): Boolean = p.bucket?.lowercase()?.contains("whatsapp") == true

    fun exportTarget(p: Photo): String? {
        if (p.error != null) return null
        if (p.sharpLabel == "stark_unscharf" && !p.manualQ) return BLUR_ALBUM
        if (p.dupGroup > 0 && !p.dupBest) return DUP_ALBUM
        val c = p.category
        return if (c != null && c != UNASSIGNED) c else null
    }

    /** Foto liegt schon im gleichnamigen Galerie-Album: wird nicht noch einmal kopiert. */
    private fun alreadyThere(p: Photo, target: String) = p.bucket != null && p.bucket.trim().equals(target, true)

    /** Liste für den Export-Dialog: alle deine Ordner plus die von der App angelegten Ordner "Duplikate" und "Fotos unscharf", mit der Zahl der Fotos, die noch kopiert werden müssen. */
    fun exportPlan(): List<ExportItem> {
        val fresh = LinkedHashMap<String, Int>()
        val all = LinkedHashMap<String, Int>()
        for (f in db.folders()) if (f.name != UNASSIGNED) { fresh[f.name] = 0; all[f.name] = 0 }
        for (p in db.photos()) {
            val t = exportTarget(p) ?: continue
            all[t] = (all[t] ?: 0) + 1
            if (!alreadyThere(p, t)) fresh[t] = (fresh[t] ?: 0) + 1
        }
        return all.filter { it.value > 0 || (it.key != DUP_ALBUM && it.key != BLUR_ALBUM) }.map { ExportItem(it.key, fresh[it.key] ?: 0, it.value) }.sortedWith(compareByDescending<ExportItem> { it.count > 0 }.thenByDescending { it.count })
    }

    /** Kopiert die Fotos der gewählten Ordner in normale Galerie-Ordner (Originale bleiben, Dateinamen und Aufnahmedatum unverändert, schon vorhandene Fotos werden übersprungen). */
    suspend fun saveSorted(names: Set<String>, onlyIds: Set<Long>? = null, progress: (Progress) -> Unit): ExportResult = withContext(Dispatchers.IO) {
        val lower = names.map { it.lowercase() }.toSet()
        var already = 0
        val list = ArrayList<Pair<Photo, String>>()
        for (p in db.photos()) {
            if (onlyIds != null && p.id !in onlyIds) continue
            val t = exportTarget(p) ?: continue
            if (t.lowercase() !in lower) continue
            if (alreadyThere(p, t)) already++ else list.add(Pair(p, t))
        }
        val rels = db.folderRels()
        var n = 0
        var failed = 0
        var firstError: String? = null
        val copiedTo = LinkedHashMap<Long, Pair<String, String>>()
        for ((i, pt) in list.withIndex()) {
            val (p, t) = pt
            progress(Progress("Fotos werden gespeichert …", i, list.size))
            try {
                val src = Uri.parse(p.uri)
                val mime = ctx.contentResolver.getType(src) ?: "image/jpeg"
                val rel = targetPath(t, rels[t] ?: "")
                if (existsInAlbum(p.name, rel)) { already++; continue }          // schon im Ordner: nicht doppelt kopieren
                val v = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, p.name)
                    put(MediaStore.Images.Media.MIME_TYPE, mime)
                    put(MediaStore.Images.Media.RELATIVE_PATH, rel)
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                takenOf(src)?.let { v.put(MediaStore.Images.Media.DATE_TAKEN, it) }   // Aufnahmedatum bleibt, der Zeitstrahl der Galerie stimmt
                val dst = ctx.contentResolver.insert(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), v)
                    ?: throw IllegalStateException("Android hat das Anlegen in $rel abgelehnt")
                try {
                    ctx.contentResolver.openInputStream(src)!!.use { ins -> ctx.contentResolver.openOutputStream(dst)!!.use { ins.copyTo(it) } }
                    val done = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
                    ctx.contentResolver.update(dst, done, null, null)
                } catch (e: Exception) {
                    try { ctx.contentResolver.delete(dst, null, null) } catch (x: Exception) { }
                    throw e
                }
                n++
                copiedTo[p.id] = Pair(dst.toString(), t)
            } catch (e: Exception) {
                failed++
                if (firstError == null) firstError = "${e.javaClass.simpleName}: ${e.message}"
            }
        }
        progress(Progress("Fertig", list.size, list.size))
        ExportResult(n, already, failed, firstError, copiedTo)
    }

    private fun takenOf(src: Uri): Long? = try {
        ctx.contentResolver.query(src, arrayOf(MediaStore.Images.Media.DATE_TAKEN), null, null, null)?.use { c -> if (c.moveToFirst() && !c.isNull(0) && c.getLong(0) > 0) c.getLong(0) else null }
    } catch (e: Exception) { null }

    private fun existsInAlbum(name: String, rel: String): Boolean = try {
        ctx.contentResolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI, arrayOf(MediaStore.Images.Media._ID),
            "${MediaStore.Images.Media.DISPLAY_NAME}=? AND ${MediaStore.Images.Media.RELATIVE_PATH}=?", arrayOf(name, rel), null,
        )?.use { it.moveToFirst() } ?: false
    } catch (e: Exception) { false }

    /** Vorhandenes Album des Nutzers, sonst ein ganz normaler Ordner Pictures/<Ordnername>/. Dateinamen bleiben wie im Original. Android erlaubt neue Bilder nur unter Pictures/ und DCIM/. */
    private fun targetPath(category: String, rel: String): String {
        if (rel.isNotEmpty() && (rel.startsWith("Pictures/") || rel.startsWith("DCIM/"))) return rel.trimEnd('/') + "/"
        return "Pictures/" + category.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim() + "/"
    }

    /** Löschen vom Handy: Android fragt selbst nach (Systemdialog). Nur für Fotos aus der Galerie möglich. */
    fun deleteRequest(ids: Collection<Long>): Pair<IntentSender?, List<Long>> {
        val byId = db.photos().associateBy { it.id }
        val ok = ids.mapNotNull { byId[it] }.filter { Uri.parse(it.uri).authority == MediaStore.AUTHORITY }
        if (ok.isEmpty()) return Pair(null, emptyList())
        val sender = MediaStore.createDeleteRequest(ctx.contentResolver, ok.map { Uri.parse(it.uri) }).intentSender
        return Pair(sender, ok.map { it.id })
    }

    /** Originale aus einem Dokument-Ordner (direkt eingelesener WhatsApp-Ordner) entfernen. Gibt die erfolgreich entfernten Ids zurück. */
    fun deleteDocs(ids: Collection<Long>): List<Long> {
        val byId = db.photos().associateBy { it.id }
        val out = ArrayList<Long>()
        for (id in ids) {
            val p = byId[id] ?: continue
            val u = Uri.parse(p.uri)
            if (u.authority == MediaStore.AUTHORITY) continue
            try { if (DocumentsContract.deleteDocument(ctx.contentResolver, u)) out.add(id) } catch (e: Exception) { }
        }
        return out
    }
}
