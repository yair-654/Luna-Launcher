package io.github.yair654.launcher

import android.app.backup.BackupAgent
import android.app.backup.BackupDataInput
import android.app.backup.BackupDataOutput
import android.app.backup.FullBackupDataOutput
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.os.ParcelFileDescriptor

/**
 * The launcher's part in the backup the phone makes of its apps. It gives nothing until that is
 * turned on in the settings.
 *
 * Android starts it without [App], so nothing else of the launcher is ready here.
 */
class PhoneBackup : BackupAgent() {
    override fun onFullBackup(o: FullBackupDataOutput) {
        if (getSharedPreferences("settings", Context.MODE_PRIVATE).getBoolean(KEY, false))
            super.onFullBackup(o)
    }

    /** Widgets belong to the phone they were on. Here each waits in its place for a tap. */
    override fun onRestoreFinished() {
        val f = getDatabasePath("home.db")
        if (f.exists())
            SQLiteDatabase.openDatabase(f.path, null, SQLiteDatabase.OPEN_READWRITE).use {
                it.execSQL("UPDATE items SET widgetId = 0")
            }
    }

    // Only for the older way of backing up, which isn't used.
    override fun onBackup(
        old: ParcelFileDescriptor?,
        data: BackupDataOutput?,
        new: ParcelFileDescriptor?,
    ) {}

    override fun onRestore(data: BackupDataInput?, version: Int, new: ParcelFileDescriptor?) {}

    companion object {
        const val KEY = "phone_backup"
    }
}
