import { useState, useEffect, useRef } from "react";
import { 
  Flame, Heart, Smartphone, HelpCircle, 
  Map, Milestone, RefreshCw, Zap, Sliders, 
  Check, Settings, Activity, Footprints, Info, Navigation
} from "lucide-react";
import { motion, AnimatePresence } from "motion/react";
import DynamicShoe from "./components/DynamicShoe";
import SpotifySetupGuide from "./components/SpotifySetupGuide";
import PlayerControls from "./components/PlayerControls";
import TrackFinder from "./components/TrackFinder";
import GoalNavigationMode from "./components/GoalNavigationMode";
import { Track, PlayerState, GaitType, PacePreset } from "./types";
import { setCachedBpm } from "./utils/bpmCache";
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
  const [appMode, setAppMode] = useState<'normal' | 'navigation'>('normal');

  // Sensor states
  const [isMotionActive, setIsMotionActive] = useState<boolean>(true);
  const [isGpsActive, setIsGpsActive] = useState<boolean>(false);
  const [isSimulatedDriftActive, setIsSimulatedDriftActive] = useState<boolean>(false);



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
  const pendingPlaylistTracks = useRef<Track[] | null>(null);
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
          const isMobile = /iPhone|iPad|iPod|Android/i.test(navigator.userAgent);
          if (isMobile) {
            console.log("Mobile browser detected: Disabled Spotify Web Playback SDK to prevent immediate track skipping.");
            return;
          }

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
            // We rely on the polling interval below to detect track end safely,
            // as this event fires prematurely when loading new single tracks.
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

  const findBestTrackForSpm = (tracks: Track[], spm: number, excludeIds: string[] = []): Track => {
    if (!tracks || tracks.length === 0) return CURATED_TRACKS[0];
    let pool = tracks.filter(t => !excludeIds.includes(t.id));
    if (pool.length === 0) {
      pool = tracks.filter(t => t.id !== playerState.activeTrack?.id);
    }
    if (pool.length === 0) {
      pool = tracks;
    }
    let best = pool[0];
    let minDiff = Infinity;
    pool.forEach(t => {
      const diff = Math.abs((t.bpm || 120) - spm);
      if (diff < minDiff) {
        minDiff = diff;
        best = t;
      }
    });
    return best;
  };

  // Update track playback details when player selection modifications occur
  const loadAndPlayTrack = async (track: Track, shouldPlayNow = playerState.isPlaying) => {
    if (!audioRef.current || !synthRef.current) return;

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

    audioRef.current.pause();
    synthRef.current.stop();

    if (track.previewUrl) {
      audioRef.current.src = track.previewUrl;
      audioRef.current.load();
      audioRef.current.playbackRate = 1.0;
    } else {
      audioRef.current.src = "";
      let virtualDurationSec = 180;
      setPlayerState((prev) => ({
        ...prev,
        duration: virtualDurationSec,
      }));
    }

    // FIRE PLAY IMMEDIATELY to satisfy iOS gesture requirement
    let audioPlayPromise: Promise<void> | null = null;
    if (shouldPlayNow && track.previewUrl) {
       audioPlayPromise = audioRef.current.play().catch(e => {
         console.error("Audio playback interrupted", e);
         setPlayerState((prev) => ({ ...prev, isPlaying: false }));
       });
       setPlayerState((prev) => ({ ...prev, isPlaying: true }));
    }

    const isSpotifyTrack = !track.id.startsWith("local-") && !track.id.startsWith("sandbox-") && !track.id.startsWith("demo-");
    if (spotifyConfigured && isSpotifyTrack) {
      if (shouldPlayNow) {
        try {
          const bodyPayload = spotifyDeviceId 
            ? { device_id: spotifyDeviceId, uris: [`spotify:track:${track.id}`] }
            : { uris: [`spotify:track:${track.id}`] };

          const res = await fetch("/api/spotify/play", {
            method: "PUT",
            headers: { "Content-Type": "application/json" },
            body: JSON.stringify(bodyPayload)
          });
          
          if (res.ok) {
            // Spotify successfully took over, pause the HTML5 preview
            if (audioPlayPromise) {
               audioPlayPromise.then(() => audioRef.current?.pause()).catch(() => {});
            } else {
               audioRef.current.pause();
            }
            return;
          } else {
            console.warn("Spotify playback API error, falling back to preview...", await res.text());
          }
        } catch (err) {
          console.error("Spotify playback API failed, falling back...", err);
        }
      } else {
        return; 
      }
    }

    if (shouldPlayNow) {
      if (!track.previewUrl) {
        synthRef.current.start(targetSpm);
        setPlayerState((prev) => ({ ...prev, isPlaying: true }));
        let virtualCurrentSec = 0;
        fakeProgressTimer.current = setInterval(() => {
          virtualCurrentSec += 1;
          if (virtualCurrentSec >= 180) {
            handleNextTrack();
          } else {
            setPlayerState((prev) => ({
              ...prev,
              currentTime: virtualCurrentSec,
              progress: virtualCurrentSec / 180,
            }));
          }
        }, 1000);
      }
    } else {
      setPlayerState((prev) => ({ ...prev, isPlaying: false }));
    }
  };

  // Play/Pause Action
  const handlePlayPause = async () => {
    if (!audioRef.current || !synthRef.current) return;

    if (!playerState.isPlaying) {
      const isInitialOrPending = playerState.currentTime === 0 || !audioRef.current.src || audioRef.current.src.endsWith(window.location.host + '/') || pendingPlaylistTracks.current;
      if (isInitialOrPending) {
        const pool = (pendingPlaylistTracks.current && pendingPlaylistTracks.current.length > 0)
          ? pendingPlaylistTracks.current
          : (currentPlaylistTracks.length > 0 ? currentPlaylistTracks : CURATED_TRACKS);
        pendingPlaylistTracks.current = null;
        setCurrentPlaylistTracks(pool);

        let targetTrack = playerState.activeTrack;
        if (autoSync || !targetTrack) {
          targetTrack = findBestTrackForSpm(pool, targetSpm, []);
        }
        loadAndPlayTrack(targetTrack, true);
        return;
      }
    }

    if (!playerState.activeTrack) return;

    const isSpotifyTrack = !playerState.activeTrack.id.startsWith("local-") && !playerState.activeTrack.id.startsWith("sandbox-") && !playerState.activeTrack.id.startsWith("demo-");

    if (playerState.isPlaying) {
      // Pause
      setPlayerState((prev) => ({ ...prev, isPlaying: false }));
      
      if (spotifyConfigured && isSpotifyTrack) {
        const bodyPayload = spotifyDeviceId ? { device_id: spotifyDeviceId } : {};
        const res = await fetch("/api/spotify/pause", {
          method: "PUT",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify(bodyPayload)
        });
        if (res.ok) return;
      }
      
      audioRef.current.pause();
      synthRef.current.stop();
      if (fakeProgressTimer.current) {
        clearInterval(fakeProgressTimer.current);
        fakeProgressTimer.current = null;
      }
    } else {
      // Play (Resume)
      setPlayerState((prev) => ({ ...prev, isPlaying: true }));
      
      let audioPlayPromise: Promise<void> | null = null;
      if (audioRef.current.src && !audioRef.current.src.endsWith(window.location.host + '/')) {
        audioPlayPromise = audioRef.current.play().catch(e => console.error(e));
      }

      if (spotifyConfigured && isSpotifyTrack) {
        if (spotifyPlayer && playerState.currentTime > 0) {
          spotifyPlayer.resume().then(() => {
             if (audioPlayPromise) audioPlayPromise.then(() => audioRef.current?.pause()).catch(() => {});
          }).catch((err) => console.error("Failed to resume SDK", err));
          return;
        } else {
          const bodyPayload: any = spotifyDeviceId ? { device_id: spotifyDeviceId } : {};
          bodyPayload.uris = [`spotify:track:${playerState.activeTrack.id}`];
          if (playerState.currentTime > 0) {
            bodyPayload.position_ms = Math.floor(playerState.currentTime * 1000);
          }
          const res = await fetch("/api/spotify/play", {
            method: "PUT",
            headers: { "Content-Type": "application/json" },
            body: JSON.stringify(bodyPayload)
          });
          if (res.ok) {
             if (audioPlayPromise) {
               audioPlayPromise.then(() => audioRef.current?.pause()).catch(() => {});
             } else {
               audioRef.current.pause();
             }
             return;
          }
        }
      }
      
      if (playerState.activeTrack.id === "local-metronome") {
         synthRef.current.start(targetSpm);
      } else {
         synthRef.current.stop();
      }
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

  // REST API Polling for Mobile (where SDK is disabled)
  useEffect(() => {
    const isMobile = /iPhone|iPad|iPod|Android/i.test(navigator.userAgent);
    if (!isMobile || !spotifyConfigured || !playerState.isPlaying) return;
    
    // Only poll if it's a Spotify track
    const isSpotifyTrack = playerState.activeTrack && !playerState.activeTrack.id.startsWith("local-") && !playerState.activeTrack.id.startsWith("sandbox-") && !playerState.activeTrack.id.startsWith("demo-");
    if (!isSpotifyTrack) return;

    let hasStartedPlaying = false;
    let lastProgressMs = 0;

    const interval = setInterval(async () => {
      try {
        const res = await fetch("/api/spotify/currently-playing");
        if (!res.ok) return;
        const data = await res.json();
        
        if (data && data.item) {
           const currentMs = data.progress_ms || 0;
           const durationMs = data.item.duration_ms || 1;
           const isPlayingOnSpotify = data.is_playing;
           
           if (isPlayingOnSpotify && currentMs > 0) {
             hasStartedPlaying = true;
           }
           
           if (hasStartedPlaying && !isPlayingOnSpotify) {
              if (durationMs - currentMs < 4000 || (lastProgressMs > 0 && durationMs - lastProgressMs < 4000)) {
                 hasStartedPlaying = false;
                 if (nextTrackRef.current) nextTrackRef.current();
              } else {
                 hasStartedPlaying = false;
                 setPlayerState(prev => ({ ...prev, isPlaying: false }));
              }
           }

           lastProgressMs = currentMs;
           
           setPlayerState(prev => ({
             ...prev,
             currentTime: currentMs / 1000,
             progress: currentMs / durationMs,
             isPlaying: prev.isPlaying 
           }));
        } else if (data && data.is_playing === false) {
           if (hasStartedPlaying) {
             hasStartedPlaying = false;
             setPlayerState(prev => {
                if (lastProgressMs > 0 && prev.duration > 0 && prev.duration * 1000 - lastProgressMs < 4000) {
                   if (nextTrackRef.current) nextTrackRef.current();
                   return prev;
                }
                return { ...prev, isPlaying: false };
             });
           }
        }
      } catch (e) {
        console.error("Mobile polling error", e);
      }
    }, 2000);

    return () => clearInterval(interval);
  }, [playerState.isPlaying, playerState.activeTrack?.id, spotifyConfigured]);

  // Background BPM Analyzer
  useEffect(() => {
    let active = true;

    const analyzeBpms = async () => {
      // Find the FIRST track that needs analysis
      const trackToAnalyze = currentPlaylistTracks.find(t => t.isDummyBpm && t.previewUrl);
      if (!trackToAnalyze) return;

      try {
        const { detectBpm } = await import('./utils/BpmAnalyzer');
        console.log(`Analyzing BPM for: ${trackToAnalyze.name}`);
        const analyzedBpm = await detectBpm(trackToAnalyze.previewUrl!);
        
        if (!active) return;
        
        const finalBpm = analyzedBpm || trackToAnalyze.bpm;
          setCachedBpm(trackToAnalyze.id, finalBpm);
        
        setCurrentPlaylistTracks(prev => prev.map(t => {
          if (t.id === trackToAnalyze.id) {
            return { ...t, bpm: finalBpm, isDummyBpm: false };
          }
          return t;
        }));
        
        setPlayerState(prev => {
          if (prev.activeTrack?.id === trackToAnalyze.id) {
            return { ...prev, activeTrack: { ...prev.activeTrack, bpm: finalBpm, isDummyBpm: false } as any };
          }
          return prev;
        });
      } catch (err) {
        console.error("Failed to analyze track:", trackToAnalyze.name, err);
        if (!active) return;
        setCurrentPlaylistTracks(prev => prev.map(t => t.id === trackToAnalyze.id ? { ...t, isDummyBpm: false } : t));
      }
    };

    // Small delay so it doesn't run immediately on render
    const timer = setTimeout(analyzeBpms, 500);

    return () => {
      active = false;
      clearTimeout(timer);
    };
  }, [currentPlaylistTracks]);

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
      const bestTrack = findBestTrackForSpm(currentPlaylistTracks, targetSpm, playerState.playedTrackIds);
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

  // Live BPM Sync effect loop
  useEffect(() => {
    if (!playerState.activeTrack) return;
    
    setPlayerState((prev) => ({
      ...prev,
      playbackRate: 1.0,
      isSyncing: autoSync,
    }));

    if (playerState.activeTrack.previewUrl && audioRef.current) {
      audioRef.current.playbackRate = 1.0;
    }

    // Update real-time synth tempo if running
    if (!playerState.activeTrack.previewUrl && synthRef.current && playerState.isPlaying) {
      synthRef.current.setSpm(targetSpm);
    }
  }, [targetSpm, playerState.activeTrack?.id, autoSync]);

  // When stopped, update the activeTrack preview if targetSpm changes in autoSync mode
  useEffect(() => {
    if (!autoSync || playerState.isPlaying || playerState.currentTime > 0 || currentPlaylistTracks.length === 0) return;
    const best = findBestTrackForSpm(currentPlaylistTracks, targetSpm, []);
    if (best && best.id !== playerState.activeTrack?.id) {
      setPlayerState(prev => ({
        ...prev,
        activeTrack: best,
      }));
    }
  }, [targetSpm, autoSync]);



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

  const handleMotionToggle = async () => {
    if (!isMotionActive) {
      if (typeof (DeviceMotionEvent as any)?.requestPermission === 'function') {
        try {
          const permissionState = await (DeviceMotionEvent as any).requestPermission();
          if (permissionState === 'granted') {
            setIsMotionActive(true);
            setIsGpsActive(false);
            setIsSimulatedDriftActive(false);
          } else {
            alert('加速度センサーへのアクセスが拒否されました。iPhoneの設定からSafariのモーションアクセスを許可してください。');
          }
        } catch (error) {
          console.error(error);
          alert('加速度センサーへのアクセス許可の取得に失敗しました。HTTPS通信（ローカル環境の場合はngrokやlocaltunnel）を利用しているか確認してください。');
        }
      } else {
        // Non-iOS 13+ devices
        setIsMotionActive(true);
        setIsGpsActive(false);
        setIsSimulatedDriftActive(false);
      }
    } else {
      setIsMotionActive(false);
    }
  };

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

      {/* Mode Tab Switcher */}
      <div className="border-b border-slate-900 bg-slate-950/60 backdrop-blur-sm sticky top-[73px] z-40">
        <div className="max-w-7xl mx-auto px-6 flex gap-1 py-2">
          <button
            onClick={() => setAppMode('normal')}
            className={`flex items-center gap-2 px-4 py-2 rounded-lg text-sm font-semibold transition-all ${
              appMode === 'normal'
                ? 'bg-emerald-500/15 text-emerald-300 border border-emerald-500/30'
                : 'text-slate-500 hover:text-slate-300 hover:bg-slate-900'
            }`}
          >
            <Sliders className="w-4 h-4" />
            通常モード
          </button>
          <button
            onClick={() => setAppMode('navigation')}
            className={`flex items-center gap-2 px-4 py-2 rounded-lg text-sm font-semibold transition-all ${
              appMode === 'navigation'
                ? 'bg-blue-500/15 text-blue-300 border border-blue-500/30'
                : 'text-slate-500 hover:text-slate-300 hover:bg-slate-900'
            }`}
          >
            <Navigation className="w-4 h-4" />
            目的地ナビ
          </button>
        </div>
      </div>

      {/* Main Grid Workspace */}
      <main className="flex-1 max-w-7xl w-full mx-auto p-4 md:p-6 grid grid-cols-1 lg:grid-cols-12 gap-6 items-start">
        
        {/* LEFT COLUMN: Cadence Input & Physical Tracking Station */}
        <section className="col-span-1 lg:col-span-5 space-y-6">

          {/* NAVIGATION MODE PANEL */}
          {appMode === 'navigation' && (
            <div className="w-full bg-slate-900 border border-blue-500/20 rounded-2xl p-5 shadow-xl relative overflow-hidden">
              <div className="absolute top-0 left-0 w-32 h-32 bg-blue-500/5 blur-[60px] rounded-full pointer-events-none" />
              <h3 className="font-bold text-sm text-slate-200 mb-4 flex items-center gap-1.5">
                <Navigation className="w-4 h-4 text-blue-400" />
                目的地ナビゲーション
              </h3>
              <GoalNavigationMode
                onSpmChange={(spm) => setTargetSpm(spm)}
                isPlaying={playerState.isPlaying}
                targetSpm={targetSpm}
              />
            </div>
          )}

          {/* NORMAL MODE: Cadence Velocity State Board */}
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
            <div className="space-y-4">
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
                onClick={handleMotionToggle}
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
            onOpenSpotify={() => {
              if (audioRef.current) {
                audioRef.current.pause();
                audioRef.current.src = '';
                audioRef.current.load();
              }
            }}
          />

          {/* List Finder tracks container */}
          <TrackFinder
            currentTrack={playerState.activeTrack}
            targetSpm={targetSpm}
            onPlaylistLoaded={(tracks) => {
              pendingPlaylistTracks.current = tracks;
              if (tracks && tracks.length > 0) {
                setCurrentPlaylistTracks(tracks);
                if (!playerState.isPlaying && autoSync) {
                  const best = findBestTrackForSpm(tracks, targetSpm, []);
                  if (best && best.id !== playerState.activeTrack?.id) {
                    setPlayerState(prev => ({ ...prev, activeTrack: best, currentTime: 0, progress: 0 }));
                  }
                }
              }
            }}
            onSelectTrack={(track, pool, shouldPlay = true) => {
              pendingPlaylistTracks.current = null;
              if (pool && pool.length > 0) {
                setCurrentPlaylistTracks(pool);
              }
              loadAndPlayTrack(track, shouldPlay);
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
