import { Track } from "../types";
import { getCachedBpm, setCachedBpm } from "./bpmCache";
import defaultDbJson from "../data/playlistBpmDatabase.json";

const DB_KEY = "walkTempo_playlistBpmDb_v1";

export interface BpmDbTrackEntry {
  id: string;
  name: string;
  artist: string;
  bpm: number;
}

export interface BpmDbPlaylistEntry {
  id: string;
  name: string;
  updatedAt: string;
  tracks: Record<string, BpmDbTrackEntry>;
}

export interface PlaylistBpmDatabase {
  version: string;
  updatedAt: string;
  playlists: Record<string, BpmDbPlaylistEntry>;
  tracks: Record<string, BpmDbTrackEntry>;
}

/**
 * Loads the current JSON BPM Database from localStorage.
 * Initializes with default data if empty.
 */
export function getPlaylistBpmDatabase(): PlaylistBpmDatabase {
  try {
    const raw = localStorage.getItem(DB_KEY);
    if (!raw) {
      const initialDb = defaultDbJson as PlaylistBpmDatabase;
      localStorage.setItem(DB_KEY, JSON.stringify(initialDb));
      return initialDb;
    }
    const parsed = JSON.parse(raw);
    if (!parsed || !parsed.playlists || !parsed.tracks) {
      const fallbackDb = defaultDbJson as PlaylistBpmDatabase;
      localStorage.setItem(DB_KEY, JSON.stringify(fallbackDb));
      return fallbackDb;
    }
    return parsed as PlaylistBpmDatabase;
  } catch (e) {
    console.error("Failed to load Playlist BPM Database from localStorage:", e);
    return defaultDbJson as PlaylistBpmDatabase;
  }
}

/**
 * Saves the entire Playlist BPM Database to localStorage.
 */
export function setPlaylistBpmDatabase(db: PlaylistBpmDatabase): void {
  try {
    db.updatedAt = new Date().toISOString();
    localStorage.setItem(DB_KEY, JSON.stringify(db));
  } catch (e) {
    console.error("Failed to save Playlist BPM Database to localStorage:", e);
  }
}

/**
 * Once a playlist is opened, record/update its BPM database locally.
 */
export function savePlaylistToBpmDatabase(playlistId: string, playlistName: string, tracks: Track[]): void {
  const db = getPlaylistBpmDatabase();
  const now = new Date().toISOString();

  if (!db.playlists[playlistId]) {
    db.playlists[playlistId] = {
      id: playlistId,
      name: playlistName,
      updatedAt: now,
      tracks: {}
    };
  } else {
    db.playlists[playlistId].name = playlistName;
    db.playlists[playlistId].updatedAt = now;
  }

  tracks.forEach(track => {
    if (track.bpm && track.bpm > 0 && !track.isDummyBpm) {
      const entry: BpmDbTrackEntry = {
        id: track.id,
        name: track.name || "Unknown",
        artist: track.artist || "Unknown",
        bpm: Math.round(track.bpm)
      };
      db.playlists[playlistId].tracks[track.id] = entry;
      db.tracks[track.id] = entry;
      setCachedBpm(track.id, entry.bpm);
    }
  });

  setPlaylistBpmDatabase(db);
}

/**
 * Given a playlist's loaded tracks, enrich their BPMs from the local JSON database.
 */
export function enrichTracksWithBpmDb(playlistId: string, tracks: Track[]): Track[] {
  const db = getPlaylistBpmDatabase();
  const playlistEntry = db.playlists[playlistId];

  return tracks.map(track => {
    // 1. Check playlist-specific DB entry
    const playlistBpm = playlistEntry?.tracks[track.id]?.bpm;
    if (playlistBpm && playlistBpm > 0) {
      return { ...track, bpm: playlistBpm, isDummyBpm: false };
    }
    // 2. Check global tracks DB entry
    const globalBpm = db.tracks[track.id]?.bpm;
    if (globalBpm && globalBpm > 0) {
      return { ...track, bpm: globalBpm, isDummyBpm: false };
    }
    // 3. Fallback to old flat localStorage cache
    const cachedBpm = getCachedBpm(track.id);
    if (cachedBpm && cachedBpm > 0) {
      return { ...track, bpm: cachedBpm, isDummyBpm: false };
    }
    return track;
  });
}

/**
 * Record a measured/analyzed BPM for a track into the JSON database.
 */
export function updateTrackInBpmDb(trackId: string, trackName: string, artist: string, bpm: number, playlistId?: string): void {
  const db = getPlaylistBpmDatabase();
  const rounded = Math.round(bpm);
  const entry: BpmDbTrackEntry = {
    id: trackId,
    name: trackName || "Unknown Track",
    artist: artist || "Unknown Artist",
    bpm: rounded
  };

  db.tracks[trackId] = entry;

  if (playlistId && db.playlists[playlistId]) {
    db.playlists[playlistId].tracks[trackId] = entry;
    db.playlists[playlistId].updatedAt = new Date().toISOString();
  } else {
    // Check all existing playlists and update if track is present
    Object.keys(db.playlists).forEach(pid => {
      if (db.playlists[pid].tracks[trackId]) {
        db.playlists[pid].tracks[trackId] = entry;
        db.playlists[pid].updatedAt = new Date().toISOString();
      }
    });
  }

  setPlaylistBpmDatabase(db);
  setCachedBpm(trackId, rounded);
}

/**
 * Export the JSON database formatted string.
 */
export function exportPlaylistBpmDbJson(playlistId?: string): string {
  const db = getPlaylistBpmDatabase();
  if (playlistId && db.playlists[playlistId]) {
    // Export standard DB structure containing just this playlist and its tracks
    const exportedDb: PlaylistBpmDatabase = {
      version: "1.0",
      updatedAt: new Date().toISOString(),
      playlists: {
        [playlistId]: db.playlists[playlistId]
      },
      tracks: db.playlists[playlistId].tracks
    };
    return JSON.stringify(exportedDb, null, 2);
  }
  return JSON.stringify(db, null, 2);
}

/**
 * Import a JSON database string and merge it into the local database.
 */
export function importPlaylistBpmDbJson(jsonString: string): { success: boolean; count: number; error?: string } {
  try {
    const imported = JSON.parse(jsonString);
    if (!imported || typeof imported !== "object") {
      return { success: false, count: 0, error: "無効なJSONフォーマットです。" };
    }

    const db = getPlaylistBpmDatabase();
    let count = 0;

    // Support importing standard PlaylistBpmDatabase structure
    if (imported.playlists || imported.tracks) {
      if (imported.playlists) {
        Object.keys(imported.playlists).forEach(pid => {
          const impPlaylist = imported.playlists[pid];
          if (!db.playlists[pid]) {
            db.playlists[pid] = {
              id: pid,
              name: impPlaylist.name || "Imported Playlist",
              updatedAt: impPlaylist.updatedAt || new Date().toISOString(),
              tracks: {}
            };
          }
          if (impPlaylist.tracks) {
            Object.keys(impPlaylist.tracks).forEach(tid => {
              const trk = impPlaylist.tracks[tid];
              if (trk && trk.bpm > 0) {
                db.playlists[pid].tracks[tid] = {
                  id: tid,
                  name: trk.name || "Unknown",
                  artist: trk.artist || "Unknown",
                  bpm: Math.round(trk.bpm)
                };
                db.tracks[tid] = db.playlists[pid].tracks[tid];
                setCachedBpm(tid, trk.bpm);
                count++;
              }
            });
          }
        });
      }

      if (imported.tracks) {
        Object.keys(imported.tracks).forEach(tid => {
          const trk = imported.tracks[tid];
          if (trk && trk.bpm > 0) {
            db.tracks[tid] = {
              id: tid,
              name: trk.name || "Unknown",
              artist: trk.artist || "Unknown",
              bpm: Math.round(trk.bpm)
            };
            setCachedBpm(tid, trk.bpm);
            count++;
          }
        });
      }
    } else {
      return { success: false, count: 0, error: "対応していないJSONデータ構造です。" };
    }

    setPlaylistBpmDatabase(db);
    return { success: true, count };
  } catch (err: any) {
    console.error("Import JSON DB error:", err);
    return { success: false, count: 0, error: err.message || "JSONの解析に失敗しました。" };
  }
}
