package com.beatwalk.app

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import org.conscrypt.Conscrypt
import java.security.Security
import dagger.hilt.android.HiltAndroidApp

@HiltAndroidApp
class BeatWalkApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // Android 9 以下は TLS 1.3 に対応していないため、Conscrypt を最優先の暗号プロバイダーにする
        //（徒歩ルートのサーバーが TLS 1.3 のみ。OkHttp は自動で Conscrypt を使う）
        Security.insertProviderAt(Conscrypt.newProvider(), 1)
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_SESSION, "歩行セッション", NotificationManager.IMPORTANCE_LOW).apply {
                description = "歩行テンポ計測中に表示される通知"
                setShowBadge(false)
            }
        )
        // ナビ中の通知は音・バイブなしで最小表示（目立たないように）
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_NAV, "ナビゲーション", NotificationManager.IMPORTANCE_MIN).apply {
                description = "ナビゲーション中に表示される目立たない通知"
                setShowBadge(false)
            }
        )
    }

    companion object {
        const val CHANNEL_SESSION = "walk_session"
        const val CHANNEL_NAV = "navigation"
    }
}
