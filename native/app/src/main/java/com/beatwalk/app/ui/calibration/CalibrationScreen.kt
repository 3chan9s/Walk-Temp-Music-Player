package com.beatwalk.app.ui.calibration

import android.Manifest
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.beatwalk.app.data.calibration.GpsAccuracyMonitor
import com.beatwalk.app.data.local.CalibrationWithRuns
import com.beatwalk.app.domain.CalibrationResult
import com.beatwalk.app.domain.CalibrationRun
import com.beatwalk.app.domain.Pace
import com.beatwalk.app.domain.StrideCalibration
import com.beatwalk.app.ui.common.BackTopBar
import com.beatwalk.app.ui.theme.PaceRed
import com.beatwalk.app.ui.theme.PaceYellow
import com.beatwalk.app.ui.theme.SpotifyGreen
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** S-06 キャリブレーション画面（ステップ形式）。仕様書 §4.3 */
@Composable
fun CalibrationScreen(onBack: () -> Unit, vm: CalibrationViewModel = hiltViewModel()) {
    val ui by vm.state.collectAsStateWithLifecycle()
    val height by vm.heightCm.collectAsStateWithLifecycle()
    val latest by vm.latest.collectAsStateWithLifecycle()

    // 計測中に戻るときはメトロノームを止めて準備画面へ
    val goBack = {
        when {
            ui.step == CalibrationStep.RUN && !ui.choosingPace -> vm.backToPaces()
            ui.step == CalibrationStep.RESULT && !ui.saved -> vm.measureMore()
            else -> vm.restart()
        }
    }
    BackHandler(enabled = ui.step != CalibrationStep.INTRO) { goBack() }

    Scaffold(
        topBar = {
            BackTopBar("キャリブレーション", onBack = {
                if (ui.step == CalibrationStep.INTRO) onBack() else goBack()
            })
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            when (ui.step) {
                CalibrationStep.INTRO -> IntroStep(ui, vm, height, latest)
                CalibrationStep.DISTANCE -> DistanceStep(ui, vm)
                CalibrationStep.RUN -> RunStep(ui, vm)
                CalibrationStep.RESULT -> ResultStep(ui, vm, height, latest, onDone = onBack)
            }
        }
    }
}

// ---------- ステップ 1: 準備 ----------

@Composable
private fun IntroStep(ui: CalibrationUiState, vm: CalibrationViewModel, height: Int?, latest: CalibrationWithRuns?) {
    var granted by remember { mutableStateOf(vm.hasLocationPermission) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        granted = result[Manifest.permission.ACCESS_FINE_LOCATION] == true
        if (granted) vm.startGps()
    }
    StepTitle("1. 準備", "歩幅を測って、ナビゲーションの距離・ペース計算に使います")

    InfoCard {
        Text("用意するもの", style = MaterialTheme.typography.titleSmall)
        Text(
            "・50〜100 m の安全な道（曲がっていても可。GPS が届く屋外の開けた場所）\n" +
                "・ゆっくり・普通・速めから好きなペースを選んで歩きます（1 つだけでも可。3 つ測るとテンポによる歩幅の違いまでわかります）\n" +
                "・メトロノームの音と振動に足を合わせて歩くと、選んだ距離を進んだところで自動で止まります",
            style = MaterialTheme.typography.bodyMedium,
        )
    }

    latest?.let { prev ->
        val days = vm.daysSince(prev.calibration.measuredAt)
        InfoCard {
            Text("前回の結果", style = MaterialTheme.typography.titleSmall)
            Text(
                "歩幅 ${cm(prev.calibration.strideLength.toDouble())}（${prev.calibration.cadence.roundToInt()} BPM）・" +
                    formatDate(prev.calibration.measuredAt),
                style = MaterialTheme.typography.bodyMedium,
            )
            if (days >= StrideCalibration.REMEASURE_DAYS) {
                Text("前回から $days 日たっています。再計測をおすすめします", color = PaceYellow, style = MaterialTheme.typography.bodySmall)
            }
        }
    }

    HeightCard(height, onChange = vm::setHeight)
    GpsCard(ui.gpsAccuracy, granted, vm.isGpsEnabled) {
        launcher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
    }

    InfoCard {
        Text("計測するテンポ", style = MaterialTheme.typography.titleSmall)
        Pace.entries.forEach { pace ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(pace.label, modifier = Modifier.weight(1f))
                IconButton(onClick = { vm.setTempo(pace, ui.tempos.getValue(pace) - 5) }) { Icon(Icons.Filled.Remove, "下げる") }
                Text(
                    "${ui.tempos.getValue(pace)} BPM",
                    fontFamily = FontFamily.Monospace,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.width(88.dp),
                )
                IconButton(onClick = { vm.setTempo(pace, ui.tempos.getValue(pace) + 5) }) { Icon(Icons.Filled.Add, "上げる") }
            }
        }
    }

    if (!vm.sensorAvailable) {
        Text("加速度センサーが利用できないため計測できません", color = PaceRed)
    }
    val gpsReady = granted && vm.isGpsEnabled
    Button(onClick = vm::toDistance, enabled = vm.sensorAvailable && gpsReady, modifier = Modifier.fillMaxWidth()) {
        Text(if (gpsReady) "次へ" else "位置情報（GPS）を有効にしてください")
    }
}

@Composable
private fun HeightCard(height: Int?, onChange: (String) -> Unit) {
    var text by rememberSaveable { mutableStateOf(height?.toString().orEmpty()) }
    InfoCard {
        Text("身長（任意）", style = MaterialTheme.typography.titleSmall)
        OutlinedTextField(
            value = text,
            onValueChange = { v ->
                text = v.filter(Char::isDigit).take(3)
                onChange(text)
            },
            label = { Text("cm") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            height?.let { "身長からの推定歩幅: ${cm(StrideCalibration.estimatedStrideFromHeight(it))}（計測値が ±30% 以上違うと警告します）" }
                ?: "入力すると、計測結果が身長からの推定と大きく違うときに警告します",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun GpsCard(accuracy: Float?, granted: Boolean, gpsEnabled: Boolean, onRequestPermission: () -> Unit) {
    InfoCard {
        Text("GPS", style = MaterialTheme.typography.titleSmall)
        when {
            !granted -> {
                Text(
                    "歩いた距離を GPS で測り、選んだ距離に達したら自動で止めます。位置情報の許可が必要です（位置は端末の外に送りません）",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(onClick = onRequestPermission) { Text("位置情報を許可する") }
            }
            !gpsEnabled -> Text("端末の位置情報（GPS）がオフです。設定でオンにしてください", color = PaceYellow, style = MaterialTheme.typography.bodySmall)
            accuracy == null -> Text("GPS を測位中…（屋外の開けた場所で数十秒かかります）", style = MaterialTheme.typography.bodySmall)
            else -> {
                val ok = accuracy <= GpsAccuracyMonitor.REQUIRED_ACCURACY_M
                Text(
                    "精度 ±${accuracy.roundToInt()} m " + if (ok) "✓ 良好" else "（5 m 以内が目安。精度が悪いと歩幅の誤差が大きくなります）",
                    color = if (ok) SpotifyGreen else PaceYellow,
                )
            }
        }
    }
}

// ---------- ステップ 2: 距離 ----------

@Composable
private fun DistanceStep(ui: CalibrationUiState, vm: CalibrationViewModel) {
    StepTitle("2. 距離", "この距離を進んだところで自動で止まります（3 回とも同じコース）")
    var custom by rememberSaveable { mutableStateOf("") }
    val presets = listOf(50.0, 100.0)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        presets.forEach { d ->
            FilterChip(
                selected = ui.distanceM == d && custom.isEmpty(),
                onClick = { custom = ""; vm.setDistance(d) },
                label = { Text("${d.toInt()} m") },
            )
        }
    }
    OutlinedTextField(
        value = custom,
        onValueChange = { v ->
            custom = v.filter { it.isDigit() || it == '.' }.take(5)
            vm.setDistance(custom.toDoubleOrNull())
        },
        label = { Text("カスタム（m）") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = Modifier.fillMaxWidth(),
    )
    Text(
        "30〜300 m の範囲で入力できます。GPS には数 m の誤差があるため、距離が長いほど歩幅が正確になります（100 m なら誤差は 1 割以下が目安）",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Button(onClick = vm::startRuns, enabled = ui.distanceM != null, modifier = Modifier.fillMaxWidth()) {
        Text(ui.distanceM?.let { "${trim(it)} m で計測を始める" } ?: "距離を選んでください")
    }
}

// ---------- ステップ 3: 計測（3 回） ----------

@Composable
private fun RunStep(ui: CalibrationUiState, vm: CalibrationViewModel) {
    if (ui.choosingPace) {
        PaceChooser(ui, vm)
        return
    }
    val bpm = ui.tempos.getValue(ui.pace)
    StepTitle(
        "3. 計測「${ui.pace.label}」",
        "$bpm BPM のメトロノームに合わせて歩くと、${trim(ui.distanceM ?: 0.0)} m で自動で止まります",
    )
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        BeatPulse(
            beat = ui.beat,
            active = ui.phase == RunPhase.COUNT_IN || ui.phase == RunPhase.MEASURING,
            color = if (ui.phase == RunPhase.COUNT_IN) PaceYellow else SpotifyGreen,
        ) {
            when (ui.phase) {
                RunPhase.READY -> BigText("$bpm", "BPM")
                RunPhase.COUNT_IN -> BigText(if (ui.countInLeft > 0) "${ui.countInLeft}" else "GO", "合図で歩き出す")
                RunPhase.MEASURING -> BigText(
                    "${ui.liveSteps}",
                    "歩" + (ui.liveCadence?.let { "・$it BPM" } ?: "") +
                        "\n${"%.1f".format(ui.liveDistance)} / ${trim(ui.distanceM ?: 0.0)} m",
                )
                RunPhase.DONE -> BigText("${ui.runs[ui.pace]?.stepCount ?: 0}", "歩")
            }
        }
    }

    if (ui.phase == RunPhase.MEASURING) {
        LinearProgressIndicator(
            progress = { (ui.liveDistance / (ui.distanceM ?: 1.0)).toFloat().coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth(),
        )
    }
    ui.runError?.let { Text(it, color = PaceRed, style = MaterialTheme.typography.bodySmall) }

    when (ui.phase) {
        RunPhase.READY -> {
            Text(
                "スタート地点に立ってスタートを押してください。4 拍のカウントのあと「GO」で歩き出すと、" +
                    "${trim(ui.distanceM ?: 0.0)} m 進んだところで自動で止まります" +
                    (ui.gpsAccuracy?.let { "（現在の GPS 精度 ±${it.roundToInt()} m）" } ?: "（GPS 測位中…）"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(onClick = vm::startRun, modifier = Modifier.fillMaxWidth()) { Text("スタート") }
        }
        RunPhase.COUNT_IN, RunPhase.MEASURING -> {
            Text(
                "選んだ距離を進むと自動で止まります。コースが終わっても止まらないときは手動でストップしてください",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(onClick = vm::stopRun, modifier = Modifier.fillMaxWidth()) { Text("手動でストップ") }
            TextButton(onClick = vm::retryRun, modifier = Modifier.fillMaxWidth()) { Text("中止してやり直す") }
        }
        RunPhase.DONE -> {
            ui.runs[ui.pace]?.let { RunResultCard(it, ui.runAccuracy[ui.pace]) }
            Button(onClick = vm::backToPaces, modifier = Modifier.fillMaxWidth()) { Text("OK（ペースの選択に戻る）") }
            OutlinedButton(onClick = vm::retryRun, modifier = Modifier.fillMaxWidth()) { Text("この回をやり直す") }
        }
    }
}

/** ペースの選択画面。好きな順に 1 つずつ選んで計測する */
@Composable
private fun PaceChooser(ui: CalibrationUiState, vm: CalibrationViewModel) {
    StepTitle(
        "3. 計測",
        "測りたいペースを選んでください。どれからでも、1 つだけでも構いません。" +
            "3 つとも測ると、テンポによる歩幅の違いまでわかります",
    )
    Pace.entries.forEach { pace ->
        val run = ui.runs[pace]
        InfoCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "${pace.label}（${ui.tempos.getValue(pace)} BPM）",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (run == null) {
                        Text("未計測", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                    } else {
                        Text(
                            "歩幅 ${cm(run.stride)}・${run.cadence.roundToInt()} BPM・${run.stepCount} 歩",
                            color = SpotifyGreen,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        if (run.shouldRetry) {
                            Text("指定テンポからずれています", color = PaceYellow, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                if (run == null) {
                    Button(onClick = { vm.selectPace(pace) }) { Text("計測する") }
                } else {
                    OutlinedButton(onClick = { vm.selectPace(pace) }) { Text("もう一度") }
                }
            }
        }
    }
    Text(
        "1 回ごとにスタート地点に戻ってから計測してください",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Button(onClick = vm::showResult, enabled = ui.runs.isNotEmpty(), modifier = Modifier.fillMaxWidth()) {
        Text(if (ui.runs.isEmpty()) "1 つ以上計測してください" else "結果を見る（${ui.runs.size} 回分）")
    }
}

@Composable
private fun RunResultCard(run: CalibrationRun, accuracy: Float?) {
    InfoCard {
        Text("歩幅 ${cm(run.stride)}", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text("${"%.1f".format(run.distanceM)} m・${run.stepCount} 歩・実際のテンポ ${run.cadence.roundToInt()} BPM（指定 ${run.targetBpm}）")
        if (accuracy != null && accuracy > GpsAccuracyMonitor.REQUIRED_ACCURACY_M) {
            Text(
                "GPS 精度が ±${accuracy.roundToInt()} m だったため、歩幅の誤差が大きい可能性があります",
                color = PaceYellow,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        if (run.shouldRetry) {
            Text(
                "指定テンポから ${(run.tempoDeviation * 100).roundToInt()}% ずれています。やり直すとより正確になります",
                color = PaceYellow,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

// ---------- ステップ 4: 結果 ----------

@Composable
private fun ResultStep(
    ui: CalibrationUiState,
    vm: CalibrationViewModel,
    height: Int?,
    latest: CalibrationWithRuns?,
    onDone: () -> Unit,
) {
    val result = ui.result ?: return
    // 保存前の「前回」を覚えておく（保存すると latest が今回の結果に変わるため）
    val previous = remember { latest?.calibration }
    StepTitle("4. 結果", "ペースごとの歩幅と、テンポ → 歩幅の関係です")

    InfoCard {
        result.runs.forEach { run ->
            Row {
                Text(run.pace.label, modifier = Modifier.weight(1f))
                Text("${run.cadence.roundToInt()} BPM", modifier = Modifier.weight(1f), fontFamily = FontFamily.Monospace)
                Text(cm(run.stride), fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold)
            }
        }
        HorizontalDivider()
        Text(
            "代表の歩幅: ${cm(result.representativeStride)}" +
                if (result.normalRun == null) "（「普通」のテンポ ${result.normalTargetBpm} BPM での推定値）" else "（「普通」の計測値）",
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
        )
        ModelSummary(result)
    }

    val normal = result.representativeStride
    if (previous != null) {
        val rate = StrideCalibration.changeRate(previous.strideLength.toDouble(), normal)
        val sign = if (rate >= 0) "+" else ""
        InfoCard {
            Text(
                "前回 ${cm(previous.strideLength.toDouble())} → 今回 ${cm(normal)}（$sign${(rate * 100).roundToInt()}%）",
                style = MaterialTheme.typography.bodyMedium,
            )
            if (StrideCalibration.shouldRecommendRemeasure(previous.strideLength.toDouble(), normal)) {
                Text(
                    "前回から 10% 以上変わりました。条件（靴・道・体調）を確認して、もう一度計測することをおすすめします",
                    color = PaceYellow,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
    if (height != null && StrideCalibration.deviatesFromHeight(normal, height)) {
        Text(
            "身長からの推定歩幅（${cm(StrideCalibration.estimatedStrideFromHeight(height))}）と 30% 以上違います。距離の入力や歩数の数え漏れがないか確認してください",
            color = PaceRed,
            style = MaterialTheme.typography.bodySmall,
        )
    }

    if (ui.saved) {
        Text("保存しました", color = SpotifyGreen, style = MaterialTheme.typography.titleMedium)
        Button(onClick = onDone, modifier = Modifier.fillMaxWidth()) { Text("完了") }
    } else {
        Button(onClick = vm::save, modifier = Modifier.fillMaxWidth()) { Text("保存") }
        if (result.runs.size < Pace.entries.size) {
            OutlinedButton(onClick = vm::measureMore, modifier = Modifier.fillMaxWidth()) { Text("ほかのペースも測る") }
        }
        TextButton(onClick = vm::restart, modifier = Modifier.fillMaxWidth()) { Text("最初からやり直す") }
    }
}

@Composable
private fun ModelSummary(result: CalibrationResult) {
    if (result.runs.size == 1) {
        Text(
            "1 つのペースだけの計測なので、どのテンポでも同じ歩幅として扱います。" +
                "ほかのペースも測ると、テンポによる歩幅の違いを反映できます",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    } else if (result.modelIsNatural) {
        val per10 = result.model.slope * 10
        Text(
            "テンポが 10 BPM 上がると歩幅が約 ${(per10 * 100).let { "%.1f".format(it) }} cm 伸びます",
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            "ナビゲーションでは、この関係を使って必要なテンポを計算します",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    } else {
        Text(
            "速いテンポほど歩幅が伸びる関係になりませんでした。平均歩幅（${cm(result.model.intercept)}）を使います。" +
                "より正確にするには、メトロノームに合わせてやり直してください",
            color = PaceYellow,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

// ---------- 共通部品 ----------

@Composable
private fun StepTitle(title: String, subtitle: String) {
    Column {
        Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Text(subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun InfoCard(content: @Composable () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { content() }
    }
}

@Composable
private fun BigText(value: String, label: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, fontSize = 64.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    }
}

/** メトロノームの拍に合わせて広がるリング */
@Composable
private fun BeatPulse(beat: Int, active: Boolean, color: Color, content: @Composable () -> Unit) {
    val ring = remember { Animatable(0f) }
    LaunchedEffect(beat, active) {
        if (active) {
            ring.snapTo(0f)
            launch { ring.animateTo(1f, tween(350, easing = FastOutSlowInEasing)) }
        }
    }
    val base = if (active) color else MaterialTheme.colorScheme.onSurfaceVariant
    Box(Modifier.size(220.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val r = size.minDimension / 2 * 0.75f
            drawCircle(base.copy(alpha = 0.25f), radius = r, style = Stroke(width = 6.dp.toPx()))
            if (active && ring.value in 0.001f..0.999f) {
                drawCircle(
                    base.copy(alpha = 1f - ring.value),
                    radius = r + (size.minDimension / 2 - r) * ring.value,
                    style = Stroke(width = (8 * (1 - ring.value) + 1).dp.toPx()),
                )
            }
        }
        content()
    }
}

private fun cm(meters: Double): String = "%.1f cm".format(meters * 100)

private fun trim(d: Double): String = if (abs(d - d.roundToInt()) < 1e-9) "${d.roundToInt()}" else "%.1f".format(d)

private fun formatDate(epochMs: Long): String = SimpleDateFormat("yyyy/MM/dd", Locale.JAPAN).format(Date(epochMs))
