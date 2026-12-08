package com.beatwalk.app.ui.nav.map

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import com.beatwalk.app.domain.nav.GeoPoint

/**
 * ナビゲーションの地図（提供元に依存しない入口）。
 *
 * 画面側はこの関数だけを使う。現在は OpenStreetMap（osmdroid）で描画している。
 * Google Maps に替える場合は Maps Compose で同じ引数の実装を作り、ここの呼び出し先を替える。
 *
 * @param myLocation 現在地（青い点）
 * @param destination 目的地（ピン）
 * @param route ルートの折れ線
 * @param followMyLocation true なら現在地が動くたびに地図の中心を合わせる（ナビ中）
 * @param headingUp true ならスマホが向いている方角（進行方向）を地図の上にする。false なら今の回転のまま
 * @param onUserGesture 利用者が地図をドラッグ・回転・ピンチしたとき（追従をやめる合図に使う）
 * @param onTap 地図をタップした地点（目的地の指定に使う。不要なら null）
 * @param candidates 検索結果の候補地点（小さな丸で表示）
 * @param onCandidateTap 候補の丸をタップしたとき（候補の番号）
 * @param lines 色分けして描く線（電車ルートの路線の色など）。空でなければ [route] の代わりに描く（[route] は表示範囲の計算に使う）
 */
@Composable
fun NavMap(
    modifier: Modifier = Modifier,
    myLocation: GeoPoint?,
    destination: GeoPoint?,
    route: List<GeoPoint>,
    followMyLocation: Boolean = false,
    headingUp: Boolean = false,
    onUserGesture: (() -> Unit)? = null,
    onTap: ((GeoPoint) -> Unit)? = null,
    candidates: List<GeoPoint> = emptyList(),
    onCandidateTap: ((Int) -> Unit)? = null,
    lines: List<MapLine> = emptyList(),
) {
    OsmNavMap(
        // 地図ビューは自分の範囲外にも描画するため、範囲内で切り取る（上の検索欄に重ならないように）
        modifier = modifier.clipToBounds(),
        myLocation = myLocation,
        destination = destination,
        route = route,
        followMyLocation = followMyLocation,
        headingUp = headingUp,
        onUserGesture = onUserGesture,
        onTap = onTap,
        candidates = candidates,
        onCandidateTap = onCandidateTap,
        lines = lines,
    )
}

/**
 * 地図に描く色付きの線
 * @param color 0xRRGGBB
 * @param dashed 点線（徒歩の区間など）
 */
data class MapLine(val points: List<GeoPoint>, val color: Int, val dashed: Boolean = false)
