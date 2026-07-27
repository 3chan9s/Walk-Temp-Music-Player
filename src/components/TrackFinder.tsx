import React, { useState, useEffect, useRef } from "react";
import { 
  Search, Play, AlertCircle, ListMusic, Music, LogOut, Loader2, User, UserCheck, Database, Download, Upload, Copy, Check
} from "lucide-react";
import {
  getPlaylistBpmDatabase,
  savePlaylistToBpmDatabase,
  enrichTracksWithBpmDb,
  updateTrackInBpmDb,
  exportPlaylistBpmDbJson,
  importPlaylistBpmDbJson
} from "../utils/playlistBpmDb";
import { Track } from "../types";
import { getCachedBpm, setCachedBpm } from "../utils/bpmCache";
import { CURATED_TRACKS } from "../data/curatedTracks";

interface TrackFinderProps {
  currentTrack: Track | null;
  targetSpm: number;
  onSelectTrack: (track: Track, pool?: Track[], shouldPlay?: boolean) => void;
  onPlaylistLoaded?: (tracks: Track[]) => void;
  spotifyConfigured: boolean;
  isPlaying: boolean;
  currentPlaylistTracks?: Track[];
}

interface SpotifyProfile {
  loggedIn: boolean;
  displayName?: string;
}

interface SpotifyArtist {
  id: string;
  name: string;
  image: string;
  genres: string[];
}

interface SpotifyPlaylist {
  id: string;
  name: string;
  description: string;
  image: string;
  tracksCount: number;
}

export default function TrackFinder({ currentTrack, targetSpm, onSelectTrack, onPlaylistLoaded, spotifyConfigured, isPlaying, currentPlaylistTracks }: TrackFinderProps) {
  const [activeTab, setActiveTab] = useState<"curated" | "my-playlists" | "spotify-search">("my-playlists");
  const [searchQuery, setSearchQuery] = useState("");
    const [spotifyTracks, setSpotifyTracks] = useState<Track[]>([]);
  const [spotifyArtists, setSpotifyArtists] = useState<SpotifyArtist[]>([]);
  const [isLoading, setIsLoading] = useState(false);
  const [artistLoadingId, setArtistLoadingId] = useState<string | null>(null);
  const [searchError, setSearchError] = useState<string | null>(null);
  const searchTimeoutRef = useRef<NodeJS.Timeout | null>(null);

  const [profile, setProfile] = useState<SpotifyProfile>({ loggedIn: false });
  const [playlists, setPlaylists] = useState<SpotifyPlaylist[]>([]);
  const [playlistsLoading, setPlaylistsLoading] = useState(false);
  const [playlistsError, setPlaylistsError] = useState<string | null>(null);
  const [jsonDbStatusMessage, setJsonDbStatusMessage] = useState<string | null>(null);
  const [dbTracksCount, setDbTracksCount] = useState<number>(0);

  const updateDbStatusForPlaylist = (playlistId: string, tracks: Track[]) => {
    const db = getPlaylistBpmDatabase();
    const pEntry = db.playlists[playlistId];
    let saved = 0;
    tracks.forEach(t => {
      if (pEntry?.tracks[t.id]?.bpm || db.tracks[t.id]?.bpm) {
        saved++;
      }
    });
    setDbTracksCount(saved);
  };

  const handleExportJsonDb = () => {
    if (!selectedPlaylist) return;
    savePlaylistToBpmDatabase(selectedPlaylist.id, selectedPlaylist.name, playlistTracks);
    const jsonString = exportPlaylistBpmDbJson(selectedPlaylist.id);
    const blob = new Blob([jsonString], { type: "application/json" });
    const url = URL.createObjectURL(blob);
    const a = document.createElement("a");
    a.href = url;
    a.download = `playlist-bpm-db_${selectedPlaylist.name.replace(/[^a-z0-9]/gi, '_').toLowerCase()}.json`;
    document.body.appendChild(a);
    a.click();
    document.body.removeChild(a);
    URL.revokeObjectURL(url);
    setJsonDbStatusMessage("プレイリストのBPMデータベースをJSONファイルでダウンロードしました！");
    setTimeout(() => setJsonDbStatusMessage(null), 4000);
  };

  const handleImportJsonDb = (e: React.ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0];
    if (!file) return;
    const reader = new FileReader();
    reader.onload = (event) => {
      const content = event.target?.result as string;
      if (!content) return;
      const res = importPlaylistBpmDbJson(content);
      if (res.success) {
        if (selectedPlaylist) {
          const reEnriched = enrichTracksWithBpmDb(selectedPlaylist.id, playlistTracks);
          setPlaylistTracks(reEnriched);
          if (onPlaylistLoaded) onPlaylistLoaded(reEnriched);
          updateDbStatusForPlaylist(selectedPlaylist.id, reEnriched);
        }
        setJsonDbStatusMessage(`${res.count}曲のBPMデータをJSONファイルからインポートして反映しました！`);
      } else {
        setJsonDbStatusMessage(`インポートエラー: ${res.error}`);
      }
      setTimeout(() => setJsonDbStatusMessage(null), 4000);
    };
    reader.readAsText(file);
    e.target.value = "";
  };

  const handleCopyJsonDb = () => {
    if (!selectedPlaylist) return;
    savePlaylistToBpmDatabase(selectedPlaylist.id, selectedPlaylist.name, playlistTracks);
    const jsonString = exportPlaylistBpmDbJson(selectedPlaylist.id);
    navigator.clipboard.writeText(jsonString).then(() => {
      setJsonDbStatusMessage("JSONデータをクリップボードにコピーしました！");
      setTimeout(() => setJsonDbStatusMessage(null), 4000);
    });
  };

  const [selectedPlaylist, setSelectedPlaylist] = useState<SpotifyPlaylist | null>(null);
  const [playlistTracks, setPlaylistTracks] = useState<Track[]>([]);
  const [playlistTracksLoading, setPlaylistTracksLoading] = useState(false);
  const [playlistTracksError, setPlaylistTracksError] = useState<string | null>(null);
  const [analyzerStatus, setAnalyzerStatus] = useState<string>("");

  useEffect(() => {
    fetchSpotifyProfile();
  }, []);

  const fetchSpotifyProfile = async () => {
    try {
      const res = await fetch(`/api/spotify/me?t=${Date.now()}`);
      if (res.ok) {
        const data = await res.json();
        setProfile(data);
        if (data.loggedIn) {
          fetchUserPlaylists();
        }
      }
    } catch (err) {
      console.error("Failed to fetch Spotify status", err);
    }
  };

  
  // Background BPM Analyzer for Search Results
  useEffect(() => {
    let active = true;

    const analyzeBpms = async () => {
      // Find track in spotifyTracks
      let targetList = 'search';
      let trackToAnalyze = spotifyTracks.find(t => t.isDummyBpm && t.previewUrl);
      
      // Or find track in playlistTracks
      if (!trackToAnalyze) {
        targetList = 'playlist';
        trackToAnalyze = playlistTracks.find(t => t.isDummyBpm && t.previewUrl);
      }

      if (!trackToAnalyze) return;

      try {
        const { detectBpm } = await import('../utils/BpmAnalyzer');
        if (active) setAnalyzerStatus(`Analyzing BPM for: ${trackToAnalyze.name}...`);
        
        const analyzedBpm = await detectBpm(trackToAnalyze.previewUrl!);
        
        if (!active) return;
        
        const finalBpm = analyzedBpm || trackToAnalyze.bpm;
        setCachedBpm(trackToAnalyze!.id, finalBpm);
        updateTrackInBpmDb(trackToAnalyze!.id, trackToAnalyze!.name, trackToAnalyze!.artist, finalBpm, selectedPlaylist?.id);
        
        if (targetList === 'search') {
          setSpotifyTracks(prev => prev.map(t => 
            t.id === trackToAnalyze!.id ? { ...t, bpm: finalBpm, isDummyBpm: false } : t
          ));
        } else {
          setPlaylistTracks(prev => prev.map(t => 
            t.id === trackToAnalyze!.id ? { ...t, bpm: finalBpm, isDummyBpm: false } : t
          ));
        }
        
        if (active) setAnalyzerStatus("");

      } catch (err) {
        console.error("Failed to analyze track:", trackToAnalyze.name, err);
        if (!active) return;
        
        if (targetList === 'search') {
          setSpotifyTracks(prev => prev.map(t => 
            t.id === trackToAnalyze!.id ? { ...t, isDummyBpm: false } : t
          ));
        } else {
          setPlaylistTracks(prev => prev.map(t => 
            t.id === trackToAnalyze!.id ? { ...t, isDummyBpm: false } : t
          ));
        }
        if (active) setAnalyzerStatus("");
      }
    };

    const timer = setTimeout(analyzeBpms, 500);

    return () => {
      active = false;
      clearTimeout(timer);
    };
  }, [spotifyTracks, playlistTracks]);


  const fetchUserPlaylists = async () => {
    setPlaylistsLoading(true);
    setPlaylistsError(null);
    try {
      const res = await fetch(`/api/spotify/playlists?t=${Date.now()}`);
      if (!res.ok) throw new Error("Failed to fetch playlists");
      const data = await res.json();
      setPlaylists(data.playlists || []);
    } catch (err: any) {
      setPlaylistsError("Spotifyの権限エラーです。代わりに模擬プレイリストを表示します。");
      setPlaylists([
        {
          id: "sandbox-playlist-1",
          name: "🚶 ウォーキング・エクササイズ (模擬再生)",
          description: "403権限エラー救済用の模擬プレイリスト：歩数に合わせてBPMが変化します。",
          image: "https://images.unsplash.com/photo-1541252260730-0412e8e2108e?auto=format&fit=crop&q=80&w=250&h=250",
          tracksCount: 6
        },
        {
          id: "sandbox-playlist-2",
          name: "🔥 ジョギング・ランニング (模擬再生)",
          description: "よりハイペースな活動に向けた模擬プレイリストです。",
          image: "https://images.unsplash.com/photo-1476480862126-209bfaa8edc8?auto=format&fit=crop&q=80&w=250&h=250",
          tracksCount: 6
        }
      ]);
    } finally {
      setPlaylistsLoading(false);
    }
  };

  const loadPlaylistTracks = async (playlist: SpotifyPlaylist) => {
    setSelectedPlaylist(playlist);
    setPlaylistTracksLoading(true);
    setPlaylistTracksError(null);
    setPlaylistTracks([]);

    if (playlist.id.startsWith("sandbox-playlist")) {
      setTimeout(() => {
        const enriched = enrichTracksWithBpmDb(playlist.id, CURATED_TRACKS);
        savePlaylistToBpmDatabase(playlist.id, playlist.name, enriched);
        updateDbStatusForPlaylist(playlist.id, enriched);
        setPlaylistTracks(enriched);
        setPlaylistTracksLoading(false);
        
        if (onPlaylistLoaded) onPlaylistLoaded(enriched);
      }, 500);
      return;
    }

    try {
      const res = await fetch(`/api/spotify/playlists/${playlist.id}/tracks?t=${Date.now()}`);
      if (!res.ok) throw new Error("Failed to fetch tracks");
      const data = await res.json();
      const loadedTracks = data.tracks || [];
      const enriched = enrichTracksWithBpmDb(playlist.id, loadedTracks);
      savePlaylistToBpmDatabase(playlist.id, playlist.name, enriched);
      updateDbStatusForPlaylist(playlist.id, enriched);
      setPlaylistTracks(enriched);
      
      if (onPlaylistLoaded) onPlaylistLoaded(enriched);
    } catch (err: any) {
      setPlaylistTracksError(err.message || "Error fetching playlist tracks.");
    } finally {
      setPlaylistTracksLoading(false);
    }
  };

  const handleConnectSpotify = () => {
    const authWindow = window.open("", "spotify_oauth_popup", "width=550,height=680");
    if (!authWindow) {
      setSearchError("Popup blocked. Please allow popups for this site.");
      return;
    }
    authWindow.document.write("<div>Loading...</div>");
    fetch("/api/auth/spotify/url")
      .then(res => res.json())
      .then(data => {
        if (data.url) authWindow.location.href = data.url;
        else authWindow.close();
      })
      .catch(() => authWindow.close());
  };

  useEffect(() => {
    const handleMessage = (event: MessageEvent) => {
      if (event.data?.type === 'OAUTH_AUTH_SUCCESS') {
        setPlaylistsError(null);
        setPlaylistTracksError(null);
        fetchSpotifyProfile();
      }
    };
    window.addEventListener('message', handleMessage);
    return () => window.removeEventListener('message', handleMessage);
  }, []);

  const handleLogoutSpotify = async () => {
    try {
      await fetch('/api/auth/spotify/logout', { method: 'POST' });
      setProfile({ loggedIn: false });
      setPlaylists([]);
      setSelectedPlaylist(null);
      setPlaylistTracks([]);
    } catch (e) {
      console.error(e);
    }
  };

  const playBestMatchingPaceTrack = () => {
    if (playlistTracks.length === 0) return;
    let bestTrack = playlistTracks[0];
    let minDiff = Math.abs(playlistTracks[0].bpm - targetSpm);
    for (let i = 1; i < playlistTracks.length; i++) {
      const diff = Math.abs(playlistTracks[i].bpm - targetSpm);
      if (diff < minDiff) {
        minDiff = diff;
        bestTrack = playlistTracks[i];
      }
    }
    onSelectTrack(bestTrack, playlistTracks);
  };

  const triggerSpotifySearch = async (query: string) => {
    if (!query.trim()) {
      setSpotifyTracks([]);
      setSpotifyArtists([]);
      setSearchError(null);
      return;
    }
    setIsLoading(true);
    setSearchError(null);
    try {
      const response = await fetch(`/api/spotify/search?q=${encodeURIComponent(query)}&type=artist`);
      if (!response.ok) throw new Error("Search failed");
      const data = await response.json();
      if (true) {
        setSpotifyArtists(data.artists || []);
      } else {
        const processCache = (tracks: Track[]) => tracks.map((t: Track) => {
  const cachedBpm = getCachedBpm(t.id);
  if (cachedBpm) return { ...t, bpm: cachedBpm, isDummyBpm: false };
  // If no preview URL, we can't analyze it, so just accept the fallback BPM
  if (!t.previewUrl) return { ...t, isDummyBpm: false };
  return t;
});
        setSpotifyTracks(processCache(data.tracks || []));
      }
    } catch (err: any) {
      setSearchError(err.message || "Error searching.");
      setSpotifyTracks([]);
      setSpotifyArtists([]);
    } finally {
      setIsLoading(false);
    }
  };

  const handleArtistSelect = async (artist: SpotifyArtist) => {
    setArtistLoadingId(artist.id);
    setSearchError(null);
    try {
      const res = await fetch(`/api/spotify/artists/${artist.id}/top-tracks`);
      if (!res.ok) throw new Error("Failed to fetch artist tracks");
      const data = await res.json();
      const tracks: Track[] = data.tracks || [];
      if (tracks.length === 0) {
        setSearchError("No tracks found for this artist.");
        return;
      }
      
      // Find best BPM match
      let bestTrack = tracks[0];
      let minDiff = Infinity;
      tracks.forEach(track => {
        const diff = Math.abs(track.bpm - targetSpm);
        if (diff < minDiff) {
          minDiff = diff;
          bestTrack = track;
        }
      });
      onSelectTrack(bestTrack, tracks);
    } catch (err: any) {
      setSearchError(err.message || "Error fetching artist tracks.");
    } finally {
      setArtistLoadingId(null);
    }
  };

  const handleSearchChange = (e: React.ChangeEvent<HTMLInputElement>) => {
    const val = e.target.value;
    setSearchQuery(val);
    if (searchTimeoutRef.current) clearTimeout(searchTimeoutRef.current);
    searchTimeoutRef.current = setTimeout(() => triggerSpotifySearch(val), 800);
  };
  
  

  const renderTrackItem = (trackOriginal: Track, pool: Track[]) => {
      const track = currentPlaylistTracks?.find(t => t.id === trackOriginal.id) || trackOriginal;
    const isSelected = currentTrack?.id === track.id;
    return (
      <div
        key={track.id}
        onClick={() => onSelectTrack(track, pool)}
        className={`flex items-center gap-4 p-3 rounded-lg cursor-pointer transition-all ${isSelected ? "bg-emerald-900 border border-emerald-500" : "bg-slate-800 hover:bg-slate-700"}`}
      >
        <img src={track.albumArt || "https://images.unsplash.com/photo-1614613535308-eb5fbd3d2c17?w=100"} alt="Art" className="w-12 h-12 rounded-md object-cover" />
        <div className="flex-1 min-w-0">
          <div className="font-bold text-sm truncate">{track.name}</div>
          <div className="text-xs text-slate-400 truncate">{track.artist}</div>
        </div>
        <div className="flex items-center">
          {track.isDummyBpm ? (
            <div className="text-slate-400 font-bold text-[10px] bg-slate-800 px-2 py-1 rounded flex items-center gap-1">
              <Loader2 className="w-3 h-3 animate-spin" />
              <span className="hidden sm:inline">Analyzing</span>
            </div>
          ) : (
            <div className="text-emerald-400 font-bold text-sm bg-emerald-950 px-2 py-1 rounded">
              {Math.round(track.bpm)} BPM
            </div>
          )}
        </div>
      </div>
    );
  };

  return (
    <div className="bg-slate-900/50 rounded-2xl p-6 border border-slate-800/60 shadow-xl flex flex-col h-full">
      <div className="flex gap-2 border-b border-slate-800 pb-4 mb-4">
        <button onClick={() => setActiveTab("curated")} className={`flex-1 py-2 text-xs font-bold rounded-lg transition-colors ${activeTab === "curated" ? "bg-emerald-500/20 text-emerald-400" : "text-slate-400 hover:bg-slate-800"}`}>Curated</button>
        <button onClick={() => setActiveTab("my-playlists")} className={`flex-1 py-2 text-xs font-bold rounded-lg transition-colors ${activeTab === "my-playlists" ? "bg-emerald-500/20 text-emerald-400" : "text-slate-400 hover:bg-slate-800"}`}>My Playlists</button>
        <button onClick={() => setActiveTab("spotify-search")} className={`flex-1 py-2 text-xs font-bold rounded-lg transition-colors ${activeTab === "spotify-search" ? "bg-emerald-500/20 text-emerald-400" : "text-slate-400 hover:bg-slate-800"}`}>Search</button>
      </div>

      <div className="flex-1 overflow-y-auto pr-2">
        {activeTab === "curated" && (
          <div className="space-y-2">
            {CURATED_TRACKS.map(t => renderTrackItem(t, CURATED_TRACKS))}
          </div>
        )}

        {activeTab === "my-playlists" && (
          <div className="space-y-4">
            {!profile.loggedIn ? (
              <div className="text-center p-6 bg-slate-800/50 rounded-xl">
                <Music className="w-12 h-12 mx-auto mb-4 text-slate-500" />
                <p className="mb-4 text-sm text-slate-300">Connect to Spotify to access your playlists.</p>
                <button onClick={handleConnectSpotify} className="bg-emerald-500 hover:bg-emerald-600 text-black font-bold py-2 px-4 rounded-lg">Connect Spotify</button>
              </div>
            ) : selectedPlaylist ? (
              <div>
                <div className="flex items-center gap-4 mb-4 bg-slate-800 p-4 rounded-xl">
                  <img src={selectedPlaylist.image || "https://images.unsplash.com/photo-1614613535308-eb5fbd3d2c17?w=100"} alt="Playlist" className="w-16 h-16 rounded shadow-lg object-cover" />
                  <div className="flex-1">
                    <h3 className="font-bold text-lg truncate">{selectedPlaylist.name}</h3>
                    <p className="text-xs text-slate-400">{selectedPlaylist.tracksCount} tracks</p>
                  </div>
                  <button onClick={playBestMatchingPaceTrack} className="bg-emerald-500 hover:bg-emerald-600 text-black font-bold p-3 rounded-full flex-shrink-0">
                    <Play className="w-5 h-5 fill-current" />
                  </button>
                </div>
                <button onClick={() => setSelectedPlaylist(null)} className="text-xs text-slate-400 mb-4 hover:text-white">← Back to Playlists</button>

                {/* BPM JSON Database Control Panel */}
                <div className="mb-6 bg-slate-800/90 border border-emerald-500/30 rounded-xl p-4 shadow-lg">
                  <div className="flex items-center justify-between mb-2">
                    <div className="flex items-center gap-2">
                      <Database className="w-5 h-5 text-emerald-400" />
                      <span className="font-bold text-sm text-slate-100">プレイリストBPM JSONデータベース</span>
                    </div>
                    <span className="text-xs font-semibold bg-emerald-500/20 text-emerald-300 px-2.5 py-1 rounded-full border border-emerald-500/40">
                      保存済: {dbTracksCount} / {playlistTracks.length} 曲
                    </span>
                  </div>
                  <p className="text-xs text-slate-400 mb-3">
                    開いたプレイリストの曲BPMをローカルJSONデータベースに記録・管理します。ファイルへの書き出しや取り込みが可能です。
                  </p>
                  
                  {jsonDbStatusMessage && (
                    <div className="mb-3 p-2.5 bg-emerald-500/20 border border-emerald-500/40 text-emerald-300 rounded-lg text-xs flex items-center gap-2">
                      <Check className="w-4 h-4 flex-shrink-0" />
                      <span>{jsonDbStatusMessage}</span>
                    </div>
                  )}

                  <div className="flex flex-wrap items-center gap-2">
                    <button
                      onClick={handleExportJsonDb}
                      className="flex items-center gap-1.5 bg-emerald-600 hover:bg-emerald-500 text-white font-semibold px-3 py-1.5 rounded-lg text-xs transition-colors shadow-sm"
                    >
                      <Download className="w-3.5 h-3.5" />
                      <span>JSONを保存 (.jsonダウンロード)</span>
                    </button>

                    <label className="flex items-center gap-1.5 bg-slate-700 hover:bg-slate-600 text-slate-200 font-semibold px-3 py-1.5 rounded-lg text-xs cursor-pointer transition-colors border border-slate-600">
                      <Upload className="w-3.5 h-3.5" />
                      <span>JSONをインポート (読込)</span>
                      <input
                        type="file"
                        accept=".json"
                        onChange={handleImportJsonDb}
                        className="hidden"
                      />
                    </label>

                    <button
                      onClick={handleCopyJsonDb}
                      className="flex items-center gap-1.5 bg-slate-700 hover:bg-slate-600 text-slate-300 hover:text-white font-medium px-3 py-1.5 rounded-lg text-xs transition-colors border border-slate-600"
                    >
                      <Copy className="w-3.5 h-3.5" />
                      <span>JSONをコピー</span>
                    </button>
                  </div>
                </div>
                
                {playlistTracksLoading ? (
                  <div className="flex justify-center p-8"><Loader2 className="w-8 h-8 animate-spin text-emerald-500" /></div>
                ) : playlistTracksError ? (
                  <div className="p-4 bg-red-500/20 text-red-400 rounded-lg text-sm">{playlistTracksError}</div>
                ) : (
                  <div className="space-y-2">
                    {playlistTracks.map(t => renderTrackItem(t, playlistTracks))}
                  </div>
                )}
              </div>
            ) : (
              <div>
                <div className="flex justify-between items-center mb-4">
                  <span className="text-sm font-bold text-slate-300">Your Playlists</span>
                  <button onClick={handleLogoutSpotify} className="text-xs text-red-400 hover:underline flex items-center gap-1"><LogOut className="w-3 h-3"/> Logout</button>
                </div>
                {playlistsLoading ? (
                  <div className="flex justify-center p-8"><Loader2 className="w-8 h-8 animate-spin text-emerald-500" /></div>
                ) : (
                  <>
                    {playlistsError && (
                      <div className="p-4 bg-amber-500/20 border border-amber-500/30 text-amber-400 rounded-lg text-xs mb-4">
                        {playlistsError}
                      </div>
                    )}
                    <div className="grid grid-cols-2 gap-3">
                      {playlists.map(p => (
                          <div key={p.id} onClick={() => loadPlaylistTracks(p)} className="bg-slate-800 p-3 rounded-xl cursor-pointer hover:bg-slate-700 transition-colors">
                            <img src={p.image || "https://images.unsplash.com/photo-1614613535308-eb5fbd3d2c17?w=100"} alt="Cover" className="w-full aspect-square rounded-lg object-cover mb-2" />
                            <h4 className="font-bold text-sm truncate">{p.name}</h4>
                            <p className="text-xs text-slate-400">{p.tracksCount} tracks</p>
                          </div>
                      ))}
                    </div>
                  </>
                )}
              </div>
            )}
          </div>
        )}

        {activeTab === "spotify-search" && (
          <div className="space-y-4">
            <div className="relative">
              <Search className="w-5 h-5 absolute left-3 top-3 text-slate-400" />
              <input 
                type="text" 
                value={searchQuery}
                onChange={handleSearchChange}
                placeholder="アーティスト名で検索..."
                className="w-full bg-slate-800 border-none rounded-xl py-3 pl-10 pr-4 text-sm focus:ring-2 focus:ring-emerald-500 outline-none"
              />
            </div>
            {isLoading ? (
              <div className="flex justify-center p-8"><Loader2 className="w-8 h-8 animate-spin text-emerald-500" /></div>
            ) : searchError ? (
              <div className="p-4 bg-red-500/20 border border-red-500/30 text-red-400 rounded-lg text-sm">{searchError}</div>
            ) : spotifyArtists.length > 0 ? (
              <div className="grid grid-cols-2 gap-3">
                {spotifyArtists.map(artist => (
                  <div 
                    key={artist.id} 
                    onClick={() => handleArtistSelect(artist)}
                    className="bg-slate-800 p-3 rounded-xl cursor-pointer hover:bg-slate-700 transition-colors flex flex-col items-center text-center relative"
                  >
                    {artistLoadingId === artist.id && (
                      <div className="absolute inset-0 bg-slate-900/50 flex items-center justify-center rounded-xl z-10 backdrop-blur-sm">
                        <Loader2 className="w-6 h-6 animate-spin text-emerald-500" />
                      </div>
                    )}
                    {artist.image ? (
                      <img src={artist.image} alt={artist.name} className="w-16 h-16 rounded-full object-cover mb-2 border-2 border-slate-700" />
                    ) : (
                      <div className="w-16 h-16 rounded-full bg-slate-700 flex items-center justify-center mb-2">
                        <User className="w-8 h-8 text-slate-500" />
                      </div>
                    )}
                    <h4 className="font-bold text-sm line-clamp-2">{artist.name}</h4>
                  </div>
                ))}
              </div>
            ) : searchQuery ? (
              <div className="text-center p-8 text-slate-500 text-sm">No results found.</div>
            ) : (
              <div className="text-center p-8 text-slate-500 text-sm">Enter an artist name to search.</div>
            )}
          </div>
        )}
      </div>
    </div>
  );
}
