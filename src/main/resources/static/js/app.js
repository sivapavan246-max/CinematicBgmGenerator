import { api, getToken, setToken } from './api.js';
import {
    CinematicAudioEngine,
    CLASSIC_TRACK_META,
    getActiveTrackMeta,
    getTrackColor,
    isSymphonicComposition,
    normalizeTrackKey
} from './audio.js';

const TRACK_META = CLASSIC_TRACK_META.map(t => ({
    id: t.id,
    label: t.id === 'piano' ? 'Piano' : t.name,
    color: t.color
}));

const VALID_NOTE_MAP = {
    'C': 0, 'B#': 0, 'C#': 1, 'DB': 1, 'D': 2, 'D#': 3, 'EB': 3,
    'E': 4, 'FB': 4, 'F': 5, 'E#': 5, 'F#': 6, 'GB': 6, 'G': 7,
    'G#': 8, 'AB': 8, 'A': 9, 'A#': 10, 'BB': 10, 'B': 11, 'CB': 11
};

const NOTE_TOKEN_REGEX = /^([A-Ga-g])([#\u266FbB\u266D\u266E])?([0-9]+)?$/;
const LETTERS = ['C', 'D', 'E', 'F', 'G', 'A', 'B'];
const LETTER_BASE_PCS = { C: 0, D: 2, E: 4, F: 5, G: 7, A: 9, B: 11 };
const CHROMATIC_FLAT_DISPLAY = ['C', 'D♭', 'D', 'E♭', 'E', 'F', 'G♭', 'G', 'A♭', 'A', 'B♭', 'B'];
const CHROMATIC_SHARP_DISPLAY = ['C', 'C#', 'D', 'D#', 'E', 'F', 'F#', 'G', 'G#', 'A', 'A#', 'B'];
const SCALE_INTERVALS = {
    MAJOR: [0, 2, 4, 5, 7, 9, 11],
    MINOR: [0, 2, 3, 5, 7, 8, 10],
    HARMONIC_MINOR: [0, 2, 3, 5, 7, 8, 11],
    DORIAN: [0, 2, 3, 5, 7, 9, 10],
    PHRYGIAN: [0, 1, 3, 5, 7, 8, 10],
    LYDIAN: [0, 2, 4, 6, 7, 9, 11],
    MIXOLYDIAN: [0, 2, 4, 5, 7, 9, 10],
    PENTATONIC_MAJOR: [0, 2, 4, 7, 9],
    PENTATONIC_MINOR: [0, 3, 5, 7, 10]
};

function normalizeNoteLookupKey(raw) {
    if (!raw || typeof raw !== 'string') return null;
    const match = raw.trim().match(NOTE_TOKEN_REGEX);
    if (!match) return null;
    const letter = match[1].toUpperCase();
    const acc = match[2];
    if (!acc || acc === '\u266E') return letter;
    if (acc === '#' || acc === '\u266F') return `${letter}#`;
    return `${letter}B`;
}

function buildScalePool(rootKey, scaleId) {
    const keyMatch = rootKey && rootKey.trim().match(NOTE_TOKEN_REGEX);
    if (!keyMatch) return null;
    const lookupKey = normalizeNoteLookupKey(rootKey);
    const rootPc = VALID_NOTE_MAP[lookupKey];
    if (rootPc === undefined) return null;

    const intervals = SCALE_INTERVALS[scaleId] || SCALE_INTERVALS.MAJOR;
    const preferFlats = rootKey.includes('♭') || rootKey.includes('b') ||
        rootKey === 'F' || (rootKey === 'C' && (scaleId === 'MINOR' || scaleId === 'HARMONIC_MINOR' || scaleId === 'DORIAN' || scaleId === 'PHRYGIAN')) ||
        (rootKey === 'G' && (scaleId === 'MINOR' || scaleId === 'HARMONIC_MINOR' || scaleId === 'DORIAN' || scaleId === 'PHRYGIAN')) ||
        (rootKey === 'D' && (scaleId === 'MINOR' || scaleId === 'HARMONIC_MINOR' || scaleId === 'PHRYGIAN'));

    let scaleNotes;
    if (intervals.length === 7) {
        const rootLetterIdx = LETTERS.indexOf(keyMatch[1].toUpperCase());
        scaleNotes = intervals.map((semis, deg) => {
            const targetPc = (rootPc + semis) % 12;
            const letter = LETTERS[(rootLetterIdx + deg) % 7];
            const naturalPc = LETTER_BASE_PCS[letter];
            let diff = targetPc - naturalPc;
            if (diff > 6) diff -= 12;
            if (diff < -6) diff += 12;
            if (diff === 0) return letter;
            if (diff === -1) return `${letter}♭`;
            if (diff === 1) return `${letter}#`;
            return (preferFlats ? CHROMATIC_FLAT_DISPLAY : CHROMATIC_SHARP_DISPLAY)[targetPc];
        });
    } else {
        const chromatic = preferFlats ? CHROMATIC_FLAT_DISPLAY : CHROMATIC_SHARP_DISPLAY;
        scaleNotes = intervals.map(semis => chromatic[(rootPc + semis) % 12]);
    }

    const pool = [];
    for (let i = 0; i < 12; i++) {
        pool.push(scaleNotes[i % scaleNotes.length]);
    }
    return pool.join(' ');
}

const state = {
    user: null,
    history: [],
    historyFilterMode: 'ALL',
    batch: [],
    batchFilterMode: 'ALL',
    batchRequested: 0,
    batchExhausted: false,
    batchSimilaritySummary: null,
    batchCloseWarnings: [],
    compareIds: new Set(),
    comparisonData: null,
    activeComp: null,
    activeNotesNow: [],
    currentTimeSec: 0,
    pianoRollRects: [],
    directorPlans: [],
    appliedDirectorPlan: null,
    renderedAudioObjectUrl: null,
    refineTargetComp: null
};

const els = {
    btnOpenAuth: document.getElementById('btn-open-auth'),
    btnLogout: document.getElementById('btn-logout'),
    authUserPill: document.getElementById('auth-user-pill'),
    authUsernameLabel: document.getElementById('auth-username-label'),
    btnHistoryToggle: document.getElementById('btn-history-toggle'),
    historyCountBadge: document.getElementById('history-count-badge'),
    authHint: document.getElementById('auth-hint'),

    inputScene: document.getElementById('input-scene'),
    inputInterpretations: document.getElementById('input-interpretations'),
    btnDirectorPlan: document.getElementById('btn-director-plan'),
    directorError: document.getElementById('director-error'),
    directorPlansList: document.getElementById('director-plans-list'),

    generateForm: document.getElementById('generate-form'),
    inputTitle: document.getElementById('input-title'),
    selectMusicalKey: document.getElementById('select-musical-key'),
    selectMusicalScale: document.getElementById('select-musical-scale'),
    inputNotes: document.getElementById('input-notes'),
    notesValidationPill: document.getElementById('notes-validation-pill'),
    inputBpmRange: document.getElementById('input-bpm-range'),
    inputBpm: document.getElementById('input-bpm'),
    bpmReadout: document.getElementById('bpm-readout'),
    inputBars: document.getElementById('input-bars'),
    inputMood: document.getElementById('input-mood'),
    inputCount: document.getElementById('input-count'),
    inputMotifEnabled: document.getElementById('input-motif-enabled'),
    motifOptions: document.getElementById('motif-options'),
    inputMotifLength: document.getElementById('input-motif-length'),
    inputMotifVariation: document.getElementById('input-motif-variation'),
    inputAddStrings: document.getElementById('input-add-strings'),
    inputAddCello: document.getElementById('input-add-cello'),
    inputAddPads: document.getElementById('input-add-pads'),
    inputAddBass: document.getElementById('input-add-bass'),
    inputOrchestrationMode: document.getElementById('input-orchestration-mode'),
    formError: document.getElementById('form-error'),
    btnGenerate: document.getElementById('btn-generate'),
    generationProgress: document.getElementById('generation-progress'),
    generationProgressLabel: document.getElementById('generation-progress-label'),
    generationProgressPct: document.getElementById('generation-progress-pct'),
    generationProgressFill: document.getElementById('generation-progress-fill'),

    emptyStage: document.getElementById('empty-stage'),
    activeStage: document.getElementById('active-stage'),
    batchBar: document.getElementById('batch-bar'),
    batchCountBadge: document.getElementById('batch-count-badge'),
    batchQuickTabs: document.getElementById('batch-quick-tabs'),
    btnCompareSelected: document.getElementById('btn-compare-selected'),
    batchSimilarityBanner: document.getElementById('batch-similarity-banner'),
    batchFilter: document.getElementById('batch-filter'),
    batchPills: document.getElementById('batch-pills'),

    comparisonPanel: document.getElementById('comparison-panel'),
    btnCloseCompare: document.getElementById('btn-close-compare'),
    compareDifferences: document.getElementById('compare-differences'),
    compareSimilarWarn: document.getElementById('compare-similar-warn'),
    compareGrid: document.getElementById('compare-grid'),

    cueTitle: document.getElementById('cue-title'),
    cueMoodBadge: document.getElementById('cue-mood-badge'),
    cueModeBadge: document.getElementById('cue-mode-badge'),
    cueScaleBadge: document.getElementById('cue-scale-badge'),
    cueVariationLabel: document.getElementById('cue-variation-label'),
    cueSelectedBadge: document.getElementById('cue-selected-badge'),
    cueParentBadge: document.getElementById('cue-parent-badge'),
    btnCueFavourite: document.getElementById('btn-cue-favourite'),
    btnCueSelect: document.getElementById('btn-cue-select'),
    btnCueRefine: document.getElementById('btn-cue-refine'),
    statBpm: document.getElementById('stat-bpm'),
    statBars: document.getElementById('stat-bars'),
    statDuration: document.getElementById('stat-duration'),
    statNotes: document.getElementById('stat-notes'),
    statStem: document.getElementById('stat-stem'),
    btnExportMidi: document.getElementById('btn-export-midi'),
    btnExportXml: document.getElementById('btn-export-xml'),
    btnExportWav: document.getElementById('btn-export-wav'),
    btnExportMp3: document.getElementById('btn-export-mp3'),

    inputFxReverb: document.getElementById('input-fx-reverb'),
    inputFxRoom: document.getElementById('input-fx-room'),
    inputFxGain: document.getElementById('input-fx-gain'),
    fxReverbVal: document.getElementById('fx-reverb-val'),
    fxRoomVal: document.getElementById('fx-room-val'),
    fxGainVal: document.getElementById('fx-gain-val'),
    audioRenderProgress: document.getElementById('audio-render-progress'),
    audioRenderStage: document.getElementById('audio-render-stage'),
    audioRenderPct: document.getElementById('audio-render-pct'),
    audioRenderFill: document.getElementById('audio-render-fill'),
    audioRenderError: document.getElementById('audio-render-error'),
    audioRenderedPreview: document.getElementById('audio-rendered-preview'),
    audioRenderedLabel: document.getElementById('audio-rendered-label'),
    audioRenderedPlayer: document.getElementById('audio-rendered-player'),

    btnPlay: document.getElementById('btn-play'),
    btnPause: document.getElementById('btn-pause'),
    btnResume: document.getElementById('btn-resume'),
    btnStop: document.getElementById('btn-stop'),
    chkLoop: document.getElementById('chk-loop'),
    playbackStateBadge: document.getElementById('playback-state-badge'),
    playbackPosition: document.getElementById('playback-position'),
    playbackScrubber: document.getElementById('playback-scrubber'),
    symphonicEngineBar: document.getElementById('symphonic-engine-bar'),
    sf2EnginePill: document.getElementById('sf2-engine-pill'),
    sf2StatusText: document.getElementById('sf2-status-text'),
    sf2ProgressWrap: document.getElementById('sf2-progress-wrap'),
    sf2ProgressPct: document.getElementById('sf2-progress-pct'),
    sf2ProgressFill: document.getElementById('sf2-progress-fill'),
    sf2ErrorBox: document.getElementById('sf2-error-box'),
    mixerGrid: document.getElementById('mixer-grid'),

    motifStrip: document.getElementById('motif-strip'),
    chordsStrip: document.getElementById('chords-strip'),
    pianoRollTitle: document.getElementById('piano-roll-title'),
    pianoRollLegend: document.getElementById('piano-roll-legend'),
    canvas: document.getElementById('piano-roll-canvas'),
    canvasTooltip: document.getElementById('piano-roll-tooltip'),

    filterTrack: document.getElementById('filter-track'),
    filterBar: document.getElementById('filter-bar'),
    notesTableBody: document.getElementById('notes-table-body'),

    historyDrawer: document.getElementById('history-drawer'),
    drawerBackdrop: document.getElementById('drawer-backdrop'),
    btnCloseHistory: document.getElementById('btn-close-history'),
    historyFilterTabs: document.getElementById('history-filter-tabs'),
    historySearch: document.getElementById('history-search'),
    historyList: document.getElementById('history-list'),

    refineModal: document.getElementById('refine-modal'),
    btnCloseRefine: document.getElementById('btn-close-refine'),
    btnCancelRefine: document.getElementById('btn-cancel-refine'),
    refineForm: document.getElementById('refine-form'),
    refineParentLabel: document.getElementById('refine-parent-label'),
    refineTitle: document.getElementById('refine-title'),
    refinePreset: document.getElementById('refine-preset'),
    refineEnergy: document.getElementById('refine-energy'),
    refineEnergyVal: document.getElementById('refine-energy-val'),
    refineTempo: document.getElementById('refine-tempo'),
    refineTempoVal: document.getElementById('refine-tempo-val'),
    refineCount: document.getElementById('refine-count'),
    refineStrings: document.getElementById('refine-strings'),
    refineCello: document.getElementById('refine-cello'),
    refinePads: document.getElementById('refine-pads'),
    refineBass: document.getElementById('refine-bass'),
    refineNote: document.getElementById('refine-note'),
    refineError: document.getElementById('refine-error'),
    btnSubmitRefine: document.getElementById('btn-submit-refine'),

    authModal: document.getElementById('auth-modal'),
    btnCloseAuth: document.getElementById('btn-close-auth'),
    tabLogin: document.getElementById('tab-login'),
    tabRegister: document.getElementById('tab-register'),
    loginForm: document.getElementById('login-form'),
    registerForm: document.getElementById('register-form'),
    loginIdentifier: document.getElementById('login-identifier'),
    loginPassword: document.getElementById('login-password'),
    loginError: document.getElementById('login-error'),
    regUsername: document.getElementById('reg-username'),
    regEmail: document.getElementById('reg-email'),
    regPassword: document.getElementById('reg-password'),
    registerError: document.getElementById('register-error'),
    toastContainer: document.getElementById('toast-container')
};

const audio = new CinematicAudioEngine({
    onStateChange: updateTransportButtons,
    onTick: handlePlaybackTick,
    onEngineStatus: handleAudioEngineStatus
});

function handleAudioEngineStatus(info) {
    if (!els.symphonicEngineBar) return;
    if (!info || info.status === 'classic') {
        els.symphonicEngineBar.classList.add('hidden');
        if (els.sf2ProgressWrap) els.sf2ProgressWrap.classList.add('hidden');
        if (els.sf2ErrorBox) els.sf2ErrorBox.classList.add('hidden');
        return;
    }

    els.symphonicEngineBar.classList.remove('hidden');
    if (els.sf2EnginePill) {
        els.sf2EnginePill.textContent = info.backend === 'SPESSASYNTH_SF2'
            ? 'SpessaSynth SF2'
            : (info.backend === 'TONE_JS_FALLBACK' ? 'Tone.js Fallback' : 'Tone.js');
        els.sf2EnginePill.className = `state-pill ${
            info.status === 'ready' ? 'playing' : (info.status === 'loading' ? 'paused' : '')
        }`;
    }
    if (els.sf2StatusText) {
        els.sf2StatusText.textContent = info.message || '';
    }
    if (els.sf2ProgressWrap) {
        if (info.status === 'loading' && info.progress !== null && info.progress !== undefined) {
            els.sf2ProgressWrap.classList.remove('hidden');
            if (els.sf2ProgressPct) els.sf2ProgressPct.textContent = `${info.progress}%`;
            if (els.sf2ProgressFill) els.sf2ProgressFill.style.width = `${info.progress}%`;
        } else {
            els.sf2ProgressWrap.classList.add('hidden');
        }
    }
    if (els.sf2ErrorBox) {
        if (info.status === 'fallback') {
            els.sf2ErrorBox.textContent = info.message || 'SoundFont unavailable; falling back to Tone.js synth.';
            els.sf2ErrorBox.classList.remove('hidden');
        } else {
            els.sf2ErrorBox.classList.add('hidden');
            els.sf2ErrorBox.textContent = '';
        }
    }
}

function showToast(message, isError = false) {
    const div = document.createElement('div');
    div.className = `toast ${isError ? 'error' : ''}`;
    div.textContent = message;
    els.toastContainer.appendChild(div);
    setTimeout(() => div.remove(), 4200);
}

function showErrorBox(el, message) {
    if (!message) {
        el.classList.add('hidden');
        el.textContent = '';
    } else {
        el.textContent = message;
        el.classList.remove('hidden');
    }
}

// ---------------- AUTH ----------------

async function restoreSession() {
    if (!getToken()) {
        renderAuthState();
        return;
    }
    try {
        const user = await api.me();
        state.user = user;
        renderAuthState();
        await refreshHistory();
    } catch (_) {
        setToken(null);
        state.user = null;
        renderAuthState();
    }
}

function renderAuthState() {
    const loggedIn = Boolean(state.user);
    els.btnOpenAuth.classList.toggle('hidden', loggedIn);
    els.authUserPill.classList.toggle('hidden', !loggedIn);
    els.btnHistoryToggle.classList.toggle('hidden', !loggedIn);
    els.authHint.classList.toggle('hidden', loggedIn);
    if (loggedIn) {
        els.authUsernameLabel.textContent = state.user.username;
    }
}

function openAuthModal(mode = 'login') {
    switchAuthTab(mode);
    showErrorBox(els.loginError, '');
    showErrorBox(els.registerError, '');
    els.authModal.classList.remove('hidden');
}

function closeAuthModal() {
    els.authModal.classList.add('hidden');
}

function switchAuthTab(mode) {
    const isLogin = mode === 'login';
    els.tabLogin.classList.toggle('active', isLogin);
    els.tabRegister.classList.toggle('active', !isLogin);
    els.loginForm.classList.toggle('hidden', !isLogin);
    els.registerForm.classList.toggle('hidden', isLogin);
    document.getElementById('auth-modal-title').textContent =
        isLogin ? 'Sign In to Studio' : 'Create Studio Account';
}

// ---------------- VALIDATION ----------------

function validateNotesLive() {
    const raw = els.inputNotes.value.trim();
    const tokens = raw ? raw.split(/[\s,]+/) : [];
    const pcs = new Set();
    let invalidNote = null;

    for (const t of tokens) {
        const cleaned = normalizeNoteLookupKey(t);
        if (!cleaned || !(cleaned in VALID_NOTE_MAP)) {
            invalidNote = t;
            break;
        }
        pcs.add(VALID_NOTE_MAP[cleaned]);
    }

    if (invalidNote) {
        els.notesValidationPill.textContent = `Unknown note: ${invalidNote}`;
        els.notesValidationPill.className = 'validation-pill invalid';
        return { valid: false, message: `Unknown note name: "${invalidNote}".` };
    }
    if (tokens.length !== 12) {
        els.notesValidationPill.textContent = `${tokens.length}/12 notes`;
        els.notesValidationPill.className = 'validation-pill invalid';
        return { valid: false, message: `Please enter exactly 12 note names (currently ${tokens.length}).` };
    }
    if (pcs.size < 4) {
        els.notesValidationPill.textContent = `12/12 • ${pcs.size} pitch classes (need 4+)`;
        els.notesValidationPill.className = 'validation-pill invalid';
        return { valid: false, message: 'Please provide at least 4 distinct pitch classes.' };
    }

    els.notesValidationPill.textContent = `12/12 • ${pcs.size} pitch classes`;
    els.notesValidationPill.className = 'validation-pill valid';
    return { valid: true };
}

function validateGenerationForm() {
    const noteCheck = validateNotesLive();
    if (!noteCheck.valid) return noteCheck.message;

    const bpm = Number(els.inputBpm.value);
    if (!Number.isInteger(bpm) || bpm < 30 || bpm > 240) {
        return 'BPM must be an integer between 30 and 240.';
    }
    const bars = Number(els.inputBars.value);
    if (!Number.isInteger(bars) || bars < 4 || bars > 32) {
        return 'Bars must be an integer between 4 and 32.';
    }
    const count = Number(els.inputCount.value);
    if (!Number.isInteger(count) || count < 1 || count > 100) {
        return 'Compositions count must be an integer between 1 and 100.';
    }
    const motifLen = Number(els.inputMotifLength.value);
    if (!Number.isInteger(motifLen) || motifLen < 1 || motifLen > 8) {
        return 'Motif length must be between 1 and 8.';
    }
    return null;
}

// ---------------- COMPOSITION RENDERING ----------------

function renderBatchBar() {
    if (!state.batch || state.batch.length === 0) {
        els.batchBar.classList.add('hidden');
        els.batchPills.innerHTML = '';
        return;
    }
    els.batchBar.classList.remove('hidden');

    const requested = state.batchRequested || state.batch.length;
    const created = state.batch.length;
    if (state.batchExhausted || created < requested) {
        els.batchCountBadge.textContent = `${created} / ${requested} generated (limit reached)`;
        els.batchCountBadge.classList.add('badge-warn');
    } else {
        els.batchCountBadge.textContent = `${created} / ${requested} generated`;
        els.batchCountBadge.classList.remove('badge-warn');
    }

    const q = (els.batchFilter ? els.batchFilter.value.trim().toLowerCase() : '');
    if (els.btnCompareSelected) {
        els.btnCompareSelected.textContent = `Compare Selected (${state.compareIds.size})`;
        els.btnCompareSelected.disabled = state.batch.length < 2 && state.compareIds.size < 2;
    }
    if (els.batchSimilarityBanner) {
        if (state.batchSimilaritySummary) {
            const extraWarn = state.batchCloseWarnings && state.batchCloseWarnings.length
                ? ' • Note: ' + state.batchCloseWarnings[0]
                : '';
            els.batchSimilarityBanner.textContent = state.batchSimilaritySummary + extraWarn;
            els.batchSimilarityBanner.classList.remove('hidden');
        } else {
            els.batchSimilarityBanner.classList.add('hidden');
            els.batchSimilarityBanner.textContent = '';
        }
    }

    els.batchPills.innerHTML = '';
    const fragment = document.createDocumentFragment();

    state.batch.forEach((comp, idx) => {
        const displayIndex = idx + 1;
        if (state.batchFilterMode === 'FAVOURITES' && !comp.favourite) return;
        if (state.batchFilterMode === 'SELECTED' && !comp.selected) return;
        if (q) {
            const haystack = `#${displayIndex} ${comp.title} ${comp.stem} ${comp.mood} ${comp.variationLabel || ''} ${comp.orchestrationSummary || ''}`.toLowerCase();
            if (!haystack.includes(q)) return;
        }

        const isSelected = Boolean(state.activeComp && state.activeComp.id === comp.id);
        const isPlaying = isSelected && audio.state === 'PLAYING';
        const isPaused = isSelected && audio.state === 'PAUSED';
        const inCompare = state.compareIds.has(comp.id);

        const row = document.createElement('div');
        row.className = `batch-item ${isSelected ? 'active' : ''} ${comp.selected ? 'is-selected' : ''} ${comp.favourite ? 'is-favourite' : ''}`;
        row.dataset.compId = String(comp.id);

        const playLabel = isPlaying ? '❚❚ Pause' : (isPaused ? '▶ Resume' : '▶ Play');
        const orchText = comp.orchestrationSummary || comp.arrangement?.orchestrationSummary || '';
        const scaleText = comp.arrangement?.tonicNoteName
            ? `${comp.arrangement.tonicNoteName} ${comp.arrangement.scaleName || ''}`.trim()
            : '';
        const varLabel = comp.variationLabel || comp.arrangement?.variationLabel || '';

        row.innerHTML = `
            <button type="button" class="batch-item-select" title="Select &amp; inspect composition #${displayIndex}">
                <span class="batch-idx">#${displayIndex}</span>
                <span class="batch-item-main">
                    <strong class="batch-item-title">
                        ${escapeHtml(comp.title)}
                        ${comp.selected ? '<span class="selected-badge">&#10003; Preferred</span>' : ''}
                        ${comp.parentCompositionId ? '<span class="refined-badge">&#8627; Refined</span>' : ''}
                        ${varLabel ? `<span class="variation-badge">${escapeHtml(varLabel)}</span>` : ''}
                    </strong>
                    <span class="batch-item-meta mono-val">${escapeHtml(comp.stem)} &bull; ${escapeHtml(scaleText || comp.mood)} &bull; ${comp.bpm} BPM &bull; ${comp.bars} bars &bull; ${comp.durationSeconds.toFixed(1)}s</span>
                    ${orchText ? `<span class="batch-item-orch">${escapeHtml(orchText)}</span>` : ''}
                </span>
            </button>
            <div class="batch-item-actions">
                <label class="compare-toggle-lbl" title="Include in side-by-side comparison">
                    <input type="checkbox" class="chk-item-compare" ${inCompare ? 'checked' : ''}>
                    <span>Compare</span>
                </label>
                <button type="button" class="btn btn-ghost btn-xs fav-btn ${comp.favourite ? 'active' : ''}" title="Toggle Favourite">${comp.favourite ? '★' : '☆'}</button>
                <button type="button" class="btn btn-secondary btn-xs select-btn ${comp.selected ? 'active' : ''}" title="Mark as Preferred">${comp.selected ? '✓ Selected' : 'Select'}</button>
                <button type="button" class="btn ${isPlaying ? 'btn-primary' : 'btn-secondary'} btn-xs btn-item-play">${playLabel}</button>
                <button type="button" class="btn btn-ghost btn-xs btn-item-stop" ${isSelected && audio.state !== 'STOPPED' ? '' : 'disabled'}>■ Stop</button>
                <button type="button" class="btn btn-secondary btn-xs btn-item-refine" title="Refine a new variation">Refine</button>
                <button type="button" class="btn btn-secondary btn-xs btn-item-midi" title="Export MIDI (.mid)">MIDI</button>
                <button type="button" class="btn btn-secondary btn-xs btn-item-xml" title="Export MusicXML (.musicxml)">MusicXML</button>
            </div>
        `;

        row.querySelector('.batch-item-select').addEventListener('click', () => {
            selectComposition(comp);
        });

        row.querySelector('.chk-item-compare').addEventListener('change', (e) => {
            toggleCompareSelection(comp.id, e.target.checked);
        });

        row.querySelector('.fav-btn').addEventListener('click', () => {
            handleToggleFavourite(comp);
        });

        row.querySelector('.select-btn').addEventListener('click', () => {
            handleTogglePreferred(comp);
        });

        row.querySelector('.btn-item-play').addEventListener('click', () => {
            switchCandidatePlayback(comp);
        });

        row.querySelector('.btn-item-stop').addEventListener('click', () => {
            if (state.activeComp && state.activeComp.id === comp.id) {
                audio.stop();
            }
        });

        row.querySelector('.btn-item-refine').addEventListener('click', () => {
            openRefineModal(comp);
        });

        row.querySelector('.btn-item-midi').addEventListener('click', () => {
            const url = comp.midiUrl || `/api/compositions/${comp.id}/midi`;
            api.downloadFile(url, `${comp.stem}.mid`)
                .catch(err => showToast(err.message, true));
        });

        row.querySelector('.btn-item-xml').addEventListener('click', () => {
            const url = comp.musicXmlUrl || `/api/compositions/${comp.id}/musicxml`;
            api.downloadFile(url, `${comp.stem}.musicxml`)
                .catch(err => showToast(err.message, true));
        });

        fragment.appendChild(row);
    });

    if (!fragment.childNodes.length) {
        const empty = document.createElement('p');
        empty.className = 'muted small';
        empty.textContent = 'No compositions in this batch match your filter.';
        els.batchPills.appendChild(empty);
    } else {
        els.batchPills.appendChild(fragment);
    }
}

function updateBatchPlaybackUI() {
    if (!els.batchPills) return;
    const activeId = state.activeComp ? String(state.activeComp.id) : null;
    els.batchPills.querySelectorAll('.batch-item').forEach(row => {
        const isSelected = activeId && row.dataset.compId === activeId;
        row.classList.toggle('active', Boolean(isSelected));
        const playBtn = row.querySelector('.btn-item-play');
        const stopBtn = row.querySelector('.btn-item-stop');
        if (!playBtn || !stopBtn) return;

        const isPlaying = isSelected && audio.state === 'PLAYING';
        const isPaused = isSelected && audio.state === 'PAUSED';
        playBtn.textContent = isPlaying ? '❚❚ Pause' : (isPaused ? '▶ Resume' : '▶ Play');
        playBtn.classList.toggle('btn-primary', isPlaying);
        playBtn.classList.toggle('btn-secondary', !isPlaying);
        stopBtn.disabled = !(isSelected && audio.state !== 'STOPPED');
    });
    if (els.compareGrid) {
        els.compareGrid.querySelectorAll('.compare-card').forEach(card => {
            const isCompActive = activeId && card.dataset.compId === activeId;
            const playBtn = card.querySelector('.btn-cmp-play');
            if (!playBtn) return;
            const isPlaying = isCompActive && audio.state === 'PLAYING';
            const isPaused = isCompActive && audio.state === 'PAUSED';
            playBtn.textContent = isPlaying ? '❚❚ Pause' : (isPaused ? '▶ Resume' : '▶ Audition');
        });
    }
}

function stopRenderedHtmlPreview() {
    if (els.audioRenderedPlayer && !els.audioRenderedPlayer.paused) {
        els.audioRenderedPlayer.pause();
    }
}

function switchCandidatePlayback(comp) {
    stopRenderedHtmlPreview();
    if (!state.activeComp || state.activeComp.id !== comp.id) {
        selectComposition(comp);
        audio.switchAndPlay(comp).catch(err => showToast(err.message, true));
    } else if (audio.state === 'STOPPED') {
        audio.play().catch(err => showToast(err.message, true));
    } else if (audio.state === 'PLAYING') {
        audio.pause();
    } else if (audio.state === 'PAUSED') {
        audio.resume().catch(err => showToast(err.message, true));
    }
}

function toggleCompareSelection(compId, checked) {
    if (checked) {
        if (state.compareIds.size >= 4) {
            showToast('Comparing up to 4 candidates at once for readability. Uncheck one to swap.', true);
            renderBatchBar();
            return;
        }
        state.compareIds.add(compId);
    } else {
        state.compareIds.delete(compId);
    }
    if (els.btnCompareSelected) {
        els.btnCompareSelected.textContent = `Compare Selected (${state.compareIds.size})`;
    }
}

async function handleToggleFavourite(comp) {
    if (!comp || !state.user) return;
    try {
        const updated = await api.toggleFavourite(comp.id, !comp.favourite);
        syncSelectionAndFavouriteState(updated);
        showToast(updated.favourite
            ? `Added "${updated.title}" to Favourites ★`
            : `Removed "${updated.title}" from Favourites (composition kept).`);
    } catch (err) {
        showToast(err.message, true);
    }
}

async function handleTogglePreferred(comp) {
    if (!comp || !state.user) return;
    try {
        const updated = await api.selectComposition(comp.id, !comp.selected);
        syncSelectionAndFavouriteState(updated);
        showToast(updated.selected
            ? `Marked "${updated.title}" as your Preferred Selection ✓`
            : `Cleared preferred mark from "${updated.title}".`);
    } catch (err) {
        showToast(err.message, true);
    }
}

function syncSelectionAndFavouriteState(updated) {
    if (!updated) return;
    const applyFields = (target) => {
        if (!target) return;
        if (updated.selected && updated.batchId && target.batchId === updated.batchId && target.id !== updated.id) {
            target.selected = false;
        }
        if (target.id === updated.id) {
            target.favourite = Boolean(updated.favourite);
            target.selected = Boolean(updated.selected);
        }
    };
    state.batch.forEach(applyFields);
    state.history.forEach(applyFields);
    applyFields(state.activeComp);

    if (state.comparisonData && Array.isArray(state.comparisonData.items)) {
        state.comparisonData.items.forEach(item => {
            if (updated.selected && updated.batchId) {
                const matchBatch = state.batch.find(b => b.id === item.id);
                if (matchBatch && matchBatch.batchId === updated.batchId && item.id !== updated.id) {
                    item.selected = false;
                }
            }
            if (item.id === updated.id) {
                item.favourite = Boolean(updated.favourite);
                item.selected = Boolean(updated.selected);
            }
        });
        renderComparisonPanel();
    }
    renderBatchBar();
    renderCueHeaderState();
    renderHistoryList();
}

async function loadAndShowComparison(explicitIds) {
    let ids = explicitIds && explicitIds.length ? [...explicitIds] : [...state.compareIds];
    if (ids.length < 2 && state.batch.length >= 2) {
        ids = state.batch.slice(0, Math.min(3, state.batch.length)).map(c => c.id);
        ids.forEach(id => state.compareIds.add(id));
    }
    if (ids.length < 2) {
        showToast('Select at least 2 candidates to compare side by side.', true);
        return;
    }
    try {
        state.comparisonData = await api.compareCompositions(ids);
        renderComparisonPanel();
        if (els.comparisonPanel) els.comparisonPanel.classList.remove('hidden');
        renderBatchBar();
    } catch (err) {
        showToast(err.message, true);
    }
}

function renderComparisonPanel() {
    if (!els.comparisonPanel || !els.compareGrid || !state.comparisonData) return;
    const data = state.comparisonData;
    const items = data.items || [];
    if (items.length === 0) {
        els.comparisonPanel.classList.add('hidden');
        return;
    }

    if (data.keyDifferences && data.keyDifferences.length && els.compareDifferences) {
        els.compareDifferences.innerHTML = `<strong>Key Differences Highlighted</strong><ul>${
            data.keyDifferences.map(d => `<li>${escapeHtml(d)}</li>`).join('')
        }</ul>`;
        els.compareDifferences.classList.remove('hidden');
    } else if (els.compareDifferences) {
        els.compareDifferences.classList.add('hidden');
    }

    if (data.closelyRelatedPairs && data.closelyRelatedPairs.length && els.compareSimilarWarn) {
        els.compareSimilarWarn.textContent = `Very Similar Candidates: ${data.closelyRelatedPairs.join(' • ')}`;
        els.compareSimilarWarn.classList.remove('hidden');
    } else if (els.compareSimilarWarn) {
        els.compareSimilarWarn.classList.add('hidden');
    }

    els.compareGrid.innerHTML = '';
    items.forEach(item => {
        const card = document.createElement('div');
        card.className = `compare-card ${item.selected ? 'is-selected' : ''}`;
        card.dataset.compId = String(item.id);
        const isActive = state.activeComp && state.activeComp.id === item.id;
        const playTxt = (isActive && audio.state === 'PLAYING') ? '❚❚ Pause'
            : ((isActive && audio.state === 'PAUSED') ? '▶ Resume' : '▶ Audition');

        const chordHtml = (item.chordLabels || []).slice(0, 8).map(c =>
            `<span class="theory-pill">${escapeHtml(c.split(' ')[0])}</span>`
        ).join('') + (item.chordLabels && item.chordLabels.length > 8 ? `<span class="muted small">+${item.chordLabels.length - 8} more</span>` : '');

        const motifHtml = (item.motifContourTokens || []).map(t =>
            `<span class="theory-pill">${escapeHtml(t)}</span>`
        ).join('');

        const tracksHtml = (item.tracks || []).map(tr => `
            <div class="track-chip-item ${tr.enabled ? '' : 'off'}">
                <span class="mixer-title"><i class="dot" style="background:${getTrackColor(tr.trackId)}"></i>${escapeHtml(tr.displayName)}</span>
                <span class="muted">${escapeHtml(tr.roleSummary)}</span>
            </div>
        `).join('');

        const secHtml = (item.sections || []).map(sec => `
            <div class="sec-mini-cell">
                <div><strong>${escapeHtml(sec.sectionName)}</strong></div>
                <div class="muted">${escapeHtml(sec.dynamicMarking || '')}</div>
                <div class="sec-energy-bar"><div class="sec-energy-fill" style="width:${Math.max(5, Math.min(100, sec.targetEnergy || 40))}%"></div></div>
            </div>
        `).join('');

        card.innerHTML = `
            <div class="compare-card-header">
                <div>
                    <div class="compare-card-title">${escapeHtml(item.title)}</div>
                    <div class="muted small mono-val">${escapeHtml(item.mood)} &bull; ${escapeHtml(item.scaleDisplay)} &bull; ${item.bpm} BPM &bull; ${item.bars}b</div>
                </div>
                <button type="button" class="btn btn-ghost btn-xs fav-btn ${item.favourite ? 'active' : ''}">${item.favourite ? '★' : '☆'}</button>
            </div>
            <div class="compare-badges-row">
                <span class="variation-badge">${escapeHtml(item.archetypeDisplay)}</span>
                ${item.variationLabel ? `<span class="variation-badge">${escapeHtml(item.variationLabel)}</span>` : ''}
                ${item.selected ? '<span class="selected-badge">&#10003; Preferred</span>' : ''}
            </div>
            <p class="muted small" style="margin:0">${escapeHtml(item.variationSummary || '')}</p>
            <div>
                <div class="compare-section-label">Chord Progression</div>
                <div class="pill-strip">${chordHtml}</div>
            </div>
            <div>
                <div class="compare-section-label">Motif &amp; Contour</div>
                <div class="pill-strip">${motifHtml || '<span class="muted small">Free melody</span>'}</div>
            </div>
            <div>
                <div class="compare-section-label">5-Track Roles</div>
                <div class="track-chip-row">${tracksHtml}</div>
            </div>
            <div>
                <div class="compare-section-label">Section Dynamics Arc</div>
                <div class="section-bars-mini">${secHtml}</div>
            </div>
            <div class="batch-item-actions" style="margin-top:auto">
                <button type="button" class="btn btn-primary btn-xs btn-cmp-play">${playTxt}</button>
                <button type="button" class="btn btn-secondary btn-xs btn-cmp-inspect">Inspect</button>
                <button type="button" class="btn btn-secondary btn-xs select-btn ${item.selected ? 'active' : ''}">${item.selected ? '✓ Selected' : 'Select'}</button>
                <button type="button" class="btn btn-ghost btn-xs btn-cmp-refine">Refine</button>
            </div>
        `;

        const findCompObj = () => state.batch.find(c => c.id === item.id) || api.getComposition(item.id);
        card.querySelector('.btn-cmp-play').addEventListener('click', async () => {
            const target = await findCompObj();
            switchCandidatePlayback(target);
        });
        card.querySelector('.btn-cmp-inspect').addEventListener('click', async () => {
            const target = await findCompObj();
            selectComposition(target);
        });
        card.querySelector('.fav-btn').addEventListener('click', () => handleToggleFavourite(item));
        card.querySelector('.select-btn').addEventListener('click', () => handleTogglePreferred(item));
        card.querySelector('.btn-cmp-refine').addEventListener('click', async () => {
            const target = await findCompObj();
            openRefineModal(target);
        });
        els.compareGrid.appendChild(card);
    });
}

function openRefineModal(comp) {
    if (!comp || !els.refineModal) return;
    if (!state.user) {
        openAuthModal('login');
        return;
    }
    state.refineTargetComp = comp;
    showErrorBox(els.refineError, '');
    if (els.refineParentLabel) {
        els.refineParentLabel.textContent = `Creating new variation(s) from "${comp.title}" (${comp.stem}) — original stays saved.`;
    }
    if (els.refineTitle) els.refineTitle.value = '';
    if (els.refineNote) els.refineNote.value = '';
    if (els.refineEnergy) {
        els.refineEnergy.value = '0';
        els.refineEnergyVal.textContent = '0';
    }
    if (els.refineTempo) {
        els.refineTempo.value = '0';
        els.refineTempoVal.textContent = '0 BPM';
    }
    if (els.refineCount) els.refineCount.value = '2';
    if (els.refineStrings) els.refineStrings.checked = Boolean(comp.addStrings);
    if (els.refineCello) els.refineCello.checked = Boolean(comp.addCello);
    if (els.refinePads) els.refinePads.checked = Boolean(comp.addPads);
    if (els.refineBass) els.refineBass.checked = Boolean(comp.addBass);
    els.refineModal.classList.remove('hidden');
}

function closeRefineModal() {
    if (els.refineModal) els.refineModal.classList.add('hidden');
    state.refineTargetComp = null;
}

function collectMixerPayload() {
    const out = {};
    const tracks = getActiveTrackMeta(state.activeComp);
    for (const t of tracks) {
        const s = audio.trackSettings[t.id] || { muted: false, solo: false, volumeDb: t.defaultVolumeDb ?? -4 };
        out[t.id] = {
            muted: Boolean(s.muted),
            solo: Boolean(s.solo),
            volumeDb: Number(s.volumeDb)
        };
    }
    return out;
}

function collectAudioEffectsPayload() {
    const reverbPct = Number(els.inputFxReverb ? els.inputFxReverb.value : 32);
    const roomPct = Number(els.inputFxRoom ? els.inputFxRoom.value : 76);
    const masterGainDb = Number(els.inputFxGain ? els.inputFxGain.value : 0);
    return {
        reverbWet: reverbPct / 100.0,
        roomSize: roomPct / 100.0,
        stereoWidth: 1.08,
        masterGainDb,
        mp3BitrateKbps: 192
    };
}

function resetAudioRenderUI() {
    if (state.renderedAudioObjectUrl) {
        URL.revokeObjectURL(state.renderedAudioObjectUrl);
        state.renderedAudioObjectUrl = null;
    }
    if (els.audioRenderedPreview) els.audioRenderedPreview.classList.add('hidden');
    if (els.audioRenderedPlayer) {
        els.audioRenderedPlayer.pause();
        els.audioRenderedPlayer.removeAttribute('src');
    }
    if (els.audioRenderProgress) els.audioRenderProgress.classList.add('hidden');
    if (els.audioRenderError) showErrorBox(els.audioRenderError, '');
}

async function renderAndDownloadAudio(format) {
    if (!state.activeComp) return;
    if (!state.user) {
        openAuthModal('login');
        showToast('Please sign in to render and download audio.', true);
        return;
    }

    const comp = state.activeComp;
    showErrorBox(els.audioRenderError, '');
    els.audioRenderProgress.classList.remove('hidden');
    els.audioRenderStage.textContent = `Starting ${format} render...`;
    els.audioRenderPct.textContent = '0%';
    els.audioRenderFill.style.width = '0%';
    els.btnExportWav.disabled = true;
    els.btnExportMp3.disabled = true;

    try {
        const job = await api.startAudioJob(comp.id, {
            format,
            mixer: collectMixerPayload(),
            effects: collectAudioEffectsPayload()
        });

        let status = job;
        while (status.status === 'QUEUED' || status.status === 'RUNNING') {
            els.audioRenderStage.textContent = status.stage || 'Rendering...';
            const pct = Math.max(0, Math.min(100, status.percent || 0));
            els.audioRenderPct.textContent = `${pct}%`;
            els.audioRenderFill.style.width = `${pct}%`;
            await new Promise(resolve => setTimeout(resolve, 200));
            status = await api.getAudioJob(job.jobId);
        }

        if (status.status !== 'COMPLETED') {
            throw new Error(status.error || 'Audio render failed.');
        }

        els.audioRenderStage.textContent = `${status.stage} (${status.renderTimeMs} ms)`;
        els.audioRenderPct.textContent = '100%';
        els.audioRenderFill.style.width = '100%';

        const fallbackExt = format.toLowerCase();
        const { blob, filename } = await api.fetchBlob(
            `/api/audio/jobs/${job.jobId}/download`,
            `${comp.stem}.${fallbackExt}`
        );

        if (state.renderedAudioObjectUrl) {
            URL.revokeObjectURL(state.renderedAudioObjectUrl);
        }
        const objUrl = URL.createObjectURL(blob);
        state.renderedAudioObjectUrl = objUrl;

        els.audioRenderedPlayer.src = objUrl;
        const kb = (blob.size / 1024).toFixed(1);
        els.audioRenderedLabel.textContent = `${filename} (${kb} KB • ${status.usedSoundFont ? 'SoundFont' : 'Synth'})`;
        els.audioRenderedPreview.classList.remove('hidden');

        const a = document.createElement('a');
        a.href = objUrl;
        a.download = filename;
        document.body.appendChild(a);
        a.click();
        a.remove();

        showToast(`Rendered ${filename} in ${status.renderTimeMs} ms`);
    } catch (err) {
        if (err.status === 401) openAuthModal('login');
        showErrorBox(els.audioRenderError, err.message);
        showToast(err.message, true);
    } finally {
        els.btnExportWav.disabled = false;
        els.btnExportMp3.disabled = false;
    }
}

function selectComposition(comp) {
    state.activeComp = comp;
    state.activeNotesNow = [];
    state.currentTimeSec = 0;
    resetAudioRenderUI();

    els.emptyStage.classList.add('hidden');
    els.activeStage.classList.remove('hidden');

    renderBatchBar();
    renderCueHeaderState();

    els.statBpm.textContent = `${comp.bpm} BPM`;
    els.statBars.textContent = `${comp.bars} Bars (4/4)`;
    els.statDuration.textContent = `${comp.durationSeconds.toFixed(1)}s`;
    els.statNotes.textContent = `${comp.totalNotes} Sounding Notes`;
    els.statStem.textContent = comp.stem;

    renderTheory(comp);
    populateBarFilter(comp.bars);
    populateTrackFilter(comp);
    renderPianoRollLegend(comp);
    renderMixer(comp);
    renderNotesTable(comp);

    audio.loadComposition(comp);
    drawPianoRoll();
}

function renderCueHeaderState() {
    const comp = state.activeComp;
    if (!comp) return;
    els.cueTitle.textContent = comp.title;
    els.cueMoodBadge.textContent = comp.mood;
    if (els.cueModeBadge) {
        const symphonic = isSymphonicComposition(comp);
        els.cueModeBadge.textContent = symphonic ? 'Symphonic Orchestra (SF2)' : 'Classic 5-Track';
        els.cueModeBadge.classList.toggle('symphonic', symphonic);
        els.cueModeBadge.classList.remove('hidden');
    }
    if (els.cueScaleBadge) {
        const scaleText = comp.arrangement?.tonicNoteName
            ? `${comp.arrangement.tonicNoteName} ${comp.arrangement.scaleName || ''}`.trim()
            : '';
        els.cueScaleBadge.textContent = scaleText;
        els.cueScaleBadge.classList.toggle('hidden', !scaleText);
    }
    if (els.cueVariationLabel) {
        const vl = comp.variationLabel || comp.arrangement?.variationLabel || '';
        els.cueVariationLabel.textContent = vl;
        els.cueVariationLabel.classList.toggle('hidden', !vl);
    }
    if (els.cueSelectedBadge) {
        els.cueSelectedBadge.classList.toggle('hidden', !comp.selected);
    }
    if (els.cueParentBadge) {
        const hasParent = Boolean(comp.parentCompositionId);
        els.cueParentBadge.textContent = comp.refinementNote ? `↳ ${comp.refinementNote}` : '↳ Refined';
        els.cueParentBadge.classList.toggle('hidden', !hasParent);
    }
    if (els.btnCueFavourite) {
        els.btnCueFavourite.textContent = comp.favourite ? '★ Favourited' : '☆ Favourite';
        els.btnCueFavourite.classList.toggle('fav-btn', true);
        els.btnCueFavourite.classList.toggle('active', Boolean(comp.favourite));
    }
    if (els.btnCueSelect) {
        els.btnCueSelect.textContent = comp.selected ? '✓ Preferred' : '✓ Select Preferred';
        els.btnCueSelect.classList.toggle('select-btn', true);
        els.btnCueSelect.classList.toggle('active', Boolean(comp.selected));
    }
}

function renderTheory(comp) {
    const arr = comp.arrangement;
    els.motifStrip.innerHTML = '';
    if (!comp.motifEnabled) {
        const span = document.createElement('span');
        span.className = 'muted small';
        span.textContent = 'Motif development disabled (free melody)';
        els.motifStrip.appendChild(span);
    } else if (arr.motifNoteNames && arr.motifNoteNames.length) {
        arr.motifNoteNames.forEach((n, idx) => {
            const pill = document.createElement('span');
            pill.className = 'theory-pill';
            pill.textContent = `${idx + 1}: ${n}`;
            els.motifStrip.appendChild(pill);
        });
    }

    els.chordsStrip.innerHTML = '';
    (arr.chords || []).forEach(c => {
        const pill = document.createElement('span');
        pill.className = 'theory-pill';
        pill.textContent = `Bar ${c.bar}: ${c.chordLabel}`;
        els.chordsStrip.appendChild(pill);
    });
}

function populateBarFilter(bars) {
    const current = els.filterBar.value;
    els.filterBar.innerHTML = '<option value="ALL">All Bars</option>';
    for (let b = 1; b <= bars; b++) {
        const opt = document.createElement('option');
        opt.value = String(b);
        opt.textContent = `Bar ${b}`;
        els.filterBar.appendChild(opt);
    }
    if (current !== 'ALL' && Number(current) <= bars) {
        els.filterBar.value = current;
    }
}

function isTrackEnabledInComp(comp, trackId) {
    if (trackId === 'piano') return true;
    if (trackId === 'strings') return comp.addStrings;
    if (trackId === 'cello') return comp.addCello;
    if (trackId === 'pad') return comp.addPads;
    if (trackId === 'bass') return comp.addBass;
    return false;
}

function populateTrackFilter(comp) {
    if (!els.filterTrack) return;
    const current = els.filterTrack.value;
    const tracks = getActiveTrackMeta(comp);
    els.filterTrack.innerHTML = '<option value="ALL">All Tracks</option>';
    tracks.forEach(t => {
        const opt = document.createElement('option');
        opt.value = t.id;
        opt.textContent = t.name;
        els.filterTrack.appendChild(opt);
    });
    if (current !== 'ALL' && tracks.some(t => t.id === current)) {
        els.filterTrack.value = current;
    }
}

function renderPianoRollLegend(comp) {
    const symphonic = isSymphonicComposition(comp);
    const tracks = getActiveTrackMeta(comp);
    if (els.pianoRollTitle) {
        els.pianoRollTitle.textContent = symphonic
            ? `Symphonic Piano Roll (${tracks.length} Instruments)`
            : '5-Track Piano Roll';
    }
    if (els.pianoRollLegend) {
        els.pianoRollLegend.innerHTML = tracks.map(t =>
            `<span><i class="dot" style="background:${t.color}"></i>${escapeHtml(t.name)}</span>`
        ).join('');
    }
}

function renderMixer(comp) {
    const symphonic = isSymphonicComposition(comp);
    const tracks = getActiveTrackMeta(comp);
    audio.ensureTrackSettingsForComposition(comp);
    els.mixerGrid.classList.toggle('symphonic-mixer', symphonic || tracks.length > 5);
    els.mixerGrid.innerHTML = '';
    tracks.forEach(t => {
        const enabled = symphonic ? Boolean(t.enabled) : isTrackEnabledInComp(comp, t.id);
        const s = audio.trackSettings[t.id] || { muted: false, solo: false, volumeDb: t.defaultVolumeDb ?? -5 };
        const presetLabel = t.percussion
            ? `Bank 128:${String(t.program).padStart(3, '0')} Ch ${t.channel + 1}`
            : (symphonic ? `Prog ${t.program} • Ch ${t.channel + 1}` : '');

        const card = document.createElement('div');
        card.className = `mixer-strip ${enabled ? '' : 'disabled'}`;
        card.dataset.track = t.id;

        card.innerHTML = `
            <div class="mixer-top">
                <span class="mixer-title"><i class="dot" style="background:${t.color}"></i>${escapeHtml(t.name)}</span>
                <span class="mono-val">${enabled ? `${s.volumeDb} dB` : 'OFF'}</span>
            </div>
            ${presetLabel ? `<div class="mixer-strip-meta mono-val">${escapeHtml(presetLabel)}</div>` : ''}
            <input type="range" min="-30" max="6" step="1" value="${s.volumeDb}" ${enabled ? '' : 'disabled'}>
            <div class="mixer-btns">
                <button type="button" class="mix-btn btn-mute ${s.muted ? 'muted-active' : ''}" ${enabled ? '' : 'disabled'}>M</button>
                <button type="button" class="mix-btn btn-solo ${s.solo ? 'solo-active' : ''}" ${enabled ? '' : 'disabled'}>S</button>
            </div>
        `;

        if (enabled) {
            const slider = card.querySelector('input[type="range"]');
            const volLabel = card.querySelector('.mixer-top .mono-val');
            slider.addEventListener('input', () => {
                const db = Number(slider.value);
                volLabel.textContent = `${db} dB`;
                audio.setTrackVolume(t.id, db);
            });

            card.querySelector('.btn-mute').addEventListener('click', () => {
                audio.toggleMute(t.id);
                renderMixer(comp);
            });

            card.querySelector('.btn-solo').addEventListener('click', () => {
                audio.toggleSolo(t.id);
                renderMixer(comp);
            });
        }

        els.mixerGrid.appendChild(card);
    });
}

function renderNotesTable(comp) {
    const trackFilter = els.filterTrack.value;
    const barFilter = els.filterBar.value;
    const notes = (comp.arrangement.notes || []).filter(n => {
        if (trackFilter !== 'ALL' && n.track !== trackFilter) return false;
        if (barFilter !== 'ALL' && String(n.bar) !== barFilter) return false;
        return true;
    });

    els.notesTableBody.innerHTML = '';
    const fragment = document.createDocumentFragment();
    notes.forEach((n, idx) => {
        const tr = document.createElement('tr');
        tr.dataset.track = n.track;
        tr.dataset.start = String(n.startSeconds);
        tr.dataset.end = String(n.startSeconds + n.durationSeconds);

        tr.innerHTML = `
            <td>${idx + 1}</td>
            <td><span class="track-badge"><i class="dot" style="background:${getTrackColor(n.track)}"></i>${escapeHtml(n.track)}</span></td>
            <td>Bar ${n.bar}</td>
            <td>Beat ${(n.startBeat + 1).toFixed(2)} (${n.startSeconds.toFixed(2)}s)</td>
            <td><strong>${n.noteName}</strong></td>
            <td>${n.pitch < 0 ? '—' : n.pitch}</td>
            <td>${n.eighths}/8 (${n.durationSeconds.toFixed(2)}s)</td>
            <td>${n.pitch < 0 ? '0' : n.velocity}</td>
        `;
        fragment.appendChild(tr);
    });
    els.notesTableBody.appendChild(fragment);
}

// ---------------- PIANO ROLL CANVAS ----------------

function drawPianoRoll() {
    const comp = state.activeComp;
    if (!comp) return;

    const canvas = els.canvas;
    const wrap = canvas.parentElement;
    const width = Math.max(640, wrap.clientWidth);
    const height = 280;
    const dpr = window.devicePixelRatio || 1;
    canvas.width = width * dpr;
    canvas.height = height * dpr;
    canvas.style.width = `${width}px`;
    canvas.style.height = `${height}px`;

    const ctx = canvas.getContext('2d');
    ctx.scale(dpr, dpr);
    ctx.clearRect(0, 0, width, height);

    const arr = comp.arrangement;
    const notes = (arr.notes || []).filter(n => n.pitch >= 0);
    const totalBeats = arr.totalBeats || comp.bars * 4;
    const padLeft = 42;
    const padRight = 14;
    const padTop = 18;
    const padBottom = 16;
    const plotW = width - padLeft - padRight;
    const plotH = height - padTop - padBottom;

    let minPitch = 36;
    let maxPitch = 91;
    if (notes.length > 0) {
        minPitch = Math.min(...notes.map(n => n.pitch)) - 2;
        maxPitch = Math.max(...notes.map(n => n.pitch)) + 2;
    }
    const pitchSpan = Math.max(12, maxPitch - minPitch + 1);
    const noteH = Math.max(4, plotH / pitchSpan);

    // Background & octave lines
    ctx.fillStyle = '#080b12';
    ctx.fillRect(0, 0, width, height);

    ctx.font = '10px JetBrains Mono, monospace';
    for (let p = minPitch; p <= maxPitch; p++) {
        const y = padTop + ((maxPitch - p) / pitchSpan) * plotH;
        if (p % 12 === 0) {
            ctx.strokeStyle = 'rgba(255,255,255,0.12)';
            ctx.beginPath();
            ctx.moveTo(padLeft, y);
            ctx.lineTo(width - padRight, y);
            ctx.stroke();

            ctx.fillStyle = '#64748b';
            ctx.fillText(`C${Math.floor(p / 12) - 1}`, 6, y + 3);
        }
    }

    // Bar grid lines
    for (let b = 0; b <= comp.bars; b++) {
        const x = padLeft + ((b * 4) / totalBeats) * plotW;
        ctx.strokeStyle = 'rgba(255,255,255,0.14)';
        ctx.beginPath();
        ctx.moveTo(x, padTop);
        ctx.lineTo(x, height - padBottom);
        ctx.stroke();

        if (b < comp.bars) {
            ctx.fillStyle = '#94a3b8';
            ctx.fillText(`B${b + 1}`, x + 4, 12);
        }
    }

    // Draw notes (background layers first, piano lead on top)
    const order = {
        pad: 1, bass: 2, tuba: 3, slow_strings: 4, cello: 5, tremolo_strings: 6,
        trombone: 7, strings: 8, viola: 9, horn: 10, muted_trumpet: 11,
        brass_section: 12, violin: 13, trumpet: 14, pizzicato_strings: 15,
        timpani: 16, percussion: 17, piano: 18
    };
    const sorted = [...notes].sort((a, b) => (order[a.track] || 0) - (order[b.track] || 0));
    const rects = [];

    for (const n of sorted) {
        const x = padLeft + (n.startBeat / totalBeats) * plotW;
        const w = Math.max(3, (n.durationBeats / totalBeats) * plotW - 1);
        const y = padTop + ((maxPitch - n.pitch) / pitchSpan) * plotH - noteH / 2;
        const isActive = state.currentTimeSec > 0 &&
            state.currentTimeSec >= n.startSeconds &&
            state.currentTimeSec <= (n.startSeconds + n.durationSeconds);

        ctx.globalAlpha = n.track === 'pad' ? 0.55 : (n.track === 'piano' || n.track === 'violin' ? 0.95 : 0.82);
        ctx.fillStyle = getTrackColor(n.track);
        ctx.fillRect(x, y, w, noteH);

        if (isActive) {
            ctx.globalAlpha = 1;
            ctx.strokeStyle = '#ffffff';
            ctx.lineWidth = 1.5;
            ctx.strokeRect(x - 0.5, y - 0.5, w + 1, noteH + 1);
            ctx.lineWidth = 1;
        }
        rects.push({ x, y, w, h: noteH, note: n });
    }
    ctx.globalAlpha = 1;
    state.pianoRollRects = rects;

    // Playhead
    const duration = arr.durationSeconds || 1;
    const progress = Math.max(0, Math.min(1, state.currentTimeSec / duration));
    const playheadX = padLeft + progress * plotW;
    ctx.strokeStyle = '#29AED2';
    ctx.lineWidth = 2;
    ctx.beginPath();
    ctx.moveTo(playheadX, padTop);
    ctx.lineTo(playheadX, height - padBottom);
    ctx.stroke();
    ctx.lineWidth = 1;
}

// ---------------- PLAYBACK & TRANSPORT ----------------

function updateTransportButtons(playbackState) {
    els.playbackStateBadge.textContent = playbackState;
    els.playbackStateBadge.className = `state-pill ${
        playbackState === 'PLAYING' ? 'playing' : playbackState === 'PAUSED' ? 'paused' : ''
    }`;

    els.btnPlay.disabled = !state.activeComp || playbackState === 'PLAYING';
    els.btnPause.disabled = playbackState !== 'PLAYING';
    els.btnResume.disabled = playbackState !== 'PAUSED';
    els.btnStop.disabled = playbackState === 'STOPPED';
    updateBatchPlaybackUI();
}

function formatTime(sec) {
    const m = Math.floor(sec / 60);
    const s = Math.floor(sec % 60);
    const tenths = Math.floor((sec % 1) * 10);
    return `${String(m).padStart(2, '0')}:${String(s).padStart(2, '0')}.${tenths}`;
}

function handlePlaybackTick(currentSec, totalSec, activeNotes) {
    state.currentTimeSec = currentSec;
    state.activeNotesNow = activeNotes;

    const comp = state.activeComp;
    if (comp) {
        const beatsPerSec = comp.bpm / 60;
        const currentBeatTotal = currentSec * beatsPerSec;
        const bar = Math.min(comp.bars, Math.floor(currentBeatTotal / 4) + 1);
        const beatInBar = Math.floor(currentBeatTotal % 4) + 1;
        els.playbackPosition.textContent = `Bar ${bar}.${beatInBar} • ${formatTime(currentSec)} / ${formatTime(totalSec)}`;
    } else {
        els.playbackPosition.textContent = `Bar 1.1 • 00:00.0 / 00:00.0`;
    }

    const ratio = totalSec > 0 ? Math.round((currentSec / totalSec) * 1000) : 0;
    els.playbackScrubber.value = String(ratio);

    // Highlight active mixer channels
    const activeTracks = new Set(activeNotes.map(n => normalizeTrackKey(n.track)));
    els.mixerGrid.querySelectorAll('.mixer-strip').forEach(strip => {
        strip.classList.toggle('sounding', activeTracks.has(strip.dataset.track));
    });

    // Highlight active table rows
    els.notesTableBody.querySelectorAll('tr').forEach(row => {
        const s = Number(row.dataset.start);
        const e = Number(row.dataset.end);
        const hit = currentSec > 0 && currentSec >= s && currentSec <= e;
        row.classList.toggle('active-note-row', hit);
    });

    drawPianoRoll();
}

// ---------------- HISTORY (MYSQL) ----------------

async function refreshHistory() {
    if (!state.user) return;
    try {
        state.history = await api.getHistory(state.historyFilterMode);
        els.historyCountBadge.textContent = String(state.history.length);
        renderHistoryList();
    } catch (err) {
        showToast(err.message, true);
    }
}

function renderHistoryList() {
    const q = els.historySearch.value.trim().toLowerCase();
    const filtered = state.history.filter(item => {
        if (state.historyFilterMode === 'FAVOURITES' && !item.favourite) return false;
        if (state.historyFilterMode === 'SELECTED' && !item.selected) return false;
        if (!q) return true;
        return item.title.toLowerCase().includes(q)
            || item.mood.toLowerCase().includes(q)
            || item.stem.toLowerCase().includes(q)
            || (item.variationLabel && item.variationLabel.toLowerCase().includes(q));
    });

    els.historyList.innerHTML = '';
    if (filtered.length === 0) {
        els.historyList.innerHTML = '<p class="muted small">No saved compositions match your filter.</p>';
        return;
    }

    filtered.forEach(item => {
        const card = document.createElement('div');
        card.className = `history-card ${item.selected ? 'is-selected' : ''} ${item.favourite ? 'is-favourite' : ''}`;
        const dateStr = new Date(item.createdAt).toLocaleString();
        card.innerHTML = `
            <div class="history-card-top">
                <strong>${escapeHtml(item.title)}</strong>
                <span class="mood-badge">${item.mood}</span>
            </div>
            <div class="compare-badges-row">
                ${item.selected ? '<span class="selected-badge">&#10003; Preferred</span>' : ''}
                ${item.variationLabel ? `<span class="variation-badge">${escapeHtml(item.variationLabel)}</span>` : ''}
                ${item.parentCompositionId ? '<span class="refined-badge">&#8627; Refined</span>' : ''}
            </div>
            <div class="muted small mono-val">${item.bpm} BPM &bull; ${item.bars} bars &bull; ${item.durationSeconds.toFixed(1)}s</div>
            <div class="muted small">${dateStr}</div>
            <div class="history-card-actions">
                <button type="button" class="btn btn-primary btn-xs btn-load">Load</button>
                <button type="button" class="btn btn-ghost btn-xs fav-btn ${item.favourite ? 'active' : ''}" title="Toggle Favourite">${item.favourite ? '★' : '☆'}</button>
                <button type="button" class="btn btn-secondary btn-xs select-btn ${item.selected ? 'active' : ''}" title="Mark Preferred">${item.selected ? '✓ Selected' : 'Select'}</button>
                <button type="button" class="btn btn-secondary btn-xs btn-refine-hist">Refine</button>
                <button type="button" class="btn btn-secondary btn-xs btn-midi">.mid</button>
                <button type="button" class="btn btn-secondary btn-xs btn-xml">.musicxml</button>
                <button type="button" class="btn btn-danger btn-xs btn-del">Delete</button>
            </div>
        `;

        card.querySelector('.btn-load').addEventListener('click', async () => {
            try {
                const detail = await api.getComposition(item.id);
                state.batch = [detail];
                state.batchRequested = 1;
                state.batchExhausted = false;
                state.compareIds = new Set([detail.id]);
                if (els.comparisonPanel) els.comparisonPanel.classList.add('hidden');
                if (els.batchFilter) els.batchFilter.value = '';
                selectComposition(detail);
                closeHistoryDrawer();
            } catch (err) {
                showToast(err.message, true);
            }
        });

        card.querySelector('.fav-btn').addEventListener('click', () => handleToggleFavourite(item));
        card.querySelector('.select-btn').addEventListener('click', () => handleTogglePreferred(item));
        card.querySelector('.btn-refine-hist').addEventListener('click', async () => {
            try {
                const detail = await api.getComposition(item.id);
                closeHistoryDrawer();
                openRefineModal(detail);
            } catch (err) {
                showToast(err.message, true);
            }
        });

        card.querySelector('.btn-midi').addEventListener('click', () => {
            api.downloadFile(`/api/compositions/${item.id}/midi`, `${item.stem}.mid`)
                .catch(err => showToast(err.message, true));
        });

        card.querySelector('.btn-xml').addEventListener('click', () => {
            api.downloadFile(`/api/compositions/${item.id}/musicxml`, `${item.stem}.musicxml`)
                .catch(err => showToast(err.message, true));
        });

        card.querySelector('.btn-del').addEventListener('click', async () => {
            try {
                await api.deleteComposition(item.id);
                showToast(`Deleted "${item.title}"`);
                await refreshHistory();
            } catch (err) {
                showToast(err.message, true);
            }
        });

        els.historyList.appendChild(card);
    });
}

function openHistoryDrawer() {
    refreshHistory();
    els.historyDrawer.classList.remove('hidden');
    els.historyDrawer.setAttribute('aria-hidden', 'false');
    els.drawerBackdrop.classList.remove('hidden');
}

function closeHistoryDrawer() {
    els.historyDrawer.classList.add('hidden');
    els.historyDrawer.setAttribute('aria-hidden', 'true');
    els.drawerBackdrop.classList.add('hidden');
}

function escapeHtml(str) {
    return String(str).replace(/[&<>"']/g, m => ({
        '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;'
    }[m]));
}

function updateGenerationProgress(current, requested, suffix = '') {
    if (!els.generationProgress) return;
    els.generationProgress.classList.remove('hidden');
    const pct = requested > 0 ? Math.min(100, Math.round((current / requested) * 100)) : 0;
    els.generationProgressLabel.textContent = suffix
        ? `Generated ${current}/${requested} ${suffix}`
        : `Generating ${current}/${requested}...`;
    els.generationProgressPct.textContent = `${pct}%`;
    els.generationProgressFill.style.width = `${pct}%`;
}

function renderDirectorPlans() {
    if (!els.directorPlansList) return;
    if (!state.directorPlans || state.directorPlans.length === 0) {
        els.directorPlansList.classList.add('hidden');
        els.directorPlansList.innerHTML = '';
        return;
    }
    els.directorPlansList.classList.remove('hidden');
    els.directorPlansList.innerHTML = '';

    state.directorPlans.forEach((plan) => {
        const isApplied = state.appliedDirectorPlan &&
            state.appliedDirectorPlan.interpretationId === plan.interpretationId;
        const card = document.createElement('div');
        card.className = `director-card ${isApplied ? 'active' : ''}`;
        const scaleLabel = plan.harmony ? `${plan.harmony.tonicNote} ${plan.harmony.scaleName}` : '';
        card.innerHTML = `
            <div class="director-card-top">
                <span class="director-card-title">${escapeHtml(plan.interpretationTitle)}</span>
                <span class="mood-badge">${escapeHtml(plan.mood)}</span>
            </div>
            <div class="director-card-meta">${plan.bpm} BPM &bull; ${plan.bars} bars &bull; ${escapeHtml(scaleLabel)} &bull; ${escapeHtml(plan.dynamicsSummary || '')}</div>
            <div class="director-card-arc">${escapeHtml(plan.emotionalArc || plan.narrativeSummary || '')}</div>
            <div class="director-card-actions">
                <button type="button" class="btn ${isApplied ? 'btn-primary' : 'btn-secondary'} btn-xs btn-apply-plan">
                    ${isApplied ? 'Applied to Controls' : 'Apply to Controls'}
                </button>
            </div>
        `;
        card.querySelector('.btn-apply-plan').addEventListener('click', () => applyDirectorPlan(plan));
        els.directorPlansList.appendChild(card);
    });
}

function applyDirectorPlan(plan) {
    state.appliedDirectorPlan = plan;

    els.inputNotes.value = plan.notes;
    validateNotesLive();

    els.inputBpm.value = String(plan.bpm);
    els.inputBpmRange.value = String(plan.bpm);
    els.bpmReadout.textContent = String(plan.bpm);

    els.inputBars.value = String(plan.bars);

    els.inputMood.value = plan.mood;
    document.querySelectorAll('#mood-selector .mood-btn').forEach(b => {
        b.classList.toggle('active', b.dataset.mood === plan.mood);
    });

    els.inputMotifEnabled.checked = Boolean(plan.motifEnabled);
    els.inputMotifLength.value = String(plan.motifLength);
    els.inputMotifVariation.value = String(plan.motifVariation);
    els.motifOptions.style.opacity = plan.motifEnabled ? '1' : '0.45';
    els.inputMotifLength.disabled = !plan.motifEnabled;
    els.inputMotifVariation.disabled = !plan.motifEnabled;

    if (plan.instrumentation) {
        els.inputAddStrings.checked = Boolean(plan.instrumentation.strings);
        els.inputAddCello.checked = Boolean(plan.instrumentation.cello);
        els.inputAddPads.checked = Boolean(plan.instrumentation.pads);
        els.inputAddBass.checked = Boolean(plan.instrumentation.bass);
    }

    if (!els.inputTitle.value.trim()) {
        els.inputTitle.value = plan.interpretationTitle;
    }

    renderDirectorPlans();
    showToast(`Applied "${plan.interpretationTitle}" (${plan.harmony?.tonicNote || ''} ${plan.harmony?.scaleName || ''}, ${plan.bpm} BPM).`);
}

// ---------------- EVENT WIRING ----------------

function insertIntoNotesInput({ noteToken, accidentalSuffix }) {
    const input = els.inputNotes;
    if (!input) return;
    if (accidentalSuffix) {
        const start = input.selectionStart ?? input.value.length;
        const end = input.selectionEnd ?? start;
        input.value = input.value.slice(0, start) + accidentalSuffix + input.value.slice(end);
        const caret = start + accidentalSuffix.length;
        input.focus();
        input.setSelectionRange(caret, caret);
    } else if (noteToken) {
        const trimmed = input.value.trim();
        const tokens = trimmed ? trimmed.split(/[\s,]+/) : [];
        if (tokens.length < 12) {
            input.value = trimmed ? `${trimmed} ${noteToken}` : noteToken;
        } else {
            tokens[tokens.length - 1] = noteToken;
            input.value = tokens.join(' ');
        }
        input.focus();
    }
    if (els.selectMusicalKey) els.selectMusicalKey.value = '';
    validateNotesLive();
}

function wireEvents() {
    els.inputNotes.addEventListener('input', () => {
        if (els.selectMusicalKey) els.selectMusicalKey.value = '';
        validateNotesLive();
    });
    if (els.selectMusicalKey && els.selectMusicalScale) {
        const applyKeyScaleSelection = () => {
            const key = els.selectMusicalKey.value;
            if (!key) return;
            const pool = buildScalePool(key, els.selectMusicalScale.value);
            if (pool) {
                els.inputNotes.value = pool;
                validateNotesLive();
            }
        };
        els.selectMusicalKey.addEventListener('change', applyKeyScaleSelection);
        els.selectMusicalScale.addEventListener('change', applyKeyScaleSelection);
    }
    document.querySelectorAll('#accidental-pad .acc-btn').forEach(btn => {
        btn.addEventListener('click', () => {
            insertIntoNotesInput({
                noteToken: btn.dataset.insert || '',
                accidentalSuffix: btn.dataset.suffix || ''
            });
        });
    });
    if (els.batchFilter) {
        els.batchFilter.addEventListener('input', renderBatchBar);
    }
    if (els.btnDirectorPlan) {
        els.btnDirectorPlan.addEventListener('click', async () => {
            showErrorBox(els.directorError, '');
            if (!state.user) {
                openAuthModal('login');
                showToast('Please sign in first to use the AI Creative Director.');
                return;
            }
            const scene = els.inputScene.value.trim();
            if (!scene) {
                showErrorBox(els.directorError, 'Please describe a cinematic scene first.');
                return;
            }
            els.btnDirectorPlan.disabled = true;
            els.btnDirectorPlan.textContent = 'Planning...';
            try {
                const res = await api.planScene({
                    sceneDescription: scene,
                    interpretationCount: Number(els.inputInterpretations.value || 3)
                });
                state.directorPlans = res.interpretations || [];
                state.appliedDirectorPlan = null;
                renderDirectorPlans();
                if (state.directorPlans.length > 0) {
                    applyDirectorPlan(state.directorPlans[0]);
                }
            } catch (err) {
                if (err.status === 401) openAuthModal('login');
                showErrorBox(els.directorError, err.message);
            } finally {
                els.btnDirectorPlan.disabled = false;
                els.btnDirectorPlan.textContent = 'Plan Scene Direction';
            }
        });
    }

    document.querySelectorAll('#note-presets .chip').forEach(btn => {
        btn.addEventListener('click', () => {
            els.inputNotes.value = btn.dataset.notes;
            if (els.selectMusicalKey && els.selectMusicalScale) {
                els.selectMusicalKey.value = btn.dataset.key || '';
                if (btn.dataset.scale) {
                    els.selectMusicalScale.value = btn.dataset.scale;
                }
            }
            validateNotesLive();
        });
    });

    els.inputBpmRange.addEventListener('input', () => {
        els.inputBpm.value = els.inputBpmRange.value;
        els.bpmReadout.textContent = els.inputBpmRange.value;
    });

    els.inputBpm.addEventListener('input', () => {
        const val = Number(els.inputBpm.value);
        if (val >= 30 && val <= 240) {
            els.inputBpmRange.value = String(val);
            els.bpmReadout.textContent = String(val);
        }
    });

    document.querySelectorAll('#mood-selector .mood-btn').forEach(btn => {
        btn.addEventListener('click', () => {
            document.querySelectorAll('#mood-selector .mood-btn').forEach(b => b.classList.remove('active'));
            btn.classList.add('active');
            els.inputMood.value = btn.dataset.mood;
        });
    });

    els.inputMotifEnabled.addEventListener('change', () => {
        const on = els.inputMotifEnabled.checked;
        els.motifOptions.style.opacity = on ? '1' : '0.45';
        els.inputMotifLength.disabled = !on;
        els.inputMotifVariation.disabled = !on;
    });

    els.generateForm.addEventListener('submit', async (e) => {
        e.preventDefault();
        showErrorBox(els.formError, '');

        if (!state.user) {
            openAuthModal('login');
            showToast('Please sign in or create an account first.');
            return;
        }

        const validationMsg = validateGenerationForm();
        if (validationMsg) {
            showErrorBox(els.formError, validationMsg);
            return;
        }

        const sceneText = els.inputScene ? els.inputScene.value.trim() : '';
        const applied = state.appliedDirectorPlan;
        audio.stop();
        const payload = {
            title: els.inputTitle.value.trim() || null,
            notes: els.inputNotes.value.trim(),
            bpm: Number(els.inputBpm.value),
            mood: els.inputMood.value,
            count: Number(els.inputCount.value),
            bars: Number(els.inputBars.value),
            motifEnabled: els.inputMotifEnabled.checked,
            motifLength: Number(els.inputMotifLength.value),
            motifVariation: Number(els.inputMotifVariation.value),
            addStrings: els.inputAddStrings.checked,
            addCello: els.inputAddCello.checked,
            addPads: els.inputAddPads.checked,
            addBass: els.inputAddBass.checked,
            orchestrationMode: els.inputOrchestrationMode ? els.inputOrchestrationMode.value : 'CLASSIC_5',
            sceneDescription: sceneText || null,
            directorInterpretation: applied ? applied.interpretationTitle : null,
            emotionalArc: applied ? applied.emotionalArc : null,
            dynamicsSummary: applied ? applied.dynamicsSummary : null,
            archetype: applied ? (applied.suggestedArchetype || null) : null,
            sectionHints: applied && Array.isArray(applied.sections)
                ? applied.sections.map(s => ({
                    sectionName: s.sectionName,
                    startBar: s.startBar,
                    endBar: s.endBar,
                    targetEnergy: s.targetEnergy,
                    dynamicMarking: s.dynamicMarking
                }))
                : null,
            directive: applied && applied.directive ? applied.directive : null
        };

        els.btnGenerate.disabled = true;
        els.btnGenerate.querySelector('.btn-label').textContent = `Composing 0/${payload.count}...`;
        updateGenerationProgress(0, payload.count);
        try {
            const res = await api.generateStream(payload, (evt) => {
                const cur = evt.current || 0;
                const reqCount = evt.requested || payload.count;
                els.btnGenerate.querySelector('.btn-label').textContent = `Composing ${cur}/${reqCount}...`;
                updateGenerationProgress(cur, reqCount);
            });
            if (res.exhausted || res.created < res.requested) {
                updateGenerationProgress(res.created, res.requested, '(limit reached)');
            } else {
                updateGenerationProgress(res.created, res.requested, 'complete');
            }
            if (res.warning) {
                showToast(res.warning, true);
            }
            if (res.compositions && res.compositions.length > 0) {
                state.batch = res.compositions;
                state.batchFilterMode = 'ALL';
                state.batchRequested = res.requested;
                state.batchExhausted = Boolean(res.exhausted);
                state.batchSimilaritySummary = res.similaritySummary || null;
                state.batchCloseWarnings = res.closeSimilarityWarnings || [];
                state.compareIds = new Set(res.compositions.slice(0, Math.min(3, res.compositions.length)).map(c => c.id));
                if (els.batchFilter) els.batchFilter.value = '';
                selectComposition(res.compositions[0]);
                if (res.compositions.length >= 2) {
                    await loadAndShowComparison([...state.compareIds]);
                } else if (els.comparisonPanel) {
                    els.comparisonPanel.classList.add('hidden');
                }
                await refreshHistory();
                const countSummary = res.created < res.requested
                    ? `Generated ${res.created}/${res.requested} unique compositions (target could not be fully reached).`
                    : `Generated ${res.created}/${res.requested} unique composition${res.created > 1 ? 's' : ''} and saved to database.`;
                showToast(countSummary, Boolean(res.exhausted));
            } else {
                showErrorBox(els.formError, res.warning || 'No unseen sequences could be generated with these constraints.');
            }
        } catch (err) {
            if (err.status === 401) {
                openAuthModal('login');
            }
            showErrorBox(els.formError, err.message);
        } finally {
            els.btnGenerate.disabled = false;
            els.btnGenerate.querySelector('.btn-label').textContent = 'Compose & Save Score';
        }
    });

    // Phase 6.3 Selection, Comparison & Refinement controls
    if (els.btnCueFavourite) {
        els.btnCueFavourite.addEventListener('click', () => handleToggleFavourite(state.activeComp));
    }
    if (els.btnCueSelect) {
        els.btnCueSelect.addEventListener('click', () => handleTogglePreferred(state.activeComp));
    }
    if (els.btnCueRefine) {
        els.btnCueRefine.addEventListener('click', () => openRefineModal(state.activeComp));
    }
    if (els.btnCompareSelected) {
        els.btnCompareSelected.addEventListener('click', () => loadAndShowComparison());
    }
    if (els.btnCloseCompare && els.comparisonPanel) {
        els.btnCloseCompare.addEventListener('click', () => els.comparisonPanel.classList.add('hidden'));
    }
    if (els.batchQuickTabs) {
        els.batchQuickTabs.querySelectorAll('.batch-tab').forEach(tab => {
            tab.addEventListener('click', () => {
                els.batchQuickTabs.querySelectorAll('.batch-tab').forEach(t => t.classList.remove('active'));
                tab.classList.add('active');
                state.batchFilterMode = tab.dataset.batchFilter || 'ALL';
                renderBatchBar();
            });
        });
    }
    if (els.historyFilterTabs) {
        els.historyFilterTabs.querySelectorAll('.history-tab').forEach(tab => {
            tab.addEventListener('click', () => {
                els.historyFilterTabs.querySelectorAll('.history-tab').forEach(t => t.classList.remove('active'));
                tab.classList.add('active');
                state.historyFilterMode = tab.dataset.historyFilter || 'ALL';
                refreshHistory();
            });
        });
    }
    if (els.btnCloseRefine) els.btnCloseRefine.addEventListener('click', closeRefineModal);
    if (els.btnCancelRefine) els.btnCancelRefine.addEventListener('click', closeRefineModal);
    document.querySelectorAll('#refine-preset-grid .refine-preset-btn').forEach(btn => {
        btn.addEventListener('click', () => {
            document.querySelectorAll('#refine-preset-grid .refine-preset-btn').forEach(b => b.classList.remove('active'));
            btn.classList.add('active');
            if (els.refinePreset) els.refinePreset.value = btn.dataset.preset;
        });
    });
    if (els.refineEnergy) {
        els.refineEnergy.addEventListener('input', () => {
            const v = Number(els.refineEnergy.value);
            els.refineEnergyVal.textContent = v > 0 ? `+${v}` : String(v);
        });
    }
    if (els.refineTempo) {
        els.refineTempo.addEventListener('input', () => {
            const v = Number(els.refineTempo.value);
            els.refineTempoVal.textContent = v > 0 ? `+${v} BPM` : `${v} BPM`;
        });
    }
    if (els.refineForm) {
        els.refineForm.addEventListener('submit', async (e) => {
            e.preventDefault();
            if (!state.refineTargetComp) return;
            audio.stop();
            showErrorBox(els.refineError, '');
            const parentComp = state.refineTargetComp;
            els.btnSubmitRefine.disabled = true;
            els.btnSubmitRefine.textContent = 'Generating...';
            try {
                const payload = {
                    title: els.refineTitle.value.trim() || null,
                    preset: els.refinePreset.value || 'SUBTLE_VARIATION',
                    energyAdjustment: Number(els.refineEnergy.value || 0),
                    tempoAdjustmentBpm: Number(els.refineTempo.value || 0),
                    addStrings: els.refineStrings.checked,
                    addCello: els.refineCello.checked,
                    addPads: els.refinePads.checked,
                    addBass: els.refineBass.checked,
                    count: Number(els.refineCount.value || 1),
                    refinementNote: els.refineNote.value.trim() || null
                };
                const res = await api.refineComposition(parentComp.id, payload);
                if (res.compositions && res.compositions.length > 0) {
                    const existingFiltered = state.batch.filter(b => b.id !== parentComp.id);
                    state.batch = [...res.compositions, parentComp, ...existingFiltered];
                    state.batchRequested = state.batch.length;
                    state.compareIds = new Set([res.compositions[0].id, parentComp.id]);
                    closeRefineModal();
                    selectComposition(res.compositions[0]);
                    await loadAndShowComparison([res.compositions[0].id, parentComp.id]);
                    await refreshHistory();
                    showToast(`Created ${res.compositions.length} refined variation(s); original "${parentComp.title}" preserved.`);
                } else {
                    showErrorBox(els.refineError, res.warning || 'Could not generate a distinct refinement.');
                }
            } catch (err) {
                showErrorBox(els.refineError, err.message);
            } finally {
                els.btnSubmitRefine.disabled = false;
                els.btnSubmitRefine.textContent = 'Generate Refined Variation(s)';
            }
        });
    }

    // Transport Controls
    els.btnPlay.addEventListener('click', () => {
        stopRenderedHtmlPreview();
        audio.play().catch(err => showToast(err.message, true));
    });
    els.btnPause.addEventListener('click', () => audio.pause());
    els.btnResume.addEventListener('click', () => {
        audio.resume().catch(err => showToast(err.message, true));
    });
    els.btnStop.addEventListener('click', () => audio.stop());
    els.chkLoop.addEventListener('change', () => audio.setLoop(els.chkLoop.checked));

    els.playbackScrubber.addEventListener('input', () => {
        if (!state.activeComp) return;
        const ratio = Number(els.playbackScrubber.value) / 1000;
        const target = ratio * (state.activeComp.durationSeconds || 0);
        audio.seek(target);
    });

    // Exports
    els.btnExportMidi.addEventListener('click', () => {
        if (!state.activeComp) return;
        api.downloadFile(`/api/compositions/${state.activeComp.id}/midi`, `${state.activeComp.stem}.mid`)
            .catch(err => showToast(err.message, true));
    });

    els.btnExportXml.addEventListener('click', () => {
        if (!state.activeComp) return;
        api.downloadFile(`/api/compositions/${state.activeComp.id}/musicxml`, `${state.activeComp.stem}.musicxml`)
            .catch(err => showToast(err.message, true));
    });

    els.btnExportWav.addEventListener('click', () => renderAndDownloadAudio('WAV'));
    els.btnExportMp3.addEventListener('click', () => renderAndDownloadAudio('MP3'));

    if (els.inputFxReverb) {
        els.inputFxReverb.addEventListener('input', () => {
            els.fxReverbVal.textContent = `${els.inputFxReverb.value}%`;
        });
    }
    if (els.inputFxRoom) {
        els.inputFxRoom.addEventListener('input', () => {
            els.fxRoomVal.textContent = `${els.inputFxRoom.value}%`;
        });
    }
    if (els.inputFxGain) {
        els.inputFxGain.addEventListener('input', () => {
            els.fxGainVal.textContent = `${els.inputFxGain.value} dB`;
        });
    }

    // Table filters
    els.filterTrack.addEventListener('change', () => {
        if (state.activeComp) renderNotesTable(state.activeComp);
    });
    els.filterBar.addEventListener('change', () => {
        if (state.activeComp) renderNotesTable(state.activeComp);
    });

    // Piano roll tooltip & resize
    els.canvas.addEventListener('mousemove', (e) => {
        const rect = els.canvas.getBoundingClientRect();
        const x = e.clientX - rect.left;
        const y = e.clientY - rect.top;
        const hit = [...state.pianoRollRects].reverse().find(r =>
            x >= r.x && x <= r.x + r.w && y >= r.y - 2 && y <= r.y + r.h + 2
        );
        if (!hit) {
            els.canvasTooltip.classList.add('hidden');
            return;
        }
        const n = hit.note;
        els.canvasTooltip.textContent = `${n.track.toUpperCase()} • ${n.noteName} (MIDI ${n.pitch}) • Bar ${n.bar} • Vel ${n.velocity}`;
        els.canvasTooltip.style.left = `${Math.min(rect.width - 230, x + 12)}px`;
        els.canvasTooltip.style.top = `${Math.max(8, y - 28)}px`;
        els.canvasTooltip.classList.remove('hidden');
    });

    els.canvas.addEventListener('mouseleave', () => {
        els.canvasTooltip.classList.add('hidden');
    });

    window.addEventListener('resize', () => {
        if (state.activeComp) drawPianoRoll();
    });

    // History drawer
    els.btnHistoryToggle.addEventListener('click', openHistoryDrawer);
    els.btnCloseHistory.addEventListener('click', closeHistoryDrawer);
    els.drawerBackdrop.addEventListener('click', closeHistoryDrawer);
    els.historySearch.addEventListener('input', renderHistoryList);

    // Auth modal
    els.btnOpenAuth.addEventListener('click', () => openAuthModal('login'));
    els.btnCloseAuth.addEventListener('click', closeAuthModal);
    els.tabLogin.addEventListener('click', () => switchAuthTab('login'));
    els.tabRegister.addEventListener('click', () => switchAuthTab('register'));

    els.loginForm.addEventListener('submit', async (e) => {
        e.preventDefault();
        showErrorBox(els.loginError, '');
        try {
            const res = await api.login({
                usernameOrEmail: els.loginIdentifier.value.trim(),
                password: els.loginPassword.value
            });
            setToken(res.token);
            state.user = res.user;
            renderAuthState();
            closeAuthModal();
            await refreshHistory();
            showToast(`Welcome back, ${res.user.username}`);
        } catch (err) {
            showErrorBox(els.loginError, err.message);
        }
    });

    els.registerForm.addEventListener('submit', async (e) => {
        e.preventDefault();
        showErrorBox(els.registerError, '');
        try {
            const res = await api.register({
                username: els.regUsername.value.trim(),
                email: els.regEmail.value.trim(),
                password: els.regPassword.value
            });
            setToken(res.token);
            state.user = res.user;
            renderAuthState();
            closeAuthModal();
            await refreshHistory();
            showToast(`Account created for ${res.user.username}`);
        } catch (err) {
            showErrorBox(els.registerError, err.message);
        }
    });

    els.btnLogout.addEventListener('click', () => {
        audio.stop();
        setToken(null);
        state.user = null;
        state.history = [];
        renderAuthState();
        showToast('Signed out');
    });
}

// Init
wireEvents();
validateNotesLive();
restoreSession();
