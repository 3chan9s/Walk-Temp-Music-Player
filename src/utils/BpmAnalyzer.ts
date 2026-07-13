/**
 * BpmAnalyzer.ts
 * Uses Web Audio API to detect BPM from an audio file URL.
 */

export async function detectBpm(audioUrl: string): Promise<number | null> {
  try {
    // 1. Fetch the audio data
    const response = await fetch(audioUrl);
    if (!response.ok) throw new Error("Failed to fetch audio");
    const arrayBuffer = await response.arrayBuffer();

    // 2. Decode the audio data
    // Use window.AudioContext or window.webkitAudioContext
    const AudioContextClass = window.AudioContext || (window as any).webkitAudioContext;
    if (!AudioContextClass) {
       console.warn("Web Audio API not supported");
       return null;
    }
    const ctx = new AudioContextClass();
    const audioBuffer = await ctx.decodeAudioData(arrayBuffer);

    // 3. Process the audio offline to isolate beats (low-pass filter)
    const OfflineContextClass = window.OfflineAudioContext || (window as any).webkitOfflineAudioContext;
    const offlineCtx = new OfflineContextClass(
      1,
      audioBuffer.length,
      audioBuffer.sampleRate
    );
    const source = offlineCtx.createBufferSource();
    source.buffer = audioBuffer;

    const filter = offlineCtx.createBiquadFilter();
    filter.type = "lowpass";
    filter.frequency.value = 150; // Isolate kick drum frequencies

    source.connect(filter);
    filter.connect(offlineCtx.destination);
    source.start(0);

    const renderedBuffer = await offlineCtx.startRendering();
    const data = renderedBuffer.getChannelData(0);

    // 4. Peak detection
    const peaks: number[] = [];
    let max = 0;
    for (let i = 0; i < data.length; i++) {
      if (Math.abs(data[i]) > max) max = Math.abs(data[i]);
    }
    
    const threshold = max * 0.8; // Set threshold to 80% of max amplitude

    for (let i = 0; i < data.length; i++) {
      if (data[i] > threshold) {
        peaks.push(i);
        // Skip ahead to avoid detecting the same peak multiple times
        // 1/4 second skip corresponds to a max theoretical BPM of 240
        i += offlineCtx.sampleRate / 4; 
      }
    }

    // 5. Calculate intervals between peaks
    const intervals: Record<string, number> = {};
    for (let i = 1; i < peaks.length; i++) {
      const diff = peaks[i] - peaks[i - 1];
      const tempo = Math.round(60 / (diff / offlineCtx.sampleRate));
      
      // Filter out unrealistic tempos (walking music is usually between 80 and 180)
      if (tempo >= 70 && tempo <= 200) {
        intervals[tempo] = (intervals[tempo] || 0) + 1;
      } else if (tempo >= 35 && tempo <= 100) {
        // If it detected half-time, double it
        const doubled = tempo * 2;
        intervals[doubled] = (intervals[doubled] || 0) + 1;
      }
    }

    // 6. Find the most common tempo (mode)
    let bestTempo = 120;
    let maxCount = 0;
    for (const [tempoStr, count] of Object.entries(intervals)) {
      if (count > maxCount) {
        maxCount = count;
        bestTempo = parseInt(tempoStr);
      }
    }

    // Clean up AudioContext if possible
    if (ctx.state !== "closed") {
      ctx.close().catch(() => {});
    }

    // Require at least a few consistent peaks to be confident
    if (maxCount < 3) return null;

    return bestTempo;
  } catch (err) {
    console.error("BPM detection failed:", err);
    return null;
  }
}
