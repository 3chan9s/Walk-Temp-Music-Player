package com.beatwalk.app.ui.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.clickable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import coil3.compose.AsyncImage
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.beatwalk.app.data.auth.SpotifyAuthException
import com.beatwalk.app.data.spotify.SpotifyRemoteException
import retrofit2.HttpException
import java.io.IOException
import kotlin.math.roundToInt

/** 例外をユーザー向けメッセージに変換する。仕様書 §9 エラーハンドリング */
fun Throwable.toUserMessage(): String = when (this) {
    is IOException -> "ネットワークに接続できません。オフラインで利用できる機能に限定されます"
    is HttpException -> when (code()) {
        401 -> "Spotify の認証が切れました。再ログインしてください"
        403 -> "Spotify に拒否されました (403)。Development Mode の制限（所有プレイリストのみ等）を確認してください"
        404 -> "Spotify 上に見つかりませんでした (404)"
        429 -> "Spotify のレート制限中です。しばらく待ってから再試行してください"
        else -> "Spotify API エラー (${code()})"
    }
    is SpotifyAuthException, is SpotifyRemoteException -> message ?: "Spotify エラー"
    else -> message ?: "エラーが発生しました"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackTopBar(title: String, onBack: () -> Unit, actions: @Composable () -> Unit = {}) {
    TopAppBar(
        title = { Text(title) },
        navigationIcon = {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "戻る") }
        },
        actions = { actions() },
    )
}

/**
 * 曲の BPM を手入力 / タップテンポで登録するダイアログ（F-06 プレイリスト管理）
 */
@Composable
fun BpmEditDialog(
    title: String,
    subtitle: String,
    initialBpm: Float?,
    onDismiss: () -> Unit,
    onSave: (Float?) -> Unit,
    allowClear: Boolean = true,
    /** この曲が今流れているか */
    playing: Boolean = false,
    /** 曲を流す / 止める（null ならボタンを出さない） */
    onPlayToggle: (() -> Unit)? = null,
    /** 曲のアルバムアート（再生ボタンに表示） */
    imageUrl: String? = null,
    /** ダイアログが閉じたとき（保存・キャンセル・外側タップ・画面を離れたとき）。流した曲を止めるのに使う */
    onClosed: (() -> Unit)? = null,
) {
    val currentOnClosed by rememberUpdatedState(onClosed)
    DisposableEffect(Unit) { onDispose { currentOnClosed?.invoke() } }
    var text by remember { mutableStateOf(initialBpm?.roundToInt()?.toString().orEmpty()) }
    val taps = remember { mutableStateListOf<Long>() }
    val parsed = text.toFloatOrNull()?.takeIf { it in 30f..250f }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                // BPM 連動画面と同じ見せ方: 大きな等幅の数字＋下に「BPM」。数字をタップすると直接入力できる
                val invalid = text.isNotEmpty() && parsed == null
                // BPM の数字と TAP ボタンを横に並べる
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    BasicTextField(
                        value = text,
                        onValueChange = { v -> text = v.filter { it.isDigit() || it == '.' }.take(5) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        textStyle = TextStyle(
                            fontSize = 48.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                            textAlign = TextAlign.Center,
                            color = if (invalid) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                        ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        modifier = Modifier.width(120.dp),
                        decorationBox = { inner ->
                            Box(contentAlignment = Alignment.Center) {
                                if (text.isEmpty()) {
                                    Text(
                                        "--",
                                        fontSize = 48.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = FontFamily.Monospace,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                inner()
                            }
                        },
                    )
                    Text(
                        if (invalid) "30〜250 で入力" else "BPM",
                        color = if (invalid) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                // タップテンポ: 押しやすい大きなボタン。押した瞬間に反応するよう押下で数える
                var pressed by remember { mutableStateOf(false) }
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(116.dp)
                        .clip(CircleShape)
                        .background(
                            if (pressed) MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
                            else MaterialTheme.colorScheme.secondaryContainer,
                        )
                        .pointerInput(Unit) {
                            detectTapGestures(onPress = {
                                pressed = true
                                val now = System.currentTimeMillis()
                                if (taps.isNotEmpty() && now - taps.last() > 2_000) taps.clear()
                                taps.add(now)
                                while (taps.size > 9) taps.removeAt(0)
                                if (taps.size >= 3) {
                                    val bpm = 60_000.0 * (taps.size - 1) / (taps.last() - taps.first())
                                    text = bpm.roundToInt().toString()
                                }
                                tryAwaitRelease()
                                pressed = false
                            })
                        },
                ) {
                    Text("TAP", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSecondaryContainer)
                }
                }
                Text(
                    "曲を聴きながら、ビートに合わせて TAP を押すと BPM を推定します",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                HorizontalDivider()
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    // 曲（下に表示）: アルバムアートに再生 / 一時停止マーク。流しながらタップできる
                    if (onPlayToggle != null) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(80.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .clickable(onClick = onPlayToggle),
                        ) {
                            if (imageUrl != null) {
                                AsyncImage(model = imageUrl, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                            }
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.size(40.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.55f)),
                            ) {
                                Icon(
                                    if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                    contentDescription = if (playing) "一時停止" else "この曲を流す",
                                    tint = Color.White,
                                )
                            }
                        }
                    }
                    Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                }
            }
        },
        confirmButton = {
            TextButton(enabled = parsed != null, onClick = { onSave(parsed) }) { Text("保存") }
        },
        dismissButton = {
            Row {
                if (allowClear && initialBpm != null) TextButton(onClick = { onSave(null) }) { Text("BPM を削除") }
                TextButton(onClick = onDismiss) { Text("キャンセル") }
            }
        },
    )
}
