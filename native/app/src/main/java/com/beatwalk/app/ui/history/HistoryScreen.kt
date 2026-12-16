package com.beatwalk.app.ui.history

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Train
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.beatwalk.app.data.calibration.BriskTempoRepository
import com.beatwalk.app.data.local.TopTrackRow
import com.beatwalk.app.data.local.WalkHistoryDao
import com.beatwalk.app.data.local.WalkMode
import com.beatwalk.app.data.local.WalkSessionEntity
import com.beatwalk.app.domain.history.HistoryStats
import com.beatwalk.app.domain.history.HistorySummary
import com.beatwalk.app.domain.history.StatsPeriod
import com.beatwalk.app.ui.common.BackTopBar
import com.beatwalk.app.ui.theme.PaceRed
import com.beatwalk.app.ui.theme.SpotifyGreen
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import kotlin.math.roundToInt

data class HistoryUi(
    val period: StatsPeriod = StatsPeriod.WEEK,
    val summary: HistorySummary? = null,
    val sessions: List<WalkSessionEntity> = emptyList(),
    val topTracks: List<TopTrackRow> = emptyList(),
    val briskBpm: Int? = null,
    val briskLearned: Boolean = false,
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class HistoryViewModel @Inject constructor(
    private val dao: WalkHistoryDao,
    private val brisk: BriskTempoRepository,
) : ViewModel() {
    private val period = MutableStateFlow(StatsPeriod.WEEK)
    private val briskState = MutableStateFlow<Pair<Int, Boolean>?>(null)

    init {
        viewModelScope.launch { briskState.value = brisk.briskBpm() }
    }

    val ui = combine(
        period,
        dao.observeAll(),
        period.flatMapLatest { p -> dao.observeTopTracks(since(p)) },
        briskState,
    ) { p, all, top, b ->
        val now = System.currentTimeMillis()
        HistoryUi(
            period = p,
            summary = HistoryStats.summarize(all, p, now),
            sessions = all,
            topTracks = top,
            briskBpm = b?.first,
            briskLearned = b?.second ?: false,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HistoryUi())

    fun setPeriod(p: StatsPeriod) { period.value = p }

    fun delete(id: Long) = viewModelScope.launch { dao.delete(id) }

    private fun since(p: StatsPeriod): Long = when (p) {
        StatsPeriod.WEEK -> System.currentTimeMillis() - 7 * DAY_MS
        StatsPeriod.MONTH -> System.currentTimeMillis() - 30 * DAY_MS
        StatsPeriod.ALL -> 0L
    }

    private companion object { const val DAY_MS = 24 * 60 * 60 * 1000L }
}

/** 歩いた記録と統計 */
@Composable
fun HistoryScreen(onBack: () -> Unit, vm: HistoryViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsState()
    var deleting by remember { mutableStateOf<WalkSessionEntity?>(null) }

    Scaffold(topBar = { BackTopBar("履歴・統計", onBack) }) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatsPeriod.entries.forEach { p ->
                        FilterChip(selected = ui.period == p, onClick = { vm.setPeriod(p) }, label = { Text(p.label) })
                    }
                }
            }
            ui.summary?.let { s ->
                item { SummaryTiles(s) }
                item { WalkingChart(s) }
                item { TempoCard(s, ui.briskBpm, ui.briskLearned) }
            }
            if (ui.topTracks.isNotEmpty()) item { TopTracksCard(ui.topTracks) }
            item {
                Text("記録", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }
            if (ui.sessions.isEmpty()) {
                item {
                    Text(
                        "まだ記録がありません。BPM 連動やナビで 1 分以上歩くと、ここに残ります。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            items(ui.sessions, key = { it.id }) { s -> SessionRow(s, onDelete = { deleting = s }) }
        }
    }

    deleting?.let { s ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("この記録を消しますか？") },
            text = { Text("${dateTime(s.startedAt)} の記録を消します。元には戻せません。") },
            confirmButton = { TextButton(onClick = { vm.delete(s.id); deleting = null }) { Text("消す", color = PaceRed) } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("やめる") } },
        )
    }
}

@Composable
private fun SummaryTiles(s: HistorySummary) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Tile("歩いた時間", duration(s.walkingMs), Modifier.weight(1f))
            Tile("距離（目安）", distance(s.distanceM), Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Tile("歩数", "%,d 歩".format(s.steps), Modifier.weight(1f))
            Tile("回数", "${s.sessions} 回", Modifier.weight(1f))
        }
    }
}

@Composable
private fun Tile(label: String, value: String, modifier: Modifier = Modifier) {
    Card(modifier) {
        Column(Modifier.padding(12.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        }
    }
}

/** 歩いた時間の棒グラフ（1 系列なので凡例なし。棒を押すとその値を出す） */
@Composable
private fun WalkingChart(s: HistorySummary) {
    var selected by remember(s.bars) { mutableStateOf<Int?>(null) }
    val maxMin = s.bars.maxOfOrNull { it.walkingMin } ?: 0.0
    val grid = MaterialTheme.colorScheme.outlineVariant
    val empty = MaterialTheme.colorScheme.surfaceVariant
    Card {
        Column(Modifier.padding(12.dp)) {
            Text("歩いた時間（${s.barUnit}）", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            val shown = selected?.let { s.bars.getOrNull(it) } ?: s.bars.maxByOrNull { it.walkingMin }?.takeIf { it.walkingMin > 0 }
            Text(
                shown?.let { "${it.label}：${it.walkingMin.roundToInt()} 分" + if (selected == null) "（いちばん長い）" else "" } ?: "この期間はまだ歩いていません",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            Box(Modifier.fillMaxWidth().height(120.dp)) {
                Canvas(
                    Modifier.fillMaxSize().pointerInput(s.bars) {
                        detectBarTaps(s.bars.size) { i -> selected = if (selected == i) null else i }
                    },
                ) {
                    val n = s.bars.size.coerceAtLeast(1)
                    val gap = 2.dp.toPx()
                    val slot = size.width / n
                    val barW = (slot - gap).coerceAtLeast(1f)
                    // 基準線
                    drawLine(grid, Offset(0f, size.height), Offset(size.width, size.height), strokeWidth = 1.dp.toPx())
                    s.bars.forEachIndexed { i, b ->
                        val x = i * slot + gap / 2
                        val h = if (maxMin > 0) (b.walkingMin / maxMin * (size.height - 4.dp.toPx())).toFloat() else 0f
                        val color = when {
                            b.walkingMin <= 0 -> empty
                            selected == null || selected == i -> SpotifyGreen
                            else -> SpotifyGreen.copy(alpha = 0.45f)
                        }
                        val hh = if (b.walkingMin <= 0) 2.dp.toPx() else h.coerceAtLeast(3.dp.toPx())
                        // 上の角だけ丸める（下は基準線に付ける）
                        val r = minOf(4.dp.toPx(), barW / 2)
                        drawRoundRect(color, Offset(x, size.height - hh), Size(barW, hh), CornerRadius(r, r))
                        if (hh > r) drawRect(color, Offset(x, size.height - r), Size(barW, r))
                        if (selected == i) {
                            drawRoundRect(
                                Color.Transparent, Offset(x, size.height - hh), Size(barW, hh), CornerRadius(r, r),
                                style = Stroke(1.dp.toPx()),
                            )
                        }
                    }
                }
            }
            // 横軸の目盛り（多いときは間引く）
            val step = when {
                s.bars.size <= 12 -> 1
                else -> 5
            }
            Row(Modifier.fillMaxWidth()) {
                s.bars.forEachIndexed { i, b ->
                    Text(
                        if (i % step == 0 || i == s.bars.lastIndex) b.label else "",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

private suspend fun androidx.compose.ui.input.pointer.PointerInputScope.detectBarTaps(n: Int, onTap: (Int) -> Unit) {
    detectTapGestures { pos ->
        if (n > 0) onTap((pos.x / (size.width.toFloat() / n)).toInt().coerceIn(0, n - 1))
    }
}

@Composable
private fun TempoCard(s: HistorySummary, brisk: Int?, learned: Boolean) {
    Card {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("テンポ", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text("平均の歩くテンポ：${s.avgBpm?.let { "${it.roundToInt()} BPM" } ?: "—"}", style = MaterialTheme.typography.bodyMedium)
            if (brisk != null) {
                Text(
                    "あなたの早歩きのテンポ：$brisk BPM" + if (learned) "（歩いた記録から）" else "（目安）",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            if (s.navArrived > 0) {
                Text(
                    "ナビで到着時刻に間に合った：${s.navOnTime} / ${s.navArrived} 回（${(s.navOnTime * 100.0 / s.navArrived).roundToInt()}%）",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}

@Composable
private fun TopTracksCard(tracks: List<TopTrackRow>) {
    Card {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("よく流れた曲", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            tracks.forEachIndexed { i, t ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${i + 1}", style = MaterialTheme.typography.titleSmall, modifier = Modifier.width(24.dp))
                    Column(Modifier.weight(1f)) {
                        Text(t.name, style = MaterialTheme.typography.bodyMedium)
                        Text(t.artist, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text("${t.plays} 回", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun SessionRow(s: WalkSessionEntity, onDelete: () -> Unit) {
    Card {
        Row(Modifier.padding(start = 12.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(
                when (s.mode) {
                    WalkMode.BPM -> Icons.Filled.GraphicEq
                    WalkMode.NAV -> Icons.Filled.Map
                    WalkMode.TRANSIT -> Icons.Filled.Train
                },
                null,
                tint = SpotifyGreen,
                modifier = Modifier.size(24.dp),
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    dateTime(s.startedAt) + "・" + when (s.mode) {
                        WalkMode.BPM -> "BPM 連動"
                        WalkMode.NAV -> "徒歩ナビ"
                        WalkMode.TRANSIT -> "電車ナビ"
                    },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                )
                s.destination?.let { Text("→ $it", style = MaterialTheme.typography.bodyMedium) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.AutoMirrored.Filled.DirectionsWalk, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        " ${duration(s.walkingMs)}・${"%,d".format(s.steps)} 歩・${distance(s.distanceM)}" +
                            (s.avgBpm?.let { "・平均 ${it.roundToInt()} BPM" } ?: ""),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                arrivalText(s)?.let { (text, ok) ->
                    Text(text, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, color = if (ok) SpotifyGreen else PaceRed)
                }
            }
            IconButton(onClick = onDelete) { Icon(Icons.Filled.Delete, "この記録を消す", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

private fun arrivalText(s: WalkSessionEntity): Pair<String, Boolean>? {
    val target = s.targetArrivalAt ?: return null
    val arrived = s.arrivedAt ?: return if (s.mode == WalkMode.BPM) null else "目的地に着く前に終了" to false
    val diffMin = ((arrived - target) / 60_000.0).roundToInt()
    return if (HistoryStats.onTime(s) == true) {
        ("${clock(arrived)} 着・間に合った" + if (diffMin < 0) "（${-diffMin} 分前）" else "") to true
    } else {
        "${clock(arrived)} 着・$diffMin 分遅れ" to false
    }
}

private val DATE_TIME = DateTimeFormatter.ofPattern("M/d（E） H:mm", java.util.Locale.JAPANESE)
private val CLOCK = DateTimeFormatter.ofPattern("H:mm")
private fun dateTime(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(DATE_TIME)
private fun clock(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(CLOCK)

private fun duration(ms: Long): String {
    val min = (ms / 60_000.0).roundToInt()
    return if (min >= 60) "${min / 60} 時間 ${min % 60} 分" else "$min 分"
}

private fun distance(m: Double): String = if (m >= 1000) "%.1f km".format(m / 1000) else "${m.roundToInt()} m"
