<div align="center">
<img width="1200" height="475" alt="GHBanner" src="https://github.com/user-attachments/assets/0aa67016-6eaf-458a-adb2-6e31a0763ed6" />
</div>

# BeatWalk / Walk Tempo Music Player

歩くテンポに合わせた BPM の曲を Spotify から流すアプリです。このリポジトリには 2 つの版があります。

| 版 | 場所 | 内容 |
|---|---|---|
| **Android ネイティブ版（現行）** | [`native/`](native/) | 「BeatWalk 機能仕様書 v1.0.0」に基づく Kotlin / Jetpack Compose 実装。Spotify Android SDK（App Remote + Auth Library）で再生 |
| Web 版（旧・使っていない） | [`legacy-web/`](legacy-web/) | Google AI Studio で作成した React + Express 版。`legacy-web/android/` は Web 版を Capacitor で包んだもの |

**Android 版のセットアップ・使い方・変更履歴は [native/README.md](native/README.md) を参照してください。**

---

## Web 版（AI Studio）

以下は AI Studio が生成した Web 版の起動手順です。コマンドは `legacy-web/` フォルダの中で実行します。

### Run and deploy your AI Studio app

This contains everything you need to run your app locally.
https://ai.studio/apps/a838f349-a0a5-4515-9a85-412b6165ad79

#### Run Locally

**Prerequisites:**  Node.js


1. Install dependencies:
   `npm install`
2. Set the `GEMINI_API_KEY` in `legacy-web/.env.local` to your Gemini API key
3. Run the app:
   `npm run dev`