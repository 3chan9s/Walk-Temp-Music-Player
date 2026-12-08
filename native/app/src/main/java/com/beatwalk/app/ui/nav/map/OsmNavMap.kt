package com.beatwalk.app.ui.nav.map

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.MotionEvent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.beatwalk.app.BuildConfig
import com.beatwalk.app.domain.nav.GeoPoint
import org.osmdroid.config.Configuration
import org.osmdroid.events.MapEventsReceiver
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import org.osmdroid.views.overlay.gestures.RotationGestureOverlay
import kotlin.math.abs
import org.osmdroid.util.GeoPoint as OsmGeoPoint

/**
 * osmdroid（OpenStreetMap）による地図。[NavMap] からだけ呼ぶ。
 * タイルの利用規約に沿ってアプリを識別できる User-Agent を設定する。
 */
@Composable
internal fun OsmNavMap(
    modifier: Modifier,
    myLocation: GeoPoint?,
    destination: GeoPoint?,
    route: List<GeoPoint>,
    followMyLocation: Boolean,
    headingUp: Boolean,
    onUserGesture: (() -> Unit)?,
    onTap: ((GeoPoint) -> Unit)?,
    candidates: List<GeoPoint>,
    onCandidateTap: ((Int) -> Unit)?,
    lines: List<MapLine>,
) {
    val currentOnCandidateTap by rememberUpdatedState(onCandidateTap)
    val context = LocalContext.current
    val currentOnTap by rememberUpdatedState(onTap)
    val currentOnGesture by rememberUpdatedState(onUserGesture)
    val holder = remember {
        OsmMapHolder(context, onTap = { p -> currentOnTap?.invoke(p) }, onGesture = { currentOnGesture?.invoke() })
    }
    // 進行方向を上にする（コンパス）。画面が表示されている間だけセンサーを使う
    val heading = remember { HeadingSensor(context) { deg -> holder.setHeading(deg) } }
    holder.headingUp = headingUp
    LaunchedEffect(myLocation) { myLocation?.let { heading.setLocation(it.latitude, it.longitude) } }

    // 地図のライフサイクル（タイルの読み込みを止める・再開する）
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> holder.map.onResume()
                Lifecycle.Event.ON_PAUSE -> holder.map.onPause()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            holder.map.onDetach()
        }
    }
    if (headingUp) {
        DisposableEffect(lifecycleOwner) {
            val observer = LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_RESUME -> heading.start()
                    Lifecycle.Event.ON_PAUSE -> heading.stop()
                    else -> Unit
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose {
                lifecycleOwner.lifecycle.removeObserver(observer)
                heading.stop()
            }
        }
    }

    // 最初に現在地が分かったら、そこを中心にする
    // 最初に現在地が分かったら、現在地に寄って拡大する（追従を再開したときも同じ）
    var centeredOnce by remember { mutableStateOf(false) }
    LaunchedEffect(myLocation, followMyLocation) {
        val p = myLocation ?: return@LaunchedEffect
        when {
            !centeredOnce -> {
                holder.focusOn(p, if (followMyLocation) OsmMapHolder.NAV_ZOOM else OsmMapHolder.FOCUS_ZOOM)
                centeredOnce = true
            }
            followMyLocation -> holder.map.controller.animateTo(p.toOsm())
        }
    }
    // 追従を再開したら（「進行方向を上に」ボタン）現在地に寄って拡大し直す
    LaunchedEffect(followMyLocation) {
        if (followMyLocation && centeredOnce) myLocation?.let { holder.focusOn(it, OsmMapHolder.NAV_ZOOM) }
    }
    // 目的地を決めてルートが出たら、ルート全体が見えるように引く（ナビ中は現在地を追うので行わない）
    LaunchedEffect(route) {
        if (route.size >= 2 && !followMyLocation) holder.zoomToRoute(route)
    }

    AndroidView(
        modifier = modifier,
        factory = { holder.map },
        update = { holder.render(myLocation, destination, route, candidates, lines) { i -> currentOnCandidateTap?.invoke(i) } },
    )
}

private class OsmMapHolder(context: Context, onTap: (GeoPoint) -> Unit, private val onGesture: () -> Unit) {
    val map: MapView

    /** true の間はコンパスの向きで地図を回す */
    @Volatile var headingUp = false

    /** ドラッグ・回転・ピンチの検出 */
    private val touchSlop = android.view.ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var gestureReported = false

    private val routeLine = Polyline().apply {
        outlinePaint.color = Color.parseColor("#1DB954")
        outlinePaint.strokeWidth = 12f
    }
    private val destinationMarker: Marker
    private val myLocationMarker: Marker

    init {
        Configuration.getInstance().apply {
            load(context, context.getSharedPreferences("osmdroid", Context.MODE_PRIVATE))
            userAgentValue = "BeatWalk/${BuildConfig.VERSION_NAME} (${BuildConfig.APPLICATION_ID})"
        }
        map = MapView(context).apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            zoomController.setVisibility(org.osmdroid.views.CustomZoomButtonsController.Visibility.NEVER)
            controller.setZoom(DEFAULT_ZOOM)
            controller.setCenter(OsmGeoPoint(35.681236, 139.767125)) // 現在地が分かるまでの仮の中心（東京駅）
            minZoomLevel = 4.0
            maxZoomLevel = 19.0
        }
        destinationMarker = Marker(map).apply {
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
            title = "目的地"
        }
        myLocationMarker = Marker(map).apply {
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
            icon = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#2F80ED"))
                setStroke(6, Color.WHITE)
                setSize(44, 44)
            }
            setInfoWindow(null)
        }
        // 2 本指で地図を回せるようにする
        map.overlays.add(RotationGestureOverlay(map).apply { isEnabled = true })
        map.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = ev.x; downY = ev.y; gestureReported = false
                }
                MotionEvent.ACTION_POINTER_DOWN -> reportGesture()
                MotionEvent.ACTION_MOVE ->
                    if (ev.pointerCount > 1 || abs(ev.x - downX) > touchSlop || abs(ev.y - downY) > touchSlop) reportGesture()
            }
            false // 地図自身の操作はそのまま行う
        }
        map.overlays.add(MapEventsOverlay(object : MapEventsReceiver {
            override fun singleTapConfirmedHelper(p: OsmGeoPoint): Boolean {
                onTap(GeoPoint(p.latitude, p.longitude))
                return true
            }

            override fun longPressHelper(p: OsmGeoPoint): Boolean = false
        }))
    }

    /** 検索結果の候補（オレンジの小さな丸） */
    private val candidateMarkers = mutableListOf<Marker>()

    /** 色付きの線（電車ルート） */
    private val linePolylines = mutableListOf<Polyline>()
    private var lastLines: List<MapLine> = emptyList()

    fun render(
        myLocation: GeoPoint?,
        destination: GeoPoint?,
        route: List<GeoPoint>,
        candidates: List<GeoPoint> = emptyList(),
        lines: List<MapLine> = emptyList(),
        onCandidateTap: (Int) -> Unit = {},
    ) {
        val overlays = map.overlays
        // 色付きの線は内容が変わったときだけ作り直す
        if (lines != lastLines) {
            overlays.removeAll(linePolylines)
            linePolylines.clear()
            lines.filter { it.points.size >= 2 }.forEach { l ->
                linePolylines += Polyline().apply {
                    outlinePaint.color = Color.rgb((l.color shr 16) and 0xff, (l.color shr 8) and 0xff, l.color and 0xff)
                    outlinePaint.strokeWidth = if (l.dashed) 8f else 14f
                    outlinePaint.strokeCap = android.graphics.Paint.Cap.ROUND
                    if (l.dashed) outlinePaint.pathEffect = android.graphics.DashPathEffect(floatArrayOf(18f, 14f), 0f)
                    setPoints(l.points.map { it.toOsm() })
                    infoWindow = null
                }
            }
            lastLines = lines
        }
        overlays.removeAll(linePolylines)
        overlays.removeAll(candidateMarkers)
        candidateMarkers.clear()
        candidates.forEachIndexed { i, p ->
            // 選んだ目的地と同じ地点はピンで出すので丸は省く
            if (p == destination) return@forEachIndexed
            candidateMarkers += Marker(map).apply {
                position = p.toOsm()
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                icon = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.parseColor("#F2994A"))
                    setStroke(5, Color.WHITE)
                    setSize(40, 40)
                }
                setInfoWindow(null)
                setOnMarkerClickListener { _, _ ->
                    onCandidateTap(i)
                    true
                }
            }
        }
        // 候補は目的地のピン・現在地より下に描く
        overlays.addAll(candidateMarkers)
        overlays.remove(routeLine)
        overlays.remove(destinationMarker)
        overlays.remove(myLocationMarker)
        if (linePolylines.isNotEmpty()) {
            overlays.addAll(linePolylines)
        } else if (route.size >= 2) {
            routeLine.setPoints(route.map { it.toOsm() })
            overlays.add(routeLine)
        }
        if (destination != null) {
            destinationMarker.position = destination.toOsm()
            overlays.add(destinationMarker)
        }
        if (myLocation != null) {
            myLocationMarker.position = myLocation.toOsm()
            overlays.add(myLocationMarker)
        }
        map.invalidate()
    }

    private fun reportGesture() {
        if (gestureReported) return
        gestureReported = true
        headingUp = false // 次のセンサー値で回し戻さないよう、すぐ止める
        onGesture()
    }

    /** スマホの向き（真北から時計回りの度）が上になるように地図を回す */
    fun setHeading(degrees: Float) {
        if (!headingUp) return
        map.mapOrientation = -degrees
    }

    /** ルート全体が画面に収まるように表示する */
    fun zoomToRoute(route: List<GeoPoint>) {
        val box = BoundingBox.fromGeoPoints(route.map { it.toOsm() })
        map.post {
            val shortSide = minOf(map.width, map.height)
            if (shortSide < MIN_FIT_PX) {
                // 地図が小さすぎる（検索結果の一覧などで押しつぶされている）と、余白を引いた表示範囲が
                // 0 以下になって osmdroid の計算が終わらなくなる。そのときは中心を合わせるだけにする
                map.controller.animateTo(box.centerWithDateLine)
                return@post
            }
            // 余白は地図の短い辺の 1/6 まで
            val border = minOf(ROUTE_BORDER_PX, shortSide / 6)
            map.zoomToBoundingBox(box.increaseByScale(1.3f), true, border)
        }
    }

    /** その地点を中心に、指定の拡大率まで寄る */
    fun focusOn(point: GeoPoint, zoom: Double) {
        map.post { map.controller.animateTo(point.toOsm(), zoom, FOCUS_ANIMATION_MS) }
    }

    companion object {
        /** 現在地が分かるまでの表示 */
        const val DEFAULT_ZOOM = 16.0
        /** 現在地に寄ったときの拡大率（スマホの画面幅でおよそ 500 m 四方） */
        const val FOCUS_ZOOM = 18.0
        /** ナビ中（現在地を追うとき）の拡大率（およそ 250 m 四方） */
        const val NAV_ZOOM = 19.0
        private const val FOCUS_ANIMATION_MS = 600L
        private const val ROUTE_BORDER_PX = 80
        /** これより小さい地図ではルート全体への拡大縮小をしない */
        private const val MIN_FIT_PX = 200
    }
}

private fun GeoPoint.toOsm() = OsmGeoPoint(latitude, longitude)
