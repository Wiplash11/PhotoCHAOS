package ch.rm.photomaster.core

/**
 * Port von Pipeline.tag() der Windows-Version. Der Name eines eigenen Ordners ist das Stichwort:
 * "Fuß OP" sucht Fotos, auf denen Fuß UND Operation im Krankenhaus zu sehen sind.
 * Die Filter-Regeln sind FEST (FOLDER_ACCEPT) und nicht einstellbar.
 */
object Tagger {
    const val FOLDER_ACCEPT = 0.45
    const val ACCEPT = 0.30
    const val UNCERTAIN = 0.12
    const val MIN_COUNT = 3
    const val UNASSIGNED = "Nicht zugeordnet"

    class Output(val results: List<TagResult>, val fill: Map<String, Int>)

    fun tag(photos: List<PhotoEmb>, folders: List<FolderDef>, enc: TextEncoder, onlyOwn: Boolean = true, gaz: Gazetteer? = null): Output {
        if (photos.isEmpty()) return Output(emptyList(), emptyMap())
        val tax = Data.TAXONOMY
        val prompts = ArrayList<String>(tax.map { it.second })
        val ntax = prompts.size
        val conceptFolders = HashMap<String, String>()
        val groups = LinkedHashMap<String, MutableList<Int>>()
        val shadow = HashSet<Int>()
        val places = HashMap<String, Place>()                    // Ordner mit Ortsnamen ("Gartenverein Wetzikon"): Foto braucht GPS dieses Ortes
        for (f in folders) {
            val pl = Geo.splitPlace(f.name.split("/").last(), gaz)
            if (pl.name != null) places[f.name] = pl
        }
        for (f in folders) {
            var leaf = f.name.split("/").last()
            places[f.name]?.let { leaf = it.rest }               // ohne Ortswort: nur der Rest ist das Motiv-Stichwort
            val con = if (leaf.isNotBlank()) Concepts.forFolder(leaf) else null
            val q = Terms.build(leaf, f.keywords, includeName = con == null)
            if (con != null) conceptFolders[f.name] = con
            val cols = ArrayList<Int>()
            for (p in q.group) { prompts.add(p); cols.add(prompts.size - 1) }
            for (p in q.competitors) prompts.add(p)          // Gegenspieler: zählen nicht zum Ordner, machen "UND" erst möglich
            if (cols.isNotEmpty()) groups[f.name] = cols
        }
        val nCustomEnd = prompts.size
        prompts.addAll(Data.NEUTRAL)
        val text = enc.encode(prompts)
        for ((_, cols) in groups) {
            for (c in cols.toList()) {
                for (t in 0 until ntax) {
                    if (Scoring.dot(text[t], text[c]) >= 0.93f) {      // "cat" und "a cat" sind fast derselbe Text
                        if (t !in cols) cols.add(t)
                        shadow.add(t)
                    }
                }
            }
        }
        for (f in folders) {                                           // gleichnamige Standard-Kategorie gehört zum Ordner
            val leaf = (places[f.name]?.rest ?: f.name.split("/").last()).lowercase()
            for ((i, t) in tax.withIndex()) {
                if (t.first.lowercase() == leaf && f.name in groups) { groups.getValue(f.name).add(i); shadow.add(i) }
            }
        }
        val keep = (0 until ntax).filter { it !in shadow }
        val names = keep.map { tax[it].first }
        val embs = photos.map { it.emb }
        val raw = Scoring.scoreLabels(embs, Array(nCustomEnd) { text[it] })
        val use = (0 until prompts.size).filter { !(it < ntax && tax[it].first in Data.SCENE) }
        val pos = HashMap<Int, Int>()
        for ((j, c) in use.withIndex()) pos[c] = j
        val rawf = Scoring.scoreLabels(embs, Array(use.size) { text[use[it]] })       // nur für eigene Ordner: ohne Szenen-Kategorien
        val fscore = HashMap<String, DoubleArray>()
        for ((n, cols) in groups) {
            val idx = cols.mapNotNull { pos[it] }
            fscore[n] = DoubleArray(photos.size) { i -> idx.sumOf { rawf[i][it].toDouble() } }
        }
        val results = photos.indices.map { i -> Scoring.tagsFromProbs(FloatArray(keep.size) { raw[i][keep[it]] }, names, ACCEPT, UNCERTAIN) }
        val cscore = Concepts.score(enc, embs)
        val own = folders.map { it.name }.toSet()
        val counts = HashMap<String, Int>()
        for ((_, cat) in results) if (cat !in Data.SPECIAL && cat !in own) counts[cat] = (counts[cat] ?: 0) + 1
        val out = ArrayList<TagResult>()
        val fill = HashMap<String, Int>()
        for ((i, ph) in photos.withIndex()) {
            var (tags, cat) = results[i]
            if (cat !in Data.SPECIAL && cat !in own && (counts[cat] ?: 0) < MIN_COUNT) cat = UNASSIGNED
            val merged = LinkedHashMap<String, Float>()
            for ((n, v) in tags) merged[n] = v
            for ((n, v) in Concepts.hits(cscore, i)) merged[n] = maxOf(merged[n] ?: 0f, v.toFloat())
            val cand = ArrayList<Cand>()
            Geo.nearestPlace(ph.lat, ph.lon, gaz)?.let { merged["Ort $it"] = 0.99f }
            for (f in folders) {
                val nm = f.name
                val con = conceptFolders[nm]
                var sc = 0.0
                var rank = 0
                val pl = places[nm]
                val atPlace = pl != null && Geo.nearAny(ph.lat, ph.lon, pl.points)
                if (pl != null && !atPlace) continue                  // Ortsordner: ohne passende GPS-Daten kommt kein Foto hinein
                if (con != null && cscore.getValue(con)[i] >= Concepts.BY_NAME.getValue(con).thr) {
                    sc = cscore.getValue(con)[i]; rank = Concepts.BY_NAME.getValue(con).rank
                }
                val fs = fscore[nm]
                if (fs != null && fs[i] >= FOLDER_ACCEPT && fs[i] > sc) { sc = fs[i]; rank = -1 }    // Stichwort-Ordner gewinnen vor allgemeinen Themen
                if (pl != null && atPlace && sc == 0.0 && con == null && nm !in groups) { sc = 0.99; rank = -1 }   // reiner Ortsordner: GPS genügt
                if (sc != 0.0) {
                    cand.add(Cand(-nm.count { it == '/' }, rank, -sc, nm))
                    val leaf = nm.split("/").last()
                    merged[leaf] = maxOf(merged[leaf] ?: 0f, minOf(sc, 1.0).toFloat())
                }
            }
            if (cand.isNotEmpty()) {
                cat = cand.minWith(compareBy<Cand>({ it.depth }, { it.rank }, { it.negScore }, { it.name })).name
                fill[cat] = (fill[cat] ?: 0) + 1
            } else if (onlyOwn && cat !in own) cat = UNASSIGNED
            val tg = merged.entries.sortedByDescending { it.value }.take(7).map { Pair(it.key, it.value) }
            out.add(TagResult(ph.id, tg, cat, if (tg.isEmpty()) 0f else tg[0].second))
        }
        return Output(out, fill)
    }

    private class Cand(val depth: Int, val rank: Int, val negScore: Double, val name: String)
}
