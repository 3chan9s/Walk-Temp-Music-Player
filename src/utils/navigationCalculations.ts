/**
 * navigationCalculations.ts
 * Utility functions for the Goal Navigation Mode.
 * Handles distance calculation, SPM computation, and place search.
 */

export interface Place {
  displayName: string;
  lat: number;
  lon: number;
}

/**
 * Haversine formula: calculates great-circle distance between two lat/lon points.
 * Returns distance in meters.
 */
export function haversineDistance(
  lat1: number,
  lon1: number,
  lat2: number,
  lon2: number
): number {
  const R = 6371000; // Earth radius in meters
  const toRad = (deg: number) => (deg * Math.PI) / 180;
  const dLat = toRad(lat2 - lat1);
  const dLon = toRad(lon2 - lon1);
  const a =
    Math.sin(dLat / 2) ** 2 +
    Math.cos(toRad(lat1)) * Math.cos(toRad(lat2)) * Math.sin(dLon / 2) ** 2;
  const c = 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
  return R * c;
}

/**
 * Calculates the required Steps Per Minute to arrive at destination in time.
 * @param distanceM - Remaining distance in meters
 * @param remainingSecs - Remaining time in seconds
 * @param strideLengthM - Average stride length in meters (default 0.75m)
 * @returns Required SPM, clamped to [70, 180]
 */
export function calcRequiredSpm(
  distanceM: number,
  remainingSecs: number,
  strideLengthM = 0.75
): number {
  if (remainingSecs <= 0 || distanceM <= 0) return 120;
  const requiredMps = distanceM / remainingSecs;
  const rawSpm = (requiredMps / strideLengthM) * 60;
  return Math.round(Math.max(70, Math.min(180, rawSpm)));
}

/**
 * Formats seconds into a human-readable string like "32分" or "1時間5分".
 */
export function formatDuration(totalSeconds: number): string {
  if (totalSeconds < 0) return "0分";
  const hours = Math.floor(totalSeconds / 3600);
  const minutes = Math.ceil((totalSeconds % 3600) / 60);
  if (hours === 0) return `${minutes}分`;
  return `${hours}時間${minutes}分`;
}

/**
 * Formats meters into a human-readable distance string.
 */
export function formatDistance(meters: number): string {
  if (meters < 1000) return `${Math.round(meters)}m`;
  return `${(meters / 1000).toFixed(1)}km`;
}

/**
 * Searches for places using the Nominatim API (OpenStreetMap).
 * Returns a list of matching Place candidates.
 * NOTE: Nominatim has a 1-request-per-second rate limit; use debouncing in UI.
 */
export async function searchPlaces(query: string): Promise<Place[]> {
  if (!query.trim()) return [];
  const url = `https://nominatim.openstreetmap.org/search?q=${encodeURIComponent(
    query
  )}&format=json&limit=5&accept-language=ja`;

  const res = await fetch(url, {
    headers: { "User-Agent": "WalkTempoMusicPlayer/1.0" },
  });
  if (!res.ok) return [];

  const data = await res.json();
  return data.map((item: any) => ({
    displayName: item.display_name,
    lat: parseFloat(item.lat),
    lon: parseFloat(item.lon),
  }));
}
