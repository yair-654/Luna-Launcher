package io.github.yair654.launcher

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Sets the launcher up for looking at it: brings in a Nova backup left at /data/local/tmp. Skipped
 * when there is none.
 */
@RunWith(AndroidJUnit4::class)
class Scene {
    @Test
    fun nova() {
        val f = File("/data/local/tmp/test.novabackup")
        assumeTrue(InstrumentationRegistry.getArguments().getString("scene") != null && f.canRead())
        val i = InstrumentationRegistry.getInstrumentation()
        Thread.sleep(3000)
        val r = f.inputStream().use { NovaImport(i.targetContext).read(it) }
        i.runOnMainSync {
            NovaImport.apply(r)
            if (InstrumentationRegistry.getArguments().getString("scene") == "dark") {
                Prefs.night.value = "on"
                Prefs.glass.value = true
                Prefs.dockStyle.value = "panel"
                Prefs.dockColor.value = 0x59000000
                Tab.save(
                    listOf(
                        Tab(
                            "Media",
                            Apps.all
                                .filter { it.label in setOf("Camera", "Gallery") }
                                .map { it.key },
                            false,
                        )
                    )
                )
            }
        }
        Store.flush()
        Prefs.sp.edit().commit()
        android.util.Log.i("Scene", "unknown: ${r.unknown} notes: ${r.notes}")
    }
}
