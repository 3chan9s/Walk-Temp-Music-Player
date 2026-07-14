import React from "react";
import { Loader2, Play, Pause, SkipForward, SkipBack, Volume2, VolumeX, Zap, Activity, Info, ExternalLink } from "lucide-react";
import { PlayerState } from "../types";

interface PlayerControlsProps {
  playerState: PlayerState;
  onPlayPause: () => void;
  onNext: () => void;
  onPrev: () => void;
  onSeek: (percent: number) => void;
  onVolumeChange: (vol: number) => void;
  targetSpm: number;
  autoSync: boolean;
  onToggleAutoSync: () => void;
  onOpenSpotify?: () => void;
}

export default function PlayerControls({
  playerState,
  onPlayPause,
  onNext,
  onPrev,
  onSeek,
  onVolumeChange,
  targetSpm,
  autoSync,
  onToggleAutoSync,
  onOpenSpotify
}: PlayerControlsProps) {
  const { activeTrack, isPlaying, progress, currentTime, duration, volume, playbackRate, isSyncing } = playerState;

  // Render minutes:seconds format
  const formatTime = (secs: number) => {
    if (isNaN(secs)) return "0:00";
    const minutes = Math.floor(secs / 60);
    const seconds = Math.floor(secs % 60);
    return `${minutes}:${seconds < 10 ? "0" : ""}${seconds}`;
  };

  const handleProgressBarClick = (e: React.MouseEvent<HTMLDivElement>) => {
    const rect = e.currentTarget.getBoundingClientRect();
    const clickX = e.clientX - rect.left;
    const width = rect.width;
    const percent = Math.max(0, Math.min(1, clickX / width));
    onSeek(percent);
  };

  return (
    <div className="w-full bg-slate-900 border border-slate-800/80 rounded-2xl p-6 shadow-xl relative overflow-hidden" id="player-controls">
      {/* Visual Glowing Grid Backing */}
      <div className="absolute top-0 right-0 h-32 w-32 bg-emerald-500/5 blur-[50px] rounded-full pointer-events-none" />

      {activeTrack ? (
        <div className="space-y-6">
          {/* Currently Playing Header Info */}
          <div className="flex items-center gap-4">
            <img
              src={activeTrack.albumArt}
              alt={activeTrack.name}
              className="w-16 h-16 rounded-xl object-cover border border-slate-700/60 shadow-lg shrink-0"
            />
            <div className="min-w-0 flex-1">
              <span className="text-[10px] uppercase tracking-widest text-emerald-400 font-bold font-mono flex items-center gap-1">
                <span className="h-1.5 w-1.5 bg-emerald-400 rounded-full animate-pulse"></span>
                NOW TRAINING WITH
              </span>
              <h4 className="font-bold text-slate-100 truncate text-base mt-0.5">{activeTrack.name}</h4>
              <p className="text-xs text-slate-400 truncate">{activeTrack.artist}</p>
            </div>
            
            {/* Song Native BPM Badge */}
            <div className="text-right shrink-0">
              <div className="bg-slate-950 border border-slate-800 px-3 py-1.5 rounded-xl">
                <div className="text-[10px] text-slate-500 font-mono">SONG BPM</div>
                {activeTrack.isDummyBpm ? (
                    <div className="flex items-center gap-1 text-slate-400 mt-1">
                      <Loader2 className="w-3 h-3 animate-spin" />
                      <span className="text-[10px]">Analyzing</span>
                    </div>
                  ) : (
                    <div className="text-base font-black text-emerald-400 font-mono tracking-tighter">
                      {activeTrack.bpm}
                    </div>
                  )}
              </div>
            </div>
          </div>

          {/* Interactive Playback Progress Bar */}
          <div className="space-y-1.5">
            <div
              onClick={handleProgressBarClick}
              className="h-2 w-full bg-slate-950 border border-slate-800/80 rounded-full cursor-pointer relative group flex items-center"
            >
              <div
                className="h-full bg-emerald-500 rounded-full relative group-hover:bg-emerald-400 transition-colors"
                style={{ width: `${progress * 100}%` }}
              >
                {/* Scrub Handle */}
                <div className="absolute right-0 top-1/2 -translate-y-1/2 translate-x-1/2 h-3.5 w-3.5 bg-white border-2 border-emerald-500 rounded-full scale-0 group-hover:scale-100 transition-transform shadow-lg shadow-black/80" />
              </div>
            </div>
            <div className="flex justify-between text-[11px] font-mono text-slate-500">
              <span>{formatTime(currentTime)}</span>
              <span>{formatTime(activeTrack.durationMs ? activeTrack.durationMs / 1000 : duration)}</span>
            </div>
          </div>

          {/* Live Pitch-Shifting Telemetry Controller */}
          <div className="bg-slate-950/70 border border-slate-800/60 rounded-xl p-4 space-y-3 shadow-inner">
            <div className="flex items-center justify-between">
              <div className="flex items-center gap-2">
                <Activity className="w-4 h-4 text-emerald-500 animate-pulse" />
                <span className="font-bold text-xs text-slate-300">パルス・シンクロ調整</span>
              </div>
              
              {/* Sync Active Toggle Switch */}
              <button
                onClick={onToggleAutoSync}
                className={`text-[10px] font-bold font-mono px-2.5 py-1 rounded-full transition-all duration-200 border cursor-pointer ${
                  autoSync
                    ? "bg-emerald-500/20 text-emerald-300 border-emerald-500/40 shadow-[0_0_10px_rgba(16,185,129,0.15)] animate-shimmer"
                    : "bg-slate-900 text-slate-500 border-slate-800"
                }`}
              >
                {autoSync ? "SYNC ON" : "SYNC OFF"}
              </button>
            </div>

            {autoSync ? (
              <div className="grid grid-cols-2 gap-2 text-center pt-1" id="sync-telemetry">
                <div className="p-2 rounded-lg bg-slate-900 border border-slate-850">
                  <div className="text-[9px] text-slate-500 font-mono">歩くピッチ (SPM)</div>
                  <div className="text-sm font-black text-slate-100 font-mono">{targetSpm}</div>
                </div>
                <div className="p-2 rounded-lg bg-slate-900 border border-slate-850">
                  <div className="text-[9px] text-slate-500 font-mono">原曲BPM</div>
                  {activeTrack.isDummyBpm ? (
                      <div className="text-xs text-slate-400 flex items-center gap-1 mt-0.5"><Loader2 className="w-3 h-3 animate-spin" /></div>
                    ) : (
                      <div className="text-sm font-black text-slate-100 font-mono">{activeTrack.bpm}</div>
                    )}
                </div>
              </div>
            ) : (
              <div className="text-xs text-slate-400 flex items-start gap-1 p-1">
                <Info className="w-3.5 h-3.5 text-slate-500 shrink-0 mt-0.5" />
                <span>BPM同期（SYNC ON）を有効にすると、あなたの歩くスピード（SPM）に合わせて、最もBPMが近い曲を自動的に選曲して再生します。曲のテンポ自体は変化しません。</span>
              </div>
            )}
          </div>

          {/* Primary Transport Panel */}
          <div className="flex items-center justify-between gap-4 pt-1">
            {/* Left Column: Volume slider */}
            <div className="flex items-center gap-2 w-28">
              <button 
                onClick={() => onVolumeChange(volume === 0 ? 0.7 : 0)}
                className="text-slate-400 hover:text-white transition-colors cursor-pointer"
              >
                {volume === 0 ? <VolumeX className="w-4 h-4 text-slate-500" /> : <Volume2 className="w-4 h-4" />}
              </button>
              <input
                type="range"
                min="0"
                max="1"
                step="0.01"
                value={volume}
                onChange={(e) => onVolumeChange(parseFloat(e.target.value))}
                className="w-full h-1 bg-slate-800 rounded-lg appearance-none cursor-pointer accent-emerald-500 hover:accent-emerald-400"
              />
            </div>

            {/* Middle Column: Transport commands */}
            <div className="flex items-center gap-3">
              <button
                onClick={onPrev}
                className="p-2.5 bg-slate-800 hover:bg-slate-700/80 rounded-xl text-slate-300 hover:text-white transition-all cursor-pointer border border-slate-750/50"
                title="前の曲"
              >
                <SkipBack className="w-4 h-4 fill-current" />
              </button>

              <button
                onClick={onPlayPause}
                className="p-4 bg-emerald-500 hover:bg-emerald-400 rounded-2xl text-slate-950 font-bold transition-all transform hover:scale-[1.03] active:scale-95 shadow-lg shadow-emerald-950/40 cursor-pointer"
                title={isPlaying ? "一時停止" : "再生"}
              >
                {isPlaying ? (
                  <Pause className="w-6 h-6 fill-current" />
                ) : (
                  <Play className="w-6 h-6 fill-current" />
                )}
              </button>

              <button
                onClick={onNext}
                className="p-2.5 bg-slate-800 hover:bg-slate-700/80 rounded-xl text-slate-300 hover:text-white transition-all cursor-pointer border border-slate-750/50"
                title="次の曲"
              >
                <SkipForward className="w-4 h-4 fill-current" />
              </button>
            </div>

            {/* Right Column: Active BPM sync status badge */}
            <div className="w-28 text-right flex items-center justify-end gap-1.5">
              <span className={`h-2.5 w-2.5 rounded-full ${isPlaying && isSyncing ? 'bg-emerald-400 animate-ping' : 'bg-slate-700'}`}></span>
              <span className="text-[10px] font-mono text-slate-400 font-bold">
                {isPlaying && isSyncing ? "SYNCED" : "UNLOCKED"}
              </span>
            </div>
          </div>

          {/* Spotify Open App Button (for full playback on mobile) */}
          {activeTrack.id && !activeTrack.id.startsWith("local-") && !activeTrack.id.startsWith("sandbox-") && !activeTrack.id.startsWith("demo-") && (
            <button 
              onClick={() => {
                if (onOpenSpotify) onOpenSpotify();
                window.location.href = `spotify:track:${activeTrack.id}`;
              }}
              className="mt-4 w-full py-2.5 bg-[#1DB954]/10 text-[#1DB954] hover:bg-[#1DB954]/20 border border-[#1DB954]/30 rounded-xl text-xs font-semibold tracking-wide transition-all flex items-center justify-center gap-2 cursor-pointer"
            >
              <ExternalLink size={14} />
              スマートフォンでフル再生するにはSpotifyで開く
            </button>
          )}
        </div>
      ) : (
        <div className="h-44 flex flex-col items-center justify-center text-center space-y-2 p-4 text-slate-400">
          <Zap className="w-8 h-8 text-slate-600 animate-pulse" />
          <p className="text-sm font-semibold">アクティブな楽曲が選択されていません</p>
          <p className="text-xs text-slate-500">下のトラックリストから楽曲を選択して、トレーニングを開始してください！</p>
        </div>
      )}
    </div>
  );
}
