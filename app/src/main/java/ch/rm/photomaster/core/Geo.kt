package ch.rm.photomaster.core

import java.io.InputStream
import java.util.zip.GZIPInputStream
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sqrt
import kotlin.math.sin

/** Ortsverzeichnis (ca. 170 000 Orte weltweit, offline) aus places.tsv.gz: Name, Breite, Länge, Land. */
class Gazetteer(val names: List<String>, val lat: DoubleArray, val lon: DoubleArray, val cc: List<String>, val idx: Map<String, List<Int>>) {
    private val grid: Map<Long, IntArray> by lazy {
        val m = HashMap<Long, ArrayList<Int>>()
        for (i in names.indices) m.getOrPut(cell(lat[i], lon[i])) { ArrayList() }.add(i)
        m.mapValues { it.value.toIntArray() }
    }

    fun cellsAround(la: Double, lo: Double): List<IntArray> {
        val cy = floor(la * 2).toInt(); val cx = floor(lo * 2).toInt()
        val out = ArrayList<IntArray>()
        for (dy in -1..1) for (dx in -1..1) grid[key(cy + dy, cx + dx)]?.let { out.add(it) }
        return out
    }

    companion object {
        fun key(cy: Int, cx: Int): Long = (cy.toLong() shl 32) xor (cx.toLong() and 0xffffffffL)
        fun cell(la: Double, lo: Double): Long = key(floor(la * 2).toInt(), floor(lo * 2).toInt())

        fun load(ins: InputStream): Gazetteer {
            val names = ArrayList<String>(); val la = ArrayList<Double>(); val lo = ArrayList<Double>(); val cc = ArrayList<String>()
            val idx = HashMap<String, ArrayList<Int>>()
            GZIPInputStream(ins).bufferedReader(Charsets.UTF_8).useLines { lines ->
                for (line in lines) {
                    val p = line.split('\t')
                    if (p.size < 4) continue
                    idx.getOrPut(Geo.norm(p[0])) { ArrayList() }.add(names.size)
                    names.add(p[0]); la.add(p[1].toDouble()); lo.add(p[2].toDouble()); cc.add(p[3])
                }
            }
            return Gazetteer(names, la.toDoubleArray(), lo.toDoubleArray(), cc, idx)
        }
    }
}

class Place(val rest: String, val name: String?, val points: List<Pair<Double, Double>>)

/** Orte: Ortsname im Ordnernamen ("Gartenverein Wetzikon") und GPS im Foto. Der Radius ist FEST. Port von geo.py (Windows-Version). */
object Geo {
    const val PLACE_RADIUS_KM = 6.0
    const val NEAREST_KM = 15.0
    private val PREFER = setOf("CH", "LI", "DE", "AT")
    private val wordRe = Regex("[A-Za-zÄÖÜäöüßéèàç\\-]+")

    fun norm(s: String): String {
        var t = s.lowercase().replace("ä", "ae").replace("ö", "oe").replace("ü", "ue").replace("ß", "ss")
        for ((a, b) in listOf("é" to "e", "è" to "e", "à" to "a", "ç" to "c", "ô" to "o", "â" to "a", "î" to "i", "ï" to "i")) t = t.replace(a, b)
        return t.replace(Regex("[^a-z0-9]+"), " ").trim()
    }

    fun haversineKm(la1: Double, lo1: Double, la2: Double, lo2: Double): Double {
        val r1 = Math.toRadians(la1); val r2 = Math.toRadians(la2)
        val a = sin((r2 - r1) / 2).let { it * it } + cos(r1) * cos(r2) * sin(Math.toRadians(lo2 - lo1) / 2).let { it * it }
        return 12742.0 * asin(sqrt(a))
    }

    private fun isPlain(w: String): Boolean {
        val n = Terms.norm(w)
        return n in Data.STOP || n in Data.GLOSS || Terms.splitCompound(n).isNotEmpty()
    }

    /** "Gartenverein Wetzikon" -> rest "Gartenverein", Ort "Wetzikon", Punkte. Kein Ort: Place(text, null, leer). */
    fun splitPlace(text: String, gaz: Gazetteer?): Place {
        if (gaz == null || gaz.idx.isEmpty()) return Place(text, null, emptyList())
        val words = wordRe.findAll(text).map { it.value }.toList()
        var i = 0
        while (i < words.size) {
            for (ln in intArrayOf(3, 2, 1)) {
                if (i + ln > words.size) continue
                val cand = words.subList(i, i + ln).joinToString(" ")
                if (ln == 1 && (isPlain(cand) || cand.length < 4)) continue
                val hits = gaz.idx[norm(cand)] ?: continue
                val pref = hits.filter { gaz.cc[it] in PREFER }.ifEmpty { hits }
                val rest = (words.subList(0, i) + words.subList(i + ln, words.size)).joinToString(" ")
                return Place(rest, gaz.names[pref[0]], pref.map { Pair(gaz.lat[it], gaz.lon[it]) })
            }
            i++
        }
        return Place(text, null, emptyList())
    }

    fun nearAny(lat: Double?, lon: Double?, points: List<Pair<Double, Double>>, km: Double = PLACE_RADIUS_KM): Boolean {
        if (lat == null || lon == null) return false
        return points.any { haversineKm(lat, lon, it.first, it.second) <= km }
    }

    fun nearestPlace(lat: Double?, lon: Double?, gaz: Gazetteer?, km: Double = NEAREST_KM): String? {
        if (gaz == null || lat == null || lon == null) return null
        var best = -1; var bd = Double.MAX_VALUE
        for (cell in gaz.cellsAround(lat, lon)) for (i in cell) {
            if (abs(gaz.lat[i] - lat) >= 0.3 || abs(gaz.lon[i] - lon) >= 0.5) continue
            val d = haversineKm(lat, lon, gaz.lat[i], gaz.lon[i])
            if (d < bd) { bd = d; best = i }
        }
        return if (best >= 0 && bd <= km) gaz.names[best] else null
    }

    /** Text für Ordner-Hinweise; null wenn der Name keinen Ort enthält. */
    fun explain(p: Place, motiv: String): String? =
        p.name?.let { "Ort $it (GPS im Foto, Umkreis ${PLACE_RADIUS_KM.toInt()} km)" + (if (motiv.isNotEmpty()) "  UND  $motiv" else "") }
}
