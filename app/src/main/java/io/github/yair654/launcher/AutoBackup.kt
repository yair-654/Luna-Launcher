package io.github.yair654.launcher

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import org.json.JSONObject

/**
 * A backup every week, into a folder the user chose. The launcher runs whenever the phone is used,
 * so it looks by itself whether a week has passed.
 */
object AutoBackup {
    private const val DAY = 24 * 60 * 60 * 1000L
    private const val KEEP = 5
    private val mine = Regex("luna-auto-\\d{4}-\\d{2}-\\d{2}.*\\.json")
    private val pool = Executors.newSingleThreadExecutor()
    private var tried = 0L

    val on
        get() = Prefs.autoFolder.value.isNotEmpty()

    /** Whether hidden apps would go in the file. */
    val tells
        get() = !Prefs.hiddenAuth.value || Prefs.hidden.value.isEmpty() || Prefs.autoHidden.value

    fun isDue(now: Long): Boolean {
        val last = Prefs.autoLast.value.toLongOrNull() ?: 0
        // One saved in the future means that the clock was wrong then.
        return on && (now - last >= 7 * DAY || last > now + DAY)
    }

    fun check(c: Context) {
        val now = System.currentTimeMillis()
        // After one that failed, not again on every visit to the home screen.
        if (!isDue(now) || Store.items.isEmpty() || now - tried < DAY) return
        tried = now
        save(c)
    }

    fun save(c: Context, done: (Boolean) -> Unit = {}) {
        val all = Backup.take(tells)
        val folder = Uri.parse(Prefs.autoFolder.value)
        val app = c.applicationContext
        pool.execute {
            val ok =
                try {
                    write(app, folder, all)
                    true
                } catch (e: Exception) {
                    Log.error("saving an automatic backup", e)
                    false
                }
            Handler(Looper.getMainLooper()).post {
                Prefs.autoFailed.value = !ok
                if (ok) Prefs.autoLast.value = "${System.currentTimeMillis()}"
                done(ok)
            }
        }
    }

    private fun place(folder: Uri) =
        DocumentsContract.buildDocumentUriUsingTree(
            folder,
            DocumentsContract.getTreeDocumentId(folder),
        )

    private fun write(c: Context, folder: Uri, all: JSONObject) {
        val r = c.contentResolver
        val day = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(Date())
        val file =
            DocumentsContract.createDocument(
                r,
                place(folder),
                "application/json",
                "luna-auto-$day.json",
            )!!
        try {
            Backup.write(r.openOutputStream(file, "wt")!!, all)
        } catch (e: Exception) {
            DocumentsContract.deleteDocument(r, file)
            throw e
        }
        old(c, folder).drop(KEEP).forEach { DocumentsContract.deleteDocument(r, it) }
    }

    /** The backups in the folder that were made here, the newest first. */
    private fun old(c: Context, folder: Uri): List<Uri> {
        val found = ArrayList<Pair<Long, String>>()
        val id = DocumentsContract.getTreeDocumentId(folder)
        c.contentResolver
            .query(
                DocumentsContract.buildChildDocumentsUriUsingTree(folder, id),
                arrayOf(
                    Document.COLUMN_DOCUMENT_ID,
                    Document.COLUMN_DISPLAY_NAME,
                    Document.COLUMN_LAST_MODIFIED,
                ),
                null,
                null,
                null,
            )
            ?.use { q ->
                while (q.moveToNext()) if (mine.matches(q.getString(1).orEmpty()))
                    found += q.getLong(2) to q.getString(0)
            }
        return found
            .sortedByDescending { it.first }
            .map { DocumentsContract.buildDocumentUriUsingTree(folder, it.second) }
    }

    /** The folder's name, or null when it can't be reached any more. */
    fun folderName(c: Context): String? =
        try {
            c.contentResolver
                .query(
                    place(Uri.parse(Prefs.autoFolder.value)),
                    arrayOf(Document.COLUMN_DISPLAY_NAME),
                    null,
                    null,
                    null,
                )
                ?.use { if (it.moveToFirst()) it.getString(0) else null }
        } catch (_: Exception) {
            null
        }
}
