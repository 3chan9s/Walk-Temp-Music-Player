package com.beatwalk.app.ui.nav

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import com.beatwalk.app.data.nav.google.GoogleMapsKeyStore
import com.beatwalk.app.data.nav.google.GoogleMapsServices
import com.beatwalk.app.data.nav.google.GoogleMapsStatus
import com.beatwalk.app.ui.theme.PaceRed
import com.beatwalk.app.ui.theme.SpotifyGreen
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class GoogleMapsKeyViewModel @Inject constructor(
    private val keys: GoogleMapsKeyStore,
    private val google: GoogleMapsServices,
    status: GoogleMapsStatus,
) : ViewModel() {
    val key = keys.key
    val lastError = status.lastError

    /** キーで Google に 1 回だけ問い合わせて、使えるか確かめる（「東京駅」を検索する） */
    suspend fun test(key: String): String = try {
        val n = google.search(key.trim(), "東京駅", null).places.size
        if (n > 0) "使えます（場所の検索ができました）" else "つながりましたが、結果がありませんでした"
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        "使えませんでした: ${e.message ?: e.javaClass.simpleName}"
    }

    fun save(key: String?) = keys.set(key)
}

/**
 * Google Maps Platform の API キーを入れるダイアログ。
 * 入れると、場所の検索・徒歩ルート・電車ルートに Google を使う（地図の表示は OpenStreetMap のまま）。
 */
@Composable
fun GoogleMapsKeyDialog(onDismiss: () -> Unit, vm: GoogleMapsKeyViewModel = hiltViewModel()) {
    val saved by vm.key.collectAsState()
    val lastError by vm.lastError.collectAsState()
    var input by remember { mutableStateOf(saved.orEmpty()) }
    var show by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Google Maps を使う") },
        text = {
            Column {
                Text(
                    "Google Maps Platform の API キーをお持ちなら、場所の検索・徒歩ルート・電車ルートに Google を使えます。" +
                        "キーには「Places API (New)」と「Routes API」を有効にしてください。料金はキーの持ち主に請求されます。",
                    style = MaterialTheme.typography.bodySmall,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "キーはこの端末の中だけに保存します。使うと、検索語と現在地・目的地が Google に送られます。" +
                        "Google で失敗したときは、これまでの地図データ（OpenStreetMap など）で探します。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it; result = null },
                    label = { Text("API キー") },
                    singleLine = true,
                    visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    trailingIcon = { TextButton(onClick = { show = !show }) { Text(if (show) "隠す" else "表示") } },
                )
                TextButton(
                    enabled = input.isNotBlank() && !testing,
                    onClick = {
                        testing = true
                        scope.launch { result = vm.test(input); testing = false }
                    },
                ) { Text(if (testing) "確認中…" else "このキーを試す") }
                result?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = if (it.startsWith("使えます")) SpotifyGreen else PaceRed)
                }
                if (saved != null && result == null) {
                    Text(
                        lastError?.let { "前回 Google で失敗しました: $it" } ?: "Google を使っています",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (lastError != null) PaceRed else SpotifyGreen,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { vm.save(input); onDismiss() }, enabled = input.isNotBlank()) { Text("保存") }
        },
        dismissButton = {
            if (saved != null) {
                TextButton(onClick = { vm.save(null); onDismiss() }) { Text("使わない（キーを消す）") }
            } else {
                TextButton(onClick = onDismiss) { Text("閉じる") }
            }
        },
    )
}
