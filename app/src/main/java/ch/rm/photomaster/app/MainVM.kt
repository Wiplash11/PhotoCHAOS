package ch.rm.photomaster.app

import android.app.Application
import android.content.IntentSender
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import ch.rm.photomaster.core.Agent
import ch.rm.photomaster.core.Concepts
import ch.rm.photomaster.core.FolderDef
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray

class ChatMsg(val fromUser: Boolean, val text: String)
class DeleteReq(val sender: IntentSender, val ids: List<Long>, val repoint: Map<Long, Pair<String, String>>? = null)
class Suggestion(val title: String, val detail: String, val button: String, val action: String)

const val UNASSIGNED = "Nicht zugeordnet"

class MainVM(app: Application) : AndroidViewModel(app) {
    val repo = Repo(app)
    val photos = MutableStateFlow<List<Photo>>(emptyList())
    val folders = MutableStateFlow<List<FolderDef>>(emptyList())
    val progress = MutableStateFlow<Progress?>(null)
    val message = MutableStateFlow<String?>(null)
    val modelsReady = MutableStateFlow(ModelStore.ready(app))
    val modelProgress = MutableStateFlow<Float?>(null)
    val modelError = MutableStateFlow<String?>(null)
    val deleteReq = MutableStateFlow<DeleteReq?>(null)
    val diagnoseText = MutableStateFlow<String?>(null)
    val chat = MutableStateFlow(listOf(ChatMsg(false, "Hallo! Ich bin dein KI-Agent. Lege Ordner an (der Name ist das Suchwort der KI) und sage „sortieren“. Mit „Hilfe“ zeige ich dir Vorschläge.")))
    val places = MutableStateFlow<List<Pair<String, Int>>>(emptyList())
    @Volatile var offerUndo = false
    private var lastUndo: Map<Long, Db.Snap>? = null
    private var lowBat = false

    /** Abbruch durch dich oder bei fast leerem Akku (ohne Ladegerät). Bereits Analysiertes bleibt gespeichert; beim nächsten Start geht es dort weiter. */
    private fun stopNow(): Boolean {
        if (cancelled) return true
        val i = getApplication<android.app.Application>().registerReceiver(null, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))
        if (i != null) {
            val lvl = i.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, 100) * 100 / maxOf(1, i.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100))
            val charging = i.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, 0).let { it == android.os.BatteryManager.BATTERY_STATUS_CHARGING || it == android.os.BatteryManager.BATTERY_STATUS_FULL }
            if (lvl <= 8 && !charging) { lowBat = true; cancelled = true; return true }
        }
        return false
    }
    private fun abortedText() = if (lowBat) { lowBat = false; "Akku fast leer: pausiert. Alles bisher Analysierte ist gespeichert. Lade das Handy und starte erneut, es geht dort weiter." } else "Abgebrochen. Bereits analysierte Fotos bleiben gespeichert."
    val pendingFilter = MutableStateFlow<String?>(null)
    val pendingOpenFolder = MutableStateFlow<String?>(null)
    val pendingTab = MutableStateFlow<Int?>(null)
    private var job: Job? = null
    @Volatile private var cancelled = false
    private val thumbs = LruCache<Long, ImageBitmap>(700)

    init { refresh(); if (!modelsReady.value) installModels(); viewModelScope.launch(Dispatchers.IO) { repo.gazetteer() } }

    val plan = MutableStateFlow<List<ExportItem>>(emptyList())

    fun refresh() {
        viewModelScope.launch(Dispatchers.IO) {
            val p = repo.db.photos(); val f = repo.db.folders()
            photos.value = p; folders.value = f
            places.value = try { repo.db.placeCounts(repo.gazetteer()) } catch (e: Exception) { emptyList() }
            plan.value = try { repo.exportPlan() } catch (e: Exception) { emptyList() }
        }
    }

    private fun say(t: String) { chat.value = chat.value + ChatMsg(false, t) }
    fun toast(t: String, undo: Boolean = false) { offerUndo = undo; message.value = t }

    fun installModels() {
        modelError.value = null
        viewModelScope.launch(Dispatchers.IO) {
            try {
                modelProgress.value = 0f
                ModelStore.install(getApplication()) { modelProgress.value = it }
                modelsReady.value = ModelStore.ready(getApplication())
            } catch (e: Throwable) {
                modelError.value = "Die KI-Modelle konnten nicht installiert werden: ${e.message}. Ist genug Speicher frei (mind. 700 MB)?"
            } finally { modelProgress.value = null }
        }
    }

    // ---- Thumbnails ---------------------------------------------------------------------------------------------
    suspend fun thumb(id: Long): ImageBitmap? {
        thumbs.get(id)?.let { return it }
        return withContext(Dispatchers.IO) {
            val b = repo.db.thumb(id) ?: return@withContext null
            val bmp = BitmapFactory.decodeByteArray(b, 0, b.size) ?: return@withContext null
            val ib = bmp.asImageBitmap()
            thumbs.put(id, ib); ib
        }
    }

    suspend fun full(p: Photo): ImageBitmap? = withContext(Dispatchers.IO) { ImageLoader.full(getApplication(), Uri.parse(p.uri), 1600)?.asImageBitmap() }

    // ---- Import --------------------------------------------------------------------------------------------------
    fun listAlbums(cb: (List<Album>) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) { val a = try { repo.listAlbums() } catch (e: Exception) { emptyList() }; withContext(Dispatchers.Main) { cb(a) } }
    }

    fun importAlbums(buckets: Set<String>?) = runJob { 
        val n = repo.importAlbums(buckets) { progress.value = it }
        toast(if (n == 0) "Keine neuen Fotos gefunden." else "$n Foto(s) importiert. Lege jetzt deine Ordner an und tippe auf „Automatisch analysieren & sortieren“.")
        say(if (n == 0) "Keine neuen Fotos gefunden." else "$n Foto(s) liegen jetzt auf dem Stapel.")
    }

    /** Vorhandene Galerie-Alben werden zu deinen Ordnern (Albumname = Suchwort). Ihre Fotos bleiben dort und zählen mit.
     *  Lose Fotos (z. B. aus Kamera) legt die KI danach automatisch in diese Ordner. */
    fun setupImport(asFolders: List<Album>, sortFrom: Set<String>) {
        var added = 0
        val mapped = ArrayList<Pair<String, String>>()
        for (a in asFolders) {
            val n = sanitize(a.name)
            if (n.isEmpty() || n.equals(UNASSIGNED, true)) continue
            val exists = folders.value.any { it.name.equals(n, true) } || repo.db.folders().any { it.name.equals(n, true) }
            if (!exists) { repo.db.addFolder(n, "", a.rel); added++ }
            mapped.add(Pair(a.name, n))
        }
        if (added > 0) say("$added vorhandene Album(en) als Ordner übernommen. Ihre Fotos bleiben unberührt; der Albumname ist jetzt das Suchwort der KI.")
        val buckets = HashSet<String>(sortFrom)
        for (a in asFolders) buckets.add(a.name)
        if (buckets.isEmpty()) { refresh(); toast("Nichts ausgewählt."); return }
        runJob {
            val n = repo.importAlbums(buckets) { progress.value = it }
            for ((bucket, folder) in mapped) repo.db.assignBucket(bucket, folder)
            toast("$n Foto(s) eingelesen. Tippe auf „Automatisch analysieren & sortieren“.")
            say("$n Foto(s) eingelesen. Die Fotos in deinen Alben zählen schon in ihren Ordnern. Alle anderen sortiert die KI nach dem Ordnernamen.")
        }
    }

    fun importTree(tree: Uri) = runJob {
        val n = repo.importTree(tree) { progress.value = it }
        toast("$n WhatsApp-Bild(er) eingelesen.")
        say("$n Bild(er) aus dem Messenger-Ordner eingelesen. Beim Analysieren werden sie wie alle anderen Fotos auf deine Ordner verteilt, und Doppelte werden gefunden.")
    }

    fun importUris(uris: List<Uri>) = runJob {
        val n = repo.importUris(uris) { progress.value = it }
        toast("$n Foto(s) importiert.")
        say("$n Foto(s) liegen jetzt auf dem Stapel.")
    }

    private fun runJob(block: suspend () -> Unit) {
        if (job?.isActive == true) { toast("Es läuft bereits ein Vorgang."); return }
        cancelled = false
        job = viewModelScope.launch {
            AnalysisService.start(getApplication())
            try { block() } catch (e: Throwable) { toast("Fehler: ${e.message}") }
            finally { progress.value = null; AnalysisService.stop(getApplication()); refresh() }
        }
    }

    fun cancelWork() { cancelled = true }

    // ---- Ordner --------------------------------------------------------------------------------------------------
    fun addFolder(name: String, keywords: String): Boolean {
        if (folders.value.any { it.name.equals(name, true) } || name.equals(UNASSIGNED, true)) { toast("Diesen Ordner gibt es schon."); return false }
        repo.db.addFolder(name, keywords); refresh(); return true
    }

    fun deleteFolder(name: String) { repo.db.deleteFolder(name); refresh(); toast("Ordner „$name“ gelöscht. Die Fotos liegen wieder auf dem Stapel.") }

    // ---- Analysieren + Sortieren ---------------------------------------------------------------------------------
    fun analyzeAndSort() {
        if (!modelsReady.value) { toast("Die KI-Modelle sind noch nicht installiert."); return }
        if (photos.value.isEmpty()) { toast("Importiere zuerst Fotos."); return }
        if (folders.value.isEmpty()) { suggestIdeas(); return }      // noch keine Ordner: erst analysieren, dann schlägt die KI Ordner vor
        runJob {
            val t0 = System.currentTimeMillis()
            // WhatsApp wird immer mitgenommen: neue Bilder einlesen, Quell-Ordner (WhatsApp, Duplikate) auflösen, damit ihre Fotos mit allen anderen zusammen sortiert werden
            val was = withContext(Dispatchers.IO) { repo.listAlbums().filter { it.rel.lowercase().contains("whatsapp") || it.name.lowercase().contains("whatsapp") }.map { it.name }.toSet() }
            if (was.isNotEmpty()) repo.importAlbums(was) { progress.value = it }
            val src = HashSet<Long>()
            withContext(Dispatchers.IO) { for (f in repo.db.folders()) if (repo.isSourceName(f.name)) src.addAll(repo.db.releaseFolder(f.name)) }
            val fill = repo.analyzeAndSort({ progress.value = it }, { stopNow() })
            if (!cancelled) withContext(Dispatchers.IO) {
                val wa = repo.db.photos().filter { repo.isWhatsApp(it) }.map { it.id }
                parkDuplicates(src + wa)       // echte Duplikate bleiben im Ordner „Duplikate“
            }
            if (cancelled) { val t = abortedText(); toast(t); say(t) }
            else {
                val total = fill.values.sum()
                val txt = if (fill.isEmpty()) "Die KI hat kein Foto sicher einem deiner Ordner zugeordnet." else "Sortiert: " + fill.entries.sortedByDescending { it.value }.joinToString(", ") { "${it.key.split("/").last()} ${it.value}" }
                val errs = repo.db.photos().filter { it.error != null }
                val min = (System.currentTimeMillis() - t0) / 60000.0
                toast("Fertig. $total Foto(s) in deine Ordner sortiert."); say(txt)
                say("Bericht: Dauer ${"%.1f".format(min)} Min. · ${repo.db.photos().size} Fotos insgesamt · ${errs.size} nicht lesbar" + (if (errs.isNotEmpty()) " (Liste: Reiter „Alle Fotos“ → Fehler). Erste: " + errs.take(3).joinToString { "${it.name}: ${it.error}" } else "."))
                openExport()        // gleich anbieten: die KI-Ordnerstruktur in die Galerie exportieren (alle Ordner mit neuen Fotos sind vorgewählt)
            }
        }
    }

    /** Echte Duplikate bleiben im App-Ordner „Duplikate“ (falls es ihn gibt). */
    private fun parkDuplicates(ids: Set<Long>) {
        val dups = repo.db.photos().filter { it.id in ids && it.dupGroup > 0 && !it.dupBest }.map { it.id }
        if (dups.isEmpty()) return
        if (repo.db.folders().none { it.name.trim().equals(DUP_ALBUM, true) }) repo.db.addFolder(DUP_ALBUM, "")   // „Duplikate“ legt die App selbst an
        val dupFolder = repo.db.folders().first { it.name.trim().equals(DUP_ALBUM, true) }
        repo.db.assign(dups, dupFolder.name)
    }

    fun defaultTargets(sources: Set<String>): Set<String> = folders.value.map { it.name }.filter { it !in sources && !repo.isSourceName(it) }.toSet()

    fun sortOutFolder(name: String) = sortFolders(setOf(name), defaultTargets(setOf(name)))

    /** Quell-Ordner (z. B. WhatsApp Images, Duplikate) analysieren: Duplikate werden verglichen und bleiben in „Duplikate“, alle anderen Fotos kommen in die gewählten Ziel-Ordner. */
    fun sortFolders(sources: Set<String>, targets: Set<String>) {
        if (!modelsReady.value) { toast("Die KI-Modelle sind noch nicht installiert."); return }
        if (targets.isEmpty()) { toast("Wähle mindestens einen Ziel-Ordner."); return }
        if (sources.isEmpty()) { toast("Wähle mindestens einen Quell-Ordner."); return }
        runJob {
            val ids = HashSet<Long>()
            withContext(Dispatchers.IO) { for (n in sources) ids.addAll(repo.db.photos().filter { it.category == n }.map { it.id }); lastUndo = repo.db.snapshot(ids); for (n in sources) repo.db.releaseFolder(n) }
            if (ids.isEmpty()) { toast("In den gewählten Ordnern liegen keine Fotos."); return@runJob }
            refresh()
            repo.analyzeAndSort({ progress.value = it }, { stopNow() }, targets, ids)
            if (cancelled) { toast(abortedText()); return@runJob }
            withContext(Dispatchers.IO) { parkDuplicates(ids) }
            val after = repo.db.photos().filter { it.id in ids }
            val dups = after.count { it.dupGroup > 0 && !it.dupBest }
            val by = after.filter { !(it.dupGroup > 0 && !it.dupBest) }.groupingBy { it.category }.eachCount()
            val parts = by.entries.filter { it.key != null && it.key != UNASSIGNED }.sortedByDescending { it.value }.joinToString(", ") { "${it.key!!.split("/").last()} ${it.value}" }
            val left = by[UNASSIGNED] ?: 0
            say("${after.size} Foto(s) aus ${sources.joinToString(", ") { "„$it“" }} geprüft. Duplikate (bleiben in „$DUP_ALBUM“): $dups. Verteilt: ${parts.ifEmpty { "nichts" }}." + (if (left > 0) " $left passen zu keinem gewählten Ordner (Unsicher)." else "") + " Unten kannst du die Ordner markieren und in deine Galerie übertragen.")
            toast("${after.size} Foto(s) geprüft, $dups Duplikate.", undo = true)
            refresh()
        }
    }

    // ---- WhatsApp auf die Ordner verteilen -----------------------------------------------------------------------
    class WaOffer(val copied: Map<Long, Pair<String, String>>)
    val waOffer = MutableStateFlow<WaOffer?>(null)

    fun sortWhatsApp() {
        if (!modelsReady.value) { toast("Die KI-Modelle sind noch nicht installiert."); return }
        if (folders.value.none { !repo.isSourceName(it.name) }) { toast("Lege zuerst Ordner an (✨ KI schlägt Ordner vor)."); return }
        runJob {
            // 1. neue WhatsApp-Bilder aus der Galerie einlesen (schon bekannte werden übersprungen)
            val was = withContext(Dispatchers.IO) { repo.listAlbums().filter { it.rel.lowercase().contains("whatsapp") || it.name.lowercase().contains("whatsapp") }.map { it.name }.toSet() }
            if (was.isNotEmpty()) repo.importAlbums(was) { progress.value = it }
            // 2. Messenger-Ordner in der App auflösen, damit ihre Fotos mitverteilt werden
            val released = HashSet<Long>()
            withContext(Dispatchers.IO) { for (f in repo.db.folders()) if (repo.isMessengerName(f.name)) released.addAll(repo.db.releaseFolder(f.name)) }
            refresh()
            val ids = (repo.db.photos().filter { repo.isWhatsApp(it) }.map { it.id } + released).toSet()
            if (ids.isEmpty()) { toast("Keine WhatsApp-Bilder gefunden."); say("Ich habe keine WhatsApp-Bilder gefunden. Prüfe den Zugriff auf deine Fotos oder lies den WhatsApp-Ordner direkt ein."); return@runJob }
            // 3. analysieren (auch gegen alle schon vorhandenen Fotos: Duplikate) und auf die Ordner verteilen
            repo.analyzeAndSort({ progress.value = it }, { stopNow() })
            if (cancelled) { toast(abortedText()); return@runJob }
            withContext(Dispatchers.IO) { parkDuplicates(ids) }
            val wa = repo.db.photos().filter { it.id in ids }
            val targets = wa.mapNotNull { repo.exportTarget(it) }.toSet()
            val left = wa.count { repo.exportTarget(it) == null }
            val r = repo.saveSorted(targets, ids) { progress.value = it }
            val dup = wa.count { repo.exportTarget(it) == DUP_ALBUM }
            val blur = wa.count { repo.exportTarget(it) == BLUR_ALBUM }
            say("WhatsApp: ${wa.size} Bild(er) geprüft. ${r.copied} in deine Ordner kopiert (davon $dup nach „$DUP_ALBUM“, $blur nach „$BLUR_ALBUM“)." +
                (if (left > 0) " $left blieben unsicher und liegen weiter in WhatsApp." else "") +
                (if (r.failed > 0) " ${r.failed} Fehler: ${r.firstError}" else ""))
            toast("${r.copied} WhatsApp-Bild(er) verteilt.")
            refresh()
            val src = repo.db.photos().associateBy { it.id }
            val safe = withContext(Dispatchers.IO) { r.copiedTo.filter { (id, d) -> src[id]?.let { repo.verifyCopy(it.uri, d.first) } == true } }
            if (safe.isNotEmpty()) waOffer.value = WaOffer(safe)
            if (safe.size < r.copiedTo.size) say("${r.copiedTo.size - safe.size} Kopie(n) konnte ich nicht sicher prüfen. Deren Originale bleiben in WhatsApp liegen.")
        }
    }

    /** Erst jetzt, nach deiner Bestätigung: Originale aus dem WhatsApp-Ordner entfernen (nur die, die sicher kopiert sind). */
    fun confirmEmptyWhatsApp() {
        val o = waOffer.value ?: return
        waOffer.value = null
        viewModelScope.launch {
            val docIds = withContext(Dispatchers.IO) { repo.deleteDocs(o.copied.keys) }
            for (id in docIds) o.copied[id]?.let { repo.db.repointPhoto(id, it.first, it.second) }
            val rest = o.copied.keys.filter { it !in docIds }
            if (rest.isNotEmpty()) {
                try {
                    val (sender, ok) = withContext(Dispatchers.IO) { repo.deleteRequest(rest) }
                    if (sender != null && ok.isNotEmpty()) deleteReq.value = DeleteReq(sender, ok, o.copied.filterKeys { it in ok })
                } catch (e: Exception) { toast("Löschen nicht möglich: ${e.message}") }
            }
            refresh()
            if (docIds.isNotEmpty()) toast("${docIds.size} Original(e) aus dem WhatsApp-Ordner entfernt.")
        }
    }
    fun keepWhatsApp() { waOffer.value = null }

    // ---- KI schlägt Ordner vor -----------------------------------------------------------------------------------
    val ideas = MutableStateFlow<List<FolderIdea>?>(null)

    fun suggestIdeas() {
        if (!modelsReady.value) { toast("Die KI-Modelle sind noch nicht installiert."); return }
        if (photos.value.isEmpty()) { toast("Importiere zuerst Fotos."); return }
        if (photos.value.any { it.analyzed }) { openIdeas(); return }
        runJob {
            val ok = repo.analyzeOnly({ progress.value = it }, { stopNow() })
            if (!ok) toast(abortedText()) else openIdeas()
        }
    }

    private fun openIdeas() {
        viewModelScope.launch {
            val l = withContext(Dispatchers.Default) { repo.suggestFolders(places.value) }
            if (l.isEmpty()) toast("Die KI hat keine Vorschläge gefunden. Lege Ordner selbst an („Neuer Ordner“).") else ideas.value = l
        }
    }
    fun closeIdeas() { ideas.value = null }

    /** Legt die gewählten Vorschläge als Ordner an und sortiert sofort; danach wird der Export angeboten. */
    fun createIdeas(names: Set<String>) {
        ideas.value = null
        for (n in names) { val c = sanitize(n); if (c.isNotEmpty()) repo.db.addFolder(c, "") }
        refresh()
        analyzeAndSort()
    }

    // ---- Fotos verschieben / löschen -----------------------------------------------------------------------------
    fun assign(ids: Collection<Long>, folder: String?) {
        lastUndo = repo.db.snapshot(ids)
        repo.db.assign(ids, folder); refresh()
        toast("${ids.size} Foto(s) verschoben nach „${folder ?: "Unsicher"}“.", undo = true)
    }

    fun undo() {
        val s = lastUndo ?: return
        lastUndo = null
        repo.db.restore(s); refresh()
        toast("Rückgängig gemacht.")
    }

    fun removeFromApp(ids: Collection<Long>) { repo.db.removePhotos(ids); refresh(); toast("${ids.size} Foto(s) aus PhotoChaos entfernt (Originale bleiben in der Galerie).") }

    fun requestDeviceDelete(ids: Collection<Long>) {
        try {
            val (sender, ok) = repo.deleteRequest(ids)
            if (sender == null) { toast("Diese Fotos wurden über „Fotos auswählen“ importiert. Bitte in der Galerie löschen oder über „Aus Galerie importieren“ laden."); return }
            if (ok.size < ids.size) toast("${ids.size - ok.size} Foto(s) können nicht vom Handy gelöscht werden (nicht aus der Galerie).")
            deleteReq.value = DeleteReq(sender, ok)
        } catch (e: Exception) { toast("Löschen nicht möglich: ${e.message}") }
    }

    fun onDeleteResult(ok: Boolean) {
        val r = deleteReq.value; deleteReq.value = null
        if (ok && r != null) {
            if (r.repoint != null) { for (id in r.ids) r.repoint[id]?.let { repo.db.repointPhoto(id, it.first, it.second) }; refresh(); toast("${r.ids.size} Original(e) aus dem WhatsApp-Ordner entfernt. Die Bilder liegen jetzt in deinen Ordnern.") }
            else { repo.db.removePhotos(r.ids); refresh(); toast("${r.ids.size} Foto(s) vom Handy gelöscht.") }
        }
    }

    // ---- Speichern / Zurücksetzen --------------------------------------------------------------------------------
    val exportItems = MutableStateFlow<List<ExportItem>?>(null)

    /** Öffnet den Export-Dialog mit allen Ordnern zum Ankreuzen. */
    fun openExport() {
        viewModelScope.launch {
            val plan = withContext(Dispatchers.IO) { repo.exportPlan() }
            if (plan.none { it.total > 0 }) { toast("Es gibt nichts zu exportieren. Sortiere zuerst deine Fotos."); return@launch }
            exportItems.value = plan
        }
    }
    fun closeExport() { exportItems.value = null }

    fun saveSorted(names: Set<String>) {
        exportItems.value = null
        runJob {
            val r = repo.saveSorted(names) { progress.value = it }
            val parts = ArrayList<String>()
            parts.add("${r.copied} Foto(s) in ${names.size} Galerie-Ordner kopiert")
            if (r.already > 0) parts.add("${r.already} lagen schon im Galerie-Album")
            if (r.failed > 0) parts.add("${r.failed} Fehler")
            toast(parts.joinToString(", ") + ".")
            if (r.failed > 0) say("Beim Kopieren gab es ${r.failed} Fehler. Erste Meldung: ${r.firstError}")
            else say("${r.copied} Foto(s) liegen jetzt in ganz normalen Ordnern (Pictures/<Ordnername>) mit den Original-Dateinamen. ${if (r.already > 0) "${r.already} Foto(s) waren schon im gleichnamigen Galerie-Album und wurden nicht doppelt kopiert. " else ""}Du siehst sie in der Galerie und im Datei-Explorer. Die Originale sind unverändert.")
        }
    }

    fun resetAll() { repo.db.wipe(); thumbs.evictAll(); refresh(); toast("Alles gelöscht: Fotoliste und Ordner sind leer. Deine Originalfotos in der Galerie sind unberührt."); say("Alles zurückgesetzt.") }

    fun resortOnly() {
        repo.db.resetSorting(); refresh()
    }

    // ---- Diagnose ------------------------------------------------------------------------------------------------
    fun runDiagnose() {
        if (job?.isActive == true) { toast("Es läuft bereits ein Vorgang."); return }
        job = viewModelScope.launch(Dispatchers.Default) {
            diagnoseText.value = "Diagnose läuft …"
            val t = try { Diagnose.run(getApplication(), repo) { diagnoseText.value = "Diagnose läuft: $it" } } catch (e: Throwable) { "Diagnose abgebrochen: ${e.javaClass.simpleName}: ${e.message}" }
            diagnoseText.value = t
        }
    }

    // ---- Agent ---------------------------------------------------------------------------------------------------
    fun agentSay(text: String) {
        chat.value = chat.value + ChatMsg(true, text)
        val r = Agent.interpret(text, folders.value.map { it.name }, repo.gazetteer())
        say(r.text)
        when (r.kind) {
            "sort" -> analyzeAndSort()
            "whatsapp" -> sortWhatsApp()
            "new_folder" -> r.payload?.let { n -> val clean = sanitize(n); if (clean.isNotEmpty() && addFolder(clean, "")) say("Ordner „$clean“ ist angelegt. Tippe auf „Automatisch analysieren & sortieren“.") }
            "filter", "year" -> { pendingFilter.value = if (r.kind == "year") "year:${r.payload}" else r.payload; pendingTab.value = 1 }
            "open_folder" -> { pendingOpenFolder.value = r.payload; pendingTab.value = 0 }
            "suggestions" -> suggestions().forEach { say("• ${it.title}") }
            "reset" -> say("Zum Zurücksetzen bitte unter „Mehr“ auf ALLES LÖSCHEN tippen (mit Sicherheitsabfrage).")
        }
    }

    fun suggestions(): List<Suggestion> {
        val ps = photos.value; val fs = folders.value
        val out = ArrayList<Suggestion>()
        if (ps.isEmpty()) return listOf(Suggestion("Noch keine Fotos geladen", "Importiere Fotos aus deiner Galerie. Danach analysiere und sortiere ich alles automatisch, direkt auf dem Handy und ohne Internet.", "Importieren", "import"))
        val pile = ps.count { it.category == null && it.error == null }
        if (pile > 0 && fs.isEmpty()) out.add(Suggestion("$pile Fotos warten auf Ordner", "Lege eigene Ordner an, zum Beispiel „Garten“, „Familie“ oder „Fuß OP“. Der Ordnername ist das Suchwort der KI.", "Ordner anlegen", "newfolder"))
        if (pile > 0 && fs.isNotEmpty()) out.add(Suggestion("$pile Fotos sind noch nicht sortiert", "Die KI sortiert sie in deine ${fs.size} Ordner.", "Sortieren", "sort"))
        val dups = ps.filter { it.dupGroup > 0 && !it.dupBest }
        if (dups.isNotEmpty()) out.add(Suggestion("${dups.size} Duplikate in ${dups.map { it.dupGroup }.toSet().size} Gruppen", "Die jeweils beste Version würde bleiben. Sieh sie dir an und lösche, was du nicht brauchst.", "Ansehen", "filter:dups"))
        val blur = ps.count { it.sharpLabel == "stark_unscharf" && !it.manualQ }
        if (blur > 0) out.add(Suggestion("$blur stark unscharfe Fotos", "Das sind vermutlich misslungene Aufnahmen.", "Ansehen", "filter:blurry"))
        val nd = ps.count { it.date == null }
        if (nd > 0) out.add(Suggestion("$nd Fotos ohne Aufnahmedatum", "Ich erfinde kein Datum. Im Zeitstrahl findest du sie unter „Ohne Datum“.", "Ansehen", "filter:nodate"))
        val un = ps.count { it.category == UNASSIGNED }
        if (un > 0) out.add(Suggestion("$un Fotos passen zu keinem deiner Ordner", "Die KI ordnet nur sicher passende Fotos zu. Lege einen weiteren Ordner an oder verschiebe sie von Hand.", "Ansehen", "folder:$UNASSIGNED"))
        val have = fs.mapNotNull { Concepts.forFolder(it.name) }.toSet()
        val themed = HashMap<String, Int>()
        for (p in ps) tagNames(p).forEach { if (it in Concepts.BY_NAME) themed[it] = (themed[it] ?: 0) + 1 }
        for ((n, c) in themed.entries.sortedByDescending { it.value }.filter { it.key !in have && it.value >= 2 }.take(3))
            out.add(Suggestion("$c Foto(s) mit Motiv „$n“ erkannt", "Erkannt: ${Concepts.BY_NAME.getValue(n).info}. Soll ich den Ordner „$n“ anlegen?", "Ordner anlegen", "create:$n"))
        if (out.isEmpty()) out.add(Suggestion("Alles sortiert", "${ps.size} Fotos analysiert, keine offenen Fragen. Du kannst sie jetzt auf dem Handy speichern.", "", "none"))
        return out
    }

    fun runSuggestion(s: Suggestion) {
        when {
            s.action == "sort" -> analyzeAndSort()
            s.action.startsWith("create:") -> { val n = s.action.removePrefix("create:"); if (addFolder(n, "")) say("Ordner „$n“ angelegt. Tippe auf Sortieren, damit die KI die passenden Fotos einsortiert.") }
            s.action.startsWith("filter:") -> { pendingFilter.value = s.action.removePrefix("filter:"); pendingTab.value = 1 }
            s.action.startsWith("folder:") -> { pendingOpenFolder.value = s.action.removePrefix("folder:"); pendingTab.value = 0 }
            s.action == "newfolder" || s.action == "import" -> pendingTab.value = 0
        }
    }

    companion object {
        fun sanitize(s: String): String = s.replace(Regex("[\\\\/:*?\"<>|]"), " ").replace(Regex("\\s+"), " ").trim().take(60)

        fun tagNames(p: Photo): List<String> = try {
            val a = JSONArray(p.tags ?: "[]"); (0 until a.length()).map { a.getJSONArray(it).getString(0) }
        } catch (e: Exception) { emptyList() }
    }
}
