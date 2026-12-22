package com.beatwalk.app.ui.help

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.width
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.beatwalk.app.ui.theme.SpotifyGreen
import com.beatwalk.app.R
import kotlinx.coroutines.launch

/**
 * 画面の中のタップできる所。位置はスクリーンショット（540 × 997）の座標。
 * (cx, cy) が中心、w × h が枠の大きさ、(bx, by) が説明の吹き出しの中心。
 * to = 2 回目のタップで進むページ。message = 進む先の写真がないときに出す文。
 * どちらもなければ説明だけ
 */
data class Spot(
    val cx: Int, val cy: Int, val w: Int, val h: Int,
    val bx: Int, val by: Int,
    val text: String,
    val to: Int? = null,
    val message: String? = null,
) {
    val goes: Boolean get() = to != null || message != null
}

/** スクリーンショット 1 枚と、その上のタップできる所・下の補足 */
data class GuidePage(
    val title: String,
    @DrawableRes val image: Int,
    val spots: List<Spot>,
    /** 吹き出しに書ききれないこと（「くわしい説明」の見出しも案内する） */
    val note: String,
)

private const val IMG_W = 540f
private const val IMG_H = 997f

/** 説明だけの枠の色（進める所は SpotifyGreen） */
private val InfoBlue = Color(0xFF64B5F6)

private fun gear(by: Int = 120) = Spot(42, 44, 64, 64, 150, by, "設定：ほかの機能とこのガイド", to = P_SETTINGS)
private fun bpmTab() = Spot(150, 134, 240, 52, 180, 200, "BPM 連動の画面に戻る", to = 0)

/** 画面で見るガイド。スクリーンショットは地図など居場所が分かる部分をモザイクにしてある */
val GUIDE_PAGES = listOf(
    // 0
    GuidePage(
        "1. BPM 連動（アプリを開いた画面）",
        R.drawable.guide_bpm,
        listOf(
            gear(),
            Spot(497, 44, 64, 64, 420, 120, "プレイリスト・BPM 管理"),
            Spot(150, 134, 240, 52, 170, 200, "今の画面（BPM 連動）"),
            Spot(392, 134, 240, 52, 370, 200, "ナビに切り替え（目的地までテンポで案内）", to = P_PICK),
            Spot(270, 367, 250, 250, 270, 250, "今の歩くテンポ（1 分の歩数）"),
            Spot(270, 610, 490, 90, 270, 530, "歩数・流れている曲の BPM・歩くテンポとの差"),
            Spot(270, 955, 110, 70, 270, 870, "歩きながら押すと、テンポに合う曲が流れる"),
        ),
        "歩くテンポが変わると、合う曲に切り替わります。BPM が登録された曲だけが流れるので、先に「プレイリスト・BPM 管理」で曲を登録してください（くわしい説明の「はじめに」「BPM 連動」）。",
    ),
    // 1
    GuidePage(
        "2. ナビ：目的地を決める",
        R.drawable.guide_pick,
        listOf(
            gear(),
            bpmTab(),
            Spot(270, 226, 514, 84, 300, 310, "目的地を入れて 🔍"),
            Spot(270, 430, 540, 180, 300, 560, "候補をタップすると地図にピン"),
            Spot(270, 660, 540, 170, 270, 560, "地図をタップしても選べる"),
            Spot(270, 940, 490, 64, 300, 860, "押すと目的地が決まる", to = P_WAY),
        ),
        "検索結果は近い順に並びます。見つからないときは、言葉を短くするか、駅名・施設名で探すか、地図をタップしてください。（ガイドの画像では、地図と距離をモザイクにしています）",
    ),
    // 2
    GuidePage(
        "3. ナビ：行き方を選ぶ（徒歩）",
        R.drawable.guide_way,
        listOf(
            gear(),
            bpmTab(),
            Spot(270, 435, 540, 500, 270, 435, "地図に目的地までのルート"),
            Spot(472, 742, 90, 50, 360, 680, "目的地を選び直す", to = P_PICK),
            Spot(106, 826, 160, 56, 150, 760, "今は徒歩"),
            Spot(270, 826, 160, 56, 290, 760, "電車で行く", to = P_TRAIN),
            Spot(433, 826, 160, 56, 400, 760, "バスも使って行く"),
            Spot(270, 952, 490, 60, 270, 890, "着きたい時刻を決める", to = P_TIME),
        ),
        "徒歩では、到着したい時刻を決めると「ナビを開始」が押せるようになります（くわしい説明の「ナビ」）。",
    ),
    // 3
    GuidePage(
        "4. ナビ：到着時刻を選ぶ",
        R.drawable.guide_time,
        listOf(
            Spot(80, 390, 120, 50, 170, 300, "やめて前の画面に戻る", to = P_WAY),
            Spot(485, 390, 80, 50, 400, 300, "この時刻に決める", to = P_WALKTIME),
            Spot(270, 620, 470, 330, 270, 470, "時・分を上下に回して選ぶ"),
            Spot(270, 853, 260, 50, 270, 790, "ふつうの速さで歩いたときの時刻にする"),
            Spot(270, 925, 480, 60, 270, 975, "到着する時刻と、あと何分か"),
        ),
        "今より前の時刻を選ぶと、明日のその時刻として扱います（24 時間以内）。急ぐほど速いテンポの曲が流れます。",
    ),
    // 4
    GuidePage(
        "5. ナビ：必要なテンポを見て開始",
        R.drawable.guide_walktime,
        listOf(
            gear(),
            bpmTab(),
            Spot(472, 548, 90, 50, 360, 490, "目的地を選び直す", to = P_PICK),
            Spot(270, 632, 160, 56, 290, 570, "電車で行く", to = P_TRAIN),
            Spot(270, 757, 490, 60, 270, 695, "到着時刻を変える", to = P_TIME),
            Spot(190, 845, 360, 50, 270, 790, "間に合うのに必要な歩くテンポ（速すぎると赤）"),
            Spot(270, 940, 490, 64, 300, 875, "ナビを始める", to = P_NAVRUN),
        ),
        "必要テンポは「到着時刻までに着くには 1 分に何歩で歩けばよいか」です。歩幅（キャリブレーション）を使って計算します。",
    ),
    // 5
    GuidePage(
        "6. ナビ中の画面",
        R.drawable.guide_navrun,
        listOf(
            Spot(
                52, 47, 80, 80, 170, 120, "ナビを終了する",
                message = "本当のアプリでは「ナビを終了しますか？」と聞かれます。終了すると音楽も止まります",
            ),
            Spot(270, 330, 540, 440, 270, 330, "地図：今いる所と、目的地までのルート"),
            Spot(270, 637, 500, 34, 270, 570, "どこまで進んだか"),
            Spot(70, 697, 120, 64, 110, 610, "残りの道のり"),
            Spot(245, 697, 200, 64, 245, 610, "到着希望の時刻まで、あと何分"),
            Spot(458, 697, 150, 64, 420, 610, "今の速さで歩くと何時に着くか"),
            Spot(150, 760, 280, 40, 160, 690, "間に合うのに必要なテンポと速さ"),
            Spot(445, 760, 160, 40, 400, 690, "今のテンポと速さ（足りないと赤）"),
            Spot(270, 838, 490, 92, 270, 760, "テンポに合う曲が流れる。再生・次の曲"),
            Spot(
                270, 937, 490, 60, 300, 870, "ナビを終了する",
                message = "本当のアプリでは「ナビを終了しますか？」と聞かれます。終了すると音楽も止まります",
            ),
        ),
        "歩くテンポが必要テンポより遅いと、少し速いテンポの曲が流れて自然に早歩きになります。電車のときは、乗る駅・降りる駅・出口もこの画面に出ます。着くと「目的地に到着しました」と出て、歩いた記録が履歴に残ります。（ガイドの画像では、地図と目的地の名前をモザイクにしています）",
    ),
    // 6
    GuidePage(
        "7. ナビ：行き方を選ぶ（電車）",
        R.drawable.guide_train,
        listOf(
            gear(),
            bpmTab(),
            Spot(472, 548, 90, 50, 360, 490, "目的地を選び直す", to = P_PICK),
            Spot(106, 632, 160, 56, 160, 570, "徒歩に戻す", to = P_WAY),
            Spot(270, 632, 160, 56, 290, 570, "今は電車"),
            Spot(433, 632, 160, 56, 400, 570, "バスも使って行く"),
            Spot(270, 715, 490, 56, 270, 655, "着きたい時刻（決めなければ今から出発）"),
            Spot(270, 838, 490, 110, 270, 740, "歩き出す → 電車 → 目的地に着く時刻。乗換・全体の時間・運賃も"),
            Spot(270, 940, 490, 64, 300, 870, "この便で案内を始める", to = P_NAVRUN),
        ),
        "候補はタップで選び、下にスクロールすると「詳細」で途中の駅・乗り換え・降りる駅の出口が見られます。「今すぐ早歩き ○ BPM で間に合う」と出た便は、早歩きが必要です。運賃が出ない会社は「駅すぱあとで運賃を見る（Chrome）」で確かめられます（くわしい説明の「電車の運賃・運行情報・出口」）。",
    ),
    // 7
    GuidePage(
        "8. 設定（左上の歯車）",
        R.drawable.guide_settings,
        listOf(
            Spot(40, 42, 70, 64, 170, 110, "最初の画面に戻る", to = P_BPM),
            Spot(270, 172, 490, 130, 300, 250, "迷ったらここ（このガイド）"),
            Spot(270, 332, 490, 130, 300, 410, "歩幅を測ると、ナビが正確に", to = P_CALIB),
            Spot(270, 490, 490, 130, 300, 568, "まずここで曲と BPM を登録"),
            Spot(270, 650, 490, 130, 300, 728, "歩いた記録・グラフ"),
            Spot(270, 810, 490, 130, 300, 730, "最初にログインと接続", to = P_SPOTIFY),
        ),
        "いちばん下の「Google Maps」は、Google の API キーを持っている人だけが使います（なくても使えます）。各機能の使い方は「くわしい説明」にあります。",
    ),
    // 8
    GuidePage(
        "9. キャリブレーション：準備",
        R.drawable.guide_calib,
        listOf(
            Spot(40, 42, 70, 64, 170, 110, "設定に戻る", to = P_SETTINGS),
            Spot(270, 175, 480, 190, 270, 190, "測り方の説明（上にスクロールすると全部読める）"),
            Spot(270, 372, 480, 145, 270, 300, "前回測った歩幅"),
            Spot(270, 585, 480, 240, 270, 480, "身長（入れなくてもよい）。測った歩幅がおかしいと気づける"),
            Spot(270, 808, 480, 160, 270, 720, "GPS の精度。5 m 以内になってから測ると正確"),
            Spot(270, 943, 480, 60, 300, 875, "次へ", to = P_CALIB2),
        ),
        "歩幅（1 歩で進む長さ）は、ナビの必要テンポや残り時間の計算に使います。ナビで 300 m 以上歩くと、その区間からも少しずつ自動で直します。（ガイドの画像では、歩幅と身長をモザイクにしています）",
    ),
    // 9
    GuidePage(
        "10. キャリブレーション：距離を決めて測る",
        R.drawable.guide_calib2,
        listOf(
            Spot(40, 42, 70, 64, 170, 110, "前に戻る", to = P_CALIB),
            Spot(104, 245, 150, 50, 130, 175, "決めた距離を歩く（GPS で測る）"),
            Spot(304, 245, 230, 50, 380, 175, "地図で 300 m 以上先を選び、そこまで歩く"),
            Spot(135, 338, 230, 52, 200, 410, "よく使う距離（長いほど正確）"),
            Spot(270, 449, 480, 84, 270, 380, "30〜300 m で自由に入れる"),
            Spot(270, 641, 480, 60, 270, 720, "距離を選ぶと押せる。3・2・1・GO の合図で歩き出す"),
        ),
        "ふだんのペースで、まっすぐ歩ける広い所で測ってください。止まるまでスマホを持ったまま歩きます。歩幅 = 歩いた道のり ÷ 歩数 で計算します。",
    ),
    // 10
    GuidePage(
        "11. Spotify 連携",
        R.drawable.guide_spotify,
        listOf(
            Spot(40, 42, 70, 64, 170, 110, "設定に戻る", to = P_SETTINGS),
            Spot(270, 188, 480, 90, 270, 300, "Spotify アカウントにログイン（緑のチェックで OK）"),
            Spot(270, 277, 480, 60, 270, 370, "スマホの Spotify アプリにつながっているか"),
            Spot(270, 385, 170, 50, 270, 450, "ログインをやめる（ログインし直すとき）"),
            Spot(270, 575, 480, 160, 270, 470, "アプリが Spotify に求める許可の一覧"),
            Spot(270, 725, 480, 90, 270, 640, "開発用の情報（ふつうは見なくてよい）"),
        ),
        "まだつながっていないときは、ここに「Spotify でログイン」「Spotify アプリに接続」のボタンが出ます。順に押してください。曲を流すには、スマホに Spotify アプリが入っていて、そのアプリでもログインしている必要があります。（ガイドの画像では、アカウント名をモザイクにしています）",
    ),
)

private const val P_BPM = 0
private const val P_PICK = 1
private const val P_WAY = 2
private const val P_TIME = 3
private const val P_WALKTIME = 4
private const val P_NAVRUN = 5
private const val P_TRAIN = 6
private const val P_SETTINGS = 7
private const val P_CALIB = 8
private const val P_CALIB2 = 9
private const val P_SPOTIFY = 10

/** 「画面で見る」: 枠をタップすると説明。緑の枠はもう一度タップでその画面へ */
@Composable
fun VisualGuide(modifier: Modifier = Modifier) {
    val pager = rememberPagerState { GUIDE_PAGES.size }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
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
            BoxWithConstraints(Modifier.fillMaxSize()) {
                // 画面写真が縦に全部収まる大きさ（上の色の見方の分を引く）
                val fitW = minOf(maxWidth - 32.dp, (maxHeight - 40.dp) * (IMG_W / IMG_H))
                Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Legend()
                    // ページを移ったら説明は閉じる
                    key(pager.settledPage) {
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            AnnotatedScreenshot(p, Modifier.width(fitW)) { s ->
                                val to = s.to
                                if (to != null) scope.launch { pager.animateScrollToPage(to) }
                                else s.message?.let { android.widget.Toast.makeText(context, it, android.widget.Toast.LENGTH_LONG).show() }
                            }
                        }
                    }
                Text(p.note, style = MaterialTheme.typography.bodyMedium)
                Text(
                    "← 左右にめくっても次の画面に進めます",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 16.dp),
                )
                }
            }
        }
    }
}

/** 枠の色の見方 */
@Composable
private fun Legend() {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally)) {
        LegendRow(InfoBlue, "タップで説明")
        LegendRow(SpotifyGreen, "1 回目で説明・2 回目で進む")
    }
}

@Composable
private fun LegendRow(color: Color, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(width = 18.dp, height = 12.dp)
                .border(2.dp, color, RoundedCornerShape(4.dp)),
        )
        Text(text, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(start = 6.dp))
    }
}

/** スクリーンショットに、タップできる枠と、開いた所の説明（線・吹き出し）を重ねる */
@Composable
private fun AnnotatedScreenshot(page: GuidePage, modifier: Modifier, onGo: (Spot) -> Unit) {
    var opened by remember { mutableIntStateOf(-1) }
    val pulse by rememberInfiniteTransition(label = "pulse").animateFloat(
        initialValue = 0.4f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
        label = "pulse",
    )
    BoxWithConstraints(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp)),
    ) {
        val h = maxWidth * (IMG_H / IMG_W)
        Box(Modifier.fillMaxWidth().height(h)) {
            Image(
                painterResource(page.image),
                contentDescription = page.title,
                contentScale = ContentScale.FillBounds,
                modifier = Modifier
                    .fillMaxSize()
                    // 枠の外をタップしたら説明を閉じる
                    .clickable(remember { MutableInteractionSource() }, indication = null) { opened = -1 },
            )
            // 少し暗くして、枠と吹き出しを目立たせる
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.3f)))
            // 枠（大きい枠を先に置き、小さい枠が上でタップを受ける）
            page.spots.withIndex().sortedByDescending { it.value.w * it.value.h }.forEach { (i, s) ->
                val color = if (s.goes) SpotifyGreen else InfoBlue
                val isOpen = i == opened
                val a = if (isOpen) 1f else pulse
                Box(
                    Modifier
                        .placeRect(
                            (s.cx - s.w / 2f) / IMG_W, (s.cy - s.h / 2f) / IMG_H,
                            s.w / IMG_W, s.h / IMG_H,
                        )
                        .clip(RoundedCornerShape(10.dp))
                        .background(color.copy(alpha = if (isOpen) 0.22f else 0.10f * a))
                        .border(if (isOpen) 3.dp else 2.dp, color.copy(alpha = a), RoundedCornerShape(10.dp))
                        .clickable {
                            if (isOpen && s.goes) onGo(s) else opened = if (isOpen) -1 else i
                        },
                )
            }
            // 開いている説明
            page.spots.getOrNull(opened)?.let { s ->
                val color = if (s.goes) SpotifyGreen else InfoBlue
                Canvas(Modifier.fillMaxSize()) {
                    val sx = size.width / IMG_W
                    val sy = size.height / IMG_H
                    val t = Offset(s.cx * sx, s.cy * sy)
                    val b = Offset(s.bx * sx, s.by * sy)
                    drawLine(Color.White, b, t, strokeWidth = 2.dp.toPx())
                    drawCircle(Color.White, radius = 6.dp.toPx(), center = t)
                    drawCircle(color, radius = 4.5.dp.toPx(), center = t)
                }
                Bubble(
                    s,
                    color,
                    Modifier
                        .centerAt(s.bx / IMG_W, s.by / IMG_H)
                        .clickable(remember { MutableInteractionSource() }, indication = null) {
                            if (s.goes) onGo(s) else opened = -1
                        },
                )
            }
        }
    }
}

/** 説明の吹き出し（白地）。進める所は「もう一度タップで進む」を添える */
@Composable
private fun Bubble(s: Spot, color: Color, modifier: Modifier) {
    Column(
        modifier
            .widthIn(max = 170.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(Color.White)
            .border(2.dp, color, RoundedCornerShape(8.dp))
            .padding(horizontal = 8.dp, vertical = 5.dp),
    ) {
        Text(s.text, color = Color(0xFF111111), fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium)
        if (s.goes) {
            Text(
                if (s.to != null) "もう一度タップで進む ▶" else "もう一度タップ ▶",
                color = Color(0xFF0F7A35),
                fontSize = 10.sp,
                lineHeight = 13.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}

/** 親の大きさに対する割合で、左上 (fx, fy)・大きさ (fw, fh) の四角に置く */
private fun Modifier.placeRect(fx: Float, fy: Float, fw: Float, fh: Float): Modifier = layout { measurable, constraints ->
    val w = (constraints.maxWidth * fw).toInt()
    val h = (constraints.maxHeight * fh).toInt()
    val p = measurable.measure(Constraints.fixed(w, h))
    layout(constraints.maxWidth, constraints.maxHeight) {
        p.place((constraints.maxWidth * fx).toInt(), (constraints.maxHeight * fy).toInt())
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
