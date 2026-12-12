import ch.rm.photomaster.core.ImageMetrics
import java.io.File
import kotlin.system.exitProcess

fun main() {
    val txt = File("/tmp/gq.json").readText()
    val items = Regex("\\{\"w\": (\\d+), \"h\": (\\d+), \"q\": \\{\"score\": ([0-9.]+), \"label\": \"(\\w+)\", \"motion\": (\\w+), \"manual\": (\\w+), \"contrast\": ([0-9.]+)\\}, \"ph\": \"(\\w+)\"\\}").findAll(txt).toList()
    var bad = 0
    for ((n, m) in items.withIndex()) {
        val w = m.groupValues[1].toInt(); val h = m.groupValues[2].toInt()
        val raw = File("/tmp/g$n.u8").readBytes()
        val gray = IntArray(w * h) { raw[it].toInt() and 0xFF }
        val q = ImageMetrics.quality(gray, w, h)
        val ph = ImageMetrics.hex(ImageMetrics.phash(gray, w, h))
        val expScore = m.groupValues[3].toDouble()
        val ok = Math.abs(q.score - expScore) <= 0.11 && q.label == m.groupValues[4] && q.motion == m.groupValues[5].toBooleanStrict() && q.manual == m.groupValues[6].toBooleanStrict()
        val ham = java.lang.Long.bitCount(java.lang.Long.parseUnsignedLong(ph, 16) xor java.lang.Long.parseUnsignedLong(m.groupValues[8], 16))
        println("Bild $n: Schaerfe ${q.score} (Python $expScore) ${q.label}/${m.groupValues[4]} manual=${q.manual}/${m.groupValues[6]} pHash-Abstand $ham ${if (ok && ham <= 1) "OK" else "ABWEICHUNG"}")
        if (!(ok && ham <= 1)) bad++
    }
    println(if (bad == 0) "QUALITAET/PHASH IDENTISCH" else "ABWEICHUNGEN: $bad")
    exitProcess(bad)
}
