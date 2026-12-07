/* global Tone */

export const CLASSIC_TRACK_META = [
    { id: 'piano', name: 'Piano (Lead)', family: 'keyboard', color: '#29AED2', defaultVolumeDb: -2, bank: 0, program: 0, channel: 0 },
    { id: 'strings', name: 'Strings', family: 'strings', color: '#60a5fa', defaultVolumeDb: -8, bank: 0, program: 48, channel: 1 },
    { id: 'cello', name: 'Cello', family: 'strings', color: '#fb923c', defaultVolumeDb: -6, bank: 0, program: 42, channel: 2 },
    { id: 'pad', name: 'Pad', family: 'pad', color: '#a78bfa', defaultVolumeDb: -12, bank: 0, program: 89, channel: 3 },
    { id: 'bass', name: 'Bass', family: 'strings', color: '#34d399', defaultVolumeDb: -5, bank: 0, program: 43, channel: 4 }
];

const SYMPHONIC_CATALOG_FALLBACK = {
    piano: { name: 'Yamaha Grand Piano', family: 'keyboard', color: '#29AED2', bank: 0, program: 0, channel: 0, defaultVolumeDb: -2 },
    strings: { name: 'Strings', family: 'strings', color: '#60a5fa', bank: 0, program: 48, channel: 1, defaultVolumeDb: -7 },
    cello: { name: 'Cello', family: 'strings', color: '#fb923c', bank: 0, program: 42, channel: 2, defaultVolumeDb: -5.5 },
    pad: { name: 'Warm Pad', family: 'pad', color: '#a78bfa', bank: 0, program: 89, channel: 3, defaultVolumeDb: -11 },
    bass: { name: 'Contrabass', family: 'strings', color: '#34d399', bank: 0, program: 43, channel: 4, defaultVolumeDb: -4.5 },
    violin: { name: 'Violin', family: 'strings', color: '#38bdf8', bank: 0, program: 40, channel: 5, defaultVolumeDb: -5 },
    viola: { name: 'Viola', family: 'strings', color: '#818cf8', bank: 0, program: 41, channel: 6, defaultVolumeDb: -5.5 },
    tremolo_strings: { name: 'Tremolo', family: 'strings', color: '#7dd3fc', bank: 0, program: 44, channel: 7, defaultVolumeDb: -6.5 },
    pizzicato_strings: { name: 'Pizzicato Section', family: 'strings', color: '#67e8f9', bank: 0, program: 45, channel: 8, defaultVolumeDb: -5 },
    slow_strings: { name: 'Slow Strings', family: 'strings', color: '#93c5fd', bank: 0, program: 49, channel: 10, defaultVolumeDb: -7 },
    trumpet: { name: 'Trumpet', family: 'brass', color: '#fbbf24', bank: 0, program: 56, channel: 11, defaultVolumeDb: -5.5 },
    trombone: { name: 'Trombone', family: 'brass', color: '#f97316', bank: 0, program: 57, channel: 12, defaultVolumeDb: -5.5 },
    tuba: { name: 'Tuba', family: 'brass', color: '#ea580c', bank: 0, program: 58, channel: 13, defaultVolumeDb: -4.5 },
    muted_trumpet: { name: 'Muted Trumpet', family: 'brass', color: '#fcd34d', bank: 0, program: 59, channel: 14, defaultVolumeDb: -6 },
    horn: { name: 'French Horns', family: 'brass', color: '#f59e0b', bank: 0, program: 60, channel: 15, defaultVolumeDb: -4.5 },
    brass_section: { name: 'Brass Section', family: 'brass', color: '#eab308', bank: 0, program: 61, channel: 11, defaultVolumeDb: -5.5 },
    timpani: { name: 'Timpani', family: 'percussion', color: '#f43f5e', bank: 0, program: 47, channel: 8, defaultVolumeDb: -4 },
    percussion: { name: 'Orchestra Kit', family: 'percussion', color: '#fb7185', bank: 128, program: 48, channel: 9, percussion: true, defaultVolumeDb: -3.5 }
};

const CORE_FIVE_IDS = new Set(['piano', 'strings', 'cello', 'pad', 'bass']);

export function normalizeTrackKey(track) {
    if (!track) return '';
    return String(track).trim().toLowerCase().replace(/-/g, '_').replace(/ /g, '_');
}

export function isSymphonicComposition(comp) {
    if (!comp || !comp.arrangement) return false;
    const mode = comp.arrangement.orchestrationMode;
    if (mode && String(mode).toUpperCase().includes('SYMPHONIC')) {
        return true;
    }
    const notes = comp.arrangement.notes || [];
    for (let i = 0; i < notes.length; i++) {
        const key = normalizeTrackKey(notes[i].track);
        if (key && !CORE_FIVE_IDS.has(key)) {
            return true;
        }
    }
    return false;
}

export function getTrackColor(trackId) {
    const key = normalizeTrackKey(trackId);
    return (SYMPHONIC_CATALOG_FALLBACK[key] && SYMPHONIC_CATALOG_FALLBACK[key].color) || '#29AED2';
}

export function getActiveTrackMeta(comp) {
    if (!comp || !comp.arrangement || !isSymphonicComposition(comp)) {
        return CLASSIC_TRACK_META.map(t => ({
            ...t,
            enabled: t.id === 'piano' ? true
                : t.id === 'strings' ? Boolean(comp ? comp.addStrings : true)
                : t.id === 'cello' ? Boolean(comp ? comp.addCello : true)
                : t.id === 'pad' ? Boolean(comp ? comp.addPads : true)
                : Boolean(comp ? comp.addBass : true)
        }));
    }

    const notes = comp.arrangement.notes || [];
    const seen = new Map();
    for (const n of notes) {
        if (n.pitch < 0) continue;
        const key = normalizeTrackKey(n.track);
        if (!key) continue;
        if (!seen.has(key)) {
            seen.set(key, {
                count: 0,
                bank: n.bank ?? 0,
                program: n.program ?? 0,
                channel: n.channel ?? 0
            });
        }
        seen.get(key).count++;
    }

    const ordered = [];
    for (const key of Object.keys(SYMPHONIC_CATALOG_FALLBACK)) {
        const info = seen.get(key);
        if (!info) continue;
        const meta = SYMPHONIC_CATALOG_FALLBACK[key];
        ordered.push({
            id: key,
            name: meta.name,
            family: meta.family,
            color: meta.color,
            bank: info.bank ?? meta.bank ?? 0,
            program: info.program ?? meta.program ?? 0,
            channel: info.channel ?? meta.channel ?? 0,
            percussion: Boolean(meta.percussion) || info.bank === 128 || info.channel === 9,
            defaultVolumeDb: meta.defaultVolumeDb ?? -5,
            enabled: true,
            noteCount: info.count
        });
    }

    for (const [key, info] of seen.entries()) {
        if (SYMPHONIC_CATALOG_FALLBACK[key]) continue;
        ordered.push({
            id: key,
            name: key.replace(/_/g, ' ').replace(/\b\w/g, c => c.toUpperCase()),
            family: info.bank === 128 ? 'percussion' : 'other',
            color: '#29AED2',
            bank: info.bank ?? 0,
            program: info.program ?? 0,
            channel: info.channel ?? 0,
            percussion: info.bank === 128 || info.channel === 9,
            defaultVolumeDb: -5,
            enabled: true,
            noteCount: info.count
        });
    }

    return ordered.length > 0 ? ordered : CLASSIC_TRACK_META.map(t => ({ ...t, enabled: true }));
}

function initGlobalMetrics() {
    if (!window.__darkwoodAudioMetrics) {
        window.__darkwoodAudioMetrics = {
            engine: 'CLASSIC_5',
            sf2Requests: 0,
            sf2BytesLoaded: 0,
            initMs: 0,
            workletReady: false,
            fallbackActive: false,
            fallbackReason: null
        };
    }
}

export class CinematicAudioEngine {
    constructor({ onStateChange, onTick, onEngineStatus } = {}) {
        initGlobalMetrics();
        this.onStateChange = onStateChange || (() => {});
        this.onTick = onTick || (() => {});
        this.onEngineStatus = onEngineStatus || (() => {});

        this.initialized = false;
        this.state = 'STOPPED'; // STOPPED | PLAYING | PAUSED
        this.loop = false;
        this.durationSeconds = 0;
        this.bpm = 82;
        this.notes = [];
        this.scheduledIds = [];
        this.rafId = null;

        this.composition = null;
        this.isSymphonic = false;
        this.activeBackend = 'TONE_JS'; // 'TONE_JS' | 'SPESSASYNTH_SF2' | 'TONE_JS_FALLBACK'
        this.symphonicEngine = null;
        this.symphonicFailed = false;
        this.lastStatus = null;

        this.trackSettings = {};
        for (const key of Object.keys(SYMPHONIC_CATALOG_FALLBACK)) {
            this.trackSettings[key] = {
                muted: false,
                solo: false,
                volumeDb: SYMPHONIC_CATALOG_FALLBACK[key].defaultVolumeDb
            };
        }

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

        // Create channel strips for Core 5 tracks cleanly (extended tracks allocated on demand only for fallback)
        for (const t of CLASSIC_TRACK_META) {
            this.ensureToneChannel(t.id);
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

    ensureToneChannel(trackKey) {
        const key = normalizeTrackKey(trackKey);
        if (this.channels[key]) return this.channels[key];
        const setting = this.trackSettings[key] || { muted: false, solo: false, volumeDb: -5 };
        this.trackSettings[key] = setting;
        const ch = new Tone.Channel({
            volume: setting.volumeDb,
            mute: setting.muted
        }).connect(this.limiter);
        this.channels[key] = ch;
        return ch;
    }

    ensureFallbackInstrument(trackKey) {
        const key = normalizeTrackKey(trackKey);
        if (this.instruments[key]) return this.instruments[key];

        const ch = this.ensureToneChannel(key);
        const meta = SYMPHONIC_CATALOG_FALLBACK[key] || { family: 'strings' };

        if (key === 'percussion' || meta.percussion) {
            const kit = new Tone.MembraneSynth({
                pitchDecay: 0.05,
                octaves: 4,
                oscillator: { type: 'sine' },
                envelope: { attack: 0.002, decay: 0.32, sustain: 0.01, release: 0.45 }
            }).connect(ch);
            kit._isPercussionFallback = true;
            this.instruments[key] = kit;
            return kit;
        }

        if (key === 'timpani') {
            const timp = new Tone.MembraneSynth({
                pitchDecay: 0.06,
                octaves: 2.5,
                envelope: { attack: 0.004, decay: 0.5, sustain: 0.08, release: 0.7 }
            }).connect(ch);
            this.instruments[key] = timp;
            return timp;
        }

        if (meta.family === 'brass') {
            const filter = new Tone.Filter(1850, 'lowpass').connect(ch);
            const brass = new Tone.PolySynth(Tone.Synth, {
                maxPolyphony: 8,
                oscillator: { type: 'sawtooth' },
                envelope: { attack: 0.09, decay: 0.25, sustain: 0.75, release: 0.55 }
            }).connect(filter);
            this.instruments[key] = brass;
            return brass;
        }

        if (key === 'pizzicato_strings') {
            const pizz = new Tone.PolySynth(Tone.Synth, {
                maxPolyphony: 8,
                oscillator: { type: 'triangle' },
                envelope: { attack: 0.008, decay: 0.22, sustain: 0.05, release: 0.25 }
            }).connect(ch);
            this.instruments[key] = pizz;
            return pizz;
        }

        const strFilter = new Tone.Filter(2100, 'lowpass').connect(ch);
        const poly = new Tone.PolySynth(Tone.Synth, {
            maxPolyphony: 8,
            oscillator: { type: 'sawtooth' },
            envelope: { attack: 0.16, decay: 0.3, sustain: 0.75, release: 0.85 }
        }).connect(strFilter);
        this.instruments[key] = poly;
        return poly;
    }

    ensureTrackSettingsForComposition(comp) {
        const tracks = getActiveTrackMeta(comp);
        for (const t of tracks) {
            if (!this.trackSettings[t.id]) {
                this.trackSettings[t.id] = {
                    muted: false,
                    solo: false,
                    volumeDb: t.defaultVolumeDb ?? -5
                };
            }
        }
    }

    loadComposition(composition) {
        this.stop();
        this.composition = composition;
        this.isSymphonic = isSymphonicComposition(composition);
        const arr = composition && composition.arrangement ? composition.arrangement : {};
        this.bpm = composition ? (composition.bpm || 82) : 82;
        this.durationSeconds = (composition && composition.durationSeconds) || arr.durationSeconds || 0;
        this.notes = (arr.notes || []).filter(n => n.pitch >= 0);

        this.ensureTrackSettingsForComposition(composition);

        if (this.isSymphonic) {
            this.activeBackend = this.symphonicFailed ? 'TONE_JS_FALLBACK' : 'SPESSASYNTH_SF2';
            if (this.symphonicEngine) {
                this.symphonicEngine.loadComposition(composition);
            }
            const loadedBefore = Boolean(window.__darkwoodAudioMetrics && window.__darkwoodAudioMetrics.workletReady);
            this.emitEngineStatus({
                backend: this.activeBackend,
                status: loadedBefore ? 'ready' : 'idle',
                message: loadedBefore
                    ? 'Darkwood Symphonic SoundFont ready (18-instrument AudioWorklet)'
                    : 'Symphonic Orchestra mode selected — SoundFont loads on Play (41.9 MB cached once)',
                progress: null
            });
            window.__darkwoodAudioMetrics.engine = this.symphonicFailed ? 'TONE_JS_FALLBACK' : 'SYMPHONIC_ORCHESTRA';
        } else {
            this.activeBackend = 'TONE_JS';
            if (this.initialized) {
                this.scheduleNotes();
            }
            this.emitEngineStatus({
                backend: 'TONE_JS',
                status: 'classic',
                message: 'Classic 5-Track Tone.js Synth Engine (Zero SoundFont download)',
                progress: null
            });
            window.__darkwoodAudioMetrics.engine = 'CLASSIC_5';
        }
        this.onTick(0, this.durationSeconds, []);
    }

    emitEngineStatus(payload) {
        this.lastStatus = payload;
        this.onEngineStatus(payload);
    }

    async _ensureSymphonicEngine() {
        if (this.symphonicEngine) return this.symphonicEngine;
        const { SymphonicSoundFontEngine } = await import('./symphonicAudio.js');
        this.symphonicEngine = new SymphonicSoundFontEngine({
            onStateChange: (newState) => {
                if (this.activeBackend === 'SPESSASYNTH_SF2') {
                    this.setState(newState);
                }
            },
            onTick: (t, dur, activeNotes) => {
                if (this.activeBackend === 'SPESSASYNTH_SF2') {
                    this.onTick(t, dur, activeNotes || []);
                }
            },
            onActiveTracksChange: () => {},
            onEngineStatus: (st) => this.emitEngineStatus(st)
        });
        this.symphonicEngine.setLoop(this.loop);
        if (this.composition) {
            this.symphonicEngine.loadComposition(this.composition);
        }
        return this.symphonicEngine;
    }

    scheduleNotes() {
        this.clearScheduled();
        Tone.Transport.bpm.value = this.bpm;
        Tone.Transport.loop = this.loop;
        Tone.Transport.loopStart = 0;
        Tone.Transport.loopEnd = Math.max(0.1, this.durationSeconds);

        for (const note of this.notes) {
            const key = normalizeTrackKey(note.track);
            const inst = this.instruments[key] || (this.isSymphonic ? this.ensureFallbackInstrument(key) : null);
            if (!inst) continue;

            const freq = inst._isPercussionFallback
                ? Math.max(42, Math.min(220, 48 + (note.pitch % 36) * 3.5))
                : Tone.Frequency(note.pitch, 'midi').toFrequency();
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
        if (!this.composition) return;

        if (this.isSymphonic && !this.symphonicFailed) {
            try {
                const symph = await this._ensureSymphonicEngine();
                this.activeBackend = 'SPESSASYNTH_SF2';
                await symph.play(this.trackSettings, 0);
                return;
            } catch (err) {
                this.symphonicFailed = true;
                this.activeBackend = 'TONE_JS_FALLBACK';
                window.__darkwoodAudioMetrics.engine = 'TONE_JS_FALLBACK';
                window.__darkwoodAudioMetrics.fallbackActive = true;
                window.__darkwoodAudioMetrics.fallbackReason = err && err.message ? err.message : 'SoundFont load error';
                this.emitEngineStatus({
                    backend: 'TONE_JS_FALLBACK',
                    status: 'fallback',
                    message: `SoundFont unavailable (${window.__darkwoodAudioMetrics.fallbackReason}). Switched to Tone.js orchestral fallback.`,
                    progress: null
                });
            }
        }

        await this.ensureInit();
        this.scheduleNotes();
        Tone.Transport.seconds = 0;
        Tone.Transport.start('+0.04');
        this.setState('PLAYING');
        this.startTickLoop();
    }

    pause() {
        if (this.activeBackend === 'SPESSASYNTH_SF2' && this.symphonicEngine) {
            this.symphonicEngine.pause();
            return;
        }
        if (this.state !== 'PLAYING' || !this.initialized) return;
        Tone.Transport.pause();
        this.releaseAllVoices();
        this.setState('PAUSED');
        this.stopTickLoop();
        this.emitTick();
    }

    async resume() {
        if (this.activeBackend === 'SPESSASYNTH_SF2' && this.symphonicEngine) {
            await this.symphonicEngine.resume(this.trackSettings);
            return;
        }
        if (this.state !== 'PAUSED') return;
        await this.ensureInit();
        Tone.Transport.start('+0.03');
        this.setState('PLAYING');
        this.startTickLoop();
    }

    stop() {
        this.stopTickLoop();
        if (this.symphonicEngine && this.symphonicEngine.state !== 'STOPPED') {
            this.symphonicEngine.stop();
        }
        if (this.initialized && typeof Tone !== 'undefined') {
            Tone.Transport.stop();
            Tone.Transport.cancel(0);
            this.scheduledIds = [];
            Tone.Transport.seconds = 0;
            this.releaseAllVoices();
        }
        if (this.state !== 'STOPPED') {
            this.setState('STOPPED');
        }
        this.onTick(0, this.durationSeconds, []);
    }

    async switchAndPlay(composition) {
        this.stop();
        this.loadComposition(composition);
        await this.play();
    }

    async seek(seconds) {
        if (this.activeBackend === 'SPESSASYNTH_SF2' && this.symphonicEngine) {
            await this.symphonicEngine.seek(seconds, this.trackSettings);
            return;
        }
        const clamped = Math.max(0, Math.min(seconds, this.durationSeconds));
        if (this.initialized && typeof Tone !== 'undefined') {
            this.releaseAllVoices();
            Tone.Transport.seconds = clamped;
        }
        this.emitTick(clamped);
    }

    setLoop(enabled) {
        this.loop = Boolean(enabled);
        if (this.symphonicEngine) {
            this.symphonicEngine.setLoop(this.loop);
        }
        if (this.initialized && typeof Tone !== 'undefined') {
            Tone.Transport.loop = this.loop;
            Tone.Transport.loopStart = 0;
            Tone.Transport.loopEnd = Math.max(0.1, this.durationSeconds);
        }
    }

    toggleMute(track) {
        const key = normalizeTrackKey(track);
        const s = this.trackSettings[key];
        if (!s) return;
        s.muted = !s.muted;
        this.applyMixerStates();
    }

    toggleSolo(track) {
        const key = normalizeTrackKey(track);
        const s = this.trackSettings[key];
        if (!s) return;
        s.solo = !s.solo;
        this.applyMixerStates();
    }

    setTrackVolume(track, db) {
        const key = normalizeTrackKey(track);
        const s = this.trackSettings[key];
        if (!s) return;
        s.volumeDb = db;
        this.applyMixerStates();
    }

    applyMixerStates() {
        if (this.symphonicEngine && this.activeBackend === 'SPESSASYNTH_SF2') {
            this.symphonicEngine.applyMixerStates(this.trackSettings);
        }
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
