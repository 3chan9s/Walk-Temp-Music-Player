package com.beatwalk.app.ui.help

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.beatwalk.app.ui.common.BackTopBar
import com.beatwalk.app.ui.theme.SpotifyGreen

/** 使い方の 1 項目（見出しと、箇条書きの本文） */
data class HelpTopic(val title: String, val items: List<String>)

/** 使い方ガイドの中身 */
val HELP_TOPICS = listOf(
    HelpTopic(
        "はじめに",
        listOf(
            "BeatWalk は、歩くテンポ（1 分あたりの歩数＝BPM）に合う曲を Spotify から選んで流すアプリです。",
            "使うには Spotify のアカウントと、スマホに Spotify アプリが入っていることが必要です。",
            "最初に、左上の設定 →「Spotify 連携」でログインし、「Spotify アプリに接続」を押してください。",
            "次に、設定 →「プレイリスト・BPM 管理」で、流したい曲を取り込んで BPM を登録します。BPM が登録された曲だけが選曲されます。",
        ),
    ),
    HelpTopic(
        "BPM 連動（メイン画面の左のタブ）",
        listOf(
            "歩きながら緑の再生ボタンを押すと、そのときの歩くテンポに合う曲が流れます。",
            "真ん中の円に、今の歩くテンポ（BPM）が出ます。下の「目標 BPM」は流れている曲の BPM、「BPM 差分」はその差です。",
            "歩くテンポが変わると、合う曲に切り替わります。⏮ ⏭ で前後の曲に移れます。",
            "歩数のセンサーが使えない端末では「BPM 手動入力」に切り替わり、スライダーで BPM を決められます。",
            "右上の音符のアイコンから、プレイリスト管理を開けます。",
        ),
    ),
    HelpTopic(
        "ナビ（メイン画面の右のタブ）",
        listOf(
            "目的地を上の欄で検索するか、地図をタップして選び、「ここに決定」を押します。",
            "行き方を「徒歩」「電車」「電車＋バス」から選びます。",
            "徒歩: 到着したい時刻を決めると、間に合う歩くテンポを計算し、そのテンポの曲を流しながら案内します。",
            "電車・電車＋バス: 候補の中から乗る便を選びます。駅まで歩く区間は、発車に間に合うテンポの曲を流します。",
            "「今すぐ早歩き ○ BPM で間に合う」と出た便は、普通に歩くと間に合わない便です。早歩きしてください。",
            "「詳細」で、途中の駅・乗り換え・運賃・降りる駅の出口が見られます。",
            "「ナビを開始」で案内が始まり、画面を消しても続きます。終えるときは「ナビを終了」を押します。",
            "ナビ中にメイン画面へ戻ったときは、「ナビ中です。ナビの画面に戻る」で案内の画面に戻れます。",
        ),
    ),
    HelpTopic(
        "電車の運賃・運行情報・出口",
        listOf(
            "運賃: 東京メトロ・都営など一部の会社だけ、IC 運賃を表示します。出ない会社（JR・小田急・京王など）の区間は「不明分」になります。",
            "「駅すぱあとで運賃を見る（Chrome）」を押すと、駅すぱあとのサイトで同じ区間を検索した結果（全社の運賃・番線つき）が Chrome で開きます。",
            "遅れや運転見合わせがある路線には、オレンジの「⚠」で運行情報を表示します（東京メトロ・都営など一部の会社）。",
            "降りる駅の出口は、目的地の名前や町名が案内板に書かれている出口を選んで表示します。",
            "バスは、時刻表のデータが公開されている会社だけ出ます。データの期限が切れている会社（例: 小田急バス）は出ないことがあります。",
        ),
    ),
    HelpTopic(
        "プレイリスト・BPM 管理（設定から）",
        listOf(
            "「Spotify から曲を取得」で、あなたのプレイリストの曲を取り込みます。",
            "プレイリストを開いて右上の「BPM計測」を押すと、BPM が未登録の曲をまとめて自動で測ります（ネットの BPM データや試聴の音声から）。",
            "自動で測れなかった曲や、値を直したい曲は、曲をタップして登録します。曲を流しながらリズムに合わせてボタンをタップすると BPM が測れます。数字をタップして直接入力もできます。",
            "★ は優先して選曲、✓ は選曲の対象です（タップで切り替え）。",
            "登録した BPM は JSON ファイルに書き出し・読み込みできます（機種変更のときなど）。",
        ),
    ),
    HelpTopic(
        "キャリブレーション（設定から）",
        listOf(
            "決めた距離を歩いて、あなたの歩幅を測ります。歩幅が分かると、ナビの「必要なテンポ」がより正確になります。",
            "屋外の開けた場所で、GPS が測れてから「スタート」を押し、ふつうに歩いてください。",
            "ルートから外れると、その計測は使われません。",
        ),
    ),
    HelpTopic(
        "履歴・統計（設定から）",
        listOf(
            "BPM 連動やナビで歩いた記録が自動で残ります（1 分以上、または 30 歩以上歩いたとき）。",
            "「7日間」「30日間」「すべて」で、歩いた時間・距離・歩数・平均のテンポ・よく流れた曲を見られます。",
            "グラフの棒をタップすると、その日（週）の値が出ます。記録は、右のゴミ箱のボタンで消せます。",
        ),
    ),
    HelpTopic(
        "Google Maps（設定から・なくても使えます）",
        listOf(
            "Google Maps Platform の API キーを持っている人は、入れると場所の検索と徒歩ルートに Google を使います。",
            "キーは「AIza」で始まるものです。Google Cloud で「Places API (New)」と「Routes API」を有効にしてください。",
            "Google は日本の電車ルートを返さないため、電車のルートは入れても変わりません。",
            "キーはこの端末の中にだけ保存されます。",
        ),
    ),
    HelpTopic(
        "うまく動かないとき",
        listOf(
            "曲が流れない: 設定 →「Spotify 連携」で「Spotify アプリに接続」を押してください。Spotify アプリが入っていて、ログインしている必要があります。",
            "選曲されない: BPM が登録された曲がないと選曲できません。プレイリストで BPM を登録してください。",
            "テンポが出ない: 歩き始めて数歩たつと出ます。アプリに「身体活動」の権限を許可してください。",
            "ナビの現在地が出ない: 端末の位置情報（GPS）をオンにし、アプリに位置情報を許可してください。",
            "駅すぱあとのページが読み込み中のまま: 古いブラウザでは開けません。Chrome を使える状態にしてください。",
        ),
    ),
)

/**
 * 使い方ガイド（設定から開く）。
 * 「画面で見る」: 実際の画面に吹き出しで説明。「くわしい説明」: 吹き出しに書ききれないことを文章で（項目をタップで開閉）
 */
@Composable
fun HelpScreen(onBack: () -> Unit) {
    var tab by rememberSaveable { mutableStateOf(0) }
    Scaffold(topBar = { BackTopBar("使い方ガイド", onBack = onBack) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            SingleChoiceSegmentedButtonRow(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            ) {
                listOf("画面で見る", "くわしい説明").forEachIndexed { i, label ->
                    SegmentedButton(
                        selected = tab == i,
                        onClick = { tab = i },
                        shape = SegmentedButtonDefaults.itemShape(i, 2),
                    ) { Text(label) }
                }
            }
            if (tab == 0) {
                VisualGuide(Modifier.fillMaxWidth().weight(1f))
            } else {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    HELP_TOPICS.forEachIndexed { i, topic -> HelpCard(topic, initiallyOpen = i == 0) }
                }
            }
        }
    }
}

@Composable
private fun HelpCard(topic: HelpTopic, initiallyOpen: Boolean) {
    var open by rememberSaveable(topic.title) { mutableStateOf(initiallyOpen) }
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        modifier = Modifier.fillMaxWidth().clickable { open = !open },
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    topic.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    if (open) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                    contentDescription = if (open) "閉じる" else "開く",
                    tint = SpotifyGreen,
                    modifier = Modifier.size(24.dp),
                )
            }
            AnimatedVisibility(open) {
                Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    topic.items.forEach { line ->
                        Row {
                            Text("・", style = MaterialTheme.typography.bodyMedium, color = SpotifyGreen)
                            Text(line, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}
