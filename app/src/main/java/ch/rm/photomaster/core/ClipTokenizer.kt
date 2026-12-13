package ch.rm.photomaster.core

import java.io.InputStream
import java.util.zip.GZIPInputStream
import java.util.regex.Pattern

/** CLIP-BPE-Tokenizer (Port von clip_tokenizer.py, OpenAI CLIP / open_clip, MIT). */
class ClipTokenizer(vocabGz: InputStream, private val contextLength: Int = 77) {
    private val byteEncoder: Map<Int, String>
    private val encoder = HashMap<String, Int>()
    private val ranks = HashMap<Pair<String, String>, Int>()
    private val cache = HashMap<String, String>()
    private val pat = Pattern.compile(
        "<start_of_text>|<end_of_text>|'s|'t|'re|'ve|'m|'ll|'d|[\\p{L}]+|[\\p{N}]|[^\\s\\p{L}\\p{N}]+",
        Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE,
    )

    init {
        val bs = ArrayList<Int>()
        for (c in '!'.code..'~'.code) bs.add(c)
        for (c in '¡'.code..'¬'.code) bs.add(c)
        for (c in '®'.code..'ÿ'.code) bs.add(c)
        val cs = ArrayList<Int>(bs)
        var n = 0
        for (b in 0 until 256) if (b !in bs) { bs.add(b); cs.add(256 + n); n++ }
        val be = LinkedHashMap<Int, String>()
        for (i in bs.indices) be[bs[i]] = String(Character.toChars(cs[i]))
        byteEncoder = be
        val text = GZIPInputStream(vocabGz).readBytes().toString(Charsets.UTF_8).split("\n")
        val merges = text.subList(1, 49152 - 256 - 2 + 1).map { line -> line.trim().split(Regex("\\s+")).let { Pair(it[0], it[1]) } }
        val vocab = ArrayList<String>(be.values)
        for (v in be.values.toList()) vocab.add("$v</w>")
        for (m in merges) vocab.add(m.first + m.second)
        vocab.add("<start_of_text>"); vocab.add("<end_of_text>")
        for ((i, v) in vocab.withIndex()) encoder[v] = i
        for ((i, m) in merges.withIndex()) ranks[m] = i
        cache["<start_of_text>"] = "<start_of_text>"; cache["<end_of_text>"] = "<end_of_text>"
    }

    private fun unescape(s: String): String {
        var t = s
        repeat(2) {
            t = t.replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'").replace("&apos;", "'")
        }
        return t
    }

    private fun clean(text: String): String = unescape(text).replace(Regex("\\s+"), " ").trim().lowercase()

    private fun pairsOf(word: List<String>): Set<Pair<String, String>> {
        val s = HashSet<Pair<String, String>>()
        for (i in 0 until word.size - 1) s.add(Pair(word[i], word[i + 1]))
        return s
    }

    private fun bpe(token: String): String {
        cache[token]?.let { return it }
        var word: List<String> = token.dropLast(1).map { it.toString() } + (token.last().toString() + "</w>")
        var pairs = pairsOf(word)
        if (pairs.isEmpty()) return "$token</w>"
        while (true) {
            var bigram: Pair<String, String>? = null
            var best = Int.MAX_VALUE
            for (p in pairs) {
                val r = ranks[p] ?: Int.MAX_VALUE
                if (r < best) { best = r; bigram = p }
            }
            if (bigram == null || bigram !in ranks) break
            val (first, second) = bigram
            val nw = ArrayList<String>()
            var i = 0
            while (i < word.size) {
                val j = word.subList(i, word.size).indexOf(first).let { if (it < 0) -1 else it + i }
                if (j < 0) { nw.addAll(word.subList(i, word.size)); break }
                nw.addAll(word.subList(i, j)); i = j
                if (word[i] == first && i < word.size - 1 && word[i + 1] == second) { nw.add(first + second); i += 2 } else { nw.add(word[i]); i++ }
            }
            word = nw
            if (word.size == 1) break
            pairs = pairsOf(word)
        }
        val out = word.joinToString(" ")
        cache[token] = out
        return out
    }

    fun encode(text: String): List<Int> {
        val ids = ArrayList<Int>()
        val m = pat.matcher(clean(text))
        while (m.find()) {
            val tok = m.group().toByteArray(Charsets.UTF_8).joinToString("") { byteEncoder.getValue(it.toInt() and 0xFF) }
            for (t in bpe(tok).split(" ")) ids.add(encoder.getValue(t))
        }
        return ids
    }

    /** -> [n][77] Token-IDs (SOT, Text, EOT, Rest 0). */
    fun tokenize(texts: List<String>): Array<LongArray> = Array(texts.size) { k ->
        val row = LongArray(contextLength)
        val ids = listOf(SOT) + encode(texts[k]).take(contextLength - 2) + listOf(EOT)
        for ((i, v) in ids.withIndex()) row[i] = v.toLong()
        row
    }

    companion object { const val SOT = 49406; const val EOT = 49407 }
}
