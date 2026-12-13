package ch.rm.photomaster.core

/** Ein Thema (Urlaub, Strand, ...): positive gegen negative Beschreibungen. */
data class Concept(
    val name: String, val aliases: List<String>, val pos: List<String>, val neg: List<String>,
    val thr: Double, val rank: Int, val info: String,
)

/** Suchanfrage, die aus einem Ordnernamen entsteht. */
data class Query(
    val group: List<String>,
    val competitors: List<String>,
    val explain: String,
    val entries: List<List<Pair<String, String>>>,
)

/** Text -> normierter CLIP-Vektor. Auf dem Handy ONNX, im Test vorberechnete Vektoren. */
fun interface TextEncoder {
    fun encode(texts: List<String>): Array<FloatArray>
}

class PhotoEmb(val id: Long, val emb: FloatArray, val lat: Double? = null, val lon: Double? = null)
class FolderDef(val name: String, val keywords: String = "")
class TagResult(val id: Long, val tags: List<Pair<String, Float>>, val category: String, val conf: Float)
