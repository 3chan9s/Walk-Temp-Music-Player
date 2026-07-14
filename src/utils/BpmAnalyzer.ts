/**
 * BpmAnalyzer.ts
 * Uses Web Audio API to detect BPM from an audio file URL using normalized auto-correlation.
 * This provides highly accurate BPM detection for rhythmic music.
 */

export async function detectBpm(audioUrl: string): Promise<number | null> {
  try {
    // 1. Fetch the audio data
    const response = await fetch(audioUrl);
    if (!response.ok) throw new Error("Failed to fetch audio");
    const arrayBuffer = await response.arrayBuffer();

    // 2. Decode the audio data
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

    // 4. Compute the energy envelope and downsample to ~100Hz
    const targetSampleRate = 100;
    const blockSize = Math.floor(offlineCtx.sampleRate / targetSampleRate);
    const envelope: number[] = [];

    for (let i = 0; i < data.length; i += blockSize) {
      let sum = 0;
      let count = 0;
      for (let j = 0; j < blockSize && i + j < data.length; j++) {
        sum += Math.abs(data[i + j]);
        count++;
      }
      envelope.push(sum / count);
    }

    // 5. Compute Normalized Auto-correlation
    // We are looking for BPMs between 70 and 200.
    const minBpm = 70;
    const maxBpm = 200;
    const minLag = Math.floor((60 / maxBpm) * targetSampleRate);
    const maxLag = Math.ceil((60 / minBpm) * targetSampleRate);

    let maxCorr = 0;
    let bestLag = 0;

    for (let lag = minLag; lag <= maxLag; lag++) {
      let corr = 0;
      for (let i = 0; i < envelope.length - lag; i++) {
        corr += envelope[i] * envelope[i + lag];
      }
      
      // Normalize by the number of overlapping elements
      corr = corr / (envelope.length - lag);
      
      // Apply a slight weight favoring ideal walking tempos (100-140 BPM)
      // This helps resolve double-time/half-time ambiguity (e.g. 70 vs 140 BPM)
      const currentBpm = 60 / (lag / targetSampleRate);
      if (currentBpm >= 100 && currentBpm <= 140) {
         corr *= 1.05; 
      }
      
      if (corr > maxCorr) {
        maxCorr = corr;
        bestLag = lag;
      }
    }

    // Clean up AudioContext if possible
    if (ctx.state !== "closed") {
      ctx.close().catch(() => {});
    }

    if (bestLag === 0) return null;

    // 6. Convert best lag back to BPM
    const bpm = Math.round(60 / (bestLag / targetSampleRate));

    return bpm;
  } catch (err) {
    console.error("BPM detection failed:", err);
    return null;
  }
}
