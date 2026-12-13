package ch.rm.photomaster.app

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import ch.rm.photomaster.core.Concepts
import ch.rm.photomaster.core.FolderDef
import ch.rm.photomaster.core.Geo
import ch.rm.photomaster.core.ImageMetrics
import ch.rm.photomaster.core.PhotoEmb
import ch.rm.photomaster.core.Scoring
import ch.rm.photomaster.core.Tagger
import ch.rm.photomaster.core.Terms
import java.io.File

/** Selbsttest auf dem Handy: Modelle, Tokenizer, KI-Erkennung, Ordner-Sortierung, Schärfe. */
object Diagnose {
    fun run(ctx: Context, repo: Repo, progress: (String) -> Unit): String {
        val sb = StringBuilder()
        var ok = 0
        var bad = 0
        fun line(pass: Boolean, name: String, info: String = "") {
            if (pass) ok++ else bad++
            sb.append(if (pass) "✓ " else "✗ ").append(name)
            if (info.isNotEmpty()) sb.append(" — ").append(info)
            sb.append('\n')
        }
        sb.append("PhotoChaos © RM — Diagnose\n")
        val mi = ActivityManager.MemoryInfo()
        (ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(mi)
        sb.append("Gerät: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), ${Build.SUPPORTED_ABIS.firstOrNull()}, RAM ${mi.totalMem / 1048576} MB\n\n")

        progress("Modelldateien …")
        val dir = ModelStore.dir(ctx)
        for (f in ModelStore.FILES) {
            val file = File(dir, f)
            line(file.exists() && file.length() > 1000, "Modelldatei $f", if (file.exists()) "${file.length() / 1048576} MB" else "fehlt")
        }
        if (!ModelStore.ready(ctx)) {
            line(false, "KI-Modelle", "nicht installiert — bitte App neu starten (Modelle werden beim ersten Start kopiert)")
            return sb.append("\nErgebnis: $ok bestanden, $bad fehlgeschlagen\n").toString()
        }
        val clip = repo.engine()
        try {
            progress("Tokenizer …")
            val ids = clip.tokenizer().encode("a photo of a cat")
            line(listOf(49406) + ids + listOf(49407) == listOf(49406, 320, 1125, 539, 320, 2368, 49407), "Tokenizer (a photo of a cat)", ids.toString())

            progress("Text-Modell …")
            val t0 = System.currentTimeMillis()
            val prompts = listOf("a photo of a cat", "a photo of a sandy beach", "a photo of flowers", "a photo of a horse", "a photo of a cup of coffee")
            val te = clip.encodeTexts(prompts)
            line(te.size == 5 && te[0].size == 512, "Text-Modell lädt und rechnet", "${System.currentTimeMillis() - t0} ms")
            val norm = Math.abs(Scoring.dot(te[0], te[0]) - 1f) < 1e-3f
            line(norm, "Text-Vektoren normiert")

            progress("Bild-Modell …")
            val names = listOf("cat", "beach", "flower", "horse", "coffee")
            val embs = ArrayList<FloatArray>()
            val grays = ArrayList<Triple<IntArray, Int, Int>>()
            val t1 = System.currentTimeMillis()
            for (n in names) {
                val bytes = ctx.assets.open("diag/$n.jpg").use { it.readBytes() }
                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                val argb = ImageLoader.pixels(bmp)
                embs.add(clip.encodeImage(argb, bmp.width, bmp.height))
                val small = ImageLoader.scaleLong(bmp, 800)
                grays.add(Triple(ImageLoader.gray(ImageLoader.pixels(small)), small.width, small.height))
            }
            val per = (System.currentTimeMillis() - t1) / names.size
            line(embs.size == 5, "Bild-Modell lädt und rechnet", "$per ms pro Foto")
            val pr = Scoring.scoreLabels(embs, te)
            for ((i, n) in names.withIndex()) {
                val best = pr[i].indices.maxByOrNull { pr[i][it] }!!
                line(best == i, "Motiverkennung: $n", "${(pr[i][best] * 100).toInt()} % für „${prompts[best].removePrefix("a photo of ").removePrefix("a ")}“")
            }

            progress("Ordner-Regeln …")
            val q = Terms.build("Fuß OP")
            line(q.group.any { it.contains("human foot") && it.contains("surgery") }, "Ordnername „Fuß OP“ → Fuß UND Operation", q.explain)
            line(q.competitors.any { it.contains("chair") }, "Gegenspieler vorhanden (Fuß ≠ Stuhlbein)")
            line(Concepts.forFolder("Urlaubsfotos 2023") == "Urlaub" && Concepts.forFolder("Schönes Wetter") == "Schönes Wetter", "Themen-Ordner erkannt")

            progress("Orte …")
            val gaz = repo.gazetteer()
            line(gaz != null && gaz.names.size > 100000, "Ortsverzeichnis geladen", "${gaz?.names?.size ?: 0} Orte")
            val pw = Geo.splitPlace("Gartenverein Wetzikon", gaz)
            line(pw.name == "Wetzikon" && pw.rest == "Gartenverein", "Ordnername „Gartenverein Wetzikon“ → Ort Wetzikon + Garten")
            line(Geo.nearAny(47.33, 8.80, pw.points) && !Geo.nearAny(47.37, 8.55, pw.points) && !Geo.nearAny(null, null, pw.points), "GPS-Umkreis 6 km (Wetzikon ja, Zürich nein, ohne GPS nie)")
            line(Geo.nearestPlace(47.3264, 8.7978, gaz) == "Wetzikon", "Ort zum GPS-Punkt gefunden")

            progress("Sortier-Test …")
            val folders = listOf(FolderDef("Katze"), FolderDef("Strand"), FolderDef("Blumen"))
            val out = Tagger.tag(embs.mapIndexed { i, e -> PhotoEmb(i + 1L, e) }, folders, clip.textEncoder, onlyOwn = true)
            val want = listOf("Katze", "Strand", "Blumen", "Nicht zugeordnet", "Nicht zugeordnet")
            for ((i, r) in out.results.withIndex()) line(r.category == want[i], "Sortierung ${names[i]} → ${want[i]}", "KI sagt: ${r.category}")

            progress("Schärfe …")
            val (g, w, h) = grays[0]
            val qs = ImageMetrics.quality(g, w, h)
            val catBytes = ctx.assets.open("diag/cat.jpg").use { it.readBytes() }
            val cat = BitmapFactory.decodeByteArray(catBytes, 0, catBytes.size)
            val blurBmp = Bitmap.createScaledBitmap(Bitmap.createScaledBitmap(cat, 12, 12, true), 240, 240, true)
            val qb = ImageMetrics.quality(ImageLoader.gray(ImageLoader.pixels(blurBmp)), 240, 240)
            line(qs.label == "scharf", "Scharfes Foto erkannt", "Wert ${qs.score}")
            line(qb.label != "scharf", "Verschwommenes Bild erkannt", "Wert ${qb.score}")
        } catch (e: Throwable) {
            line(false, "Unerwarteter Fehler", "${e.javaClass.simpleName}: ${e.message}")
        } finally {
            clip.close()
        }
        val free = ctx.filesDir.usableSpace / 1048576
        line(free > 300, "Freier Speicher", "$free MB")
        sb.append("\nErgebnis: $ok bestanden, $bad fehlgeschlagen\n")
        return sb.toString()
    }
}
