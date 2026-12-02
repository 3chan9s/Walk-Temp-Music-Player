package com.beatwalk.app.ui.common

import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs

/**
 * iPhone のアラーム設定のような、上下に回して選ぶホイール（ドラムロール）。
 * 端まで回すと最初に戻る（ループ）。中央の行が選択中。
 *
 * @param count 項目数（例: 時なら 24）
 * @param initialIndex 最初に選ばれている項目
 * @param onSelected 選択中の項目が変わったとき（回している途中も呼ばれる）
 */
@Composable
fun WheelPicker(
    count: Int,
    initialIndex: Int,
    onSelected: (Int) -> Unit,
    modifier: Modifier = Modifier,
    /**
     * 外から値を変えたいとき（ボタンで時刻を決めたときなど）。[jumpKey] が変わるたびに、
     * 今の位置から近い向きに回ってこの値で止まる
     */
    jumpTo: Int? = null,
    jumpKey: Any? = null,
    itemHeight: Dp = 44.dp,
    visibleItems: Int = 5,
    label: (Int) -> String,
) {
    val half = visibleItems / 2
    // 十分大きな件数にして中央から始めることで、どちらに回しても端に当たらない（疑似ループ）
    val total = count * LOOPS
    val startIndex = remember(count) { (total / 2) - (total / 2) % count + initialIndex }
    val state = rememberLazyListState(initialFirstVisibleItemIndex = startIndex - half)
    // 1 行ずつピタッと止まる（先頭揃え。表示行数が奇数なので、先頭 + half 行目が中央に来る）
    val fling = rememberSnapFlingBehavior(lazyListState = state)
    val itemHeightPx = with(LocalDensity.current) { itemHeight.toPx() }

    val centerIndex by remember {
        derivedStateOf {
            val extra = if (state.firstVisibleItemScrollOffset > itemHeightPx / 2) 1 else 0
            state.firstVisibleItemIndex + half + extra
        }
    }
    val currentOnSelected by rememberUpdatedState(onSelected)
    LaunchedEffect(centerIndex) { currentOnSelected(centerIndex % count) }
    // 外から値を指定されたら、今の位置から近い向きに回す
    LaunchedEffect(jumpKey) {
        val v = jumpTo ?: return@LaunchedEffect
        val current = centerIndex % count
        if (v == current) return@LaunchedEffect
        var delta = (v - current) % count
        if (delta > count / 2) delta -= count
        if (delta < -count / 2) delta += count
        state.animateScrollToItem(centerIndex + delta - half)
    }

    Box(modifier.height(itemHeight * visibleItems), contentAlignment = Alignment.Center) {
        LazyColumn(state = state, flingBehavior = fling, modifier = Modifier.fillMaxSize()) {
            items(total) { index ->
                // 中央からの距離で薄く・小さく・少し傾けて、ドラムの奥行きを出す
                val distance by remember {
                    derivedStateOf {
                        val scrolled = state.firstVisibleItemIndex + state.firstVisibleItemScrollOffset / itemHeightPx
                        index - (scrolled + half)
                    }
                }
                Box(
                    Modifier
                        .height(itemHeight)
                        .fillParentMaxWidth()
                        .graphicsLayer {
                            val d = abs(distance).coerceAtMost(half + 1f)
                            alpha = (1f - d * 0.32f).coerceAtLeast(0.12f)
                            scaleX = 1f - d * 0.06f
                            scaleY = 1f - d * 0.06f
                            rotationX = (distance * -18f).coerceIn(-60f, 60f)
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label(index % count),
                        fontSize = 26.sp,
                        fontWeight = if (index == centerIndex) FontWeight.SemiBold else FontWeight.Normal,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }
    }
}

private const val LOOPS = 1000
