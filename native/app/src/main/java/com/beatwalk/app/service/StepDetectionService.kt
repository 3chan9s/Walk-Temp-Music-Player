package com.beatwalk.app.service

import android.Manifest
import android.app.Notification
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import com.beatwalk.app.domain.nav.NavigationEngine
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.beatwalk.app.BeatWalkApp
import com.beatwalk.app.MainActivity
import com.beatwalk.app.R
import com.beatwalk.app.data.spotify.SpotifyPlayerController
import com.beatwalk.app.domain.WalkSessionEngine
import com.beatwalk.app.domain.nav.TripPhase
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * バックグラウンド歩行検出（Foreground Service）。仕様書 §6.2
 * 画面オフ中も [WalkSessionEngine] が歩行検出と選曲を、[NavigationEngine] が GPS とペース誘導を
 * 継続できるようにプロセスを維持する。ナビ中は音・バイブなしの目立たない通知にする。
 */
@AndroidEntryPoint
class StepDetectionService : LifecycleService() {

    @Inject lateinit var engine: WalkSessionEngine
    @Inject lateinit var player: SpotifyPlayerController
    @Inject lateinit var navigation: NavigationEngine

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (intent?.action == ACTION_STOP) {
            navigation.stop()
            engine.stop()
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                buildNotification("歩行テンポを計測中", "歩き始めると音楽が始まります", navigation.state.value.active),
                foregroundTypes(),
            )
        } catch (e: Exception) {
            // 権限不足等でフォアグラウンド化できない場合も、画面表示中は計測を続ける
            Log.w(TAG, "startForeground failed", e)
        }
        engine.start()
        observeForNotification()
        return START_NOT_STICKY
    }

    private var observing = false

    private fun observeForNotification() {
        if (observing) return
        observing = true
        lifecycleScope.launch {
            combine(engine.state, player.nowPlaying, navigation.state) { s, np, nav ->
                when {
                    // ナビ中は残り距離と必要テンポを表示（音楽を止めた後も到着まで続ける）
                    // 電車ナビの乗車中は降りる駅を表示
                    nav.active && nav.phase == TripPhase.RIDING -> {
                        val title = "乗車中・" + (nav.destination?.name ?: "") +
                            (nav.trip?.lastRide?.endMs?.let { " " + formatClock(it) + " 着" } ?: "")
                        Triple(title, np?.let { "${it.name} — ${it.artist}" } ?: "", true)
                    }
                    nav.active && !nav.arrived -> {
                        val remaining = nav.progress?.remainingM ?: nav.route?.distanceM
                        val title = "ナビ中" + (remaining?.let { "・残り " + formatDistance(it) } ?: "") +
                            (nav.plan?.let { "・必要 ${it.playbackBpm.toInt()} BPM" } ?: "")
                        Triple(title, np?.let { "${it.name} — ${it.artist}" } ?: "", true)
                    }
                    !s.running -> null
                    else -> {
                    val bpm = if (s.manualMode) "${s.manualBpm} BPM（手動）" else s.cadence?.let { "$it BPM" } ?: "-- BPM"
                    val title = "$bpm ・ ${s.steps} 歩"
                    val text = np?.let { "${it.name} — ${it.artist}" } ?: if (s.walking) "選曲中…" else "静止中"
                    Triple(title, text, false)
                    }
                }
            }.distinctUntilChanged().collect { content ->
                if (content == null) {
                    ServiceCompat.stopForeground(this@StepDetectionService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                    stopSelf()
                } else if (NotificationManagerCompat.from(this@StepDetectionService).areNotificationsEnabled()) {
                    runCatching {
                        NotificationManagerCompat.from(this@StepDetectionService)
                            .notify(NOTIFICATION_ID, buildNotification(content.first, content.second, content.third))
                    }
                }
            }
        }
    }

    /** フォアグラウンドサービスの種類: 歩行検出（health）と、ナビ中は位置情報（location） */
    private fun foregroundTypes(): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return 0
        var types = 0
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE || hasPermission(Manifest.permission.ACTIVITY_RECOGNITION)) {
            types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH
        }
        if (navigation.state.value.active && hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)) {
            types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        }
        return types
    }

    private fun hasPermission(permission: String) =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    private fun formatClock(epochMs: Long): String {
        val t = java.time.Instant.ofEpochMilli(epochMs).atZone(java.time.ZoneId.systemDefault())
        return "%d:%02d".format(t.hour, t.minute)
    }

    private fun formatDistance(m: Double) = if (m >= 1000) "%.1f km".format(m / 1000) else "${m.toInt()} m"

    private fun buildNotification(title: String, text: String, navigating: Boolean): Notification {
        val openApp = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            this, 1,
            Intent(this, StepDetectionService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        // ナビ中は目立たない（最小）チャンネル
        return NotificationCompat.Builder(this, if (navigating) BeatWalkApp.CHANNEL_NAV else BeatWalkApp.CHANNEL_SESSION)
            .setSmallIcon(R.drawable.ic_stat_walk)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(openApp)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setPriority(if (navigating) NotificationCompat.PRIORITY_MIN else NotificationCompat.PRIORITY_LOW)
            .addAction(0, if (navigating) "ナビを終了" else "停止", stop)
            .build()
    }

    companion object {
        private const val TAG = "StepDetectionService"
        private const val NOTIFICATION_ID = 1001
        private const val ACTION_STOP = "com.beatwalk.app.action.STOP_SESSION"

        fun start(context: Context) {
            context.startForegroundService(Intent(context, StepDetectionService::class.java))
        }

        fun stop(context: Context) {
            context.startService(Intent(context, StepDetectionService::class.java).setAction(ACTION_STOP))
        }
    }
}
