package com.beatwalk.app.ui.bpm

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.beatwalk.app.data.spotify.RemoteState
import com.beatwalk.app.domain.CadenceEstimator
import com.beatwalk.app.ui.common.BackTopBar
import com.beatwalk.app.ui.theme.PaceRed
import com.beatwalk.app.ui.theme.PaceYellow
import com.beatwalk.app.ui.theme.SpotifyGreen
import kotlinx.coroutines.launch
import kotlin.math.abs
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.mutableLongStateOf
import com.beatwalk.app.data.spotify.NowPlaying
import kotlinx.coroutines.delay
import kotlin.math.roundToInt
import androidx.compose.ui.text.style.TextAlign

/** S-03 BPM 連動再生画面。仕様書 §4.1.3 */
@Composable
fun BpmScreen(
    onBack: () -> Unit,
    onOpenPlaylists: () -> Unit,
    /** メイン画面の中に出す（上のバーはメイン画面のものを使う） */
    embedded: Boolean = false,
    vm: BpmViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val ui by vm.state.collectAsStateWithLifecycle()
    val s = ui.session
    val snackbar = remember { SnackbarHostState() }
    var shownSensorError by rememberSaveable { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) { vm.messages.collect { snackbar.showSnackbar(it) } }

    // 画面が見えている間は再生前でも歩行テンポを計測する（再生ボタンを押した瞬間のテンポで選曲するため）
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> vm.setScreenVisible(true)
                Lifecycle.Event.ON_STOP -> vm.setScreenVisible(false)
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            vm.setScreenVisible(false)
        }
    }

    fun hasActivityPermission() = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACTIVITY_RECOGNITION) == PackageManager.PERMISSION_GRANTED

    // 歩行検出の権限が未許可なら先に要求し、結果に応じて再生/次の曲の操作を続ける
    var pendingAction by remember { mutableStateOf<((Boolean) -> Unit)?>(null) }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        pendingAction?.invoke(granted)
        pendingAction = null
    }
    fun withActivityPermission(action: (Boolean) -> Unit) {
        if (s.running || hasActivityPermission()) {
            action(true)
        } else {
            pendingAction = action
            permissionLauncher.launch(Manifest.permission.ACTIVITY_RECOGNITION)
        }
    }

    Scaffold(
        topBar = {
            if (!embedded) BackTopBar("BPM 連動", onBack = onBack) {
                IconButton(onClick = onOpenPlaylists) { Icon(Icons.Filled.LibraryMusic, contentDescription = "プレイリスト管理") }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
        contentWindowInsets = if (embedded) com.beatwalk.app.ui.home.NoInsets else androidx.compose.material3.ScaffoldDefaults.contentWindowInsets,
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (ui.remote is RemoteState.Error) {
                Text(
                    (ui.remote as RemoteState.Error).message,
                    color = PaceRed,
                    style = MaterialTheme.typography.bodySmall,
                )
            }

            PulseBpm(bpm = ui.currentBpm, pulse = s.stepPulse, active = s.walking || (s.running && s.manualMode))

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                Stat("歩数", "${s.steps}")
                Stat("目標 BPM", ui.trackBpm?.let { "%.0f".format(it) } ?: "--")
                val diff = ui.bpmDiff
                Stat(
                    "BPM 差分",
                    diff?.let { if (it > 0) "+$it" else "$it" } ?: "--",
                    color = when {
                        diff == null -> MaterialTheme.colorScheme.onSurface
                        abs(diff) <= 5 -> SpotifyGreen
                        abs(diff) < 7 -> PaceYellow
                        else -> PaceRed
                    },
                )
            }
            Text(
                when {
                    !s.running && s.walking && s.cadence != null ->
                        "今の歩くテンポは ${s.cadence} BPM。再生ボタンを押すと、このテンポに合う曲が流れます"
                    !s.running -> "歩きながら再生ボタンを押すと、その時のテンポに合う曲が流れます"
                    s.manualMode -> "手動 BPM モード"
                    s.autoPaused -> "立ち止まったため一時停止しています（歩き出すと再開）"
                    s.provisional -> "仮のテンポ（${s.selectionBpm?.roundToInt() ?: "--"} BPM）で再生中。歩き始めるとテンポに合う曲に切り替わります"
                    s.walking -> if (s.lastSelectionInRange) "歩くテンポに合わせて再生中" else "±5 BPM の曲がないため最も近い曲を再生中"
                    else -> "歩き始めるとテンポを計測します"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )

            NowPlayingCard(ui, onSeek = vm::seekTo)

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = vm::previous) { Icon(Icons.Filled.SkipPrevious, "前の曲", Modifier.size(36.dp)) }
                FilledIconButton(
                    onClick = { withActivityPermission { vm.onPlayPause(canRunForegroundService = it) } },
                    modifier = Modifier.size(64.dp),
                ) {
                    val playing = ui.isPlaying
                    Icon(if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, if (playing) "一時停止" else "再生", Modifier.size(36.dp))
                }
                IconButton(onClick = { withActivityPermission { vm.next(canRunForegroundService = it) } }) { Icon(Icons.Filled.SkipNext, "次の曲", Modifier.size(36.dp)) }
            }

            ManualModeCard(
                manual = s.manualMode,
                bpm = s.manualBpm,
                onManualChange = vm::setManualMode,
                onBpmChange = vm::setManualBpm,
            )

            Spacer(Modifier.size(8.dp))
        }
    }

    // 仕様書 §9 センサー利用不可: エラーダイアログを出して手動入力モードへ
    val sensorError = s.sensorError
    if (sensorError != null && sensorError != shownSensorError) {
        AlertDialog(
            onDismissRequest = { shownSensorError = sensorError },
            title = { Text("センサーを利用できません") },
            text = { Text("$sensorError\nBPM 手動入力モードに切り替えました。スライダーで BPM を指定してください。") },
            confirmButton = { TextButton(onClick = { shownSensorError = sensorError }) { Text("OK") } },
        )
    }
}

/** 大型デジタル BPM 表示 + 歩行ピーク同期パルス */
@Composable
private fun PulseBpm(bpm: Int?, pulse: Long, active: Boolean) {
    val ring = remember { Animatable(0f) }
    LaunchedEffect(pulse) {
        if (pulse > 0) {
            ring.snapTo(0f)
            launch { ring.animateTo(1f, tween(600, easing = FastOutSlowInEasing)) }
        }
    }
    val color = if (active) SpotifyGreen else MaterialTheme.colorScheme.onSurfaceVariant
    Box(Modifier.size(240.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val base = size.minDimension / 2 * 0.72f
            drawCircle(color.copy(alpha = 0.25f), radius = base, style = Stroke(width = 6.dp.toPx()))
            if (active && ring.value in 0.001f..0.999f) {
                drawCircle(
                    color.copy(alpha = 1f - ring.value),
                    radius = base + (size.minDimension / 2 - base) * ring.value,
                    style = Stroke(width = (8 * (1 - ring.value) + 1).dp.toPx()),
                )
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                bpm?.toString() ?: "--",
                fontSize = 80.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
                color = if (bpm != null) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text("BPM（歩/分）", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun Stat(label: String, value: String, color: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onSurface) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold, color = color, fontFamily = FontFamily.Monospace)
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun NowPlayingCard(ui: BpmUiState, onSeek: (Long) -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        modifier = Modifier.fillMaxWidth(),
    ) {
      Column {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            val art = ui.albumArt
            if (art != null) {
                Image(
                    art.asImageBitmap(), contentDescription = "アルバムアート",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(72.dp).clip(RoundedCornerShape(8.dp)),
                )
            } else {
                Box(
                    Modifier.size(72.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Filled.MusicNote, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            Column(Modifier.weight(1f)) {
                val np = ui.nowPlaying
                Text(np?.name ?: "再生していません", style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(np?.artist.orEmpty(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (np != null) {
                    Text(
                        ui.trackBpm?.let { "曲 BPM %.0f".format(it) } ?: "BPM 未登録の曲",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        ui.nowPlaying?.let { np -> SeekBar(np, onSeek, Modifier.padding(start = 12.dp, end = 12.dp, bottom = 8.dp)) }
      }
    }
}

/** 再生バー: 経過時間・残り時間を表示し、ドラッグで巻き戻し・早送りする */
@Composable
private fun SeekBar(np: NowPlaying, onSeek: (Long) -> Unit, modifier: Modifier = Modifier) {
    val duration = np.durationMs.coerceAtLeast(1L)
    // 再生中は 0.5 秒ごとに位置を進める（Spotify からの通知は曲の切替・操作時のみ届くため）
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(np.isPaused, np.receivedAt) {
        while (!np.isPaused) {
            now = System.currentTimeMillis()
            delay(500)
        }
        now = System.currentTimeMillis()
    }
    // ドラッグ中の位置（0..1）と、離した後 Spotify から新しい位置が届くまでの目標位置
    var dragging by remember(np.uri) { mutableStateOf<Float?>(null) }
    var seekTarget by remember(np.uri) { mutableStateOf<Long?>(null) }
    LaunchedEffect(np.receivedAt) { seekTarget = null }

    val playedMs = when {
        dragging != null -> (dragging!! * duration).toLong()
        seekTarget != null -> seekTarget!!
        else -> np.estimatedPositionMs(now).coerceIn(0L, duration)
    }
    Column(modifier) {
        Slider(
            value = playedMs.toFloat() / duration,
            onValueChange = { dragging = it },
            onValueChangeFinished = {
                dragging?.let { fraction ->
                    val target = (fraction * duration).toLong()
                    seekTarget = target
                    onSeek(target)
                }
                dragging = null
            },
            modifier = Modifier.fillMaxWidth().height(28.dp),
        )
        Row(Modifier.fillMaxWidth()) {
            Text(formatTime(playedMs), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.weight(1f))
            Text("-" + formatTime(duration - playedMs), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private fun formatTime(ms: Long): String {
    val total = (ms.coerceAtLeast(0L) / 1000).toInt()
    return "%d:%02d".format(total / 60, total % 60)
}

@Composable
private fun ManualModeCard(manual: Boolean, bpm: Int, onManualChange: (Boolean) -> Unit, onBpmChange: (Int) -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("BPM 手動入力", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "センサーを使わずに指定 BPM で選曲します",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = manual, onCheckedChange = onManualChange)
            }
            if (manual) {
                Text("$bpm BPM", fontFamily = FontFamily.Monospace)
                Slider(
                    value = bpm.toFloat(),
                    onValueChange = { onBpmChange(it.toInt()) },
                    valueRange = CadenceEstimator.MIN_BPM.toFloat()..CadenceEstimator.MAX_BPM.toFloat(),
                )
            }
        }
    }
}
