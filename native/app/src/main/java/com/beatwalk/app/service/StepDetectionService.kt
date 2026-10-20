package com.beatwalk.app.service

import android.app.Notification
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
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * バックグラウンド歩行検出（Foreground Service）。仕様書 §6.2
 * 画面オフ中も [WalkSessionEngine] が歩行検出と選曲を継続できるようにプロセスを維持する。
 */
@AndroidEntryPoint
class StepDetectionService : LifecycleService() {

    @Inject lateinit var engine: WalkSessionEngine
    @Inject lateinit var player: SpotifyPlayerController

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (intent?.action == ACTION_STOP) {
            engine.stop()
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                buildNotification("歩行テンポを計測中", "歩き始めると音楽が始まります"),
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH else 0,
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
            combine(engine.state, player.nowPlaying) { s, np ->
                if (!s.running) null
                else {
                    val bpm = if (s.manualMode) "${s.manualBpm} BPM（手動）" else s.cadence?.let { "$it BPM" } ?: "-- BPM"
                    val title = "$bpm ・ ${s.steps} 歩"
                    val text = np?.let { "${it.name} — ${it.artist}" } ?: if (s.walking) "選曲中…" else "静止中"
                    title to text
                }
            }.distinctUntilChanged().collect { content ->
                if (content == null) {
                    ServiceCompat.stopForeground(this@StepDetectionService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                    stopSelf()
                } else if (NotificationManagerCompat.from(this@StepDetectionService).areNotificationsEnabled()) {
                    runCatching {
                        NotificationManagerCompat.from(this@StepDetectionService)
                            .notify(NOTIFICATION_ID, buildNotification(content.first, content.second))
                    }
                }
            }
        }
    }

    private fun buildNotification(title: String, text: String): Notification {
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
        return NotificationCompat.Builder(this, BeatWalkApp.CHANNEL_SESSION)
            .setSmallIcon(R.drawable.ic_stat_walk)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(openApp)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, "停止", stop)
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
