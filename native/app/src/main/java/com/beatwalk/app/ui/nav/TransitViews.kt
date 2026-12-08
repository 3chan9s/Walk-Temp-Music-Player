package com.beatwalk.app.ui.nav

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.graphics.luminance
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Train
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.beatwalk.app.data.nav.StationExit
import com.beatwalk.app.data.nav.TransitItinerary
import com.beatwalk.app.data.nav.TransitRideLeg
import com.beatwalk.app.data.nav.TransitWalkLeg
import com.beatwalk.app.domain.nav.stationName
import com.beatwalk.app.ui.theme.SpotifyGreen
import java.time.Instant
import java.time.ZoneId
import kotlin.math.roundToInt

/** 電車ルートの候補一覧（タップで選ぶ） */
@Composable
fun ItineraryList(itineraries: List<TransitItinerary>, selected: Int?, onSelect: (Int) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        itineraries.forEachIndexed { i, it ->
            val isSelected = i == selected
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (isSelected) SpotifyGreen.copy(alpha = 0.15f) else MaterialTheme.colorScheme.surfaceContainerHigh)
                    .border(1.dp, if (isSelected) SpotifyGreen else Color.Transparent, RoundedCornerShape(10.dp))
                    .clickable { onSelect(i) }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "${transitClock(it.startMs)} → ${transitClock(it.endMs)}",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        "  ${minutes(it.endMs - it.startMs)} 分・乗換 ${it.transfers} 回・徒歩 ${walkMinutes(it)} 分",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                // 所要時間の内訳（徒歩は灰色、電車は路線の色）
                LegColorStrip(it, Modifier.padding(vertical = 4.dp))
                // 乗る駅 → 乗換駅 → 降りる駅
                Text(
                    stationChain(it),
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * 電車ルートの詳しい流れ（徒歩 → 駅 → 電車 → 乗換 → 降りる駅 → 出口 → 徒歩）
 * @param walkBeforeNote 最初の徒歩の行に添える説明（必要テンポなど）
 */
@Composable
fun ItinerarySteps(itinerary: TransitItinerary, exit: StationExit?, walkBeforeNote: String? = null) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val legs = itinerary.legs
        var firstWalkShown = false
        legs.forEachIndexed { i, leg ->
            when (leg) {
                is TransitWalkLeg -> {
                    val before = i == 0 || legs.subList(0, i).none { it is TransitRideLeg }
                    val after = legs.subList(i + 1, legs.size).none { it is TransitRideLeg }
                    when {
                        before && !firstWalkShown -> {
                            firstWalkShown = true
                            val walk = itinerary.walkBefore ?: leg
                            StepRow(
                                Icons.AutoMirrored.Filled.DirectionsWalk,
                                "${stationName(cleanName(walk.to.name))} まで歩く（${distance(walk.distanceM)}）",
                                walkBeforeNote,
                            )
                        }
                        before -> Unit
                        after -> {
                            if (legs.subList(0, i).lastOrNull() is TransitRideLeg) {
                                StepRow(
                                    Icons.AutoMirrored.Filled.ExitToApp,
                                    exit?.let { "${it.label}から出る" } ?: "出口の情報がありません",
                                    if (exit == null) "駅の案内板で目的地の方向の出口を確認してください" else "目的地にいちばん近い出口（目安）",
                                )
                                val walk = itinerary.walkAfter ?: leg
                                StepRow(Icons.AutoMirrored.Filled.DirectionsWalk, "目的地まで歩く（${distance(walk.distanceM)}）", null)
                            }
                        }
                        // 乗り換えの徒歩
                        else -> StepRow(Icons.Filled.SwapHoriz, "乗り換え（${minutes(leg.endMs - leg.startMs)} 分）", null)
                    }
                }
                is TransitRideLeg -> {
                    // 左に路線の色の帯（乗る駅から降りる駅まで）
                    Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.width(20.dp).fillMaxHeight(), contentAlignment = Alignment.TopCenter) {
                            Box(
                                Modifier
                                    .width(6.dp)
                                    .fillMaxHeight()
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(lineColor(leg.color)),
                            )
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                "${transitClock(leg.startMs)} ${stationName(cleanName(leg.from.name))} 発",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                LinePill(leg)
                                leg.headsign?.let {
                                    Text(
                                        "${cleanName(it)} 行き",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            Text(
                                "${transitClock(leg.endMs)} ${stationName(cleanName(leg.to.name))} 着（${minutes(leg.endMs - leg.startMs)} 分）",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }
        }
        // 降りた駅がそのまま目的地（最後に徒歩がない）
        if (legs.lastOrNull() is TransitRideLeg && exit != null) {
            StepRow(Icons.AutoMirrored.Filled.ExitToApp, "${exit.label}から出る", "目的地にいちばん近い出口（目安）")
        }
    }
}

@Composable
private fun StepRow(icon: ImageVector, title: String, note: String?) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(icon, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

/** 地図用: 電車ルートを、徒歩は灰色の点線、電車は路線の色の線で */
fun itineraryMapLines(itinerary: TransitItinerary?, ridesOnly: Boolean = false): List<com.beatwalk.app.ui.nav.map.MapLine> =
    itinerary?.legs.orEmpty().mapNotNull { leg ->
        when (leg) {
            is TransitRideLeg -> com.beatwalk.app.ui.nav.map.MapLine(leg.points, leg.color ?: DEFAULT_LINE_RGB)
            else -> if (ridesOnly) null else com.beatwalk.app.ui.nav.map.MapLine(leg.points, WALK_LINE_RGB, dashed = true)
        }
    }

private const val DEFAULT_LINE_RGB = 0x5C6BC0
private const val WALK_LINE_RGB = 0x757575

/** 路線の色（データに色がなければ青紫） */
fun lineColor(color: Int?): Color = color?.let { Color(0xFF000000 or it.toLong()) } ?: DEFAULT_LINE_COLOR

private val DEFAULT_LINE_COLOR = Color(0xFF5C6BC0)

/** 路線名を路線の色の札で表示（文字色は背景の明るさで白／黒） */
@Composable
fun LinePill(leg: TransitRideLeg) {
    val bg = lineColor(leg.color)
    Text(
        leg.lineName,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.Bold,
        color = if (bg.luminance() > 0.5f) Color.Black else Color.White,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(bg)
            .padding(horizontal = 6.dp, vertical = 1.dp),
    )
}

/** ルートの内訳を、所要時間に比例した色の帯で表示（徒歩は灰色、電車は路線の色） */
@Composable
fun LegColorStrip(itinerary: TransitItinerary, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        itinerary.legs.forEach { leg ->
            val w = (leg.endMs - leg.startMs).coerceAtLeast(30_000L).toFloat()
            Box(
                Modifier
                    .weight(w)
                    .fillMaxHeight()
                    .background(if (leg is TransitRideLeg) lineColor(leg.color) else MaterialTheme.colorScheme.outlineVariant),
            )
        }
    }
}

/** 例: 「東京 → 秋葉原（乗換）→ 新宿」 */
fun stationChain(it: TransitItinerary): String {
    val rides = it.rides
    if (rides.isEmpty()) return ""
    val names = buildList {
        add(cleanName(rides.first().from.name))
        rides.dropLast(1).forEach { r -> add(cleanName(r.to.name) + "（乗換）") }
        add(cleanName(rides.last().to.name))
    }
    return names.joinToString(" → ")
}

/** 時刻表データの出典（Transitous の利用条件） */
@Composable
fun TransitAttribution() {
    Text(
        "時刻表: Transitous（transitous.org/sources）・何両目に乗るとよいかは無料のデータにないため表示できません",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/**
 * 駅名・行き先から英語の併記を除く。
 * 例: 「(急行 Express) 渋谷 Shibuya」→「(急行) 渋谷」、「新宿 Shinjuku」→「新宿」
 */
fun cleanName(text: String): String {
    val cleaned = text
        .replace(Regex("""\s+[A-Za-z][A-Za-z.'’\- ]*(?=\)|$)"""), "")
        .trim()
    return cleaned.ifEmpty { text }
}

fun transitClock(epochMs: Long): String {
    val t = Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault())
    return "%d:%02d".format(t.hour, t.minute)
}

private fun minutes(ms: Long): Int = (ms / 60_000.0).roundToInt()

private fun walkMinutes(it: TransitItinerary): Int =
    minutes(it.legs.filterIsInstance<TransitWalkLeg>().sumOf { w -> w.endMs - w.startMs })

private fun distance(m: Double): String = if (m >= 1000) "%.1f km".format(m / 1000) else "${m.roundToInt()} m"
