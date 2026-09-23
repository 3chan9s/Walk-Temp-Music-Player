export interface NavigationGoal {
  destination: {
    lat: number;
    lon: number;
    name: string;
  } | null;
  arrivalTime: string; // "HH:MM" format
  status: 'idle' | 'active' | 'arrived' | 'late';
}

export interface NavigationState {
  goal: NavigationGoal;
  currentLat: number | null;
  currentLon: number | null;
  remainingDistanceM: number | null;
  remainingSeconds: number | null;
  requiredSpm: number | null;
  progressPercent: number;
}

export interface Track {
  id: string;
  name: string;
  artist: string;
  album: string;
  albumArt: string;
  previewUrl: string | null;
  bpm: number; isDummyBpm?: boolean;
  spotifyUrl?: string;
  durationMs?: number;
}

export type GaitType = 'stroll' | 'brisk' | 'power' | 'jog' | 'run';

export interface PacePreset {
  type: GaitType;
  label: string;
  spm: number;
  icon: string;
}

export interface PlayerState {
  isPlaying: boolean;
  activeTrack: Track | null;
  volume: number;
  progress: number; // 0 to 1
  currentTime: number; // seconds
  duration: number; // seconds
  isSyncing: boolean; // whether dynamic playback rate is stretching the audio
  playbackRate: number; // current speed factor
  playedTrackIds: string[];
}

declare global {
  interface Window {
    onSpotifyWebPlaybackSDKReady: () => void;
    Spotify: {
      Player: new (options: { name: string; getOAuthToken: (cb: (token: string) => void) => void; volume?: number; }) => any;
    };
  }
}
