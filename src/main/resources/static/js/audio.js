/* global Tone */

export class CinematicAudioEngine {
    constructor({ onStateChange, onTick }) {
        this.onStateChange = onStateChange || (() => {});
        this.onTick = onTick || (() => {});
        this.initialized = false;
        this.state = 'STOPPED'; // STOPPED | PLAYING | PAUSED
        this.loop = false;
        this.durationSeconds = 0;
        this.bpm = 82;
        this.notes = [];
        this.scheduledIds = [];
        this.rafId = null;

        this.trackSettings = {
            piano:   { muted: false, solo: false, volumeDb: -2 },
            strings: { muted: false, solo: false, volumeDb: -8 },
            cello:   { muted: false, solo: false, volumeDb: -6 },
            pad:     { muted: false, solo: false, volumeDb: -12 },
            bass:    { muted: false, solo: false, volumeDb: -5 }
        };

        this.channels = {};
        this.instruments = {};
    }

    async ensureInit() {
        if (typeof Tone === 'undefined') {
            throw new Error('Tone.js failed to load. Check your internet connection or CDN access.');
        }
        await Tone.start();
        if (this.initialized) return;

        this.reverb = new Tone.Reverb({ decay: 3.4, wet: 0.32 }).toDestination();
        this.limiter = new Tone.Limiter(-1).connect(this.reverb);

        // Create channel strip per instrument
        for (const track of Object.keys(this.trackSettings)) {
            const ch = new Tone.Channel({
                volume: this.trackSettings[track].volumeDb,
                mute: this.trackSettings[track].muted
            }).connect(this.limiter);
            this.channels[track] = ch;
        }

        // 1. Piano (Lead) - warm expressive acoustic-like synth
        this.instruments.piano = new Tone.PolySynth(Tone.Synth, {
            maxPolyphony: 12,
            oscillator: { type: 'triangle8' },
            envelope: { attack: 0.012, decay: 0.45, sustain: 0.35, release: 1.1 }
        }).connect(this.channels.piano);

        // 2. Strings - ensemble shimmer
        const stringsFilter = new Tone.Filter(2400, 'lowpass').connect(this.channels.strings);
        this.instruments.strings = new Tone.PolySynth(Tone.AMSynth, {
            maxPolyphony: 12,
            harmonicity: 1.5,
            oscillator: { type: 'sawtooth' },
            envelope: { attack: 0.18, decay: 0.3, sustain: 0.78, release: 0.9 }
        }).connect(stringsFilter);

        // 3. Cello - warm expressive low-mid bowed tone
        const celloFilter = new Tone.Filter(1250, 'lowpass').connect(this.channels.cello);
        this.instruments.cello = new Tone.PolySynth(Tone.Synth, {
            maxPolyphony: 6,
            oscillator: { type: 'sawtooth' },
            envelope: { attack: 0.22, decay: 0.3, sustain: 0.8, release: 0.9 }
        }).connect(celloFilter);

        // 4. Pad - lush warm atmospheric bed
        const padFilter = new Tone.Filter(1400, 'lowpass').connect(this.channels.pad);
        this.instruments.pad = new Tone.PolySynth(Tone.FMSynth, {
            maxPolyphony: 12,
            modulationIndex: 1.8,
            oscillator: { type: 'sine' },
            envelope: { attack: 0.55, decay: 0.5, sustain: 0.85, release: 1.6 }
        }).connect(padFilter);

        // 5. Bass - deep contrabass foundation
        const bassFilter = new Tone.Filter(550, 'lowpass').connect(this.channels.bass);
        this.instruments.bass = new Tone.PolySynth(Tone.Synth, {
            maxPolyphony: 4,
            oscillator: { type: 'triangle' },
            envelope: { attack: 0.08, decay: 0.35, sustain: 0.75, release: 0.7 }
        }).connect(bassFilter);

        this.initialized = true;
        this.applyMixerStates();
    }

    loadComposition(composition) {
        this.stop();
        const arr = composition.arrangement;
        this.bpm = composition.bpm || 82;
        this.durationSeconds = arr.durationSeconds || 0;
        this.notes = (arr.notes || []).filter(n => n.pitch >= 0);

        if (this.initialized) {
            this.scheduleNotes();
        }
        this.onTick(0, this.durationSeconds, []);
    }

    scheduleNotes() {
        this.clearScheduled();
        Tone.Transport.bpm.value = this.bpm;
        Tone.Transport.loop = this.loop;
        Tone.Transport.loopStart = 0;
        Tone.Transport.loopEnd = Math.max(0.1, this.durationSeconds);

        for (const note of this.notes) {
            const inst = this.instruments[note.track];
            if (!inst) continue;

            const freq = Tone.Frequency(note.pitch, 'midi').toFrequency();
            const vel = Math.max(0.05, Math.min(1, note.velocity / 127));
            const dur = Math.max(0.06, note.durationSeconds);

            const eventId = Tone.Transport.schedule((time) => {
                inst.triggerAttackRelease(freq, dur, time, vel);
            }, note.startSeconds);

            this.scheduledIds.push(eventId);
        }

        // End-of-track listener when loop is disabled
        const endId = Tone.Transport.schedule(() => {
            if (!this.loop) {
                Tone.Draw.schedule(() => {
                    this.stop();
                }, Tone.now());
            }
        }, Math.max(0.05, this.durationSeconds + 0.05));
        this.scheduledIds.push(endId);
    }

    clearScheduled() {
        if (typeof Tone === 'undefined') return;
        for (const id of this.scheduledIds) {
            Tone.Transport.clear(id);
        }
        this.scheduledIds = [];
    }

    releaseAllVoices() {
        if (!this.initialized) return;
        for (const inst of Object.values(this.instruments)) {
            if (typeof inst.releaseAll === 'function') {
                inst.releaseAll();
            }
        }
    }

    async play() {
        await this.ensureInit();
        this.scheduleNotes();
        Tone.Transport.seconds = 0;
        Tone.Transport.start('+0.04');
        this.setState('PLAYING');
        this.startTickLoop();
    }

    pause() {
        if (this.state !== 'PLAYING' || !this.initialized) return;
        Tone.Transport.pause();
        this.releaseAllVoices();
        this.setState('PAUSED');
        this.stopTickLoop();
        this.emitTick();
    }

    async resume() {
        if (this.state !== 'PAUSED') return;
        await this.ensureInit();
        Tone.Transport.start('+0.03');
        this.setState('PLAYING');
        this.startTickLoop();
    }

    stop() {
        this.stopTickLoop();
        if (this.initialized && typeof Tone !== 'undefined') {
            Tone.Transport.stop();
            Tone.Transport.cancel(0);
            this.scheduledIds = [];
            Tone.Transport.seconds = 0;
            this.releaseAllVoices();
        }
        this.setState('STOPPED');
        this.onTick(0, this.durationSeconds, []);
    }

    async switchAndPlay(composition) {
        this.stop();
        this.loadComposition(composition);
        await this.play();
    }

    async seek(seconds) {
        const clamped = Math.max(0, Math.min(seconds, this.durationSeconds));
        if (this.initialized && typeof Tone !== 'undefined') {
            this.releaseAllVoices();
            Tone.Transport.seconds = clamped;
        }
        this.emitTick(clamped);
    }

    setLoop(enabled) {
        this.loop = Boolean(enabled);
        if (this.initialized && typeof Tone !== 'undefined') {
            Tone.Transport.loop = this.loop;
            Tone.Transport.loopStart = 0;
            Tone.Transport.loopEnd = Math.max(0.1, this.durationSeconds);
        }
    }

    toggleMute(track) {
        const s = this.trackSettings[track];
        if (!s) return;
        s.muted = !s.muted;
        this.applyMixerStates();
    }

    toggleSolo(track) {
        const s = this.trackSettings[track];
        if (!s) return;
        s.solo = !s.solo;
        this.applyMixerStates();
    }

    setTrackVolume(track, db) {
        const s = this.trackSettings[track];
        if (!s) return;
        s.volumeDb = db;
        this.applyMixerStates();
    }

    applyMixerStates() {
        if (!this.initialized) return;
        const anySolo = Object.values(this.trackSettings).some(t => t.solo);
        for (const [track, s] of Object.entries(this.trackSettings)) {
            const ch = this.channels[track];
            if (!ch) continue;
            ch.volume.value = s.volumeDb;
            ch.mute = anySolo ? (!s.solo || s.muted) : s.muted;
        }
    }

    setState(newState) {
        this.state = newState;
        this.onStateChange(newState);
    }

    startTickLoop() {
        this.stopTickLoop();
        const loopFn = () => {
            if (this.state !== 'PLAYING') return;
            this.emitTick();
            this.rafId = requestAnimationFrame(loopFn);
        };
        this.rafId = requestAnimationFrame(loopFn);
    }

    stopTickLoop() {
        if (this.rafId !== null) {
            cancelAnimationFrame(this.rafId);
            this.rafId = null;
        }
    }

    emitTick(overrideSec = null) {
        let currentSec = overrideSec !== null
            ? overrideSec
            : (this.initialized ? Tone.Transport.seconds : 0);

        if (this.loop && this.durationSeconds > 0) {
            currentSec = currentSec % this.durationSeconds;
        }
        currentSec = Math.max(0, Math.min(currentSec, this.durationSeconds));

        const activeNotes = this.notes.filter(n =>
            currentSec >= n.startSeconds && currentSec <= (n.startSeconds + n.durationSeconds)
        );
        this.onTick(currentSec, this.durationSeconds, activeNotes);
    }
}
