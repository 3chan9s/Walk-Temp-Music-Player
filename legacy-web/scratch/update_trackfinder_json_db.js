const fs = require('fs');
let content = fs.readFileSync('src/components/TrackFinder.tsx', 'utf-8');
content = content.replace(/\r\n/g, '\n');

// 1. Update imports
const oldImportRegex = /import \{\s*Search,\s*Play,\s*AlertCircle,\s*ListMusic,\s*Music,\s*LogOut,\s*Loader2,\s*User,\s*UserCheck\s*\} from "lucide-react";/;
const newImports = `import { 
  Search, Play, AlertCircle, ListMusic, Music, LogOut, Loader2, User, UserCheck, Database, Download, Upload, Copy, Check
} from "lucide-react";
import {
  getPlaylistBpmDatabase,
  savePlaylistToBpmDatabase,
  enrichTracksWithBpmDb,
  updateTrackInBpmDb,
  exportPlaylistBpmDbJson,
  importPlaylistBpmDbJson
} from "../utils/playlistBpmDb";`;

if (oldImportRegex.test(content)) {
  content = content.replace(oldImportRegex, newImports);
  console.log('1. Updated imports successfully.');
} else {
  console.log('1. Failed to update imports.');
}

// 2. Add state and handlers right inside TrackFinder component (after `const [playlistsError, setPlaylistsError] = useState<string | null>(null);`)
const anchorRegex = /const \[playlistsError, setPlaylistsError\] = useState<string \| null>\(null\);/;
const stateAndHandlers = `const [playlistsError, setPlaylistsError] = useState<string | null>(null);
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
    a.download = \`playlist-bpm-db_\${selectedPlaylist.name.replace(/[^a-z0-9]/gi, '_').toLowerCase()}.json\`;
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
        setJsonDbStatusMessage(\`\${res.count}曲のBPMデータをJSONファイルからインポートして反映しました！\`);
      } else {
        setJsonDbStatusMessage(\`インポートエラー: \${res.error}\`);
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
  };`;

if (anchorRegex.test(content)) {
  content = content.replace(anchorRegex, stateAndHandlers);
  console.log('2. Added state and handlers successfully.');
} else {
  console.log('2. Failed to add state and handlers.');
}

// 3. Update loadPlaylistTracks
const oldLoadPlaylistRegex = /const loadPlaylistTracks = async \(playlist: SpotifyPlaylist\) => \{\s*setSelectedPlaylist\(playlist\);\s*setPlaylistTracksLoading\(true\);\s*setPlaylistTracksError\(null\);\s*setPlaylistTracks\(\[\]\);\s*if \(playlist\.id\.startsWith\("sandbox-playlist"\)\) \{\s*setTimeout\(\(\) => \{\s*setPlaylistTracks\(CURATED_TRACKS\);\s*setPlaylistTracksLoading\(false\);\s*if \(onPlaylistLoaded\) onPlaylistLoaded\(CURATED_TRACKS\);\s*\}, 500\);\s*return;\s*\}\s*try \{\s*const res = await fetch\(\`\/api\/spotify\/playlists\/\${playlist\.id}\/tracks\?t=\${Date\.now\(\)}\`\);\s*if \(!res\.ok\) throw new Error\("Failed to fetch tracks"\);\s*const data = await res\.json\(\);\s*const loadedTracks = data\.tracks \|\| \[\];\s*setPlaylistTracks\(loadedTracks\);\s*if \(onPlaylistLoaded\) onPlaylistLoaded\(loadedTracks\);\s*\} catch \(err: any\) \{/;

const newLoadPlaylist = `const loadPlaylistTracks = async (playlist: SpotifyPlaylist) => {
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
      const res = await fetch(\`/api/spotify/playlists/\${playlist.id}/tracks?t=\${Date.now()}\`);
      if (!res.ok) throw new Error("Failed to fetch tracks");
      const data = await res.json();
      const loadedTracks = data.tracks || [];
      const enriched = enrichTracksWithBpmDb(playlist.id, loadedTracks);
      savePlaylistToBpmDatabase(playlist.id, playlist.name, enriched);
      updateDbStatusForPlaylist(playlist.id, enriched);
      setPlaylistTracks(enriched);
      
      if (onPlaylistLoaded) onPlaylistLoaded(enriched);
    } catch (err: any) {`;

if (oldLoadPlaylistRegex.test(content)) {
  content = content.replace(oldLoadPlaylistRegex, newLoadPlaylist);
  console.log('3. Updated loadPlaylistTracks successfully.');
} else {
  console.log('3. Failed to update loadPlaylistTracks.');
}

// 4. Update analyzeNextTrack to call updateTrackInBpmDb
const oldAnalyzeRegex = /const finalBpm = analyzedBpm \|\| trackToAnalyze\.bpm;\s*setCachedBpm\(trackToAnalyze!\.id, finalBpm\);/;
const newAnalyze = `const finalBpm = analyzedBpm || trackToAnalyze.bpm;
        setCachedBpm(trackToAnalyze!.id, finalBpm);
        updateTrackInBpmDb(trackToAnalyze!.id, trackToAnalyze!.name, trackToAnalyze!.artist, finalBpm, selectedPlaylist?.id);`;

if (oldAnalyzeRegex.test(content)) {
  content = content.replace(oldAnalyzeRegex, newAnalyze);
  console.log('4. Updated analyzeNextTrack successfully.');
} else {
  console.log('4. Failed to update analyzeNextTrack.');
}

// 5. Add BPM JSON Database UI Panel after `<button onClick={() => setSelectedPlaylist(null)} className="text-xs text-slate-400 mb-4 hover:text-white">← Back to Playlists</button>`
const oldBackBtnRegex = /<button onClick=\{\(\) => setSelectedPlaylist\(null\)\} className="text-xs text-slate-400 mb-4 hover:text-white">← Back to Playlists<\/button>/;
const newBackBtnAndPanel = `<button onClick={() => setSelectedPlaylist(null)} className="text-xs text-slate-400 mb-4 hover:text-white">← Back to Playlists</button>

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
                </div>`;

if (oldBackBtnRegex.test(content)) {
  content = content.replace(oldBackBtnRegex, newBackBtnAndPanel);
  console.log('5. Added BPM JSON Database UI Panel successfully.');
} else {
  console.log('5. Failed to add BPM JSON Database UI Panel.');
}

fs.writeFileSync('src/components/TrackFinder.tsx', content, 'utf-8');
console.log('TrackFinder.tsx updated successfully.');
