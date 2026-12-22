const BPM_CACHE_KEY = 'walkTempo_bpmCache';

export function getCachedBpm(trackId: string): number | null {
  try {
    const cache = JSON.parse(localStorage.getItem(BPM_CACHE_KEY) || '{}');
    return cache[trackId] || null;
  } catch {
    return null;
  }
}

export function setCachedBpm(trackId: string, bpm: number) {
  try {
    const cache = JSON.parse(localStorage.getItem(BPM_CACHE_KEY) || '{}');
    cache[trackId] = bpm;
    localStorage.setItem(BPM_CACHE_KEY, JSON.stringify(cache));
  } catch (e) {
    console.error("Failed to save BPM cache", e);
  }
}
