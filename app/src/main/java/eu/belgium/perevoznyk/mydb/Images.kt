package eu.belgium.perevoznyk.mydb

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.util.Base64
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.math.roundToInt

// Photos live in files/img, table icons in files/icons. Only the file name is stored in the database.

private fun safeFile(dir: File, name: String) = File(dir, File(name).name) // strips any path components

fun imageFile(ctx: Context, name: String) = safeFile(File(ctx.filesDir, "img"), name)
fun iconFile(ctx: Context, name: String) = safeFile(File(ctx.filesDir, "icons"), name)

fun deleteImage(ctx: Context, name: String) {
    if (name.isNotEmpty()) imageFile(ctx, name).delete()
}

fun deleteIcon(ctx: Context, name: String) {
    if (name.isNotEmpty()) iconFile(ctx, name).delete()
}

/** Decodes the picked image roughly at [target] px (never much larger) and applies the EXIF rotation. */
private fun decodeOriented(ctx: Context, uri: Uri, target: Int): Bitmap {
    val cr = ctx.contentResolver
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= target && bounds.outHeight / (sample * 2) >= target) sample *= 2
    var bmp = cr.openInputStream(uri)?.use {
        BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
    } ?: error("Cannot decode image")
    val orientation = runCatching {
        cr.openInputStream(uri)?.use {
            ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        }
    }.getOrNull() ?: ExifInterface.ORIENTATION_NORMAL
    val degrees = when (orientation) {
        ExifInterface.ORIENTATION_ROTATE_90 -> 90f
        ExifInterface.ORIENTATION_ROTATE_180 -> 180f
        ExifInterface.ORIENTATION_ROTATE_270 -> 270f
        else -> 0f
    }
    if (degrees != 0f) {
        bmp = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(degrees) }, true)
    }
    return bmp
}

private fun saveJpeg(bmp: Bitmap, dir: File, name: String): String {
    dir.mkdirs()
    FileOutputStream(File(dir, name)).use { bmp.compress(Bitmap.CompressFormat.JPEG, 88, it) }
    return name
}

/** Stores a picked photo (longest side at most [maxSide] px) and returns its file name, or null on failure. */
fun importPhoto(ctx: Context, uri: Uri, maxSide: Int = 2000): String? = runCatching {
    var bmp = decodeOriented(ctx, uri, maxSide)
    val longest = maxOf(bmp.width, bmp.height)
    if (longest > maxSide) {
        val f = maxSide.toFloat() / longest
        bmp = Bitmap.createScaledBitmap(bmp, (bmp.width * f).roundToInt(), (bmp.height * f).roundToInt(), true)
    }
    saveJpeg(bmp, File(ctx.filesDir, "img"), "img_${UUID.randomUUID()}.jpg")
}.getOrNull()

/** Crops the picked image to a centred square, scales it to 256 px and stores it as a table icon. */
fun importIcon(ctx: Context, uri: Uri): String? = runCatching {
    val bmp = decodeOriented(ctx, uri, 512)
    val side = minOf(bmp.width, bmp.height)
    val square = Bitmap.createBitmap(bmp, (bmp.width - side) / 2, (bmp.height - side) / 2, side, side)
    saveJpeg(Bitmap.createScaledBitmap(square, 256, 256, true), File(ctx.filesDir, "icons"), "icon_${UUID.randomUUID()}.jpg")
}.getOrNull()

/** Small JPEG as a data: URI, so printed pages need no file access. Call from a background thread. */
fun imageDataUri(ctx: Context, name: String, maxSide: Int): String? {
    val file = imageFile(ctx, name)
    if (!file.exists()) return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= maxSide && bounds.outHeight / (sample * 2) >= maxSide) sample *= 2
    val bmp = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
    val out = ByteArrayOutputStream()
    bmp.compress(Bitmap.CompressFormat.JPEG, 80, out)
    return "data:image/jpeg;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
}
