package ch.rm.photomaster.core

/** Ordnername -> KI-Suchanfrage (offline). 1:1-Port von photomaster/terms.py (Windows-Version). */
object Terms {
    fun norm(s: String): String =
        s.replace("ä", "ae").replace("ö", "oe").replace("ü", "ue").replace("ß", "ss")
            .replace("Ä", "ae").replace("Ö", "oe").replace("Ü", "ue").lowercase()

    private val gloss: Map<String, String> = Data.GLOSS
    private val keys: List<String> = gloss.keys.filter { it.length >= 4 }.sortedByDescending { it.length }   // stabil wie Python sorted(..., reverse=True)
    private val wordRe = Regex("[A-Za-zÄÖÜäöüß]+")

    fun splitCompound(tok: String): List<String> {
        val found = ArrayList<Pair<Int, String>>()
        var rest = tok
        for (k in keys) {
            val i = rest.indexOf(k)
            if (i >= 0 && k.length >= 4) {
                found.add(Pair(tok.indexOf(k), k))
                rest = rest.substring(0, i) + "_".repeat(k.length) + rest.substring(i + k.length)
            }
        }
        val ks = found.sortedWith(compareBy({ it.first }, { it.second })).map { it.second }
        return if (ks.isNotEmpty() && ks.maxOf { it.length } >= 5) ks else emptyList()
    }

    fun translate(text: String): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        val seen = HashSet<String>()
        for (m in wordRe.findAll(text)) {
            val w = m.value
            val n = norm(w)
            if (n in Data.STOP || n.length < 2) continue
            val pairs: List<Pair<String, String>> = if (n in gloss) {
                listOf(Pair(w, gloss.getValue(n)))
            } else {
                val parts = splitCompound(n)
                if (parts.isNotEmpty()) parts.filter { it !in Data.IGNORE_WORDS }.map { Pair(it, gloss.getValue(it)) } else listOf(Pair(w, w))
            }
            for ((de, en) in pairs) if (seen.add(en)) out.add(Pair(de, en))
        }
        return out
    }

    fun entries(name: String, keywords: String = "", includeName: Boolean = true): List<List<Pair<String, String>>> {
        val leaf = name.replace("\\", "/").split("/").last().replace("_", " ")
        val out = ArrayList<List<Pair<String, String>>>()
        val parts = ArrayList<String>()
        if (includeName) parts.add(leaf)
        parts.addAll(keywords.split(Regex("[,;]")).filter { it.isNotBlank() })
        for (e in parts) {
            val t = translate(e)
            if (t.isNotEmpty()) out.add(t)
        }
        return out
    }

    fun confuse(key: String): List<String>? {
        if (key in Data.BODY) {
            return Data.BODY.filter { it != key }.map { "a photo of a human $it" }.take(9) + Data.OBJ.map { "a photo of $it" }
        }
        return Data.CONFUSE_EXTRA[key]
    }

    fun composite(terms: List<Pair<String, String>>): List<String> {
        val en = terms.map { it.second }.take(5)
        if (en.size == 1) return listOf("a photo of ${en[0]}") + (Data.EXTRA[en[0]] ?: emptyList())
        val joined = en.dropLast(1).joinToString(", ") + " and " + en.last()
        return listOf("a photo showing $joined", "a photo with $joined together")
    }

    fun build(name: String, keywords: String = "", includeName: Boolean = true): Query {
        val ents = entries(name, keywords, includeName)
        val group = ArrayList<String>()
        val comp = ArrayList<String>()
        val shown = ArrayList<String>()
        for (terms in ents) {
            group += composite(terms)
            if (terms.size > 1) comp += terms.map { "a photo of ${it.second}" }
            for ((_, e) in terms) {
                val key = e.replace("a human ", "").replace("human ", "")
                comp += (confuse(key) ?: confuse(e) ?: emptyList())
            }
            shown.add(terms.joinToString(" + ") { (de, en) -> if (de.lowercase() != en.lowercase()) "$de ($en)" else de })
        }
        val g = group.distinct()
        val c = comp.distinct().filter { it !in g }
        return Query(g, c, shown.joinToString("   oder   "), ents)
    }
}
