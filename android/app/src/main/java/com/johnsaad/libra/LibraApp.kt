package com.johnsaad.libra

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory

class LibraApp : Application(), ImageLoaderFactory {
    companion object { lateinit var ctx: android.content.Context }
    override fun onCreate() {
        super.onCreate()
        ctx = this
        // 1.5: the plugin guard's lists come first, so no plugin request can run before them.
        PluginGuard.init(this)
        LibraryStore.init(this)
        PluginStore.init(this)
        DeepMine.appContext = this
    }

    /** 1.5: Coil loads through the plugin guard's client; an image of a plugin (marked with its header) is checked on every hop. */
    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this).okHttpClient { PluginGuard.client }.crossfade(true).build()
}
