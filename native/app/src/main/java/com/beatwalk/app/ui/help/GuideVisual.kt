package com.beatwalk.app.ui.help

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.beatwalk.app.R
import com.beatwalk.app.ui.theme.SpotifyGreen
import kotlinx.coroutines.launch

/**
 * 画面の 1 か所の説明。
 * 位置はスクリーンショット（540 × 997）の座標で書く。(tx, ty) が指す場所、(bx, by) が吹き出しの中心
 */
data class Callout(val tx: Int, val ty: Int, val bx: Int, val by: Int, val text: String)

/** スクリーンショット 1 枚と、その上の吹き出し・下の補足 */
data class GuidePage(
    val title: String,
    @DrawableRes val image: Int,
    val callouts: List<Callout>,
    /** 吹き出しに書ききれないこと（「くわしい説明」の見出しも案内する） */
    val note: String,
)

private const val IMG_W = 540f
private const val IMG_H = 997f

/** 画面で見るガイド。スクリーンショットは地図など居場所が分かる部分をモザイクにしてある */
val GUIDE_PAGES = listOf(
    GuidePage(
        "1. BPM 連動（アプリを開いた画面）",
        R.drawable.guide_bpm,
        listOf(
            Callout(42, 44, 110, 272, "設定：ほかの機能とこのガイド"),
            Callout(497, 44, 430, 272, "プレイリスト管理"),
            Callout(270, 134, 300, 196, "BPM 連動とナビを切り替え"),
            Callout(370, 367, 445, 380, "今の歩くテンポ（1 分の歩数）"),
            Callout(270, 605, 120, 530, "流れている曲の BPM と、歩くテンポとの差"),
            Callout(270, 955, 270, 860, "歩きながら押すと、テンポに合う曲が流れる"),
        ),
        "歩くテンポが変わると、合う曲に切り替わります。BPM が登録された曲だけが流れるので、先に「プレイリスト・BPM 管理」で曲を登録してください（くわしい説明の「はじめに」「BPM 連動」）。",
    ),
    GuidePage(
        "2. ナビ：目的地を決める",
        R.drawable.guide_pick,
        listOf(
            Callout(250, 226, 330, 296, "目的地を入れて 🔍"),
            Callout(225, 395, 300, 470, "候補をタップすると地図にピン"),
            Callout(270, 660, 270, 662, "地図をタップしても選べる"),
            Callout(270, 940, 300, 868, "押すと目的地が決まる"),
        ),
        "検索結果は近い順に並びます。見つからないときは、言葉を短くするか、駅名・施設名で探すか、地図をタップしてください。（ガイドの画像では、地図と距離をモザイクにしています）",
    ),
    GuidePage(
        "3. ナビ：行き方を選ぶ（徒歩）",
        R.drawable.guide_way,
        listOf(
            Callout(270, 435, 270, 435, "地図に目的地までのルート"),
            Callout(472, 742, 360, 700, "目的地を選び直す"),
            Callout(270, 826, 270, 778, "徒歩・電車・電車＋バス"),
            Callout(270, 952, 270, 905, "着きたい時刻 → 間に合うテンポを計算"),
        ),
        "徒歩では、到着したい時刻を決めると「ナビを開始」が押せるようになります。必要なテンポの曲を流しながら、曲がる場所を案内します。間に合わないほど速いテンポが必要なときは、そう表示されます（くわしい説明の「ナビ」）。",
    ),
    GuidePage(
        "4. ナビ：行き方を選ぶ（電車）",
        R.drawable.guide_train,
        listOf(
            Callout(60, 715, 130, 260, "着きたい時刻（決めなければ今から出発）"),
            Callout(455, 825, 415, 300, "歩き出す → 電車 → 目的地に着く時刻"),
            Callout(445, 886, 405, 430, "乗換の回数・全体の時間・運賃"),
            Callout(345, 940, 440, 972, "この便で案内を始める"),
        ),
        "候補はタップで選び、下にスクロールすると「詳細」で途中の駅・乗り換え・降りる駅の出口が見られます。「今すぐ早歩き ○ BPM で間に合う」と出た便は、早歩きが必要です。運賃が出ない会社は「駅すぱあとで運賃を見る（Chrome）」で確かめられます（くわしい説明の「電車の運賃・運行情報・出口」）。",
    ),
    GuidePage(
        "5. 設定（左上の歯車）",
        R.drawable.guide_settings,
        listOf(
            Callout(80, 172, 380, 256, "迷ったらここ（このガイド）"),
            Callout(80, 332, 380, 416, "歩幅を測ると、ナビが正確に"),
            Callout(80, 490, 380, 574, "まずここで曲と BPM を登録"),
            Callout(80, 650, 380, 732, "歩いた記録・グラフ"),
            Callout(80, 810, 380, 892, "最初にログインと接続"),
        ),
        "いちばん下の「Google Maps」は、Google の API キーを持っている人だけが使います（なくても使えます）。各機能の使い方は「くわしい説明」にあります。",
    ),
)

/** 「画面で見る」: 左右にめくって 1 枚ずつ見る */
@Composable
fun VisualGuide(modifier: Modifier = Modifier) {
    val pager = rememberPagerState { GUIDE_PAGES.size }
    val scope = rememberCoroutineScope()
    Column(modifier) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { scope.launch { pager.animateScrollToPage(pager.currentPage - 1) } }, enabled = pager.currentPage > 0) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "前の画面")
            }
            Text(
                GUIDE_PAGES[pager.currentPage].title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f),
            )
            IconButton(
                onClick = { scope.launch { pager.animateScrollToPage(pager.currentPage + 1) } },
                enabled = pager.currentPage < GUIDE_PAGES.lastIndex,
            ) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "次の画面") }
        }
        // ページの点
        Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), horizontalArrangement = Arrangement.Center) {
            GUIDE_PAGES.indices.forEach { i ->
                Box(
                    Modifier
                        .padding(horizontal = 3.dp)
                        .size(if (i == pager.currentPage) 8.dp else 6.dp)
                        .clip(CircleShape)
                        .background(if (i == pager.currentPage) SpotifyGreen else MaterialTheme.colorScheme.outline),
                )
            }
        }
        HorizontalPager(pager, Modifier.fillMaxWidth().weight(1f), beyondViewportPageCount = 1) { page ->
            val p = GUIDE_PAGES[page]
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                AnnotatedScreenshot(p)
                Text(p.note, style = MaterialTheme.typography.bodyMedium)
                Text(
                    "← 左右にめくると次の画面",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 16.dp),
                )
            }
        }
    }
}

/** スクリーンショットに、番号の印・線・吹き出しを重ねる */
@Composable
private fun AnnotatedScreenshot(page: GuidePage) {
    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp)),
    ) {
        val w = maxWidth
        val h = w * (IMG_H / IMG_W)
        Box(Modifier.fillMaxWidth().height(h)) {
            Image(
                painterResource(page.image),
                contentDescription = page.title,
                contentScale = ContentScale.FillBounds,
                modifier = Modifier.fillMaxSize(),
            )
            // 画面を少し暗くして、吹き出しを目立たせる
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f)))
            // 指している場所への線と、番号の印
            Canvas(Modifier.fillMaxSize()) {
                val sx = size.width / IMG_W
                val sy = size.height / IMG_H
                page.callouts.forEach { c ->
                    val t = Offset(c.tx * sx, c.ty * sy)
                    val b = Offset(c.bx * sx, c.by * sy)
                    drawLine(Color.White, b, t, strokeWidth = 2.dp.toPx())
                    drawCircle(Color.White, radius = 9.dp.toPx(), center = t)
                    drawCircle(SpotifyGreen, radius = 7.dp.toPx(), center = t)
                }
            }
            page.callouts.forEachIndexed { i, c ->
                Bubble(i + 1, c.text, Modifier.centerAt(c.bx / IMG_W, c.by / IMG_H))
            }
        }
    }
}

/** 吹き出し（白地・番号つき） */
@Composable
private fun Bubble(number: Int, text: String, modifier: Modifier) {
    Row(
        modifier
            .widthIn(max = 170.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(Color.White)
            .border(1.5.dp, SpotifyGreen, RoundedCornerShape(8.dp))
            .padding(horizontal = 6.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(16.dp).clip(CircleShape).background(SpotifyGreen),
            contentAlignment = Alignment.Center,
        ) { Text("$number", color = Color.Black, fontSize = 10.sp, fontWeight = FontWeight.Bold) }
        Text(
            text,
            color = Color(0xFF111111),
            fontSize = 11.sp,
            lineHeight = 14.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(start = 4.dp),
        )
    }
}

/** 親の大きさに対する割合 (fx, fy) を中心にして置く（はみ出さないように寄せる） */
private fun Modifier.centerAt(fx: Float, fy: Float): Modifier = layout { measurable, constraints ->
    val p = measurable.measure(Constraints(maxWidth = constraints.maxWidth, maxHeight = constraints.maxHeight))
    layout(constraints.maxWidth, constraints.maxHeight) {
        val x = (constraints.maxWidth * fx - p.width / 2f).toInt().coerceIn(0, (constraints.maxWidth - p.width).coerceAtLeast(0))
        val y = (constraints.maxHeight * fy - p.height / 2f).toInt().coerceIn(0, (constraints.maxHeight - p.height).coerceAtLeast(0))
        p.place(x, y)
    }
}
