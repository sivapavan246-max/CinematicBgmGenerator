import { api } from './api.js';

const TRACK_COLORS = {
    piano: '#29AED2',
    strings: '#60a5fa',
    cello: '#fb923c',
    pad: '#a78bfa',
    bass: '#34d399',
    violin: '#38bdf8',
    viola: '#818cf8',
    slow_strings: '#93c5fd',
    tremolo_strings: '#7dd3fc',
    pizzicato_strings: '#67e8f9',
    horn: '#f59e0b',
    trumpet: '#fbbf24',
    muted_trumpet: '#fcd34d',
    trombone: '#f97316',
    tuba: '#ea580c',
    brass_section: '#eab308',
    timpani: '#f43f5e',
    percussion: '#fb7185'
};

const CORE_FIVE_IDS = new Set(['piano', 'strings', 'cello', 'pad', 'bass']);

// Singleton AudioContext + SpessaSynth WorkletSynthesizer shared across composition switches
// so the 43.9 MB SoundFont is downloaded and decoded at most once per browser session.
const runtimeSingleton = {
    ctx: null,
    synth: null,
    catalog: null,
    initPromise: null,
    bytesDownloaded: 0,
    initDurationMs: 0,
    ready: false
};

function clamp(v, min, max) {
    return Math.max(min, Math.min(max, v));
}

export function normalizeTrackKey(track) {
    if (!track) return '';
    return String(track).trim().toLowerCase().replace(/-/g, '_').replace(/ /g, '_');
}

export function getTrackColor(trackId) {
    return TRACK_COLORS[normalizeTrackKey(trackId)] || '#29AED2';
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

export function getCatalogTrackList(comp, catalog) {
    const arr = comp && comp.arrangement ? comp.arrangement : {};
    const notes = arr.notes || [];
    const byKey = new Map();

    if (catalog && Array.isArray(catalog.instruments)) {
        for (const inst of catalog.instruments) {
            byKey.set(normalizeTrackKey(inst.trackId), inst);
        }
    }

    const noteStats = new Map();
    for (const n of notes) {
        if (n.pitch < 0) continue;
        const key = normalizeTrackKey(n.track);
        if (!key) continue;
        if (!noteStats.has(key)) {
            noteStats.set(key, {
                count: 0,
                channel: n.channel,
                bank: n.bank ?? 0,
                program: n.program ?? 0
            });
        }
        noteStats.get(key).count++;
    }

    const ordered = [];
    const seen = new Set();

    // Keep canonical catalog order first
    for (const [key, inst] of byKey.entries()) {
        const st = noteStats.get(key);
        if (!st) continue;
        seen.add(key);
        ordered.push({
            id: key,
            name: inst.displayName,
            family: inst.family,
            color: getTrackColor(key),
            bank: st.bank ?? inst.bank ?? 0,
            program: st.program ?? inst.program ?? 0,
            channel: st.channel ?? inst.defaultChannel ?? 0,
            percussion: Boolean(inst.percussion) || st.bank === 128 || st.channel === 9,
            baseTrim: Number(inst.baseTrim ?? 0.48),
            defaultPan: Number(inst.defaultPan ?? 0),
            defaultReverbSend: Number(inst.defaultReverbSend ?? 0.40),
            defaultVolumeDb: Number(inst.defaultVolumeDb ?? -4.5),
            enabled: true,
            noteCount: st.count
        });
    }

    // Fallback for any custom track key not yet in catalog
    for (const [key, st] of noteStats.entries()) {
        if (seen.has(key)) continue;
        ordered.push({
            id: key,
            name: key.replace(/_/g, ' ').replace(/\b\w/g, c => c.toUpperCase()),
            family: st.bank === 128 ? 'percussion' : 'other',
            color: getTrackColor(key),
            bank: st.bank ?? 0,
            program: st.program ?? 0,
            channel: st.channel ?? 0,
            percussion: st.bank === 128 || st.channel === 9,
            baseTrim: 0.48,
            defaultPan: 0,
            defaultReverbSend: 0.4,
            defaultVolumeDb: -4.5,
            enabled: true,
            noteCount: st.count
        });
    }

    return ordered;
}

async function fetchSoundFontWithProgress(url, expectedBytes, onProgress) {
    const response = await fetch(url, { cache: 'force-cache' });
    if (!response.ok) {
        throw new Error(`SoundFont download failed (${response.status} ${response.statusText})`);
    }
    const headerLength = Number(response.headers.get('Content-Length') || 0);
    const totalBytes = headerLength || expectedBytes || 0;

    if (!response.body || typeof response.body.getReader !== 'function') {
        const buffer = await response.arrayBuffer();
        if (onProgress) onProgress(buffer.byteLength, totalBytes || buffer.byteLength);
        return buffer;
    }

    const reader = response.body.getReader();
    const chunks = [];
    let received = 0;

    while (true) {
        const { done, value } = await reader.read();
        if (done) break;
        if (value && value.byteLength > 0) {
            chunks.push(value);
            received += value.byteLength;
            if (onProgress) {
                onProgress(received, totalBytes);
            }
        }
    }

    const merged = new Uint8Array(received);
    let offset = 0;
    for (const chunk of chunks) {
        merged.set(chunk, offset);
        offset += chunk.byteLength;
    }
    return merged.buffer;
}

function updateGlobalMetrics(patch) {
    const prev = window.__darkwoodAudioMetrics || {
        engine: 'CLASSIC_5',
        sf2Requests: 0,
        sf2BytesLoaded: 0,
        initMs: 0,
        workletReady: false,
        fallbackActive: false,
        fallbackReason: null
    };
    window.__darkwoodAudioMetrics = { ...prev, ...patch };
}

export class SymphonicSoundFontEngine {
    constructor({ onStateChange, onTick, onActiveTracksChange, onEngineStatus } = {}) {
        this.state = 'STOPPED';
        this.loop = false;
        this.composition = null;
        this.duration = 0;
        this.currentTime = 0;

        this.onStateChange = onStateChange || (() => {});
        this.onTick = onTick || (() => {});
        this.onActiveTracksChange = onActiveTracksChange || (() => {});
        this.onEngineStatus = onEngineStatus || (() => {});

        this.trackRoutes = new Map();      // normalized trackId -> { channel, bank, program, percussion, spec }
        this.scheduledNotes = [];          // sorted chronological notes with resolved channel
        this.scheduledExpressions = [];    // sorted chronological CC events with resolved channel
        this.activeOffEvents = [];         // pending noteOffs for sounding notes cleanly tracked
        this.nextNoteIdx = 0;
        this.nextExprIdx = 0;
        this.playStartCtxTime = 0;
        this.pauseOffset = 0;
        this.schedulerTimer = null;
        this.rafId = null;
        this.latestTrackSettings = {};
        this.lookaheadSeconds = 0.16;
        this.schedulerIntervalMs = 35;
    }

    static isSupported() {
        const AudioCtx = window.AudioContext || window.webkitAudioContext;
        return Boolean(AudioCtx && typeof AudioWorkletNode !== 'undefined');
    }

    getCatalog() {
        return runtimeSingleton.catalog;
    }

    async ensureCatalogOnly() {
        if (!runtimeSingleton.catalog) {
            runtimeSingleton.catalog = await api.getAudioCatalog();
        }
        return runtimeSingleton.catalog;
    }

    async ensureInitialized() {
        if (!SymphonicSoundFontEngine.isSupported()) {
            throw new Error('Browser AudioWorklet synthesis is unavailable in this environment.');
        }

        if (runtimeSingleton.ready && runtimeSingleton.synth && runtimeSingleton.ctx) {
            if (runtimeSingleton.ctx.state === 'suspended') {
                await runtimeSingleton.ctx.resume();
            }
            return runtimeSingleton;
        }

        if (runtimeSingleton.initPromise) {
            return runtimeSingleton.initPromise;
        }

        const tStart = performance.now();
        runtimeSingleton.initPromise = (async () => {
            try {
                this.emitStatus('loading', 'Fetching orchestral catalog...', 6);
                const catalog = await this.ensureCatalogOnly();

                this.emitStatus('loading', 'Loading SpessaSynth AudioWorklet engine...', 15);
                const { WorkletSynthesizer } = await import(catalog.browserBundleUrl);

                const AudioCtx = window.AudioContext || window.webkitAudioContext;
                const ctx = runtimeSingleton.ctx || new AudioCtx({ latencyHint: 'playback' });
                runtimeSingleton.ctx = ctx;

                if (ctx.state === 'suspended') {
                    await ctx.resume();
                }

                if (!ctx.audioWorklet || typeof ctx.audioWorklet.addModule !== 'function') {
                    throw new Error('AudioContext.audioWorklet is unavailable (requires HTTPS or localhost).');
                }

                await ctx.audioWorklet.addModule(catalog.browserWorkletUrl);

                this.emitStatus('loading', 'Streaming Darkwood Orchestral SoundFont (41.9 MB)...', 24);
                updateGlobalMetrics({
                    engine: 'SYMPHONIC_ORCHESTRA',
                    sf2Requests: ((window.__darkwoodAudioMetrics && window.__darkwoodAudioMetrics.sf2Requests) || 0) + 1
                });

                let lastPct = 24;
                let sf2Buffer = await fetchSoundFontWithProgress(
                    catalog.soundFontUrl,
                    catalog.soundFontBytes,
                    (loaded, total) => {
                        runtimeSingleton.bytesDownloaded = loaded;
                        const mbDone = (loaded / (1024 * 1024)).toFixed(1);
                        const mbTotal = ((total || catalog.soundFontBytes || 43910412) / (1024 * 1024)).toFixed(1);
                        const pct = total > 0
                            ? clamp(Math.round(24 + (loaded / total) * 58), 24, 82)
                            : Math.min(80, lastPct + 2);
                        if (pct >= lastPct + 2 || loaded === total) {
                            lastPct = pct;
                            this.emitStatus(
                                'loading',
                                `Downloading orchestral samples (${mbDone} / ${mbTotal} MB)...`,
                                pct
                            );
                        }
                    }
                );

                this.emitStatus('loading', 'Parsing SoundFont presets in AudioWorklet...', 86);
                const synth = new WorkletSynthesizer(ctx);
                await synth.soundBankManager.addSoundBank(sf2Buffer, 'darkwood-orchestral');
                sf2Buffer = null; // Release main-thread ArrayBuffer immediately after transfer

                await synth.isReady;
                synth.connect(ctx.destination);

                runtimeSingleton.synth = synth;
                runtimeSingleton.initDurationMs = Math.round(performance.now() - tStart);
                runtimeSingleton.ready = true;

                updateGlobalMetrics({
                    engine: 'SYMPHONIC_ORCHESTRA',
                    sf2BytesLoaded: runtimeSingleton.bytesDownloaded || catalog.soundFontBytes,
                    initMs: runtimeSingleton.initDurationMs,
                    workletReady: true,
                    fallbackActive: false,
                    fallbackReason: null
                });

                this.emitStatus(
                    'ready',
                    `Darkwood Orchestral SoundFont ready (${runtimeSingleton.initDurationMs} ms)`,
                    100
                );
                return runtimeSingleton;
            } catch (err) {
                runtimeSingleton.initPromise = null;
                runtimeSingleton.ready = false;
                throw err;
            }
        })();

        return runtimeSingleton.initPromise;
    }

    emitStatus(status, message, progress = null) {
        this.onEngineStatus({
            backend: 'SPESSASYNTH_SF2',
            status,
            message,
            progress
        });
    }

    loadComposition(comp) {
        this.stop();
        this.composition = comp;
        this.duration = comp ? (comp.durationSeconds || comp.arrangement?.durationSeconds || 0) : 0;
        this.pauseOffset = 0;
        this.currentTime = 0;
        this._buildRoutingTable();
    }

    _buildRoutingTable() {
        this.trackRoutes.clear();
        this.scheduledNotes = [];
        this.scheduledExpressions = [];
        if (!this.composition || !this.composition.arrangement) return;

        const arr = this.composition.arrangement;
        const notes = arr.notes || [];
        const catalogList = getCatalogTrackList(this.composition, runtimeSingleton.catalog);
        const specByTrack = new Map(catalogList.map(item => [item.id, item]));

        // Reserve channel 9 strictly for Bank 128 percussion; distribute melodic tracks onto channels 0..8, 10..15.
        const melodicPool = [0, 1, 2, 3, 4, 5, 6, 7, 8, 10, 11, 12, 13, 14, 15];
        const usedMelodic = new Set();

        for (const spec of catalogList) {
            if (spec.percussion || spec.bank === 128) {
                this.trackRoutes.set(spec.id, {
                    trackId: spec.id,
                    channel: 9,
                    bank: 128,
                    program: spec.program ?? 48,
                    percussion: true,
                    spec
                });
                continue;
            }
            let ch = spec.channel;
            if (ch === 9 || ch < 0 || ch > 15 || usedMelodic.has(ch)) {
                ch = melodicPool.find(candidate => !usedMelodic.has(candidate));
                if (ch === undefined) {
                    ch = 0;
                }
            }
            usedMelodic.add(ch);
            this.trackRoutes.set(spec.id, {
                trackId: spec.id,
                channel: ch,
                bank: spec.bank ?? 0,
                program: spec.program ?? 48,
                percussion: false,
                spec
            });
        }

        const routeByOrigChannel = new Map();
        for (const r of this.trackRoutes.values()) {
            if (!routeByOrigChannel.has(r.spec.channel)) {
                routeByOrigChannel.set(r.spec.channel, r.channel);
            }
        }

        const sortedNotes = [];
        for (const n of notes) {
            if (n.pitch < 0) continue;
            const key = normalizeTrackKey(n.track);
            let route = this.trackRoutes.get(key);
            if (!route) {
                route = {
                    trackId: key,
                    channel: n.bank === 128 || n.channel === 9 ? 9 : clamp(n.channel ?? 0, 0, 15),
                    bank: n.bank ?? 0,
                    program: n.program ?? 0,
                    percussion: n.bank === 128 || n.channel === 9,
                    spec: specByTrack.get(key) || {
                        id: key,
                        name: key,
                        baseTrim: 0.48,
                        defaultPan: 0,
                        defaultReverbSend: 0.4,
                        defaultVolumeDb: -4.5
                    }
                };
                this.trackRoutes.set(key, route);
            }
            sortedNotes.push({
                trackId: key,
                channel: route.channel,
                pitch: clamp(Math.round(n.pitch), 0, 127),
                velocity: clamp(Math.round(n.velocity || 72), 1, 127),
                startSeconds: Math.max(0, Number(n.startSeconds || 0)),
                durationSeconds: Math.max(0.05, Number(n.durationSeconds || 0.25))
            });
        }
        sortedNotes.sort((a, b) => a.startSeconds - b.startSeconds);
        this.scheduledNotes = sortedNotes;

        const bpm = Math.max(30, this.composition.bpm || 82);
        const secondsPerTick = 60.0 / (bpm * 480.0);
        const exprOut = [];
        const exprs = arr.expressionEvents || [];
        for (const evt of exprs) {
            const key = normalizeTrackKey(evt.track);
            const route = this.trackRoutes.get(key);
            const targetChannel = route
                ? route.channel
                : (routeByOrigChannel.get(evt.channel) ?? clamp(evt.channel ?? 0, 0, 15));
            exprOut.push({
                channel: targetChannel,
                controller: evt.controller,
                value: clamp(Math.round(evt.value ?? 0), 0, 127),
                timeSec: Math.max(0, Number(evt.tick || 0) * secondsPerTick)
            });
        }
        exprOut.sort((a, b) => a.timeSec - b.timeSec);
        this.scheduledExpressions = exprOut;
    }

    _configureSynthChannels(trackSettings) {
        const synth = runtimeSingleton.synth;
        if (!synth) return;

        this.latestTrackSettings = trackSettings || this.latestTrackSettings || {};

        for (const route of this.trackRoutes.values()) {
            const ch = route.channel;
            // Bank select & program change (Channel 9 stays on Bank 128 percussion inside SpessaSynth)
            if (!route.percussion) {
                synth.controllerChange(ch, 0, clamp(route.bank, 0, 127));
                synth.controllerChange(ch, 32, 0);
            }
            synth.programChange(ch, clamp(route.program, 0, 127));

            const panVal = clamp(Math.round(((route.spec.defaultPan || 0) * 0.5 + 0.5) * 127), 0, 127);
            const revVal = clamp(Math.round((route.spec.defaultReverbSend ?? 0.4) * 127), 0, 127);
            synth.controllerChange(ch, 10, panVal);
            synth.controllerChange(ch, 91, revVal);
            synth.controllerChange(ch, 11, 100);
            synth.controllerChange(ch, 1, 0);
            synth.controllerChange(ch, 64, 0);
        }

        this.applyMixerStates(this.latestTrackSettings);
    }

    applyMixerStates(trackSettings) {
        this.latestTrackSettings = trackSettings || this.latestTrackSettings || {};
        const synth = runtimeSingleton.synth;
        if (!synth || this.trackRoutes.size === 0) return;

        const settings = this.latestTrackSettings;
        const anySolo = Object.values(settings).some(s => Boolean(s && s.solo));

        for (const route of this.trackRoutes.values()) {
            const s = settings[route.trackId] || {
                muted: false,
                solo: false,
                volumeDb: route.spec.defaultVolumeDb ?? -4.5
            };
            const active = anySolo ? (Boolean(s.solo) && !Boolean(s.muted)) : !Boolean(s.muted);
            let cc7 = 0;
            if (active) {
                const db = Number.isFinite(s.volumeDb) ? s.volumeDb : -4.5;
                if (db <= -55) {
                    cc7 = 0;
                } else {
                    const trimRatio = clamp((route.spec.baseTrim || 0.48) / 0.48, 0.72, 1.30);
                    const trimDb = 20 * Math.log10(trimRatio);
                    const normalized = 104 * Math.pow(10, (db + trimDb) / 40);
                    cc7 = clamp(Math.round(normalized), 1, 127);
                }
            }
            synth.controllerChange(route.channel, 7, cc7);
        }
    }

    async play(trackSettings, startOffsetSec = null) {
        if (!this.composition) return;
        await this.ensureInitialized();

        const ctx = runtimeSingleton.ctx;
        if (ctx.state === 'suspended') {
            await ctx.resume();
        }

        this._clearTimers();
        if (runtimeSingleton.synth) {
            runtimeSingleton.synth.stopAll(true);
        }
        this.activeOffEvents = [];

        if (this.scheduledNotes.length === 0) {
            this._buildRoutingTable();
        }

        const offset = startOffsetSec !== null ? clamp(startOffsetSec, 0, this.duration) : this.pauseOffset;
        this._configureSynthChannels(trackSettings);
        this._restoreExpressionAtTime(offset);

        this.nextNoteIdx = this._lowerBoundTime(this.scheduledNotes, offset, n => n.startSeconds);
        this.nextExprIdx = this._lowerBoundTime(this.scheduledExpressions, offset, e => e.timeSec);

        // Give Worklet 40 ms clean scheduling headroom before initial notes trigger
        this.playStartCtxTime = ctx.currentTime + 0.04 - offset;
        this.currentTime = offset;

        this.state = 'PLAYING';
        this.onStateChange('PLAYING');

        this._scheduleAhead();
        this.schedulerTimer = window.setInterval(() => this._scheduleAhead(), this.schedulerIntervalMs);
        this._startRafLoop();
    }

    pause() {
        if (this.state !== 'PLAYING') return;
        this.pauseOffset = this._getCurrentPlayTime();
        this.currentTime = this.pauseOffset;
        this._clearTimers();
        this._releaseAllVoices(false);
        this.state = 'PAUSED';
        this.onStateChange('PAUSED');
        this.onTick(this.currentTime, this.duration, []);
        this.onActiveTracksChange(new Set());
    }

    async resume(trackSettings) {
        if (this.state !== 'PAUSED') return;
        await this.play(trackSettings || this.latestTrackSettings, this.pauseOffset);
    }

    stop() {
        this._clearTimers();
        this._releaseAllVoices(true);
        this.pauseOffset = 0;
        this.currentTime = 0;
        if (this.state !== 'STOPPED') {
            this.state = 'STOPPED';
            this.onStateChange('STOPPED');
        }
        this.onTick(0, this.duration, []);
        this.onActiveTracksChange(new Set());
    }

    async seek(seconds, trackSettings) {
        const clamped = clamp(seconds, 0, this.duration || 0);
        const wasPlaying = this.state === 'PLAYING';
        const wasPaused = this.state === 'PAUSED';

        this._clearTimers();
        this._releaseAllVoices(true);
        this.pauseOffset = clamped;
        this.currentTime = clamped;
        this.onTick(clamped, this.duration, []);

        if (wasPlaying) {
            await this.play(trackSettings || this.latestTrackSettings, clamped);
        } else if (wasPaused) {
            this.onActiveTracksChange(new Set());
        }
    }

    setLoop(enabled) {
        this.loop = Boolean(enabled);
    }

    _lowerBoundTime(list, targetSec, getter) {
        let lo = 0;
        let hi = list.length;
        while (lo < hi) {
            const mid = (lo + hi) >> 1;
            if (getter(list[mid]) < targetSec - 0.005) {
                lo = mid + 1;
            } else {
                hi = mid;
            }
        }
        return lo;
    }

    _restoreExpressionAtTime(offsetSec) {
        const synth = runtimeSingleton.synth;
        if (!synth) return;
        const latest = new Map();
        for (const evt of this.scheduledExpressions) {
            if (evt.timeSec > offsetSec) break;
            latest.set(`${evt.channel}:${evt.controller}`, evt.value);
        }
        for (const [k, val] of latest.entries()) {
            const [chStr, ccStr] = k.split(':');
            synth.controllerChange(Number(chStr), Number(ccStr), val);
        }
    }

    _scheduleAhead() {
        if (this.state !== 'PLAYING' || !runtimeSingleton.ctx || !runtimeSingleton.synth) return;

        const ctx = runtimeSingleton.ctx;
        const synth = runtimeSingleton.synth;
        const now = ctx.currentTime;
        const songPos = now - this.playStartCtxTime;
        const horizonSongSec = songPos + this.lookaheadSeconds;

        // Dispatch pending noteOffs cleanly before advancing new notes
        while (this.activeOffEvents.length > 0 && this.activeOffEvents[0].offSongSec <= horizonSongSec) {
            const off = this.activeOffEvents.shift();
            const whenCtx = Math.max(now, this.playStartCtxTime + off.offSongSec);
            synth.noteOff(off.channel, off.pitch, { time: whenCtx });
        }

        while (
            this.nextExprIdx < this.scheduledExpressions.length &&
            this.scheduledExpressions[this.nextExprIdx].timeSec <= horizonSongSec
        ) {
            const evt = this.scheduledExpressions[this.nextExprIdx++];
            const whenCtx = Math.max(now, this.playStartCtxTime + evt.timeSec);
            synth.controllerChange(evt.channel, evt.controller, evt.value, { time: whenCtx });
        }

        while (
            this.nextNoteIdx < this.scheduledNotes.length &&
            this.scheduledNotes[this.nextNoteIdx].startSeconds <= horizonSongSec
        ) {
            const note = this.scheduledNotes[this.nextNoteIdx++];
            if (note.startSeconds < songPos - 0.08) {
                continue;
            }
            const onCtx = Math.max(now, this.playStartCtxTime + note.startSeconds);
            const offSongSec = Math.min(this.duration + 0.35, note.startSeconds + note.durationSeconds);

            synth.noteOn(note.channel, note.pitch, note.velocity, { time: onCtx });

            // Insert ordered by offSongSec so noteOff queue stays sorted
            const entry = { channel: note.channel, pitch: note.pitch, offSongSec };
            let insertAt = this.activeOffEvents.length;
            while (insertAt > 0 && this.activeOffEvents[insertAt - 1].offSongSec > offSongSec) {
                insertAt--;
            }
            this.activeOffEvents.splice(insertAt, 0, entry);
        }

        if (this.duration > 0 && songPos >= this.duration + 0.08) {
            if (this.loop) {
                this._releaseAllVoices(false);
                this.nextNoteIdx = 0;
                this.nextExprIdx = 0;
                this._configureSynthChannels(this.latestTrackSettings);
                this.playStartCtxTime = ctx.currentTime + 0.03;
                this.pauseOffset = 0;
                this.currentTime = 0;
            } else {
                this.stop();
            }
        }
    }

    _releaseAllVoices(force) {
        this.activeOffEvents = [];
        if (runtimeSingleton.synth) {
            try {
                runtimeSingleton.synth.stopAll(Boolean(force));
            } catch (_) {
                // Ignore if AudioWorklet has already torn down
            }
        }
    }

    _getCurrentPlayTime() {
        if (this.state !== 'PLAYING' || !runtimeSingleton.ctx) {
            return this.pauseOffset;
        }
        const elapsed = runtimeSingleton.ctx.currentTime - this.playStartCtxTime;
        return clamp(elapsed, 0, this.duration || 0);
    }

    _startRafLoop() {
        const tick = () => {
            if (this.state !== 'PLAYING') return;
            const t = this._getCurrentPlayTime();
            this.currentTime = t;

            const activeNotes = [];
            const active = new Set();
            for (let i = 0; i < this.scheduledNotes.length; i++) {
                const n = this.scheduledNotes[i];
                if (n.startSeconds <= t && t <= n.startSeconds + n.durationSeconds) {
                    activeNotes.push({ track: n.trackId, pitch: n.pitch, startSeconds: n.startSeconds, durationSeconds: n.durationSeconds });
                    active.add(n.trackId);
                }
            }
            this.onTick(t, this.duration, activeNotes);
            this.onActiveTracksChange(active);
            this.rafId = window.requestAnimationFrame(tick);
        };
        this.rafId = window.requestAnimationFrame(tick);
    }

    _clearTimers() {
        if (this.schedulerTimer !== null) {
            window.clearInterval(this.schedulerTimer);
            this.schedulerTimer = null;
        }
        if (this.rafId !== null) {
            window.cancelAnimationFrame(this.rafId);
            this.rafId = null;
        }
    }
}
