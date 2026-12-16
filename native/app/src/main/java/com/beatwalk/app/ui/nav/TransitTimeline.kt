package com.beatwalk.app.ui.nav

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.filled.DirectionsBus
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Train
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.beatwalk.app.data.nav.StationExit
import com.beatwalk.app.data.nav.TransitItinerary
import com.beatwalk.app.data.nav.TransitRideLeg
import com.beatwalk.app.data.nav.TransitStop
import com.beatwalk.app.data.nav.ItineraryFare
import com.beatwalk.app.domain.nav.stopName
import kotlin.math.roundToInt

/** 縦の線の 1 区間（電車は路線の色の太線、徒歩は灰色の点線） */
private data class Seg(val color: Color, val dashed: Boolean = false)

private val WALK_COLOR = Color(0xFF9E9E9E)
private val TRANSFER_COLOR = Color(0xFFE8833A)
private val WALK_SEG = Seg(WALK_COLOR, dashed = true)

/**
 * 電車ルートの詳しい流れを、乗換案内のような時刻表形式（左に時刻、真ん中に駅の丸と路線の色の線）で表示する。
 * 徒歩 → 乗る駅 → 電車（路線・行き先・のりば・途中の駅）→ 乗り換え → 降りる駅（出口）→ 徒歩 → 目的地
 *
 * 何番線かは無料の時刻表データ（Transitous）に入っていないため、行き先から「○○方面のホーム」と案内する。
 * @param walkBeforeNote 最初の徒歩に添える説明（必要テンポなど）
 * @param expandStops 途中で止まる駅を、最初から開いて見せる
 */
@Composable
fun ItinerarySteps(
    itinerary: TransitItinerary,
    exit: StationExit?,
    walkBeforeNote: String? = null,
    expandStops: Boolean = false,
    /** 運賃（分からなければ null）。乗る駅の行に、その会社の区間の運賃を出す */
    fare: ItineraryFare? = null,
    /** 今乗っている電車の ID。最初の電車がそれなら「そのまま乗車」と出す */
    currentTripId: String? = null,
    /** 乗る路線の運行情報（遅れなど） */
    alerts: List<com.beatwalk.app.data.nav.LineAlert> = emptyList(),
) {
    val rides = itinerary.rides
    if (rides.isEmpty()) return
    Column {
        val walkBefore = itinerary.walkBefore
        if (walkBefore != null) {
            val now = System.currentTimeMillis()
            TimelineRow(
                time = if (walkBefore.startMs < now) "今すぐ" else transitClock(walkBefore.startMs),
                below = WALK_SEG,
                node = WALK_COLOR,
            ) { Text("現在地", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold) }
            TimelineRow(below = WALK_SEG) {
                IconLine(Icons.AutoMirrored.Filled.DirectionsWalk, "徒歩 ${minutes(walkBefore.endMs - walkBefore.startMs)} 分（${distance(walkBefore.distanceM)}）")
                walkBefore.entrance?.let { Note("${it}から駅に入る") }
                walkBeforeNote?.let { Note(it) }
            }
        }

        rides.forEachIndexed { k, ride ->
            val seg = Seg(lineColor(ride.color))
            if (k == 0) {
                TimelineRow(
                    time = transitClock(ride.startMs),
                    timeNote = "発",
                    above = if (walkBefore != null) WALK_SEG else null,
                    below = seg,
                    node = lineColor(ride.color),
                ) {
                    StationTitle(ride.from, ride.bus)
                    if (currentTripId != null && ride.tripId == currentTripId) {
                        Note("今乗っている電車です。この駅では降りずに、そのまま乗っていてください")
                    } else {
                        FareLine(fare, k, ride)
                    }
                }
            } else {
                val prev = rides[k - 1]
                val prevSeg = Seg(lineColor(prev.color))
                val sameStation = cleanName(prev.to.name) == cleanName(ride.from.name)
                if (sameStation) {
                    TimelineRow(
                        time = transitClock(prev.endMs),
                        timeNote = "着",
                        time2 = transitClock(ride.startMs),
                        time2Note = "発",
                        above = prevSeg,
                        below = seg,
                        node = lineColor(ride.color),
                    ) {
                        StationTitle(ride.from, ride.bus)
                        TransferNote(itinerary, k)
                        FareLine(fare, k, ride)
                    }
                } else {
                    // 駅名が変わる乗り換え（例: 秋葉原 → 岩本町）: 降りる駅・歩く・乗る駅
                    TimelineRow(time = transitClock(prev.endMs), timeNote = "着", above = prevSeg, below = WALK_SEG, node = lineColor(prev.color)) {
                        StationTitle(prev.to, prev.bus)
                    }
                    TimelineRow(below = WALK_SEG) { TransferNote(itinerary, k) }
                    TimelineRow(time = transitClock(ride.startMs), timeNote = "発", above = WALK_SEG, below = seg, node = lineColor(ride.color)) {
                        StationTitle(ride.from, ride.bus)
                        FareLine(fare, k, ride)
                    }
                }
            }
            // 電車の区間
            TimelineRow(below = seg) {
                alerts.filter { it.rideIndex == k }.forEach { AlertText(it) }
                RideInfo(ride, expandStops)
            }
        }

        // 降りる駅と出口
        val last = rides.last()
        val walkAfter = itinerary.walkAfter
        TimelineRow(
            time = transitClock(last.endMs),
            timeNote = "着",
            above = Seg(lineColor(last.color)),
            below = if (walkAfter != null) WALK_SEG else null,
            node = lineColor(last.color),
        ) {
            StationTitle(last.to, last.bus)
            if (!last.bus) ExitInfo(exit)
        }
        if (walkAfter != null) {
            TimelineRow(below = WALK_SEG) {
                IconLine(Icons.AutoMirrored.Filled.DirectionsWalk, "徒歩 ${minutes(walkAfter.endMs - walkAfter.startMs)} 分（${distance(walkAfter.distanceM)}）")
            }
            TimelineRow(time = transitClock(walkAfter.endMs), timeNote = "着", above = WALK_SEG, node = WALK_COLOR) {
                Text("目的地", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            }
        }
    }
}

/**
 * 時刻表形式の 1 行。左に時刻、真ん中に縦の線（と駅の丸）、右に内容。
 * [node] があれば駅の行（丸を描き、上は [above]、下は [below] の線）。なければ区間の行（[below] の線を通す）。
 */
@Composable
private fun TimelineRow(
    time: String? = null,
    timeNote: String? = null,
    time2: String? = null,
    time2Note: String? = null,
    above: Seg? = null,
    below: Seg? = null,
    node: Color? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val surface = MaterialTheme.colorScheme.surface
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
        Column(Modifier.width(58.dp).padding(top = 1.dp)) {
            if (time != null) TimeText(time, timeNote)
            if (time2 != null) TimeText(time2, time2Note)
        }
        Box(
            Modifier
                .width(24.dp)
                .fillMaxHeight()
                .drawBehind {
                    val cx = size.width / 2
                    val nodeY = 11.dp.toPx()
                    fun line(s: Seg, y0: Float, y1: Float) {
                        if (y1 <= y0) return
                        drawLine(
                            s.color, Offset(cx, y0), Offset(cx, y1),
                            strokeWidth = if (s.dashed) 3.dp.toPx() else 6.dp.toPx(),
                            cap = if (s.dashed) StrokeCap.Round else StrokeCap.Butt,
                            pathEffect = if (s.dashed) PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 5.dp.toPx())) else null,
                        )
                    }
                    if (node == null) {
                        below?.let { line(it, 0f, size.height) }
                    } else {
                        above?.let { line(it, 0f, nodeY) }
                        below?.let { line(it, nodeY, size.height) }
                        val r = 7.dp.toPx()
                        drawCircle(surface, radius = r, center = Offset(cx, nodeY))
                        drawCircle(node, radius = r, center = Offset(cx, nodeY), style = Stroke(width = 3.dp.toPx()))
                    }
                },
        )
        Column(
            Modifier
                .weight(1f)
                .padding(start = 8.dp, top = if (node != null) 0.dp else 6.dp, bottom = if (node != null) 8.dp else 10.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
            content = content,
        )
    }
}

@Composable
private fun TimeText(time: String, note: String?) {
    Row(verticalAlignment = Alignment.Bottom) {
        Text(time, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
        note?.let {
            Text(
                it,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 2.dp, bottom = 1.dp),
            )
        }
    }
}

/** 駅名（と駅ナンバリング「JC01」など。案内板の記号と同じなので、のりばを探す目印になる） */
@Composable
private fun StationTitle(stop: TransitStop, bus: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stopName(cleanName(stop.name), bus), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        stop.code?.let {
            Text(
                it,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(4.dp))
                    .padding(horizontal = 4.dp),
            )
        }
    }
}

/** 電車の区間: 路線・行き先・のりば・乗車時間・途中の駅 */
@Composable
private fun RideInfo(ride: TransitRideLeg, expandStops: Boolean) {
    var expanded by remember(ride, expandStops) { mutableStateOf(expandStops) }
    // 路線名の下に行き先（長くても省略せず折り返す）
    LinePill(ride)
    ride.headsign?.let {
        Text(
            "${cleanName(it)} 行き",
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
        )
    }
    platformGuide(ride)?.let { IconLine(if (ride.bus) Icons.Filled.DirectionsBus else Icons.Filled.Train, it) }
    Text(
        "乗車 ${minutes(ride.endMs - ride.startMs)} 分" + if (ride.intermediateStops > 0) "・途中 ${ride.intermediateStops} 駅" else "",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (ride.stops.isNotEmpty()) {
        Text(
            if (expanded) "途中の駅を閉じる ▲" else "途中の駅を見る ▼",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.clickable { expanded = !expanded }.padding(vertical = 2.dp),
        )
        if (expanded) {
            ride.stops.forEach { s ->
                Text(
                    "${s.arrivalMs?.let { transitClock(it) } ?: "--:--"}  ${cleanName(s.name)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 4.dp),
                )
            }
        }
    }
}

/** 乗り換え（別の路線）・同じ路線の乗り継ぎ・直通の案内 */
@Composable
private fun TransferNote(itinerary: TransitItinerary, index: Int) {
    val ride = itinerary.rides[index]
    val prev = itinerary.rides[index - 1]
    val gap = minutes(ride.startMs - prev.endMs)
    val next = stopName(cleanName(ride.from.name), ride.bus)
    val sameStation = cleanName(prev.to.name) == cleanName(ride.from.name)
    when {
        ride.interlined -> Note("そのまま乗車（直通運転で${ride.lineName}に入ります・乗り換えなし）")
        itinerary.isLineChange(index) -> Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(TRANSFER_COLOR.copy(alpha = 0.15f))
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Icon(Icons.Filled.SwapHoriz, null, Modifier.size(18.dp), tint = TRANSFER_COLOR)
                Text(
                    if (sameStation) "乗り換え ${gap} 分" else "徒歩で乗り換え ${gap} 分（${next}へ）",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    color = TRANSFER_COLOR,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                LinePill(prev)
                Text("→", style = MaterialTheme.typography.bodySmall)
                LinePill(ride)
            }
            Text(
                "${lineLabel(ride)}の" + (direction(ride)?.let { "${it}方面の" } ?: "") + "のりばへ",
                style = MaterialTheme.typography.bodySmall,
            )
        }
        else -> Note("同じ路線の電車に乗り継ぎ（${gap} 分）" + (direction(ride)?.let { "・${it}方面のホーム" } ?: ""))
    }
}

/**
 * 運賃: この駅から乗る会社の区間（同じ会社で続けて乗る分）の運賃。
 * 乗り継ぎの途中（同じ会社の 2 本目以降）では出さない
 */
@Composable
private fun FareLine(fare: ItineraryFare?, rideIndex: Int, ride: TransitRideLeg) {
    if (ride.bus) {
        Note("運賃: バスの運賃はデータにないため、乗るときに車内の表示で確認してください")
        return
    }
    val part = fare?.partStartingAt(rideIndex) ?: return
    val ic = part.icFare
    if (ic == null) {
        Note("運賃: データなし（${part.operator}）")
        return
    }
    val span = if (part.lastRide > part.firstRide) "（${part.operator}・乗り継ぎ込み）" else "（${part.operator}）"
    IconLine(
        Icons.Filled.Payments,
        "運賃 IC ${yen(ic)}" + (part.ticketFare?.let { "・きっぷ ${yen(it)}" } ?: "") + span,
    )
}

internal fun yen(v: Int): String = "%,d円".format(v)

/** 降りる駅の出口 */
@Composable
private fun ExitInfo(exit: StationExit?) {
    if (exit == null) {
        Note("出口: 駅の案内板で目的地の方向の出口を確認してください")
        return
    }
    IconLine(Icons.AutoMirrored.Filled.ExitToApp, "${exit.label}から出る", bold = true)
    Note(
        if (exit.estimated) "出口のデータがないため、目的地の方向から決めた目安です"
        else "目的地にいちばん近い出口（目安）",
    )
}

@Composable
private fun IconLine(icon: ImageVector, text: String, bold: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Icon(icon, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(text, style = MaterialTheme.typography.bodyMedium, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal)
    }
}

@Composable
private fun Note(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** 「高尾方面のホームから乗車（JC 中央線快速）」のような、のりばの案内。行き先が分からなければ null */
private fun platformGuide(ride: TransitRideLeg): String? {
    val dir = direction(ride) ?: return null
    if (ride.bus) return "${dir}行きのバスに乗る（のりばは停留所の表示で確認）"
    return "${dir}方面のホームから乗車"
}

/** 行き先から方面を取り出す。「【快速】高尾」→「高尾」、「(急行) 渋谷」→「渋谷」、「内回り」→「内回り」 */
internal fun direction(ride: TransitRideLeg): String? {
    val h = ride.headsign?.let(::cleanName) ?: return null
    val d = h.replace(Regex("【[^】]*】|\\([^)]*\\)|（[^）]*）"), "").replace("行き", "").trim()
    return d.takeIf { it.isNotEmpty() }
}

/** 路線名と路線記号（駅ナンバリングの英字）: 「小田急小田原線（OH）」 */
private fun lineLabel(ride: TransitRideLeg): String {
    val code = ride.from.code?.let { Regex("^[A-Za-z]+").find(it)?.value }
    return if (code != null) "${ride.lineName}（$code）" else ride.lineName
}

internal fun minutes(ms: Long): Int = (ms / 60_000.0).roundToInt()

internal fun distance(m: Double): String = if (m >= 1000) "%.1f km".format(m / 1000) else "${m.roundToInt()} m"
