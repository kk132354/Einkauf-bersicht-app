package de.einkauf.uebersicht.core

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import java.io.File
import java.util.UUID

/** Kopiert vom Benutzer gewählte Produktbilder verkleinert in den privaten App-Speicher. Liefert den relativen Pfad (images/…). */
object ImageStore {
    fun import(context: Context, uri: Uri, maxSide: Int = 1200): String? = runCatching {
        val bytes = context.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > maxSide) sample *= 2
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val dir = File(context.filesDir, "images").also { it.mkdirs() }
        val name = "${UUID.randomUUID()}.jpg"
        File(dir, name).outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        bmp.recycle()
        "images/$name"
    }.getOrNull()
}
