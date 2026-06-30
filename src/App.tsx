import { useState, useEffect, useRef } from "react";
import { 
  Flame, Heart, Smartphone, HelpCircle, 
  Map, Milestone, RefreshCw, Zap, Sliders, 
  Check, Settings, Activity, Footprints, Info 
} from "lucide-react";
import { motion, AnimatePresence } from "motion/react";
import DynamicShoe from "./components/DynamicShoe";
import SpotifySetupGuide from "./components/SpotifySetupGuide";
import PlayerControls from "./components/PlayerControls";
import TrackFinder from "./components/TrackFinder";
import { Track, PlayerState, GaitType, PacePreset } from "./types";
import { CURATED_TRACKS } from "./data/curatedTracks";
import RhythmicSynth from "./lib/rhythmicSynth";

// Cadence SPM Presets
const PACE_PRESETS: PacePreset[] = [
  { type: "stroll", label: "散歩 (Slow)", spm: 85, icon: "🚶" },
  { type: "brisk", label: "早歩き (Brisk)", spm: 105, icon: "👟" },
  { type: "power", label: "競歩 (Power)", spm: 122, icon: "⚡" },
  { type: "jog", label: "ジョグ (Jog)", spm: 142, icon: "🏃" },
  { type: "run", label: "ダッシュ (Sprint)", spm: 165, icon: "🔥" }
];

export default function App() {
  // Target walking tempo (Steps per Minute - SPM)
  const [targetSpm, setTargetSpm] = useState<number>(120);
  const [autoSync, setAutoSync] = useState<boolean>(true);
  const [spotifyConfigured, setSpotifyConfigured] = useState<boolean>(false);

  // Sensor states
  const [isMotionActive, setIsMotionActive] = useState<boolean>(false);
  const [isGpsActive, setIsGpsActive] = useState<boolean>(false);
  const [isSimulatedDriftActive, setIsSimulatedDriftActive] = useState<boolean>(false);

  // Tapping state array for Tap-to-SPM
  const [tapTimes, setTapTimes] = useState<number[]>([]);

  // Music Player state representation
  const [playerState, setPlayerState] = useState<PlayerState>({
    isPlaying: false,
    activeTrack: CURATED_TRACKS[2], // Default to 120 SPM local track
    volume: 0.7,
    progress: 0,
    currentTime: 0,
    duration: 0,
    isSyncing: true,
    playbackRate: 1.0,
    playedTrackIds: [],
  });
  
  // Track pool for current playlist
  const [currentPlaylistTracks, setCurrentPlaylistTracks] = useState<Track[]>(CURATED_TRACKS);

  // Audio References
  const audioRef = useRef<HTMLAudioElement | null>(null);
  const synthRef = useRef<RhythmicSynth | null>(null);
  const gpsWatchId = useRef<number | null>(null);
  const fakeProgressTimer = useRef<NodeJS.Timeout | null>(null);
  const nextTrackRef = useRef<() => void>(() => {});

  // Spotify SDK References
  const [spotifyPlayer, setSpotifyPlayer] = useState<any>(null);
  const [spotifyDeviceId, setSpotifyDeviceId] = useState<string | null>(null);
  const activeTrackIdRef = useRef<string | null>(playerState.activeTrack?.id || null);

  // Check backend server Spotify credentials configuration status on startup
  useEffect(() => {
    const fetchStatus = async () => {
      try {
        const res = await fetch("/api/spotify/status");
        if (res.ok) {
          const data = await res.json();
          setSpotifyConfigured(!!data.configured);
        }
      } catch (err) {
        console.error("Backend credentials check failed", err);
      }
    };
    fetchStatus();
  }, []);

  // Update activeTrackIdRef
  useEffect(() => {
    activeTrackIdRef.current = playerState.activeTrack?.id || null;
  }, [playerState.activeTrack?.id]);

  // Initialize Spotify Web Playback SDK
  useEffect(() => {
    if (!spotifyConfigured) return;

    fetch("/api/spotify/token")
      .then(res => {
        if (!res.ok) throw new Error("No token");
        return res.json();
      })
      .then(data => {
        const token = data.token;
        
        window.onSpotifyWebPlaybackSDKReady = () => {
          const player = new window.Spotify.Player({
            name: 'Walk Tempo Music Player',
            getOAuthToken: (cb: any) => { cb(token); },
            volume: 1.0 // Use max volume, control natively if possible or sync later
          });

          player.addListener('initialization_error', ({ message }: any) => { console.error("SDK Init Error:", message); });
          player.addListener('authentication_error', ({ message }: any) => { console.error("SDK Auth Error:", message); });
          player.addListener('account_error', ({ message }: any) => { console.error("SDK Account Error:", message); });
          player.addListener('playback_error', ({ message }: any) => { console.error("SDK Playback Error:", message); });

          player.addListener('player_state_changed', (state: any) => {
            if (!state) return;

            // Determine if track ended naturally (position 0, paused, and not resuming)
            // Removed previous_tracks.length > 0 check because it fails when we play single tracks via URIs array
            const ended = state.paused && state.position === 0 && 
                          state.restrictions.disallow_resuming_reasons && 
                          state.restrictions.disallow_resuming_reasons.includes("not_paused");
            
            if (ended) {
              console.log("Spotify SDK track ended!");
              if (nextTrackRef.current) nextTrackRef.current();
            }
          });

          player.addListener('ready', ({ device_id }: any) => {
            console.log('Spotify SDK Ready with Device ID', device_id);
            setSpotifyDeviceId(device_id);
            setSpotifyPlayer(player);
          });

          player.connect();
        };
        
        if (window.Spotify && !spotifyPlayer) {
          window.onSpotifyWebPlaybackSDKReady();
        }
      })
      .catch(err => {
        console.log("Not logged in or no token for Spotify SDK", err);
      });
  }, [spotifyConfigured]);

  // Initialize Audio & Synth Singletons on mount
  useEffect(() => {
    audioRef.current = new Audio();
    audioRef.current.volume = playerState.volume;

    // Synchronize media listeners to local React state
    const onTimeUpdate = () => {
      if (!audioRef.current) return;
      const current = audioRef.current.currentTime;
      const dur = isNaN(audioRef.current.duration) ? 0 : audioRef.current.duration;
      setPlayerState((prev) => ({
        ...prev,
        currentTime: current,
        duration: dur,
        progress: dur > 0 ? current / dur : 0,
      }));
    };

    const onLoadedMetadata = () => {
      if (!audioRef.current) return;
      setPlayerState((prev) => ({
        ...prev,
        duration: audioRef.current?.duration || 0,
      }));
    };

    const onEnded = () => {
      if (nextTrackRef.current) {
        nextTrackRef.current();
      }
    };

    audioRef.current.addEventListener("timeupdate", onTimeUpdate);
    audioRef.current.addEventListener("loadedmetadata", onLoadedMetadata);
    audioRef.current.addEventListener("ended", onEnded);

    synthRef.current = new RhythmicSynth();

    return () => {
      if (audioRef.current) {
        audioRef.current.pause();
        audioRef.current.removeEventListener("timeupdate", onTimeUpdate);
        audioRef.current.removeEventListener("loadedmetadata", onLoadedMetadata);
        audioRef.current.removeEventListener("ended", onEnded);
      }
      if (synthRef.current) {
        synthRef.current.stop();
      }
      if (fakeProgressTimer.current) {
        clearInterval(fakeProgressTimer.current);
      }
    };
  }, []);

  // Update track playback details when player selection modifications occur
  const loadAndPlayTrack = async (track: Track, shouldPlayNow = playerState.isPlaying) => {
    if (!audioRef.current || !synthRef.current) return;

    // Reset synthetic progress timer if active
    if (fakeProgressTimer.current) {
      clearInterval(fakeProgressTimer.current);
      fakeProgressTimer.current = null;
    }

    setPlayerState((prev) => {
      const newPlayedIds = prev.playedTrackIds.includes(track.id) 
        ? prev.playedTrackIds 
        : [...prev.playedTrackIds, track.id];

      return {
        ...prev,
        activeTrack: track,
        currentTime: 0,
        progress: 0,
        playbackRate: 1.0,
        isSyncing: autoSync,
        playedTrackIds: newPlayedIds
      };
    });

    // 1. Premium Spotify SDK Playback
    if (spotifyDeviceId && !track.id.startsWith("local-")) {
      audioRef.current.pause();
      synthRef.current.stop();
      
      let sdkSuccess = false;
      if (shouldPlayNow) {
        try {
          const res = await fetch("/api/spotify/play", {
            method: "PUT",
            headers: { "Content-Type": "application/json" },
            body: JSON.stringify({ 
              device_id: spotifyDeviceId, 
              uris: [`spotify:track:${track.id}`] 
            })
          });
          
          if (res.ok) {
            sdkSuccess = true;
            setPlayerState((prev) => ({ ...prev, isPlaying: true }));
          } else {
            console.warn("Spotify SDK playback API error, falling back to preview...", await res.text());
          }
        } catch (err) {
          console.error("Spotify SDK playback failed, falling back...", err);
        }
        
        if (sdkSuccess) return;
        // If SDK failed, fall through to classical preview playback
      } else {
        setPlayerState((prev) => ({ ...prev, isPlaying: false }));
        return;
      }
    }

    if (track.previewUrl) {
      // 2. Classical HTML5 Audio track with preview
      synthRef.current.stop();
      audioRef.current.src = track.previewUrl;
      audioRef.current.load();

      // Disable rate stretching completely for Auto DJ mode
      audioRef.current.playbackRate = 1.0;

      if (shouldPlayNow) {
        audioRef.current.play()
          .then(() => setPlayerState((prev) => ({ ...prev, isPlaying: true })))
          .catch((e) => {
            console.error("Audio playback interrupted", e);
            setPlayerState((prev) => ({ ...prev, isPlaying: false }));
          });
      }
    } else {
      // 3. Fallback: Procedural Web Audio Synth for songs with no direct preview
      audioRef.current.pause();
      audioRef.current.src = "";

      // Setup simulated progress updates so the scrubber increments realistically
      let virtualDurationSec = 180; // 3 minutes mock length
      let virtualCurrentSec = 0;

      setPlayerState((prev) => ({
        ...prev,
        activeTrack: track,
        currentTime: 0,
        progress: 0,
        duration: virtualDurationSec,
        playbackRate: 1.0,
        isSyncing: true,
      }));

      if (shouldPlayNow) {
        synthRef.current.stop();
        synthRef.current.start(targetSpm);
        setPlayerState((prev) => ({ ...prev, isPlaying: true }));

        fakeProgressTimer.current = setInterval(() => {
          virtualCurrentSec += 1;
          if (virtualCurrentSec >= virtualDurationSec) {
            handleNextTrack();
          } else {
            setPlayerState((prev) => ({
              ...prev,
              currentTime: virtualCurrentSec,
              progress: virtualCurrentSec / virtualDurationSec,
            }));
          }
        }, 1000);
      } else {
        synthRef.current.stop();
        setPlayerState((prev) => ({ ...prev, isPlaying: false }));
      }
    }
  };

  // Play/Pause Action
  const handlePlayPause = async () => {
    if (!audioRef.current || !synthRef.current || !playerState.activeTrack) return;

    if (playerState.isPlaying) {
      // Pause
      setPlayerState((prev) => ({ ...prev, isPlaying: false }));
      
      if (spotifyDeviceId && !playerState.activeTrack.id.startsWith("local-")) {
        await fetch("/api/spotify/pause", {
          method: "PUT",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify({ device_id: spotifyDeviceId })
        }).catch(err => console.error("Failed to pause SDK", err));
      } else {
        audioRef.current.pause();
        synthRef.current.stop();
        if (fakeProgressTimer.current) {
          clearInterval(fakeProgressTimer.current);
          fakeProgressTimer.current = null;
        }
      }
    } else {
      // Play
      loadAndPlayTrack(playerState.activeTrack, true);
    }
  };

  // Volume Action
  const handleVolumeChange = (vol: number) => {
    if (audioRef.current) {
      audioRef.current.volume = vol;
    }
    setPlayerState((prev) => ({ ...prev, volume: vol }));
  };

  // Seek Progress Action
  // Poll Spotify SDK for current playback position
  useEffect(() => {
    if (!spotifyPlayer || !playerState.isPlaying || !spotifyDeviceId || playerState.activeTrack?.id.startsWith("local-")) {
      return;
    }
    let hasStartedPlaying = false;
    
    const interval = setInterval(() => {
      spotifyPlayer.getCurrentState().then((state: any) => {
        if (!state) return;
        
        if (!state.paused && state.position > 0) {
          hasStartedPlaying = true;
        }
        
        if (hasStartedPlaying && state.paused && state.position === 0) {
          console.log("Spotify SDK track ended (via polling)");
          hasStartedPlaying = false; // Prevent double trigger
          if (nextTrackRef.current) nextTrackRef.current();
          return;
        }
        
        if (state.paused) return;
        
        const currentMs = state.position;
        const durMs = state.duration;
        setPlayerState(prev => {
          const newCurrentTime = currentMs / 1000;
          return {
            ...prev,
            currentTime: newCurrentTime,
            duration: durMs / 1000,
            progress: durMs > 0 ? currentMs / durMs : 0
          };
        });
      });
    }, 1000);

    return () => clearInterval(interval);
  }, [spotifyPlayer, playerState.isPlaying, spotifyDeviceId, playerState.activeTrack?.id]);

  const handleSeek = (percent: number) => {
    if (!playerState.activeTrack) return;

    if (spotifyDeviceId && !playerState.activeTrack.id.startsWith("local-") && spotifyPlayer) {
      const totalDurMs = playerState.activeTrack.durationMs || playerState.duration * 1000;
      const targetMs = totalDurMs * percent;
      
      spotifyPlayer.seek(targetMs).then(() => {
         setPlayerState(prev => ({
           ...prev,
           currentTime: targetMs / 1000,
           progress: percent
         }));
      }).catch((err: any) => console.error("Spotify SDK seek failed", err));
      return;
    }

    if (playerState.activeTrack.previewUrl && audioRef.current) {
      const isFiniteDur = isFinite(audioRef.current.duration);
      const totalDur = isFiniteDur ? audioRef.current.duration : 0;
      audioRef.current.currentTime = totalDur * percent;
      setPlayerState((prev) => ({
        ...prev,
        currentTime: totalDur * percent,
        progress: percent,
      }));
    } else {
      // For synthetic tracks, just reset simulated counter points
      const mockDur = playerState.duration || 180;
      setPlayerState((prev) => ({
        ...prev,
        currentTime: mockDur * percent,
        progress: percent,
      }));
    }
  };

  // Skip Playlist Tracks
  const handleNextTrack = () => {
    if (currentPlaylistTracks.length === 0) return;

    if (autoSync) {
      // Auto DJ Mode: find track closest to targetSpm that hasn't been played
      let unplayedTracks = currentPlaylistTracks.filter(t => !playerState.playedTrackIds.includes(t.id));
      
      // If all tracks have been played, reset the history (except current track)
      if (unplayedTracks.length === 0) {
        setPlayerState(prev => ({ ...prev, playedTrackIds: playerState.activeTrack ? [playerState.activeTrack.id] : [] }));
        unplayedTracks = currentPlaylistTracks.filter(t => t.id !== playerState.activeTrack?.id);
      }
      
      if (unplayedTracks.length === 0) return; // Only 1 track in playlist

      let bestTrack = unplayedTracks[0];
      let minDiff = Infinity;
      
      unplayedTracks.forEach(t => {
        const diff = Math.abs(t.bpm - targetSpm);
        if (diff < minDiff) {
          minDiff = diff;
          bestTrack = t;
        }
      });
      loadAndPlayTrack(bestTrack, playerState.isPlaying);
      return;
    }

    // Normal sequential next
    const activeId = playerState.activeTrack?.id;
    const currentIndex = currentPlaylistTracks.findIndex((t) => t.id === activeId);
    let nextIndex = 0;
    if (currentIndex !== -1 && currentIndex < currentPlaylistTracks.length - 1) {
      nextIndex = currentIndex + 1;
    }
    loadAndPlayTrack(currentPlaylistTracks[nextIndex], playerState.isPlaying);
  };

  // Keep nextTrackRef up to date with the latest closure
  useEffect(() => {
    nextTrackRef.current = handleNextTrack;
  });

  const handlePrevTrack = () => {
    if (currentPlaylistTracks.length === 0) return;
    const activeId = playerState.activeTrack?.id;
    const currentIndex = currentPlaylistTracks.findIndex((t) => t.id === activeId);
    let prevIndex = currentPlaylistTracks.length - 1;
    if (currentIndex > 0) {
      prevIndex = currentIndex - 1;
    }
    loadAndPlayTrack(currentPlaylistTracks[prevIndex], playerState.isPlaying);
  };

  // Live BPM Sync effect loop (Auto DJ Mode triggers on track end)
  useEffect(() => {
    if (!playerState.activeTrack) return;

    if (autoSync) {
      setPlayerState((prev) => ({
        ...prev,
        playbackRate: 1.0,
        isSyncing: true,
      }));
    } else {
      setPlayerState((prev) => ({
        ...prev,
        playbackRate: 1.0,
        isSyncing: false,
      }));
    }

    if (playerState.activeTrack.previewUrl && audioRef.current) {
      audioRef.current.playbackRate = 1.0;
    }

    // Update real-time synth tempo if running
    if (!playerState.activeTrack.previewUrl && synthRef.current && playerState.isPlaying) {
      synthRef.current.setSpm(targetSpm);
    }
  }, [targetSpm, playerState.activeTrack?.id, autoSync]);

  // Tap-to-SPM pace calculator
  const handleTapPace = () => {
    const now = Date.now();
    const newTaps = [...tapTimes, now];

    // Reset buffer if last tap was more than 3 seconds ago
    if (tapTimes.length > 0 && now - tapTimes[tapTimes.length - 1] > 3000) {
      setTapTimes([now]);
      return;
    }

    // Keep only last 6 taps for moving average window
    if (newTaps.length > 6) {
      newTaps.shift();
    }

    setTapTimes(newTaps);

    if (newTaps.length >= 2) {
      const deltas = [];
      for (let i = 1; i < newTaps.length; i++) {
        deltas.push(newTaps[i] - newTaps[i - 1]);
      }
      const avgDelta = deltas.reduce((s, v) => s + v, 0) / deltas.length;
      const bpmResult = Math.round(60000 / avgDelta);

      if (bpmResult >= 60 && bpmResult <= 180) {
        setTargetSpm(bpmResult);
      }
    }
  };

  // GPS Speed mapping trigger
  useEffect(() => {
    if (isGpsActive) {
      if (!navigator.geolocation) {
        alert("位置情報がブラウザでサポートされていません。");
        setIsGpsActive(false);
        return;
      }

      gpsWatchId.current = navigator.geolocation.watchPosition(
        (pos) => {
          const mps = pos.coords.speed; // meters per second
          if (mps !== null && mps >= 0.15) {
            const kmh = mps * 3.6;
            // Map GPS km/h speeds elegantly to physical cadences
            // 2 km/h -> 80 SPM, 10 km/h -> 160 SPM
            const dynamicSpm = Math.max(60, Math.min(180, Math.round(kmh * 10 + 60)));
            setTargetSpm(dynamicSpm);
          }
        },
        (err) => {
          console.warn("GPS Location signal too weak or permission denied", err);
        },
        { enableHighAccuracy: true, timeout: 6000, maximumAge: 0 }
      );
    } else {
      if (gpsWatchId.current !== null) {
        navigator.geolocation.clearWatch(gpsWatchId.current);
        gpsWatchId.current = null;
      }
    }

    return () => {
      if (gpsWatchId.current !== null) {
        navigator.geolocation.clearWatch(gpsWatchId.current);
      }
    };
  }, [isGpsActive]);

  // Accelerometer DeviceMotion listener trigger
  useEffect(() => {
    let lastStepTime = 0;
    let vectorHistory: number[] = [];
    const MAX_HISTORY = 12;
    const PEAK_THRESHOLD = 11.8; // m/s^2

    const handleDeviceAcceleration = (ev: DeviceMotionEvent) => {
      const acc = ev.accelerationIncludingGravity || ev.acceleration;
      if (!acc) return;

      const x = acc.x || 0;
      const y = acc.y || 0;
      const z = acc.z || 0;
      const magnitude = Math.sqrt(x * x + y * y + z * z);

      vectorHistory.push(magnitude);
      if (vectorHistory.length > MAX_HISTORY) {
        vectorHistory.shift();
      }

      const meanAcc = vectorHistory.reduce((a, b) => a + b, 0) / vectorHistory.length;
      const now = Date.now();

      // Peak-detection logic for counting footsteps
      if (magnitude > PEAK_THRESHOLD && magnitude > meanAcc * 1.2 && now - lastStepTime > 280) {
        if (lastStepTime > 0) {
          const deltaMs = now - lastStepTime;
          const detectedSpm = Math.round(60000 / deltaMs);

          if (detectedSpm >= 55 && detectedSpm <= 190) {
            setTargetSpm((prev) => {
              // Smooth step transitions using low-pass noise filter
              return Math.round(prev * 0.72 + detectedSpm * 0.28);
            });
          }
        }
        lastStepTime = now;

        // Vibrate physically to signify impact
        if (navigator.vibrate) {
          navigator.vibrate(10);
        }
      }
    };

    if (isMotionActive) {
      window.addEventListener("devicemotion", handleDeviceAcceleration);
    } else {
      window.removeEventListener("devicemotion", handleDeviceAcceleration);
    }

    return () => {
      window.removeEventListener("devicemotion", handleDeviceAcceleration);
    };
  }, [isMotionActive]);

  // simulated drift effect loop
  useEffect(() => {
    let intervalId: any = null;
    if (isSimulatedDriftActive) {
      intervalId = setInterval(() => {
        setTargetSpm((prev) => {
          const variance = Math.floor(Math.random() * 5) - 2; // -2 to +2 drift range
          const result = prev + variance;
          return Math.max(70, Math.min(170, result));
        });
      }, 5000);
    } else {
      if (intervalId) clearInterval(intervalId);
    }
    return () => {
      if (intervalId) clearInterval(intervalId);
    };
  }, [isSimulatedDriftActive]);

  // Determine standard gait preset name based on target SPM
  const getActiveGait = (spmValue: number): GaitType => {
    if (spmValue < 95) return "stroll";
    if (spmValue < 115) return "brisk";
    if (spmValue < 135) return "power";
    if (spmValue < 155) return "jog";
    return "run";
  };

  const currentGait = getActiveGait(targetSpm);

  return (
    <div className="min-h-screen bg-slate-950 text-slate-100 flex flex-col antialiased font-sans" id="app-root-container">
      
      {/* Header Banner */}
      <header className="border-b border-slate-900 bg-slate-950/80 backdrop-blur-md sticky top-0 z-50 px-6 py-4 flex items-center justify-between shadow-sm">
        <div className="flex items-center gap-3">
          <div className="h-10 w-10 rounded-xl bg-gradient-to-tr from-emerald-500 to-cyan-500 flex items-center justify-center shadow-lg shadow-emerald-500/10">
            <Flame className="w-5 h-5 text-slate-950 stroke-[2.5]" />
          </div>
          <div>
            <h1 className="font-black tracking-tight text-slate-100 text-lg flex items-center gap-2">
              Walk Tempo <span className="text-emerald-400">Music Sync</span>
            </h1>
            <p className="text-[10px] text-slate-500 font-mono uppercase tracking-wider">
              Autonomous Cadence Audio Shifter
            </p>
          </div>
        </div>

        {/* Realtime cadence health badge in header */}
        <div className="flex items-center gap-4">
          <div className="text-right hidden sm:block">
            <span className="text-[10px] text-slate-500 block font-mono">CADENCE STATE</span>
            <span className="text-xs font-bold text-slate-300 capitalize flex items-center gap-1 justify-end">
              <span className="h-2 w-2 rounded-full bg-emerald-500 inline-block animate-ping"></span>
              {currentGait === "stroll" && "🚶 お散歩ペース"}
              {currentGait === "brisk" && "👟 競歩ペース"}
              {currentGait === "power" && "⚡ パワーウォーク"}
              {currentGait === "jog" && "🏃 ジョギング"}
              {currentGait === "run" && "🔥 全力スプリント"}
            </span>
          </div>
          <div className="bg-slate-900 px-3.5 py-1.5 rounded-xl border border-slate-800 flex items-center gap-1.5 shadow-inner">
            <Heart className="w-4 h-4 text-emerald-400 fill-current animate-pulse" />
            <span className="text-sm font-black font-mono text-emerald-400">{targetSpm} <span className="text-[10px] font-medium text-slate-500">SPM</span></span>
          </div>
        </div>
      </header>

      {/* Main Grid Workspace */}
      <main className="flex-1 max-w-7xl w-full mx-auto p-4 md:p-6 grid grid-cols-1 lg:grid-cols-12 gap-6 items-start">
        
        {/* LEFT COLUMN: Cadence Input & Physical Tracking Station */}
        <section className="col-span-1 lg:col-span-5 space-y-6">
          
          {/* Cadence Velocity State Board */}
          <div className="w-full bg-slate-900 border border-slate-800/80 rounded-2xl p-6 shadow-xl relative overflow-hidden" id="pace-board">
            <div className="absolute top-0 left-0 w-24 h-24 bg-emerald-500/5 blur-[50px] rounded-full pointer-events-none" />
            
            <h3 className="font-bold text-sm text-slate-200 mb-4 flex items-center gap-1.5">
              <Sliders className="w-4 h-4 text-emerald-400" />
              歩行テンポ調整ステーション
            </h3>

            {/* Bouncing Shoe Animator Panel */}
            <div className="bg-slate-950/80 rounded-2xl border border-slate-800/50 p-4 flex items-center justify-center relative mb-5 shadow-inner">
              <DynamicShoe spm={targetSpm} isMoving={playerState.isPlaying} />
              
              <div className="absolute bottom-3 left-4 flex items-center gap-1.5">
                <span className={`h-2 w-2 rounded-full ${playerState.isPlaying ? 'bg-emerald-400 animate-pulse' : 'bg-slate-700'}`}></span>
                <span className="text-[9px] text-slate-500 uppercase tracking-widest font-mono">
                  {playerState.isPlaying ? "STEPS DETECTED" : "ENGINE IDLE"}
                </span>
              </div>
            </div>

            {/* Tap-to-SPM rhythm trigger. Big physical target! */}
            <div className="space-y-4">
              <button
                onClick={handleTapPace}
                className="w-full bg-slate-950 hover:bg-slate-850 active:bg-slate-900 border-2 border-slate-800 hover:border-emerald-500/40 text-slate-200 px-5 py-4 rounded-xl flex items-center justify-between text-left transition-all transform active:scale-99 cursor-pointer group shadow-inner font-sans"
              >
                <div className="flex items-center gap-3">
                  <div className="p-2.5 rounded-lg bg-emerald-500/10 text-emerald-400 group-hover:bg-emerald-500/20 transition-all">
                    <Footprints className="w-5 h-5 absolute opacity-0 scale-50 group-active:opacity-100 group-active:scale-110 transition-all duration-100" />
                    <Activity className="w-5 h-5 group-active:opacity-0 group-active:scale-50 transition-all duration-100" />
                  </div>
                  <div>
                    <h4 className="font-bold text-xs text-slate-200">タップして歩数を入力 (TAP TO PACE)</h4>
                    <p className="text-[10px] text-slate-400 mt-0.5">足が地面に付いた瞬間に連打してSPMを瞬時に算出</p>
                  </div>
                </div>
                <div className="h-6 px-2 rounded bg-emerald-500/10 border border-emerald-500/20 text-[10px] font-mono text-emerald-300 flex items-center justify-center font-bold">
                  {tapTimes.length > 0 ? `${tapTimes.length}回タップ` : "TAP"}
                </div>
              </button>

              <div className="space-y-2">
                <div className="flex justify-between items-center text-xs">
                  <span className="text-slate-400">マニュアル調整 (SPM):</span>
                  <span className="text-emerald-400 font-mono font-bold text-sm">{targetSpm} Steps/min</span>
                </div>
                <input
                  type="range"
                  min="60"
                  max="180"
                  step="1"
                  value={targetSpm}
                  onChange={(e) => {
                    setTargetSpm(parseInt(e.target.value));
                    setTapTimes([]); // reset manual tap count back online
                  }}
                  className="w-full h-1.5 bg-slate-950 rounded-lg appearance-none cursor-pointer accent-emerald-500 hover:accent-emerald-400 shadow-inner"
                />
              </div>

              {/* Preconfigured Athletic Cadence presets */}
              <div className="grid grid-cols-5 gap-1.5 pt-2">
                {PACE_PRESETS.map((preset) => {
                  const isActive = currentGait === preset.type;
                  return (
                    <button
                      key={preset.type}
                      onClick={() => {
                        setTargetSpm(preset.spm);
                        setTapTimes([]);
                      }}
                      className={`py-2 px-1 rounded-lg border text-center transition-all cursor-pointer flex flex-col items-center gap-1 ${
                        isActive
                          ? "bg-emerald-500/25 border-emerald-500/50 text-emerald-300 font-bold shadow-md"
                          : "bg-slate-950/80 border-slate-800 text-slate-400 hover:text-slate-200 hover:border-slate-700"
                      }`}
                      title={preset.label}
                    >
                      <span className="text-base">{preset.icon}</span>
                      <span className="text-[9px] font-mono whitespace-nowrap block truncate w-full">{preset.spm}</span>
                    </button>
                  );
                })}
              </div>
            </div>
          </div>

          {/* Physical Sensors Dashboard Controls (GPS/Motion) */}
          <div className="w-full bg-slate-900 border border-slate-800/80 rounded-2xl p-6 shadow-xl space-y-4" id="sensors-board">
            <h3 className="font-bold text-sm text-slate-200 flex items-center gap-1.5">
              <Smartphone className="w-4 h-4 text-emerald-400 animate-pulse" />
              生体モバイルセンサー連動（スマホ/外出時）
            </h3>

            <div className="space-y-2.5">
              {/* iPhone / Android Motion Step counting toggle */}
              <button
                onClick={() => {
                  setIsMotionActive(!isMotionActive);
                  setIsGpsActive(false); // mutually exclusive
                  setIsSimulatedDriftActive(false);
                }}
                className={`w-full p-3.5 rounded-xl border flex items-center justify-between cursor-pointer transition-all ${
                  isMotionActive
                    ? "bg-emerald-500/10 border-emerald-500/40 text-emerald-300"
                    : "bg-slate-950/75 border-slate-800/80 text-slate-400 hover:text-slate-200"
                }`}
              >
                <div className="flex items-center gap-2.5 text-left">
                  <Smartphone className={`w-4 h-4 ${isMotionActive ? "text-emerald-400 animate-bounce" : ""}`} />
                  <div>
                    <h4 className="font-semibold text-xs text-slate-200">実機ジャイロ ➔ 歩数カウント同期</h4>
                    <p className="text-[10px] text-slate-400 mt-0.5">スマホの上下動をキャッチして足取りと同調</p>
                  </div>
                </div>
                <div className={`h-5 w-10 rounded-full flex items-center px-0.5 transition-colors ${isMotionActive ? 'bg-emerald-500 justify-end' : 'bg-slate-800 justify-start'}`}>
                  <span className="h-4 w-4 bg-white rounded-full shadow" />
                </div>
              </button>

              {/* GPS Geolocation Speed Tracker */}
              <button
                onClick={() => {
                  setIsGpsActive(!isGpsActive);
                  setIsMotionActive(false); // mutually exclusive
                  setIsSimulatedDriftActive(false);
                }}
                className={`w-full p-3.5 rounded-xl border flex items-center justify-between cursor-pointer transition-all ${
                  isGpsActive
                    ? "bg-emerald-500/10 border-emerald-500/40 text-emerald-300"
                    : "bg-slate-950/75 border-slate-800/80 text-slate-400 hover:text-slate-200"
                }`}
              >
                <div className="flex items-center gap-2.5 text-left">
                  <Map className={`w-4 h-4 ${isGpsActive ? "text-emerald-400 animate-pulse" : ""}`} />
                  <div>
                    <h4 className="font-semibold text-xs text-slate-200">GPS移動速度 ➔ 自動CADENCE連動</h4>
                    <p className="text-[10px] text-slate-400 mt-0.5">走行速度(km/h)から走歩行比をマッピング</p>
                  </div>
                </div>
                <div className={`h-5 w-10 rounded-full flex items-center px-0.5 transition-colors ${isGpsActive ? 'bg-emerald-500 justify-end' : 'bg-slate-800 justify-start'}`}>
                  <span className="h-4 w-4 bg-white rounded-full shadow" />
                </div>
              </button>

              {/* simulated drifting simulator */}
              <button
                onClick={() => {
                  setIsSimulatedDriftActive(!isSimulatedDriftActive);
                  setIsMotionActive(false); // mutually exclusive
                  setIsGpsActive(false);
                }}
                className={`w-full p-3.5 rounded-xl border flex items-center justify-between cursor-pointer transition-all ${
                  isSimulatedDriftActive
                    ? "bg-emerald-500/10 border-emerald-500/40 text-emerald-300"
                    : "bg-slate-950/75 border-slate-800/80 text-slate-400 hover:text-slate-200"
                }`}
              >
                <div className="flex items-center gap-2.5 text-left">
                  <Milestone className={`w-4 h-4 ${isSimulatedDriftActive ? "text-emerald-400 animate-spin" : ""}`} />
                  <div>
                    <h4 className="font-semibold text-xs text-slate-200">バーチャル走・テンポ変動シミュレーター</h4>
                    <p className="text-[10px] text-slate-400 mt-0.5">不整地でのペースの揺らぎ（ドリフト）を模擬体験</p>
                  </div>
                </div>
                <div className={`h-5 w-10 rounded-full flex items-center px-0.5 transition-colors ${isSimulatedDriftActive ? 'bg-emerald-500 justify-end' : 'bg-slate-800 justify-start'}`}>
                  <span className="h-4 w-4 bg-white rounded-full shadow" />
                </div>
              </button>
            </div>
          </div>
        </section>

        {/* RIGHT COLUMN: Active Music Player & Search Navigation */}
        <section className="col-span-1 lg:col-span-7 space-y-6">
          
          {/* Active Audio Player Hub */}
          <PlayerControls
            playerState={playerState}
            onPlayPause={handlePlayPause}
            onNext={handleNextTrack}
            onPrev={handlePrevTrack}
            onSeek={handleSeek}
            onVolumeChange={handleVolumeChange}
            targetSpm={targetSpm}
            autoSync={autoSync}
            onToggleAutoSync={() => setAutoSync(!autoSync)}
          />

          {/* List Finder tracks container */}
          <TrackFinder
            currentTrack={playerState.activeTrack}
            targetSpm={targetSpm}
            onSelectTrack={(track, pool) => {
              if (pool && pool.length > 0) {
                setCurrentPlaylistTracks(pool);
              }
              loadAndPlayTrack(track, true);
            }}
            spotifyConfigured={spotifyConfigured}
            isPlaying={playerState.isPlaying}
          />

          {/* Spotify API credentials tutorial guide board */}
          <SpotifySetupGuide isConfigured={spotifyConfigured} />
        </section>

      </main>

      {/* Footer system details */}
      <footer className="border-t border-slate-900 bg-slate-950 py-6 px-6 text-center text-xs text-slate-600 space-y-2 mt-auto">
        <p className="flex items-center justify-center gap-1 font-mono">
          <span>Walk Tempo Music Player</span> • <span>VER 3.1</span> • <span>SERVER PRESETS AVAILABLE</span>
        </p>
        <p className="max-w-[500px] mx-auto text-[10px] leading-relaxed text-slate-700">
          ※ HTML5 Audioのピッチ保持型のテンポコントロール技術を使用しています。Spotify APIが設定されていない場合は、ローカル高音質音源によりピッチ追従機能の検証が可能です。
        </p>
      </footer>
    </div>
  );
}
