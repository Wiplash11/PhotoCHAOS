package ch.rm.photomaster.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/** Bild -> CLIP-Eingabe (3x224x224), Bit-genau wie Pillow (BICUBIC, 8-Bit-Festkomma) + Mittelpunkt-Zuschnitt + Normierung. */
object ClipPreprocess {
    private val MEAN = floatArrayOf(0.48145466f, 0.4578275f, 0.40821073f)
    private val STD = floatArrayOf(0.26862954f, 0.26130258f, 0.27577711f)
    private const val PREC = 22

    private fun bicubic(xIn: Double): Double {
        val a = -0.5
        val x = abs(xIn)
        return when {
            x < 1.0 -> ((a + 2.0) * x - (a + 3.0)) * x * x + 1.0
            x < 2.0 -> (((x - 5.0) * x + 8.0) * x - 4.0) * a
            else -> 0.0
        }
    }

    private class Coeffs(val bounds: IntArray, val k: IntArray, val ksize: Int)

    private fun coeffs(inSize: Int, outSize: Int): Coeffs {
        val scale = inSize.toDouble() / outSize
        val filterscale = max(scale, 1.0)
        val support = 2.0 * filterscale
        val ksize = Math.ceil(support).toInt() * 2 + 1
        val bounds = IntArray(outSize * 2)
        val k = IntArray(outSize * ksize)
        val ss = 1.0 / filterscale
        for (xx in 0 until outSize) {
            val center = (xx + 0.5) * scale
            var xmin = (center - support + 0.5).toInt()
            if (xmin < 0) xmin = 0
            var xmax = (center + support + 0.5).toInt()
            if (xmax > inSize) xmax = inSize
            xmax -= xmin
            val w = DoubleArray(ksize)
            var ww = 0.0
            for (x in 0 until xmax) { w[x] = bicubic((x + xmin - center + 0.5) * ss); ww += w[x] }
            for (x in 0 until xmax) {
                if (ww != 0.0) w[x] /= ww
                val v = w[x] * (1 shl PREC) + (if (w[x] < 0) -0.5 else 0.5)
                k[xx * ksize + x] = v.toInt()
            }
            bounds[xx * 2] = xmin; bounds[xx * 2 + 1] = xmax
        }
        return Coeffs(bounds, k, ksize)
    }

    private fun clip8(v: Int): Int = if (v < 0) 0 else if (v > 255) 255 else v

    /** px: 3 Kanäle R,G,B hintereinander je w*h (Planar). */
    private fun resizePlanar(src: IntArray, w: Int, h: Int, nw: Int, nh: Int): IntArray {
        var cur = src; var cw = w; var ch = h
        if (nw != cw) {
            val c = coeffs(cw, nw)
            val out = IntArray(3 * nw * ch)
            for (p in 0 until 3) for (y in 0 until ch) for (x in 0 until nw) {
                val xmin = c.bounds[x * 2]; val n = c.bounds[x * 2 + 1]
                var s = 1 shl (PREC - 1)
                for (i in 0 until n) s += cur[p * cw * ch + y * cw + xmin + i] * c.k[x * c.ksize + i]
                out[p * nw * ch + y * nw + x] = clip8(s shr PREC)
            }
            cur = out; cw = nw
        }
        if (nh != ch) {
            val c = coeffs(ch, nh)
            val out = IntArray(3 * cw * nh)
            for (p in 0 until 3) for (y in 0 until nh) {
                val ymin = c.bounds[y * 2]; val n = c.bounds[y * 2 + 1]
                for (x in 0 until cw) {
                    var s = 1 shl (PREC - 1)
                    for (i in 0 until n) s += cur[p * cw * ch + (ymin + i) * cw + x] * c.k[y * c.ksize + i]
                    out[p * cw * nh + y * cw + x] = clip8(s shr PREC)
                }
            }
            cur = out; ch = nh
        }
        return cur
    }

    /** argb: Android-Pixel (0xAARRGGBB), Zeile für Zeile. -> FloatArray(3*224*224) in CHW. */
    fun fromArgb(argb: IntArray, w: Int, h: Int, size: Int = 224): FloatArray {
        val planar = IntArray(3 * w * h)
        for (i in 0 until w * h) {
            val p = argb[i]
            planar[i] = (p shr 16) and 0xFF; planar[w * h + i] = (p shr 8) and 0xFF; planar[2 * w * h + i] = p and 0xFF
        }
        return fromPlanar(planar, w, h, size)
    }

    fun fromPlanar(planar: IntArray, w: Int, h: Int, size: Int = 224): FloatArray {
        val s = size.toDouble() / minOf(w, h)
        val nw = max(size, Math.rint(w * s).toInt())      // Python round(): Banker-Rundung wie Math.rint
        val nh = max(size, Math.rint(h * s).toInt())
        val r = resizePlanar(planar, w, h, nw, nh)
        val l = (nw - size) / 2
        val t = (nh - size) / 2
        val out = FloatArray(3 * size * size)
        for (p in 0 until 3) for (y in 0 until size) for (x in 0 until size) {
            val v = r[p * nw * nh + (y + t) * nw + (x + l)] / 255.0f
            out[p * size * size + y * size + x] = (v - MEAN[p]) / STD[p]
        }
        return out
    }
}
