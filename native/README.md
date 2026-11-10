# BeatWalk（Android ネイティブ版）

「BeatWalk 機能仕様書 v1.0.0」に基づく Kotlin / Jetpack Compose 実装です。
現在は **Phase 1-2（基盤構築 + BPM 連動再生モード）** まで実装しています。

## 実装状況

| 機能 | 状態 | 備考 |
|---|---|---|
| F-01 歩行テンポ検出 | ✅ | 加速度 50 Hz・LPF 5 Hz・ピーク検出・直近 8 歩平均・EWMA α=0.3・2 秒静止判定 |
| F-02 BPM 連動再生 | ✅ | BPM 連動画面では再生前から歩行テンポを計測・再生ボタンを押した瞬間のテンポで選曲・±5 BPM 内からランダム選曲・次の曲は曲の残り 15 秒時点のテンポで決定・優先プレイリスト・直近 10 曲除外・再生バー |
| F-05 Spotify 認証 | ✅ | Spotify Auth Library 5.0.0（Spotify アプリ経由・PKCE、`beatwalk://callback`）、トークンは Android Keystore AES-256-GCM で保存 |
| F-06 プレイリスト管理 | ✅ | カバー画像のグリッド表示・Spotify 同期・曲取得・BPM 自動計測（Deezer / 試聴音声の解析）・手動登録（タップテンポ）・検索追加・JSON の入出力 |
| F-03 ナビゲーション | ⏳ Phase 4 | osmdroid + OSRM で実装予定 |
| F-04 キャリブレーション | ⏳ Phase 3 | |
| F-07 / F-08 | ⏳ Phase 5 | |

画面: S-01 スプラッシュ / S-02 ホーム / S-03 BPM 連動再生 / S-09 Spotify 連携 + プレイリスト管理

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

1. 起動して Spotify でログインします（ブラウザで PKCE 認可 → アプリに戻る）。続いて Spotify アプリ側で App Remote の認可を行います。
2. ホームの「プレイリスト・BPM 管理」で Spotify と同期し、自分のプレイリストを開いて「Spotify から曲を取得」を押します。
3. 「BPM 未登録の曲を自動計測」を押して BPM を登録します。計測できなかった曲は曲をタップして手動で登録します（数値入力またはタップテンポ）。Web 版の `playlistBpmDatabase.json` もインポートできます。
4. 「BPM 連動」で再生ボタンを押して歩き始めます。

## 構成（MVVM + Repository）

```
app/src/main/java/com/beatwalk/app/
├─ domain/        StepDetector, CadenceEstimator, TrackSelector（純粋ロジック・JUnit5 テスト済み）, WalkSessionEngine
├─ data/auth/     PKCE, Keystore 暗号化 TokenStore, SpotifyAuthRepository
├─ data/remote/   Retrofit SpotifyWebApi, 401 リフレッシュ / 429 Retry-After インターセプター
├─ data/spotify/  SpotifyPlayerController（App Remote SDK ラッパー）
├─ data/sensor/   SensorRepository（TYPE_ACCELEROMETER 50 Hz）
├─ data/local/    Room（tracks / playlists / playlist_tracks / play_history）
├─ service/       StepDetectionService（Foreground Service, type=health）
└─ ui/            Compose 画面と ViewModel（BpmViewModel ほか）
```
