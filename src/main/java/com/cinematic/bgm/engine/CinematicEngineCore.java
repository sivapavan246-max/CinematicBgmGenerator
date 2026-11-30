package com.cinematic.bgm.engine;

import javax.sound.midi.*;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

/**
 * Thread-safe, request-scoped integration of CinematicBGMEngine.java.
 * Preserves the pitch pool, motif development, rhythm selection, chord progression,
 * 5-track MIDI arrangement, MusicXML lead sheet, and fingerprint deduplication,
 * while adding rich musical variation across batches of up to 100 compositions.
 */
public class CinematicEngineCore {

    public static final int PPQ = 480;
    public static final int EIGHTH = PPQ / 2;

    public static final Set<String> SUPPORTED_MOODS = Set.of(
        "EMOTIONAL", "ROMANTIC", "SAD", "DARK", "HOPEFUL", "EPIC"
    );

    // Every pattern sums to 8 eighth notes (one 4/4 bar).
    private static final int[][] RHYTHMS = {
        {2, 2, 2, 2},             // 0: steady quarters
        {1, 1, 1, 1, 1, 1, 1, 1}, // 1: driving eighths
        {3, 1, 2, 2},             // 2: dotted-quarter syncopation
        {4, 2, 2},                // 3: half + two quarters
        {2, 1, 1, 2, 2},          // 4: lyrical eighth-pair
        {1, 3, 2, 2},             // 5: anticipation
        {2, 2, 1, 1, 2},          // 6: pickup to beat 4
        {3, 1, 1, 1, 2},          // 7: active syncopation
        {4, 1, 1, 2},             // 8: spacious + eighth turn
        {2, 2, 4},                // 9: settling half on beats 3-4
        {4, 4},                   // 10: two spacious half notes
        {6, 2},                   // 11: dotted half + quarter pickup
        {1, 2, 1, 2, 2},          // 12: cinematic syncopated pulse
        {2, 1, 2, 1, 2},          // 13: off-beat push
        {1, 1, 2, 4},             // 14: motion into sustain
        {2, 4, 2},                // 15: syncopated long center
        {1, 1, 2, 1, 1, 2},       // 16: flowing two-beat cells
        {2, 1, 1, 4},             // 17: cadence breath
        {1, 1, 1, 1, 1, 1, 2},    // 18: 7-note phrase
        {8}                       // 19: whole-bar sustain
    };

    // Diatonic-like progression templates expressed as indices into pitchClasses.
    private static final int[][] CHORD_PROGRESSIONS = {
        {0, 4, 5, 3},
        {0, 5, 2, 4},
        {0, 2, 4, 1},
        {0, 3, 4, 0},
        {0, 5, 3, 4},
        {0, 1, 4, 2},
        {0, 4, 1, 3},
        {0, 2, 5, 4}
    };

    private static final String[] NOTE_NAMES_SHARP = {
        "C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B"
    };

    public enum RhythmProfile {
        LYRICAL, FLOWING, SYNCOPATED, DRIVING, SPACIOUS
    }

    public enum ContourProfile {
        ARCH, ASCENDING, DESCENDING, WAVE, CLIMAX_LATE
    }

    public enum MotifTransform {
        REPEAT, TRANSPOSE_UP, TRANSPOSE_DOWN, INVERSION, RETROGRADE, SEQUENCE, ORNAMENT, CLIMAX
    }

    public enum StringsMode {
        OCTAVE_DOUBLE, UPPER_HARMONY, SUSTAINED_SWELL
    }

    public enum CelloMode {
        SUSTAINED_COUNTER, TWO_BEAT_COUNTER, LYRICAL_STEP
    }

    public enum PadMode {
        CLOSE_TRIAD, OPEN_SPREAD, HALF_BAR_SWELL
    }

    public enum BassMode {
        PEDAL_WHOLE, ROOT_FIFTH_PULSE, CADENTIAL_WALK
    }

    @FunctionalInterface
    public interface BatchProgressListener {
        void onProgress(int created, int requested, Composition composition);
    }

    public static class EngineConfig {
        public String[] notes;
        public int bpm = 82;
        public String mood = "EMOTIONAL";
        public int melodiesToGenerate = 100;
        public int bars = 8;
        public boolean motifEnabled = true;
        public int motifLength = 4;
        public int motifVariation = 2;
        public boolean addStrings = true;
        public boolean addCello = true;
        public boolean addPads = true;
        public boolean addBass = true;

        public EngineConfig() {}

        public EngineConfig copy() {
            EngineConfig c = new EngineConfig();
            c.notes = this.notes != null ? this.notes.clone() : null;
            c.bpm = this.bpm;
            c.mood = this.mood;
            c.melodiesToGenerate = this.melodiesToGenerate;
            c.bars = this.bars;
            c.motifEnabled = this.motifEnabled;
            c.motifLength = this.motifLength;
            c.motifVariation = this.motifVariation;
            c.addStrings = this.addStrings;
            c.addCello = this.addCello;
            c.addPads = this.addPads;
            c.addBass = this.addBass;
            return c;
        }
    }

    public static class NoteEvent {
        public int pitch;       // -1 means rest
        public int eighths;     // duration in eighth-note units
        public int velocity;

        public NoteEvent() {}

        public NoteEvent(int pitch, int eighths, int velocity) {
            this.pitch = pitch;
            this.eighths = eighths;
            this.velocity = velocity;
        }
    }

    public static class Composition {
        public List<List<NoteEvent>> bars = new ArrayList<>();
        public List<Integer> motif = new ArrayList<>();
        public String fingerprint;

        // Per-composition musical variation profile
        public String rhythmProfile = RhythmProfile.LYRICAL.name();
        public String contourProfile = ContourProfile.ARCH.name();
        public int progressionIndex = 2;
        public String stringsMode = StringsMode.OCTAVE_DOUBLE.name();
        public int stringsEntryBar = 1;
        public String celloMode = CelloMode.SUSTAINED_COUNTER.name();
        public String padMode = PadMode.CLOSE_TRIAD.name();
        public String bassMode = BassMode.PEDAL_WHOLE.name();
        public String orchestrationSummary = "";
    }

    public static class TrackNoteInfo {
        public String track;       // piano, strings, cello, pad, bass
        public int channel;
        public int program;
        public int bar;            // 1-based bar number
        public int pitch;          // -1 for rest (piano only)
        public String noteName;    // e.g. C4, F#5, Rest
        public int velocity;
        public long startTick;
        public long durationTick;
        public double startBeat;
        public double durationBeats;
        public double startSeconds;
        public double durationSeconds;
        public int eighths;
    }

    public static class BarChordInfo {
        public int bar;
        public List<Integer> pitchClasses;
        public List<String> noteNames;
        public String chordLabel;
    }

    public static class ArrangementData {
        public List<List<NoteEvent>> bars;
        public List<Integer> motifPitches;
        public List<String> motifNoteNames;
        public List<BarChordInfo> chords;
        public List<TrackNoteInfo> notes;
        public int totalNotes;
        public double durationSeconds;
        public double totalBeats;
        public String orchestrationSummary;
    }

    public static class BatchResult {
        public List<Composition> compositions = new ArrayList<>();
        public int requested;
        public int created;
        public boolean exhausted;
    }

    private final EngineConfig config;
    private final Random rng = new Random();
    private int[] pitchClasses;
    private int[] melodyPool;
    private int tonic;

    public CinematicEngineCore(EngineConfig sourceConfig) {
        if (sourceConfig == null) {
            throw new IllegalArgumentException("Engine configuration is required.");
        }
        this.config = sourceConfig.copy();
        validateConfig();
        initializePitchPool();
    }

    private void validateConfig() {
        if (config.notes == null || config.notes.length != 12) {
            throw new IllegalArgumentException("You must enter exactly 12 note names.");
        }
        if (config.bpm < 30 || config.bpm > 240) {
            throw new IllegalArgumentException("BPM must be 30–240.");
        }
        if (config.mood == null) {
            throw new IllegalArgumentException("Mood is required.");
        }
        config.mood = config.mood.trim().toUpperCase(Locale.ROOT);
        if (!SUPPORTED_MOODS.contains(config.mood)) {
            throw new IllegalArgumentException("Unsupported mood: " + config.mood
                    + ". Allowed: EMOTIONAL, ROMANTIC, SAD, DARK, HOPEFUL, EPIC.");
        }
        if (config.melodiesToGenerate < 1 || config.melodiesToGenerate > 100) {
            throw new IllegalArgumentException("Composition count must be between 1 and 100.");
        }
        if (config.bars < 4 || config.bars > 32) {
            throw new IllegalArgumentException("Bars must be between 4 and 32.");
        }
        if (config.motifLength < 1 || config.motifLength > 8) {
            throw new IllegalArgumentException("Motif length must be between 1 and 8.");
        }
        if (config.motifVariation < 0 || config.motifVariation > 2) {
            throw new IllegalArgumentException("Motif variation must be 0 (subtle), 1 (moderate), or 2 (strong).");
        }
    }

    // Convert the user's note collection into a pitch pool across several octaves.
    private void initializePitchPool() {
        if (config.notes.length != 12) {
            throw new IllegalArgumentException("You must enter exactly 12 note names.");
        }

        TreeSet<Integer> pcs = new TreeSet<>();
        for (String n : config.notes) {
            pcs.add(noteToPc(n));
        }
        if (pcs.size() < 4) {
            throw new IllegalArgumentException("Please provide at least four different pitch classes.");
        }

        pitchClasses = pcs.stream().mapToInt(Integer::intValue).toArray();
        tonic = noteToPc(config.notes[0]);

        ArrayList<Integer> pool = new ArrayList<>();
        // Comfortable lead register, roughly C3–C6.
        for (int midi = 48; midi <= 84; midi++) {
            if (pcs.contains(midi % 12)) {
                pool.add(midi);
            }
        }
        melodyPool = pool.stream().mapToInt(Integer::intValue).toArray();
    }

    public static int noteToPc(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("Note name cannot be empty.");
        }
        String n = raw.trim().toUpperCase(Locale.ROOT).replaceAll("[0-9]", "");
        Map<String, Integer> m = Map.ofEntries(
            Map.entry("C", 0), Map.entry("B#", 0),
            Map.entry("C#", 1), Map.entry("DB", 1),
            Map.entry("D", 2), Map.entry("D#", 3), Map.entry("EB", 3),
            Map.entry("E", 4), Map.entry("FB", 4),
            Map.entry("F", 5), Map.entry("E#", 5),
            Map.entry("F#", 6), Map.entry("GB", 6),
            Map.entry("G", 7), Map.entry("G#", 8), Map.entry("AB", 8),
            Map.entry("A", 9), Map.entry("A#", 10), Map.entry("BB", 10),
            Map.entry("B", 11), Map.entry("CB", 11)
        );
        Integer pc = m.get(n);
        if (pc == null) {
            throw new IllegalArgumentException("Unknown note: " + raw);
        }
        return pc;
    }

    public BatchResult generateBatch(Set<String> knownFingerprints) {
        return generateBatch(knownFingerprints, null);
    }

    public BatchResult generateBatch(Set<String> knownFingerprints, BatchProgressListener listener) {
        BatchResult result = new BatchResult();
        result.requested = config.melodiesToGenerate;

        Set<String> usedKnown = knownFingerprints != null ? new HashSet<>(knownFingerprints) : new HashSet<>();
        Set<String> usedLeadsInBatch = new HashSet<>();

        int created = 0;
        int attempts = 0;
        int maxAttempts = Math.max(3000, config.melodiesToGenerate * 400);

        while (created < config.melodiesToGenerate && attempts < maxAttempts) {
            attempts++;
            Composition c = compose();
            String leadKey = leadSignature(c);
            c.fingerprint = fingerprint(c);
            String fpHash = sha256Hex(c.fingerprint);

            if (usedKnown.contains(c.fingerprint) || usedKnown.contains(fpHash)) {
                continue;
            }
            if (!usedLeadsInBatch.add(leadKey)) {
                continue;
            }
            usedKnown.add(c.fingerprint);
            usedKnown.add(fpHash);

            result.compositions.add(c);
            created++;
            if (listener != null) {
                listener.onProgress(created, config.melodiesToGenerate, c);
            }
        }
        result.created = created;
        result.exhausted = created < config.melodiesToGenerate;
        return result;
    }

    // ---------------- COMPOSITION / MOTIF ----------------

    public Composition compose() {
        Composition c = new Composition();
        assignMusicalProfile(c);

        RhythmProfile rhythmProfile = RhythmProfile.valueOf(c.rhythmProfile);
        ContourProfile contourProfile = ContourProfile.valueOf(c.contourProfile);

        // Choose bar-0 rhythm; when motif is enabled try to accommodate motifLength comfortably
        int[] firstRhythm = chooseFirstBarRhythm(rhythmProfile);
        List<NoteEvent> seedBar = new ArrayList<>();
        int registerAnchor = chooseRegisterAnchor(contourProfile);
        int previous = nearestTonic(registerAnchor);

        for (int i = 0; i < firstRhythm.length; i++) {
            int p = chooseLeadPitch(previous, false, 0, contourProfile, registerAnchor);
            int vel = moodVelocity() + rng.nextInt(11) - 5;
            seedBar.add(new NoteEvent(p, firstRhythm[i], clamp(vel, 48, 112)));
            c.motif.add(p);
            previous = p;
        }

        if (config.motifEnabled && c.motif.size() > config.motifLength) {
            c.motif = new ArrayList<>(c.motif.subList(0, config.motifLength));
        }

        MotifTransform[] barTransforms = buildBarTransformPlan();

        for (int bar = 0; bar < config.bars; bar++) {
            if (bar == 0) {
                c.bars.add(seedBar);
                continue;
            }

            boolean isFinalBar = (bar == config.bars - 1);
            boolean isMidPhraseEnd = !isFinalBar && ((bar + 1) % 4 == 0);
            int[] rhythm = chooseRhythmForBar(rhythmProfile, bar, isMidPhraseEnd, isFinalBar);

            List<NoteEvent> events = new ArrayList<>();
            previous = lastSoundingPitch(c.bars.get(bar - 1), nearestTonic(registerAnchor));
            MotifTransform transform = barTransforms[bar];
            int transposeShift = chooseBarTransposeShift(transform);

            for (int i = 0; i < rhythm.length; i++) {
                boolean isLastEventInBar = (i == rhythm.length - 1);
                boolean isPenultimateFinal = isFinalBar && rhythm.length >= 2 && (i == rhythm.length - 2);
                int pitch;

                if (config.motifEnabled && !c.motif.isEmpty()) {
                    pitch = motifPitch(c, bar, i, previous, transform, transposeShift, contourProfile, registerAnchor);
                } else {
                    pitch = chooseLeadPitch(previous, isFinalBar || isMidPhraseEnd, bar, contourProfile, registerAnchor);
                }

                // Extend motif up to requested motifLength if bar 0 had fewer notes
                if (config.motifEnabled && c.motif.size() < config.motifLength) {
                    c.motif.add(pitch);
                }

                // Phrase-ending shaping:
                if (isPenultimateFinal) {
                    int targetTonic = nearestTonic(previous);
                    pitch = chooseCadentialApproachPitch(previous, targetTonic);
                } else if (isFinalBar && isLastEventInBar) {
                    pitch = nearestTonic(previous);
                } else if (isMidPhraseEnd && isLastEventInBar) {
                    pitch = chooseHalfCadencePitch(c, bar, previous);
                }

                boolean restAllowed = bar > 0 && !isFinalBar && !(isMidPhraseEnd && isLastEventInBar);
                boolean rest = restAllowed && rng.nextDouble() < moodRestProbabilityForProfile(rhythmProfile);
                if (rest) {
                    events.add(new NoteEvent(-1, rhythm[i], 0));
                } else {
                    double arcFactor = phraseArcFactor(bar, contourProfile);
                    int velocity = (int) Math.round(moodVelocity() + arcFactor * 10 + rng.nextInt(9) - 4);
                    if (isFinalBar && isLastEventInBar) {
                        velocity = clamp(velocity - 4, 46, 108);
                    }
                    events.add(new NoteEvent(pitch, rhythm[i], clamp(velocity, 42, 118)));
                    previous = pitch;
                }
            }
            c.bars.add(events);
        }
        return c;
    }

    private void assignMusicalProfile(Composition c) {
        RhythmProfile[] rhythmChoices = switch (config.mood) {
            case "SAD" -> new RhythmProfile[]{RhythmProfile.LYRICAL, RhythmProfile.SPACIOUS, RhythmProfile.FLOWING};
            case "ROMANTIC" -> new RhythmProfile[]{RhythmProfile.LYRICAL, RhythmProfile.FLOWING, RhythmProfile.SPACIOUS};
            case "EMOTIONAL" -> new RhythmProfile[]{RhythmProfile.LYRICAL, RhythmProfile.FLOWING, RhythmProfile.SYNCOPATED, RhythmProfile.SPACIOUS};
            case "DARK" -> new RhythmProfile[]{RhythmProfile.SYNCOPATED, RhythmProfile.DRIVING, RhythmProfile.SPACIOUS};
            case "HOPEFUL" -> new RhythmProfile[]{RhythmProfile.FLOWING, RhythmProfile.LYRICAL, RhythmProfile.SYNCOPATED};
            case "EPIC" -> new RhythmProfile[]{RhythmProfile.DRIVING, RhythmProfile.SYNCOPATED, RhythmProfile.FLOWING};
            default -> RhythmProfile.values();
        };
        c.rhythmProfile = rhythmChoices[rng.nextInt(rhythmChoices.length)].name();

        ContourProfile[] contours = ContourProfile.values();
        c.contourProfile = contours[rng.nextInt(contours.length)].name();

        c.progressionIndex = rng.nextInt(CHORD_PROGRESSIONS.length);

        StringsMode[] sModes = StringsMode.values();
        c.stringsMode = sModes[rng.nextInt(sModes.length)].name();
        int[] entryChoices = config.bars >= 6 ? new int[]{0, 1, 2} : new int[]{0, 1};
        c.stringsEntryBar = entryChoices[rng.nextInt(entryChoices.length)];

        CelloMode[] cModes = CelloMode.values();
        c.celloMode = cModes[rng.nextInt(cModes.length)].name();

        PadMode[] pModes = PadMode.values();
        c.padMode = pModes[rng.nextInt(pModes.length)].name();

        BassMode[] bModes = BassMode.values();
        c.bassMode = bModes[rng.nextInt(bModes.length)].name();

        List<String> summaryParts = new ArrayList<>();
        summaryParts.add("Rhythm: " + formatEnumLabel(c.rhythmProfile));
        summaryParts.add("Contour: " + formatEnumLabel(c.contourProfile));
        if (config.addStrings) summaryParts.add("Strings: " + formatEnumLabel(c.stringsMode) + " (Bar " + (c.stringsEntryBar + 1) + "+)");
        if (config.addCello) summaryParts.add("Cello: " + formatEnumLabel(c.celloMode));
        if (config.addPads) summaryParts.add("Pad: " + formatEnumLabel(c.padMode));
        if (config.addBass) summaryParts.add("Bass: " + formatEnumLabel(c.bassMode));
        c.orchestrationSummary = String.join(" • ", summaryParts);
    }

    private MotifTransform[] buildBarTransformPlan() {
        MotifTransform[] plan = new MotifTransform[config.bars];
        plan[0] = MotifTransform.REPEAT;

        MotifTransform[] pool;
        if (config.motifVariation == 0) {
            pool = new MotifTransform[]{
                MotifTransform.REPEAT, MotifTransform.TRANSPOSE_UP, MotifTransform.TRANSPOSE_DOWN
            };
        } else if (config.motifVariation == 1) {
            pool = new MotifTransform[]{
                MotifTransform.REPEAT, MotifTransform.TRANSPOSE_UP, MotifTransform.TRANSPOSE_DOWN,
                MotifTransform.SEQUENCE, MotifTransform.ORNAMENT, MotifTransform.INVERSION
            };
        } else {
            pool = new MotifTransform[]{
                MotifTransform.REPEAT, MotifTransform.TRANSPOSE_UP, MotifTransform.TRANSPOSE_DOWN,
                MotifTransform.INVERSION, MotifTransform.RETROGRADE, MotifTransform.SEQUENCE,
                MotifTransform.ORNAMENT, MotifTransform.CLIMAX
            };
        }

        int climaxBar = Math.max(1, (config.bars * 2) / 3);
        for (int b = 1; b < config.bars; b++) {
            if (b == config.bars - 1) {
                plan[b] = rng.nextBoolean() ? MotifTransform.REPEAT : MotifTransform.TRANSPOSE_DOWN;
            } else if (b == climaxBar && config.motifVariation >= 1) {
                plan[b] = MotifTransform.CLIMAX;
            } else if (b % 4 == 0 && rng.nextDouble() < 0.65) {
                // Phrase return at bar 4, 8, etc.
                plan[b] = rng.nextBoolean() ? MotifTransform.REPEAT : MotifTransform.TRANSPOSE_UP;
            } else {
                plan[b] = pool[rng.nextInt(pool.length)];
            }
        }
        return plan;
    }

    private int chooseBarTransposeShift(MotifTransform transform) {
        int maxStep = config.motifVariation == 0 ? 1 : (config.motifVariation == 1 ? 2 : 4);
        return switch (transform) {
            case TRANSPOSE_UP -> 1 + rng.nextInt(maxStep);
            case TRANSPOSE_DOWN -> -(1 + rng.nextInt(maxStep));
            case CLIMAX -> 2 + rng.nextInt(Math.max(1, maxStep));
            case SEQUENCE -> (rng.nextBoolean() ? 1 : -1) * (1 + rng.nextInt(Math.max(1, maxStep)));
            default -> 0;
        };
    }

    private int motifPitch(
            Composition c,
            int bar,
            int eventIndex,
            int previous,
            MotifTransform transform,
            int transposeShift,
            ContourProfile contour,
            int registerAnchor) {

        int mSize = c.motif.size();
        int motifIdx = switch (transform) {
            case RETROGRADE -> mSize - 1 - (eventIndex % mSize);
            default -> eventIndex % mSize;
        };
        int base = c.motif.get(motifIdx);
        int pivot = c.motif.get(0);

        int shiftSteps = transposeShift;
        if (transform == MotifTransform.INVERSION) {
            int basePoolIdx = poolIndexOf(base);
            int pivotPoolIdx = poolIndexOf(pivot);
            int invertedIdx = clamp(2 * pivotPoolIdx - basePoolIdx, 0, melodyPool.length - 1);
            base = melodyPool[invertedIdx];
            shiftSteps = config.motifVariation == 2 ? (rng.nextInt(3) - 1) : 0;
        } else if (transform == MotifTransform.SEQUENCE) {
            shiftSteps += (eventIndex / Math.max(1, mSize)) * (transposeShift >= 0 ? 1 : -1);
        } else if (transform == MotifTransform.ORNAMENT) {
            int radius = config.motifVariation == 2 ? 2 : 1;
            shiftSteps += (eventIndex % 2 == 1) ? (rng.nextInt(radius * 2 + 1) - radius) : 0;
        } else if (transform == MotifTransform.REPEAT && config.motifVariation >= 1 && eventIndex > 0 && rng.nextDouble() < 0.25) {
            shiftSteps += rng.nextInt(3) - 1;
        }

        // Subtle contour nudge
        if (config.motifVariation >= 1) {
            double arc = phraseArcFactor(bar, contour);
            if (arc > 0.65 && rng.nextDouble() < 0.35) shiftSteps += 1;
            else if (arc < 0.25 && rng.nextDouble() < 0.35) shiftSteps -= 1;
        }

        int p = moveInPool(base, shiftSteps);
        if (Math.abs(p - previous) > 12 && rng.nextDouble() < 0.8) {
            p = nearestPoolPitch(previous + Integer.signum(p - previous) * 5);
        }
        // Keep within comfortable lead bounds near registerAnchor
        if (Math.abs(p - registerAnchor) > 19) {
            p = nearestPoolPitch((p + registerAnchor) / 2);
        }
        return p;
    }

    private int chooseRegisterAnchor(ContourProfile contour) {
        return switch (contour) {
            case ASCENDING -> 58 + rng.nextInt(5);   // start slightly lower to rise
            case DESCENDING -> 68 + rng.nextInt(5);  // start higher to descend
            default -> 60 + rng.nextInt(9);          // middle register C4-G#4
        };
    }

    private double phraseArcFactor(int bar, ContourProfile contour) {
        double pos = config.bars <= 1 ? 0.5 : (double) bar / (config.bars - 1);
        return switch (contour) {
            case ARCH -> Math.sin(pos * Math.PI);
            case ASCENDING -> pos;
            case DESCENDING -> 1.0 - pos;
            case WAVE -> 0.5 + 0.5 * Math.sin(pos * Math.PI * 2.0);
            case CLIMAX_LATE -> pos < 0.72 ? (pos / 0.72) : Math.max(0.2, 1.0 - (pos - 0.72) / 0.28);
        };
    }

    private int chooseLeadPitch(
            int previous,
            boolean ending,
            int bar,
            ContourProfile contour,
            int registerAnchor) {
        double[] weights = new double[melodyPool.length];
        double total = 0;
        double arc = phraseArcFactor(bar, contour);
        int targetCenter = clamp((int) Math.round(registerAnchor + (arc - 0.4) * 10), 53, 78);

        for (int i = 0; i < melodyPool.length; i++) {
            int p = melodyPool[i];
            int interval = Math.abs(p - previous);
            double w = 1.0;

            if (interval <= 2) w *= 3.0;
            else if (interval <= 5) w *= 2.1;
            else if (interval <= 9) w *= 0.85;
            else w *= 0.22;

            if (p > previous) w *= moodAscendingWeight();
            else if (p < previous) w *= moodDescendingWeight();

            if (Math.abs(p - targetCenter) <= 5) w *= 1.45;
            if (ending && (p % 12 == tonic)) w *= 7.5;
            if (p < 55 || p > 79) w *= 0.55;

            weights[i] = w;
            total += w;
        }

        double r = rng.nextDouble() * total;
        for (int i = 0; i < weights.length; i++) {
            r -= weights[i];
            if (r <= 0) return melodyPool[i];
        }
        return melodyPool[melodyPool.length / 2];
    }

    private int chooseCadentialApproachPitch(int previous, int targetTonic) {
        int tonicIdx = poolIndexOf(targetTonic);
        List<Integer> candidates = new ArrayList<>();
        if (tonicIdx - 1 >= 0) candidates.add(melodyPool[tonicIdx - 1]); // leading / subtonic
        if (tonicIdx + 1 < melodyPool.length) candidates.add(melodyPool[tonicIdx + 1]); // supertonic
        if (tonicIdx - 2 >= 0) candidates.add(melodyPool[tonicIdx - 2]); // submediant/dominant
        if (candidates.isEmpty()) return targetTonic;

        // Prefer smooth approach from previous note
        candidates.sort(Comparator.comparingInt(p -> Math.abs(p - previous)));
        return candidates.get(rng.nextInt(Math.min(2, candidates.size())));
    }

    private int chooseHalfCadencePitch(Composition c, int bar, int previous) {
        int[] chord = chordForBar(c, bar);
        int thirdPc = chord[1];
        int fifthPc = chord[2];
        int best = nearestPoolPitch(previous);
        int bestDist = Integer.MAX_VALUE;
        for (int p : melodyPool) {
            int pc = Math.floorMod(p, 12);
            if (pc == fifthPc || pc == thirdPc) {
                int dist = Math.abs(p - previous);
                if (dist < bestDist) {
                    bestDist = dist;
                    best = p;
                }
            }
        }
        return best;
    }

    private int[] chooseFirstBarRhythm(RhythmProfile profile) {
        if (!config.motifEnabled) {
            return chooseRhythmForBar(profile, 0, false, false);
        }
        List<int[]> candidates = new ArrayList<>();
        for (int idx : preferredRhythmIndices(profile)) {
            if (RHYTHMS[idx].length >= Math.min(config.motifLength, 6)) {
                candidates.add(RHYTHMS[idx]);
            }
        }
        if (candidates.isEmpty()) {
            for (int[] r : RHYTHMS) {
                if (r.length >= Math.min(config.motifLength, 6)) {
                    candidates.add(r);
                }
            }
        }
        if (candidates.isEmpty()) {
            return chooseRhythmForBar(profile, 0, false, false);
        }
        return candidates.get(rng.nextInt(candidates.size())).clone();
    }

    private int[] chooseRhythmForBar(
            RhythmProfile profile,
            int bar,
            boolean isMidPhraseEnd,
            boolean isFinalBar) {
        if (isFinalBar) {
            int[] finalPatterns = {9, 10, 11, 14, 17, 19};
            return RHYTHMS[finalPatterns[rng.nextInt(finalPatterns.length)]].clone();
        }
        if (isMidPhraseEnd) {
            int[] midPatterns = {9, 10, 11, 14, 17, 3};
            return RHYTHMS[midPatterns[rng.nextInt(midPatterns.length)]].clone();
        }
        int[] preferred = preferredRhythmIndices(profile);
        int idx = preferred[rng.nextInt(preferred.length)];
        return RHYTHMS[idx].clone();
    }

    private int[] preferredRhythmIndices(RhythmProfile profile) {
        return switch (profile) {
            case LYRICAL -> new int[]{0, 3, 4, 8, 9, 10, 17};
            case FLOWING -> new int[]{0, 4, 6, 14, 16, 18};
            case SYNCOPATED -> new int[]{2, 5, 6, 7, 12, 13, 15};
            case DRIVING -> new int[]{1, 2, 7, 12, 13, 16, 18};
            case SPACIOUS -> new int[]{3, 8, 9, 10, 11, 15, 17};
        };
    }

    public int[] chordForBar(int bar) {
        return chordForBar(2, bar);
    }

    public int[] chordForBar(Composition c, int bar) {
        if (c != null && config.bars > 0 && bar == config.bars - 1) {
            // Final bar resolves cleanly to tonic harmony
            return buildTriadFromRootIndex(0);
        }
        int progIdx = c != null ? Math.floorMod(c.progressionIndex, CHORD_PROGRESSIONS.length) : 2;
        return chordForBar(progIdx, bar);
    }

    private int[] chordForBar(int progressionIndex, int bar) {
        int[] template = CHORD_PROGRESSIONS[Math.floorMod(progressionIndex, CHORD_PROGRESSIONS.length)];
        int degree = template[Math.floorMod(bar, template.length)];
        int rootIndex = Math.min(degree, pitchClasses.length - 1);
        return buildTriadFromRootIndex(rootIndex);
    }

    private int[] buildTriadFromRootIndex(int rootIndex) {
        int root = pitchClasses[Math.floorMod(rootIndex, pitchClasses.length)];
        int third = pitchClasses[Math.floorMod(rootIndex + 2, pitchClasses.length)];
        int fifth = pitchClasses[Math.floorMod(rootIndex + 4, pitchClasses.length)];
        return new int[]{root, third, fifth};
    }

    // ---------------- ARRANGEMENT EXTRACTION (ALL 5 TRACKS) ----------------

    public ArrangementData buildArrangementData(Composition c) {
        ArrangementData data = new ArrangementData();
        data.bars = c.bars;
        data.motifPitches = c.motif;
        data.motifNoteNames = new ArrayList<>();
        for (int p : c.motif) {
            data.motifNoteNames.add(midiToNoteName(p));
        }
        data.orchestrationSummary = c.orchestrationSummary;

        data.chords = new ArrayList<>();
        data.notes = new ArrayList<>();

        double secondsPerBeat = 60.0 / config.bpm;
        double secondsPerTick = secondsPerBeat / PPQ;

        StringsMode stringsMode = parseEnumOrDefault(c.stringsMode, StringsMode.OCTAVE_DOUBLE);
        CelloMode celloMode = parseEnumOrDefault(c.celloMode, CelloMode.SUSTAINED_COUNTER);
        PadMode padMode = parseEnumOrDefault(c.padMode, PadMode.CLOSE_TRIAD);
        BassMode bassMode = parseEnumOrDefault(c.bassMode, BassMode.PEDAL_WHOLE);

        long barStart = 0;
        int soundingCount = 0;
        long barDuration = 4L * PPQ;

        for (int b = 0; b < c.bars.size(); b++) {
            List<NoteEvent> bar = c.bars.get(b);
            int[] chord = chordForBar(c, b);
            int[] nextChord = chordForBar(c, Math.min(b + 1, c.bars.size() - 1));
            long t = barStart;

            for (NoteEvent e : bar) {
                long dur = e.eighths * (long) EIGHTH;
                long pianoDur = e.pitch >= 0 ? Math.max(60, dur - 18) : dur;

                data.notes.add(createTrackNote(
                    "piano", 0, 0, b + 1, e.pitch, e.velocity,
                    t, pianoDur, e.eighths, secondsPerTick
                ));
                if (e.pitch >= 0) {
                    soundingCount++;
                }

                if (e.pitch >= 0 && config.addStrings && b >= c.stringsEntryBar && stringsMode != StringsMode.SUSTAINED_SWELL) {
                    int stringPitch;
                    if (stringsMode == StringsMode.UPPER_HARMONY) {
                        stringPitch = fitOctaveInRange(chooseUpperHarmonyPc(e.pitch, chord), 60, 91);
                    } else {
                        stringPitch = fitOctaveInRange(e.pitch, 60, 91, e.pitch + 12);
                    }
                    int stringVel = clamp(e.velocity - 28, 35, 78);
                    long stringDur = Math.max(80, dur - 25);
                    data.notes.add(createTrackNote(
                        "strings", 1, 48, b + 1, stringPitch, stringVel,
                        t, stringDur, e.eighths, secondsPerTick
                    ));
                    soundingCount++;
                }
                t += dur;
            }

            if (config.addStrings && b >= c.stringsEntryBar && stringsMode == StringsMode.SUSTAINED_SWELL) {
                int s1 = fitOctaveInRange(chord[2], 64, 79);
                int s2 = fitOctaveInRange(chord[1], 72, 86);
                int vel = clamp(moodVelocity() - 20, 40, 80);
                data.notes.add(createTrackNote(
                    "strings", 1, 48, b + 1, s1, vel,
                    barStart, barDuration - 35, 8, secondsPerTick
                ));
                data.notes.add(createTrackNote(
                    "strings", 1, 48, b + 1, s2, vel - 4,
                    barStart, barDuration - 35, 8, secondsPerTick
                ));
                soundingCount += 2;
            }

            BarChordInfo chordInfo = new BarChordInfo();
            chordInfo.bar = b + 1;
            chordInfo.pitchClasses = List.of(chord[0], chord[1], chord[2]);
            chordInfo.noteNames = List.of(
                NOTE_NAMES_SHARP[Math.floorMod(chord[0], 12)],
                NOTE_NAMES_SHARP[Math.floorMod(chord[1], 12)],
                NOTE_NAMES_SHARP[Math.floorMod(chord[2], 12)]
            );
            chordInfo.chordLabel = String.join("-", chordInfo.noteNames);
            data.chords.add(chordInfo);

            if (config.addPads) {
                soundingCount += emitPadNotes(data, b, barStart, barDuration, chord, padMode, secondsPerTick);
            }

            if (config.addBass) {
                soundingCount += emitBassNotes(data, b, barStart, barDuration, chord, nextChord, bassMode, secondsPerTick);
            }

            if (config.addCello) {
                soundingCount += emitCelloNotes(data, b, barStart, barDuration, chord, celloMode, secondsPerTick);
            }

            barStart += barDuration;
        }

        data.totalNotes = soundingCount;
        data.totalBeats = c.bars.size() * 4.0;
        data.durationSeconds = round4(barStart * secondsPerTick);
        return data;
    }

    private int emitPadNotes(
            ArrangementData data, int b, long barStart, long barDuration,
            int[] chord, PadMode mode, double secondsPerTick) {
        int added = 0;
        if (mode == PadMode.OPEN_SPREAD) {
            int pRoot = fitOctaveInRange(chord[0], 48, 59);
            int pFifth = fitOctaveInRange(chord[2], 55, 67);
            int pThird = fitOctaveInRange(chord[1], 60, 71);
            for (int p : new int[]{pRoot, pFifth, pThird}) {
                data.notes.add(createTrackNote("pad", 3, 89, b + 1, p, 42, barStart, barDuration - 40, 8, secondsPerTick));
                added++;
            }
        } else if (mode == PadMode.HALF_BAR_SWELL) {
            long halfDur = barDuration / 2;
            for (int half = 0; half < 2; half++) {
                long start = barStart + half * halfDur;
                int vel = half == 0 ? 40 : 45;
                for (int pc : chord) {
                    int p = fitOctaveInRange(pc, 48 + (half * 12 % 12), 64);
                    data.notes.add(createTrackNote("pad", 3, 89, b + 1, p, vel, start, halfDur - 30, 4, secondsPerTick));
                    added++;
                }
            }
        } else {
            for (int pc : chord) {
                int p = fitOctaveInRange(pc, 48, 63);
                data.notes.add(createTrackNote("pad", 3, 89, b + 1, p, 42, barStart, barDuration - 40, 8, secondsPerTick));
                added++;
            }
        }
        return added;
    }

    private int emitBassNotes(
            ArrangementData data, int b, long barStart, long barDuration,
            int[] chord, int[] nextChord, BassMode mode, double secondsPerTick) {
        if (mode == BassMode.ROOT_FIFTH_PULSE) {
            long halfDur = barDuration / 2;
            int root = fitOctaveInRange(chord[0], 36, 47);
            int fifth = fitOctaveInRange(chord[2], 36, 51);
            data.notes.add(createTrackNote("bass", 4, 43, b + 1, root, 66, barStart, halfDur - 30, 4, secondsPerTick));
            data.notes.add(createTrackNote("bass", 4, 43, b + 1, fifth, 58, barStart + halfDur, halfDur - 30, 4, secondsPerTick));
            return 2;
        }
        if (mode == BassMode.CADENTIAL_WALK) {
            long beat3Ticks = 3L * PPQ;
            long beat1Ticks = PPQ;
            int root = fitOctaveInRange(chord[0], 36, 47);
            int approachPc = nextChord[2];
            int approach = fitOctaveInRange(approachPc, 36, 50);
            data.notes.add(createTrackNote("bass", 4, 43, b + 1, root, 66, barStart, beat3Ticks - 25, 6, secondsPerTick));
            data.notes.add(createTrackNote("bass", 4, 43, b + 1, approach, 56, barStart + beat3Ticks, beat1Ticks - 25, 2, secondsPerTick));
            return 2;
        }
        int bassPitch = fitOctaveInRange(chord[0], 36, 47);
        data.notes.add(createTrackNote("bass", 4, 43, b + 1, bassPitch, 65, barStart, barDuration - 35, 8, secondsPerTick));
        return 1;
    }

    private int emitCelloNotes(
            ArrangementData data, int b, long barStart, long barDuration,
            int[] chord, CelloMode mode, double secondsPerTick) {
        if (mode == CelloMode.TWO_BEAT_COUNTER) {
            long halfDur = barDuration / 2;
            int p1 = fitOctaveInRange(chord[(b + 1) % 3], 48, 60);
            int p2 = fitOctaveInRange(chord[(b + 2) % 3], 48, 62);
            data.notes.add(createTrackNote("cello", 2, 42, b + 1, p1, 52, barStart, halfDur - 30, 4, secondsPerTick));
            data.notes.add(createTrackNote("cello", 2, 42, b + 1, p2, 50, barStart + halfDur, halfDur - 30, 4, secondsPerTick));
            return 2;
        }
        if (mode == CelloMode.LYRICAL_STEP) {
            long halfDur = 2L * PPQ;
            long qDur = PPQ;
            int p1 = fitOctaveInRange(chord[1], 48, 60);
            int p2 = fitOctaveInRange(chord[2], 48, 63);
            int p3 = fitOctaveInRange(chord[0], 48, 60);
            data.notes.add(createTrackNote("cello", 2, 42, b + 1, p1, 53, barStart, halfDur - 25, 4, secondsPerTick));
            data.notes.add(createTrackNote("cello", 2, 42, b + 1, p2, 49, barStart + halfDur, qDur - 20, 2, secondsPerTick));
            data.notes.add(createTrackNote("cello", 2, 42, b + 1, p3, 51, barStart + halfDur + qDur, qDur - 20, 2, secondsPerTick));
            return 3;
        }
        int celloPc = chord[(b + 1) % chord.length];
        int celloPitch = fitOctaveInRange(celloPc, 48, 59);
        data.notes.add(createTrackNote("cello", 2, 42, b + 1, celloPitch, 52, barStart, barDuration - 35, 8, secondsPerTick));
        return 1;
    }

    private int chooseUpperHarmonyPc(int leadPitch, int[] chord) {
        int leadPc = Math.floorMod(leadPitch, 12);
        for (int pc : chord) {
            if (pc != leadPc) return pc;
        }
        return chord[0];
    }

    private TrackNoteInfo createTrackNote(
            String track, int channel, int program, int bar,
            int pitch, int velocity, long startTick, long durationTick,
            int eighths, double secondsPerTick) {
        TrackNoteInfo info = new TrackNoteInfo();
        info.track = track;
        info.channel = channel;
        info.program = program;
        info.bar = bar;
        info.pitch = pitch;
        info.noteName = pitch < 0 ? "Rest" : midiToNoteName(pitch);
        info.velocity = velocity;
        info.startTick = startTick;
        info.durationTick = durationTick;
        info.startBeat = round4((double) startTick / PPQ);
        info.durationBeats = round4((double) durationTick / PPQ);
        info.startSeconds = round4(startTick * secondsPerTick);
        info.durationSeconds = round4(durationTick * secondsPerTick);
        info.eighths = eighths;
        return info;
    }

    // ---------------- MIDI ARRANGEMENT ----------------

    public byte[] writeMidiToBytes(Composition c) throws Exception {
        ArrangementData arrangement = buildArrangementData(c);
        return writeMidiFromArrangement(arrangement);
    }

    public byte[] writeMidiFromArrangement(ArrangementData arrangement) throws Exception {
        Sequence seq = new Sequence(Sequence.PPQ, PPQ);
        Track lead = seq.createTrack();
        addTempo(lead);
        addProgram(lead, 0, 0);          // Acoustic Grand Piano

        Track strings = seq.createTrack();
        if (config.addStrings) addProgram(strings, 1, 48); // String Ensemble 1

        Track cello = seq.createTrack();
        if (config.addCello) addProgram(cello, 2, 42);      // Cello

        Track pad = seq.createTrack();
        if (config.addPads) addProgram(pad, 3, 89);         // Warm Pad

        Track bass = seq.createTrack();
        if (config.addBass) addProgram(bass, 4, 43);        // Contrabass

        Map<String, Track> trackMap = Map.of(
            "piano", lead,
            "strings", strings,
            "cello", cello,
            "pad", pad,
            "bass", bass
        );

        if (arrangement != null && arrangement.notes != null) {
            for (TrackNoteInfo note : arrangement.notes) {
                if (note.pitch < 0) continue;
                if ("strings".equals(note.track) && !config.addStrings) continue;
                if ("cello".equals(note.track) && !config.addCello) continue;
                if ("pad".equals(note.track) && !config.addPads) continue;
                if ("bass".equals(note.track) && !config.addBass) continue;

                Track target = trackMap.get(note.track);
                if (target != null) {
                    addNote(target, note.channel, note.pitch, note.velocity, note.startTick, note.durationTick);
                }
            }
        }

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        MidiSystem.write(seq, 1, baos);
        return baos.toByteArray();
    }

    private void addTempo(Track track) throws Exception {
        int micros = 60000000 / config.bpm;
        byte[] data = {
            (byte) ((micros >> 16) & 0xFF),
            (byte) ((micros >> 8) & 0xFF),
            (byte) (micros & 0xFF)
        };
        MetaMessage tempo = new MetaMessage();
        tempo.setMessage(0x51, data, 3);
        track.add(new MidiEvent(tempo, 0));
    }

    private void addProgram(Track track, int channel, int program) throws Exception {
        ShortMessage pc = new ShortMessage();
        pc.setMessage(ShortMessage.PROGRAM_CHANGE, channel, program, 0);
        track.add(new MidiEvent(pc, 0));
    }

    private void addNote(Track track, int channel, int pitch, int velocity,
                         long start, long duration) throws Exception {
        ShortMessage on = new ShortMessage();
        on.setMessage(ShortMessage.NOTE_ON, channel, clamp(pitch, 0, 127),
                clamp(velocity, 1, 127));
        track.add(new MidiEvent(on, start));

        ShortMessage off = new ShortMessage();
        off.setMessage(ShortMessage.NOTE_OFF, channel, clamp(pitch, 0, 127), 0);
        track.add(new MidiEvent(off, start + Math.max(1, duration)));
    }

    // ---------------- MUSICXML LEAD SHEET ----------------

    public String writeMusicXmlToString(Composition c, String title) {
        StringBuilder x = new StringBuilder();
        x.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        x.append("<score-partwise version=\"4.0\"><work><work-title>")
         .append(xmlEscape(title))
         .append("</work-title></work>");
        x.append("<part-list><score-part id=\"P1\"><part-name>Lead Melody</part-name>")
         .append("</score-part></part-list><part id=\"P1\">");

        int divisions = 2; // one quarter note = 2 divisions; eighth = 1
        for (int b = 0; b < c.bars.size(); b++) {
            x.append("<measure number=\"").append(b + 1).append("\">");
            if (b == 0) {
                x.append("<attributes><divisions>").append(divisions)
                 .append("</divisions><time><beats>4</beats><beat-type>4</beat-type></time>")
                 .append("<clef><sign>G</sign><line>2</line></clef></attributes>");
                x.append("<direction placement=\"above\"><direction-type><metronome>")
                 .append("<beat-unit>quarter</beat-unit><per-minute>").append(config.bpm)
                 .append("</per-minute></metronome></direction-type></direction>");
            }

            for (NoteEvent e : c.bars.get(b)) {
                x.append("<note>");
                if (e.pitch < 0) {
                    x.append("<rest/>");
                } else {
                    appendXmlPitch(x, e.pitch);
                }
                x.append("<duration>").append(e.eighths).append("</duration>");
                x.append("<type>").append(noteType(e.eighths)).append("</type>");
                if (e.eighths == 3 || e.eighths == 6) x.append("<dot/>");
                x.append("</note>");
            }
            x.append("</measure>");
        }
        x.append("</part></score-partwise>");
        return x.toString();
    }

    private void appendXmlPitch(StringBuilder x, int midi) {
        String[] step = {"C","C","D","D","E","F","F","G","G","A","A","B"};
        int[] alter =      {0, 1, 0, 1, 0, 0, 1, 0, 1, 0, 1, 0};
        int pc = Math.floorMod(midi, 12);
        int octave = midi / 12 - 1;
        x.append("<pitch><step>").append(step[pc]).append("</step>");
        if (alter[pc] != 0) x.append("<alter>").append(alter[pc]).append("</alter>");
        x.append("<octave>").append(octave).append("</octave></pitch>");
    }

    private String noteType(int eighths) {
        return switch (eighths) {
            case 1 -> "eighth";
            case 2 -> "quarter";
            case 3 -> "quarter";
            case 4 -> "half";
            case 6 -> "half";
            case 8 -> "whole";
            default -> "eighth";
        };
    }

    // ---------------- HELPERS ----------------

    private int nearestTonic(int around) {
        int best = melodyPool[0];
        int distance = Integer.MAX_VALUE;
        for (int p : melodyPool) {
            if (p % 12 == tonic && Math.abs(p - around) < distance) {
                best = p;
                distance = Math.abs(p - around);
            }
        }
        return best;
    }

    private int nearestPoolPitch(int target) {
        int best = melodyPool[0];
        int distance = Integer.MAX_VALUE;
        for (int p : melodyPool) {
            if (Math.abs(p - target) < distance) {
                best = p;
                distance = Math.abs(p - target);
            }
        }
        return best;
    }

    private int poolIndexOf(int pitch) {
        int bestIdx = 0;
        int bestDist = Integer.MAX_VALUE;
        for (int i = 0; i < melodyPool.length; i++) {
            int d = Math.abs(melodyPool[i] - pitch);
            if (d < bestDist) {
                bestDist = d;
                bestIdx = i;
            }
        }
        return bestIdx;
    }

    private int moveInPool(int pitch, int steps) {
        int index = poolIndexOf(pitch);
        return melodyPool[clamp(index + steps, 0, melodyPool.length - 1)];
    }

    private int fitOctaveInRange(int pitchOrPc, int minMidi, int maxMidi) {
        return fitOctaveInRange(pitchOrPc, minMidi, maxMidi, minMidi);
    }

    private int fitOctaveInRange(int pitchOrPc, int minMidi, int maxMidi, int preferredPitch) {
        int pc = Math.floorMod(pitchOrPc, 12);
        int best = -1;
        int bestDist = Integer.MAX_VALUE;
        for (int midi = minMidi; midi <= maxMidi; midi++) {
            if (Math.floorMod(midi, 12) == pc) {
                int dist = Math.abs(midi - preferredPitch);
                if (dist < bestDist) {
                    bestDist = dist;
                    best = midi;
                }
            }
        }
        if (best >= 0) return best;
        // Fallback: preserve pitch class even if outside tight window
        int base = 48 + pc;
        while (base < minMidi && base + 12 <= 127) base += 12;
        while (base > maxMidi && base - 12 >= 0) base -= 12;
        return base;
    }

    private int lastSoundingPitch(List<NoteEvent> events, int fallback) {
        for (int i = events.size() - 1; i >= 0; i--) {
            if (events.get(i).pitch >= 0) return events.get(i).pitch;
        }
        return fallback;
    }

    private int moodVelocity() {
        return switch (config.mood) {
            case "SAD" -> 65;
            case "ROMANTIC" -> 73;
            case "DARK" -> 82;
            case "HOPEFUL" -> 84;
            case "EPIC" -> 100;
            default -> 76;
        };
    }

    private double moodAscendingWeight() {
        return switch (config.mood) {
            case "SAD" -> 0.85;
            case "DARK" -> 0.9;
            case "HOPEFUL", "EPIC" -> 1.35;
            default -> 1.0;
        };
    }

    private double moodDescendingWeight() {
        return switch (config.mood) {
            case "SAD", "EMOTIONAL" -> 1.2;
            case "HOPEFUL", "EPIC" -> 0.9;
            default -> 1.0;
        };
    }

    private double moodRestProbabilityForProfile(RhythmProfile profile) {
        double base = switch (config.mood) {
            case "SAD", "EMOTIONAL" -> 0.13;
            case "ROMANTIC" -> 0.10;
            case "DARK" -> 0.08;
            case "EPIC" -> 0.025;
            default -> 0.06;
        };
        return switch (profile) {
            case SPACIOUS -> Math.min(0.20, base + 0.04);
            case DRIVING -> Math.max(0.015, base * 0.5);
            default -> base;
        };
    }

    public String leadSignature(Composition c) {
        StringBuilder s = new StringBuilder();
        s.append(config.mood).append('|').append(config.bpm).append('|')
         .append(config.bars).append('|').append(tonic).append('|');
        for (int pc : pitchClasses) {
            s.append(pc).append(',');
        }
        for (List<NoteEvent> bar : c.bars) {
            s.append('/');
            for (NoteEvent e : bar) {
                s.append(e.pitch).append(':').append(e.eighths).append(',');
            }
        }
        return s.toString();
    }

    public String fingerprint(Composition c) {
        StringBuilder s = new StringBuilder();
        s.append(config.mood)
         .append('|').append(config.bpm)
         .append('|').append(config.bars)
         .append('|').append(tonic)
         .append('|').append(config.motifEnabled ? 1 : 0)
         .append(':').append(config.motifLength)
         .append(':').append(config.motifVariation)
         .append('|').append(config.addStrings ? 'S' : '-')
         .append(config.addCello ? 'C' : '-')
         .append(config.addPads ? 'P' : '-')
         .append(config.addBass ? 'B' : '-')
         .append('|').append(c.progressionIndex)
         .append(':').append(c.stringsMode).append('@').append(c.stringsEntryBar)
         .append(':').append(c.celloMode)
         .append(':').append(c.padMode)
         .append(':').append(c.bassMode)
         .append('|');
        for (int pc : pitchClasses) {
            s.append(pc).append(',');
        }
        for (List<NoteEvent> bar : c.bars) {
            s.append('/');
            for (NoteEvent e : bar) {
                s.append(e.pitch).append(':').append(e.eighths).append(',');
            }
        }
        return s.toString();
    }

    public static String sha256Hex(String value) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (byte b : digest) {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        } catch (Exception e) {
            throw new IllegalStateException("Failed to hash fingerprint", e);
        }
    }

    public static String midiToNoteName(int midi) {
        if (midi < 0) return "Rest";
        int pc = Math.floorMod(midi, 12);
        int octave = midi / 12 - 1;
        return NOTE_NAMES_SHARP[pc] + octave;
    }

    private static <E extends Enum<E>> E parseEnumOrDefault(String value, E fallback) {
        if (value == null || value.isBlank()) return fallback;
        try {
            @SuppressWarnings("unchecked")
            Class<E> cls = (Class<E>) fallback.getClass();
            return Enum.valueOf(cls, value);
        } catch (IllegalArgumentException e) {
            return fallback;
        }
    }

    private static String formatEnumLabel(String name) {
        if (name == null) return "";
        String[] parts = name.toLowerCase(Locale.ROOT).split("_");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) sb.append(' ');
            if (!parts[i].isEmpty()) {
                sb.append(Character.toUpperCase(parts[i].charAt(0))).append(parts[i].substring(1));
            }
        }
        return sb.toString();
    }

    private static int clamp(int n, int min, int max) {
        return Math.max(min, Math.min(max, n));
    }

    private static double round4(double v) {
        return Math.round(v * 10000.0) / 10000.0;
    }

    private static String xmlEscape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;")
                .replace(">", "&gt;").replace("\"", "&quot;");
    }
}
