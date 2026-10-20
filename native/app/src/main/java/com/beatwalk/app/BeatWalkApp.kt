package com.beatwalk.app

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import dagger.hilt.android.HiltAndroidApp

@HiltAndroidApp
class BeatWalkApp : Application() {
    override fun onCreate() {
        super.onCreate()
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_SESSION, "歩行セッション", NotificationManager.IMPORTANCE_LOW).apply {
                description = "歩行テンポ計測中に表示される通知"
                setShowBadge(false)
            }
        )
    }

    companion object {
        const val CHANNEL_SESSION = "walk_session"
    }
}
