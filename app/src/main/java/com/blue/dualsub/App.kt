package com.blue.dualsub

import android.app.Application

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Meta.init(this)
        Thumbs.init(this)
    }
}
