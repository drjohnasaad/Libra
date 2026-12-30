package com.johnsaad.libra

import android.app.Application

class LibraApp : Application() {
    override fun onCreate() {
        super.onCreate()
        LibraryStore.init(this)
        DeepMine.appContext = this
    }
}
