package com.beatwalk.app.ui.nav

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import kotlin.math.ceil
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Train
import androidx.compose.material.icons.filled.DirectionsBus
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalConfiguration
import androidx.activity.compose.BackHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.sp
import com.beatwalk.app.ui.common.WheelPicker
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.beatwalk.app.data.nav.Place
import com.beatwalk.app.domain.nav.PaceAdvice
import com.beatwalk.app.ui.common.BackTopBar
import com.beatwalk.app.ui.nav.map.NavMap
import com.beatwalk.app.ui.theme.PaceRed
import com.beatwalk.app.ui.theme.PaceYellow
import com.beatwalk.app.ui.theme.SpotifyGreen
import java.time.Instant
import java.time.ZoneId
import kotlin.math.roundToInt

/** S-04 ナビゲーション設定画面。仕様書 §4.2.1 */
@Composable
fun NavSetupScreen(
    onBack: () -> Unit,
    onStarted: () -> Unit,
    /** メイン画面の中に出す（上のバーはメイン画面のものを使う） */
    embedded: Boolean = false,
    vm: NavSetupViewModel = hiltViewModel(),
) {
    // すでにナビ中ならナビ画面へ（メイン画面の中では、ナビ画面から戻ってきたときにまた飛ばないよう、ボタンを出す）
    LaunchedEffect(Unit) { if (!embedded && vm.navigationActive) onStarted() }
    val ui by vm.state.collectAsStateWithLifecycle()
    var showTimePicker by remember { mutableStateOf(false) }

    // 位置情報（仕様書 §8: ナビモード初回起動時に要求）
    var granted by remember { mutableStateOf(vm.hasLocationPermission) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        granted = result[Manifest.permission.ACCESS_FINE_LOCATION] == true
        if (granted) vm.startGps()
    }
    LaunchedEffect(Unit) {
        if (!granted) launcher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
    }

    var googleDialog by remember { mutableStateOf(false) }
    val googleOn = vm.googleKey.collectAsState().value != null
    if (googleDialog) GoogleMapsKeyDialog(onDismiss = { googleDialog = false })

    // 2 段階: ① 目的地を選んで「ここに決定」 → ② 行き方（徒歩・電車）と到着時刻を選んで「ナビを開始」
    BackHandler(enabled = ui.confirmed) { vm.changeDestination() }
    Scaffold(
        contentWindowInsets = if (embedded) com.beatwalk.app.ui.home.NoInsets else androidx.compose.material3.ScaffoldDefaults.contentWindowInsets,
        topBar = {
            if (!embedded) BackTopBar(
                title = if (ui.confirmed) "行き方を選ぶ" else "目的地を選ぶ",
                onBack = { if (ui.confirmed) vm.changeDestination() else onBack() },
            ) {
                TextButton(onClick = { googleDialog = true }) { Text(if (googleOn) "Google: 使用中" else "Google Maps") }
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (embedded && vm.navigationActive) {
                androidx.compose.material3.Button(
                    onClick = onStarted,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                ) { Text("ナビ中です。ナビの画面に戻る") }
            }
            if (!ui.confirmed) {
                SearchBar(ui, vm)
                if (ui.results.isNotEmpty()) {
                    SearchResultsList(
                        ui.results, ui.destination, onSelect = vm::selectPlace, onClose = vm::clearResults, from = ui.myLocation,
                        note = ui.relaxedQuery?.let { "「${ui.query.trim()}」に一致する場所がないため、「$it」で見つかった近い場所を出しています" },
                    )
                }
                ui.notFoundQuery?.let { NotFoundCard(it, onClose = vm::clearResults) }
                // 検索の通信エラーなど
                if (ui.destination == null) ui.error?.let {
                    Text(it, color = PaceRed, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp))
                }
            }
            Box(Modifier.fillMaxWidth().weight(1f)) {
                NavMap(
                    modifier = Modifier.fillMaxSize(),
                    myLocation = ui.myLocation,
                    destination = ui.destination?.point,
                    route = if (ui.confirmed && ui.transit) ui.itinerary?.allPoints.orEmpty() else ui.route?.points.orEmpty(),
                    onTap = if (ui.confirmed) null else vm::selectPoint,
                    candidates = if (ui.confirmed) emptyList() else ui.results.map { it.point },
                    onCandidateTap = { i -> ui.results.getOrNull(i)?.let(vm::selectPlace) },
                    lines = if (ui.confirmed && ui.transit) itineraryMapLines(ui.itinerary) else emptyList(),
                )
                MapHint(
                    when {
                        !granted -> "位置情報の許可が必要です（現在地を出発地にします）"
                        !vm.isGpsEnabled -> "端末の位置情報（GPS）がオフです"
                        ui.myLocation == null -> "現在地を測位中…"
                        ui.destination == null -> "地図をタップするか、上で検索して目的地を選んでください"
                        else -> null
                    },
                )
                Text(
                    "© OpenStreetMap contributors",
                    style = MaterialTheme.typography.labelSmall,
                    color = androidx.compose.ui.graphics.Color.DarkGray,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .background(androidx.compose.ui.graphics.Color.White.copy(alpha = 0.7f))
                        .padding(horizontal = 4.dp),
                )
            }
            if (ui.confirmed) {
                PlanPanel(ui, vm, onPickTime = { showTimePicker = true }, onStart = { if (vm.startNavigation()) onStarted() })
            } else {
                DestinationPanel(ui, vm)
            }
        }
    }

    if (showTimePicker) {
        ArrivalTimeSheet(
            // 未設定なら「ふつうに歩いた所要時間」後（電車なら選んだ便の到着時刻）を初期値にする
            initialMs = ui.arrivalAtMs
                ?: (if (ui.transit) ui.itinerary?.endMs else null)
                ?: (System.currentTimeMillis() + ((ui.route?.durationSec ?: 1800.0) * 1000).toLong()),
            normalWalkSec = if (ui.transit) null else ui.route?.durationSec,
            onDismiss = { showTimePicker = false },
            onConfirm = { h, m ->
                vm.setArrival(h, m)
                showTimePicker = false
            },
        )
    }
}

@Composable
private fun SearchBar(ui: NavSetupUiState, vm: NavSetupViewModel) {
    // 検索したらキーボードを閉じて、結果と地図が見えるようにする
    val keyboard = LocalSoftwareKeyboardController.current
    val runSearch = {
        keyboard?.hide()
        vm.search()
    }
    OutlinedTextField(
        value = ui.query,
        onValueChange = vm::setQuery,
        placeholder = { Text("目的地（住所・施設名）") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { runSearch() }),
        trailingIcon = {
            if (ui.searching) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            } else {
                IconButton(onClick = { runSearch() }) { Icon(Icons.Filled.Search, "検索") }
            }
        },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
    )
}

/** どうしても見つからなかったとき */
@Composable
private fun NotFoundCard(query: String, onClose: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .background(MaterialTheme.colorScheme.errorContainer, RoundedCornerShape(10.dp))
            .padding(start = 12.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                "「$query」に当てはまる場所が見つかりませんでした",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
            Text(
                "言葉を短くする・駅名や施設名で探す・地図をタップして選ぶ、を試してください",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
        }
        TextButton(onClick = onClose) { Text("閉じる") }
    }
}

@Composable
private fun MapHint(text: String?) {
    if (text == null) return
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        modifier = Modifier
            .padding(10.dp)
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.9f), RoundedCornerShape(8.dp))
            .padding(horizontal = 10.dp, vertical = 6.dp),
    )
}

/** ① 目的地の確認（住所・名前・徒歩の道のり）と「ここに決定」 */
@Composable
private fun DestinationPanel(ui: NavSetupUiState, vm: NavSetupViewModel) {
    val dest = ui.destination ?: return
    Column(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        // 住所を先に、その下に場所の名前
        dest.address?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Text(dest.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        WalkRouteLine(ui)
        Button(
            onClick = vm::confirmDestination,
            colors = ButtonDefaults.buttonColors(containerColor = SpotifyGreen, contentColor = androidx.compose.ui.graphics.Color.Black),
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp).height(52.dp),
        ) { Text("ここに決定", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
    }
}

@Composable
private fun WalkRouteLine(ui: NavSetupUiState) {
    when {
        ui.routing -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            Text("徒歩ルートを検索中…", style = MaterialTheme.typography.bodySmall)
        }
        ui.route != null -> Text(
            "徒歩 ${formatDistance(ui.route.distanceM)}（ふつうに歩いて約 ${(ui.route.durationSec / 60).roundToInt()} 分）",
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

/** ② 行き方（徒歩・電車）と到着希望時刻を選んで「ナビを開始」 */
@Composable
private fun PlanPanel(ui: NavSetupUiState, vm: NavSetupViewModel, onPickTime: () -> Unit, onStart: () -> Unit) {
    // 地図が隠れすぎないよう画面の半分まで。「ナビを開始」は下に固定し、その上だけをスクロールする
    val maxHeight = (LocalConfiguration.current.screenHeightDp * 0.5f).dp
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(max = maxHeight)
            .background(MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 6.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // 目的地（タップで選び直し）
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Place, null, Modifier.size(18.dp), tint = SpotifyGreen)
                Text(
                    ui.destination?.name.orEmpty(),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(start = 4.dp),
                )
                TextButton(onClick = vm::changeDestination) { Text("変更") }
            }

            // 徒歩だけ／電車を使う／電車とバスを使う
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                SegmentedButton(
                    selected = !ui.transit,
                    onClick = { vm.setTransit(false) },
                    shape = SegmentedButtonDefaults.itemShape(0, 3),
                    icon = { Icon(Icons.AutoMirrored.Filled.DirectionsWalk, null, Modifier.size(18.dp)) },
                ) { Text("徒歩") }
                SegmentedButton(
                    selected = ui.transit && !ui.withBus,
                    onClick = { vm.setTransit(true, bus = false) },
                    shape = SegmentedButtonDefaults.itemShape(1, 3),
                    icon = { Icon(Icons.Filled.Train, null, Modifier.size(18.dp)) },
                ) { Text("電車") }
                SegmentedButton(
                    selected = ui.transit && ui.withBus,
                    onClick = { vm.setTransit(true, bus = true) },
                    shape = SegmentedButtonDefaults.itemShape(2, 3),
                    icon = { Icon(Icons.Filled.DirectionsBus, null, Modifier.size(18.dp)) },
                ) { Text("電車＋バス") }
            }

            if (!ui.transit) WalkRouteLine(ui)

            // 到着希望時刻
            OutlinedButton(onClick = onPickTime, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Filled.Schedule, null, Modifier.size(18.dp))
                Text(
                    ui.arrivalAtMs?.let { "  到着希望 ${formatClock(it)}" + (ui.remainingSec?.let { s -> "（あと ${formatMinutes(s)}）" } ?: "") }
                        ?: if (ui.transit) "  到着希望時刻（未設定なら今から出発）" else "  到着希望時刻を選ぶ",
                )
            }

            if (ui.transit) TransitSection(ui, vm) else WalkPacePreview(ui)

            ui.error?.let { message ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(message, color = PaceRed, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    if (ui.transit) {
                        if (ui.itineraries.isEmpty() && !ui.transitLoading) {
                            TextButton(onClick = vm::retryTransit) { Text("再試行") }
                        }
                    } else if (ui.route == null && !ui.routing) {
                        TextButton(onClick = vm::retryRoute) { Text("再試行") }
                    }
                }
            }
        }
        // 必要なものがそろったら出す（押せないボタンは出さない）
        if (vm.canStart(ui)) {
            Button(
                onClick = onStart,
                colors = ButtonDefaults.buttonColors(containerColor = SpotifyGreen, contentColor = androidx.compose.ui.graphics.Color.Black),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, bottom = 12.dp, top = 4.dp)
                    .height(52.dp),
            ) { Text("ナビを開始", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
        }
    }
}

/** 徒歩: 必要ペースのプレビュー */
@Composable
private fun WalkPacePreview(ui: NavSetupUiState) {
    val plan = ui.plan ?: return
    HorizontalDivider()
    when (plan.advice) {
        PaceAdvice.OVERDUE -> Text("到着希望時刻を過ぎています。時刻を選び直してください", color = PaceRed)
        else -> {
            Text(
                "必要テンポ ${plan.requiredBpm.roundToInt()} BPM",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = when (plan.advice) {
                    PaceAdvice.OK -> SpotifyGreen
                    PaceAdvice.EARLY -> PaceYellow
                    else -> PaceRed
                },
            )
            Text("必要な速さ 分速 ${plan.requiredSpeedMpm.roundToInt()} m", style = MaterialTheme.typography.bodyMedium)
            when (plan.advice) {
                PaceAdvice.EARLY -> Text("ゆっくり歩いても早く到着します（60 BPM の曲を流します）", color = PaceYellow, style = MaterialTheme.typography.bodySmall)
                PaceAdvice.TOO_FAST -> Text("徒歩での到着は困難です（あなたの早歩き ${ui.briskBpm} BPM を超えます）。到着時刻を遅らせてください", color = PaceRed, style = MaterialTheme.typography.bodySmall)
                else -> Unit
            }
        }
    }
    Text(
        "歩幅 ${"%.1f".format(ui.strideM * 100)} cm（" + when (ui.strideSource) {
            StrideSource.CALIBRATION -> "キャリブレーションの値"
            StrideSource.HEIGHT -> "身長から推定。キャリブレーションで測るとより正確です"
            StrideSource.DEFAULT -> "仮の値。キャリブレーションで測ると正確になります"
        } + "）",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** 電車ルートの候補と、選んだ便の詳しい流れ */
@Composable
private fun TransitSection(ui: NavSetupUiState, vm: NavSetupViewModel) {
    if (ui.destination == null) return
    when {
        ui.transitLoading -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            Text("電車のルートを検索中…", style = MaterialTheme.typography.bodySmall)
        }
        ui.itineraries.isNotEmpty() -> {
            // 電車に乗っているときは、乗っている電車の次の駅から探している
            ui.onTrain?.let { t ->
                Text(
                    "🚃 電車に乗っているようです（${cleanName(t.name)}）。次の${com.beatwalk.app.domain.nav.stationName(cleanName(t.nextStop.name))}（${transitClock(t.nextArrivalMs)} 着）からのルートを出しています",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    color = SpotifyGreen,
                )
            }
            // 到着希望時刻に間に合わない: 最速で何分で着くか
            if (ui.missedArrival) {
                val fastest = ui.itineraries.minOf { it.endMs }
                val mins = ((fastest - System.currentTimeMillis()) / 60_000.0).roundToInt().coerceAtLeast(0)
                Text(
                    "到着希望 ${ui.arrivalAtMs?.let { formatClock(it) } ?: ""} には間に合いません",
                    color = PaceRed,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    "最速で ${mins} 分後（${transitClock(fastest)}）に目的地に着きます",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
            }
            var detail by remember { mutableStateOf<Int?>(null) }
            ItineraryList(
                ui.itineraries, ui.selectedItinerary, vm::selectItinerary,
                // 普通に歩くと間に合わない便: 早歩きのテンポ
                hurryBpm = { itin ->
                    if (!vm.needsHurry(itin)) null
                    else vm.stationPlanFor(itin)?.let { p ->
                        // 発車時刻を過ぎた・早歩きでも無理な便は「もう間に合いません」（無限大の BPM を出さない）
                        if (p.advice == PaceAdvice.OVERDUE || p.advice == PaceAdvice.TOO_FAST || !p.requiredBpm.isFinite()) MISSED
                        else p.requiredBpm.roundToInt()
                    }
                },
                onDetail = { i -> detail = i },
                fares = ui.fares,
                alerts = ui.alerts,
                currentTripId = ui.onTrain?.tripId,
            )
            detail?.let { i ->
                ui.itineraries.getOrNull(i)?.let { itin ->
                    // 出口は選んでいる便のぶんだけ分かる
                    ItineraryDetailSheet(
                        itin,
                        if (i == ui.selectedItinerary) ui.exit
                        else ui.destination?.let { d -> com.beatwalk.app.data.nav.StationExit.estimate(itin.rides.last().to.point, d.point) },
                        fare = ui.fares[i],
                        alerts = ui.alerts[i].orEmpty(),
                        currentTripId = ui.onTrain?.tripId,
                    ) { detail = null }
                }
            }
            ui.itinerary?.let { itinerary ->
                HorizontalDivider()
                val sp = ui.stationPlan
                val note = when {
                    sp == null -> null
                    sp.advice == PaceAdvice.OVERDUE -> "この電車には間に合いません。別の便を選んでください"
                    sp.advice == PaceAdvice.TOO_FAST -> "歩いては間に合いません（あなたの早歩き ${ui.briskBpm} BPM を超えます）"
                    sp.advice == PaceAdvice.EARLY -> "ゆっくり歩いても間に合います（60 BPM）"
                    else -> "発車に間に合うテンポ ${sp.requiredBpm.roundToInt()} BPM"
                }
                ItinerarySteps(itinerary, ui.exit, walkBeforeNote = note)
                Text(
                    if (ui.briskLearned) "あなたの早歩き ${ui.briskBpm} BPM までで間に合う便を出しています（歩いた記録から）"
                    else "早歩き ${ui.briskBpm} BPM までで間に合う便を出しています（仮の値。1 分以上続けて早歩きすると、あなたのテンポを覚えます）",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    "電車に乗っている間は、テンポに関係なく音楽を流します",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TransitAttribution()
            }
        }
    }
}

/**
 * 到着希望時刻の設定（iPhone のアラーム設定のような、時・分を上下に回して選ぶシート）。
 * 回すたびに「あと ○ 分」を表示し、今より前の時刻は翌日（24 時間以内）として扱う。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ArrivalTimeSheet(initialMs: Long, normalWalkSec: Double?, onDismiss: () -> Unit, onConfirm: (Int, Int) -> Unit) {
    val zone = ZoneId.systemDefault()
    val initial = Instant.ofEpochMilli(initialMs).atZone(zone).toLocalTime()
    var hour by remember { mutableStateOf(initial.hour) }
    var minute by remember { mutableStateOf(initial.minute) }
    // ボタンで決めた時刻（ホイールをそこまで回す）。同じボタンを続けて押しても回るよう押した時刻を鍵にする
    var jump by remember { mutableStateOf<Triple<Int, Int, Long>?>(null) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    // 選んでいる時刻が今日か明日か、あと何分か
    val now = java.time.LocalDateTime.now(zone)
    var target = now.toLocalDate().atTime(hour, minute)
    val tomorrow = !target.isAfter(now)
    if (tomorrow) target = target.plusDays(1)
    val remainingMin = java.time.Duration.between(now, target).toMinutes()

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        dragHandle = null,
    ) {
        Column(Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
            // 見出し: キャンセル / 到着時刻 / 設定
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onDismiss) { Text("キャンセル") }
                Text(
                    "到着時刻",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { onConfirm(hour, minute) }) { Text("設定", fontWeight = FontWeight.Bold) }
            }
            HorizontalDivider()

            // ホイール（時 : 分）。中央の帯が選択中の行
            Box(Modifier.fillMaxWidth().padding(vertical = 16.dp), contentAlignment = Alignment.Center) {
                Box(
                    Modifier
                        .padding(horizontal = 24.dp)
                        .fillMaxWidth()
                        .height(44.dp)
                        .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(10.dp)),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    WheelPicker(
                        count = 24,
                        initialIndex = initial.hour,
                        jumpTo = jump?.first,
                        jumpKey = jump,
                        onSelected = { hour = it },
                        modifier = Modifier.width(96.dp),
                        label = { "%02d".format(it) },
                    )
                    Text(":", fontSize = 26.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 8.dp))
                    WheelPicker(
                        count = 60,
                        initialIndex = initial.minute,
                        jumpTo = jump?.second,
                        jumpKey = jump,
                        onSelected = { minute = it },
                        modifier = Modifier.width(96.dp),
                        label = { "%02d".format(it) },
                    )
                }
            }

            // ふつうに歩いた所要時間を基準に、ボタンで到着時刻を決める
            if (normalWalkSec != null) {
                val baseMin = ceil(normalWalkSec / 60.0).toInt().coerceAtLeast(1)
                // ふつうに歩いた所要時間で着く時刻にする（ホイールで微調整できる）
                val at = java.time.LocalDateTime.now(zone).plusMinutes(baseMin.toLong())
                AssistChip(
                    onClick = { jump = Triple(at.hour, at.minute, System.nanoTime()) },
                    label = { Text("ふつうに歩いて約 $baseMin 分") },
                    modifier = Modifier.align(Alignment.CenterHorizontally).padding(vertical = 4.dp),
                )
            }
            Text(
                (if (tomorrow) "明日 " else "今日 ") + "%d:%02d に到着（あと %s）".format(hour, minute, formatMinutes(remainingMin * 60.0)),
                style = MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                "今より前の時刻は翌日として扱います（24 時間以内）",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            )
        }
    }
}

private fun formatDistance(m: Double): String = if (m >= 1000) "%.2f km".format(m / 1000) else "${m.roundToInt()} m"

private fun formatClock(epochMs: Long): String {
    val t = Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault())
    return "%d:%02d".format(t.hour, t.minute)
}

private fun formatMinutes(sec: Double): String {
    val min = (sec / 60).roundToInt()
    return if (min >= 60) "${min / 60} 時間 ${min % 60} 分" else "$min 分"
}
