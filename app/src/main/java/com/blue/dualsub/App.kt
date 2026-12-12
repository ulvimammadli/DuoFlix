package com.blue.dualsub

import android.app.Application

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Meta.init(this)
        Thumbs.init(this)
        val p = Prefs(this)
        Ui.ACCENT = Ui.ACCENTS[p.accent().coerceIn(0, Ui.ACCENTS.size - 1)].second
    }
}
