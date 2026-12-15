package ch.rm.photomaster.app

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import ch.rm.photomaster.core.ClipPreprocess
import ch.rm.photomaster.core.ClipTokenizer
import ch.rm.photomaster.core.Scoring
import ch.rm.photomaster.core.TextEncoder
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer

/** Kopiert die KI-Modelle (stecken in der App) beim ersten Start in den App-Speicher. Danach läuft alles offline. */
object ModelStore {
    val FILES = listOf("vision.onnx", "text.onnx", "bpe_simple_vocab_16e6.txt.gz")

    fun dir(ctx: Context) = File(ctx.filesDir, "models")

    /** Name in der APK. Die Wortliste liegt dort als .dat, weil Android .gz-Dateien in assets nicht zuverlässig mitnimmt. */
    private fun assetName(f: String) = if (f.endsWith(".gz")) "bpe_vocab.dat" else f

    fun ready(ctx: Context): Boolean = FILES.all { f ->
        val file = File(dir(ctx), f)
        file.exists() && file.length() > 0 && sizeInApk(ctx, f).let { it < 0 || it == file.length() }
    }

    private fun sizeInApk(ctx: Context, name: String): Long = try {
        ctx.assets.openFd("models/${assetName(name)}").use { it.length }
    } catch (e: Exception) { -1L }

    /** progress: 0..1 */
    fun install(ctx: Context, progress: (Float) -> Unit) {
        val d = dir(ctx); d.mkdirs()
        val total = FILES.sumOf { maxOf(sizeInApk(ctx, it), 1L) }.toFloat()
        var done = 0L
        for (f in FILES) {
            val out = File(d, f)
            val want = sizeInApk(ctx, f)
            if (out.exists() && out.length() == want) { done += want; progress(done / total); continue }
            val tmp = File(d, "$f.tmp")
            val aName = assetName(f)
            val ins0 = try { ctx.assets.open("models/$aName") } catch (e: Exception) {
                val have = try { ctx.assets.list("models")?.joinToString() } catch (x: Exception) { "?" }
                throw java.io.IOException("In der App fehlt $aName (vorhanden: $have)")
            }
            ins0.use { ins -> tmp.outputStream().use { os ->
                val buf = ByteArray(1 shl 20)
                while (true) {
                    val n = ins.read(buf); if (n < 0) break
                    os.write(buf, 0, n); done += n; progress(done / total)
                }
            } }
            if (out.exists()) out.delete()
            tmp.renameTo(out)
        }
    }
}

/** OpenCLIP ViT-B/32 (ONNX Runtime, CPU). Dieselben Modelle wie die Windows-Version. */
class ClipEngine(private val dir: File, private val db: Db) {
    private val env: OrtEnvironment = OrtEnvironment.getEnvironment()
    private var vis: OrtSession? = null
    private var txt: OrtSession? = null
    private val tok: ClipTokenizer by lazy { ClipTokenizer(File(dir, "bpe_simple_vocab_16e6.txt.gz").inputStream().buffered()) }
    private val memCache = HashMap<String, FloatArray>()

    private fun opts() = OrtSession.SessionOptions().apply {
        setIntraOpNumThreads(maxOf(2, minOf(4, Runtime.getRuntime().availableProcessors())))
        setInterOpNumThreads(1)
    }

    @Synchronized private fun vision(): OrtSession = vis ?: env.createSession(File(dir, "vision.onnx").absolutePath, opts()).also { vis = it }
    @Synchronized private fun text(): OrtSession = txt ?: env.createSession(File(dir, "text.onnx").absolutePath, opts()).also { txt = it }

    @Synchronized fun closeVision() { vis?.close(); vis = null }
    @Synchronized fun closeText() { txt?.close(); txt = null }
    fun close() { closeVision(); closeText() }

    /** ARGB-Pixel (EXIF-gedreht) -> normierter 512er-Vektor. */
    fun encodeImage(argb: IntArray, w: Int, h: Int): FloatArray = encodePrepared(ClipPreprocess.fromArgb(argb, w, h))

    /** Fertig vorbereiteter Eingabe-Tensor (3x224x224) -> normierter 512er-Vektor. */
    @Synchronized fun encodePrepared(x: FloatArray): FloatArray {
        val s = vision()
        var result = FloatArray(0)
        val t = OnnxTensor.createTensor(env, FloatBuffer.wrap(x), longArrayOf(1, 3, 224, 224))
        try {
            val r = s.run(mapOf(s.inputNames.first() to t))
            try {
                @Suppress("UNCHECKED_CAST")
                val out = (r.get(0) as OnnxTensor).value as Array<FloatArray>
                result = Scoring.normalize(out[0])
            } finally { r.close() }
        } finally { t.close() }
        return result
    }

    @Synchronized fun encodeTexts(texts: List<String>): Array<FloatArray> {
        val need = texts.distinct().filter { it !in memCache }
        val fromDb = HashMap<String, FloatArray>()
        val compute = ArrayList<String>()
        for (t in need) { val c = db.cachedText(t); if (c != null) memCache[t] = c else compute.add(t) }
        if (compute.isNotEmpty()) {
            val s = text()
            for (chunk in compute.chunked(24)) {
                val ids = tok.tokenize(chunk)
                val flat = LongArray(chunk.size * 77)
                for (i in ids.indices) System.arraycopy(ids[i], 0, flat, i * 77, 77)
                OnnxTensor.createTensor(env, LongBuffer.wrap(flat), longArrayOf(chunk.size.toLong(), 77)).use { t ->
                    s.run(mapOf(s.inputNames.first() to t)).use { r ->
                        @Suppress("UNCHECKED_CAST")
                        val out = (r.get(0) as OnnxTensor).value as Array<FloatArray>
                        for (i in chunk.indices) { val v = Scoring.normalize(out[i]); memCache[chunk[i]] = v; fromDb[chunk[i]] = v }
                    }
                }
            }
            db.cacheTexts(fromDb)
        }
        return Array(texts.size) { memCache.getValue(texts[it]) }
    }

    val textEncoder = TextEncoder { encodeTexts(it) }

    fun tokenizer(): ClipTokenizer = tok
}
