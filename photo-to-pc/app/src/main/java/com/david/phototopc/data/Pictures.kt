package com.david.phototopc.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.provider.MediaStore
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** A picture ready for the PC: an upright JPEG file in the cache and the name the PC will use. */
class Shot(val file: File, val name: String)

object Pictures {
    private const val MAX_SIDE = 4000   // a gallery picture bigger than this is read smaller (the PC shrinks it for the chat anyway)

    fun stamp(): String = SimpleDateFormat("yyyy-MM-dd HH-mm-ss", Locale.US).format(Date())

    fun shotsDir(context: Context): File {
        val dir = File(context.cacheDir, "shots").apply { mkdirs() }
        dir.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 3_600_000 }?.forEach { it.delete() }
        return dir
    }

    /** Writes a bitmap as a JPEG under a free name ("name", "name (2)", ...). */
    fun write(context: Context, bitmap: Bitmap, name: String): Shot {
        val dir = shotsDir(context)
        var file = File(dir, "$name.jpg"); var n = 1
        while (file.exists()) { n++; file = File(dir, "$name ($n).jpg") }
        FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        return Shot(file, file.nameWithoutExtension)
    }

    /** A picture from the gallery (any format, any rotation tag) as an upright JPEG. */
    suspend fun fromUri(context: Context, uri: Uri): Shot = withContext(Dispatchers.IO) {
        val src = ImageDecoder.createSource(context.contentResolver, uri)
        val bmp = ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val side = maxOf(info.size.width, info.size.height)
            if (side > MAX_SIDE) decoder.setTargetSampleSize(((side + MAX_SIDE - 1) / MAX_SIDE).coerceAtLeast(1))
        }
        try { write(context, bmp, nameFor(context, uri)) } finally { bmp.recycle() }
    }

    /** The picture's own file name; when the gallery only gives a number (its inner id), the time it was taken; else now. */
    private fun nameFor(context: Context, uri: Uri): String {
        val display = column(context, uri, OpenableColumns.DISPLAY_NAME)?.substringBeforeLast('.')?.trim()
        if (!display.isNullOrBlank() && !display.all { it.isDigit() }) return display
        val taken = column(context, uri, MediaStore.PickerMediaColumns.DATE_TAKEN)?.toLongOrNull()
            ?: column(context, uri, MediaStore.MediaColumns.DATE_TAKEN)?.toLongOrNull()
        if (taken != null && taken > 0) return SimpleDateFormat("yyyy-MM-dd HH-mm-ss", Locale.US).format(Date(taken))
        return stamp()
    }

    private fun column(context: Context, uri: Uri, name: String): String? = try {
        context.contentResolver.query(uri, arrayOf(name), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getString(0) else null
        }
    } catch (e: Exception) { null }
}
