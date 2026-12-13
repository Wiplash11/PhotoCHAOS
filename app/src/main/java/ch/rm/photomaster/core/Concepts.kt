package ch.rm.photomaster.core

/** Themen-Erkennung (Urlaub, Strand, Wasser, Garten, Kleidung, schönes Wetter). Port von concepts.py. */
object Concepts {
    val ALL: List<Concept> = Data.CONCEPTS
    val BY_NAME: Map<String, Concept> = ALL.associateBy { it.name }
    private val letters = Regex("[a-zäöüß]+")

    /** Ordnername -> Thema oder null. Nur wenn ALLE Wörter des Namens zum Thema gehören. */
    fun forFolder(folderName: String): String? {
        val leaf = folderName.replace("\\", "/").split("/").last().lowercase()
        val text = letters.findAll(leaf).joinToString(" ") { it.value }
        var best: String? = null
        for (c in ALL) {
            var rest = text
            var hit = false
            for (a in c.aliases.filter { " " in it }.sortedByDescending { it.length }) {
                if (a in rest) { rest = rest.replace(a, " "); hit = true }
            }
            for (t in rest.split(" ").filter { it.isNotEmpty() }) {
                if (t in Data.STOP || t in Data.IGNORE_WORDS) continue
                if (c.aliases.filter { " " !in it }.any { t == it || (it.length >= 5 && t.startsWith(it)) }) hit = true
                else { hit = false; break }
            }
            if (hit && (best == null || c.rank < BY_NAME.getValue(best).rank)) best = c.name
        }
        return best
    }

    /** -> Thema -> Werte 0..1 (Anteil der positiven Beschreibungen gegen die Gegenbeispiele) pro Bild. */
    fun score(enc: TextEncoder, embs: List<FloatArray>, names: List<String>? = null): Map<String, DoubleArray> {
        val out = LinkedHashMap<String, DoubleArray>()
        for (c in ALL) {
            if (names != null && c.name !in names) continue
            val text = enc.encode(c.pos + c.neg)
            val p = Scoring.scoreLabels(embs, text)
            out[c.name] = DoubleArray(embs.size) { i -> (0 until c.pos.size).sumOf { p[i][it].toDouble() } }
        }
        return out
    }

    fun hits(scores: Map<String, DoubleArray>, i: Int): List<Pair<String, Double>> =
        scores.map { (n, v) -> Pair(n, v[i]) }.filter { it.second >= BY_NAME.getValue(it.first).thr }.sortedByDescending { it.second }
}
