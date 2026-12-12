import ch.rm.photomaster.core.ClipPreprocess
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.system.exitProcess

fun main(args: Array<String>) {
    val dims = listOf(480 to 480, 1200 to 700, 500 to 1300, 224 to 224, 480 to 320, 451 to 300)
    var bad = 0
    for ((k, d) in dims.withIndex()) {
        val (w, h) = d
        val rgb = File("/tmp/pp$k.rgb").readBytes()
        val argb = IntArray(w * h) { i -> (0xFF shl 24) or ((rgb[i * 3].toInt() and 0xFF) shl 16) or ((rgb[i * 3 + 1].toInt() and 0xFF) shl 8) or (rgb[i * 3 + 2].toInt() and 0xFF) }
        val got = ClipPreprocess.fromArgb(argb, w, h)
        val bb = ByteBuffer.wrap(File("/tmp/pp$k.f32").readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        var mx = 0f
        for (i in got.indices) mx = maxOf(mx, Math.abs(got[i] - bb.getFloat(i * 4)))
        println("Bild $k ${w}x$h: max. Abweichung $mx")
        if (mx > 1e-4f) bad++
    }
    println(if (bad == 0) "VORVERARBEITUNG IDENTISCH MIT PILLOW" else "ABWEICHUNG in $bad Bildern")
    exitProcess(bad)
}
