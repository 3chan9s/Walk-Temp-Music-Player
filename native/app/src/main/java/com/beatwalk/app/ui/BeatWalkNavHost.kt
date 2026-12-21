package com.beatwalk.app.ui

import androidx.compose.runtime.Composable
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.beatwalk.app.ui.bpm.BpmScreen
import com.beatwalk.app.ui.calibration.CalibrationScreen
import com.beatwalk.app.ui.home.MainScreen
import com.beatwalk.app.ui.home.SettingsScreen
import com.beatwalk.app.ui.nav.NavScreen
import com.beatwalk.app.ui.nav.NavSetupScreen
import com.beatwalk.app.ui.playlists.PlaylistDetailScreen
import com.beatwalk.app.ui.playlists.PlaylistsScreen
import com.beatwalk.app.ui.playlists.TrackSearchScreen
import com.beatwalk.app.ui.splash.SplashScreen
import com.beatwalk.app.ui.spotify.SpotifyLinkScreen

/** 画面遷移。仕様書 §10（S-01 / S-02 / S-03 / S-04 / S-05 / S-06 / S-09 + F-06 プレイリスト管理） */
object Routes {
    const val SPLASH = "splash"
    const val SPOTIFY = "spotify?onboarding={onboarding}"
    const val HOME = "home"
    const val BPM = "bpm"
    const val PLAYLISTS = "playlists"
    const val PLAYLIST_DETAIL = "playlist/{id}"
    const val SEARCH = "search"
    const val CALIBRATION = "calibration"
    const val NAV_SETUP = "nav/setup"
    const val NAV = "nav/run"
    const val HISTORY = "history"
    const val SETTINGS = "settings"
    const val HELP = "help"

    fun spotify(onboarding: Boolean) = "spotify?onboarding=$onboarding"
    fun playlist(id: String) = "playlist/${android.net.Uri.encode(id)}"
}

@Composable
fun BeatWalkNavHost() {
    val nav = rememberNavController()
    NavHost(navController = nav, startDestination = Routes.SPLASH) {
        composable(Routes.SPLASH) {
            SplashScreen(onReady = { loggedIn ->
                nav.navigate(if (loggedIn) Routes.HOME else Routes.spotify(onboarding = true)) {
                    popUpTo(Routes.SPLASH) { inclusive = true }
                }
            })
        }
        composable(
            Routes.SPOTIFY,
            arguments = listOf(navArgument("onboarding") { type = NavType.BoolType; defaultValue = false }),
        ) { entry ->
            val onboarding = entry.arguments?.getBoolean("onboarding") ?: false
            SpotifyLinkScreen(
                onboarding = onboarding,
                onContinue = {
                    if (onboarding) {
                        nav.navigate(Routes.HOME) { popUpTo(Routes.SPOTIFY) { inclusive = true } }
                    } else {
                        nav.popBackStack()
                    }
                },
            )
        }
        // アプリを開いたときの画面（BPM 連動 / ナビを切り替える）
        composable(Routes.HOME) {
            MainScreen(
                onOpenSettings = { nav.navigate(Routes.SETTINGS) },
                onOpenPlaylists = { nav.navigate(Routes.PLAYLISTS) },
                onOpenSpotify = { nav.navigate(Routes.spotify(onboarding = false)) },
                onNavStarted = { nav.navigate(Routes.NAV) { launchSingleTop = true } },
            )
        }
        composable(Routes.SETTINGS) {
            SettingsScreen(
                onBack = { nav.popBackStack() },
                onOpenPlaylists = { nav.navigate(Routes.PLAYLISTS) },
                onOpenSpotify = { nav.navigate(Routes.spotify(onboarding = false)) },
                onOpenCalibration = { nav.navigate(Routes.CALIBRATION) },
                onOpenHistory = { nav.navigate(Routes.HISTORY) },
                onOpenHelp = { nav.navigate(Routes.HELP) },
            )
        }
        composable(Routes.HELP) {
            com.beatwalk.app.ui.help.HelpScreen(onBack = { nav.popBackStack() })
        }
        composable(Routes.BPM) {
            BpmScreen(
                onBack = { nav.popBackStack() },
                onOpenPlaylists = { nav.navigate(Routes.PLAYLISTS) },
            )
        }
        composable(Routes.PLAYLISTS) {
            PlaylistsScreen(
                onBack = { nav.popBackStack() },
                onOpenPlaylist = { nav.navigate(Routes.playlist(it)) },
                onOpenSearch = { nav.navigate(Routes.SEARCH) },
            )
        }
        composable(
            Routes.PLAYLIST_DETAIL,
            arguments = listOf(navArgument("id") { type = NavType.StringType }),
        ) {
            PlaylistDetailScreen(onBack = { nav.popBackStack() })
        }
        composable(Routes.SEARCH) {
            TrackSearchScreen(onBack = { nav.popBackStack() })
        }
        composable(Routes.HISTORY) {
            com.beatwalk.app.ui.history.HistoryScreen(onBack = { nav.popBackStack() })
        }
        composable(Routes.CALIBRATION) {
            CalibrationScreen(onBack = { nav.popBackStack() })
        }
        composable(Routes.NAV_SETUP) {
            NavSetupScreen(
                onBack = { nav.popBackStack() },
                onStarted = { nav.navigate(Routes.NAV) { popUpTo(Routes.NAV_SETUP) { inclusive = true } } },
            )
        }
        composable(Routes.NAV) {
            NavScreen(
                // 終了したらホームへ（二重に呼ばれてもホームより前には戻らない）
                onClose = { nav.popBackStack(Routes.HOME, inclusive = false) },
                onOpenPlayer = { nav.navigate(Routes.BPM) },
            )
        }
    }
}
