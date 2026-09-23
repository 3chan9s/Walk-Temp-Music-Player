import { useState, useEffect, useRef, useCallback } from "react";
import { MapContainer, TileLayer, Marker, Popup, useMapEvents } from "react-leaflet";
import L from "leaflet";
import { Navigation, Clock, Search, X, MapPin, Footprints, Timer, ChevronRight, AlertTriangle, CheckCircle2, Play, Square } from "lucide-react";
import { motion, AnimatePresence } from "motion/react";
import {
  haversineDistance,
  calcRequiredSpm,
  formatDuration,
  formatDistance,
  searchPlaces,
  Place,
} from "../utils/navigationCalculations";
import { NavigationGoal, NavigationState } from "../types";

// Fix Leaflet default icon paths (broken in Vite/webpack)
delete (L.Icon.Default.prototype as any)._getIconUrl;
L.Icon.Default.mergeOptions({
  iconRetinaUrl: "https://cdnjs.cloudflare.com/ajax/libs/leaflet/1.9.4/images/marker-icon-2x.png",
  iconUrl: "https://cdnjs.cloudflare.com/ajax/libs/leaflet/1.9.4/images/marker-icon.png",
  shadowUrl: "https://cdnjs.cloudflare.com/ajax/libs/leaflet/1.9.4/images/marker-shadow.png",
});

const currentLocationIcon = new L.Icon({
  iconUrl:
    "data:image/svg+xml;charset=utf-8," +
    encodeURIComponent(`<svg xmlns="http://www.w3.org/2000/svg" width="24" height="24" viewBox="0 0 24 24">
      <circle cx="12" cy="12" r="10" fill="#10b981" stroke="white" stroke-width="2"/>
      <circle cx="12" cy="12" r="4" fill="white"/>
    </svg>`),
  iconSize: [24, 24],
  iconAnchor: [12, 12],
  popupAnchor: [0, -12],
});

const destinationIcon = new L.Icon({
  iconUrl:
    "data:image/svg+xml;charset=utf-8," +
    encodeURIComponent(`<svg xmlns="http://www.w3.org/2000/svg" width="32" height="40" viewBox="0 0 32 40">
      <path d="M16 0C7.163 0 0 7.163 0 16c0 10 16 24 16 24S32 26 32 16C32 7.163 24.837 0 16 0z" fill="#f43f5e"/>
      <circle cx="16" cy="16" r="6" fill="white"/>
    </svg>`),
  iconSize: [32, 40],
  iconAnchor: [16, 40],
  popupAnchor: [0, -40],
});

// Sub-component: handles map click events to set destination
function MapClickHandler({
  onMapClick,
}: {
  onMapClick: (lat: number, lon: number) => void;
}) {
  useMapEvents({
    click(e) {
      onMapClick(e.latlng.lat, e.latlng.lng);
    },
  });
  return null;
}

interface Props {
  onSpmChange: (spm: number) => void;
  isPlaying: boolean;
  targetSpm: number;
}

export default function GoalNavigationMode({ onSpmChange, isPlaying, targetSpm }: Props) {
  // Navigation state
  const [navState, setNavState] = useState<NavigationState>({
    goal: { destination: null, arrivalTime: "", status: "idle" },
    currentLat: null,
    currentLon: null,
    remainingDistanceM: null,
    remainingSeconds: null,
    requiredSpm: null,
    progressPercent: 0,
  });

  // Search state
  const [searchQuery, setSearchQuery] = useState("");
  const [searchResults, setSearchResults] = useState<Place[]>([]);
  const [isSearching, setIsSearching] = useState(false);
  const [showResults, setShowResults] = useState(false);

  // Map center
  const [mapCenter, setMapCenter] = useState<[number, number]>([35.6812, 139.7671]); // Tokyo default
  const [mapZoom, setMapZoom] = useState(13);

  // Arrival time state
  const [arrivalTime, setArrivalTime] = useState("");

  // Tracking
  const [isActive, setIsActive] = useState(false);
  const gpsWatchRef = useRef<number | null>(null);
  const updateIntervalRef = useRef<NodeJS.Timeout | null>(null);
  const startDistanceRef = useRef<number | null>(null);
  const debounceRef = useRef<NodeJS.Timeout | null>(null);

  // Resolve current time default for arrival picker
  useEffect(() => {
    const now = new Date();
    now.setMinutes(now.getMinutes() + 30);
    const hh = String(now.getHours()).padStart(2, "0");
    const mm = String(now.getMinutes()).padStart(2, "0");
    setArrivalTime(`${hh}:${mm}`);
  }, []);

  // Debounced place search
  const handleSearchInput = (query: string) => {
    setSearchQuery(query);
    if (debounceRef.current) clearTimeout(debounceRef.current);
    if (!query.trim()) {
      setSearchResults([]);
      setShowResults(false);
      return;
    }
    debounceRef.current = setTimeout(async () => {
      setIsSearching(true);
      try {
        const results = await searchPlaces(query);
        setSearchResults(results);
        setShowResults(true);
      } catch {
        setSearchResults([]);
      } finally {
        setIsSearching(false);
      }
    }, 600);
  };

  const selectPlace = (place: Place) => {
    setNavState((prev) => ({
      ...prev,
      goal: {
        ...prev.goal,
        destination: { lat: place.lat, lon: place.lon, name: place.displayName },
      },
    }));
    setMapCenter([place.lat, place.lon]);
    setMapZoom(15);
    setSearchQuery(place.displayName.split(",")[0]);
    setShowResults(false);
    setSearchResults([]);
  };

  const handleMapClick = async (lat: number, lon: number) => {
    // Reverse geocode clicked point for a name
    let name = `${lat.toFixed(4)}, ${lon.toFixed(4)}`;
    try {
      const res = await fetch(
        `https://nominatim.openstreetmap.org/reverse?lat=${lat}&lon=${lon}&format=json&accept-language=ja`,
        { headers: { "User-Agent": "WalkTempoMusicPlayer/1.0" } }
      );
      if (res.ok) {
        const data = await res.json();
        name = data.display_name?.split(",")[0] || name;
      }
    } catch {}

    setNavState((prev) => ({
      ...prev,
      goal: {
        ...prev.goal,
        destination: { lat, lon, name },
      },
    }));
    setSearchQuery(name);
  };

  const clearDestination = () => {
    setNavState((prev) => ({
      ...prev,
      goal: { destination: null, arrivalTime: "", status: "idle" },
      remainingDistanceM: null,
      remainingSeconds: null,
      requiredSpm: null,
      progressPercent: 0,
    }));
    setSearchQuery("");
    setIsActive(false);
    stopTracking();
  };

  // Calculate remaining seconds from arrival time string
  const calcRemainingSecs = useCallback((timeStr: string): number => {
    const now = new Date();
    const [hh, mm] = timeStr.split(":").map(Number);
    const target = new Date();
    target.setHours(hh, mm, 0, 0);
    if (target <= now) target.setDate(target.getDate() + 1); // next day
    return Math.floor((target.getTime() - now.getTime()) / 1000);
  }, []);

  const updateNavMetrics = useCallback(
    (currentLat: number, currentLon: number) => {
      const dest = navState.goal.destination;
      if (!dest || !arrivalTime) return;

      const distM = haversineDistance(currentLat, currentLon, dest.lat, dest.lon);
      const remSecs = calcRemainingSecs(arrivalTime);
      const reqSpm = calcRequiredSpm(distM, remSecs);

      // Set reference start distance
      if (startDistanceRef.current === null) {
        startDistanceRef.current = distM;
      }

      const totalDist = startDistanceRef.current || distM;
      const progressPercent = totalDist > 0
        ? Math.max(0, Math.min(100, ((totalDist - distM) / totalDist) * 100))
        : 0;

      const arrived = distM < 30;
      const late = remSecs < 0;

      setNavState((prev) => ({
        ...prev,
        currentLat,
        currentLon,
        remainingDistanceM: distM,
        remainingSeconds: remSecs,
        requiredSpm: reqSpm,
        progressPercent,
        goal: {
          ...prev.goal,
          status: arrived ? "arrived" : late ? "late" : "active",
        },
      }));

      // Update the parent app's SPM target
      if (!arrived && !late) {
        onSpmChange(reqSpm);
      }
    },
    [navState.goal.destination, arrivalTime, calcRemainingSecs, onSpmChange]
  );

  const stopTracking = () => {
    if (gpsWatchRef.current !== null) {
      navigator.geolocation.clearWatch(gpsWatchRef.current);
      gpsWatchRef.current = null;
    }
    if (updateIntervalRef.current) {
      clearInterval(updateIntervalRef.current);
      updateIntervalRef.current = null;
    }
    startDistanceRef.current = null;
  };

  const startNavigation = () => {
    if (!navState.goal.destination) {
      alert("目的地を設定してください");
      return;
    }
    if (!arrivalTime) {
      alert("到着希望時刻を設定してください");
      return;
    }

    setIsActive(true);
    setNavState((prev) => ({
      ...prev,
      goal: { ...prev.goal, arrivalTime, status: "active" },
    }));

    if (!navigator.geolocation) {
      alert("GPSがサポートされていません");
      return;
    }

    // Get initial position
    navigator.geolocation.getCurrentPosition(
      (pos) => {
        const lat = pos.coords.latitude;
        const lon = pos.coords.longitude;
        setNavState((prev) => ({ ...prev, currentLat: lat, currentLon: lon }));
        setMapCenter([lat, lon]);
        updateNavMetrics(lat, lon);
      },
      (err) => console.error("GPS error:", err),
      { enableHighAccuracy: true }
    );

    // Watch position changes
    gpsWatchRef.current = navigator.geolocation.watchPosition(
      (pos) => {
        const lat = pos.coords.latitude;
        const lon = pos.coords.longitude;
        setNavState((prev) => ({ ...prev, currentLat: lat, currentLon: lon }));
        updateNavMetrics(lat, lon);
      },
      (err) => console.error("GPS watch error:", err),
      { enableHighAccuracy: true, maximumAge: 5000 }
    );

    // Also recalculate remaining time every 10 seconds (even if no GPS update)
    updateIntervalRef.current = setInterval(() => {
      setNavState((prev) => {
        if (prev.currentLat && prev.currentLon) {
          updateNavMetrics(prev.currentLat, prev.currentLon);
        }
        return prev;
      });
    }, 10000);
  };

  const stopNavigation = () => {
    setIsActive(false);
    setNavState((prev) => ({
      ...prev,
      goal: { ...prev.goal, status: "idle" },
    }));
    stopTracking();
  };

  // Cleanup on unmount
  useEffect(() => () => stopTracking(), []);

  const destination = navState.goal.destination;
  const status = navState.goal.status;
  const remainingMins = navState.remainingSeconds !== null
    ? Math.ceil(navState.remainingSeconds / 60)
    : null;

  const paceStatus = (() => {
    if (!isActive || navState.requiredSpm === null) return null;
    const diff = navState.requiredSpm - targetSpm;
    if (Math.abs(diff) <= 5) return "ok";
    if (diff > 5) return "slow";
    return "fast";
  })();

  return (
    <div className="space-y-4">
      {/* Search Bar */}
      <div className="relative">
        <div className="flex items-center gap-2 bg-slate-900 border border-slate-700 rounded-xl px-4 py-3">
          <Search className="w-4 h-4 text-slate-400 shrink-0" />
          <input
            type="text"
            value={searchQuery}
            onChange={(e) => handleSearchInput(e.target.value)}
            placeholder="目的地を検索（例：東京タワー、渋谷駅）"
            className="flex-1 bg-transparent text-slate-100 text-sm placeholder-slate-500 outline-none"
          />
          {isSearching && (
            <div className="w-4 h-4 border-2 border-emerald-400 border-t-transparent rounded-full animate-spin shrink-0" />
          )}
          {searchQuery && !isSearching && (
            <button onClick={clearDestination} className="text-slate-500 hover:text-slate-300">
              <X className="w-4 h-4" />
            </button>
          )}
        </div>

        {/* Search Results Dropdown */}
        <AnimatePresence>
          {showResults && searchResults.length > 0 && (
            <motion.div
              initial={{ opacity: 0, y: -8 }}
              animate={{ opacity: 1, y: 0 }}
              exit={{ opacity: 0, y: -8 }}
              className="absolute z-[9999] top-full mt-1 left-0 right-0 bg-slate-800 border border-slate-700 rounded-xl shadow-2xl overflow-hidden"
            >
              {searchResults.map((place, idx) => (
                <button
                  key={idx}
                  onClick={() => selectPlace(place)}
                  className="w-full px-4 py-3 text-left hover:bg-slate-700 transition-colors flex items-start gap-3 border-b border-slate-700/50 last:border-0"
                >
                  <MapPin className="w-4 h-4 text-rose-400 mt-0.5 shrink-0" />
                  <span className="text-sm text-slate-200 line-clamp-2 leading-snug">
                    {place.displayName}
                  </span>
                </button>
              ))}
            </motion.div>
          )}
        </AnimatePresence>
      </div>

      {/* Map */}
      <div className="rounded-2xl overflow-hidden border border-slate-700 shadow-2xl" style={{ height: "280px" }}>
        <MapContainer
          center={mapCenter}
          zoom={mapZoom}
          style={{ height: "100%", width: "100%" }}
          key={`${mapCenter[0]}-${mapCenter[1]}-${mapZoom}`}
          zoomControl={true}
        >
          <TileLayer
            url="https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png"
            attribution='&copy; <a href="https://www.openstreetmap.org/copyright">OpenStreetMap</a>'
          />
          <MapClickHandler onMapClick={handleMapClick} />

          {/* Current location marker */}
          {navState.currentLat && navState.currentLon && (
            <Marker
              position={[navState.currentLat, navState.currentLon]}
              icon={currentLocationIcon}
            >
              <Popup>📍 現在地</Popup>
            </Marker>
          )}

          {/* Destination marker */}
          {destination && (
            <Marker
              position={[destination.lat, destination.lon]}
              icon={destinationIcon}
            >
              <Popup>🏁 {destination.name}</Popup>
            </Marker>
          )}
        </MapContainer>
      </div>

      <p className="text-xs text-slate-500 text-center">
        地図をタップして目的地を設定、または上の検索バーで場所を探せます
      </p>

      {/* Arrival Time + Start Button */}
      <div className="bg-slate-900 border border-slate-800 rounded-2xl p-4 space-y-4">
        <div className="flex items-center gap-3">
          <Clock className="w-4 h-4 text-emerald-400 shrink-0" />
          <span className="text-sm text-slate-300 font-medium">到着希望時刻</span>
          <input
            type="time"
            value={arrivalTime}
            onChange={(e) => setArrivalTime(e.target.value)}
            className="ml-auto bg-slate-800 border border-slate-700 rounded-lg px-3 py-1.5 text-sm text-slate-100 outline-none focus:border-emerald-500 transition-colors"
          />
          {arrivalTime && (
            <span className="text-xs text-slate-400 whitespace-nowrap">
              あと{formatDuration(calcRemainingSecs(arrivalTime))}
            </span>
          )}
        </div>

        {/* Start / Stop Button */}
        {!isActive ? (
          <button
            onClick={startNavigation}
            disabled={!destination}
            className={`w-full py-3 rounded-xl font-bold text-sm flex items-center justify-center gap-2 transition-all ${
              destination
                ? "bg-emerald-500 hover:bg-emerald-400 text-slate-950 shadow-lg shadow-emerald-500/20"
                : "bg-slate-800 text-slate-600 cursor-not-allowed"
            }`}
          >
            <Play className="w-4 h-4" />
            ナビゲーション開始
          </button>
        ) : (
          <button
            onClick={stopNavigation}
            className="w-full py-3 rounded-xl font-bold text-sm flex items-center justify-center gap-2 bg-rose-500/20 border border-rose-500/40 text-rose-300 hover:bg-rose-500/30 transition-all"
          >
            <Square className="w-4 h-4" />
            ナビゲーション終了
          </button>
        )}
      </div>

      {/* Live Navigation Dashboard */}
      <AnimatePresence>
        {isActive && (
          <motion.div
            initial={{ opacity: 0, y: 16 }}
            animate={{ opacity: 1, y: 0 }}
            exit={{ opacity: 0, y: 16 }}
            className="bg-slate-900 border border-slate-800 rounded-2xl p-5 space-y-4"
          >
            {/* Status banner */}
            {status === "arrived" && (
              <div className="flex items-center gap-2 bg-emerald-500/15 border border-emerald-500/30 rounded-xl px-4 py-2.5">
                <CheckCircle2 className="w-4 h-4 text-emerald-400" />
                <span className="text-sm text-emerald-300 font-semibold">目的地に到着しました！🎉</span>
              </div>
            )}
            {status === "late" && (
              <div className="flex items-center gap-2 bg-rose-500/15 border border-rose-500/30 rounded-xl px-4 py-2.5">
                <AlertTriangle className="w-4 h-4 text-rose-400" />
                <span className="text-sm text-rose-300 font-semibold">到着時刻を過ぎました</span>
              </div>
            )}

            {/* Metrics Row */}
            <div className="grid grid-cols-3 gap-3">
              <div className="bg-slate-950/80 rounded-xl p-3 text-center border border-slate-800">
                <Navigation className="w-4 h-4 text-blue-400 mx-auto mb-1" />
                <p className="text-[10px] text-slate-500 font-mono uppercase">残り距離</p>
                <p className="text-base font-black text-slate-100 font-mono leading-tight">
                  {navState.remainingDistanceM !== null
                    ? formatDistance(navState.remainingDistanceM)
                    : "—"}
                </p>
              </div>
              <div className="bg-slate-950/80 rounded-xl p-3 text-center border border-slate-800">
                <Timer className="w-4 h-4 text-amber-400 mx-auto mb-1" />
                <p className="text-[10px] text-slate-500 font-mono uppercase">残り時間</p>
                <p className="text-base font-black text-slate-100 font-mono leading-tight">
                  {remainingMins !== null
                    ? remainingMins > 0 ? `${remainingMins}分` : "時間切れ"
                    : "—"}
                </p>
              </div>
              <div className="bg-slate-950/80 rounded-xl p-3 text-center border border-slate-800">
                <Footprints className="w-4 h-4 text-emerald-400 mx-auto mb-1" />
                <p className="text-[10px] text-slate-500 font-mono uppercase">必要SPM</p>
                <p className={`text-base font-black font-mono leading-tight ${
                  paceStatus === "ok" ? "text-emerald-400" :
                  paceStatus === "slow" ? "text-amber-400" : "text-blue-400"
                }`}>
                  {navState.requiredSpm !== null ? navState.requiredSpm : "—"}
                </p>
              </div>
            </div>

            {/* Progress Bar */}
            <div className="space-y-1.5">
              <div className="flex justify-between text-[10px] text-slate-500 font-mono">
                <span>出発地点</span>
                <span>{Math.round(navState.progressPercent)}% 達成</span>
                <span>{destination?.name?.split(",")[0] || "目的地"}</span>
              </div>
              <div className="h-2 bg-slate-800 rounded-full overflow-hidden">
                <motion.div
                  className="h-full bg-gradient-to-r from-emerald-500 to-cyan-500 rounded-full"
                  initial={{ width: 0 }}
                  animate={{ width: `${navState.progressPercent}%` }}
                  transition={{ duration: 0.6, ease: "easeOut" }}
                />
              </div>
            </div>

            {/* Pace feedback */}
            {paceStatus && (
              <div className={`flex items-center gap-2 rounded-xl px-4 py-2.5 text-sm font-medium ${
                paceStatus === "ok"
                  ? "bg-emerald-500/10 border border-emerald-500/25 text-emerald-300"
                  : paceStatus === "slow"
                  ? "bg-amber-500/10 border border-amber-500/25 text-amber-300"
                  : "bg-blue-500/10 border border-blue-500/25 text-blue-300"
              }`}>
                {paceStatus === "ok" && <><CheckCircle2 className="w-4 h-4" /> 完璧なペースです！このまま続けましょう 👍</>}
                {paceStatus === "slow" && <><AlertTriangle className="w-4 h-4" /> もう少し速く歩くと間に合います ⚡</>}
                {paceStatus === "fast" && <><ChevronRight className="w-4 h-4" /> このペースだと余裕で到着できます 😊</>}
              </div>
            )}

            {/* Current SPM display */}
            <div className="text-center text-xs text-slate-500">
              現在の音楽テンポ: <span className="text-emerald-400 font-mono font-bold">{targetSpm} SPM</span>
              {navState.requiredSpm && navState.requiredSpm !== targetSpm && (
                <span className="ml-2 text-slate-600">→ 目標: {navState.requiredSpm} SPM</span>
              )}
            </div>
          </motion.div>
        )}
      </AnimatePresence>
    </div>
  );
}
