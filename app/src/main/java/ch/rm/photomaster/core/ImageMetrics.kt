package ch.rm.photomaster.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

data class Quality(val score: Double, val label: String, val motion: Boolean, val manual: Boolean, val contrast: Double)

/** Schärfe (Laplace-Kacheln, 90. Perzentil), Perceptual Hash und Duplikat-Gruppen. Port von quality.py / duplicates.py / analyzer.phash_hex. */
object ImageMetrics {
    const val SHARP_T = 100.0
    const val LIGHT_T = 40.0
    const val MARGIN = 0.15

    private fun refl(i: Int, n: Int): Int = when {
        n == 1 -> 0
        i < 0 -> -i
        i >= n -> 2 * n - i - 2
        else -> i
    }

    /** gray: Helligkeit 0..255, Zeilen nacheinander, max. 800 px lange Kante (vom Aufrufer skaliert). */
    fun quality(gray: IntArray, w: Int, h: Int): Quality {
        fun at(x: Int, y: Int) = gray[refl(y, h) * w + refl(x, w)].toDouble()
        val lap = DoubleArray(w * h)
        var exx = 0.0
        var eyy = 0.0
        for (y in 0 until h) for (x in 0 until w) {
            lap[y * w + x] = at(x - 1, y) + at(x + 1, y) + at(x, y - 1) + at(x, y + 1) - 4 * at(x, y)
            val gx = (at(x + 1, y - 1) + 2 * at(x + 1, y) + at(x + 1, y + 1)) - (at(x - 1, y - 1) + 2 * at(x - 1, y) + at(x - 1, y + 1))
            val gy = (at(x - 1, y + 1) + 2 * at(x, y + 1) + at(x + 1, y + 1)) - (at(x - 1, y - 1) + 2 * at(x, y - 1) + at(x + 1, y - 1))
            exx += gx * gx; eyy += gy * gy
        }
        val th = max(h / 4, 1)
        val tw = max(w / 4, 1)
        val tiles = ArrayList<Double>()
        for (i in 0 until 4) for (j in 0 until 4) {
            var n = 0
            var s = 0.0
            var s2 = 0.0
            for (y in i * th until min((i + 1) * th, h)) for (x in j * tw until min((j + 1) * tw, w)) {
                val v = lap[y * w + x]; s += v; s2 += v * v; n++
            }
            if (n > 0) { val m = s / n; tiles.add(s2 / n - m * m) }
        }
        tiles.sort()
        val score = if (tiles.isEmpty()) 0.0 else {
            val p = 0.9 * (tiles.size - 1)
            val lo = p.toInt()
            val hi = min(lo + 1, tiles.size - 1)
            tiles[lo] + (tiles[hi] - tiles[lo]) * (p - lo)
        }
        val ex = exx / (w * h) + 1e-9
        val ey = eyy / (w * h) + 1e-9
        val ratio = max(ex, ey) / min(ex, ey)
        var mean = 0.0
        for (v in gray) mean += v
        mean /= gray.size
        var varr = 0.0
        for (v in gray) varr += (v - mean) * (v - mean)
        val contrast = sqrt(varr / gray.size)
        val label = if (score >= SHARP_T) "scharf" else if (score >= LIGHT_T) "leicht_unscharf" else "stark_unscharf"
        var manual = contrast < 8 || min(h, w) < 64
        for (edge in doubleArrayOf(SHARP_T, LIGHT_T)) if (abs(score - edge) <= edge * MARGIN) manual = true
        val motion = label != "scharf" && ratio > 3.0
        return Quality(Math.round(score * 10) / 10.0, label, motion, manual, Math.round(contrast * 10) / 10.0)
    }

    /** 64-Bit-DCT-Hash wie phash_hex in analyzer.py (als Long; Bit 63 = erstes Bit). */
    fun phash(gray: IntArray, w: Int, h: Int): Long {
        val n = 32
        val small = Array(n) { DoubleArray(n) }
        val sx = w.toDouble() / n
        val sy = h.toDouble() / n
        for (oy in 0 until n) for (ox in 0 until n) {
            val x0 = ox * sx; val x1 = x0 + sx; val y0 = oy * sy; val y1 = y0 + sy
            var acc = 0.0; var wt = 0.0
            var y = y0.toInt()
            while (y < y1 && y < h) {
                val wy = min(y + 1.0, y1) - max(y.toDouble(), y0)
                var x = x0.toInt()
                while (x < x1 && x < w) {
                    val wx = min(x + 1.0, x1) - max(x.toDouble(), x0)
                    acc += gray[y * w + x] * wx * wy; wt += wx * wy
                    x++
                }
                y++
            }
            small[oy][ox] = if (wt > 0) acc / wt else 0.0
        }
        val d = DoubleArray(64)
        for (u in 0 until 8) for (v in 0 until 8) {            // u = Zeilenfrequenz, v = Spaltenfrequenz (wie cv2.dct)
            var s = 0.0
            for (y in 0 until n) for (x in 0 until n) s += small[y][x] * cos(PI * (2 * x + 1) * v / (2 * n)) * cos(PI * (2 * y + 1) * u / (2 * n))
            val cu = if (u == 0) sqrt(1.0 / n) else sqrt(2.0 / n)
            val cv = if (v == 0) sqrt(1.0 / n) else sqrt(2.0 / n)
            d[u * 8 + v] = s * cu * cv
        }
        val sorted = d.drop(1).sorted()
        val median = sorted[sorted.size / 2]
        var bits = 0L
        for (i in 0 until 64) bits = (bits shl 1) or (if (d[i] > median) 1L else 0L)
        return bits
    }

    fun hex(h: Long): String = java.lang.Long.toHexString(h).padStart(16, '0')
    fun hamming(a: Long, b: Long): Int = java.lang.Long.bitCount(a xor b)
}

object Duplicates {
    class Group(val members: List<Int>, val kind: String, val best: Int)

    private class UF(n: Int) {
        val p = IntArray(n) { it }
        fun find(x: Int): Int { var a = x; while (p[a] != a) { p[a] = p[p[a]]; a = p[a] }; return a }
        fun union(a: Int, b: Int) { p[find(a)] = find(b) }
    }

    /** Duplikate: gleiche Datei (SHA), visuell gleich/ähnlich (pHash), gleiche KI-Merkmale (Kosinus >= 0.97). */
    fun find(
        sha: List<String?>, phash: List<Long?>, embs: List<FloatArray?>, pixels: List<Long>, sharp: List<Double>, sizes: List<Long>,
        similarDist: Int = 10, phashDist: Int = 4, minCos: Float = 0.97f, window: Int = Int.MAX_VALUE,
    ): List<Group> {
        val n = sha.size
        val uf = UF(n)
        val bySha = HashMap<String, Int>()
        for (i in 0 until n) { val s = sha[i] ?: continue; val f = bySha[s]; if (f == null) bySha[s] = i else uf.union(i, f) }
        for (a in 0 until n) {
            val pa = phash[a] ?: continue
            for (b in a + 1 until minOf(n.toLong(), a + 1L + window).toInt()) { val pb = phash[b] ?: continue; if (ImageMetrics.hamming(pa, pb) <= similarDist) uf.union(a, b) }
        }
        for (a in 0 until n) {
            val ea = embs[a] ?: continue
            for (b in a + 1 until minOf(n.toLong(), a + 1L + window).toInt()) { val eb = embs[b] ?: continue; if (Scoring.dot(ea, eb) >= minCos) uf.union(a, b) }
        }
        val groups = LinkedHashMap<Int, MutableList<Int>>()
        for (i in 0 until n) groups.getOrPut(uf.find(i)) { ArrayList() }.add(i)
        return groups.values.filter { it.size >= 2 }.map { g ->
            val kind = if (g.mapNotNull { sha[it] }.toSet().size == 1) "exakt" else {
                val hs = g.take(20).mapNotNull { phash[it] }
                val maxd = hs.maxOfOrNull { a -> hs.maxOf { b -> ImageMetrics.hamming(a, b) } } ?: 99
                if (maxd <= phashDist) "visuell_gleich" else "aehnlich"
            }
            val best = g.maxWithOrNull(compareBy<Int>({ pixels[it] }, { sharp[it] }, { sizes[it] }))!!
            Group(g, kind, best)
        }
    }
}

object Dates {
    private val nameRe = Regex("(?<!\\d)((?:19|20)\\d{2})[-_.]?(0[1-9]|1[0-2])[-_.]?(0[1-9]|[12]\\d|3[01])(?!\\d)")

    /** "2023-07-14" aus Dateiname wie IMG_20230714_101010.jpg; erfindet nie ein Datum. */
    fun fromFilename(name: String, thisYear: Int): String? {
        val m = nameRe.find(name) ?: return null
        val y = m.groupValues[1].toInt()
        if (y < 1990 || y > thisYear + 1) return null
        return "${m.groupValues[1]}-${m.groupValues[2]}-${m.groupValues[3]}"
    }

    /** EXIF "2023:07:14 10:10:10" -> "2023-07-14" */
    fun fromExif(v: String?, thisYear: Int): String? {
        val m = Regex("(\\d{4}):(\\d{2}):(\\d{2})").find(v?.trim() ?: return null) ?: return null
        val y = m.groupValues[1].toInt()
        val mo = m.groupValues[2].toInt()
        val d = m.groupValues[3].toInt()
        if (y < 1990 || y > thisYear + 1 || mo !in 1..12 || d !in 1..31) return null
        return "${m.groupValues[1]}-${m.groupValues[2]}-${m.groupValues[3]}"
    }
}
