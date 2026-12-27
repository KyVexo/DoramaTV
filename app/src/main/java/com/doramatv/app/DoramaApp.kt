package com.doramatv.app

import android.app.Application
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
