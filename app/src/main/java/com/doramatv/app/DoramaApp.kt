package com.doramatv.app

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import com.doramatv.app.data.DoramasiaApi
import com.doramatv.app.data.Prefs
import com.doramatv.app.util.ImageLoader

class DoramaApp : Application() {

    lateinit var prefs: Prefs
        private set
    lateinit var api: DoramasiaApi
        private set
    lateinit var imageLoader: ImageLoader
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        prefs = Prefs(this)

        // Phase 4: Auto-enable ultra-light mode once on low-RAM TV Boxes (<= 1.6 GB RAM)
        if (!prefs.lowRamAutoChecked) {
            val am = getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            if (am != null) {
                val mi = ActivityManager.MemoryInfo()
                am.getMemoryInfo(mi)
                val isLow = am.isLowRamDevice || mi.totalMem in 1L..(1_650L * 1024L * 1024L)
                if (isLow) prefs.lowRamMode = true
            }
            prefs.lowRamAutoChecked = true
        }

        api = DoramasiaApi(prefs)
        imageLoader = ImageLoader(this, prefs)
    }

    override fun onLowMemory() {
        super.onLowMemory()
        imageLoader.clearMemory()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_BACKGROUND) {
            imageLoader.clearMemory()
        }
    }

    companion object {
        lateinit var instance: DoramaApp
            private set
    }
}
