import ch.rm.photomaster.core.*
import java.io.File
import kotlin.system.exitProcess

class Json(private val s: String) {
    private var i = 0
    fun parse(): Any? { ws(); return value() }
    private fun ws() { while (i < s.length && s[i].isWhitespace()) i++ }
    private fun value(): Any? {
        ws()
        return when (s[i]) {
            '{' -> { i++; val m = LinkedHashMap<String, Any?>(); ws(); if (s[i] == '}') { i++; return m }
                while (true) { ws(); val k = str(); ws(); i++; m[k] = value(); ws(); if (s[i] == ',') i++ else { i++; break } }; m }
            '[' -> { i++; val l = ArrayList<Any?>(); ws(); if (s[i] == ']') { i++; return l }
                while (true) { l.add(value()); ws(); if (s[i] == ',') i++ else { i++; break } }; l }
            '"' -> str()
            't' -> { i += 4; true }
            'f' -> { i += 5; false }
            'n' -> { i += 4; null }
            else -> { val st = i; while (i < s.length && (s[i].isDigit() || s[i] in "+-.eE")) i++; s.substring(st, i).toDouble() }
        }
    }
    private fun str(): String {
        i++; val sb = StringBuilder()
        while (s[i] != '"') {
            if (s[i] == '\\') { i++; when (s[i]) { 'n' -> sb.append('\n'); 't' -> sb.append('\t'); 'r' -> sb.append('\r'); 'b' -> sb.append('\b'); 'f' -> sb.append('\u000c')
                'u' -> { sb.append(s.substring(i + 1, i + 5).toInt(16).toChar()); i += 4 }; else -> sb.append(s[i]) } } else sb.append(s[i])
            i++
        }
        i++; return sb.toString()
    }
}

@Suppress("UNCHECKED_CAST")
fun main(args: Array<String>) {
    val g = Json(File(args[0]).readText()).parse() as Map<String, Any?>
    var fails = 0
    fun fail(m: String) { fails++; if (fails <= 25) println("FAIL: $m") }

    // 1) Tokenizer
    val tok = ClipTokenizer(File(args[1]).inputStream())
    var tn = 0
    for (t in g["tokens"] as List<Map<String, Any?>>) {
        val exp = (t["ids"] as List<Double>).map { it.toInt() }
        val got = listOf(49406) + tok.encode(t["t"] as String).take(75) + listOf(49407)
        tn++
        if (exp != got) fail("Token '${t["t"]}': $exp != $got")
    }
    println("Tokenizer: $tn Texte geprueft")

    // 2) Begriffe
    var cn = 0
    for (c in g["terms"] as List<Map<String, Any?>>) {
        val q = Terms.build(c["name"] as String, c["kw"] as String, c["inc"] as Boolean)
        cn++
        if (q.group != c["group"]) fail("group ${c["name"]}: ${q.group} != ${c["group"]}")
        if (q.competitors != c["comp"]) fail("comp ${c["name"]}: ${q.competitors} != ${c["comp"]}")
        if (q.explain != c["explain"]) fail("explain ${c["name"]}: '${q.explain}' != '${c["explain"]}'")
        if (Concepts.forFolder(c["name"] as String) != c["concept"]) fail("concept ${c["name"]}: ${Concepts.forFolder(c["name"] as String)} != ${c["concept"]}")
    }
    println("Begriffe: $cn Faelle geprueft")

    // 3) Tagger gegen Python-Pipeline
    val textEmb = (g["text_emb"] as Map<String, List<Double>>).mapValues { (_, v) -> FloatArray(v.size) { v[it].toFloat() } }
    val enc = TextEncoder { texts -> Array(texts.size) { textEmb[texts[it]] ?: throw IllegalStateException("Text fehlt im Referenzsatz: ${texts[it]}") } }
    val photos = (g["photos"] as List<List<Double>>).mapIndexed { i, e -> PhotoEmb(i + 1L, FloatArray(e.size) { e[it].toFloat() }) }
    var pn = 0
    for ((si, sc) in (g["scenarios"] as List<Map<String, Any?>>).withIndex()) {
        val fl = (sc["folders"] as List<Map<String, String>>).map { FolderDef(it["name"]!!, it["kw"]!!) }
        val out = Tagger.tag(photos, fl, enc, onlyOwn = true)
        val exp = sc["expected"] as List<Map<String, Any?>>
        val catCount = HashMap<String, Int>()
        for ((i, r) in out.results.withIndex()) {
            pn++
            val e = exp[i]
            catCount[r.category] = (catCount[r.category] ?: 0) + 1
            if (r.category != e["cat"]) fail("Szenario $si Foto $i: Kategorie ${r.category} != ${e["cat"]}")
            val et = e["tags"] as List<List<Any?>>
            if (r.tags.map { it.first } != et.map { it[0] as String }) fail("Szenario $si Foto $i: Tags ${r.tags.map { it.first }} != ${et.map { it[0] }}")
            else for ((k, t) in r.tags.withIndex()) if (Math.abs(t.second - (et[k][1] as Double)) > 2e-3) fail("Szenario $si Foto $i Tag ${t.first}: ${t.second} != ${et[k][1]}")
        }
        println("Szenario $si Verteilung: $catCount")
    }
    println("Tagger: $pn Foto-Ergebnisse geprueft")
    println(if (fails == 0) "ALLES IDENTISCH MIT PYTHON" else "FEHLER: $fails")
    exitProcess(if (fails == 0) 0 else 1)
}
