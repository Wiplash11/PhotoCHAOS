import ch.rm.photomaster.core.*
import java.io.File
import kotlin.system.exitProcess

/** Test der Orts-Funktion gegen das Ortsverzeichnis: kotlinc ... -> java -jar geo.jar places.tsv.gz */
fun main(args: Array<String>) {
    var fails = 0
    fun check(ok: Boolean, m: String) { if (!ok) { fails++; println("FAIL: $m") } else println("ok: $m") }
    val gaz = Gazetteer.load(File(args[0]).inputStream())
    check(gaz.names.size > 100000, "Ortsverzeichnis ${gaz.names.size} Orte")
    val a = Geo.splitPlace("Gartenverein Wetzikon", gaz)
    check(a.name == "Wetzikon" && a.rest == "Gartenverein" && a.points.size == 1, "Gartenverein Wetzikon")
    val b = Geo.splitPlace("Wetzikon", gaz)
    check(b.name == "Wetzikon" && b.rest.isEmpty(), "nur Ort")
    for (n in listOf("Fuß OP", "Familie", "Garten", "Urlaub", "Hunde")) check(Geo.splitPlace(n, gaz).name == null, "kein Ort in $n")
    check(Geo.splitPlace("Urlaub Zürich", gaz).let { it.name == "Zürich" && it.rest == "Urlaub" }, "Urlaub Zürich")
    check(Geo.nearAny(47.33, 8.80, a.points) && !Geo.nearAny(47.3667, 8.55, a.points) && !Geo.nearAny(null, null, a.points), "Umkreis")
    check(Geo.nearestPlace(47.3264, 8.7978, gaz) == "Wetzikon", "naechster Ort")
    check(Geo.nearestPlace(0.0, -30.0, gaz) == null, "mitten im Meer kein Ort")

    // Tagger: Ordner "Pferd Wetzikon" / "Wetzikon" / "Blumen Wetzikon" mit Texten als Dummy-Encoder
    val enc = TextEncoder { texts -> Array(texts.size) { i -> FloatArray(8).also { v -> v[(texts[i].hashCode() and 0x7fffffff) % 8] = 1f } } }
    val photos = listOf(PhotoEmb(1, FloatArray(8) { if (it == 0) 1f else 0f }, 47.3264, 8.7978), PhotoEmb(2, FloatArray(8) { if (it == 1) 1f else 0f }, 47.3667, 8.55), PhotoEmb(3, FloatArray(8) { if (it == 2) 1f else 0f }, null, null))
    val out = Tagger.tag(photos, listOf(FolderDef("Wetzikon")), enc, onlyOwn = true, gaz = gaz)
    check(out.results[0].category == "Wetzikon" && out.results[1].category == Tagger.UNASSIGNED && out.results[2].category == Tagger.UNASSIGNED, "Ortsordner nimmt nur Foto 1 (GPS)")
    check(out.results[0].tags.any { it.first == "Ort Wetzikon" }, "Ort-Schlagwort am Foto")
    println(if (fails == 0) "ALLE ORTS-TESTS BESTANDEN" else "$fails FEHLER")
    exitProcess(if (fails == 0) 0 else 1)
}
