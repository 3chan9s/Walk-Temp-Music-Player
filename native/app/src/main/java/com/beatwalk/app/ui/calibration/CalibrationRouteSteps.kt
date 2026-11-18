package com.beatwalk.app.ui.calibration

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.beatwalk.app.data.nav.Place
import com.beatwalk.app.ui.nav.map.NavMap
import com.beatwalk.app.ui.theme.PaceRed
import com.beatwalk.app.ui.theme.PaceYellow
import com.beatwalk.app.ui.theme.SpotifyGreen
import kotlin.math.roundToInt

// ---------- 地図で目的地を選ぶ方式: 目的地の選択 ----------

@Composable
internal fun RouteSelectStep(ui: CalibrationUiState, vm: CalibrationViewModel, modifier: Modifier) {
    Column(modifier) {
        RouteSearchBar(ui, vm)
        if (ui.results.isNotEmpty()) RouteSearchResults(ui.results, onSelect = vm::selectPlace)
        Box(Modifier.fillMaxWidth().weight(1f)) {
            NavMap(
                modifier = Modifier.fillMaxSize(),
                myLocation = ui.myLocation,
                destination = ui.destination?.point,
                route = ui.route?.points.orEmpty(),
                onTap = vm::selectPoint,
            )
            val hint = when {
                ui.myLocation == null -> "GPS で現在地を測位中…（屋外でお待ちください）"
                ui.destination == null -> "300 m 以上離れた目的地を、地図をタップするか検索で選んでください"
                else -> null
            }
            if (hint != null) {
                Text(
                    hint,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier
                        .padding(10.dp)
                        .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.9f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }
            Text(
                "© OpenStreetMap contributors",
                style = MaterialTheme.typography.labelSmall,
                color = Color.DarkGray,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .background(Color.White.copy(alpha = 0.7f))
                    .padding(horizontal = 4.dp),
            )
        }
        Column(
            Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceContainer)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ui.destination?.let { Text(it.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            val route = ui.route
            when {
                ui.routing -> Text("ルートを検索中…", style = MaterialTheme.typography.bodyMedium)
                route != null -> {
                    val d = route.distanceM
                    Text("現在地から徒歩ルート ${d.roundToInt()} m", style = MaterialTheme.typography.bodyMedium)
                    when {
                        d < CalibrationViewModel.ROUTE_MIN_M -> Text(
                            "近すぎます。${CalibrationViewModel.ROUTE_MIN_M.roundToInt()} m 以上離れた目的地を選んでください（短いと誤差が大きくなります）",
                            color = PaceYellow, style = MaterialTheme.typography.bodySmall,
                        )
                        d > CalibrationViewModel.ROUTE_MAX_M -> Text(
                            "遠すぎます。${(CalibrationViewModel.ROUTE_MAX_M / 1000).roundToInt()} km 以内の目的地を選んでください",
                            color = PaceYellow, style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
            ui.routeError?.let { Text(it, color = PaceRed, style = MaterialTheme.typography.bodySmall) }
            Button(onClick = vm::toRun, enabled = ui.routeUsable && !ui.routing, modifier = Modifier.fillMaxWidth()) {
                Text(if (ui.destination == null) "目的地を選んでください" else "この目的地で計測する")
            }
        }
    }
}

@Composable
private fun RouteSearchBar(ui: CalibrationUiState, vm: CalibrationViewModel) {
    val keyboard = LocalSoftwareKeyboardController.current
    val runSearch = {
        keyboard?.hide()
        vm.search()
    }
    OutlinedTextField(
        value = ui.query,
        onValueChange = vm::setQuery,
        placeholder = { Text("目的地（コンビニ・駅など）") },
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
private fun RouteSearchResults(results: List<Place>, onSelect: (Place) -> Unit) {
    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 220.dp)) {
        items(results) { place ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable { onSelect(place) }
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(Icons.Filled.Place, null, tint = MaterialTheme.colorScheme.primary)
                Column {
                    Text(place.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    place.address?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            HorizontalDivider()
        }
    }
}

// ---------- 地図で目的地を選ぶ方式: 計測 ----------

@Composable
internal fun RouteRunStep(ui: CalibrationUiState, vm: CalibrationViewModel) {
    val name = ui.destination?.name ?: "目的地"
    StepTitle("3. 計測", "$name までルートどおりに歩き、着いたら「目的地に着いた」を押します")

    // ルートと現在地（見るだけ。スクロールの邪魔にならないよう小さめ）
    NavMap(
        modifier = Modifier.fillMaxWidth().height(220.dp).clip(RoundedCornerShape(12.dp)),
        myLocation = ui.myLocation,
        destination = ui.destination?.point,
        route = ui.route?.points.orEmpty(),
        followMyLocation = ui.phase == RunPhase.MEASURING,
    )

    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        BeatPulse(beat = ui.beat, active = ui.phase == RunPhase.COUNT_IN, color = PaceYellow) {
            when (ui.phase) {
                RunPhase.READY -> BigText("${(ui.route?.distanceM ?: 0.0).roundToInt()}", "m（ルートの道のり）")
                RunPhase.COUNT_IN -> BigText(if (ui.countInLeft > 0) "${ui.countInLeft}" else "GO", "合図で歩き出す")
                RunPhase.MEASURING -> BigText(
                    "${ui.liveSteps}",
                    "歩" + (ui.liveCadence?.let { "・$it BPM" } ?: "") +
                        (ui.liveRemaining?.let { "\n残り 約 ${it.roundToInt()} m" } ?: ""),
                )
            }
        }
    }

    if (ui.phase == RunPhase.MEASURING) {
        val total = ui.routeDistanceM ?: 0.0
        val remaining = ui.liveRemaining ?: total
        LinearProgressIndicator(
            progress = { if (total > 0) (1 - remaining / total).toFloat().coerceIn(0f, 1f) else 0f },
            modifier = Modifier.fillMaxWidth(),
            color = SpotifyGreen,
            trackColor = MaterialTheme.colorScheme.surfaceVariant,
            gapSize = 0.dp,
            drawStopIndicator = {},
        )
        if (ui.leftRoute) {
            Text("ルートから外れています。この計測は使えないため、中止してやり直してください", color = PaceRed, style = MaterialTheme.typography.bodySmall)
        }
    }
    ui.runError?.let { Text(it, color = PaceRed, style = MaterialTheme.typography.bodySmall) }

    when (ui.phase) {
        RunPhase.READY -> {
            Text(
                "ルートのスタート地点（現在地）に立ってスタートを押してください。「3・2・1・GO」の合図で、ふだんのペースで歩き出します。" +
                    "信号待ちで止まっても大丈夫です",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(onClick = vm::startRun, modifier = Modifier.fillMaxWidth()) { Text("スタート") }
            TextButton(onClick = vm::retryRoute, modifier = Modifier.fillMaxWidth()) { Text("現在地からルートを取り直す") }
        }
        RunPhase.COUNT_IN, RunPhase.MEASURING -> {
            Button(
                onClick = vm::arrived,
                enabled = ui.phase == RunPhase.MEASURING,
                modifier = Modifier.fillMaxWidth(),
            ) { Text("目的地に着いた") }
            OutlinedButton(onClick = vm::cancelRun, modifier = Modifier.fillMaxWidth()) { Text("中止") }
        }
    }
}
