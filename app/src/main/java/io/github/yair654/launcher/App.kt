package io.github.yair654.launcher

import android.app.Application

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Prefs.init(this)
        Log.init(this)
        Words.init(this)
        Store.open(this)
        // The first beta imported Nova folders without a background, and cover folders with half an
        // icon.
        var stale = false
        Prefs.update { was ->
            stale = was < 2
            if (was < 1) {
                if (Prefs.folderShape.value == "none") Prefs.folderShape.reset()
                Store.items
                    .filter { it.cover && it.icon != null }
                    .onEach { it.icon = null }
                    .let { Store.save(*it.toTypedArray()) }
            }
        }
        Apps.init(this)
        Icons.init(this)
        IconPacks.init(this)
        // It also kept hidden apps from the backup that aren't on this phone.
        if (stale)
            Prefs.hidden.value
                .filter { !Apps.installed(it) }
                .let { if (it.isNotEmpty()) Prefs.hidden.value -= it.toSet() }
    }
}
