/**
 * Procedural Fitness Rhythm Synthesizer
 * Synthesizes electronic drum beats and melodic backing tracks in real-time
 * using the browser's native Web Audio API, adjusting dynamically to walking SPM.
 */
export class RhythmicSynth {
  private ctx: AudioContext | null = null;
  private timer: any = null;
  private isRunning = false;
  private spm = 120;
  private nextNoteTime = 0;
  private currentBeat = 0;

  start(spm: number) {
    if (this.isRunning) return;

    try {
      const AudioContextClass = window.AudioContext || (window as any).webkitAudioContext;
      if (!AudioContextClass) {
        console.warn("Web Audio API is not supported in this browser.");
        return;
      }

      this.ctx = new AudioContextClass();
      this.spm = spm;
      this.nextNoteTime = this.ctx.currentTime;
      this.currentBeat = 0;
      this.isRunning = true;

      this.scheduler();
    } catch (e) {
      console.error("Failed to start synthetic beat engine", e);
    }
  }

  setSpm(spm: number) {
    this.spm = spm;
  }

  stop() {
    this.isRunning = false;
    if (this.timer) {
      clearTimeout(this.timer);
      this.timer = null;
    }
    if (this.ctx) {
      try {
        if (this.ctx.state !== "closed") {
          this.ctx.close();
        }
      } catch (e) {
        console.error("Error closing AudioContext", e);
      }
      this.ctx = null;
    }
  }

  private scheduler() {
    if (!this.isRunning || !this.ctx) return;

    // Schedule 100ms in advance
    const scheduleAheadTime = 0.1;
    const secondsPerBeat = 60 / this.spm;

    while (this.nextNoteTime < this.ctx.currentTime + scheduleAheadTime) {
      this.playBeat(this.currentBeat, this.nextNoteTime);
      this.nextNoteTime += secondsPerBeat;
      this.currentBeat = (this.currentBeat + 1) % 4; // 4/4 rhythm signature
    }

    this.timer = setTimeout(() => this.scheduler(), 25);
  }

  private playBeat(beat: number, time: number) {
    if (!this.ctx) return;

    const dest = this.ctx.destination;

    // 1. Kick Drum - Deep sub electronic punch on every single beat
    const kickOsc = this.ctx.createOscillator();
    const kickGain = this.ctx.createGain();
    kickOsc.connect(kickGain);
    kickGain.connect(dest);

    // Dynamic pitch ramp from 140Hz down to 20Hz (punchy club kick)
    kickOsc.frequency.setValueAtTime(140, time);
    kickOsc.frequency.exponentialRampToValueAtTime(20, time + 0.2);

    kickGain.gain.setValueAtTime(0.4, time);
    kickGain.gain.exponentialRampToValueAtTime(0.001, time + 0.25);

    kickOsc.start(time);
    kickOsc.stop(time + 0.26);

    // 2. Hi-Hat / Snare - high frequency percussion
    if (beat === 1 || beat === 3) {
      // Snare on beats 2 & 4 (indexed as 1 and 3)
      const snareFilter = this.ctx.createBiquadFilter();
      snareFilter.type = "bandpass";
      snareFilter.frequency.setValueAtTime(1000, time);

      const snareOsc = this.ctx.createOscillator();
      const snareGain = this.ctx.createGain();
      snareOsc.type = "triangle";
      snareOsc.connect(snareFilter);
      snareFilter.connect(snareGain);
      snareGain.connect(dest);

      snareOsc.frequency.setValueAtTime(180, time);
      snareGain.gain.setValueAtTime(0.2, time);
      snareGain.gain.exponentialRampToValueAtTime(0.001, time + 0.12);

      snareOsc.start(time);
      snareOsc.stop(time + 0.13);
    } else {
      // Hi-Hat on beats 1 & 3 (indexed as 0 and 2)
      const hatOsc = this.ctx.createOscillator();
      const hatGain = this.ctx.createGain();
      
      // Simple high pass filter equivalent for noise
      const highpass = this.ctx.createBiquadFilter();
      highpass.type = "highpass";
      highpass.frequency.setValueAtTime(7000, time);

      hatOsc.type = "sawtooth";
      hatOsc.connect(highpass);
      highpass.connect(hatGain);
      hatGain.connect(dest);

      hatOsc.frequency.setValueAtTime(9000, time);
      hatGain.gain.setValueAtTime(0.06, time);
      hatGain.gain.exponentialRampToValueAtTime(0.001, time + 0.04);

      hatOsc.start(time);
      hatOsc.stop(time + 0.05);
    }

    // 3. Sync Pluck Bassline - melodic arpeggio cycling notes matching walking energy
    // Key: A Minor (A, C, E, G) - upbeat and driving
    const scale = [110.00, 130.81, 164.81, 196.00]; // A2, C3, E3, G3
    const noteFreq = scale[beat];

    const bassOsc = this.ctx.createOscillator();
    const bassGain = this.ctx.createGain();
    const bassFilter = this.ctx.createBiquadFilter();

    bassFilter.type = "lowpass";
    bassFilter.frequency.setValueAtTime(600, time);

    bassOsc.type = "sawtooth";
    bassOsc.connect(bassFilter);
    bassFilter.connect(bassGain);
    bassGain.connect(dest);

    bassOsc.frequency.setValueAtTime(noteFreq, time);
    bassGain.gain.setValueAtTime(0.12, time);
    // Exponential ramp for classic pluck decay sound
    bassGain.gain.exponentialRampToValueAtTime(0.001, time + 0.18);

    bassOsc.start(time);
    bassOsc.stop(time + 0.20);
  }
}
export default RhythmicSynth;
