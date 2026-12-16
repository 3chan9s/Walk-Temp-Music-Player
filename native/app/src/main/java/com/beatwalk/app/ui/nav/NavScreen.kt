package com.beatwalk.app.ui.nav

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.beatwalk.app.domain.nav.NavState
import com.beatwalk.app.domain.nav.PaceAdvice
import com.beatwalk.app.domain.nav.PaceLevel
import com.beatwalk.app.domain.nav.StrideUpdate
import com.beatwalk.app.domain.nav.TripPhase
import com.beatwalk.app.domain.nav.stationName
import com.beatwalk.app.domain.nav.stopName
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.Train
import androidx.compose.ui.text.style.TextAlign
import com.beatwalk.app.ui.nav.map.NavMap
import com.beatwalk.app.ui.theme.PaceRed
import com.beatwalk.app.ui.theme.PaceYellow
import com.beatwalk.app.ui.theme.SpotifyGreen
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneId
import kotlin.math.roundToInt

/** S-05 ナビゲーション再生画面（地図＋ペースガイド＋ミニプレイヤー）。仕様書 §4.2.4 */
@Composable
fun NavScreen(onClose: () -> Unit, onOpenPlayer: () -> Unit, vm: NavViewModel = hiltViewModel()) {
    val ui by vm.state.collectAsStateWithLifecycle()
    val nav = ui.nav
    var confirmEnd by remember { mutableStateOf(false) }
    // true: 現在地を追いかけ、進行方向（スマホの向き）を上にする。地図を触ると false になる
    var tracking by remember { mutableStateOf(true) }

    // ナビが終了したら（通知の「ナビを終了」など）画面を閉じる
    LaunchedEffect(nav.active) { if (!nav.active) onClose() }
    // 一時的なお知らせは数秒で消す
    LaunchedEffect(nav.message) {
        if (nav.message != null && !nav.arrived) {
            delay(6_000)
            vm.clearMessage()
        }
    }
    BackHandler { confirmEnd = true }

    Box(Modifier.fillMaxSize()) {
        // 全画面の地図（2 本指で回せる。ふだんは現在地を追い、進行方向が上）
        NavMap(
            modifier = Modifier.fillMaxSize(),
            myLocation = nav.myLocation,
            destination = nav.destination?.point,
            route = nav.route?.points.orEmpty(),
            followMyLocation = tracking,
            headingUp = tracking,
            onUserGesture = { tracking = false },
            // 乗車中は電車の区間を路線の色で描く
            lines = if (nav.phase == TripPhase.RIDING) itineraryMapLines(nav.trip?.itinerary, ridesOnly = true) else emptyList(),
        )

        // 上部: 戻る＋警告バナー
        Column(
            Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = { confirmEnd = true },
                    modifier = Modifier.background(MaterialTheme.colorScheme.surface.copy(alpha = 0.85f), RoundedCornerShape(50)),
                ) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "ナビを終了") }
                Text(
                    nav.destination?.name ?: "",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .padding(start = 8.dp)
                        .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.85f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }
            Banners(nav)
            // 地図を動かしたら、進行方向が上の表示に戻すボタンを出す
            if (!tracking) {
                IconButton(
                    onClick = { tracking = true },
                    modifier = Modifier
                        .align(Alignment.End)
                        .size(48.dp)
                        .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.92f), RoundedCornerShape(50)),
                ) {
                    Icon(Icons.Filled.Navigation, "進行方向を上にする", tint = SpotifyGreen)
                }
            }
        }

        // 下部: 進捗・残り・ペースゲージ・到着予想・ミニプレイヤー
        if (nav.phase == TripPhase.RIDING) {
            RidingPanel(
                ui = ui,
                onAlighted = vm::alighted,
                onPlayPause = vm::playPause,
                onNext = vm::next,
                onOpenPlayer = onOpenPlayer,
                onEnd = { confirmEnd = true },
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        } else {
            BottomPanel(
                ui = ui,
                onBoarded = vm::boarded,
                onPlayPause = vm::playPause,
                onNext = vm::next,
                onOpenPlayer = onOpenPlayer,
                onEnd = { confirmEnd = true },
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }

        if (nav.arrived) {
            ArrivedCard(nav.strideUpdate, onClose = {
                vm.stop()
                onClose()
            }, modifier = Modifier.align(Alignment.Center))
        }
    }

    if (confirmEnd) {
        AlertDialog(
            onDismissRequest = { confirmEnd = false },
            title = { Text("ナビを終了しますか？") },
            text = { Text("音楽も停止します") },
            confirmButton = {
                TextButton(onClick = {
                    confirmEnd = false
                    vm.stop()
                    onClose()
                }) { Text("終了", color = PaceRed) }
            },
            dismissButton = { TextButton(onClick = { confirmEnd = false }) { Text("続ける") } },
        )
    }
}

@Composable
private fun Banners(nav: NavState) {
    // 仕様書 §4.2.3 / §9 の警告・通知
    val plan = nav.plan
    when {
        nav.gpsLost -> Banner("GPS 信号がありません。ナビを一時停止しています", PaceRed)
        nav.paceWarning -> Banner("ペースが足りません。テンポを上げて歩きましょう", PaceRed)
        plan?.advice == PaceAdvice.OVERDUE -> Banner("到着希望時刻を過ぎています", PaceRed)
        plan?.advice == PaceAdvice.TOO_FAST -> Banner("徒歩での到着は困難です（必要 ${plan.requiredBpm.roundToInt()} BPM・あなたの早歩き ${nav.briskBpm} BPM）", PaceRed)
        plan?.advice == PaceAdvice.EARLY -> Banner("早く到着します。ゆっくり歩いて大丈夫です（60 BPM）", PaceYellow)
    }
    nav.message?.let { Banner(it, MaterialTheme.colorScheme.secondary) }
}

@Composable
private fun Banner(text: String, color: Color) {
    Text(
        text,
        color = Color.Black,
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier
            .fillMaxWidth()
            .background(color, RoundedCornerShape(10.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
    )
}

@Composable
private fun BottomPanel(
    ui: NavUiState,
    onBoarded: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onOpenPlayer: () -> Unit,
    onEnd: () -> Unit,
    modifier: Modifier,
) {
    val nav = ui.nav
    val progress = nav.progress
    val remainingM = progress?.remainingM ?: nav.route?.distanceM ?: 0.0
    val remainingSec = (nav.arrivalAtMs - System.currentTimeMillis()) / 1000.0
    Column(
        modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
            .navigationBarsPadding()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // 進捗バー（出発地〜目的地）
        Row(verticalAlignment = Alignment.CenterVertically) {
            LinearProgressIndicator(
                progress = { (progress?.fraction ?: 0.0).toFloat() },
                modifier = Modifier.weight(1f).height(8.dp).clip(RoundedCornerShape(4.dp)),
                // 左（出発地）から右（目的地）へ緑が伸びる。未到達部分は灰色、右端の点・すき間はなし
                color = SpotifyGreen,
                trackColor = MaterialTheme.colorScheme.surfaceVariant,
                gapSize = 0.dp,
                drawStopIndicator = {},
            )
            Text("  ${((progress?.fraction ?: 0.0) * 100).roundToInt()}%", fontFamily = FontFamily.Monospace)
        }

        // 電車ナビ: 乗る電車・出る出口
        val trip = nav.trip
        if (trip != null && nav.phase == TripPhase.WALK_TO_STATION) {
            val first = trip.firstRide
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Train, null, Modifier.size(20.dp), tint = lineColor(first.color))
                // 発車時刻・駅、その下に行き先（省略せず折り返す）
                Column(Modifier.weight(1f).padding(start = 6.dp)) {
                    Text(
                        (if (first.bus) "バス " else "電車 ") + "${transitClock(first.startMs)} 発車・${stopName(cleanName(first.from.name), first.bus)}",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    first.headsign?.let {
                        Text("${cleanName(it)} 行き", style = MaterialTheme.typography.bodySmall)
                    }
                }
                TextButton(onClick = onBoarded) { Text(if (first.bus) "バス停に着いた" else "駅に着いた") }
            }
        }
        if (trip != null && nav.phase == TripPhase.WALK_TO_DESTINATION && trip.exit != null) {
            Text("${stationName(cleanName(trip.lastRide.to.name))} の ${trip.exit.label}から", style = MaterialTheme.typography.bodyMedium)
        }
        // 電車ナビ: 経路の詳細（乗る電車・乗り換え・途中の駅）
        if (trip != null) {
            var showDetail by remember { mutableStateOf(false) }
            OutlinedButton(onClick = { showDetail = true }, modifier = Modifier.fillMaxWidth()) { Text("経路の詳細を見る") }
            if (showDetail) ItineraryDetailSheet(trip.itinerary, trip.exit, trip.fare, alerts = trip.alerts) { showDetail = false }
        }

        // 残り距離 / 到着希望まで / 到着予想
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Stat("残り", formatDistance(remainingM))
            Stat(
                (if (nav.phase == TripPhase.WALK_TO_STATION) "駅に着く目標 " else "到着希望 ") + formatClock(nav.arrivalAtMs),
                if (remainingSec > 0) "あと ${formatMinutes(remainingSec)}" else "過ぎています",
            )
            Stat("このペースだと", nav.etaAtMs?.let { formatClock(it) + " 着" } ?: "--")
        }

        // ペースゲージ（必要ペース vs 今のペース）
        PaceInfo(nav, ui.cadence)

        // ミニプレイヤー（タップで再生画面）
        MiniPlayer(ui, onPlayPause, onNext, onOpenPlayer)

        OutlinedButton(onClick = onEnd, modifier = Modifier.fillMaxWidth()) { Text("ナビを終了", color = PaceRed) }
    }
}

/** 乗車中: ルートの流れ・降りる駅・出口と、ミニプレイヤー（テンポ連動なし） */
@Composable
private fun RidingPanel(
    ui: NavUiState,
    onAlighted: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onOpenPlayer: () -> Unit,
    onEnd: () -> Unit,
    modifier: Modifier,
) {
    val trip = ui.nav.trip ?: return
    val last = trip.lastRide
    Column(
        modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
            .navigationBarsPadding()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("乗車中", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            "${stopName(cleanName(last.to.name), last.bus)}で降りる（${transitClock(last.endMs)} 着）",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
        )
        trip.exit?.let { Text("${it.label}から出ると目的地に近いです", style = MaterialTheme.typography.bodyMedium, color = SpotifyGreen) }
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 200.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            ItinerarySteps(trip.itinerary, trip.exit)
        }
        var showDetail by remember { mutableStateOf(false) }
        TextButton(onClick = { showDetail = true }) { Text("経路の詳細を見る（途中の駅・乗り換え）") }
        if (showDetail) ItineraryDetailSheet(trip.itinerary, trip.exit, trip.fare, alerts = trip.alerts) { showDetail = false }
        Text(
            "降りる駅の近くで止まると、自動で目的地までのナビに切り替わります",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Button(onClick = onAlighted, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = SpotifyGreen)) {
            Text("電車を降りた")
        }
        MiniPlayer(ui, onPlayPause, onNext, onOpenPlayer)
        OutlinedButton(onClick = onEnd, modifier = Modifier.fillMaxWidth()) { Text("ナビを終了", color = PaceRed) }
    }
}

@Composable
private fun Stat(label: String, value: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    }
}

/** 必要なペースと今のペース（今のペースは足りているかで色分け） */
@Composable
private fun PaceInfo(nav: NavState, cadence: Int?) {
    val plan = nav.plan ?: return
    val speed = nav.currentSpeedMpm
    val levelColor = when (nav.paceLevel) {
        PaceLevel.GOOD -> SpotifyGreen
        PaceLevel.SLIGHTLY_SLOW -> PaceYellow
        PaceLevel.SLOW -> PaceRed
        null -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                "必要 ${plan.playbackBpm.roundToInt()} BPM・分速 ${if (plan.requiredSpeedMpm.isFinite()) plan.requiredSpeedMpm.roundToInt() else "--"} m",
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                "今 " + (cadence?.let { "$it 歩/分" } ?: "--") + "・分速 " + (speed?.roundToInt() ?: "--") + " m",
                style = MaterialTheme.typography.bodyMedium,
                color = levelColor,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
private fun MiniPlayer(ui: NavUiState, onPlayPause: () -> Unit, onNext: () -> Unit, onOpenPlayer: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable(onClick = onOpenPlayer)
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        val art = ui.albumArt
        if (art != null) {
            Image(art.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.size(44.dp).clip(RoundedCornerShape(6.dp)))
        } else {
            Box(
                Modifier.size(44.dp).clip(RoundedCornerShape(6.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Filled.MusicNote, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Column(Modifier.weight(1f)) {
            Text(ui.nowPlaying?.name ?: "再生していません", maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
            Text(ui.nowPlaying?.artist.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        IconButton(onClick = onPlayPause) {
            Icon(if (ui.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow, if (ui.isPlaying) "一時停止" else "再生")
        }
        IconButton(onClick = onNext) { Icon(Icons.Filled.SkipNext, "次の曲") }
    }
}

@Composable
private fun ArrivedCard(strideUpdate: StrideUpdate?, onClose: () -> Unit, modifier: Modifier) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        modifier = modifier.padding(32.dp),
    ) {
        Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("目的地に到着しました", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            // 歩いた区間から歩幅を学習して更新した場合
            strideUpdate?.let { u ->
                val head = u.before?.let { "歩幅を更新しました: ${cm(it)} → ${cm(u.after)}" } ?: "歩幅を記録しました: ${cm(u.after)}"
                Text(
                    "$head\n（今回 ${formatDistance(u.distanceM)} の区間で ${cm(u.measured)}）",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
            Button(onClick = onClose, colors = ButtonDefaults.buttonColors(containerColor = SpotifyGreen)) { Text("ナビを閉じる") }
        }
    }
}


private fun cm(meters: Double): String = "%.1f cm".format(meters * 100)

private fun formatDistance(m: Double): String = if (m >= 1000) "%.2f km".format(m / 1000) else "${m.roundToInt()} m"

private fun formatClock(epochMs: Long): String {
    val t = Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault())
    return "%d:%02d".format(t.hour, t.minute)
}

private fun formatMinutes(sec: Double): String {
    val min = (sec / 60).roundToInt()
    return if (min >= 60) "${min / 60} 時間 ${min % 60} 分" else "$min 分"
}
