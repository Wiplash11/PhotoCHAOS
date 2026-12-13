package ch.rm.photomaster.core

import kotlin.math.exp
import kotlin.math.sqrt

object Scoring {
    fun normalize(v: FloatArray): FloatArray {
        var s = 0.0
        for (x in v) s += x.toDouble() * x
        val n = sqrt(s) + 1e-9
        return FloatArray(v.size) { (v[it] / n).toFloat() }
    }

    fun dot(a: FloatArray, b: FloatArray): Float {
        var s = 0f
        for (i in a.indices) s += a[i] * b[i]
        return s
    }

    /** Softmax über alle Labels (Temperatur 100) -> Wahrscheinlichkeiten [bild][label]. */
    fun scoreLabels(imgs: List<FloatArray>, text: Array<FloatArray>, temp: Float = 100f): Array<FloatArray> =
        Array(imgs.size) { i ->
            val logits = FloatArray(text.size) { j -> temp * dot(imgs[i], text[j]) }
            var mx = Float.NEGATIVE_INFINITY
            for (x in logits) if (x > mx) mx = x
            val e = DoubleArray(logits.size) { exp((logits[it] - mx).toDouble()) }
            val s = e.sum()
            FloatArray(e.size) { (e[it] / s).toFloat() }
        }

    /** -> (Schlagwörter, Kategorie). Unsichere Treffer -> "KI-Prüfung". */
    fun tagsFromProbs(p: FloatArray, names: List<String>, accept: Double, uncertain: Double, top: Int = 3): Pair<List<Pair<String, Float>>, String> {
        val order = p.indices.sortedByDescending { p[it] }.take(top)
        val tags = order.filter { p[it] >= uncertain }.map { Pair(names[it], p[it]) }
        if (tags.isEmpty()) return Pair(emptyList(), "Nicht zugeordnet")
        val (bn, bp) = tags[0]
        return Pair(tags, if (bp >= accept) bn else "KI-Prüfung")
    }
}
