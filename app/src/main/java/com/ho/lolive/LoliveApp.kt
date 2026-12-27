package com.ho.lolive

import android.app.Application
import androidx.appcompat.app.AppCompatDelegate
import dagger.hilt.android.HiltAndroidApp

@HiltAndroidApp
class LoliveApp : Application() {
    override fun onCreate() {
        super.onCreate()
        val mode = getSharedPreferences("appearance", MODE_PRIVATE)
            .getInt("mode", AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)
        AppCompatDelegate.setDefaultNightMode(mode)
    }
}
