package com.beatwalk.app.ui.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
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
) {
    var text by remember { mutableStateOf(initialBpm?.roundToInt()?.toString().orEmpty()) }
    val taps = remember { mutableStateListOf<Long>() }
    val parsed = text.toFloatOrNull()?.takeIf { it in 30f..250f }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(
                    value = text,
                    onValueChange = { v -> text = v.filter { it.isDigit() || it == '.' }.take(6) },
                    label = { Text("BPM") },
                    singleLine = true,
                    isError = text.isNotEmpty() && parsed == null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(onClick = {
                        val now = System.currentTimeMillis()
                        if (taps.isNotEmpty() && now - taps.last() > 2_000) taps.clear()
                        taps.add(now)
                        while (taps.size > 9) taps.removeAt(0)
                        if (taps.size >= 3) {
                            val bpm = 60_000.0 * (taps.size - 1) / (taps.last() - taps.first())
                            text = bpm.roundToInt().toString()
                        }
                    }) { Text("タップテンポ (${taps.size})") }
                }
                Text(
                    "曲を聴きながらビートに合わせてタップすると BPM を推定します",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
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
