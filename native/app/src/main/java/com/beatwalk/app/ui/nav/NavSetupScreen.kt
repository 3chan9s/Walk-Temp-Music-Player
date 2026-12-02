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
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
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
fun NavSetupScreen(onBack: () -> Unit, onStarted: () -> Unit, vm: NavSetupViewModel = hiltViewModel()) {
    // すでにナビ中ならナビ画面へ
    LaunchedEffect(Unit) { if (vm.navigationActive) onStarted() }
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

    Scaffold(topBar = { BackTopBar("ナビゲーション設定", onBack) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            SearchBar(ui, vm)
            if (ui.results.isNotEmpty()) {
                SearchResultsList(ui.results, ui.destination, onSelect = vm::selectPlace, onClose = vm::clearResults, from = ui.myLocation)
            }
            Box(Modifier.fillMaxWidth().weight(1f)) {
                NavMap(
                    modifier = Modifier.fillMaxSize(),
                    myLocation = ui.myLocation,
                    destination = ui.destination?.point,
                    route = ui.route?.points.orEmpty(),
                    onTap = vm::selectPoint,
                    candidates = ui.results.map { it.point },
                    onCandidateTap = { i -> ui.results.getOrNull(i)?.let(vm::selectPlace) },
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
            BottomPanel(ui, vm, onPickTime = { showTimePicker = true }, onStart = { if (vm.startNavigation()) onStarted() })
        }
    }

    if (showTimePicker) {
        ArrivalTimeSheet(
            // 未設定なら「ふつうに歩いた所要時間」後を初期値にする
            initialMs = ui.arrivalAtMs ?: (System.currentTimeMillis() + ((ui.route?.durationSec ?: 1800.0) * 1000).toLong()),
            normalWalkSec = ui.route?.durationSec,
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

@Composable
private fun BottomPanel(ui: NavSetupUiState, vm: NavSetupViewModel, onPickTime: () -> Unit, onStart: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(max = 340.dp)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // 目的地とルート
        val dest = ui.destination
        if (dest == null) {
            Text("目的地が未設定です", color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            Text(dest.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            dest.address?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            when {
                ui.routing -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    Text("徒歩ルートを検索中…", style = MaterialTheme.typography.bodySmall)
                }
                ui.route != null -> Text(
                    "徒歩ルート ${formatDistance(ui.route.distanceM)}（ふつうに歩いて約 ${(ui.route.durationSec / 60).roundToInt()} 分）",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }

        // 到着希望時刻
        OutlinedButton(onClick = onPickTime, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Filled.Schedule, null, Modifier.size(18.dp))
            Text(
                ui.arrivalAtMs?.let { "  到着希望 ${formatClock(it)}" + (ui.remainingSec?.let { s -> "（あと ${formatMinutes(s)}）" } ?: "") }
                    ?: "  到着希望時刻を選ぶ",
            )
        }

        // 必要ペースのプレビュー
        val plan = ui.plan
        if (plan != null) {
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
                        PaceAdvice.TOO_FAST -> Text("徒歩での到着は困難です（160 BPM を超えます）。到着時刻を遅らせてください", color = PaceRed, style = MaterialTheme.typography.bodySmall)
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

        ui.error?.let { message ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(message, color = PaceRed, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                if (ui.destination != null && ui.route == null && !ui.routing) {
                    TextButton(onClick = vm::retryRoute) { Text("再試行") }
                }
            }
        }

        val ready = vm.canStart(ui)
        Button(onClick = onStart, enabled = ready, modifier = Modifier.fillMaxWidth()) {
            Text(
                when {
                    ready -> "ナビを開始"
                    ui.destination == null -> "目的地を選んでください"
                    ui.route == null -> "ルートを取得中…"
                    ui.arrivalAtMs == null -> "到着希望時刻を選んでください"
                    else -> "到着希望時刻を選び直してください"
                },
            )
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
