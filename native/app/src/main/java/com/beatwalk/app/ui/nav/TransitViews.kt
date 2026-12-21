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
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.material.icons.filled.DirectionsBus
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.text.withStyle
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
fun ItineraryList(
    itineraries: List<TransitItinerary>,
    selected: Int?,
    onSelect: (Int) -> Unit,
    /** 普通に歩くと間に合わない便なら、間に合う早歩きのテンポ（BPM）。もう間に合わない便は MISSED */
    hurryBpm: (TransitItinerary) -> Int? = { null },
    /** 「詳細」を押したとき（null なら出さない） */
    onDetail: ((Int) -> Unit)? = null,
    /** 候補ごとの運賃（候補の番号 → 運賃） */
    fares: Map<Int, com.beatwalk.app.data.nav.ItineraryFare> = emptyMap(),
    /** 候補ごとの運行情報（遅れなど） */
    alerts: Map<Int, List<com.beatwalk.app.data.nav.LineAlert>> = emptyMap(),
    /** 今乗っている電車の ID（乗っていなければ null） */
    currentTripId: String? = null,
) {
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
                // いちばん上: 歩き出す時刻（＝出発時刻）。今乗っている電車のままなら、そのこと
                val walk = it.walkBefore
                val hurry = hurryBpm(it)
                val stayOn = currentTripId != null && it.rides.firstOrNull()?.tripId == currentTripId
                if (stayOn) {
                    Text(
                        "🚃 今乗っている電車のまま",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = SpotifyGreen,
                    )
                } else if (walk != null) {
                    val walkMin = minutes(walk.endMs - walk.startMs)
                    when {
                        hurry == MISSED -> IconLine(
                            Icons.AutoMirrored.Filled.DirectionsWalk, MaterialTheme.colorScheme.error,
                            "この便にはもう間に合いません", MaterialTheme.typography.bodyMedium, MaterialTheme.colorScheme.error,
                            "（駅まで徒歩 ${walkMin} 分）",
                        )
                        hurry != null -> IconLine(
                            Icons.AutoMirrored.Filled.DirectionsWalk, HURRY_COLOR,
                            "今すぐ早歩き ${hurry} BPM で間に合う", MaterialTheme.typography.bodyMedium, HURRY_COLOR,
                            "（普通に歩くと ${walkMin} 分）",
                        )
                        else -> IconLine(
                            Icons.AutoMirrored.Filled.DirectionsWalk, MaterialTheme.colorScheme.onSurfaceVariant,
                            "${transitClock(walk.startMs)} 歩き出す", MaterialTheme.typography.titleSmall, null,
                            "（駅まで徒歩 ${walkMin} 分${walk.entrance?.let { e -> "・$e" } ?: ""}）",
                        )
                    }
                }
                // 大きく: 電車の発車 → 電車の到着（降りる駅）
                val first = it.rides.firstOrNull()
                val last = it.rides.lastOrNull()
                IconLine(
                    if (first?.bus == true) Icons.Filled.DirectionsBus else Icons.Filled.Train, lineColor(first?.color),
                    "${first?.let { r -> transitClock(r.startMs) } ?: "--"} 発 → ${last?.let { r -> transitClock(r.endMs) } ?: "--"} 着",
                    MaterialTheme.typography.titleMedium, null,
                    if (first != null && last != null) "（${if (it.rides.all { r -> r.bus }) "バス" else "電車"} ${minutes(last.endMs - first.startMs)} 分）" else null,
                )
                // 降りてから歩く時間と、目的地に着く時刻
                if (last != null) {
                    val walkAfterMin = minutes(it.endMs - last.endMs)
                    Row(verticalAlignment = Alignment.Top) {
                        Icon(Icons.AutoMirrored.Filled.DirectionsWalk, null, Modifier.padding(top = 1.dp).size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            androidx.compose.ui.text.buildAnnotatedString {
                                append(if (walkAfterMin > 0) " 降りて徒歩 ${walkAfterMin} 分 → " else " 駅が目的地 → ")
                                withStyle(MaterialTheme.typography.titleSmall.toSpanStyle().copy(fontWeight = FontWeight.Bold)) {
                                    append("目的地 ${transitClock(it.endMs)} 着")
                                }
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                Text(
                    "乗換 ${it.transfers} 回・全体 ${minutes(it.endMs - it.startMs)} 分" + (fareSummary(it, fares[i])?.let { f -> "・$f" } ?: ""),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                // 遅れ・運転見合わせなど（ふだんと違うときだけ）
                alerts[i].orEmpty().forEach { a -> AlertText(a) }
                // 所要時間の内訳（徒歩は灰色、電車は路線の色）
                LegColorStrip(it, Modifier.padding(vertical = 4.dp))
                // 乗る駅 → 乗換駅 → 降りる駅、右に「詳細」
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stationChain(it),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                    )
                    if (onDetail != null) {
                        TextButton(onClick = { onDetail(i) }) { Text("詳細") }
                    }
                }
            }
        }
    }
}

/** 経路の詳細（画面いっぱいのシート）。ナビの開始前・ナビ中のどちらからも開ける */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ItineraryDetailSheet(
    itinerary: TransitItinerary,
    exit: StationExit?,
    fare: com.beatwalk.app.data.nav.ItineraryFare? = null,
    currentTripId: String? = null,
    alerts: List<com.beatwalk.app.data.nav.LineAlert> = emptyList(),
    onDismiss: () -> Unit,
) {
    // 画面いっぱいにせず、上を少し空けて後ろの地図が見えるようにする（高さは画面の 80% まで）
    val maxHeight = (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp * 0.8f).dp
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = maxHeight)
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("経路の詳細", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(
                "${transitClock(itinerary.startMs)} 出発 → ${transitClock(itinerary.endMs)} 目的地着・全体 ${minutes(itinerary.endMs - itinerary.startMs)} 分・乗換 ${itinerary.transfers} 回",
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(stationChain(itinerary), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            HorizontalDivider()
            fareSummary(itinerary, fare)?.let {
                Text(it, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            }
            EkispertFareButton(itinerary)
            ItinerarySteps(itinerary, exit, expandStops = true, fare = fare, currentTripId = currentTripId, alerts = alerts)
            HorizontalDivider()
            TransitAttribution()
        }
    }
}

/** 駅すぱあとのリンク（フリープランは結果ページの URL だけが取れる） */
@dagger.hilt.android.lifecycle.HiltViewModel
class EkispertLinkViewModel @javax.inject.Inject constructor(
    private val ekispert: com.beatwalk.app.data.nav.ekispert.EkispertExits,
) : androidx.lifecycle.ViewModel() {
    val available: Boolean get() = ekispert.available
    suspend fun url(itinerary: TransitItinerary): String? = try {
        ekispert.fareSearchUrl(itinerary)
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }
}

/**
 * 「駅すぱあとで運賃を見る」。押すとブラウザで、乗る駅から降りる駅までの検索結果（全社の運賃入り）を開く。
 * 駅すぱあとのキーがなければ出さない
 */
@Composable
fun EkispertFareButton(itinerary: TransitItinerary, vm: EkispertLinkViewModel = androidx.hilt.navigation.compose.hiltViewModel()) {
    if (!vm.available) return
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var loading by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    var failed by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    Column {
        androidx.compose.material3.OutlinedButton(
            enabled = !loading,
            onClick = {
                loading = true
                failed = false
                scope.launch {
                    val url = vm.url(itinerary)
                    loading = false
                    if (url == null) failed = true else runCatching { openInChrome(context, url) }.onFailure { failed = true }
                }
            },
        ) { Text(if (loading) "駅すぱあとを開いています…" else "駅すぱあとで運賃を見る（Chrome）") }
        if (failed) {
            Text(
                "駅すぱあとで駅が見つからず、開けませんでした",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

/**
 * Chrome で開く（端末に最初から入っている古いブラウザでは、今の駅すぱあとのサイトが読み込み中のまま止まるため）。
 * Chrome がなければ、いつものブラウザで開く
 */
private fun openInChrome(context: android.content.Context, url: String) {
    val intent = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))
        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(android.content.Intent(intent).setPackage("com.android.chrome"))
    } catch (e: android.content.ActivityNotFoundException) {
        context.startActivity(intent)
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

/** hurryBpm が返す「もう間に合わない」 */
const val MISSED = -1

/**
 * アイコン＋太字の本文＋小さい補足を 1 つの文として並べる。
 * 横に別々の Text を並べると、本文が長いときに補足が 1 文字ずつ縦に折り返されるため
 */
@Composable
private fun IconLine(
    icon: ImageVector,
    iconTint: Color,
    main: String,
    mainStyle: androidx.compose.ui.text.TextStyle,
    mainColor: Color?,
    note: String?,
) {
    val noteColor = MaterialTheme.colorScheme.onSurfaceVariant
    val noteSize = MaterialTheme.typography.bodySmall.fontSize
    Row(verticalAlignment = Alignment.Top) {
        Icon(icon, null, Modifier.padding(top = 1.dp).size(20.dp), tint = iconTint)
        Text(
            androidx.compose.ui.text.buildAnnotatedString {
                withStyle(androidx.compose.ui.text.SpanStyle(fontWeight = FontWeight.Bold, color = mainColor ?: Color.Unspecified)) {
                    append(" ")
                    append(main)
                }
                note?.let { n -> withStyle(androidx.compose.ui.text.SpanStyle(color = noteColor, fontSize = noteSize, fontWeight = FontWeight.Normal)) { append(n) } }
            },
            style = mainStyle,
            modifier = Modifier.weight(1f),
        )
    }
}

private const val DEFAULT_LINE_RGB = 0x5C6BC0
/** 「早歩きで間に合う」の文字色（オレンジ） */
private val HURRY_COLOR = Color(0xFFE8833A)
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

/**
 * 例: 「東京 → 秋葉原（乗換）→ 新宿」。
 * 別の路線に乗り換える駅だけ（乗換）を付け、同じ路線の乗り継ぎ・直通は駅名だけにする
 */
fun stationChain(it: TransitItinerary): String {
    val rides = it.rides
    if (rides.isEmpty()) return ""
    val names = buildList {
        add(cleanName(rides.first().from.name))
        for (k in 1 until rides.size) {
            val at = cleanName(rides[k - 1].to.name)
            val next = cleanName(rides[k].from.name)
            add(
                when {
                    !it.isLineChange(k) -> at
                    at == next -> "$at（乗換）"
                    else -> "$at（${next}へ乗換）"
                },
            )
        }
        add(cleanName(rides.last().to.name))
    }
    return names.joinToString(" → ")
}

/**
 * 運賃の短い表示: 「IC 178円」。一部の会社・バスの運賃が分からなければ「運賃 178円＋不明分」。
 * 運賃を調べていなければ null
 */
/** 「⚠ 半蔵門線：人身事故の影響で…」。文は省略せず折り返して全部出す */
@Composable
fun AlertText(a: com.beatwalk.app.data.nav.LineAlert, modifier: Modifier = Modifier) {
    Text(
        "⚠ ${a.lineName}：${a.text}",
        style = MaterialTheme.typography.bodySmall,
        fontWeight = FontWeight.SemiBold,
        color = HURRY_COLOR,
        modifier = modifier.padding(vertical = 2.dp),
    )
}

fun fareSummary(itinerary: TransitItinerary, fare: com.beatwalk.app.data.nav.ItineraryFare?): String? {
    // 鉄道会社の公式データ（ODPT）で全区間分かればそれ。分からない区間があり、Google の運賃があればそちら
    fare?.icTotal?.takeIf { fare.parts.isNotEmpty() }?.let { return "IC ${yen(it)}" }
    itinerary.totalFareYen?.let { return "運賃 ${yen(it)}（Google）" }
    if (fare == null || fare.parts.isEmpty()) return null
    val known = fare.knownIcTotal
    return if (known > 0) "運賃 IC ${yen(known)}＋不明分" else "運賃 データなし"
}

/** 時刻表データの出典（Transitous の利用条件） */
@Composable
fun TransitAttribution() {
    Text(
        "時刻表: Transitous（transitous.org/sources）・運賃: 公共交通オープンデータセンター（乗継割引は含みません）・何番線・何両目は無料のデータにないため表示できません",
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





