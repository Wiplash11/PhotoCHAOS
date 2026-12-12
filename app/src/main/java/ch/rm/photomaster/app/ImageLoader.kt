package ch.rm.photomaster.app

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.util.Size
import androidx.exifinterface.media.ExifInterface
import ch.rm.photomaster.core.Dates
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.Calendar
import kotlin.math.max
import kotlin.math.abs
import kotlin.math.min

class Decoded(val argb: IntArray, val w: Int, val h: Int, val origW: Int, val origH: Int, val exifDate: String?)

object ImageLoader {
    private fun orientationMatrix(o: Int): Matrix? {
        val m = Matrix()
        when (o) {
            ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { m.postRotate(90f); m.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_TRANSVERSE -> { m.postRotate(270f); m.postScale(-1f, 1f) }
            else -> return null
        }
        return m
    }

    fun readBytes(cr: ContentResolver, uri: Uri): ByteArray {
        // Ab Android 10 blendet das System die GPS-Daten aus; mit ACCESS_MEDIA_LOCATION + setRequireOriginal bekommt die App das Original.
        val src = if (uri.authority == android.provider.MediaStore.AUTHORITY) try { android.provider.MediaStore.setRequireOriginal(uri) } catch (e: Exception) { uri } else uri
        val ins = try { cr.openInputStream(src) } catch (e: Exception) { cr.openInputStream(uri) }
        return ins!!.use { it.readBytes() }
    }

    /** GPS (Breite, Länge) aus den EXIF-Daten oder null. Erfindet nie einen Ort. */
    fun gps(bytes: ByteArray): Pair<Double, Double>? = try {
        val ll = ExifInterface(ByteArrayInputStream(bytes)).latLong
        if (ll == null || (ll[0] == 0.0 && ll[1] == 0.0) || abs(ll[0]) > 90 || abs(ll[1]) > 180) null else Pair(ll[0], ll[1])
    } catch (e: Exception) { null }

    fun sha256(b: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    /** Dekodiert so, dass die kürzere Seite mindestens [minSide] Pixel hat (JPEG-Skalierung beim Dekodieren), dreht nach EXIF. */
    fun decode(bytes: ByteArray, minSide: Int = 448): Pair<Bitmap, Triple<Int, Int, String?>>? {
        val bo = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bo)
        if (bo.outWidth <= 0 || bo.outHeight <= 0) return null
        var s = 1
        while (min(bo.outWidth, bo.outHeight) / (s * 2) >= minSide) s *= 2
        val o = BitmapFactory.Options().apply { inSampleSize = s; inPreferredConfig = Bitmap.Config.ARGB_8888 }
        var bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o) ?: return null
        var orient = ExifInterface.ORIENTATION_NORMAL
        var date: String? = null
        try {
            val ex = ExifInterface(ByteArrayInputStream(bytes))
            orient = ex.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            val year = Calendar.getInstance().get(Calendar.YEAR)
            date = Dates.fromExif(ex.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL), year)
                ?: Dates.fromExif(ex.getAttribute(ExifInterface.TAG_DATETIME_DIGITIZED), year)
                ?: Dates.fromExif(ex.getAttribute(ExifInterface.TAG_DATETIME), year)
        } catch (e: Exception) { }
        orientationMatrix(orient)?.let { m ->
            val r = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
            if (r !== bmp) bmp.recycle()
            bmp = r
        }
        val rotated = orient == ExifInterface.ORIENTATION_ROTATE_90 || orient == ExifInterface.ORIENTATION_ROTATE_270 ||
            orient == ExifInterface.ORIENTATION_TRANSPOSE || orient == ExifInterface.ORIENTATION_TRANSVERSE
        val ow = if (rotated) bo.outHeight else bo.outWidth
        val oh = if (rotated) bo.outWidth else bo.outHeight
        return Pair(bmp, Triple(ow, oh, date))
    }

    fun scaleLong(b: Bitmap, maxLong: Int): Bitmap {
        val l = max(b.width, b.height)
        if (l <= maxLong) return b
        val f = maxLong.toFloat() / l
        return Bitmap.createScaledBitmap(b, max(1, Math.round(b.width * f)), max(1, Math.round(b.height * f)), true)
    }

    fun jpeg(b: Bitmap, q: Int = 80): ByteArray = ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, q, it) }.toByteArray()

    fun thumbBytes(b: Bitmap): ByteArray = jpeg(scaleLong(b, 160))

    fun pixels(b: Bitmap): IntArray = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }

    /** Graustufen wie OpenCV (RGB2GRAY, Festkomma). */
    fun gray(argb: IntArray): IntArray = IntArray(argb.size) {
        val p = argb[it]
        (((p shr 16) and 0xFF) * 4899 + ((p shr 8) and 0xFF) * 9617 + (p and 0xFF) * 1868 + 8192) shr 14
    }

    /** Schnelle Vorschau fürs Importieren (System-Thumbnail, sonst Dekodieren). */
    fun quickThumb(ctx: Context, uri: Uri): ByteArray? {
        try {
            val bmp = ctx.contentResolver.loadThumbnail(uri, Size(192, 192), null)
            return jpeg(scaleLong(bmp, 160))
        } catch (e: Exception) { }
        return try {
            val d = decode(readBytes(ctx.contentResolver, uri), 160) ?: return null
            thumbBytes(d.first)
        } catch (e: Exception) { null }
    }

    /** Großansicht (für den Viewer). */
    fun full(ctx: Context, uri: Uri, maxSide: Int): Bitmap? = try {
        val d = decode(readBytes(ctx.contentResolver, uri), maxSide)
        d?.first?.let { scaleLong(it, maxSide) }
    } catch (e: Exception) { null }
}
