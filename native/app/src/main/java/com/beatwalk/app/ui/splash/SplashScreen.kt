package com.beatwalk.app.ui.splash

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.beatwalk.app.data.auth.AuthState
import com.beatwalk.app.data.auth.SpotifyAuthRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/** S-01 スプラッシュ: 初期化と Spotify 認証確認 */
@HiltViewModel
class SplashViewModel @Inject constructor(auth: SpotifyAuthRepository) : ViewModel() {
    private val _loggedIn = MutableStateFlow<Boolean?>(null)
    val loggedIn: StateFlow<Boolean?> = _loggedIn

    init {
        viewModelScope.launch {
            auth.initialize()
            delay(500)
            _loggedIn.value = auth.state.value == AuthState.LoggedIn
        }
    }
}

@Composable
fun SplashScreen(onReady: (loggedIn: Boolean) -> Unit, vm: SplashViewModel = hiltViewModel()) {
    val loggedIn by vm.loggedIn.collectAsStateWithLifecycle()
    LaunchedEffect(loggedIn) { loggedIn?.let(onReady) }
    Column(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            Icons.AutoMirrored.Filled.DirectionsWalk, contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier,
        )
        Text("BeatWalk", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
        Text("歩くテンポに、音楽を。", color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
