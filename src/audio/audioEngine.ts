import { EQ_SLOTS, manualCurve, toneCurve } from './equalizerCurve';
import type { EqualizerState, Song } from '../types/models';

function midiToFreq(midi: number): number {
  return 440 * Math.pow(2, (midi - 69) / 12);
}

class BitChordAudioEngine {
  private ctx: AudioContext | null = null;
  private masterGain: GainNode | null = null;
  private preampGain: GainNode | null = null;
  private filters: BiquadFilterNode[] = [];
  private vocalCutFilter: BiquadFilterNode | null = null;
  private panner: StereoPannerNode | null = null;
  private limiter: DynamicsCompressorNode | null = null;
  private analyser: AnalyserNode | null = null;
  private synthBus: GainNode | null = null;
  private spatialDelay: DelayNode | null = null;
  private spatialGain: GainNode | null = null;
  private reverbSend: GainNode | null = null;

  private audioEl: HTMLAudioElement | null = null;
  private mediaSource: MediaElementAudioSourceNode | null = null;

  private synthTimer: number | null = null;
  private step = 0;
  private currentSong: Song | null = null;
  private playing = false;
  private volume = 0.78;
  private spatialEnabled = false;
  private karaokeEnabled = false;
  private eqState: EqualizerState = {
    enabled: false,
    mode: 'DYNAMIC',
    preset: 'FLAT',
    bandsDb: [0, 0, 0, 0, 0, 0, 0],
    toneX: 0,
    toneY: 0,
    focused: false,
    balance: 0,
  };

  private ensureContext(): AudioContext | null {
    if (typeof window === 'undefined') return null;
    if (!this.ctx) {
      const AudioCtx =
        window.AudioContext ||
        (window as unknown as { webkitAudioContext: typeof AudioContext }).webkitAudioContext;
      if (!AudioCtx) return null;
      const ctx = new AudioCtx();
      this.ctx = ctx;

      this.synthBus = ctx.createGain();
      this.synthBus.gain.value = 0.65;

      this.preampGain = ctx.createGain();
      this.preampGain.gain.value = 1;

      this.filters = EQ_SLOTS.map((slot) => {
        const node = ctx.createBiquadFilter();
        node.type =
          slot.kind === 'LOW_SHELF'
            ? 'lowshelf'
            : slot.kind === 'HIGH_SHELF'
              ? 'highshelf'
              : 'peaking';
        node.frequency.value = slot.frequencyHz;
        node.Q.value = slot.kind === 'BELL' ? 1.0 : 0.707;
        node.gain.value = 0;
        return node;
      });

      this.vocalCutFilter = ctx.createBiquadFilter();
      this.vocalCutFilter.type = 'peaking';
      this.vocalCutFilter.frequency.value = 1650;
      this.vocalCutFilter.Q.value = 0.9;
      this.vocalCutFilter.gain.value = 0;

      // Subtle spatial widening delay branch
      this.spatialDelay = ctx.createDelay(0.05);
      this.spatialDelay.delayTime.value = 0.017;
      this.spatialGain = ctx.createGain();
      this.spatialGain.gain.value = 0;

      // Lightweight algorithmic shimmer/space reverb
      const convolver = ctx.createConvolver();
      convolver.buffer = this.createImpulseResponse(ctx, 2.2, 2.6);
      this.reverbSend = ctx.createGain();
      this.reverbSend.gain.value = 0.24;

      this.panner = ctx.createStereoPanner();
      this.panner.pan.value = 0;

      this.limiter = ctx.createDynamicsCompressor();
      this.limiter.threshold.value = -1.5;
      this.limiter.knee.value = 12;
      this.limiter.ratio.value = 8;
      this.limiter.attack.value = 0.004;
      this.limiter.release.value = 0.14;

      this.masterGain = ctx.createGain();
      this.masterGain.gain.value = this.volume;

      this.analyser = ctx.createAnalyser();
      this.analyser.fftSize = 64;
      this.analyser.smoothingTimeConstant = 0.82;

      // Route synth bus -> preamp -> 10 EQ biquads -> vocalCut -> panner -> limiter -> master -> analyser -> destination
      this.synthBus.connect(this.reverbSend);
      this.reverbSend.connect(convolver);
      convolver.connect(this.preampGain);

      this.synthBus.connect(this.preampGain);

      let cursor: AudioNode = this.preampGain;
      for (const filter of this.filters) {
        cursor.connect(filter);
        cursor = filter;
      }
      cursor.connect(this.vocalCutFilter);

      // Parallel spatial widening path
      this.vocalCutFilter.connect(this.panner);
      this.vocalCutFilter.connect(this.spatialDelay);
      this.spatialDelay.connect(this.spatialGain);
      this.spatialGain.connect(this.panner);

      this.panner.connect(this.limiter);
      this.limiter.connect(this.masterGain);
      this.masterGain.connect(this.analyser);
      this.analyser.connect(ctx.destination);

      this.applyEqualizer(this.eqState);
      this.applySpatial(this.spatialEnabled);
      this.applyKaraoke(this.karaokeEnabled);
    }

    if (this.ctx.state === 'suspended') {
      void this.ctx.resume().catch(() => undefined);
    }
    return this.ctx;
  }

  private createImpulseResponse(ctx: AudioContext, duration: number, decay: number): AudioBuffer {
    const rate = ctx.sampleRate;
    const length = Math.floor(rate * duration);
    const impulse = ctx.createBuffer(2, length, rate);
    for (let ch = 0; ch < 2; ch++) {
      const data = impulse.getChannelData(ch);
      for (let i = 0; i < length; i++) {
        data[i] = (Math.random() * 2 - 1) * Math.pow(1 - i / length, decay);
      }
    }
    return impulse;
  }

  public applyEqualizer(eq: EqualizerState): void {
    this.eqState = eq;
    if (!this.ctx || !this.preampGain || !this.panner) return;
    const now = this.ctx.currentTime;
    const curve =
      eq.mode === 'MANUAL'
        ? manualCurve(eq.bandsDb)
        : toneCurve(eq.toneX, eq.toneY, eq.focused);

    const targetPreamp = eq.enabled ? Math.pow(10, curve.preampDb / 20) : 1;
    this.preampGain.gain.setTargetAtTime(targetPreamp, now, 0.03);

    this.filters.forEach((node, idx) => {
      const targetGain = eq.enabled ? curve.gainsDb[idx] ?? 0 : 0;
      const targetQ = curve.qs[idx] ?? 0.707;
      node.gain.setTargetAtTime(targetGain, now, 0.03);
      node.Q.setTargetAtTime(targetQ, now, 0.03);
    });

    this.panner.pan.setTargetAtTime(eq.enabled ? eq.balance : 0, now, 0.03);
  }

  public applySpatial(enabled: boolean): void {
    this.spatialEnabled = enabled;
    if (!this.ctx || !this.spatialGain || !this.reverbSend) return;
    const now = this.ctx.currentTime;
    this.spatialGain.gain.setTargetAtTime(enabled ? 0.28 : 0, now, 0.05);
    this.reverbSend.gain.setTargetAtTime(enabled ? 0.36 : 0.22, now, 0.05);
  }

  public applyKaraoke(enabled: boolean): void {
    this.karaokeEnabled = enabled;
    if (!this.ctx || !this.vocalCutFilter) return;
    this.vocalCutFilter.gain.setTargetAtTime(enabled ? -9.5 : 0, this.ctx.currentTime, 0.04);
  }

  public setVolume(vol: number): void {
    this.volume = Math.max(0, Math.min(1, vol));
    if (this.ctx && this.masterGain) {
      this.masterGain.gain.setTargetAtTime(this.volume, this.ctx.currentTime, 0.02);
    }
    if (this.audioEl) {
      this.audioEl.volume = 1;
    }
  }

  public getFrequencyBars(out: number[]): void {
    if (!this.analyser || !this.playing) {
      for (let i = 0; i < out.length; i++) {
        out[i] = Math.max(0.08, out[i] * 0.85);
      }
      return;
    }
    const bins = new Uint8Array(this.analyser.frequencyBinCount);
    this.analyser.getByteFrequencyData(bins);
    for (let i = 0; i < out.length; i++) {
      const binIdx = Math.min(bins.length - 1, Math.floor((i / out.length) * (bins.length * 0.72)));
      out[i] = Math.max(0.1, bins[binIdx] / 255);
    }
  }

  public play(song: Song, startSec = 0): void {
    this.stopTimers();
    this.currentSong = song;
    this.playing = true;

    const ctx = this.ensureContext();
    if (!ctx) return;

    if (song.localObjectUrl) {
      this.playLocalFile(song.localObjectUrl, startSec);
      return;
    }

    if (this.audioEl) {
      this.audioEl.pause();
    }

    this.step = Math.floor(startSec * (song.synth.bpm / 60) * 2);
    const stepMs = (60 / song.synth.bpm / 2) * 1000;
    this.triggerSynthStep(song);
    this.synthTimer = window.setInterval(() => {
      if (!this.playing || !this.currentSong) return;
      this.triggerSynthStep(this.currentSong);
    }, stepMs);
  }

  private playLocalFile(url: string, startSec: number): void {
    const ctx = this.ensureContext();
    if (!ctx || !this.preampGain) return;
    if (!this.audioEl) {
      this.audioEl = new Audio();
      this.audioEl.crossOrigin = 'anonymous';
      this.mediaSource = ctx.createMediaElementSource(this.audioEl);
      this.mediaSource.connect(this.preampGain);
    }
    if (this.audioEl.src !== url) {
      this.audioEl.src = url;
    }
    if (Number.isFinite(startSec) && startSec >= 0) {
      try {
        this.audioEl.currentTime = startSec;
      } catch {
        // Ignore seek before metadata loaded
      }
    }
    void this.audioEl.play().catch(() => undefined);
  }

  public seek(sec: number): void {
    if (!this.currentSong) return;
    if (this.currentSong.localObjectUrl && this.audioEl) {
      try {
        this.audioEl.currentTime = sec;
      } catch {
        // Ignore invalid seek
      }
    } else {
      this.step = Math.floor(sec * (this.currentSong.synth.bpm / 60) * 2);
    }
  }

  public pause(): void {
    this.playing = false;
    this.stopTimers();
    if (this.audioEl) {
      this.audioEl.pause();
    }
  }

  private stopTimers(): void {
    if (this.synthTimer !== null) {
      window.clearInterval(this.synthTimer);
      this.synthTimer = null;
    }
  }

  private triggerSynthStep(song: Song): void {
    if (!this.ctx || !this.synthBus) return;
    const ctx = this.ctx;
    const now = ctx.currentTime;
    const { rootMidi, scaleIntervals, progression, bpm, style, brightness } = song.synth;
    const beatLen = 60 / bpm;
    const subStep = this.step % 8;
    const chordIdx = Math.floor(this.step / 8) % progression.length;
    const degree = progression[chordIdx];

    const degreeMidi = (offset: number): number => {
      const len = scaleIntervals.length;
      const idx = ((degree + offset) % len + len) % len;
      const oct = Math.floor((degree + offset) / len);
      return rootMidi + scaleIntervals[idx] + oct * 12;
    };

    // Warm chord pad on beat 1 of each bar
    if (subStep === 0) {
      const chord = [degreeMidi(0), degreeMidi(2), degreeMidi(4)];
      if (style === 'jazz' || style === 'dream') {
        chord.push(degreeMidi(6));
      }
      chord.forEach((midi, i) => {
        const osc = ctx.createOscillator();
        const filter = ctx.createBiquadFilter();
        const gain = ctx.createGain();
        osc.type = style === 'electronic' || style === 'rhythm' ? 'sawtooth' : 'triangle';
        osc.frequency.value = midiToFreq(midi);
        osc.detune.value = (i - 1) * 4.5;

        filter.type = 'lowpass';
        filter.frequency.setValueAtTime(brightness * (style === 'ambient' ? 0.85 : 1.05), now);
        filter.frequency.exponentialRampToValueAtTime(brightness * 0.55, now + beatLen * 3.8);

        gain.gain.setValueAtTime(0.0001, now);
        gain.gain.linearRampToValueAtTime(style === 'piano' ? 0.04 : 0.055, now + (style === 'ambient' ? 0.55 : 0.14));
        gain.gain.exponentialRampToValueAtTime(0.0001, now + beatLen * 3.9);

        osc.connect(filter);
        filter.connect(gain);
        gain.connect(this.synthBus!);
        osc.start(now);
        osc.stop(now + beatLen * 4.05);
      });

      // Sub bass foundation
      const bass = ctx.createOscillator();
      const bassGain = ctx.createGain();
      bass.type = 'sine';
      bass.frequency.value = midiToFreq(degreeMidi(0) - 12);
      bassGain.gain.setValueAtTime(0.0001, now);
      bassGain.gain.linearRampToValueAtTime(style === 'electronic' ? 0.16 : 0.12, now + 0.05);
      bassGain.gain.exponentialRampToValueAtTime(0.0001, now + beatLen * 3.6);
      bass.connect(bassGain);
      bassGain.connect(this.synthBus);
      bass.start(now);
      bass.stop(now + beatLen * 3.7);
    }

    // Gentle melodic arpeggio / top line
    const pattern =
      style === 'piano'
        ? [0, 2, 4, 6, 4, 2, 5, 3]
        : style === 'electronic'
          ? [0, 4, 2, 6, 4, 7, 2, 4]
          : style === 'jazz'
            ? [6, -1, 4, 2, -1, 5, 3, -1]
            : [4, -1, 2, -1, 6, 4, -1, 2];

    const noteOffset = pattern[subStep];
    if (noteOffset >= 0) {
      const osc = ctx.createOscillator();
      const gain = ctx.createGain();
      const filter = ctx.createBiquadFilter();
      osc.type = style === 'piano' ? 'triangle' : 'sine';
      osc.frequency.value = midiToFreq(degreeMidi(noteOffset) + (style === 'ambient' ? 12 : 0));

      filter.type = 'lowpass';
      filter.frequency.value = brightness * 1.9;

      const peak = style === 'electronic' ? 0.075 : style === 'piano' ? 0.08 : 0.055;
      gain.gain.setValueAtTime(0.0001, now);
      gain.gain.linearRampToValueAtTime(peak, now + 0.018);
      gain.gain.exponentialRampToValueAtTime(0.0001, now + beatLen * (style === 'ambient' ? 1.8 : 0.95));

      osc.connect(filter);
      filter.connect(gain);
      gain.connect(this.synthBus);
      osc.start(now);
      osc.stop(now + beatLen * 1.9);
    }

    // Soft rhythmic pulse on electronic / rhythm / jazz
    if ((style === 'electronic' || style === 'rhythm') && (subStep === 0 || subStep === 4)) {
      const kick = ctx.createOscillator();
      const kickGain = ctx.createGain();
      kick.type = 'sine';
      kick.frequency.setValueAtTime(115, now);
      kick.frequency.exponentialRampToValueAtTime(42, now + 0.14);
      kickGain.gain.setValueAtTime(0.18, now);
      kickGain.gain.exponentialRampToValueAtTime(0.0001, now + 0.2);
      kick.connect(kickGain);
      kickGain.connect(this.synthBus);
      kick.start(now);
      kick.stop(now + 0.22);
    }

    if ((style === 'electronic' || style === 'rhythm' || style === 'jazz') && subStep % 2 === 1) {
      const hat = ctx.createOscillator();
      const hatGain = ctx.createGain();
      hat.type = 'square';
      hat.frequency.value = 6200 + (subStep * 340);
      hatGain.gain.setValueAtTime(0.006, now);
      hatGain.gain.exponentialRampToValueAtTime(0.0001, now + 0.032);
      hat.connect(hatGain);
      hatGain.connect(this.synthBus);
      hat.start(now);
      hat.stop(now + 0.036);
    }

    this.step += 1;
  }
}

export const audioEngine = new BitChordAudioEngine();
