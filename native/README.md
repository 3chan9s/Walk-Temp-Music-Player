# BeatWalk（Android ネイティブ版）

「BeatWalk 機能仕様書 v1.0.0」に基づく Kotlin / Jetpack Compose 実装です。
現在は **Phase 1-3（基盤構築・BPM 連動再生モード・キャリブレーションモード）** まで実装しています。

## 実装状況

| 機能 | 状態 | 備考 |
|---|---|---|
| F-01 歩行テンポ検出 | ✅ | 加速度 50 Hz・LPF 5 Hz・ピーク検出・直近 8 歩平均・EWMA α=0.3・2 秒静止判定 |
| F-02 BPM 連動再生 | ✅ | BPM 連動画面では再生前から歩行テンポを計測・再生ボタンを押した瞬間のテンポで選曲・±5 BPM 内からランダム選曲・次の曲は曲の残り 15 秒時点のテンポで決定・優先プレイリスト・直近 10 曲除外・再生バー |
| F-05 Spotify 認証 | ✅ | Spotify Auth Library 5.0.0（Spotify アプリ経由・PKCE、`beatwalk://callback`）、トークンは Android Keystore AES-256-GCM で保存 |
| F-06 プレイリスト管理 | ✅ | カバー画像のグリッド表示・Spotify 同期・曲取得・BPM 自動計測（Deezer / 試聴音声の解析）・手動登録（タップテンポ）・検索追加・JSON の入出力 |
| F-03 ナビゲーション | ⏳ Phase 4 | osmdroid + OSRM で実装予定 |
| F-04 キャリブレーション | ✅ | 指定テンポ（ゆっくり 95 / 普通 110 / 速め 125 BPM）から好きなペースを 1 つずつ選び（1 つだけでも可）、メトロノーム音＋振動に合わせて歩き、GPS で選んだ距離（50 / 100 m など）に達したら自動ストップ。テンポ → 歩幅の関係を保存。身長からの推定と ±30% の警告、前回から 10% の変化で再計測推奨 |
| F-07 / F-08 | ⏳ Phase 5 | |

画面: S-01 スプラッシュ / S-02 ホーム / S-03 BPM 連動再生 / S-06 キャリブレーション / S-09 Spotify 連携 + プレイリスト管理

## 仕様書からの変更点

- **再生制御には Spotify Android SDK（App Remote 0.8.0）を使用**します。Web API の `/me/player/*` は使いません。
  端末に Spotify アプリがインストールされ、ログインしている必要があります。
- **曲の BPM はローカル BPM DB（Room）で管理**します。Spotify の Audio Features API は新規アプリでは 403 になる
  （2024年11月に提供終了）ためです。代わりに「BPM 自動計測」で次の順に求め、結果を保存します（一度計測した曲は再計測しない）。
  1. Spotify の ISRC で Deezer 公開 API（キー不要・非商用）の同一楽曲を特定し、登録済みの BPM を使う
  2. Deezer に BPM がなければ、30 秒の試聴音声をダウンロードして端末内で解析（スペクトルフラックス + 自己相関、`TempoEstimator`）
  3. Deezer に曲がない場合は手動登録（数値入力 / タップテンポ）
- **2026年2月の Spotify Development Mode 変更**への対応:
  - プレイリストの曲は `GET /playlists/{id}/items` で取得します。取得できるのは**自分が所有または共同編集しているプレイリストのみ**です。
  - 検索 `limit` の上限は 10 です。
  - App のオーナーは Spotify Premium が必須で、利用できるユーザーは 5 人までです。
- 選曲の判定は仕様どおり 2 秒ごとですが、BPM 表示は 1 歩ごとに更新します（§7.1 の「レイテンシ 500ms 以内」を満たすため）。
- 「歩行セッション開始」ボタンはなく、**再生ボタンで音楽の再生と歩行テンポの計測を同時に始めます**。
  - BPM 連動画面を開いている間は再生前から歩行テンポを計測し（画面を離れるとセンサーを停止）、再生ボタンを押した瞬間のテンポで選曲します
  - Spotify に一時停止中の曲があれば、選曲せずに続きから再生します
  - 立ち止まったまま押した場合は前回の歩行テンポ（初回 110 BPM）で選曲し、歩き出してテンポが測れた時点で ±5 BPM 以上ずれていれば即座に切り替えます
  - 次の曲は**曲の残りが 15 秒を切った時点の歩行テンポ**で選んでキューに追加します。仕様書 §4.1.2 の「BPM 変化 ±7 以上で次曲をキューイング」は、取り消せないキューに曲が溜まるため採用していません。「次の曲」ボタンは即時に切り替えます
- 選曲は ±5 BPM 内の曲から**常にランダム**です（シャッフルボタンはありません）。
- **キャリブレーション（§4.3）**:
  - **歩幅は「1 歩の長さ」**（歩幅 = 距離 ÷ 歩数）とします。そのため Phase 4 のナビでは §4.2.2 の「必要 BPM = 速度 ÷ 歩幅 × 2（両足）」の「× 2」を外し、「必要 BPM = 速度 ÷ 歩幅」とします（1 歩の長さで割った時点で 1 分あたりの歩数になるため、× 2 すると 2 倍になってしまう）
  - 同じペースで 3 回測って平均する §4.3.3 のマルチキャリブレーションの代わりに、**テンポを変えて（ゆっくり・普通・速め）** 測ります。速く歩くと歩幅も伸びるため、固定の歩幅ではナビの指示が速すぎ／遅すぎになるからです。ペースは選択画面から**好きな順に 1 つずつ選んで**測れます。2 つ以上測ると、最小二乗法で「歩幅 = a + b × テンポ」を求めて保存します（方式は `TEMPO_SWEEP`）。1 つだけなら、どのテンポでも同じ歩幅として扱います（方式は `SINGLE`）
  - 代表の歩幅（§4.3.4 の strideLength）は「普通」の回の値です。「普通」を測っていない場合は、テンポ → 歩幅の関係から「普通」の指定テンポでの歩幅を求めます。10% 変化・±30% 警告もこの値で判定します
  - **ストップは GPS で自動**です（§4.3.2 の「ゴールでストップをタップ」の代わり）。「GO」の時点から GPS で**道のり**を積み上げ、選んだ距離に達したら止まります（曲がった道でも可）。歩幅 = 止まった時点の道のり ÷ その測位時刻までの歩数。道のりは位置の差を足すと GPS の揺れ（立っているだけで数 m）で水増しされるため、位置より揺れの小さい **GPS の速度（ドップラー）× 時間**を積み上げて求めます（`PathAccumulator`）。速度が取れない測位や測位が途切れた区間だけ、精度以上動いたときの位置の差で補います
  - そのため**位置情報の許可と GPS が必須**です。GPS には数 m の誤差があるので、距離の選択肢は §4.3.2 の 10 / 20 / 30 m ではなく **50 / 100 m / 自由入力（30〜300 m）** にしています。100 m なら歩幅の誤差は 1 割以下が目安です。精度が 5 m より悪かった回には結果に注意を表示します
  - 予備として手動ストップも残しています（その時点の GPS 距離で計算）
  - 月 1 回の通知リマインダーは未実装です。代わりに、前回から 30 日以上たっていると画面で再計測をすすめます

## セットアップ

### 1. Spotify Developer Dashboard

https://developer.spotify.com/dashboard でアプリを作成し、次のとおり設定します。

- **Redirect URI**: `beatwalk://callback`
- **APIs used**: `Web API` と `Android` にチェックを入れる
- **Android packages**:
  - Package name: `com.beatwalk.app`
  - SHA1: デバッグ鍵の場合は下のコマンドで確認します（このPCのデバッグ鍵は `96:07:CC:01:01:1D:91:63:4C:4F:B1:BE:01:0F:35:0F:BB:74:BD:F9`）
    ```
    keytool -list -v -keystore ~/.android/debug.keystore -alias androiddebugkey -storepass android
    ```
- **User Management**: 自分以外のアカウントでも試す場合は、そのアカウントを追加します

### 2. Client ID の設定

`native/local.properties`（Git 管理外）に次の行を追加します。

```
spotify.clientId=xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx
```

### 3. ビルド

JDK 21 が必要です（Android Studio 同梱の JBR 25 では Gradle 8.14 が動きません）。
Android Studio で `native/` フォルダを開くか、コマンドラインからビルドします。

```bash
cd native
JAVA_HOME=~/.jdks/jbr-21.0.11 ./gradlew testDebugUnitTest assembleDebug
```

APK の出力先: `app/build/outputs/apk/debug/app-debug.apk`

### 4. 使い方

1. 起動して「Spotify でログイン」を押します。Spotify アプリがあれば Spotify アプリの許可画面で「同意する」を押すだけです（メールアドレスの入力は不要。アプリがない場合はブラウザでログイン）。続いて Spotify アプリ側で App Remote の認可を行います。
2. ホームの「プレイリスト・BPM 管理」で Spotify と同期し、自分のプレイリストを開いて「Spotify から曲を取得」を押します。
3. 「BPM 未登録の曲を自動計測」を押して BPM を登録します。計測できなかった曲は曲をタップして手動で登録します（数値入力またはタップテンポ）。Web 版の `playlistBpmDatabase.json` もインポートできます。
4. （任意）ホームの「キャリブレーション」で歩幅を計測します。GPS が届く屋外の 50〜100 m の道（曲がっていても可）で、ペース（ゆっくり・普通・速め）を選んでメトロノームに合わせて歩きます。選んだ距離を進むと自動で止まり、ペースの選択画面に戻ります。1 つだけでも保存できます。
5. 「BPM 連動」画面を開いて歩き出し、再生ボタンを押します。押した瞬間の歩くテンポに合う曲が流れます。
   - 曲の下の再生バーをドラッグすると、巻き戻し・早送りができます
   - 一時停止ボタンで音楽と計測が止まります。もう一度再生ボタンを押すと、止めた曲の続きから流れます

## 細かい動作

- **歩数**: 再生中だけ数えます（再生前に歩いた分は数えない）。一時停止と再生をまたいでも積算します
- **前回のテンポ**: 端末を手で動かしただけの誤検出を避けるため、10 歩以上続けて歩いたときだけ保存します（60〜160 BPM の範囲のみ）
- **立ち止まったとき**: 歩いた後に 2 秒間歩行が検出されなければ自動で一時停止し、歩き出すと再開します。立ったまま再生した直後は自動停止しません
- **BPM の取得元**: 曲一覧に「（解析）」「（Deezer）」と表示します。JSON の書き出しにも `source`（`MANUAL` / `IMPORT` / `DEEZER` / `ANALYZED` / `AUDIO_FEATURES`）を含めます。Web 版はこの項目を無視するので互換性は保たれます
- **ポッドキャスト**: 一時停止中のものがポッドキャストのときは続きから再生せず、新しく曲を選びます

## データベース（Room）

| バージョン | 内容 |
|---|---|
| v1 | tracks / playlists / playlist_tracks / play_history |
| v2 | `tracks.isrc` を追加（BPM 自動計測で Deezer の同一楽曲を特定するため）。v1 から自動移行し、既存データは消えません |
| v3 | キャリブレーション結果の `calibrations`（代表の歩幅・計測日時・方式・距離・歩数・テンポ → 歩幅モデル）と、1 回ごとの `calibration_runs` を追加。v2 から自動移行 |

スキーマは `app/schemas/` に出力しています。

## うまくいかないとき

| 症状 | 原因と対処 |
|---|---|
| 「Spotify ログインに失敗しました: AUTHENTICATION_SERVICE_UNAVAILABLE」 | Developer Dashboard の登録とアプリが一致していません。Android packages のパッケージ名・SHA1、APIs used の「Android」、Redirect URI を確認してください。このビルドの SHA1 は Spotify 連携画面の一番下に表示されます。保存後、反映まで数分かかることがあります |
| 「Client ID が未設定です」 | `native/local.properties` に `spotify.clientId=...` を書いてビルドし直してください |
| Spotify アプリに接続できない（App Remote） | Spotify アプリをインストールしてログインしてください。上の Dashboard 設定も同じものを使います |
| プレイリストの曲が取得できない | 2026年2月の仕様変更で、自分が所有・共同編集しているプレイリストしか取得できません |
| BPM 自動計測で「Deezer に曲が見つかりません」 | Deezer に収録されていない曲です。曲をタップして手動で登録してください |
| キャリブレーションで自動で止まらない／早く止まる | GPS の誤差です（建物の近く・木の下・急なカーブや折り返しで大きくなります）。屋外の開けた場所で GPS 精度が ±5 m 前後になってからスタートしてください。止まらないときは「手動でストップ」を使います |
| ビルドで Gradle が「25.0.2」などのエラー | JDK 25 で実行しています。`JAVA_HOME` を JDK 21 にしてください |

## 構成（MVVM + Repository）

```
app/src/main/java/com/beatwalk/app/
├─ domain/        StepDetector, CadenceEstimator, TrackSelector, TempoEstimator, StrideCalibration, PathAccumulator（純粋ロジック・JUnit5 テスト済み）, WalkSessionEngine
├─ data/auth/     Keystore 暗号化 TokenStore, SpotifyAuthRepository（Spotify Auth Library でログイン、トークン更新は自前）
├─ data/remote/   Retrofit SpotifyWebApi / DeezerApi, 401 リフレッシュ / 429 Retry-After インターセプター
├─ data/bpm/      BpmDetector（ISRC → Deezer → 試聴音声の解析）, AudioDecoder（MediaCodec で MP3 → PCM）
├─ data/spotify/  SpotifyPlayerController（App Remote SDK ラッパー: 再生・キュー・再生位置・アルバムアート）
├─ data/sensor/   SensorRepository（TYPE_ACCELEROMETER 50 Hz）
├─ data/calibration/ CalibrationRepository（結果・身長・計測テンポ）, Metronome（クリック音＋振動）, GpsAccuracyMonitor（距離・精度）
├─ data/local/    Room（tracks / playlists / playlist_tracks / play_history / calibrations / calibration_runs）
├─ service/       StepDetectionService（Foreground Service, type=health）
└─ ui/            Compose 画面と ViewModel（BpmViewModel ほか）、画像読み込みは Coil
```

## 変更履歴

### 2026-11-11（キャリブレーションモード）
- キャリブレーション画面（S-06）を追加: 準備 → 距離 → ペースを選んで計測（好きな順に 1 つずつ、1 つだけでも可）→ 結果
- 指定テンポのメトロノーム（クリック音＋振動、4 拍のカウントイン）に合わせて歩き、歩数は BPM 連動と同じ検出の仕組みで数える
- GPS で測った道のり（速度 × 時間）が選んだ距離（50 / 100 m / 30〜300 m の自由入力）に達したら自動でストップ。曲がった道でも計測できる。歩幅 = 道のり ÷ 歩数
- 計測した回（1〜3 回）からテンポ → 歩幅の関係を求めて保存（DB v3）。「普通」を測っていなければ、関係から「普通」のテンポでの歩幅を代表値にする。身長の入力
- ホームの「キャリブレーション」カードを有効化。権限に VIBRATE と位置情報を追加

### 2026-11-11（`871a496`）
- BPM 連動画面の表示中は、再生前から歩行テンポを計測するようにした（画面を離れるとセンサーを停止）
- 最初の曲を、再生ボタンを押した瞬間のテンポで選ぶようにした
- 次の曲は曲の残り 15 秒時点のテンポで決めるようにし、曲の途中の「±7 BPM 変化で次曲をキューイング」を廃止
- 歩数を再生中だけ数えるようにした

### 2026-10-21（`e6866bd`）
- ログインを Spotify Auth Library 5.0.0 に変更（Spotify アプリ経由。ブラウザでメールアドレス入力後に進まない問題への対応）
- ログイン失敗時に Dashboard の確認項目を表示し、Spotify 連携画面に SHA1 を表示
- BPM 自動計測を追加（ISRC → Deezer の BPM → 30 秒試聴音声の端末内解析）。DB を v2 に移行（`tracks.isrc`）
- プレイリスト画面を 2×2 モザイクのカバー画像付きグリッドに変更
- 「歩行セッション開始」ボタンを廃止し、再生ボタンで再生と計測を同時に開始。一時停止中の曲は続きから再生
- 再生バー（巻き戻し・早送り）を追加
- シャッフルボタンを廃止し、選曲を常に ±5 BPM 内からランダムに
- ダークテーマで文字やステータスバーが見えにくい問題を修正

### 2026-10-20（`5274581`）
- 仕様書 Phase 1-2 の初期実装（Kotlin / Compose / MVVM / Hilt / Room）
- 歩行テンポ検出、BPM 連動再生（Spotify App Remote SDK）、Spotify 認証、プレイリスト・BPM 管理
