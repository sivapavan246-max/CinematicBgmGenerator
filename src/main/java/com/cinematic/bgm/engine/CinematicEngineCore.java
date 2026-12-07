package com.cinematic.bgm.engine;

import javax.sound.midi.*;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Thread-safe, request-scoped integration of CinematicBGMEngine.java.
 * Provides tonic-aware scale recognition, diatonic chord construction
 * (major, minor, diminished, augmented, suspended), modal/key-appropriate
 * chord progressions, voice leading across all 5 tracks, motif development,
 * phrase-ending harmonic resolution, MIDI/MusicXML export, and batch deduplication.
 */
public class CinematicEngineCore {

    public static final int PPQ = 480;
    public static final int EIGHTH = PPQ / 2;

    public static final Set<String> SUPPORTED_MOODS = Set.of(
        "EMOTIONAL", "ROMANTIC", "SAD", "DARK", "THRILLER", "HORROR", "HOPEFUL", "EPIC"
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

    private static final String[] NOTE_NAMES_SHARP = {
        "C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B"
    };

    private static final String[] NOTE_NAMES_FLAT = {
        "C", "Db", "D", "Eb", "E", "F", "Gb", "G", "Ab", "A", "Bb", "B"
    };

    public enum ScaleType {
        MAJOR("Major (Ionian)"),
        NATURAL_MINOR("Natural Minor (Aeolian)"),
        HARMONIC_MINOR("Harmonic Minor"),
        MELODIC_MINOR("Melodic Minor"),
        DORIAN("Dorian"),
        PHRYGIAN("Phrygian"),
        LYDIAN("Lydian"),
        MIXOLYDIAN("Mixolydian"),
        LOCRIAN("Locrian"),
        MAJOR_HEXATONIC("Major Hexatonic"),
        MAJOR_PENTATONIC("Major Pentatonic"),
        MINOR_PENTATONIC("Minor Pentatonic"),
        CUSTOM("Custom Mode");

        private final String displayName;

        ScaleType(String displayName) {
            this.displayName = displayName;
        }

        public String displayName() {
            return displayName;
        }
    }

    public enum ChordQuality {
        MAJOR("", true),
        MINOR("m", false),
        DIMINISHED("dim", false),
        AUGMENTED("aug", true),
        SUS4("sus4", true),
        SUS2("sus2", true),
        MAJOR_NO5("(no5)", true),
        MINOR_NO5("m(no5)", false),
        DYAD("5", true),
        ADD9("add9", true),
        MINOR_ADD9("madd9", false),
        MAJOR_6("6", true),
        MINOR_6("m6", false),
        MAJOR_7("maj7", true),
        MINOR_7("m7", false),
        DOMINANT_7("7", true),
        HALF_DIMINISHED("m7b5", false),
        DIMINISHED_7("dim7", false);

        private final String suffix;
        private final boolean uppercaseRoman;

        ChordQuality(String suffix, boolean uppercaseRoman) {
            this.suffix = suffix;
            this.uppercaseRoman = uppercaseRoman;
        }

        public String suffix() {
            return suffix;
        }

        public boolean uppercaseRoman() {
            return uppercaseRoman;
        }
    }

    public static class DiatonicChord {
        public final int degreeIndex; // 0-based index in tonic-ordered pitchClasses
        public final int rootPc;
        public final int thirdPc;
        public final int fifthPc;
        public final int extensionPc; // -1 if pure triad/sus
        public final ChordQuality quality;
        public final String symbol;
        public final String romanNumeral;

        public DiatonicChord(
                int degreeIndex, int rootPc, int thirdPc, int fifthPc,
                ChordQuality quality, String symbol, String romanNumeral) {
            this(degreeIndex, rootPc, thirdPc, fifthPc, -1, quality, symbol, romanNumeral);
        }

        public DiatonicChord(
                int degreeIndex, int rootPc, int thirdPc, int fifthPc, int extensionPc,
                ChordQuality quality, String symbol, String romanNumeral) {
            this.degreeIndex = degreeIndex;
            this.rootPc = rootPc;
            this.thirdPc = thirdPc;
            this.fifthPc = fifthPc;
            this.extensionPc = extensionPc;
            this.quality = quality;
            this.symbol = symbol;
            this.romanNumeral = romanNumeral;
        }

        public int[] toTriadArray() {
            return new int[]{rootPc, thirdPc, fifthPc};
        }

        public int[] toExtendedArray() {
            if (extensionPc >= 0 && extensionPc != rootPc && extensionPc != thirdPc && extensionPc != fifthPc) {
                return new int[]{rootPc, thirdPc, fifthPc, extensionPc};
            }
            return toTriadArray();
        }

        public boolean containsPitchClass(int pc) {
            int norm = Math.floorMod(pc, 12);
            return norm == rootPc || norm == thirdPc || norm == fifthPc
                || (extensionPc >= 0 && norm == extensionPc);
        }
    }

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

    public enum SectionRole {
        INTRO, BUILDUP, CLIMAX, RESOLUTION
    }

    public enum HarmonicStrategy {
        AUTO, TONAL_FOUNDATION, MODAL_DRIFT, TENSE_CHROMATIC_COLOR, ANTHEMIC_LIFT, SUSPENSE_PEDAL
    }

    public enum EndingStyle {
        AUTO, AUTHENTIC_RESOLVE, PLAGAL_WARM, UNRESOLVED_SUSPENSE
    }

    /**
     * Immutable, validated snapshot indicating whether intentional Creative Director
     * musical direction is active. Active ONLY when a valid non-AUTO musical
     * directive is intentionally supplied; legacy requests, 12+ bar lengths, and
     * default section hints retain Phase 5 compatibility (active = false).
     */
    public static final class CreativeDirectionProfile {
        private final boolean active;
        private final RhythmProfile rhythmProfileHint;
        private final ContourProfile contourProfileHint;
        private final HarmonicStrategy harmonicStrategy;
        private final EndingStyle endingStyle;
        private final Boolean climaxApexLift;

        private CreativeDirectionProfile(
                boolean active,
                RhythmProfile rhythmProfileHint,
                ContourProfile contourProfileHint,
                HarmonicStrategy harmonicStrategy,
                EndingStyle endingStyle,
                Boolean climaxApexLift) {
            this.active = active;
            this.rhythmProfileHint = rhythmProfileHint;
            this.contourProfileHint = contourProfileHint;
            this.harmonicStrategy = harmonicStrategy;
            this.endingStyle = endingStyle;
            this.climaxApexLift = climaxApexLift;
        }

        public boolean active() { return active; }
        public RhythmProfile rhythmProfileHint() { return rhythmProfileHint; }
        public ContourProfile contourProfileHint() { return contourProfileHint; }
        public HarmonicStrategy harmonicStrategy() { return harmonicStrategy; }
        public EndingStyle endingStyle() { return endingStyle; }
        public Boolean climaxApexLift() { return climaxApexLift; }

        public static CreativeDirectionProfile resolve(EngineConfig cfg) {
            if (cfg == null) {
                return new CreativeDirectionProfile(false, null, null, HarmonicStrategy.AUTO, EndingStyle.AUTO, null);
            }
            RhythmProfile rhythm = validateOptionalEnum(cfg.rhythmProfileHint, RhythmProfile.class, "rhythmProfileHint");
            ContourProfile contour = validateOptionalEnum(cfg.contourProfileHint, ContourProfile.class, "contourProfileHint");
            HarmonicStrategy hStrat = validateOptionalEnum(cfg.harmonicStrategy, HarmonicStrategy.class, "harmonicStrategy");
            EndingStyle endStyle = validateOptionalEnum(cfg.endingStyle, EndingStyle.class, "endingStyle");
            HarmonicStrategy effectiveStrat = hStrat != null ? hStrat : HarmonicStrategy.AUTO;
            EndingStyle effectiveEnd = endStyle != null ? endStyle : EndingStyle.AUTO;
            boolean isActive = (rhythm != null)
                || (contour != null)
                || (effectiveStrat != HarmonicStrategy.AUTO)
                || (effectiveEnd != EndingStyle.AUTO)
                || (cfg.climaxApexLift != null);
            return new CreativeDirectionProfile(
                isActive, rhythm, contour, effectiveStrat, effectiveEnd, cfg.climaxApexLift
            );
        }

        private static <E extends Enum<E>> E validateOptionalEnum(String raw, Class<E> enumType, String fieldName) {
            if (raw == null || raw.isBlank() || "AUTO".equalsIgnoreCase(raw.trim())) {
                return null;
            }
            try {
                return Enum.valueOf(enumType, raw.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ex) {
                throw new IllegalArgumentException(
                    "Invalid directive field '" + fieldName + "': " + raw.trim()
                        + ". Expected one of " + Arrays.toString(enumType.getEnumConstants()) + " or AUTO."
                );
            }
        }
    }

    public enum ArrangementArchetype {
        INTIMATE_SOLO_BUILD("Intimate Solo Build"),
        SYMPHONIC_SWELL("Symphonic Swell"),
        DRIVING_OSTINATO("Driving Ostinato"),
        AMBIENT_DRIFT("Ambient Drift"),
        CALL_AND_RESPONSE("Call & Response");

        private final String displayName;

        ArrangementArchetype(String displayName) {
            this.displayName = displayName;
        }

        public String displayName() {
            return displayName;
        }
    }

    public static class SectionHint {
        public String sectionName;
        public int startBar;
        public int endBar;
        public int targetEnergy;
        public String dynamicMarking;

        public SectionHint() {}

        public SectionHint(String sectionName, int startBar, int endBar, int targetEnergy, String dynamicMarking) {
            this.sectionName = sectionName;
            this.startBar = startBar;
            this.endBar = endBar;
            this.targetEnergy = targetEnergy;
            this.dynamicMarking = dynamicMarking;
        }

        public SectionHint copy() {
            return new SectionHint(sectionName, startBar, endBar, targetEnergy, dynamicMarking);
        }
    }

    public static class SectionArcInfo {
        public String sectionName;
        public String role;
        public String narrativeStage;
        public int startBar;
        public int endBar;
        public int targetEnergy;
        public String dynamicMarking;
        public List<String> activeTracks = new ArrayList<>();
    }

    public static class ExpressionEvent {
        public String track;
        public int channel;
        public int controller;
        public int value;
        public long tick;
        public int bar;
        public String type;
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
        public String archetype; // optional: null or "AUTO" selects mood-appropriate archetypes
        public List<SectionHint> sectionHints;
        public String rhythmProfileHint; // optional RhythmProfile or "AUTO"
        public String contourProfileHint; // optional ContourProfile or "AUTO"
        public String harmonicStrategy; // optional HarmonicStrategy or "AUTO"
        public Boolean climaxApexLift; // optional null (default), true (peak lift), false (restrained)
        public String endingStyle; // optional EndingStyle or "AUTO"
        public String orchestrationMode = "CLASSIC_5"; // "CLASSIC_5" (default 5-track compat) or "SYMPHONIC_ORCHESTRA"
        public Boolean addBrass; // optional null (mood auto in symphonic)
        public Boolean addPercussion; // optional null (mood auto in symphonic)
        public String sceneDescription; // optional scene text driving Phase 7.4 suspense/horror intelligence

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
            c.archetype = this.archetype;
            c.rhythmProfileHint = this.rhythmProfileHint;
            c.contourProfileHint = this.contourProfileHint;
            c.harmonicStrategy = this.harmonicStrategy;
            c.climaxApexLift = this.climaxApexLift;
            c.endingStyle = this.endingStyle;
            c.orchestrationMode = this.orchestrationMode;
            c.addBrass = this.addBrass;
            c.addPercussion = this.addPercussion;
            c.sceneDescription = this.sceneDescription;
            if (this.sectionHints != null) {
                c.sectionHints = new ArrayList<>(this.sectionHints.size());
                for (SectionHint h : this.sectionHints) {
                    if (h != null) c.sectionHints.add(h.copy());
                }
            }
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

        // Per-composition musical variation & harmonic profile
        public String archetype = ArrangementArchetype.SYMPHONIC_SWELL.name();
        public List<SectionArcInfo> sections = new ArrayList<>();
        public String rhythmProfile = RhythmProfile.LYRICAL.name();
        public String contourProfile = ContourProfile.ARCH.name();
        public int progressionIndex = 0;
        public List<Integer> barChordDegrees = new ArrayList<>();
        public List<String> barChordQualities = new ArrayList<>();
        public String stringsMode = StringsMode.OCTAVE_DOUBLE.name();
        public int stringsEntryBar = 1;
        public String celloMode = CelloMode.SUSTAINED_COUNTER.name();
        public String padMode = PadMode.CLOSE_TRIAD.name();
        public String bassMode = BassMode.PEDAL_WHOLE.name();
        public String orchestrationSummary = "";
        public long orchestrationSeed = 0L;
        public MotifSentenceEngine.MotifCell motifCell;
        public List<MotifSentenceEngine.BarPlan> phrasePlan = new ArrayList<>();
        public List<DiatonicChord> tensionBarChords;
        public SceneTensionAnalyzer.SceneCompositionDirective sceneDirective;
    }

    public static class TrackNoteInfo {
        public String track;       // piano, strings, cello, pad, bass, or extended Phase 7 orchestral track IDs
        public int channel;
        public int bank = 0;       // 0 = GM melodic bank, 128 = SF2 percussion bank (Channel 9)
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
        public List<Integer> extendedPitchClasses;
        public List<String> extendedNoteNames;
        public String chordLabel;
        public String chordSymbol;
        public String romanNumeral;
        public String quality;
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
        public String scaleName;
        public String tonicNoteName;
        public String sceneDescription;
        public String directorInterpretation;
        public String emotionalArc;
        public String dynamicsSummary;
        public String archetype;
        public String variationLabel;
        public String variationSummary;
        public String rhythmProfile;
        public String contourProfile;
        public String orchestrationMode;
        public String suspenseTrajectory;
        public String sceneDirectiveSummary;
        public List<SceneTensionAnalyzer.TensionEvent> tensionEvents;
        public List<SectionArcInfo> sections;
        public List<ExpressionEvent> expressionEvents;
    }

    public static class BatchResult {
        public List<Composition> compositions = new ArrayList<>();
        public int requested;
        public int created;
        public boolean exhausted;
        public int nearDuplicatesRejected = 0;
        public List<String> closeSimilarityWarnings = new ArrayList<>();
        public String similaritySummary = "";
    }

    private final EngineConfig config;
    private final CreativeDirectionProfile directionProfile;
    private final SceneTensionAnalyzer.SceneCompositionDirective sceneDirective;
    private final long baseSeed;
    private final Random rng;
    private long composeSequence = 0L;
    private boolean preferFlats;
    private int tonic;
    private int[] pitchClasses;          // ordered ascending from tonic (pitchClasses[0] == tonic)
    private Set<Integer> pitchClassSet;
    private ScaleType scaleType;
    private DiatonicChord[] scaleChords; // one diatonic chord per degree in pitchClasses
    private List<int[]> scaleProgressions;
    private int[] melodyPool;

    public CinematicEngineCore(EngineConfig sourceConfig) {
        this(sourceConfig, new Random().nextLong());
    }

    public CinematicEngineCore(EngineConfig sourceConfig, long randomSeed) {
        if (sourceConfig == null) {
            throw new IllegalArgumentException("Engine configuration is required.");
        }
        this.baseSeed = randomSeed;
        this.rng = new Random(randomSeed);
        this.config = sourceConfig.copy();
        validateConfig();
        this.directionProfile = CreativeDirectionProfile.resolve(this.config);
        this.sceneDirective = SceneTensionAnalyzer.analyze(this.config);
        initializePitchPool();
    }

    public boolean isCreativeDirectionActive() {
        return directionProfile.active();
    }

    public CreativeDirectionProfile getDirectionProfile() {
        return directionProfile;
    }

    public static CreativeDirectionProfile resolveDirectionProfile(EngineConfig cfg) {
        return CreativeDirectionProfile.resolve(cfg);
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
                    + ". Allowed: EMOTIONAL, ROMANTIC, SAD, DARK, THRILLER, HORROR, HOPEFUL, EPIC.");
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

    // Convert the user's note collection into a tonic-ordered scale, diatonic chord map, and pitch pool.
    private void initializePitchPool() {
        if (config.notes.length != 12) {
            throw new IllegalArgumentException("You must enter exactly 12 note names.");
        }

        int flatCount = 0;
        int sharpCount = 0;
        Set<Integer> pcs = new HashSet<>();
        for (String n : config.notes) {
            String normalizedPc = normalizePitchClassName(n);
            if (normalizedPc.length() == 2 && normalizedPc.charAt(1) == 'b') {
                flatCount++;
            } else if (normalizedPc.length() == 2 && normalizedPc.charAt(1) == '#') {
                sharpCount++;
            }
            pcs.add(noteToPc(normalizedPc));
        }
        if (pcs.size() < 4) {
            throw new IllegalArgumentException("Please provide at least four different pitch classes.");
        }

        this.preferFlats = flatCount > sharpCount;
        this.tonic = noteToPc(config.notes[0]);
        this.pitchClassSet = Collections.unmodifiableSet(pcs);

        // Order pitch classes ascending starting from the user's tonic so degree 0 is ALWAYS tonic.
        List<Integer> ordered = new ArrayList<>(pcs);
        ordered.sort(Comparator.comparingInt(pc -> Math.floorMod(pc - tonic, 12)));
        this.pitchClasses = ordered.stream().mapToInt(Integer::intValue).toArray();

        this.scaleType = detectScaleType();
        this.scaleChords = new DiatonicChord[this.pitchClasses.length];
        for (int deg = 0; deg < this.pitchClasses.length; deg++) {
            this.scaleChords[deg] = buildDiatonicChord(deg);
        }
        this.scaleProgressions = buildProgressionsForScale();

        ArrayList<Integer> pool = new ArrayList<>();
        // Comfortable lead register, roughly C3–C6.
        for (int midi = 48; midi <= 84; midi++) {
            if (pcs.contains(midi % 12)) {
                pool.add(midi);
            }
        }
        this.melodyPool = pool.stream().mapToInt(Integer::intValue).toArray();
    }

    private ScaleType detectScaleType() {
        Set<Integer> intervals = new HashSet<>();
        for (int pc : pitchClasses) {
            intervals.add(Math.floorMod(pc - tonic, 12));
        }
        if (intervals.equals(Set.of(0, 2, 4, 5, 7, 9, 11))) return ScaleType.MAJOR;
        if (intervals.equals(Set.of(0, 2, 3, 5, 7, 8, 10))) return ScaleType.NATURAL_MINOR;
        if (intervals.equals(Set.of(0, 2, 3, 5, 7, 8, 11))) return ScaleType.HARMONIC_MINOR;
        if (intervals.equals(Set.of(0, 2, 3, 5, 7, 9, 11))) return ScaleType.MELODIC_MINOR;
        if (intervals.equals(Set.of(0, 2, 3, 5, 7, 9, 10))) return ScaleType.DORIAN;
        if (intervals.equals(Set.of(0, 1, 3, 5, 7, 8, 10))) return ScaleType.PHRYGIAN;
        if (intervals.equals(Set.of(0, 2, 4, 6, 7, 9, 11))) return ScaleType.LYDIAN;
        if (intervals.equals(Set.of(0, 2, 4, 5, 7, 9, 10))) return ScaleType.MIXOLYDIAN;
        if (intervals.equals(Set.of(0, 1, 3, 5, 6, 8, 10))) return ScaleType.LOCRIAN;
        if (intervals.equals(Set.of(0, 2, 4, 7, 9, 11))) return ScaleType.MAJOR_HEXATONIC;
        if (intervals.equals(Set.of(0, 2, 4, 7, 9))) return ScaleType.MAJOR_PENTATONIC;
        if (intervals.equals(Set.of(0, 3, 5, 7, 10))) return ScaleType.MINOR_PENTATONIC;
        return ScaleType.CUSTOM;
    }

    private DiatonicChord buildDiatonicChord(int degreeIndex) {
        int root = pitchClasses[degreeIndex];
        boolean hasM3 = hasInterval(root, 4);
        boolean hasm3 = hasInterval(root, 3);
        boolean hasP5 = hasInterval(root, 7);
        boolean hasDim5 = hasInterval(root, 6);
        boolean hasAug5 = hasInterval(root, 8);
        boolean hasP4 = hasInterval(root, 5);
        boolean hasM2 = hasInterval(root, 2);

        int third;
        int fifth;
        ChordQuality quality;

        if (hasM3 && hasP5) {
            third = mod12(root + 4);
            fifth = mod12(root + 7);
            quality = ChordQuality.MAJOR;
        } else if (hasm3 && hasP5) {
            third = mod12(root + 3);
            fifth = mod12(root + 7);
            quality = ChordQuality.MINOR;
        } else if (hasm3 && hasDim5) {
            third = mod12(root + 3);
            fifth = mod12(root + 6);
            quality = ChordQuality.DIMINISHED;
        } else if (hasM3 && hasAug5) {
            third = mod12(root + 4);
            fifth = mod12(root + 8);
            quality = ChordQuality.AUGMENTED;
        } else if (hasP4 && hasP5) {
            third = mod12(root + 5);
            fifth = mod12(root + 7);
            quality = ChordQuality.SUS4;
        } else if (hasM2 && hasP5) {
            third = mod12(root + 2);
            fifth = mod12(root + 7);
            quality = ChordQuality.SUS2;
        } else if (hasM3) {
            third = mod12(root + 4);
            fifth = root;
            quality = ChordQuality.MAJOR_NO5;
        } else if (hasm3) {
            third = mod12(root + 3);
            fifth = root;
            quality = ChordQuality.MINOR_NO5;
        } else if (hasP5) {
            third = mod12(root + 7);
            fifth = root;
            quality = ChordQuality.DYAD;
        } else {
            third = pitchClasses[(degreeIndex + 1) % pitchClasses.length];
            fifth = pitchClasses[(degreeIndex + 2) % pitchClasses.length];
            quality = ChordQuality.DYAD;
        }

        String rootName = pcToName(root);
        String symbol = rootName + quality.suffix();
        String roman = buildRomanNumeral(root, quality);
        return new DiatonicChord(degreeIndex, root, third, fifth, quality, symbol, roman);
    }

    private String buildRomanNumeral(int rootPc, ChordQuality quality) {
        int interval = Math.floorMod(rootPc - tonic, 12);
        String base = switch (interval) {
            case 0 -> "I";
            case 1 -> "bII";
            case 2 -> "II";
            case 3 -> isMinorQualityScale() ? "III" : "bIII";
            case 4 -> "III";
            case 5 -> "IV";
            case 6 -> (scaleType == ScaleType.LYDIAN) ? "#IV" : "bV";
            case 7 -> "V";
            case 8 -> isMinorQualityScale() ? "VI" : "bVI";
            case 9 -> "VI";
            case 10 -> isMinorQualityScale() || scaleType == ScaleType.MIXOLYDIAN ? "VII" : "bVII";
            default -> "VII";
        };
        if (!quality.uppercaseRoman()) {
            // Preserve leading b/# accidental case while lowercasing Roman letters
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < base.length(); i++) {
                char ch = base.charAt(i);
                sb.append(ch == 'b' || ch == '#' ? ch : Character.toLowerCase(ch));
            }
            base = sb.toString();
        }
        if (quality == ChordQuality.DIMINISHED) return base + "°";
        if (quality == ChordQuality.AUGMENTED) return base + "+";
        if (quality == ChordQuality.SUS4) return base + "sus4";
        if (quality == ChordQuality.SUS2) return base + "sus2";
        return base;
    }

    private boolean isMinorQualityScale() {
        return scaleType == ScaleType.NATURAL_MINOR
            || scaleType == ScaleType.HARMONIC_MINOR
            || scaleType == ScaleType.MELODIC_MINOR
            || scaleType == ScaleType.DORIAN
            || scaleType == ScaleType.PHRYGIAN
            || scaleType == ScaleType.LOCRIAN
            || scaleType == ScaleType.MINOR_PENTATONIC;
    }

    private List<int[]> buildProgressionsForScale() {
        List<int[]> result = new ArrayList<>();
        if (pitchClasses.length == 7) {
            switch (scaleType) {
                case MAJOR -> Collections.addAll(result,
                    new int[]{0, 4, 5, 3}, // I - V - vi - IV
                    new int[]{0, 3, 4, 0}, // I - IV - V - I
                    new int[]{0, 5, 3, 4}, // I - vi - IV - V
                    new int[]{0, 2, 5, 3}, // I - iii - vi - IV
                    new int[]{5, 3, 0, 4}, // vi - IV - I - V
                    new int[]{0, 4, 1, 3}, // I - V - ii - IV
                    new int[]{0, 1, 4, 0}  // I - ii - V - I
                );
                case NATURAL_MINOR -> Collections.addAll(result,
                    new int[]{0, 5, 2, 6}, // i - VI - III - VII
                    new int[]{0, 3, 5, 4}, // i - iv - VI - v
                    new int[]{0, 6, 5, 6}, // i - VII - VI - VII
                    new int[]{0, 2, 6, 3}, // i - III - VII - iv
                    new int[]{0, 5, 3, 4}, // i - VI - iv - v
                    new int[]{0, 1, 4, 0}, // i - ii° - v - i
                    new int[]{5, 6, 0, 4}  // VI - VII - i - v
                );
                case DORIAN -> Collections.addAll(result,
                    new int[]{0, 3, 6, 0}, // i - IV - VII - i
                    new int[]{0, 6, 3, 0}, // i - VII - IV - i
                    new int[]{0, 1, 3, 4}, // i - ii - IV - v
                    new int[]{0, 2, 3, 6}, // i - III - IV - VII
                    new int[]{0, 4, 3, 6}, // i - v - IV - VII
                    new int[]{0, 2, 6, 3}  // i - III - VII - IV
                );
                case PHRYGIAN -> Collections.addAll(result,
                    new int[]{0, 1, 2, 1}, // i - II - III - II
                    new int[]{0, 1, 6, 0}, // i - II - vii - i
                    new int[]{0, 5, 1, 0}, // i - VI - II - i
                    new int[]{0, 3, 1, 6}, // i - iv - II - vii
                    new int[]{0, 2, 5, 1}, // i - III - VI - II
                    new int[]{0, 1, 4, 0}  // i - II - v° - i
                );
                case LYDIAN -> Collections.addAll(result,
                    new int[]{0, 1, 6, 0}, // I - II - vii - I
                    new int[]{0, 1, 4, 0}, // I - II - V - I
                    new int[]{0, 5, 1, 4}, // I - vi - II - V
                    new int[]{0, 4, 1, 2}, // I - V - II - iii
                    new int[]{0, 1, 3, 4}, // I - II - #iv° - V
                    new int[]{0, 2, 1, 4}  // I - iii - II - V
                );
                case HARMONIC_MINOR -> Collections.addAll(result,
                    new int[]{0, 3, 4, 0}, // i - iv - V - i
                    new int[]{0, 5, 1, 4}, // i - VI - ii° - V
                    new int[]{0, 2, 3, 4}, // i - III+ - iv - V
                    new int[]{0, 5, 3, 4}, // i - VI - iv - V
                    new int[]{0, 3, 6, 0}, // i - iv - vii° - i
                    new int[]{5, 3, 4, 0}  // VI - iv - V - i
                );
                case MELODIC_MINOR -> Collections.addAll(result,
                    new int[]{0, 1, 3, 4}, // i - ii - IV - V
                    new int[]{0, 3, 4, 0}, // i - IV - V - i
                    new int[]{0, 2, 3, 4}, // i - III+ - IV - V
                    new int[]{0, 4, 3, 0}, // i - V - IV - i
                    new int[]{0, 1, 4, 0}  // i - ii - V - i
                );
                case MIXOLYDIAN -> Collections.addAll(result,
                    new int[]{0, 6, 3, 0}, // I - VII - IV - I
                    new int[]{0, 3, 6, 0}, // I - IV - VII - I
                    new int[]{0, 4, 6, 3}, // I - v - VII - IV
                    new int[]{0, 1, 3, 6}  // I - ii - IV - VII
                );
                case LOCRIAN -> Collections.addAll(result,
                    new int[]{0, 1, 2, 1}, // i° - II - iii - II
                    new int[]{0, 5, 3, 1}, // i° - VI - iv - II
                    new int[]{0, 2, 5, 1}, // i° - iii - VI - II
                    new int[]{0, 1, 5, 3}  // i° - II - VI - iv
                );
                default -> {}
            }
        }

        if (result.isEmpty()) {
            // Hexatonic, pentatonic, or custom note pool: pick degrees that yield real triads/sus chords
            List<Integer> strong = new ArrayList<>();
            List<Integer> secondary = new ArrayList<>();
            for (DiatonicChord ch : scaleChords) {
                if (ch.degreeIndex == 0) continue;
                if (ch.quality == ChordQuality.MAJOR || ch.quality == ChordQuality.MINOR) {
                    strong.add(ch.degreeIndex);
                } else if (ch.quality == ChordQuality.SUS4 || ch.quality == ChordQuality.SUS2
                        || ch.quality == ChordQuality.DIMINISHED) {
                    secondary.add(ch.degreeIndex);
                }
            }
            List<Integer> usable = new ArrayList<>(strong);
            usable.addAll(secondary);
            if (usable.isEmpty()) {
                for (int d = 1; d < pitchClasses.length; d++) usable.add(d);
            }

            int d1 = usable.get(0);
            int d2 = usable.get(Math.min(1, usable.size() - 1));
            int d3 = usable.get(Math.min(2, usable.size() - 1));
            int dLast = usable.get(usable.size() - 1);

            result.add(new int[]{0, dLast, d2, d1});
            result.add(new int[]{0, d1, dLast, d2});
            result.add(new int[]{0, d2, d1, dLast});
            result.add(new int[]{0, d3, d2, d1});
            if (strong.size() >= 2) {
                int s1 = strong.get(0);
                int s2 = strong.get(1);
                int sLast = strong.get(strong.size() - 1);
                result.add(new int[]{0, sLast, s1, s2});
                result.add(new int[]{0, s1, s2, sLast});
            }
        }
        return result;
    }

    private boolean hasInterval(int rootPc, int semitones) {
        return pitchClassSet.contains(mod12(rootPc + semitones));
    }

    private String pcToName(int pc) {
        int norm = Math.floorMod(pc, 12);
        return preferFlats ? NOTE_NAMES_FLAT[norm] : NOTE_NAMES_SHARP[norm];
    }

    public ScaleType getScaleType() {
        return scaleType;
    }

    public int getTonic() {
        return tonic;
    }

    public DiatonicChord[] getScaleChords() {
        return scaleChords.clone();
    }

    private static final Pattern NOTE_TOKEN_PATTERN =
        Pattern.compile("^([A-Ga-g])([#\\u266FbB\\u266D\\u266E])?([0-9]+)?$");

    private static final Map<String, Integer> NOTE_PC_MAP = Map.ofEntries(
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

    private static Matcher matchNoteToken(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("Note name cannot be empty.");
        }
        String trimmed = raw.trim();
        Matcher m = NOTE_TOKEN_PATTERN.matcher(trimmed);
        if (!m.matches()) {
            throw new IllegalArgumentException("Unknown note: " + raw);
        }
        return m;
    }

    private static String normalizeAccidental(String acc) {
        if (acc == null || acc.isEmpty() || "\u266E".equals(acc)) {
            return "";
        }
        if ("#".equals(acc) || "\u266F".equals(acc)) {
            return "#";
        }
        return "b";
    }

    public static String normalizePitchClassName(String raw) {
        Matcher m = matchNoteToken(raw);
        String letter = m.group(1).toUpperCase(Locale.ROOT);
        String acc = normalizeAccidental(m.group(2));
        return letter + acc;
    }

    public static String normalizeNoteDisplay(String raw) {
        Matcher m = matchNoteToken(raw);
        String letter = m.group(1).toUpperCase(Locale.ROOT);
        String acc = normalizeAccidental(m.group(2));
        String octave = m.group(3) != null ? m.group(3) : "";
        return letter + acc + octave;
    }

    public static int noteToPc(String raw) {
        String key = normalizePitchClassName(raw).toUpperCase(Locale.ROOT);
        Integer pc = NOTE_PC_MAP.get(key);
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
        List<CompositionIdentityAnalyzer.FeatureProfile> acceptedProfiles = new ArrayList<>(config.melodiesToGenerate);

        int created = 0;
        int attempts = 0;
        int nearDupRetries = 0;
        int maxAttempts = Math.max(3000, config.melodiesToGenerate * 400);
        int maxNearDupRetries = Math.max(60, config.melodiesToGenerate * 12);
        int closePairCount = 0;

        while (created < config.melodiesToGenerate && attempts < maxAttempts) {
            attempts++;
            Composition c = compose();
            String leadKey = leadSignature(c);
            c.fingerprint = fingerprint(c);
            String fpHash = sha256Hex(c.fingerprint);

            if (usedKnown.contains(c.fingerprint) || usedKnown.contains(fpHash)) {
                continue;
            }
            if (usedLeadsInBatch.contains(leadKey)) {
                continue;
            }

            CompositionIdentityAnalyzer.FeatureProfile prof = CompositionIdentityAnalyzer.extractProfile(c, config);
            double maxSimilarity = 0.0;
            int mostSimilarIdx = -1;
            for (int i = 0; i < acceptedProfiles.size(); i++) {
                double sim = CompositionIdentityAnalyzer.computeSimilarity(prof, acceptedProfiles.get(i));
                if (sim > maxSimilarity) {
                    maxSimilarity = sim;
                    mostSimilarIdx = i;
                }
            }

            if (maxSimilarity >= CompositionIdentityAnalyzer.NEAR_DUPLICATE_THRESHOLD
                    && nearDupRetries < maxNearDupRetries
                    && attempts < (maxAttempts * 3) / 4) {
                nearDupRetries++;
                result.nearDuplicatesRejected++;
                continue;
            }

            usedLeadsInBatch.add(leadKey);
            usedKnown.add(c.fingerprint);
            usedKnown.add(fpHash);
            acceptedProfiles.add(prof);

            result.compositions.add(c);
            created++;

            if (mostSimilarIdx >= 0 && maxSimilarity >= CompositionIdentityAnalyzer.CLOSE_SIMILARITY_THRESHOLD) {
                closePairCount++;
                if (result.closeSimilarityWarnings.size() < 5) {
                    result.closeSimilarityWarnings.add(
                        "Variation #" + created + " closely resembles #" + (mostSimilarIdx + 1)
                            + " (" + Math.round(maxSimilarity * 100) + "% shared musical traits)"
                    );
                }
            }
            if (listener != null) {
                listener.onProgress(created, config.melodiesToGenerate, c);
            }
        }
        result.created = created;
        result.exhausted = created < config.melodiesToGenerate;
        if (created <= 1) {
            result.similaritySummary = "Single variation generated.";
        } else if (closePairCount == 0 && result.nearDuplicatesRejected == 0) {
            result.similaritySummary = created + " diverse variations with distinct melodic contours and harmonies.";
        } else if (closePairCount > 0) {
            result.similaritySummary = created + " variations generated (" + closePairCount
                + " closely related pair" + (closePairCount == 1 ? "" : "s")
                + " kept to preserve your constraints; " + result.nearDuplicatesRejected + " near-duplicate"
                + (result.nearDuplicatesRejected == 1 ? "" : "s") + " filtered).";
        } else {
            result.similaritySummary = created + " diverse variations (" + result.nearDuplicatesRejected
                + " near-duplicate" + (result.nearDuplicatesRejected == 1 ? "" : "s") + " filtered).";
        }
        return result;
    }

    // ---------------- COMPOSITION / HARMONY / MOTIF ----------------

    public Composition compose() {
        Composition c = new Composition();
        c.sceneDirective = this.sceneDirective;
        assignMusicalProfile(c);
        c.sections = buildSectionsForComposition(config.bars);
        buildHarmonicPlan(c);

        ArrangementArchetype archetype = parseEnumOrDefault(c.archetype, ArrangementArchetype.SYMPHONIC_SWELL);
        RhythmProfile rhythmProfile = RhythmProfile.valueOf(c.rhythmProfile);
        ContourProfile contourProfile = ContourProfile.valueOf(c.contourProfile);

        List<DiatonicChord> barChords = new ArrayList<>(config.bars);
        for (int b = 0; b < config.bars; b++) {
            barChords.add(chordInfoForBar(c, b));
        }
        int[] effectivePool = buildEffectiveMelodyPool(barChords);

        MotifSentenceEngine.MelodyOutput melody = MotifSentenceEngine.composeMelodyBars(
            config,
            barChords,
            c.sections,
            effectivePool,
            tonic,
            pitchClasses.length,
            archetype,
            rhythmProfile,
            contourProfile,
            moodVelocity(),
            moodAscendingWeight(),
            moodDescendingWeight(),
            rng
        );

        c.bars = melody.bars();
        c.motif = melody.motifPitches();
        c.motifCell = melody.motifCell();
        c.phrasePlan = melody.phrasePlan();
        return c;
    }

    private int[] buildEffectiveMelodyPool(List<DiatonicChord> barChords) {
        if (sceneDirective == null || !sceneDirective.active() || !sceneDirective.allowChromaticInflections()) {
            return melodyPool;
        }
        LinkedHashSet<Integer> pcs = new LinkedHashSet<>();
        for (int p : melodyPool) {
            pcs.add(mod12(p));
        }
        for (DiatonicChord ch : barChords) {
            for (int pc : ch.toExtendedArray()) {
                pcs.add(mod12(pc));
            }
        }
        ArrayList<Integer> expanded = new ArrayList<>();
        for (int midi = 48; midi <= 84; midi++) {
            if (pcs.contains(midi % 12)) {
                expanded.add(midi);
            }
        }
        return expanded.stream().mapToInt(Integer::intValue).toArray();
    }

    private List<int[]> effectiveProgressionsForComposition() {
        if (!directionProfile.active() && !isSymphonicMode()) {
            return scaleProgressions;
        }
        List<int[]> extended = new ArrayList<>(scaleProgressions);
        if (pitchClasses.length == 7) {
            switch (scaleType) {
                case MAJOR -> Collections.addAll(extended,
                    new int[]{0, 4, 5, 3, 1, 3, 0, 4},
                    new int[]{0, 2, 5, 3, 1, 4, 5, 4}
                );
                case NATURAL_MINOR -> Collections.addAll(extended,
                    new int[]{0, 5, 2, 6, 3, 5, 1, 4},
                    new int[]{0, 6, 5, 3, 0, 2, 6, 4}
                );
                case DORIAN -> extended.add(new int[]{0, 3, 6, 2, 0, 1, 3, 4});
                case PHRYGIAN -> extended.add(new int[]{0, 1, 5, 3, 0, 2, 1, 6});
                case LYDIAN -> extended.add(new int[]{0, 1, 6, 4, 0, 5, 1, 4});
                case HARMONIC_MINOR -> extended.add(new int[]{0, 5, 3, 4, 0, 2, 1, 4});
                case MIXOLYDIAN -> extended.add(new int[]{0, 6, 3, 0, 2, 5, 6, 3});
                default -> {}
            }
        }
        return extended;
    }

    private void buildHarmonicPlan(Composition c) {
        boolean tensionActive = sceneDirective != null && sceneDirective.active();
        boolean enhancedIntelligence = directionProfile.active() || isSymphonicMode() || tensionActive;
        List<int[]> progPool = effectiveProgressionsForComposition();
        int[] template = progPool.get(Math.floorMod(c.progressionIndex, progPool.size()));
        HarmonicStrategy hStrat = directionProfile.active()
            ? directionProfile.harmonicStrategy()
            : (tensionActive ? sceneDirective.harmonicStrategy() : directionProfile.harmonicStrategy());
        EndingStyle endStyle = directionProfile.active()
            ? directionProfile.endingStyle()
            : (tensionActive ? sceneDirective.endingStyle() : directionProfile.endingStyle());
        boolean sectionAwareActive = directionProfile.active() || tensionActive;

        int[] buildupTemplate = template;
        int[] climaxTemplate = template;
        if ((sectionAwareActive || enhancedIntelligence) && progPool.size() >= 2) {
            int offset1 = 1 + Math.floorMod(c.progressionIndex + (int) composeSequence, Math.max(1, progPool.size() - 1));
            buildupTemplate = progPool.get(Math.floorMod(c.progressionIndex + offset1, progPool.size()));
            climaxTemplate = progPool.size() >= 3
                ? progPool.get(Math.floorMod(c.progressionIndex + offset1 + 1, progPool.size()))
                : buildupTemplate;
        }

        List<Integer> degrees = new ArrayList<>(config.bars);
        for (int b = 0; b < config.bars; b++) {
            int deg;
            if (!sectionAwareActive && !isSymphonicMode()) {
                deg = template[Math.floorMod(b, template.length)];
                // Occasional tasteful harmonic variation on phrase 2+ while staying diatonic (exact Phase 5)
                if (b >= 4 && b < config.bars - 2 && (b % 4 == 2) && rng.nextDouble() < 0.35) {
                    deg = chooseSubstituteDegree(deg);
                }
            } else {
                SectionArcInfo sec = (c.sections != null && !c.sections.isEmpty())
                    ? sectionForBar(c.sections, b + 1)
                    : null;
                SectionRole role = (sec != null) ? parseEnumOrDefault(sec.role, SectionRole.BUILDUP) : SectionRole.BUILDUP;
                deg = switch (role) {
                    case INTRO -> (hStrat == HarmonicStrategy.SUSPENSE_PEDAL && (b % 4 <= 1))
                        ? 0
                        : template[Math.floorMod(b, template.length)];
                    case BUILDUP -> {
                        int phraseIdx = b / 4;
                        int stepInProg = b + ((config.bars > 8 && b >= config.bars / 2) ? 1 + (phraseIdx % 2) : 0);
                        int d = buildupTemplate[Math.floorMod(stepInProg, buildupTemplate.length)];
                        if (d == 0 && b % 4 == 1 && pitchClasses.length >= 4) {
                            d = chooseSubstituteDegree(0);
                        }
                        yield d;
                    }
                    case CLIMAX -> {
                        int stepInProg = b + ((config.bars > 8 && b >= config.bars / 2) ? 1 : 0);
                        int d = climaxTemplate[Math.floorMod(stepInProg, climaxTemplate.length)];
                        if ((hStrat == HarmonicStrategy.ANTHEMIC_LIFT || hStrat == HarmonicStrategy.TENSE_CHROMATIC_COLOR)
                                && sec != null && b == sec.startBar - 1 && d == 0 && pitchClasses.length >= 4) {
                            d = pickClimaxLiftDegree(hStrat);
                        }
                        yield d;
                    }
                    case RESOLUTION -> template[Math.floorMod(b, template.length)];
                };
            }
            degrees.add(clamp(deg, 0, pitchClasses.length - 1));
        }

        // Half cadence at mid-phrase boundary (bar 3 in 8+ bar pieces)
        if (config.bars >= 8) {
            int halfCadenceBar = 3;
            if (degrees.get(halfCadenceBar) == 0) {
                degrees.set(halfCadenceBar, pickCadentialDegree(true));
            }
        }

        if (!directionProfile.active() && (sceneDirective == null || !sceneDirective.active())) {
            // Exact Phase 5 authentic/modal cadence -> tonic resolution
            if (config.bars >= 4) {
                degrees.set(config.bars - 2, pickCadentialDegree(false));
            }
            degrees.set(config.bars - 1, 0);
            c.barChordDegrees = degrees;
            c.barChordQualities = List.of();
        } else {
            // B2 section-aware cadence & ending development
            if (config.bars >= 4) {
                if (endStyle == EndingStyle.PLAGAL_WARM) {
                    int subDom = pickPlagalDegree();
                    degrees.set(config.bars - 2, subDom >= 0 ? subDom : pickCadentialDegree(true));
                } else if (endStyle == EndingStyle.UNRESOLVED_SUSPENSE) {
                    degrees.set(config.bars - 2, chooseSubstituteDegree(0));
                } else {
                    degrees.set(config.bars - 2, pickCadentialDegree(false));
                }
            }

            if (endStyle == EndingStyle.UNRESOLVED_SUSPENSE) {
                int suspenseFinal = pickCadentialDegree(true);
                degrees.set(config.bars - 1, suspenseFinal);
            } else {
                degrees.set(config.bars - 1, 0); // Always resolve final bar to tonic chord (degree 0)
            }

            c.barChordDegrees = degrees;
            c.barChordQualities = buildSectionAwareChordQualities(c, degrees, hStrat, endStyle);
            if (sceneDirective != null && sceneDirective.active() && sceneDirective.allowChromaticInflections()) {
                c.tensionBarChords = TensionPrimitives.buildTensionBarChords(
                    c, tonic, scaleChords, sceneDirective, rng
                );
            }
        }
    }

    private List<String> buildSectionAwareChordQualities(
            Composition c, List<Integer> degrees, HarmonicStrategy hStrat, EndingStyle endStyle) {
        int bars = degrees.size();
        List<String> qualities = new ArrayList<>(bars);
        String mood = config.mood != null ? config.mood : "EMOTIONAL";
        boolean darkOrSuspense = "DARK".equals(mood)
            || hStrat == HarmonicStrategy.SUSPENSE_PEDAL
            || hStrat == HarmonicStrategy.TENSE_CHROMATIC_COLOR;
        boolean epicOrAnthemic = "EPIC".equals(mood) || hStrat == HarmonicStrategy.ANTHEMIC_LIFT;
        boolean warmLyric = "SAD".equals(mood) || "ROMANTIC".equals(mood) || "EMOTIONAL".equals(mood) || "HOPEFUL".equals(mood);
        int midBar = bars / 2;

        for (int b = 0; b < bars; b++) {
            DiatonicChord base = scaleChords[clamp(degrees.get(b), 0, scaleChords.length - 1)];
            SectionArcInfo sec = (c.sections != null && !c.sections.isEmpty())
                ? sectionForBar(c.sections, b + 1)
                : null;
            SectionRole role = (sec != null) ? parseEnumOrDefault(sec.role, SectionRole.BUILDUP) : SectionRole.BUILDUP;
            boolean isFirst = (b == 0);
            boolean isFinal = (b == bars - 1);
            boolean isPenultimate = (b == bars - 2);
            boolean secondHalf = (bars > 8 && b >= midBar);
            ChordQuality chosen = base.quality;

            if (isFirst) {
                if (base.quality == ChordQuality.MAJOR && "HOPEFUL".equals(mood) && hasInterval(base.rootPc, 2) && rng.nextDouble() < 0.35) {
                    chosen = ChordQuality.ADD9;
                } else {
                    chosen = base.quality; // Keep clear tonal root statement at bar 0
                }
            } else if (isFinal) {
                if (endStyle == EndingStyle.UNRESOLVED_SUSPENSE) {
                    if (base.quality == ChordQuality.DIMINISHED && hasInterval(base.rootPc, 10)) {
                        chosen = ChordQuality.HALF_DIMINISHED;
                    } else if ((base.quality == ChordQuality.MAJOR || base.quality == ChordQuality.MINOR) && hasInterval(base.rootPc, 5) && hasInterval(base.rootPc, 7)) {
                        chosen = ChordQuality.SUS4;
                    } else if (base.quality == ChordQuality.MAJOR && hasInterval(base.rootPc, 10)) {
                        chosen = ChordQuality.DOMINANT_7;
                    } else if (base.quality == ChordQuality.MINOR && hasInterval(base.rootPc, 10)) {
                        chosen = ChordQuality.MINOR_7;
                    }
                } else if (endStyle == EndingStyle.PLAGAL_WARM && base.quality == ChordQuality.MAJOR && hasInterval(base.rootPc, 2) && rng.nextDouble() < 0.45) {
                    chosen = ChordQuality.ADD9;
                } else if (!darkOrSuspense && warmLyric && base.quality == ChordQuality.MAJOR && hasInterval(base.rootPc, 11) && scaleType == ScaleType.LYDIAN) {
                    chosen = ChordQuality.MAJOR_7;
                }
            } else if (isPenultimate) {
                int domPc = mod12(tonic + 7);
                if (base.quality == ChordQuality.MAJOR && base.rootPc == domPc && hasInterval(base.rootPc, 10)) {
                    chosen = ChordQuality.DOMINANT_7;
                } else if (base.quality == ChordQuality.DIMINISHED && hasInterval(base.rootPc, 10)) {
                    chosen = ChordQuality.HALF_DIMINISHED;
                } else if (base.quality == ChordQuality.DIMINISHED && hasInterval(base.rootPc, 9)) {
                    chosen = ChordQuality.DIMINISHED_7;
                } else if (endStyle == EndingStyle.PLAGAL_WARM && hasInterval(base.rootPc, 9) && base.quality == ChordQuality.MAJOR) {
                    chosen = ChordQuality.MAJOR_6;
                } else if ((base.quality == ChordQuality.MAJOR || base.quality == ChordQuality.MINOR) && hasInterval(base.rootPc, 5) && hasInterval(base.rootPc, 7) && darkOrSuspense) {
                    chosen = ChordQuality.SUS4;
                }
            } else {
                // Selective harmonic coloration in interior sections; avoid making every chord a 7th
                int slot = (b + c.progressionIndex) % 6;
                if (base.quality == ChordQuality.DIMINISHED) {
                    if (hasInterval(base.rootPc, 10) && (darkOrSuspense || role == SectionRole.BUILDUP || role == SectionRole.CLIMAX)) {
                        chosen = ChordQuality.HALF_DIMINISHED;
                    } else if (hasInterval(base.rootPc, 9) && (darkOrSuspense || scaleType == ScaleType.HARMONIC_MINOR)) {
                        chosen = ChordQuality.DIMINISHED_7;
                    }
                } else if (base.quality == ChordQuality.MAJOR) {
                    if (base.rootPc == mod12(tonic + 7) && hasInterval(base.rootPc, 10) && (role == SectionRole.BUILDUP || role == SectionRole.CLIMAX || b % 4 == 3)) {
                        chosen = ChordQuality.DOMINANT_7;
                    } else if (role == SectionRole.INTRO && hStrat == HarmonicStrategy.MODAL_DRIFT && hasInterval(base.rootPc, 2) && slot % 2 == 1) {
                        chosen = ChordQuality.SUS2;
                    } else if (warmLyric && !darkOrSuspense && (role == SectionRole.BUILDUP || role == SectionRole.RESOLUTION) && hasInterval(base.rootPc, 11) && slot == 1) {
                        chosen = ChordQuality.MAJOR_7;
                    } else if (!darkOrSuspense && hasInterval(base.rootPc, 9) && slot == 2 && (warmLyric || secondHalf)) {
                        chosen = ChordQuality.MAJOR_6;
                    } else if (hasInterval(base.rootPc, 2) && (slot == 4 || (epicOrAnthemic && role == SectionRole.BUILDUP && b % 2 == 1))) {
                        chosen = ChordQuality.ADD9;
                    } else if (hasInterval(base.rootPc, 5) && hasInterval(base.rootPc, 7) && (b % 4 == 3 || (darkOrSuspense && slot == 3))) {
                        chosen = ChordQuality.SUS4;
                    }
                } else if (base.quality == ChordQuality.MINOR) {
                    if (hasInterval(base.rootPc, 10) && (slot == 1 || slot == 4 || (secondHalf && b % 2 == 1))) {
                        chosen = ChordQuality.MINOR_7;
                    } else if (!darkOrSuspense && hasInterval(base.rootPc, 9) && slot == 2 && (scaleType == ScaleType.DORIAN || scaleType == ScaleType.MELODIC_MINOR)) {
                        chosen = ChordQuality.MINOR_6;
                    } else if (!darkOrSuspense && hasInterval(base.rootPc, 2) && role != SectionRole.CLIMAX && slot == 5) {
                        chosen = ChordQuality.MINOR_ADD9;
                    } else if (hasInterval(base.rootPc, 2) && (hStrat == HarmonicStrategy.MODAL_DRIFT || role == SectionRole.INTRO) && slot == 3) {
                        chosen = ChordQuality.SUS2;
                    } else if (hasInterval(base.rootPc, 5) && hasInterval(base.rootPc, 7) && darkOrSuspense && b % 4 == 3) {
                        chosen = ChordQuality.SUS4;
                    }
                }
            }
            qualities.add(applyChordColour(base, chosen).quality.name());
        }
        return qualities;
    }

    private DiatonicChord applyChordColour(DiatonicChord base, ChordQuality targetQuality) {
        if (targetQuality == null || targetQuality == base.quality) {
            return base;
        }
        int r = base.rootPc;
        int th = base.thirdPc;
        int f = base.fifthPc;
        int ext = -1;
        ChordQuality finalQual = base.quality;

        switch (targetQuality) {
            case SUS2 -> {
                if ((base.quality == ChordQuality.MAJOR || base.quality == ChordQuality.MINOR)
                        && hasInterval(r, 2) && hasInterval(r, 7)) {
                    th = mod12(r + 2);
                    f = mod12(r + 7);
                    finalQual = ChordQuality.SUS2;
                }
            }
            case SUS4 -> {
                if ((base.quality == ChordQuality.MAJOR || base.quality == ChordQuality.MINOR)
                        && hasInterval(r, 5) && hasInterval(r, 7)) {
                    th = mod12(r + 5);
                    f = mod12(r + 7);
                    finalQual = ChordQuality.SUS4;
                }
            }
            case ADD9 -> {
                if (base.quality == ChordQuality.MAJOR && hasInterval(r, 2)) {
                    ext = mod12(r + 2);
                    finalQual = ChordQuality.ADD9;
                } else if (base.quality == ChordQuality.MINOR && hasInterval(r, 2)) {
                    ext = mod12(r + 2);
                    finalQual = ChordQuality.MINOR_ADD9;
                }
            }
            case MINOR_ADD9 -> {
                if (base.quality == ChordQuality.MINOR && hasInterval(r, 2)) {
                    ext = mod12(r + 2);
                    finalQual = ChordQuality.MINOR_ADD9;
                }
            }
            case MAJOR_6 -> {
                if (base.quality == ChordQuality.MAJOR && hasInterval(r, 9)) {
                    ext = mod12(r + 9);
                    finalQual = ChordQuality.MAJOR_6;
                } else if (base.quality == ChordQuality.MINOR && hasInterval(r, 9)) {
                    ext = mod12(r + 9);
                    finalQual = ChordQuality.MINOR_6;
                }
            }
            case MINOR_6 -> {
                if (base.quality == ChordQuality.MINOR && hasInterval(r, 9)) {
                    ext = mod12(r + 9);
                    finalQual = ChordQuality.MINOR_6;
                }
            }
            case MAJOR_7 -> {
                if (base.quality == ChordQuality.MAJOR && hasInterval(r, 11)) {
                    ext = mod12(r + 11);
                    finalQual = ChordQuality.MAJOR_7;
                }
            }
            case MINOR_7 -> {
                if (base.quality == ChordQuality.MINOR && hasInterval(r, 10)) {
                    ext = mod12(r + 10);
                    finalQual = ChordQuality.MINOR_7;
                }
            }
            case DOMINANT_7 -> {
                if (base.quality == ChordQuality.MAJOR && hasInterval(r, 10)) {
                    ext = mod12(r + 10);
                    finalQual = ChordQuality.DOMINANT_7;
                }
            }
            case HALF_DIMINISHED -> {
                if (base.quality == ChordQuality.DIMINISHED && hasInterval(r, 10)) {
                    ext = mod12(r + 10);
                    finalQual = ChordQuality.HALF_DIMINISHED;
                }
            }
            case DIMINISHED_7 -> {
                if (base.quality == ChordQuality.DIMINISHED && hasInterval(r, 9)) {
                    ext = mod12(r + 9);
                    finalQual = ChordQuality.DIMINISHED_7;
                }
            }
            default -> {
                return base;
            }
        }
        if (finalQual == base.quality) {
            return base;
        }
        String symbol = pcToName(r) + finalQual.suffix();
        String roman = buildRomanNumeral(r, finalQual);
        return new DiatonicChord(base.degreeIndex, r, th, f, ext, finalQual, symbol, roman);
    }

    private int pickPlagalDegree() {
        int pc = mod12(tonic + 5);
        for (DiatonicChord ch : scaleChords) {
            if (ch.rootPc == pc && ch.quality != ChordQuality.DIMINISHED) return ch.degreeIndex;
        }
        return -1;
    }

    private int pickClimaxLiftDegree(HarmonicStrategy strat) {
        int[] intervals = (strat == HarmonicStrategy.TENSE_CHROMATIC_COLOR)
            ? new int[]{1, 8, 7, 5}
            : new int[]{8, 5, 7, 3};
        for (int semitones : intervals) {
            int pc = mod12(tonic + semitones);
            for (DiatonicChord ch : scaleChords) {
                if (ch.rootPc == pc && ch.degreeIndex != 0 && ch.quality != ChordQuality.DIMINISHED) {
                    return ch.degreeIndex;
                }
            }
        }
        return pickCadentialDegree(true);
    }

    private int chooseSubstituteDegree(int originalDeg) {
        List<Integer> candidates = new ArrayList<>();
        for (DiatonicChord ch : scaleChords) {
            if (ch.degreeIndex != originalDeg
                    && (ch.quality == ChordQuality.MAJOR || ch.quality == ChordQuality.MINOR)) {
                candidates.add(ch.degreeIndex);
            }
        }
        return candidates.isEmpty() ? originalDeg : candidates.get(rng.nextInt(candidates.size()));
    }

    private int pickCadentialDegree(boolean allowSubdominant) {
        List<Integer> preferred = new ArrayList<>();
        // Dominant (V / v) when non-diminished
        addDegreeIfMatch(preferred, 7, false);
        // Phrygian Neapolitan (bII) or Lydian supertonic (II)
        if (scaleType == ScaleType.PHRYGIAN) addDegreeIfMatch(preferred, 1, false);
        if (scaleType == ScaleType.LYDIAN) addDegreeIfMatch(preferred, 2, false);
        // Subtonic / leading-tone (VII / vii) in minor/modal scales
        addDegreeIfMatch(preferred, 10, false);
        // Plagal subdominant (IV / iv)
        if (allowSubdominant || preferred.isEmpty() || scaleType == ScaleType.DORIAN || rng.nextDouble() < 0.25) {
            addDegreeIfMatch(preferred, 5, false);
        }
        if (preferred.isEmpty()) {
            // Fallback to any non-tonic triad (including diminished/sus if pool is very small)
            for (DiatonicChord ch : scaleChords) {
                if (ch.degreeIndex != 0 && ch.quality != ChordQuality.DYAD
                        && ch.quality != ChordQuality.MAJOR_NO5 && ch.quality != ChordQuality.MINOR_NO5) {
                    preferred.add(ch.degreeIndex);
                }
            }
        }
        if (preferred.isEmpty()) {
            return pitchClasses.length > 1 ? 1 : 0;
        }
        return preferred.get(rng.nextInt(preferred.size()));
    }

    private void addDegreeIfMatch(List<Integer> target, int semitonesFromTonic, boolean allowDiminished) {
        int pc = mod12(tonic + semitonesFromTonic);
        for (DiatonicChord ch : scaleChords) {
            if (ch.rootPc == pc && (allowDiminished || ch.quality != ChordQuality.DIMINISHED)) {
                target.add(ch.degreeIndex);
            }
        }
    }

    private void assignMusicalProfile(Composition c) {
        ArrangementArchetype chosenArchetype = chooseArchetype();
        c.archetype = chosenArchetype.name();
        boolean enhancedIntelligence = directionProfile.active() || isSymphonicMode();
        MoodCompositionProfile.MoodSpec moodSpec = MoodCompositionProfile.resolve(config.mood);

        RhythmProfile[] rhythmChoices = switch (chosenArchetype) {
            case INTIMATE_SOLO_BUILD -> new RhythmProfile[]{RhythmProfile.LYRICAL, RhythmProfile.SPACIOUS};
            case SYMPHONIC_SWELL -> new RhythmProfile[]{RhythmProfile.LYRICAL, RhythmProfile.FLOWING};
            case DRIVING_OSTINATO -> new RhythmProfile[]{RhythmProfile.DRIVING, RhythmProfile.SYNCOPATED};
            case AMBIENT_DRIFT -> new RhythmProfile[]{RhythmProfile.SPACIOUS, RhythmProfile.LYRICAL};
            case CALL_AND_RESPONSE -> new RhythmProfile[]{RhythmProfile.FLOWING, RhythmProfile.SYNCOPATED, RhythmProfile.LYRICAL};
        };
        RhythmProfile chosenRhythm = parseNullableEnum(config.rhythmProfileHint, RhythmProfile.class);
        if (chosenRhythm == null) {
            if (enhancedIntelligence) {
                List<RhythmProfile> moodR = moodSpec.rhythmChoices();
                chosenRhythm = (!moodR.isEmpty() && rng.nextDouble() < 0.65)
                    ? moodR.get(rng.nextInt(moodR.size()))
                    : rhythmChoices[rng.nextInt(rhythmChoices.length)];
            } else {
                chosenRhythm = rhythmChoices[rng.nextInt(rhythmChoices.length)];
            }
        }
        c.rhythmProfile = chosenRhythm.name();

        ContourProfile[] contourChoices = switch (chosenArchetype) {
            case INTIMATE_SOLO_BUILD, SYMPHONIC_SWELL -> new ContourProfile[]{ContourProfile.ARCH, ContourProfile.CLIMAX_LATE, ContourProfile.ASCENDING};
            case DRIVING_OSTINATO -> new ContourProfile[]{ContourProfile.CLIMAX_LATE, ContourProfile.WAVE, ContourProfile.ASCENDING};
            case AMBIENT_DRIFT -> new ContourProfile[]{ContourProfile.WAVE, ContourProfile.ARCH, ContourProfile.DESCENDING};
            case CALL_AND_RESPONSE -> new ContourProfile[]{ContourProfile.ARCH, ContourProfile.WAVE, ContourProfile.CLIMAX_LATE};
        };
        ContourProfile chosenContour = parseNullableEnum(config.contourProfileHint, ContourProfile.class);
        if (chosenContour == null) {
            if (enhancedIntelligence) {
                List<ContourProfile> moodC = moodSpec.contourChoices();
                chosenContour = (!moodC.isEmpty() && rng.nextDouble() < 0.65)
                    ? moodC.get(rng.nextInt(moodC.size()))
                    : contourChoices[rng.nextInt(contourChoices.length)];
            } else {
                chosenContour = contourChoices[rng.nextInt(contourChoices.length)];
            }
        }
        c.contourProfile = chosenContour.name();

        c.progressionIndex = enhancedIntelligence
            ? MoodCompositionProfile.pickWeightedProgressionIndex(config.mood, effectiveProgressionsForComposition(), composeSequence, rng)
            : rng.nextInt(Math.max(1, scaleProgressions.size()));

        // Orchestration randomness uses a deterministic derived seed isolated from the melody RNG stream.
        c.orchestrationSeed = OrchestrationIntelligenceEngine.deriveOrchestrationSeed(
            baseSeed, composeSequence++, c.archetype, config.bars, c.progressionIndex
        );
        OrchestrationIntelligenceEngine.ProfileModeDefaults orchModes =
            OrchestrationIntelligenceEngine.selectProfileModes(
                chosenArchetype, config.bars, new Random(c.orchestrationSeed)
            );
        c.stringsMode = orchModes.stringsMode().name();
        c.stringsEntryBar = orchModes.stringsEntryBar();
        c.celloMode = orchModes.celloMode().name();
        c.padMode = orchModes.padMode().name();
        c.bassMode = orchModes.bassMode().name();

        List<String> summaryParts = new ArrayList<>();
        if (isSymphonicMode()) {
            summaryParts.add("Hollywood Orchestra");
        }
        if (sceneDirective != null && sceneDirective.active()) {
            summaryParts.add(sceneDirective.trajectory().name());
        }
        summaryParts.add(chosenArchetype.displayName());
        summaryParts.add(pcToName(tonic) + " " + scaleType.displayName());
        summaryParts.add("Rhythm: " + formatEnumLabel(c.rhythmProfile));
        if (config.addStrings) summaryParts.add("Strings: " + formatEnumLabel(c.stringsMode));
        if (config.addCello) summaryParts.add("Cello: " + formatEnumLabel(c.celloMode));
        if (config.addPads) summaryParts.add("Pad: " + formatEnumLabel(c.padMode));
        if (config.addBass) summaryParts.add("Bass: " + formatEnumLabel(c.bassMode));
        c.orchestrationSummary = String.join(" • ", summaryParts);
    }

    private ArrangementArchetype chooseArchetype() {
        if (config.archetype != null && !config.archetype.isBlank()
                && !"AUTO".equalsIgnoreCase(config.archetype.trim())) {
            try {
                return ArrangementArchetype.valueOf(config.archetype.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ignored) {
                // Fall back to mood-based selection
            }
        }
        ArrangementArchetype[] pool = switch (config.mood) {
            case "SAD" -> new ArrangementArchetype[]{
                ArrangementArchetype.INTIMATE_SOLO_BUILD,
                ArrangementArchetype.AMBIENT_DRIFT,
                ArrangementArchetype.SYMPHONIC_SWELL,
                ArrangementArchetype.CALL_AND_RESPONSE
            };
            case "ROMANTIC" -> new ArrangementArchetype[]{
                ArrangementArchetype.INTIMATE_SOLO_BUILD,
                ArrangementArchetype.SYMPHONIC_SWELL,
                ArrangementArchetype.CALL_AND_RESPONSE,
                ArrangementArchetype.AMBIENT_DRIFT
            };
            case "DARK" -> new ArrangementArchetype[]{
                ArrangementArchetype.DRIVING_OSTINATO,
                ArrangementArchetype.AMBIENT_DRIFT,
                ArrangementArchetype.INTIMATE_SOLO_BUILD,
                ArrangementArchetype.SYMPHONIC_SWELL
            };
            case "THRILLER" -> new ArrangementArchetype[]{
                ArrangementArchetype.DRIVING_OSTINATO,
                ArrangementArchetype.CALL_AND_RESPONSE,
                ArrangementArchetype.AMBIENT_DRIFT,
                ArrangementArchetype.INTIMATE_SOLO_BUILD
            };
            case "HORROR" -> new ArrangementArchetype[]{
                ArrangementArchetype.AMBIENT_DRIFT,
                ArrangementArchetype.INTIMATE_SOLO_BUILD
            };
            case "EPIC" -> new ArrangementArchetype[]{
                ArrangementArchetype.SYMPHONIC_SWELL,
                ArrangementArchetype.DRIVING_OSTINATO,
                ArrangementArchetype.CALL_AND_RESPONSE,
                ArrangementArchetype.INTIMATE_SOLO_BUILD
            };
            default -> ArrangementArchetype.values();
        };
        return pool[rng.nextInt(pool.length)];
    }

    private List<SectionArcInfo> buildSectionsForComposition(int bars) {
        if (config.sectionHints != null && !config.sectionHints.isEmpty() && bars >= 4) {
            List<SectionArcInfo> custom = new ArrayList<>();
            int coveredUntil = 0;
            for (SectionHint hint : config.sectionHints) {
                int sBar = clamp(hint.startBar, 1, bars);
                int eBar = clamp(hint.endBar, sBar, bars);
                if (sBar > coveredUntil + 1) sBar = coveredUntil + 1;
                if (sBar <= coveredUntil) continue;
                SectionArcInfo info = new SectionArcInfo();
                info.sectionName = hint.sectionName != null ? hint.sectionName : inferRoleFromName(hint.sectionName, sBar, bars).name();
                info.role = inferRoleFromName(info.sectionName, sBar, bars).name();
                info.startBar = sBar;
                info.endBar = eBar;
                info.targetEnergy = clamp(hint.targetEnergy, 15, 100);
                info.dynamicMarking = hint.dynamicMarking != null ? hint.dynamicMarking : "mf";
                custom.add(info);
                coveredUntil = eBar;
                if (coveredUntil >= bars) break;
            }
            if (!custom.isEmpty() && coveredUntil == bars) {
                return custom;
            }
        }

        MoodCompositionProfile.MoodSpec spec = MoodCompositionProfile.resolve(config.mood);
        if (isSymphonicMode()) {
            return buildSymphonicSections(bars, spec);
        }

        if (bars == 4) {
            return List.of(
                makeSection("Intro", SectionRole.INTRO, MoodCompositionProfile.NarrativeStage.INTRODUCTION, 1, 1, 35, "pp -> mp"),
                makeSection("Buildup", SectionRole.BUILDUP, MoodCompositionProfile.NarrativeStage.THEME_PRESENTATION, 2, 2, 65, "mp -> mf"),
                makeSection("Climax", SectionRole.CLIMAX, MoodCompositionProfile.NarrativeStage.CLIMAX, 3, 3, 92, "f -> ff"),
                makeSection("Resolution", SectionRole.RESOLUTION, MoodCompositionProfile.NarrativeStage.RESOLUTION_ENDING, 4, 4, 35, "mp -> pp")
            );
        }

        if (!directionProfile.active()) {
            int introEnd = Math.max(1, bars / 4);
            int buildupEnd = Math.max(introEnd + 1, (bars * 5) / 8);
            int climaxEnd = Math.max(buildupEnd + 1, bars - Math.max(1, bars / 4));
            if (climaxEnd >= bars) climaxEnd = bars - 1;
            if (buildupEnd >= climaxEnd) buildupEnd = Math.max(introEnd + 1, climaxEnd - 1);

            boolean intense = "EPIC".equals(config.mood) || "DARK".equals(config.mood);
            return List.of(
                makeSection("Intro", SectionRole.INTRO, MoodCompositionProfile.NarrativeStage.INTRODUCTION,
                    1, introEnd, intense ? 42 : 32, "pp -> mp"),
                makeSection("Buildup", SectionRole.BUILDUP, MoodCompositionProfile.NarrativeStage.EMOTIONAL_BUILD,
                    introEnd + 1, buildupEnd, intense ? 72 : 64, "mp -> mf"),
                makeSection("Climax", SectionRole.CLIMAX, MoodCompositionProfile.NarrativeStage.CLIMAX,
                    buildupEnd + 1, climaxEnd, intense ? 96 : 88, intense ? "ff" : "f"),
                makeSection("Resolution", SectionRole.RESOLUTION, MoodCompositionProfile.NarrativeStage.RESOLUTION_ENDING,
                    climaxEnd + 1, bars, 34, "p -> pp")
            );
        }

        int introEnd = Math.max(1, (int) Math.round(bars * spec.introShare()));
        introEnd = Math.min(introEnd, bars - 3);
        int resStart = Math.max(introEnd + 3, bars - Math.max(1, bars / 4) + 1);
        int climaxEnd = Math.min(bars - 1, resStart - 1);
        int climaxLen = "EPIC".equals(spec.moodKey()) ? Math.max(2, bars / 4) : Math.max(1, bars / 5);
        int climaxStart = Math.max(introEnd + 2, climaxEnd - climaxLen + 1);
        int buildupEnd = climaxStart - 1;

        boolean intense = "EPIC".equals(config.mood) || "DARK".equals(config.mood);
        int climaxTarget = (int) Math.round(spec.climaxEnergy());
        return List.of(
            makeSection("Intro", SectionRole.INTRO, MoodCompositionProfile.NarrativeStage.INTRODUCTION,
                1, introEnd, intense ? 42 : 32, "pp -> mp"),
            makeSection("Buildup", SectionRole.BUILDUP, MoodCompositionProfile.NarrativeStage.EMOTIONAL_BUILD,
                introEnd + 1, buildupEnd, intense ? 72 : 64, "mp -> mf"),
            makeSection("Climax", SectionRole.CLIMAX, MoodCompositionProfile.NarrativeStage.CLIMAX,
                climaxStart, climaxEnd, climaxTarget, climaxTarget >= 92 ? "ff" : "f"),
            makeSection("Resolution", SectionRole.RESOLUTION, MoodCompositionProfile.NarrativeStage.RESOLUTION_ENDING,
                climaxEnd + 1, bars, "SAD".equals(spec.moodKey()) ? 28 : 34, "p -> pp")
        );
    }

    private List<SectionArcInfo> buildSymphonicSections(int bars, MoodCompositionProfile.MoodSpec spec) {
        if (bars >= 8 && sceneDirective != null && sceneDirective.active()) {
            return buildSuspenseSections(bars, sceneDirective);
        }
        int climaxTarget = (int) Math.round(spec.climaxEnergy());
        boolean intense = "EPIC".equals(spec.moodKey()) || "DARK".equals(spec.moodKey());
        String climaxDyn = climaxTarget >= 94 ? "ff" : (climaxTarget <= 82 ? "mf -> f" : "f");
        int resVel = "SAD".equals(spec.moodKey()) || "ROMANTIC".equals(spec.moodKey()) ? 30 : 35;

        if (bars == 4) {
            return List.of(
                makeSection("Introduction", SectionRole.INTRO, MoodCompositionProfile.NarrativeStage.INTRODUCTION, 1, 1, 34, "pp"),
                makeSection("Theme Presentation", SectionRole.BUILDUP, MoodCompositionProfile.NarrativeStage.THEME_PRESENTATION, 2, 2, 64, "mp -> mf"),
                makeSection("Climax", SectionRole.CLIMAX, MoodCompositionProfile.NarrativeStage.CLIMAX, 3, 3, climaxTarget, climaxDyn),
                makeSection("Resolution & Ending", SectionRole.RESOLUTION, MoodCompositionProfile.NarrativeStage.RESOLUTION_ENDING, 4, 4, resVel, "p -> pp")
            );
        }

        if (bars <= 10) {
            int introEnd = Math.max(1, (int) Math.round(bars * spec.introShare()));
            introEnd = Math.min(introEnd, bars - 4);
            int resStart = Math.max(introEnd + 4, bars - Math.max(1, bars / 5) + 1);
            int climaxEnd = resStart - 1;
            int climaxLen = Math.max(1, (bars >= 8 && "EPIC".equals(spec.moodKey())) ? 2 : 1);
            int climaxStart = Math.max(introEnd + 3, climaxEnd - climaxLen + 1);
            int spanDev = climaxStart - 1 - introEnd;
            int themeEnd = introEnd + Math.max(1, spanDev / 2);
            return List.of(
                makeSection("Introduction", SectionRole.INTRO, MoodCompositionProfile.NarrativeStage.INTRODUCTION,
                    1, introEnd, intense ? 40 : 32, "pp -> mp"),
                makeSection("Theme Presentation", SectionRole.BUILDUP, MoodCompositionProfile.NarrativeStage.THEME_PRESENTATION,
                    introEnd + 1, themeEnd, 58, "mp"),
                makeSection("Theme Development", SectionRole.BUILDUP, MoodCompositionProfile.NarrativeStage.THEME_DEVELOPMENT,
                    themeEnd + 1, climaxStart - 1, intense ? 76 : 68, "mf -> f"),
                makeSection("Climax", SectionRole.CLIMAX, MoodCompositionProfile.NarrativeStage.CLIMAX,
                    climaxStart, climaxEnd, climaxTarget, climaxDyn),
                makeSection("Resolution & Ending", SectionRole.RESOLUTION, MoodCompositionProfile.NarrativeStage.RESOLUTION_ENDING,
                    climaxEnd + 1, bars, resVel, "p -> pp")
            );
        }

        // Full 6-section narrative architecture for 11..32 bars
        int introEnd = Math.max(2, (int) Math.round(bars * spec.introShare()));
        introEnd = Math.min(introEnd, bars - 5);
        int resBars = Math.max(2, bars / 6);
        int climaxEnd = bars - resBars;
        int climaxBars = "EPIC".equals(spec.moodKey()) ? Math.max(2, bars / 4) : Math.max(2, bars / 5);
        int climaxStart = Math.max(introEnd + 4, climaxEnd - climaxBars + 1);
        int middleSpan = climaxStart - 1 - introEnd;
        int themeLen = Math.max(1, middleSpan / 3);
        int devLen = Math.max(1, (middleSpan - themeLen) / 2);
        int themeEnd = introEnd + themeLen;
        int devEnd = themeEnd + devLen;

        return List.of(
            makeSection("Introduction", SectionRole.INTRO, MoodCompositionProfile.NarrativeStage.INTRODUCTION,
                1, introEnd, intense ? 38 : 30, "pp -> mp"),
            makeSection("Theme Presentation", SectionRole.BUILDUP, MoodCompositionProfile.NarrativeStage.THEME_PRESENTATION,
                introEnd + 1, themeEnd, 56, "mp"),
            makeSection("Theme Development", SectionRole.BUILDUP, MoodCompositionProfile.NarrativeStage.THEME_DEVELOPMENT,
                themeEnd + 1, devEnd, 68, "mf"),
            makeSection("Emotional Build", SectionRole.BUILDUP, MoodCompositionProfile.NarrativeStage.EMOTIONAL_BUILD,
                devEnd + 1, climaxStart - 1, intense ? 82 : 76, "mf -> f"),
            makeSection("Climax", SectionRole.CLIMAX, MoodCompositionProfile.NarrativeStage.CLIMAX,
                climaxStart, climaxEnd, climaxTarget, climaxDyn),
            makeSection("Resolution & Ending", SectionRole.RESOLUTION, MoodCompositionProfile.NarrativeStage.RESOLUTION_ENDING,
                climaxEnd + 1, bars, resVel, "mp -> pp")
        );
    }

    private List<SectionArcInfo> buildSuspenseSections(
            int bars, SceneTensionAnalyzer.SceneCompositionDirective dir) {
        int introEnd = Math.max(2, bars / 4);
        int resBars = Math.max(2, bars / 6);
        int climaxEnd = bars - resBars;
        int climaxBars = 2;
        int climaxStart = Math.max(introEnd + 4, climaxEnd - climaxBars + 1);
        int mid = climaxStart - 1 - introEnd;
        int s1 = introEnd + Math.max(1, mid / 3);
        int s2 = s1 + Math.max(1, (mid - (s1 - introEnd)) / 2);

        return switch (dir.trajectory()) {
            case PSYCHOLOGICAL_BUILD -> List.of(
                makeSection("Stealth Opening", SectionRole.INTRO, MoodCompositionProfile.NarrativeStage.INTRODUCTION,
                    1, introEnd, 26, "pp"),
                makeSection("Suspicious Ostinato", SectionRole.BUILDUP, MoodCompositionProfile.NarrativeStage.THEME_PRESENTATION,
                    introEnd + 1, s1, 46, "p -> mp"),
                makeSection("Sudden Withdrawal", SectionRole.BUILDUP, MoodCompositionProfile.NarrativeStage.THEME_DEVELOPMENT,
                    s1 + 1, s2, 34, "pp"),
                makeSection("Creeping Escalation", SectionRole.BUILDUP, MoodCompositionProfile.NarrativeStage.EMOTIONAL_BUILD,
                    s2 + 1, climaxStart - 1, 74, "mf -> f"),
                makeSection("Reveal & Stinger", SectionRole.CLIMAX, MoodCompositionProfile.NarrativeStage.CLIMAX,
                    climaxStart, climaxEnd, 88, "ff"),
                makeSection("Unresolved Tension", SectionRole.RESOLUTION, MoodCompositionProfile.NarrativeStage.RESOLUTION_ENDING,
                    climaxEnd + 1, bars, 32, "pp")
            );
            case SUPERNATURAL_DREAD -> List.of(
                makeSection("Low Drone Void", SectionRole.INTRO, MoodCompositionProfile.NarrativeStage.INTRODUCTION,
                    1, introEnd, 24, "pp"),
                makeSection("Uncanny Stirrings", SectionRole.BUILDUP, MoodCompositionProfile.NarrativeStage.THEME_PRESENTATION,
                    introEnd + 1, s1, 40, "p"),
                makeSection("Dissonant Swell", SectionRole.BUILDUP, MoodCompositionProfile.NarrativeStage.THEME_DEVELOPMENT,
                    s1 + 1, s2, 62, "mf"),
                makeSection("Unnatural Stillness", SectionRole.BUILDUP, MoodCompositionProfile.NarrativeStage.EMOTIONAL_BUILD,
                    s2 + 1, climaxStart - 1, 36, "pp"),
                makeSection("Apparition Stinger", SectionRole.CLIMAX, MoodCompositionProfile.NarrativeStage.CLIMAX,
                    climaxStart, climaxEnd, 82, "sfz"),
                makeSection("Fading Dread", SectionRole.RESOLUTION, MoodCompositionProfile.NarrativeStage.RESOLUTION_ENDING,
                    climaxEnd + 1, bars, 22, "ppp")
            );
            case COUNTDOWN_SUSPENSE -> List.of(
                makeSection("Ticking Pulse", SectionRole.INTRO, MoodCompositionProfile.NarrativeStage.INTRODUCTION,
                    1, introEnd, 46, "mp"),
                makeSection("Pressure Rise", SectionRole.BUILDUP, MoodCompositionProfile.NarrativeStage.THEME_PRESENTATION,
                    introEnd + 1, s1, 64, "mf"),
                makeSection("Accelerating Stakes", SectionRole.BUILDUP, MoodCompositionProfile.NarrativeStage.THEME_DEVELOPMENT,
                    s1 + 1, s2, 78, "f"),
                makeSection("Critical Hold", SectionRole.BUILDUP, MoodCompositionProfile.NarrativeStage.EMOTIONAL_BUILD,
                    s2 + 1, climaxStart - 1, 86, "f -> sub.p"),
                makeSection("Zero-Second Impact", SectionRole.CLIMAX, MoodCompositionProfile.NarrativeStage.CLIMAX,
                    climaxStart, climaxEnd, 96, "ff"),
                makeSection("Unresolved Aftershock", SectionRole.RESOLUTION, MoodCompositionProfile.NarrativeStage.RESOLUTION_ENDING,
                    climaxEnd + 1, bars, 38, "p")
            );
            case ISOLATION, NONE -> List.of(
                makeSection("Midnight Isolation", SectionRole.INTRO, MoodCompositionProfile.NarrativeStage.INTRODUCTION,
                    1, introEnd, 22, "pp"),
                makeSection("Distant Echoes", SectionRole.BUILDUP, MoodCompositionProfile.NarrativeStage.THEME_PRESENTATION,
                    introEnd + 1, s1, 36, "p"),
                makeSection("Empty Void", SectionRole.BUILDUP, MoodCompositionProfile.NarrativeStage.THEME_DEVELOPMENT,
                    s1 + 1, s2, 28, "ppp"),
                makeSection("Shadow Closer", SectionRole.BUILDUP, MoodCompositionProfile.NarrativeStage.EMOTIONAL_BUILD,
                    s2 + 1, climaxStart - 1, 50, "mp"),
                makeSection("Vanishing Silhouette", SectionRole.CLIMAX, MoodCompositionProfile.NarrativeStage.CLIMAX,
                    climaxStart, climaxEnd, 68, "mf"),
                makeSection("Chilling Stillness", SectionRole.RESOLUTION, MoodCompositionProfile.NarrativeStage.RESOLUTION_ENDING,
                    climaxEnd + 1, bars, 20, "ppp")
            );
        };
    }

    private boolean isSymphonicMode() {
        if (config.orchestrationMode == null || config.orchestrationMode.isBlank()) {
            return false;
        }
        String m = config.orchestrationMode.trim().toUpperCase(Locale.ROOT);
        return "SYMPHONIC_ORCHESTRA".equals(m) || "SYMPHONIC".equals(m) || "HOLLYWOOD".equals(m);
    }

    private String normalizeOrchestrationMode() {
        return isSymphonicMode() ? "SYMPHONIC_ORCHESTRA" : "CLASSIC_5";
    }

    private SectionArcInfo makeSection(
            String name, SectionRole role, MoodCompositionProfile.NarrativeStage stage,
            int startBar, int endBar, int energy, String dyn) {
        SectionArcInfo info = new SectionArcInfo();
        info.sectionName = name;
        info.role = role.name();
        info.narrativeStage = stage != null ? stage.name() : null;
        info.startBar = startBar;
        info.endBar = endBar;
        info.targetEnergy = energy;
        info.dynamicMarking = dyn;
        return info;
    }

    private SectionRole inferRoleFromName(String name, int startBar, int totalBars) {
        if (name != null) {
            String lower = name.toLowerCase(Locale.ROOT);
            if (lower.contains("intro") || lower.contains("open") || lower.contains("statement")) return SectionRole.INTRO;
            if (lower.contains("build") || lower.contains("rise") || lower.contains("develop")) return SectionRole.BUILDUP;
            if (lower.contains("climax") || lower.contains("peak") || lower.contains("surge")) return SectionRole.CLIMAX;
            if (lower.contains("resolv") || (directionProfile.active() && lower.contains("resol"))
                    || lower.contains("outro") || lower.contains("end") || lower.contains("release")) return SectionRole.RESOLUTION;
        }
        double ratio = (double) startBar / Math.max(1, totalBars);
        if (ratio <= 0.25) return SectionRole.INTRO;
        if (ratio <= 0.6) return SectionRole.BUILDUP;
        if (ratio < 0.85) return SectionRole.CLIMAX;
        return SectionRole.RESOLUTION;
    }

    private SectionArcInfo sectionForBar(List<SectionArcInfo> sections, int barOneBased) {
        for (SectionArcInfo s : sections) {
            if (barOneBased >= s.startBar && barOneBased <= s.endBar) {
                return s;
            }
        }
        return sections.get(sections.size() - 1);
    }

    public static <E extends Enum<E>> E parseNullableEnum(String raw, Class<E> enumType) {
        if (raw == null || raw.isBlank() || "AUTO".equalsIgnoreCase(raw.trim())) {
            return null;
        }
        try {
            return Enum.valueOf(enumType, raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    public static double computeBarDynamicFactor(
            int barZeroBased, SectionArcInfo sec, ArrangementArchetype archetype) {
        return computeBarDynamicFactor(barZeroBased, sec, archetype, true);
    }

    public static double computeBarDynamicFactor(
            int barZeroBased, SectionArcInfo sec, ArrangementArchetype archetype, boolean directionActive) {
        SectionRole role = parseEnumOrDefault(sec.role, SectionRole.BUILDUP);
        int span = Math.max(1, sec.endBar - sec.startBar + 1);
        int offset = Math.max(0, (barZeroBased + 1) - sec.startBar);
        double progress = span <= 1 ? 0.5 : (double) offset / (span - 1);

        double base = switch (role) {
            case INTRO -> 0.62 + progress * 0.12;        // pp -> mp (0.62 -> 0.74)
            case BUILDUP -> 0.76 + progress * 0.22;      // crescendo mp -> f (0.76 -> 0.98)
            case CLIMAX -> 1.06 + (1.0 - Math.abs(progress - 0.5)) * 0.12; // f -> ff peak (1.06 -> 1.18)
            case RESOLUTION -> 0.86 - progress * 0.26;   // diminuendo mp -> pp (0.86 -> 0.60)
        };
        if (archetype == ArrangementArchetype.INTIMATE_SOLO_BUILD && role == SectionRole.INTRO) {
            base -= 0.06;
        } else if (archetype == ArrangementArchetype.DRIVING_OSTINATO && role == SectionRole.CLIMAX) {
            base += 0.04;
        }
        if (!directionActive) {
            return Math.max(0.54, Math.min(1.22, base));
        }
        if (sec.targetEnergy > 0) {
            double neutral = switch (role) {
                case INTRO -> 35.0;
                case BUILDUP -> 65.0;
                case CLIMAX -> 90.0;
                case RESOLUTION -> 35.0;
            };
            double energyDelta = Math.max(-0.35, Math.min(0.35, (sec.targetEnergy - neutral) / 100.0));
            base += energyDelta * 0.80;
        }
        return Math.max(0.46, Math.min(1.24, base));
    }

    private double computeBarDynamicFactor(
            int barZeroBased, int totalBars, SectionArcInfo sec, ArrangementArchetype archetype) {
        return computeBarDynamicFactor(barZeroBased, sec, archetype, directionProfile.active());
    }

    private int sectionRegisterOffset(SectionRole role, ArrangementArchetype archetype) {
        int base = switch (role) {
            case INTRO -> -3;
            case BUILDUP -> 2;
            case CLIMAX -> 6;
            case RESOLUTION -> -1;
        };
        if (archetype == ArrangementArchetype.AMBIENT_DRIFT && role == SectionRole.CLIMAX) {
            base += 2;
        }
        return base;
    }

    private double sectionRestProbability(RhythmProfile profile, SectionRole role, ArrangementArchetype archetype) {
        double base = moodRestProbabilityForProfile(profile);
        if (role == SectionRole.INTRO || role == SectionRole.RESOLUTION) {
            base += 0.05;
        } else if (role == SectionRole.CLIMAX) {
            base *= 0.45;
        }
        if (archetype == ArrangementArchetype.AMBIENT_DRIFT) base += 0.04;
        if (archetype == ArrangementArchetype.DRIVING_OSTINATO && role != SectionRole.RESOLUTION) base *= 0.4;
        return Math.min(0.24, Math.max(0.01, base));
    }

    private MotifTransform[] buildBarTransformPlan(List<SectionArcInfo> sections) {
        MotifTransform[] plan = new MotifTransform[config.bars];
        plan[0] = MotifTransform.REPEAT;

        MotifTransform[] buildupPool = config.motifVariation == 0
            ? new MotifTransform[]{MotifTransform.REPEAT, MotifTransform.TRANSPOSE_UP}
            : new MotifTransform[]{MotifTransform.TRANSPOSE_UP, MotifTransform.SEQUENCE, MotifTransform.ORNAMENT, MotifTransform.INVERSION};

        MotifTransform[] climaxPool = config.motifVariation == 0
            ? new MotifTransform[]{MotifTransform.TRANSPOSE_UP, MotifTransform.CLIMAX}
            : (config.motifVariation == 1
                ? new MotifTransform[]{MotifTransform.CLIMAX, MotifTransform.SEQUENCE, MotifTransform.TRANSPOSE_UP}
                : new MotifTransform[]{MotifTransform.CLIMAX, MotifTransform.INVERSION, MotifTransform.RETROGRADE, MotifTransform.SEQUENCE});

        for (int b = 1; b < config.bars; b++) {
            SectionArcInfo sec = sectionForBar(sections, b + 1);
            SectionRole role = parseEnumOrDefault(sec.role, SectionRole.BUILDUP);
            plan[b] = switch (role) {
                case INTRO -> (config.motifVariation >= 1 && rng.nextDouble() < 0.35) ? MotifTransform.ORNAMENT : MotifTransform.REPEAT;
                case BUILDUP -> buildupPool[rng.nextInt(buildupPool.length)];
                case CLIMAX -> climaxPool[rng.nextInt(climaxPool.length)];
                case RESOLUTION -> (b == config.bars - 1 || rng.nextBoolean()) ? MotifTransform.REPEAT : MotifTransform.TRANSPOSE_DOWN;
            };
        }
        return plan;
    }

    private int chooseBarTransposeShift(MotifTransform transform, SectionRole role) {
        int maxStep = config.motifVariation == 0 ? 1 : (config.motifVariation == 1 ? 2 : 4);
        int roleBoost = (role == SectionRole.CLIMAX) ? 1 : 0;
        return switch (transform) {
            case TRANSPOSE_UP -> 1 + rng.nextInt(maxStep) + roleBoost;
            case TRANSPOSE_DOWN -> -(1 + rng.nextInt(maxStep));
            case CLIMAX -> 2 + rng.nextInt(Math.max(1, maxStep)) + roleBoost;
            case SEQUENCE -> (role == SectionRole.RESOLUTION ? -1 : 1) * (1 + rng.nextInt(Math.max(1, maxStep)));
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
            int registerAnchor,
            DiatonicChord barChord) {

        int mSize = c.motif.size();
        int motifIdx = (transform == MotifTransform.RETROGRADE)
            ? mSize - 1 - (eventIndex % mSize)
            : eventIndex % mSize;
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

        if (config.motifVariation >= 1) {
            double arc = phraseArcFactor(bar, contour);
            if (arc > 0.65 && rng.nextDouble() < 0.35) shiftSteps += 1;
            else if (arc < 0.25 && rng.nextDouble() < 0.35) shiftSteps -= 1;
        }

        int p = moveInPool(base, shiftSteps);
        // Align strong downbeat (event 0) to the bar's chord when within 1 scale step
        if (eventIndex == 0 && !barChord.containsPitchClass(p) && rng.nextDouble() < 0.65) {
            p = nearestChordToneInPool(p, barChord, 5);
        }
        if (Math.abs(p - previous) > 12 && rng.nextDouble() < 0.8) {
            p = nearestPoolPitch(previous + Integer.signum(p - previous) * 5);
        }
        if (Math.abs(p - registerAnchor) > 19) {
            p = nearestPoolPitch((p + registerAnchor) / 2);
        }
        return p;
    }

    private int nearestChordToneInPool(int targetPitch, DiatonicChord chord, int maxSemitoneAdjust) {
        int best = targetPitch;
        int bestDist = Integer.MAX_VALUE;
        for (int p : melodyPool) {
            if (chord.containsPitchClass(p)) {
                int dist = Math.abs(p - targetPitch);
                if (dist <= maxSemitoneAdjust && dist < bestDist) {
                    bestDist = dist;
                    best = p;
                }
            }
        }
        return best;
    }

    private int chooseRegisterAnchor(ContourProfile contour, ArrangementArchetype archetype) {
        int base = switch (contour) {
            case ASCENDING -> 58 + rng.nextInt(5);
            case DESCENDING -> 68 + rng.nextInt(5);
            default -> 60 + rng.nextInt(9);
        };
        return switch (archetype) {
            case INTIMATE_SOLO_BUILD -> base - 2;
            case AMBIENT_DRIFT -> base + 2;
            case DRIVING_OSTINATO -> clamp(base, 57, 66);
            default -> base;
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
            int registerAnchor,
            DiatonicChord barChord) {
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

            if (barChord != null && barChord.containsPitchClass(p)) w *= 1.65;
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
        // Prefer scale degree 7 (below tonic) or scale degree 2 (above tonic) for authentic resolution
        if (tonicIdx - 1 >= 0) candidates.add(melodyPool[tonicIdx - 1]);
        if (tonicIdx + 1 < melodyPool.length) candidates.add(melodyPool[tonicIdx + 1]);
        if (tonicIdx - 2 >= 0) candidates.add(melodyPool[tonicIdx - 2]);
        if (candidates.isEmpty()) return targetTonic;

        candidates.sort(Comparator.comparingInt(p -> Math.abs(p - previous)));
        return candidates.get(rng.nextInt(Math.min(2, candidates.size())));
    }

    private int chooseHalfCadencePitch(Composition c, int bar, int previous) {
        DiatonicChord chord = chordInfoForBar(c, bar);
        int thirdPc = chord.thirdPc;
        int fifthPc = chord.fifthPc;
        int best = nearestPoolPitch(previous);
        int bestDist = Integer.MAX_VALUE;
        for (int p : melodyPool) {
            int pc = Math.floorMod(p, 12);
            if (pc == fifthPc || pc == thirdPc || pc == chord.rootPc) {
                int dist = Math.abs(p - previous);
                if (dist < bestDist) {
                    bestDist = dist;
                    best = p;
                }
            }
        }
        return best;
    }

    private int[] chooseFirstBarRhythm(RhythmProfile profile, ArrangementArchetype archetype) {
        if (!config.motifEnabled) {
            return chooseSectionRhythmForBar(profile, archetype, SectionRole.INTRO, 0, false, false);
        }
        List<int[]> candidates = new ArrayList<>();
        int[] introPool = switch (archetype) {
            case DRIVING_OSTINATO -> new int[]{2, 4, 6, 12, 13};
            case AMBIENT_DRIFT -> new int[]{3, 8, 9, 10, 17};
            case INTIMATE_SOLO_BUILD -> new int[]{0, 3, 4, 9, 14};
            default -> preferredRhythmIndices(profile);
        };
        for (int idx : introPool) {
            if (RHYTHMS[idx].length >= Math.min(config.motifLength, 5)) {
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
            return chooseSectionRhythmForBar(profile, archetype, SectionRole.INTRO, 0, false, false);
        }
        return candidates.get(rng.nextInt(candidates.size())).clone();
    }

    private int[] chooseSectionRhythmForBar(
            RhythmProfile profile,
            ArrangementArchetype archetype,
            SectionRole role,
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

        int[] pool = switch (role) {
            case INTRO -> switch (archetype) {
                case DRIVING_OSTINATO -> new int[]{0, 2, 4, 12};
                case AMBIENT_DRIFT -> new int[]{10, 11, 17, 19, 3};
                case CALL_AND_RESPONSE -> (bar % 2 == 0) ? new int[]{0, 4, 6} : new int[]{10, 11, 19};
                default -> new int[]{0, 3, 8, 9, 10};
            };
            case BUILDUP -> switch (archetype) {
                case DRIVING_OSTINATO -> new int[]{2, 5, 7, 12, 13, 16};
                case AMBIENT_DRIFT -> new int[]{3, 4, 8, 14, 15};
                case CALL_AND_RESPONSE -> (bar % 2 == 0) ? new int[]{1, 6, 12, 16} : new int[]{9, 10, 14};
                default -> preferredRhythmIndices(profile);
            };
            case CLIMAX -> switch (archetype) {
                case DRIVING_OSTINATO -> new int[]{1, 7, 12, 13, 16, 18};
                case SYMPHONIC_SWELL, INTIMATE_SOLO_BUILD -> new int[]{2, 4, 6, 7, 12, 16, 18};
                case AMBIENT_DRIFT -> new int[]{4, 6, 14, 16, 17};
                case CALL_AND_RESPONSE -> new int[]{1, 2, 7, 13, 16, 18};
            };
            case RESOLUTION -> new int[]{3, 9, 10, 11, 14, 17};
        };

        int idx = pool[rng.nextInt(pool.length)];
        return RHYTHMS[idx].clone();
    }

    private int[] chooseRhythmForBar(
            RhythmProfile profile,
            int bar,
            boolean isMidPhraseEnd,
            boolean isFinalBar) {
        return chooseSectionRhythmForBar(profile, ArrangementArchetype.SYMPHONIC_SWELL, SectionRole.BUILDUP, bar, isMidPhraseEnd, isFinalBar);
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
        return chordInfoForBar(null, bar).toTriadArray();
    }

    public int[] chordForBar(Composition c, int bar) {
        return chordInfoForBar(c, bar).toTriadArray();
    }

    public DiatonicChord chordInfoForBar(Composition c, int bar) {
        if (c != null && c.tensionBarChords != null && bar >= 0 && bar < c.tensionBarChords.size()) {
            return c.tensionBarChords.get(bar);
        }
        if (c != null && c.barChordDegrees != null && bar >= 0 && bar < c.barChordDegrees.size()) {
            int deg = Math.floorMod(c.barChordDegrees.get(bar), scaleChords.length);
            DiatonicChord base = scaleChords[deg];
            if (c.barChordQualities != null && bar < c.barChordQualities.size()) {
                ChordQuality target = parseEnumOrDefault(c.barChordQualities.get(bar), base.quality);
                return applyChordColour(base, target);
            }
            return base;
        }
        if (c != null && config.bars > 0 && bar == config.bars - 1) {
            return scaleChords[0];
        }
        int progIdx = c != null ? Math.floorMod(c.progressionIndex, scaleProgressions.size()) : 0;
        int[] template = scaleProgressions.get(progIdx);
        int deg = clamp(template[Math.floorMod(bar, template.length)], 0, scaleChords.length - 1);
        return scaleChords[deg];
    }

    // ---------------- ARRANGEMENT EXTRACTION & VOICE LEADING (ALL 5 TRACKS) ----------------

    public ArrangementData buildArrangementData(Composition c) {
        ArrangementData data = new ArrangementData();
        data.bars = c.bars;
        data.motifPitches = c.motif;
        data.motifNoteNames = new ArrayList<>();
        for (int p : c.motif) {
            data.motifNoteNames.add(midiToNoteName(p));
        }
        data.orchestrationSummary = c.orchestrationSummary;
        data.scaleName = scaleType.displayName();
        data.tonicNoteName = pcToName(tonic);

        ArrangementArchetype archetype = parseEnumOrDefault(c.archetype, ArrangementArchetype.SYMPHONIC_SWELL);
        data.archetype = archetype.name();
        data.rhythmProfile = c.rhythmProfile;
        data.contourProfile = c.contourProfile;

        List<SectionArcInfo> sections = (c.sections != null && !c.sections.isEmpty())
            ? copySections(c.sections)
            : buildSectionsForComposition(c.bars.size());
        data.sections = sections;

        data.chords = new ArrayList<>(c.bars.size());
        data.notes = new ArrayList<>();
        data.expressionEvents = new ArrayList<>();

        List<DiatonicChord> barChords = new ArrayList<>(c.bars.size());
        for (int b = 0; b < c.bars.size(); b++) {
            DiatonicChord barChordObj = chordInfoForBar(c, b);
            barChords.add(barChordObj);
            int[] chord = barChordObj.toTriadArray();
            int[] extChord = barChordObj.toExtendedArray();
            BarChordInfo chordInfo = new BarChordInfo();
            chordInfo.bar = b + 1;
            chordInfo.pitchClasses = List.of(chord[0], chord[1], chord[2]);
            chordInfo.noteNames = List.of(pcToName(chord[0]), pcToName(chord[1]), pcToName(chord[2]));
            List<Integer> extPcs = new ArrayList<>(extChord.length);
            List<String> extNames = new ArrayList<>(extChord.length);
            for (int pc : extChord) {
                extPcs.add(pc);
                extNames.add(pcToName(pc));
            }
            chordInfo.extendedPitchClasses = Collections.unmodifiableList(extPcs);
            chordInfo.extendedNoteNames = Collections.unmodifiableList(extNames);
            chordInfo.chordSymbol = barChordObj.symbol;
            chordInfo.romanNumeral = barChordObj.romanNumeral;
            chordInfo.quality = barChordObj.quality.name();
            chordInfo.chordLabel = barChordObj.symbol + " (" + barChordObj.romanNumeral + ": "
                + String.join("-", chordInfo.extendedNoteNames) + ")";
            data.chords.add(chordInfo);
        }

        double secondsPerBeat = 60.0 / config.bpm;
        double secondsPerTick = secondsPerBeat / PPQ;
        data.orchestrationMode = normalizeOrchestrationMode();
        SceneTensionAnalyzer.SceneCompositionDirective activeDir =
            (c.sceneDirective != null && c.sceneDirective.active()) ? c.sceneDirective : this.sceneDirective;
        if (activeDir != null && activeDir.active()) {
            data.suspenseTrajectory = activeDir.trajectory().name();
            data.sceneDirectiveSummary = activeDir.directiveSummary();
            data.tensionEvents = new ArrayList<>(activeDir.tensionEvents());
        }

        if (isSymphonicMode()) {
            SymphonicOrchestrator.populateSymphonicArrangement(
                data, c, barChords, sections, pitchClasses, config, pcToName(tonic), moodVelocity(), secondsPerTick
            );
        } else {
            OrchestrationIntelligenceEngine.populateArrangement(
                data, c, barChords, sections, pitchClasses, config, pcToName(tonic), moodVelocity(), secondsPerTick
            );
        }
        if (activeDir != null && activeDir.active()) {
            TensionPrimitives.applyTensionEventsToArrangement(data, config, activeDir, tonic, secondsPerTick);
        }
        data.variationLabel = CompositionIdentityAnalyzer.deriveVariationLabel(c);
        data.variationSummary = CompositionIdentityAnalyzer.deriveVariationSummary(c, data, config);
        return data;
    }

    /**
     * Exposes immutable per-bar orchestration contexts for inspection and independent verification.
     */
    public List<OrchestrationIntelligenceEngine.BarOrchestrationState> buildBarStatesForComposition(Composition c) {
        List<SectionArcInfo> sections = (c.sections != null && !c.sections.isEmpty())
            ? copySections(c.sections)
            : buildSectionsForComposition(c.bars.size());
        List<DiatonicChord> barChords = new ArrayList<>(c.bars.size());
        for (int b = 0; b < c.bars.size(); b++) {
            barChords.add(chordInfoForBar(c, b));
        }
        double secondsPerTick = (60.0 / config.bpm) / PPQ;
        return OrchestrationIntelligenceEngine.prepareBarStates(
            c, barChords, sections, pitchClasses, config, pcToName(tonic), moodVelocity(), secondsPerTick
        );
    }

    private List<SectionArcInfo> copySections(List<SectionArcInfo> src) {
        List<SectionArcInfo> list = new ArrayList<>(src.size());
        for (SectionArcInfo s : src) {
            SectionArcInfo copy = new SectionArcInfo();
            copy.sectionName = s.sectionName;
            copy.role = s.role;
            copy.narrativeStage = s.narrativeStage;
            copy.startBar = s.startBar;
            copy.endBar = s.endBar;
            copy.targetEnergy = s.targetEnergy;
            copy.dynamicMarking = s.dynamicMarking;
            copy.activeTracks = new ArrayList<>();
            list.add(copy);
        }
        return list;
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

        Map<String, Track> trackMap = new LinkedHashMap<>();
        trackMap.put("piano", lead);
        trackMap.put("strings", strings);
        trackMap.put("cello", cello);
        trackMap.put("pad", pad);
        trackMap.put("bass", bass);

        Map<String, Integer> extraTrackChannelMap = new LinkedHashMap<>();
        Set<Integer> usedChannels = new HashSet<>(Set.of(0, 1, 2, 3, 4));
        int nextDynamicChannel = 5;

        if (arrangement != null && arrangement.notes != null) {
            for (TrackNoteInfo note : arrangement.notes) {
                if (note.pitch < 0 || note.track == null || note.track.isBlank()) continue;
                String rawTrack = note.track;
                String norm = com.cinematic.bgm.audio.OrchestralInstrumentCatalog.normalizeTrackKey(rawTrack);
                if (trackMap.containsKey(rawTrack) || extraTrackChannelMap.containsKey(rawTrack)) continue;

                var spec = com.cinematic.bgm.audio.OrchestralInstrumentCatalog.lookupByTrack(norm);
                boolean isPerc = com.cinematic.bgm.audio.OrchestralInstrumentCatalog.isPercussion(
                        note.channel, note.bank, norm);
                int resolvedCh;
                if (isPerc) {
                    resolvedCh = com.cinematic.bgm.audio.OrchestralInstrumentCatalog.PERCUSSION_CHANNEL;
                    usedChannels.add(resolvedCh);
                } else if (note.channel >= 0 && note.channel <= 15
                        && note.channel != com.cinematic.bgm.audio.OrchestralInstrumentCatalog.PERCUSSION_CHANNEL
                        && !usedChannels.contains(note.channel)) {
                    resolvedCh = note.channel;
                    usedChannels.add(resolvedCh);
                } else {
                    resolvedCh = allocateMelodicChannel(spec.defaultChannel(), usedChannels, nextDynamicChannel);
                    while (usedChannels.contains(nextDynamicChannel)
                            || nextDynamicChannel == com.cinematic.bgm.audio.OrchestralInstrumentCatalog.PERCUSSION_CHANNEL) {
                        nextDynamicChannel++;
                    }
                }
                int resolvedProgram = (note.program > 0 || "piano".equals(norm))
                        ? clamp(note.program, 0, 127)
                        : spec.program();

                Track extTrack = seq.createTrack();
                int resolvedBank = Math.max(0, note.bank);
                if (resolvedBank > 0 && resolvedBank < 128) {
                    addControlChange(extTrack, resolvedCh, 0, clamp(resolvedBank, 0, 127), 0);
                }
                addProgram(extTrack, resolvedCh, resolvedProgram);
                trackMap.put(rawTrack, extTrack);
                extraTrackChannelMap.put(rawTrack, resolvedCh);
            }
        }

        if (arrangement != null && arrangement.expressionEvents != null) {
            for (ExpressionEvent evt : arrangement.expressionEvents) {
                if (!isLegacyTrackEnabled(evt.track)) continue;

                Track target = trackMap.get(evt.track);
                if (target != null) {
                    int ch = extraTrackChannelMap.getOrDefault(evt.track, clamp(evt.channel, 0, 15));
                    addControlChange(target, ch, evt.controller, evt.value, evt.tick);
                }
            }
        }

        if (arrangement != null && arrangement.notes != null) {
            for (TrackNoteInfo note : arrangement.notes) {
                if (note.pitch < 0) continue;
                if (!isLegacyTrackEnabled(note.track)) continue;

                Track target = trackMap.get(note.track);
                if (target != null) {
                    int ch = extraTrackChannelMap.getOrDefault(note.track, clamp(note.channel, 0, 15));
                    addNote(target, ch, note.pitch, note.velocity, note.startTick, note.durationTick);
                }
            }
        }

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        MidiSystem.write(seq, 1, baos);
        return baos.toByteArray();
    }

    private boolean isLegacyTrackEnabled(String track) {
        if ("strings".equals(track)) return config.addStrings;
        if ("cello".equals(track)) return config.addCello;
        if ("pad".equals(track)) return config.addPads;
        if ("bass".equals(track)) return config.addBass;
        return true;
    }

    private static int allocateMelodicChannel(int preferred, Set<Integer> usedChannels, int fallbackStart) {
        if (preferred >= 0 && preferred <= 15
                && preferred != com.cinematic.bgm.audio.OrchestralInstrumentCatalog.PERCUSSION_CHANNEL
                && usedChannels.add(preferred)) {
            return preferred;
        }
        for (int ch = Math.max(5, fallbackStart); ch <= 15; ch++) {
            if (ch != com.cinematic.bgm.audio.OrchestralInstrumentCatalog.PERCUSSION_CHANNEL && usedChannels.add(ch)) {
                return ch;
            }
        }
        for (int ch = 5; ch <= 15; ch++) {
            if (ch != com.cinematic.bgm.audio.OrchestralInstrumentCatalog.PERCUSSION_CHANNEL && usedChannels.add(ch)) {
                return ch;
            }
        }
        return 1;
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

    private void addControlChange(Track track, int channel, int controller, int value, long tick) throws Exception {
        ShortMessage cc = new ShortMessage();
        cc.setMessage(ShortMessage.CONTROL_CHANGE, channel, clamp(controller, 0, 127), clamp(value, 0, 127));
        track.add(new MidiEvent(cc, Math.max(0, tick)));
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
        if (directionProfile.active() || isSymphonicMode()) {
            return MoodCompositionProfile.resolve(config.mood).baseVelocity();
        }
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
        if (directionProfile.active() || isSymphonicMode()) {
            return MoodCompositionProfile.resolve(config.mood).ascendingWeight();
        }
        return switch (config.mood) {
            case "SAD" -> 0.85;
            case "DARK" -> 0.9;
            case "HOPEFUL", "EPIC" -> 1.35;
            default -> 1.0;
        };
    }

    private double moodDescendingWeight() {
        if (directionProfile.active() || isSymphonicMode()) {
            return MoodCompositionProfile.resolve(config.mood).descendingWeight();
        }
        return switch (config.mood) {
            case "SAD", "EMOTIONAL" -> 1.2;
            case "HOPEFUL", "EPIC" -> 0.9;
            default -> 1.0;
        };
    }

    private double moodRestProbabilityForProfile(RhythmProfile profile) {
        double base = (directionProfile.active() || isSymphonicMode())
            ? MoodCompositionProfile.resolve(config.mood).restChance()
            : switch (config.mood) {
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
         .append('|').append(c.archetype)
         .append('|').append(c.progressionIndex)
         .append(':').append(c.barChordDegrees);
        if (c.barChordQualities != null && !c.barChordQualities.isEmpty()) {
            s.append(':').append(c.barChordQualities);
        }
        s.append(':').append(c.stringsMode).append('@').append(c.stringsEntryBar)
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

    private static int mod12(int val) {
        return Math.floorMod(val, 12);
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
