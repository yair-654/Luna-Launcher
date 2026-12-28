package io.github.yair654.launcher

import android.app.Activity
import android.app.KeyguardManager
import android.content.Intent
import android.os.SystemClock

/** Asks for the fingerprint, face or PIN before hidden apps and locked folders. */
object Auth {
    const val REQUEST = 77
    private var then: (() -> Unit)? = null
    private var until = 0L

    /** Runs [go] after unlocking, or right away on a phone without a lock. */
    fun run(a: Activity, go: () -> Unit) {
        val k = a.getSystemService(KeyguardManager::class.java)
        if (!k.isDeviceSecure || SystemClock.elapsedRealtime() < until) {
            go()
            return
        }
        @Suppress("DEPRECATION")
        val ask: Intent =
            k.createConfirmDeviceCredentialIntent(words(R.string.confirm_its_you), null)
                ?: run {
                    go()
                    return
                }
        then = go
        @Suppress("DEPRECATION") a.startActivityForResult(ask, REQUEST)
    }

    fun result(ok: Boolean) {
        val go = then
        then = null
        if (ok) {
            until = SystemClock.elapsedRealtime() + 30_000
            go?.invoke()
        } // Long enough to come back from an edit.
    }

    fun forget() {
        until = 0
    }
}
