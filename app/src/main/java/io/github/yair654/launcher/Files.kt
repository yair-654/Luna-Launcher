package io.github.yair654.launcher

import android.app.Activity
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.Toast

/** File picker for custom icons and icon packs. */
class Files(private val a: Activity) {
    private var then: ((Uri) -> Unit)? = null

    fun picture(got: (ByteArray) -> Unit) =
        ask("image/*") { u -> read(u)?.let(got) ?: say(words(R.string.that_picture_cant_be)) }

    fun pack(got: (String) -> Unit) =
        ask("*/*") { u ->
            say(words(R.string.reading_the_icon_pack))
            Thread {
                    val id = IconPacks.add(u)
                    a.runOnUiThread {
                        if (id != null) got(id) else say(words(R.string.that_file_isnt_an))
                    }
                }
                .start()
        }

    private fun ask(type: String, got: (Uri) -> Unit) {
        then = got
        @Suppress("DEPRECATION")
        try {
            a.startActivityForResult(
                Intent(Intent.ACTION_OPEN_DOCUMENT)
                    .setType(type)
                    .addCategory(Intent.CATEGORY_OPENABLE),
                REQUEST,
            )
        } catch (_: Exception) {
            say(words(R.string.no_app_on_the))
        }
    }

    fun result(u: Uri?) {
        val go = then
        then = null
        if (u != null) go?.invoke(u)
    }

    private fun read(u: Uri): ByteArray? =
        try {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            a.contentResolver.openInputStream(u).use { BitmapFactory.decodeStream(it, null, o) }
            o.inSampleSize =
                Integer.highestOneBit((minOf(o.outWidth, o.outHeight) / Icons.px).coerceAtLeast(1))
            o.inJustDecodeBounds = false
            a.contentResolver
                .openInputStream(u)
                .use { BitmapFactory.decodeStream(it, null, o) }
                ?.let { Icons.bytes(Pickers.square(it, Icons.px)) }
        } catch (e: Exception) {
            Log.error("reading a picture", e)

            null
        }

    private fun say(s: String) = Toast.makeText(a, s, Toast.LENGTH_SHORT).show()

    companion object {
        const val REQUEST = 60
    }
}
