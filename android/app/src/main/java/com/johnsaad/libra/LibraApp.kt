package com.johnsaad.libra

import android.app.Application

class LibraApp : Application() {
    companion object { lateinit var ctx: android.content.Context }
    override fun onCreate() {
        super.onCreate()
        ctx = this
        LibraryStore.init(this)
        DeepMine.appContext = this
    }
}
