import React, { useState, useEffect } from "react";
import { 
  HelpCircle, ChevronDown, ChevronUp, CheckCircle, AlertTriangle, Key, 
  ExternalLink, Copy, Check, Radio
} from "lucide-react";

interface SpotifySetupGuideProps {
  isConfigured: boolean;
}

interface ConfigInfo {
  devRedirectUri: string;
  preRedirectUri: string;
  localRedirectUri: string;
  currentRedirectUri: string;
}

export default function SpotifySetupGuide({ isConfigured }: SpotifySetupGuideProps) {
  const [isOpen, setIsOpen] = useState(false);
  const [configInfo, setConfigInfo] = useState<ConfigInfo | null>(null);
  const [copiedField, setCopiedField] = useState<string | null>(null);

  useEffect(() => {
    if (isOpen) {
      if (!configInfo) {
        fetch("/api/spotify/config-info")
          .then((res) => res.json())
          .then((data) => setConfigInfo(data))
          .catch((err) => console.error("Failed to load redirect URI config info", err));
      }
    }
  }, [isOpen, configInfo]);

  const copyToClipboard = (text: string, fieldName: string) => {
    navigator.clipboard.writeText(text);
    setCopiedField(fieldName);
    setTimeout(() => {
      setCopiedField(null);
    }, 2000);
  };

  return (
    <div className="w-full bg-slate-900/50 border border-slate-800/80 rounded-xl overflow-hidden shadow-md" id="spotify-setup-guide">
      {/* Header Button */}
      <button
        onClick={() => setIsOpen(!isOpen)}
        className="w-full px-5 py-4 flex items-center justify-between text-left hover:bg-slate-800/30 transition-all duration-200 cursor-pointer"
      >
        <div className="flex items-center gap-3">
          <div className={`p-1.5 rounded-lg ${isConfigured ? 'bg-emerald-500/10 text-emerald-400' : 'bg-amber-500/10 text-amber-400'}`}>
            <HelpCircle className="w-5 h-5" />
          </div>
          <div>
            <h3 className="font-semibold text-sm text-slate-100 flex items-center gap-2">
              Spotify API 連携・エラー解決ガイド
              <span className={`text-xs px-2 py-0.5 rounded-full font-medium ${isConfigured ? 'bg-emerald-500/20 text-emerald-300' : 'bg-amber-500/20 text-amber-300'}`}>
                {isConfigured ? "APIキー設定済み" : "未設定"}
              </span>
            </h3>
            <p className="text-xs text-slate-400 mt-0.5">
              {isConfigured 
                ? "「redirect_uri」エラーが発生する場合は、こちらをクリックしてリダイレクトURI登録情報をご確認ください。" 
                : "接続エラーの修正方法、および Client ID/Secret の解説手順はこちら"}
            </p>
          </div>
        </div>
        {isOpen ? <ChevronUp className="w-5 h-5 text-slate-400" /> : <ChevronDown className="w-5 h-5 text-slate-400" />}
      </button>

      {/* Expandable Setup Content */}
      {isOpen && (
        <div className="px-5 py-5 border-t border-slate-800/80 bg-slate-950/40 text-slate-300 text-xs leading-relaxed space-y-4">
          <div className="flex items-start gap-2.5 p-3.5 rounded-lg bg-emerald-500/5 border border-emerald-500/10">
            <CheckCircle className="w-4.5 h-4.5 text-emerald-400 shrink-0 mt-0.5" />
            <p className="text-slate-300">
              すでに用意されている<strong>高音質プリセット曲（BPM同期）</strong>は、Spotifyへの追加接続なしですぐにお試しいただけます。
            </p>
          </div>

          <div className="space-y-3">
            <h4 className="font-bold text-slate-200 text-sm flex items-center gap-1.5">
              <AlertTriangle className="w-4.5 h-4.5 text-amber-500" />
              「redirect_uri: Not matching configuration」エラーの解決策
            </h4>
            
            <p className="text-slate-400">
              Spotifyプレイリスト・ログインボタンをクリックした際にこのエラーが出る場合、<strong>Spotifyのダッシュボードに登録したURL表記と、このアプリの表記が完全に一致していない</strong>ことが原因です。
            </p>

            <div className="p-4 bg-slate-900 border border-slate-800 rounded-xl space-y-3.5">
              <span className="text-[10px] uppercase font-black tracking-wider text-slate-400 block border-b border-slate-800 pb-1.5">
                コピーしてSpotifyダッシュボードに登録する Redirect URIs
              </span>

              {configInfo ? (
                <div className="space-y-3 text-[11px]">
                  <div className="space-y-1.5">
                    <div className="flex items-center justify-between">
                      <span className="text-slate-300 font-semibold flex items-center gap-1">
                        <span className="h-1.5 w-1.5 rounded-full bg-emerald-400"></span>
                        ① 開発中プレビュー用（必須）
                      </span>
                      <button
                        onClick={() => copyToClipboard(configInfo.devRedirectUri, "dev")}
                        className="text-xs text-emerald-400 hover:text-emerald-300 flex items-center gap-1 cursor-pointer font-bold transition-all"
                      >
                        {copiedField === "dev" ? <Check className="w-3.5 h-3.5 text-emerald-500" /> : <Copy className="w-3.5 h-3.5" />}
                        {copiedField === "dev" ? "コピー完了" : "コピーする"}
                      </button>
                    </div>
                    <div className="bg-slate-950 p-2.5 rounded-lg border border-slate-850 text-slate-400 select-all font-mono break-all pr-10">
                      {configInfo.devRedirectUri}
                    </div>
                  </div>

                  <div className="space-y-1.5">
                    <div className="flex items-center justify-between">
                      <span className="text-slate-300 font-semibold flex items-center gap-1">
                        <span className="h-1.5 w-1.5 rounded-full bg-cyan-400"></span>
                        ② 一般共有プレビュー用（外部共有時など）
                      </span>
                      <button
                        onClick={() => copyToClipboard(configInfo.preRedirectUri, "pre")}
                        className="text-xs text-emerald-400 hover:text-emerald-300 flex items-center gap-1 cursor-pointer font-bold transition-all"
                      >
                        {copiedField === "pre" ? <Check className="w-3.5 h-3.5 text-emerald-500" /> : <Copy className="w-3.5 h-3.5" />}
                        {copiedField === "pre" ? "コピー完了" : "コピーする"}
                      </button>
                    </div>
                    <div className="bg-slate-950 p-2.5 rounded-lg border border-slate-850 text-slate-400 select-all font-mono break-all pr-10">
                      {configInfo.preRedirectUri}
                    </div>
                  </div>

                  <span className="text-[10px] text-amber-500/90 block mt-2 font-medium">
                    ⚠️ 上記「①」と「②」の<strong>両方のURL</strong>を、Spotify Appの設定画面（App Settings）の <b>Redirect URIs</b> フォームに2箇所それぞれ追記（または追加）して、設定を保存（Save）してください。これでエラーが完全に解消されます。
                  </span>
                </div>
              ) : (
                <div className="py-2 text-slate-500 animate-pulse text-[11px]">プレビュー用のRedirect URIsを分析・ロード中...</div>
              )}
            </div>
          </div>

          <div className="space-y-3 pt-3 border-t border-slate-800">
            <h4 className="font-bold text-slate-200 text-sm flex items-center gap-1.5 text-emerald-400">
              <Radio className="w-4.5 h-4.5 text-emerald-400 animate-pulse" />
              【超重要】別のアカウントでも接続（ログイン）可能にする方法
            </h4>
            <p className="text-slate-300">
              送っていただいた文書の通り、<strong>Spotify API公式の仕様変更（2025年5月15日以降）により、個人アカウントでの本番公開申請（クォータ拡張 / Request Extension）は中止されました（現在は組織・法人のみ申請可能）。</strong>
            </p>
            <p className="text-slate-300">
              そのため、ダッシュボード上に「Request Extension」ボタンやフォームはありません。代わりに、<strong>ご友人やご家族、別のアカウントでログインさせたい場合は、以下の「ユーザー追加（ホワイトリスト登録）」を行うのが現在の正しい解決策です（最大25人まで即時追加・接続可能）。</strong>
            </p>
            <div className="p-4 bg-slate-900 border border-slate-800 rounded-xl space-y-2.5">
              <span className="text-[10px] uppercase font-black tracking-wider text-emerald-400 block border-b border-slate-800 pb-1.5">
                1分で完了！「ユーザー管理」へのテストアカウント追加手順
              </span>
              <ol className="list-decimal list-inside space-y-2.5 text-slate-300 pl-1 text-xs">
                <li>
                  スクリーンショットに写っている「基本情報」画面の、すぐ右隣にあるメニュー <strong>「ユーザー管理」</strong>（英語名：<b>User Members</b>）タブをクリックします。
                </li>
                <li>
                  画面右上にある <strong>「新しいユーザーを追加」</strong>（英語名：<b>Add New User</b>）などの追加ボタンをクリックします。
                </li>
                <li>
                  ログインさせたいアカウントの <strong>名前（任意）</strong> と <strong>Spotifyに登録しているメールアドレス</strong> を入力して保存します。
                </li>
                <li>
                  <b>【完了！】</b>追加されたアカウントであれば、接続時の「403 Forbidden」などの資格制限エラーを完全に回避し、自分のプレイリストで遊べるようになります。
                </li>
              </ol>
            </div>
          </div>

          <div className="space-y-2 pt-3 border-t border-slate-800">
            <h4 className="font-medium text-slate-200 text-sm flex items-center gap-1.5">
              <Key className="w-4 h-4 text-emerald-400" /> 
              Spotify APIキー設定手順（最初から連携する場合）
            </h4>
            <ol className="list-decimal list-inside space-y-2 text-slate-400 pl-1">
              <li>
                <a 
                  href="https://developer.spotify.com/dashboard" 
                  target="_blank" 
                  rel="noopener noreferrer" 
                  className="text-emerald-400 hover:underline inline-flex items-center gap-1 font-bold"
                >
                  Spotify Developer Dashboard <ExternalLink className="w-3 h-3" />
                </a> にアクセスし、お手持ちのSpotifyアカウントでログインします（登録は無料・個人利用可）。
              </li>
              <li>
                <strong>Create app</strong>をクリックし、アプリ名（例：Walk Music Player）を設定して作成します。
              </li>
              <li>
                作成完了後、アプリの設定画面 <strong>Settings</strong> へ進み、<strong>Redirect URIs</strong> 欄に上記でコピーした2つのURLを追加登録し保存（Save）します。
              </li>
              <li>
                同じ設定画面の <strong>Client ID</strong> と <strong>Client Secret</strong> (View client secretをクリック) を取得します。
              </li>
              <li>
                AI Studioの右上 <strong>Settings ➔ Secrets</strong> パネルを開き、以下の環境変数を設定してください。
              </li>
            </ol>
          </div>

          <div className="p-3 bg-slate-900 rounded-lg border border-slate-800 font-mono space-y-1.5 text-[11px] text-emerald-300 select-all shadow-inner">
            <div>SPOTIFY_CLIENT_ID="[あなたのClient ID]"</div>
            <div>SPOTIFY_CLIENT_SECRET="[あなたのClient Secret]"</div>
          </div>

          <p className="text-slate-400 text-[11px]">
            ※ 設定後、アプリ開発サーバーが自動的に再起動します。完了後は「マイプレイリスト」タブからお持ちの全ての楽曲を検索し、BPM（テンポ）を同期させて再生できます！
          </p>
        </div>
      )}
    </div>
  );
}
