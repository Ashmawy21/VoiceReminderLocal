package com.voicereminder.local

import android.app.Application
import com.voicereminder.local.di.AppContainer

class VoiceReminderApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
