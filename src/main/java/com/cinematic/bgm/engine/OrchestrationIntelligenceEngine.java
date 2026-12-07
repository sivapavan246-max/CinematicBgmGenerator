package com.cinematic.bgm.engine;

import com.cinematic.bgm.engine.CinematicEngineCore.ArrangementArchetype;
import com.cinematic.bgm.engine.CinematicEngineCore.ArrangementData;
import com.cinematic.bgm.engine.CinematicEngineCore.BarChordInfo;
import com.cinematic.bgm.engine.CinematicEngineCore.BassMode;
import com.cinematic.bgm.engine.CinematicEngineCore.CelloMode;
import com.cinematic.bgm.engine.CinematicEngineCore.Composition;
import com.cinematic.bgm.engine.CinematicEngineCore.CreativeDirectionProfile;
import com.cinematic.bgm.engine.CinematicEngineCore.DiatonicChord;
import com.cinematic.bgm.engine.CinematicEngineCore.EndingStyle;
import com.cinematic.bgm.engine.CinematicEngineCore.EngineConfig;
import com.cinematic.bgm.engine.CinematicEngineCore.ExpressionEvent;
import com.cinematic.bgm.engine.CinematicEngineCore.HarmonicStrategy;
import com.cinematic.bgm.engine.CinematicEngineCore.NoteEvent;
import com.cinematic.bgm.engine.CinematicEngineCore.PadMode;
import com.cinematic.bgm.engine.CinematicEngineCore.SectionArcInfo;
import com.cinematic.bgm.engine.CinematicEngineCore.SectionRole;
import com.cinematic.bgm.engine.CinematicEngineCore.StringsMode;
import com.cinematic.bgm.engine.CinematicEngineCore.TrackNoteInfo;
import com.cinematic.bgm.engine.MotifSentenceEngine.BarPlan;
import com.cinematic.bgm.engine.MotifSentenceEngine.MotifCell;
import com.cinematic.bgm.engine.MotifSentenceEngine.SentenceFunction;

import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Phase 5.2.1 Orchestration Intelligence Engine.
 * Establishes an immutable {@link BarOrchestrationState} shared context,
 * instrument-specific register preferences (guidance allowing expressive overlap),
 * deterministic derived randomness isolated from the Phase 5.1 melody RNG stream,
 * and mutually independent per-instrument bar builders.
 */
public final class OrchestrationIntelligenceEngine {

    public enum InstrumentId {
        PIANO("piano", 0, 0),
        STRINGS("strings", 1, 48),
        CELLO("cello", 2, 42),
        PAD("pad", 3, 89),
        BASS("bass", 4, 43);

        private final String trackName;
        private final int channel;
        private final int defaultProgram;

        InstrumentId(String trackName, int channel, int defaultProgram) {
            this.trackName = trackName;
            this.channel = channel;
            this.defaultProgram = defaultProgram;
        }

        public String trackName() {
            return trackName;
        }

        public int channel() {
            return channel;
        }

        public int defaultProgram() {
            return defaultProgram;
        }
    }

    /**
     * Preferred MIDI tessitura and coordination guidance per instrument.
     * Bounds act as intelligent preferences rather than rigid prohibitions so
     * octave doubling, chord reinforcement, and climax overlap remain natural.
     */
    public record RegisterPreference(
            InstrumentId instrument,
            int channel,
            int program,
            int absoluteMinMidi,
            int preferredLowMidi,
            int preferredHighMidi,
            int absoluteMaxMidi,
            boolean allowsClimaxDoubling,
            String roleSummary) {

        public boolean containsPreferred(int midi) {
            return midi >= preferredLowMidi && midi <= preferredHighMidi;
        }

        public boolean containsAllowed(int midi) {
            return midi >= absoluteMinMidi && midi <= absoluteMaxMidi;
        }
    }

    public record EffectiveRegisterWindow(int minMidi, int maxMidi, boolean climaxExtensionAllowed) {}

    public enum OverlapClassification {
        DISJOINT,
        INTENTIONAL_OCTAVE_DOUBLING,
        INTENTIONAL_UNISON_REINFORCEMENT,
        EXPRESSIVE_CHORD_LAYERING,
        POTENTIAL_LOW_MID_CONGESTION
    }

    public static final class InstrumentRegisterProfile {
        private final Map<InstrumentId, RegisterPreference> preferences;

        private InstrumentRegisterProfile(Map<InstrumentId, RegisterPreference> prefs) {
            this.preferences = Collections.unmodifiableMap(new EnumMap<>(prefs));
        }

        public static InstrumentRegisterProfile defaults() {
            Map<InstrumentId, RegisterPreference> map = new EnumMap<>(InstrumentId.class);
            map.put(InstrumentId.PIANO, new RegisterPreference(
                InstrumentId.PIANO, 0, 0, 36, 48, 84, 88, true,
                "Lead motif (RH 48..84) and harmonic support"));
            map.put(InstrumentId.STRINGS, new RegisterPreference(
                InstrumentId.STRINGS, 1, 48, 55, 60, 88, 91, true,
                "Upper harmonic swells, pads, and climax octave doubling"));
            map.put(InstrumentId.CELLO, new RegisterPreference(
                InstrumentId.CELLO, 2, 42, 42, 45, 64, 69, true,
                "Tenor-bass lyrical foundation and counter-melody"));
            map.put(InstrumentId.PAD, new RegisterPreference(
                InstrumentId.PAD, 3, 89, 46, 52, 76, 79, false,
                "Atmospheric harmonic bed shaped to limit low-mid mud"));
            map.put(InstrumentId.BASS, new RegisterPreference(
                InstrumentId.BASS, 4, 43, 36, 36, 50, 52, false,
                "Contrabass root and cadential anchor"));
            return new InstrumentRegisterProfile(map);
        }

        public RegisterPreference preferenceFor(InstrumentId id) {
            return preferences.get(id);
        }

        public Map<InstrumentId, RegisterPreference> asMap() {
            return preferences;
        }

        /**
         * Resolves effective register guidance for a track in a given bar context.
         * Nudges Pad subtly upward when Bass and Cello simultaneously occupy the low-mid zone
         * outside Climax, while leaving expressive overlap and Climax layering unlocked.
         */
        public EffectiveRegisterWindow resolveEffectiveWindow(
                InstrumentId id, SectionRole role, boolean bassActive, boolean celloActive) {
            RegisterPreference pref = preferences.get(id);
            if (id == InstrumentId.PAD && bassActive && celloActive && role != SectionRole.CLIMAX) {
                return new EffectiveRegisterWindow(55, 79, pref.allowsClimaxDoubling());
            }
            if (id == InstrumentId.PAD && (bassActive || celloActive) && role != SectionRole.CLIMAX) {
                return new EffectiveRegisterWindow(52, pref.preferredHighMidi(), pref.allowsClimaxDoubling());
            }
            if (id == InstrumentId.STRINGS) {
                int max = (role == SectionRole.CLIMAX) ? pref.absoluteMaxMidi() : 88;
                return new EffectiveRegisterWindow(pref.preferredLowMidi(), max, true);
            }
            return new EffectiveRegisterWindow(pref.preferredLowMidi(), pref.preferredHighMidi(), pref.allowsClimaxDoubling());
        }

        /**
         * Distinguishes intentional orchestral layering (octave doubling, chord reinforcement,
         * climax sharing) from narrow low-mid chromatic/whole-step pileups.
         */
        public static OverlapClassification classifyOverlap(
                InstrumentId first,
                InstrumentId second,
                int pitchFirst,
                int pitchSecond,
                SectionRole role,
                DiatonicChord chord) {
            if (pitchFirst < 0 || pitchSecond < 0) {
                return OverlapClassification.DISJOINT;
            }
            int diff = Math.abs(pitchFirst - pitchSecond);
            if (diff == 0) {
                if (first == InstrumentId.BASS && second == InstrumentId.PAD
                        || second == InstrumentId.BASS && first == InstrumentId.PAD) {
                    return pitchFirst < 55
                        ? OverlapClassification.POTENTIAL_LOW_MID_CONGESTION
                        : OverlapClassification.INTENTIONAL_UNISON_REINFORCEMENT;
                }
                return OverlapClassification.INTENTIONAL_UNISON_REINFORCEMENT;
            }
            if (diff % 12 == 0 && (first == InstrumentId.PIANO || second == InstrumentId.PIANO
                    || role == SectionRole.CLIMAX)) {
                return OverlapClassification.INTENTIONAL_OCTAVE_DOUBLING;
            }
            if (pitchFirst < 57 && pitchSecond < 57 && diff <= 2
                    && first != InstrumentId.PIANO && second != InstrumentId.PIANO) {
                return OverlapClassification.POTENTIAL_LOW_MID_CONGESTION;
            }
            if (chord != null && chord.containsPitchClass(pitchFirst) && chord.containsPitchClass(pitchSecond)) {
                return OverlapClassification.EXPRESSIVE_CHORD_LAYERING;
            }
            return (diff >= 12) ? OverlapClassification.DISJOINT : OverlapClassification.EXPRESSIVE_CHORD_LAYERING;
        }
    }

    public record TrackActivation(
            boolean pianoActive,
            boolean stringsActive,
            boolean celloActive,
            boolean padActive,
            boolean bassActive) {

        public boolean isActive(InstrumentId id) {
            return switch (id) {
                case PIANO -> pianoActive;
                case STRINGS -> stringsActive;
                case CELLO -> celloActive;
                case PAD -> padActive;
                case BASS -> bassActive;
            };
        }
    }

    public record TrackModeSelection(
            StringsMode stringsMode,
            CelloMode celloMode,
            PadMode padMode,
            BassMode bassMode) {}

    public record ProfileModeDefaults(
            StringsMode stringsMode,
            int stringsEntryBar,
            CelloMode celloMode,
            PadMode padMode,
            BassMode bassMode) {}

    /**
     * Immutable shared context constructed upfront for a single bar from composition,
     * harmony, section arc, and Phase 5.1 melodic/phrase state.
     * Track builders read only this shared state so they remain independent of one another.
     */
    public static final class BarOrchestrationState {
        public final int barIndex;
        public final int barNumber;
        public final int totalBars;
        public final boolean finalBar;
        public final long barStartTick;
        public final long barDurationTick;
        public final double secondsPerTick;
        public final SectionArcInfo section;
        public final SectionRole sectionRole;
        public final double sectionProgress;
        public final ArrangementArchetype archetype;
        public final DiatonicChord chord;
        public final DiatonicChord nextChord;
        public final List<Integer> scalePitchClasses;
        public final MotifCell motifCell;
        public final BarPlan barPlan;
        public final List<NoteEvent> pianoLeadEvents;
        public final int pianoMinPitch;
        public final int pianoMaxPitch;
        public final double pianoMeanPitch;
        public final int pianoSlopeSemitones;
        public final boolean pianoHasRest;
        public final int pianoSoundingCount;
        public final double barDynFactor;
        public final double nextBarDynFactor;
        public final int moodBaseVelocity;
        public final int bpm;
        public final String mood;
        public final TrackActivation activation;
        public final TrackModeSelection modes;
        public final InstrumentRegisterProfile registerProfile;
        public final boolean lowMidCongestionRisk;
        public final DialogueDirective dialogue;
        public final boolean directionActive;
        public final HarmonicStrategy harmonicStrategy;
        public final EndingStyle endingStyle;
        public final int tonicPc;
        public final boolean secondHalfBar;
        public final long cueOrchestrationSeed;
        public final long barOrchestrationSeed;

        private BarOrchestrationState(Builder b) {
            this.barIndex = b.barIndex;
            this.barNumber = b.barIndex + 1;
            this.totalBars = b.totalBars;
            this.finalBar = b.finalBar;
            this.barStartTick = b.barStartTick;
            this.barDurationTick = b.barDurationTick;
            this.secondsPerTick = b.secondsPerTick;
            this.section = copySection(b.section);
            this.sectionRole = b.sectionRole;
            this.sectionProgress = b.sectionProgress;
            this.archetype = b.archetype;
            this.chord = b.chord;
            this.nextChord = b.nextChord;
            this.scalePitchClasses = List.copyOf(b.scalePitchClasses);
            this.motifCell = b.motifCell;
            this.barPlan = b.barPlan;
            this.pianoLeadEvents = List.copyOf(b.pianoLeadEvents);
            this.pianoMinPitch = b.pianoMinPitch;
            this.pianoMaxPitch = b.pianoMaxPitch;
            this.pianoMeanPitch = b.pianoMeanPitch;
            this.pianoSlopeSemitones = b.pianoSlopeSemitones;
            this.pianoHasRest = b.pianoHasRest;
            this.pianoSoundingCount = b.pianoSoundingCount;
            this.barDynFactor = b.barDynFactor;
            this.nextBarDynFactor = b.nextBarDynFactor;
            this.moodBaseVelocity = b.moodBaseVelocity;
            this.bpm = b.bpm;
            this.mood = b.mood;
            this.activation = b.activation;
            this.modes = b.modes;
            this.registerProfile = b.registerProfile;
            this.lowMidCongestionRisk = b.activation.bassActive()
                && b.activation.celloActive()
                && b.activation.padActive()
                && b.sectionRole != SectionRole.CLIMAX;
            this.dialogue = (b.dialogue != null)
                ? b.dialogue
                : new DialogueDirective(DialogueRole.NONE, InstrumentId.PIANO, 0);
            this.directionActive = b.directionActive;
            this.harmonicStrategy = b.harmonicStrategy != null ? b.harmonicStrategy : HarmonicStrategy.AUTO;
            this.endingStyle = b.endingStyle != null ? b.endingStyle : EndingStyle.AUTO;
            this.tonicPc = b.tonicPc;
            this.secondHalfBar = b.directionActive && b.totalBars > 8 && b.barIndex >= (b.totalBars / 2);
            this.cueOrchestrationSeed = b.cueOrchestrationSeed;
            this.barOrchestrationSeed = b.barOrchestrationSeed;
        }

        /**
         * Returns a deterministic per-bar, per-instrument RNG completely decoupled from both
         * the Phase 5.1 melody RNG and any sibling instrument's random calls.
         */
        public Random trackRandom(InstrumentId instrument) {
            long mixed = barOrchestrationSeed ^ (0x9E3779B97F4A7C15L * (instrument.ordinal() + 1L));
            mixed ^= (mixed >>> 30);
            mixed *= 0xBF58476D1CE4E5B9L;
            mixed ^= (mixed >>> 27);
            mixed *= 0x94D049BB133111EBL;
            return new Random(mixed ^ (mixed >>> 31));
        }

        public EffectiveRegisterWindow registerWindowFor(InstrumentId id) {
            return registerProfile.resolveEffectiveWindow(
                id, sectionRole, activation.bassActive(), activation.celloActive()
            );
        }

        private static SectionArcInfo copySection(SectionArcInfo src) {
            SectionArcInfo copy = new SectionArcInfo();
            copy.sectionName = src.sectionName;
            copy.role = src.role;
            copy.startBar = src.startBar;
            copy.endBar = src.endBar;
            copy.targetEnergy = src.targetEnergy;
            copy.dynamicMarking = src.dynamicMarking;
            copy.activeTracks = src.activeTracks != null ? new ArrayList<>(src.activeTracks) : new ArrayList<>();
            return copy;
        }

        private static final class Builder {
            int barIndex;
            int totalBars;
            boolean finalBar;
            long barStartTick;
            long barDurationTick;
            double secondsPerTick;
            SectionArcInfo section;
            SectionRole sectionRole;
            double sectionProgress;
            ArrangementArchetype archetype;
            DiatonicChord chord;
            DiatonicChord nextChord;
            List<Integer> scalePitchClasses;
            MotifCell motifCell;
            BarPlan barPlan;
            List<NoteEvent> pianoLeadEvents;
            int pianoMinPitch;
            int pianoMaxPitch;
            double pianoMeanPitch;
            int pianoSlopeSemitones;
            boolean pianoHasRest;
            int pianoSoundingCount;
            double barDynFactor;
            double nextBarDynFactor;
            int moodBaseVelocity;
            int bpm;
            String mood;
            TrackActivation activation;
            TrackModeSelection modes;
            InstrumentRegisterProfile registerProfile;
            DialogueDirective dialogue;
            boolean directionActive;
            HarmonicStrategy harmonicStrategy;
            EndingStyle endingStyle;
            int tonicPc;
            long cueOrchestrationSeed;
            long barOrchestrationSeed;
        }
    }

    public enum DialogueRole {
        NONE,
        PIANO_CALL,
        CELLO_RESPONSE,
        STRINGS_RESPONSE,
        BREATH_EXCHANGE,
        CONVERGENT_TUTTI
    }

    public record DialogueDirective(DialogueRole role, InstrumentId responder, int responseStartEighth) {}

    public enum PadTextureStyle {
        TACET,
        SUSTAINED_HALO,
        DELAYED_BLOOM,
        UPPER_OPEN_DYAD,
        FULL_RESONANCE
    }

    public enum BassPhraseStyle {
        TACET,
        PEDAL_FOUNDATION,
        HALF_NOTE_GROUND,
        CADENTIAL_APPROACH_WALK,
        DRIVING_QUARTER_PULSE,
        DRIVING_DOTTED_DRIVE,
        RESTRAINED_RESOLUTION_STEP
    }

    public enum PianoAccompanimentStyle {
        BROKEN_CHORD,
        OPEN_FIFTH,
        OCTAVE_FOUNDATION,
        TENTH_SPREAD,
        CHORDAL_PULSE,
        SUSTAINED_FOUNDATION,
        OSTINATO_PULSE,
        TACET_BREATH
    }

    public enum StringsPhraseStyle {
        SUSTAINED_BED,
        DELAYED_SWELL,
        LONG_CHORD_TONE,
        OSTINATO_PULSE,
        PHRASE_RESPONSE,
        SELECTIVE_OCTAVE_DOUBLE
    }

    public enum CelloPhraseStyle {
        SUSTAINED_COUNTER,
        CONTRARY_COUNTERLINE,
        LYRICAL_TENOR_SONG,
        HALF_CADENCE_FILL,
        REST_AND_ENTER,
        CADENTIAL_SETTLE
    }

    public record PianoBarResult(List<TrackNoteInfo> notes, int lastLhAnchor, PianoAccompanimentStyle style) {}

    public record StringsBarResult(List<TrackNoteInfo> notes, int lastPitch, int[] lastSwellVoices) {}

    public record CelloBarResult(List<TrackNoteInfo> notes, int lastPitch) {}

    public record PadBarResult(List<TrackNoteInfo> notes, int[] lastVoices) {}

    public record BassBarResult(List<TrackNoteInfo> notes, int lastPitch) {}

    private OrchestrationIntelligenceEngine() {}

    /**
     * Derives an independent deterministic orchestration seed from the core composition seed
     * and cue metadata without advancing the melody generator's {@link Random} instance.
     */
    public static long deriveOrchestrationSeed(
            long baseSeed, long cueOrdinal, String archetype, int bars, int progressionIndex) {
        long h = baseSeed ^ (0x517CC1B727220A95L * (cueOrdinal + 1L));
        h ^= (long) bars * 0x9E3779B97F4A7C15L;
        h ^= (long) progressionIndex * 0xC2B2AE3D27D4EB4FL;
        if (archetype != null) {
            byte[] utf = archetype.getBytes(StandardCharsets.UTF_8);
            for (byte b : utf) {
                h = (h * 31L) ^ (b & 0xFFL);
            }
        }
        h ^= (h >>> 33);
        h *= 0xFF51AFD7ED558CCDL;
        h ^= (h >>> 33);
        return h;
    }

    /**
     * Selects baseline track modes using only the supplied derived orchestration RNG,
     * never touching the melody RNG stream.
     */
    public static ProfileModeDefaults selectProfileModes(
            ArrangementArchetype chosenArchetype, int bars, Random orchestrationRng) {
        StringsMode sMode = switch (chosenArchetype) {
            case AMBIENT_DRIFT -> StringsMode.SUSTAINED_SWELL;
            case DRIVING_OSTINATO -> StringsMode.UPPER_HARMONY;
            case CALL_AND_RESPONSE -> orchestrationRng.nextBoolean() ? StringsMode.UPPER_HARMONY : StringsMode.OCTAVE_DOUBLE;
            default -> StringsMode.values()[orchestrationRng.nextInt(StringsMode.values().length)];
        };
        int[] entryChoices = bars >= 6 ? new int[]{0, 1, 2} : new int[]{0, 1};
        int entryBar = entryChoices[orchestrationRng.nextInt(entryChoices.length)];

        CelloMode cMode = switch (chosenArchetype) {
            case DRIVING_OSTINATO -> CelloMode.TWO_BEAT_COUNTER;
            case CALL_AND_RESPONSE -> CelloMode.LYRICAL_STEP;
            case AMBIENT_DRIFT -> CelloMode.SUSTAINED_COUNTER;
            default -> CelloMode.values()[orchestrationRng.nextInt(CelloMode.values().length)];
        };

        PadMode pMode = switch (chosenArchetype) {
            case AMBIENT_DRIFT -> PadMode.OPEN_SPREAD;
            case DRIVING_OSTINATO -> PadMode.HALF_BAR_SWELL;
            default -> PadMode.values()[orchestrationRng.nextInt(PadMode.values().length)];
        };

        BassMode bMode = switch (chosenArchetype) {
            case DRIVING_OSTINATO -> orchestrationRng.nextBoolean() ? BassMode.ROOT_FIFTH_PULSE : BassMode.CADENTIAL_WALK;
            case AMBIENT_DRIFT -> BassMode.PEDAL_WHOLE;
            default -> BassMode.values()[orchestrationRng.nextInt(BassMode.values().length)];
        };

        return new ProfileModeDefaults(sMode, entryBar, cMode, pMode, bMode);
    }

    /**
     * Prepares the full immutable list of {@link BarOrchestrationState} objects upfront before
     * any track generator executes.
     */
    public static List<BarOrchestrationState> prepareBarStates(
            Composition c,
            List<DiatonicChord> barChords,
            List<SectionArcInfo> sections,
            int[] pitchClasses,
            EngineConfig config,
            String tonicName,
            int moodBaseVelocity,
            double secondsPerTick) {

        int totalBars = c.bars.size();
        ArrangementArchetype archetype = parseEnumOrDefault(c.archetype, ArrangementArchetype.SYMPHONIC_SWELL);
        StringsMode baseStringsMode = parseEnumOrDefault(c.stringsMode, StringsMode.OCTAVE_DOUBLE);
        CelloMode baseCelloMode = parseEnumOrDefault(c.celloMode, CelloMode.SUSTAINED_COUNTER);
        PadMode basePadMode = parseEnumOrDefault(c.padMode, PadMode.CLOSE_TRIAD);
        BassMode baseBassMode = parseEnumOrDefault(c.bassMode, BassMode.PEDAL_WHOLE);

        InstrumentRegisterProfile registerProfile = InstrumentRegisterProfile.defaults();
        List<Integer> pcList = new ArrayList<>(pitchClasses.length);
        for (int pc : pitchClasses) {
            pcList.add(pc);
        }

        long cueOrchSeed = (c.orchestrationSeed != 0L)
            ? c.orchestrationSeed
            : deriveOrchestrationSeed(
                (c.fingerprint != null ? c.fingerprint.hashCode() : (tonicName + c.progressionIndex).hashCode()),
                0L, archetype.name(), totalBars, c.progressionIndex
            );
        CreativeDirectionProfile dirProfile = CinematicEngineCore.resolveDirectionProfile(config);
        boolean directionActive = dirProfile.active();
        int tonicPc = pitchClasses.length > 0 ? pitchClasses[0] : 0;

        long barDuration = 4L * CinematicEngineCore.PPQ;
        long barStart = 0L;
        List<BarOrchestrationState> states = new ArrayList<>(totalBars);

        for (int b = 0; b < totalBars; b++) {
            boolean isFinalBar = (b == totalBars - 1);
            SectionArcInfo sec = sectionForBar(sections, b + 1);
            SectionRole role = parseEnumOrDefault(sec.role, SectionRole.BUILDUP);
            int span = Math.max(1, sec.endBar - sec.startBar + 1);
            int offset = Math.max(0, (b + 1) - sec.startBar);
            double sectionProgress = span <= 1 ? 0.5 : (double) offset / (span - 1);

            double barDynFactor = computeBarDynamicFactor(b, sec, archetype, directionActive);
            double nextBarDynFactor = (b + 1 < totalBars)
                ? computeBarDynamicFactor(b + 1, sectionForBar(sections, b + 2), archetype, directionActive)
                : Math.max(0.50, barDynFactor - 0.14);

            List<NoteEvent> rawLead = c.bars.get(b);
            List<NoteEvent> leadCopy = new ArrayList<>(rawLead.size());
            int minPitch = Integer.MAX_VALUE;
            int maxPitch = Integer.MIN_VALUE;
            int pitchSum = 0;
            int soundingCount = 0;
            int firstPitch = -1;
            int lastPitch = -1;
            boolean hasRest = false;

            for (NoteEvent ne : rawLead) {
                leadCopy.add(new NoteEvent(ne.pitch, ne.eighths, ne.velocity));
                if (ne.pitch < 0) {
                    hasRest = true;
                } else {
                    if (firstPitch < 0) firstPitch = ne.pitch;
                    lastPitch = ne.pitch;
                    minPitch = Math.min(minPitch, ne.pitch);
                    maxPitch = Math.max(maxPitch, ne.pitch);
                    pitchSum += ne.pitch;
                    soundingCount++;
                }
            }
            if (soundingCount == 0) {
                minPitch = -1;
                maxPitch = -1;
            }

            BarPlan plan = (c.phrasePlan != null && b < c.phrasePlan.size()) ? c.phrasePlan.get(b) : null;
            DialogueDirective dialogue = computeDialogueDirective(
                archetype, role, plan, leadCopy, sectionProgress, b, totalBars, isFinalBar
            );

            boolean stringsActive = shouldStringsPlayInBar(
                config, archetype, role, sec, b, totalBars, isFinalBar, c.stringsEntryBar, dialogue
            );
            boolean celloActive = shouldCelloPlayInBar(
                config, archetype, role, sec, b, totalBars, isFinalBar, dialogue
            );
            boolean padActive = shouldPadPlayInBar(
                config, archetype, role, sec, b, totalBars, isFinalBar, dialogue
            );
            boolean bassActive = shouldBassPlayInBar(
                config, archetype, role, sec, b, totalBars, isFinalBar
            );

            TrackActivation activation = new TrackActivation(true, stringsActive, celloActive, padActive, bassActive);
            TrackModeSelection modes = new TrackModeSelection(
                sectionStringsMode(archetype, role, baseStringsMode),
                sectionCelloMode(archetype, role, baseCelloMode, rawLead.size()),
                sectionPadMode(archetype, role, basePadMode),
                sectionBassMode(archetype, role, baseBassMode)
            );

            BarOrchestrationState.Builder sb = new BarOrchestrationState.Builder();
            sb.barIndex = b;
            sb.totalBars = totalBars;
            sb.finalBar = isFinalBar;
            sb.barStartTick = barStart;
            sb.barDurationTick = barDuration;
            sb.secondsPerTick = secondsPerTick;
            sb.section = sec;
            sb.sectionRole = role;
            sb.sectionProgress = sectionProgress;
            sb.archetype = archetype;
            sb.chord = barChords.get(b);
            sb.nextChord = barChords.get(Math.min(b + 1, totalBars - 1));
            sb.scalePitchClasses = pcList;
            sb.motifCell = c.motifCell;
            sb.barPlan = plan;
            sb.pianoLeadEvents = leadCopy;
            sb.pianoMinPitch = minPitch;
            sb.pianoMaxPitch = maxPitch;
            sb.pianoMeanPitch = soundingCount > 0 ? (double) pitchSum / soundingCount : -1.0;
            sb.pianoSlopeSemitones = (firstPitch >= 0 && lastPitch >= 0) ? (lastPitch - firstPitch) : 0;
            sb.pianoHasRest = hasRest;
            sb.pianoSoundingCount = soundingCount;
            sb.barDynFactor = barDynFactor;
            sb.nextBarDynFactor = nextBarDynFactor;
            sb.moodBaseVelocity = moodBaseVelocity;
            sb.bpm = config.bpm;
            sb.mood = config.mood != null ? config.mood : "EMOTIONAL";
            sb.activation = activation;
            sb.modes = modes;
            sb.registerProfile = registerProfile;
            sb.dialogue = dialogue;
            sb.directionActive = directionActive;
            sb.harmonicStrategy = dirProfile.harmonicStrategy();
            sb.endingStyle = dirProfile.endingStyle();
            sb.tonicPc = tonicPc;
            sb.cueOrchestrationSeed = cueOrchSeed;
            sb.barOrchestrationSeed = deriveOrchestrationSeed(cueOrchSeed, b, archetype.name(), totalBars, c.progressionIndex);
            states.add(new BarOrchestrationState(sb));

            barStart += barDuration;
        }
        return Collections.unmodifiableList(states);
    }

    /**
     * Arranges all 5 instruments cleanly from immutable {@link BarOrchestrationState} objects,
     * preserving existing MIDI, SoundFont, Tone.js, and MusicXML compatibility.
     */
    public static void populateArrangement(
            ArrangementData data,
            Composition c,
            List<DiatonicChord> barChords,
            List<SectionArcInfo> sections,
            int[] pitchClasses,
            EngineConfig config,
            String tonicName,
            int moodBaseVelocity,
            double secondsPerTick) {

        List<BarOrchestrationState> states = prepareBarStates(
            c, barChords, sections, pitchClasses, config, tonicName, moodBaseVelocity, secondsPerTick
        );

        int[] prevPadVoices = null;
        int prevBassPitch = -1;
        int prevCelloPitch = -1;
        int prevStringsPitch = -1;
        int[] prevStringSwellVoices = null;
        int prevPianoLhAnchor = -1;
        int soundingCount = 0;

        for (BarOrchestrationState state : states) {
            SectionArcInfo sec = sectionForBar(sections, state.barNumber);

            recordActiveTrack(sec, "piano");
            if (state.activation.stringsActive()) recordActiveTrack(sec, "strings");
            if (state.activation.celloActive()) recordActiveTrack(sec, "cello");
            if (state.activation.padActive()) recordActiveTrack(sec, "pad");
            if (state.activation.bassActive()) recordActiveTrack(sec, "bass");

            // Track builders consume ONLY BarOrchestrationState (+ own prior-bar carry), independent of one another.
            PianoBarResult pianoRes = buildPianoBarWithCarry(state, prevPianoLhAnchor);
            data.notes.addAll(pianoRes.notes());
            prevPianoLhAnchor = pianoRes.lastLhAnchor();
            for (TrackNoteInfo pn : pianoRes.notes()) {
                if (pn.pitch >= 0) soundingCount++;
            }

            StringsBarResult stringsRes = buildStringsBar(state, prevStringsPitch, prevStringSwellVoices);
            data.notes.addAll(stringsRes.notes());
            prevStringsPitch = stringsRes.lastPitch();
            prevStringSwellVoices = stringsRes.lastSwellVoices();
            soundingCount += stringsRes.notes().size();

            PadBarResult padRes = buildPadBar(state, prevPadVoices);
            data.notes.addAll(padRes.notes());
            prevPadVoices = padRes.lastVoices();
            soundingCount += padRes.notes().size();

            BassBarResult bassRes = buildBassBar(state, prevBassPitch);
            data.notes.addAll(bassRes.notes());
            prevBassPitch = bassRes.lastPitch();
            soundingCount += bassRes.notes().size();

            CelloBarResult celloRes = buildCelloBar(state, prevCelloPitch);
            data.notes.addAll(celloRes.notes());
            prevCelloPitch = celloRes.lastPitch();
            soundingCount += celloRes.notes().size();

            data.expressionEvents.addAll(buildBarExpressionEvents(state));
        }

        data.totalNotes = soundingCount;
        data.totalBeats = c.bars.size() * 4.0;
        long totalTicks = states.isEmpty()
            ? 0L
            : (states.get(states.size() - 1).barStartTick + states.get(states.size() - 1).barDurationTick);
        data.durationSeconds = round4(totalTicks * secondsPerTick);
    }

    // ---------------- INDEPENDENT TRACK BUILDERS ----------------

    private record RhSpan(long startTick, long endTick, int pitch, int velocity) {}

    public static List<TrackNoteInfo> buildPianoBar(BarOrchestrationState state) {
        return buildPianoBarWithCarry(state, -1).notes();
    }

    /**
     * Emits the Phase 5.1 RH lead melody paired with context-sensitive LH harmonic accompaniment
     * on channel 0, preserving exact RH pitches/timings/velocities while enforcing separation and playability.
     */
    public static PianoBarResult buildPianoBarWithCarry(BarOrchestrationState state, int prevLhAnchor) {
        List<TrackNoteInfo> out = new ArrayList<>(state.pianoLeadEvents.size() + 8);
        List<RhSpan> rhSpans = new ArrayList<>(state.pianoLeadEvents.size());
        long t = state.barStartTick;
        int rhVelSum = 0;
        int rhVelCount = 0;

        for (NoteEvent e : state.pianoLeadEvents) {
            long dur = e.eighths * (long) CinematicEngineCore.EIGHTH;
            long pianoDur = e.pitch >= 0 ? Math.max(60L, dur - 18L) : dur;
            out.add(createTrackNote(
                "piano", 0, 0, state.barNumber, e.pitch, e.velocity,
                t, pianoDur, e.eighths, state.secondsPerTick
            ));
            if (e.pitch >= 0) {
                rhSpans.add(new RhSpan(t, t + dur, e.pitch, e.velocity));
                rhVelSum += e.velocity;
                rhVelCount++;
            }
            t += dur;
        }

        int avgRhVel = rhVelCount > 0
            ? (int) Math.round((double) rhVelSum / rhVelCount)
            : clamp((int) Math.round(state.moodBaseVelocity * state.barDynFactor), 42, 96);

        Random pianoRng = state.trackRandom(InstrumentId.PIANO);
        PianoAccompanimentStyle style = selectPianoAccompanimentStyle(state, pianoRng);
        List<TrackNoteInfo> lhNotes = new ArrayList<>();
        int nextAnchor = emitPianoLeftHand(state, style, rhSpans, avgRhVel, prevLhAnchor, pianoRng, lhNotes);

        out.addAll(lhNotes);
        out.sort(Comparator.<TrackNoteInfo>comparingLong(n -> n.startTick).thenComparingInt(n -> n.pitch));
        return new PianoBarResult(Collections.unmodifiableList(out), nextAnchor, style);
    }

    public static PianoAccompanimentStyle selectPianoAccompanimentStyle(
            BarOrchestrationState state, Random pianoRng) {
        if (state.finalBar) {
            return PianoAccompanimentStyle.SUSTAINED_FOUNDATION;
        }

        SentenceFunction fn = state.barPlan != null ? state.barPlan.sentenceFunction() : null;
        boolean halfCadenceBreath = (fn == SentenceFunction.HALF_CADENCE) || state.pianoHasRest;
        boolean slowTempo = state.bpm <= 76;
        boolean fastTempo = state.bpm >= 112;
        String mood = state.mood != null ? state.mood : "EMOTIONAL";
        boolean warmLyricMood = "EMOTIONAL".equals(mood) || "SAD".equals(mood) || "ROMANTIC".equals(mood);
        boolean darkMood = "DARK".equals(mood);

        if (halfCadenceBreath && state.archetype != ArrangementArchetype.DRIVING_OSTINATO) {
            if (state.archetype == ArrangementArchetype.CALL_AND_RESPONSE
                    && (state.dialogue.role() == DialogueRole.CELLO_RESPONSE
                        || state.dialogue.role() == DialogueRole.STRINGS_RESPONSE
                        || state.dialogue.role() == DialogueRole.BREATH_EXCHANGE)) {
                return PianoAccompanimentStyle.TACET_BREATH;
            }
            return (state.archetype == ArrangementArchetype.INTIMATE_SOLO_BUILD && warmLyricMood)
                ? PianoAccompanimentStyle.SUSTAINED_FOUNDATION
                : PianoAccompanimentStyle.OPEN_FIFTH;
        }

        return switch (state.archetype) {
            case INTIMATE_SOLO_BUILD -> switch (state.sectionRole) {
                case INTRO -> (state.barIndex == 0 || slowTempo)
                    ? (pianoRng.nextBoolean() ? PianoAccompanimentStyle.SUSTAINED_FOUNDATION : PianoAccompanimentStyle.OPEN_FIFTH)
                    : (warmLyricMood && state.pianoMinPitch >= 62
                        ? PianoAccompanimentStyle.TENTH_SPREAD
                        : PianoAccompanimentStyle.BROKEN_CHORD);
                case BUILDUP -> state.secondHalfBar
                    ? (fastTempo ? PianoAccompanimentStyle.CHORDAL_PULSE : PianoAccompanimentStyle.BROKEN_CHORD)
                    : ((!fastTempo && warmLyricMood && state.pianoMinPitch >= 62 && pianoRng.nextDouble() < 0.40)
                        ? PianoAccompanimentStyle.TENTH_SPREAD
                        : PianoAccompanimentStyle.BROKEN_CHORD);
                case CLIMAX -> state.activation.bassActive()
                    ? PianoAccompanimentStyle.CHORDAL_PULSE
                    : PianoAccompanimentStyle.BROKEN_CHORD;
                case RESOLUTION -> state.sectionProgress >= 0.5
                    ? PianoAccompanimentStyle.SUSTAINED_FOUNDATION
                    : PianoAccompanimentStyle.OPEN_FIFTH;
            };
            case SYMPHONIC_SWELL -> switch (state.sectionRole) {
                case INTRO -> darkMood ? PianoAccompanimentStyle.OPEN_FIFTH : PianoAccompanimentStyle.SUSTAINED_FOUNDATION;
                case BUILDUP -> (state.secondHalfBar || state.sectionProgress >= 0.5)
                    ? PianoAccompanimentStyle.CHORDAL_PULSE
                    : PianoAccompanimentStyle.BROKEN_CHORD;
                case CLIMAX -> (darkMood || "EPIC".equals(mood) || pianoRng.nextBoolean())
                    ? PianoAccompanimentStyle.OCTAVE_FOUNDATION
                    : PianoAccompanimentStyle.CHORDAL_PULSE;
                case RESOLUTION -> PianoAccompanimentStyle.SUSTAINED_FOUNDATION;
            };
            case DRIVING_OSTINATO -> switch (state.sectionRole) {
                case RESOLUTION -> state.sectionProgress >= 0.5
                    ? PianoAccompanimentStyle.SUSTAINED_FOUNDATION
                    : PianoAccompanimentStyle.OPEN_FIFTH;
                default -> PianoAccompanimentStyle.OSTINATO_PULSE;
            };
            case AMBIENT_DRIFT -> switch (state.sectionRole) {
                case BUILDUP -> state.secondHalfBar
                    ? (state.pianoMinPitch >= 62 ? PianoAccompanimentStyle.TENTH_SPREAD : PianoAccompanimentStyle.BROKEN_CHORD)
                    : ((state.barIndex % 2 == 0) ? PianoAccompanimentStyle.SUSTAINED_FOUNDATION : PianoAccompanimentStyle.OPEN_FIFTH);
                case CLIMAX -> (state.pianoMinPitch >= 64 && pianoRng.nextBoolean())
                    ? PianoAccompanimentStyle.TENTH_SPREAD
                    : PianoAccompanimentStyle.OPEN_FIFTH;
                default -> (state.barIndex % 2 == 0)
                    ? PianoAccompanimentStyle.SUSTAINED_FOUNDATION
                    : PianoAccompanimentStyle.OPEN_FIFTH;
            };
            case CALL_AND_RESPONSE -> {
                if (state.sectionRole == SectionRole.CLIMAX && state.dialogue.role() == DialogueRole.CONVERGENT_TUTTI) {
                    yield pianoRng.nextBoolean()
                        ? PianoAccompanimentStyle.OCTAVE_FOUNDATION
                        : PianoAccompanimentStyle.CHORDAL_PULSE;
                }
                if (state.dialogue.role() == DialogueRole.CELLO_RESPONSE
                        || state.dialogue.role() == DialogueRole.STRINGS_RESPONSE
                        || (state.dialogue.role() == DialogueRole.BREATH_EXCHANGE && state.sectionRole != SectionRole.CLIMAX)) {
                    yield PianoAccompanimentStyle.TACET_BREATH;
                }
                if (state.sectionRole == SectionRole.CLIMAX) {
                    yield PianoAccompanimentStyle.CHORDAL_PULSE;
                }
                yield (state.sectionRole == SectionRole.BUILDUP)
                    ? PianoAccompanimentStyle.BROKEN_CHORD
                    : PianoAccompanimentStyle.OPEN_FIFTH;
            }
        };
    }

    private static int emitPianoLeftHand(
            BarOrchestrationState state,
            PianoAccompanimentStyle style,
            List<RhSpan> rhSpans,
            int avgRhVel,
            int prevLhAnchor,
            Random rng,
            List<TrackNoteInfo> out) {

        if (style == PianoAccompanimentStyle.TACET_BREATH) {
            return prevLhAnchor;
        }

        int[] chord = state.chord.toTriadArray();
        // Yield sub-43 range when Contrabass is sounding below; otherwise allow lower solo piano warmth.
        int rootMin = state.activation.bassActive() ? 43 : 36;
        int rootMax = state.activation.bassActive() ? 55 : 50;
        int targetPref = (prevLhAnchor > 0) ? prevLhAnchor : (state.activation.bassActive() ? 48 : 45);
        int root = fitOctaveInRange(chord[0], rootMin, rootMax, targetPref);

        // Enforce >= 5 semitones separation from RH melody where practical
        int maxRhAllowedBar = (state.pianoMinPitch > 0) ? Math.min(62, state.pianoMinPitch - 5) : 57;
        if (root > maxRhAllowedBar) {
            root = fitOctaveInRange(chord[0], 36, Math.max(36, maxRhAllowedBar), maxRhAllowedBar - 4);
        }
        if (state.pianoMinPitch > 0 && root > state.pianoMinPitch - 5) {
            // If RH itself descended to extreme bottom (<41), step clean octave or skip collision
            if (state.pianoMinPitch - 12 >= 36) {
                root = state.pianoMinPitch - 12;
            } else {
                return prevLhAnchor;
            }
        }

        int fifth = fitUpperChordTone(chord[2], chord[1], root + 5, Math.min(62, root + 8), root + 7);
        int thirdUpper = fitUpperChordTone(chord[1], chord[2], root + 12, Math.min(64, root + 17), root + 15);
        int upperOctave = (root + 12 <= 62) ? (root + 12) : root;

        int lhBaseVel = clamp((int) Math.round((avgRhVel - 20) * Math.max(0.75, state.barDynFactor * 0.92)), 28, 86);
        long barStart = state.barStartTick;
        long barDur = state.barDurationTick;
        long eighth = CinematicEngineCore.EIGHTH;
        long quarter = CinematicEngineCore.PPQ;

        switch (style) {
            case SUSTAINED_FOUNDATION -> {
                long holdTicks = state.finalBar ? (barDur - 35L) : (barDur - 45L);
                int rootVel = clamp(lhBaseVel, 28, 82);
                addGuardedLhNote(out, state, rhSpans, root, rootVel, barStart, holdTicks, 8);
                if (!state.finalBar && fifth > root && fitsAboveLowMud(root, fifth)) {
                    addGuardedLhNote(out, state, rhSpans, fifth, clamp(rootVel - 5, 26, 76), barStart, holdTicks, 8);
                }
            }
            case OPEN_FIFTH -> {
                long holdTicks = barDur - 40L;
                int v1 = clamp(lhBaseVel, 30, 82);
                addGuardedLhNote(out, state, rhSpans, root, v1, barStart, holdTicks, 8);
                if (fifth != root && Math.abs(fifth - root) >= 6) {
                    addGuardedLhNote(out, state, rhSpans, fifth, clamp(v1 - 4, 28, 78), barStart, holdTicks, 8);
                }
            }
            case OCTAVE_FOUNDATION -> {
                long halfDur = barDur / 2L;
                int vBeat1 = clamp(lhBaseVel + 4, 34, 88);
                int vBeat3 = clamp(lhBaseVel - 2, 30, 82);
                addGuardedLhNote(out, state, rhSpans, root, vBeat1, barStart, halfDur - 30L, 4);
                if (upperOctave != root) {
                    addGuardedLhNote(out, state, rhSpans, upperOctave, clamp(vBeat1 - 5, 30, 82), barStart, halfDur - 30L, 4);
                }
                addGuardedLhNote(out, state, rhSpans, root, vBeat3, barStart + halfDur, halfDur - 35L, 4);
                if (fifth != root && Math.abs(fifth - root) >= 6) {
                    addGuardedLhNote(out, state, rhSpans, fifth, clamp(vBeat3 - 4, 28, 78), barStart + halfDur, halfDur - 35L, 4);
                }
            }
            case TENTH_SPREAD -> {
                long q = quarter;
                long h = 2L * quarter;
                int v1 = clamp(lhBaseVel, 30, 80);
                if (state.bpm <= 74 || state.archetype == ArrangementArchetype.AMBIENT_DRIFT) {
                    addGuardedLhNote(out, state, rhSpans, root, v1, barStart, h - 25L, 4);
                    addGuardedLhNote(out, state, rhSpans, thirdUpper, clamp(v1 - 4, 28, 76), barStart + h, h - 30L, 4);
                } else {
                    addGuardedLhNote(out, state, rhSpans, root, v1, barStart, barDur - 40L, 8);
                    addGuardedLhNote(out, state, rhSpans, fifth, clamp(v1 - 5, 28, 74), barStart + q, quarter * 3L - 35L, 6);
                    addGuardedLhNote(out, state, rhSpans, thirdUpper, clamp(v1 - 3, 28, 76), barStart + h, h - 35L, 4);
                }
            }
            case BROKEN_CHORD -> {
                boolean gentleTwoBeat = state.bpm <= 72 || state.sectionRole == SectionRole.RESOLUTION;
                if (gentleTwoBeat) {
                    addGuardedLhNote(out, state, rhSpans, root, lhBaseVel, barStart, 2L * quarter - 25L, 4);
                    addGuardedLhNote(out, state, rhSpans, fifth, clamp(lhBaseVel - 4, 28, 78), barStart + quarter, quarter - 20L, 2);
                    addGuardedLhNote(out, state, rhSpans, thirdUpper, clamp(lhBaseVel - 5, 28, 76), barStart + 2L * quarter, 2L * quarter - 30L, 4);
                } else {
                    int[] seq = new int[]{root, fifth, thirdUpper, fifth};
                    for (int beat = 0; beat < 4; beat++) {
                        long st = barStart + beat * quarter;
                        int v = clamp(lhBaseVel + (beat == 0 ? 3 : (beat == 2 ? 0 : -4)), 28, 82);
                        addGuardedLhNote(out, state, rhSpans, seq[beat], v, st, quarter - 24L, 2);
                    }
                }
            }
            case CHORDAL_PULSE -> {
                long halfDur = barDur / 2L;
                int v1 = clamp(lhBaseVel + 2, 32, 84);
                int v3 = clamp(lhBaseVel - 3, 30, 80);
                // Build non-muddy 2..3 note chord (>=48 avoids tight low thirds)
                List<Integer> voiced = buildSafeLhChord(chord, root, fifth, upperOctave, maxRhAllowedBar);
                for (int h = 0; h < 2; h++) {
                    long st = barStart + h * halfDur;
                    int vel = (h == 0) ? v1 : v3;
                    for (int idx = 0; idx < voiced.size(); idx++) {
                        addGuardedLhNote(out, state, rhSpans, voiced.get(idx),
                            clamp(vel - idx * 3, 26, 84), st, halfDur - 30L, 4);
                    }
                }
            }
            case OSTINATO_PULSE -> {
                boolean crispQuarters = state.bpm >= 112 || state.sectionRole == SectionRole.INTRO;
                int[] durationsEighths = crispQuarters
                    ? new int[]{2, 2, 2, 2}
                    : (rng.nextBoolean() ? new int[]{2, 1, 1, 2, 2} : new int[]{3, 1, 2, 2});
                int altTop = (upperOctave != root && upperOctave <= maxRhAllowedBar) ? upperOctave : fifth;
                int[] pitches = {root, fifth, altTop, fifth, root};
                long curTick = barStart;
                for (int i = 0; i < durationsEighths.length; i++) {
                    int eLen = durationsEighths[i];
                    long tickLen = eLen * eighth;
                    long articDur = Math.max(55L, (long) Math.round(tickLen * 0.80));
                    int pitch = pitches[i % pitches.length];
                    int v = clamp(lhBaseVel + (i == 0 ? 5 : -2), 32, 88);
                    addGuardedLhNote(out, state, rhSpans, pitch, v, curTick, articDur, eLen);
                    curTick += tickLen;
                }
            }
            case TACET_BREATH -> {
                // Intentionally silent
            }
        }
        return root;
    }

    private static List<Integer> buildSafeLhChord(
            int[] chord, int root, int fifth, int upperOctave, int maxAllowed) {
        List<Integer> res = new ArrayList<>(3);
        res.add(root);
        if (fifth != root && Math.abs(fifth - root) >= 5 && fifth <= maxAllowed) {
            res.add(fifth);
        }
        if (maxAllowed >= 48) {
            int lowThirdBound = Math.min(maxAllowed, Math.max(48, root + 7));
            int thirdCandidate = fitOctaveInRange(chord[1], lowThirdBound, maxAllowed, root + 15);
            if (thirdCandidate != root && thirdCandidate != fifth && thirdCandidate <= maxAllowed
                    && thirdCandidate >= 48 && Math.abs(thirdCandidate - root) >= 5) {
                res.add(thirdCandidate);
            } else if (upperOctave != root && upperOctave != fifth && upperOctave <= maxAllowed) {
                res.add(upperOctave);
            }
        } else if (upperOctave != root && upperOctave != fifth && upperOctave <= maxAllowed) {
            res.add(upperOctave);
        }
        return res;
    }

    private static void addGuardedLhNote(
            List<TrackNoteInfo> out,
            BarOrchestrationState state,
            List<RhSpan> rhSpans,
            int candidatePitch,
            int velocity,
            long startTick,
            long durationTick,
            int eighths) {
        int activeRhMin = lowestActiveRhPitch(rhSpans, startTick, startTick + durationTick, state.pianoMinPitch);
        int pitch = candidatePitch;
        if (activeRhMin > 0 && pitch > activeRhMin - 5) {
            int dropped = pitch - 12;
            if (dropped >= 36 && dropped <= activeRhMin - 5) {
                pitch = dropped;
            } else if (activeRhMin - 12 >= 36 && (state.sectionRole == SectionRole.CLIMAX || pitch == activeRhMin)) {
                pitch = activeRhMin - 12;
            } else {
                return;
            }
        }
        if (pitch < 36 || pitch > 64) {
            return;
        }
        out.add(createTrackNote(
            "piano", 0, 0, state.barNumber, pitch, velocity,
            startTick, durationTick, eighths, state.secondsPerTick
        ));
    }

    private static int lowestActiveRhPitch(List<RhSpan> rhSpans, long startTick, long endTick, int fallbackBarMin) {
        int min = Integer.MAX_VALUE;
        for (RhSpan span : rhSpans) {
            if (span.endTick() > startTick && span.startTick() < endTick) {
                min = Math.min(min, span.pitch());
            }
        }
        return min != Integer.MAX_VALUE ? min : fallbackBarMin;
    }

    private static int fitUpperChordTone(int primaryPc, int fallbackPc, int minMidi, int maxMidi, int pref) {
        if (minMidi > maxMidi) {
            return fitOctaveInRange(primaryPc, 36, Math.max(36, maxMidi), pref);
        }
        int p1 = fitOctaveInRange(primaryPc, minMidi, maxMidi, pref);
        if (p1 >= minMidi && p1 <= maxMidi) return p1;
        return fitOctaveInRange(fallbackPc, minMidi, maxMidi, pref);
    }

    private static boolean fitsAboveLowMud(int lowPitch, int upperPitch) {
        return !(lowPitch < 48 && Math.abs(upperPitch - lowPitch) < 5);
    }

    public static StringsBarResult buildStringsBar(
            BarOrchestrationState state, int prevStringsPitch, int[] prevStringSwellVoices) {
        if (!state.activation.stringsActive()) {
            return new StringsBarResult(List.of(), prevStringsPitch, prevStringSwellVoices);
        }

        int[] chord = state.chord.toTriadArray();
        EffectiveRegisterWindow win = state.registerWindowFor(InstrumentId.STRINGS);
        Random strRng = state.trackRandom(InstrumentId.STRINGS);
        StringsPhraseStyle style = selectStringsPhraseStyle(state, strRng);

        if (style == StringsPhraseStyle.SUSTAINED_BED) {
            int maxCeiling = (state.pianoMaxPitch >= 74 && state.sectionRole != SectionRole.CLIMAX)
                ? 79
                : win.maxMidi();
            EffectiveRegisterWindow bedWin = new EffectiveRegisterWindow(win.minMidi(), maxCeiling, win.climaxExtensionAllowed());
            int[] swell = voiceLeadStringSwell(chord, prevStringSwellVoices, state.finalBar, bedWin);
            int vel = clamp((int) Math.round((state.moodBaseVelocity - 18) * state.barDynFactor), 34, 92);
            List<TrackNoteInfo> notes = new ArrayList<>(3);
            notes.add(createTrackNote("strings", 1, 48, state.barNumber, swell[0], vel,
                state.barStartTick, state.barDurationTick - 35L, 8, state.secondsPerTick));
            notes.add(createTrackNote("strings", 1, 48, state.barNumber, swell[1], clamp(vel - 4, 30, 88),
                state.barStartTick, state.barDurationTick - 35L, 8, state.secondsPerTick));
            if (state.directionActive && state.chord.extensionPc >= 0 && !state.finalBar
                    && (state.sectionRole == SectionRole.BUILDUP || state.sectionRole == SectionRole.CLIMAX || state.secondHalfBar)) {
                int extStr = fitOctaveInRange(state.chord.extensionPc, 64, maxCeiling, swell[1] - 2);
                if (extStr >= 64 && extStr != swell[0] && extStr != swell[1]) {
                    notes.add(createTrackNote("strings", 1, 48, state.barNumber, extStr, clamp(vel - 6, 28, 84),
                        state.barStartTick, state.barDurationTick - 35L, 8, state.secondsPerTick));
                }
            }
            return new StringsBarResult(notes, prevStringsPitch, swell);
        }

        if (style == StringsPhraseStyle.DELAYED_SWELL) {
            int delayEighths = (state.barIndex % 2 == 0) ? 3 : 2;
            int holdEighths = 8 - delayEighths;
            long startTick = state.barStartTick + delayEighths * (long) CinematicEngineCore.EIGHTH;
            long durTick = holdEighths * (long) CinematicEngineCore.EIGHTH - 30L;
            EffectiveRegisterWindow swellWin = new EffectiveRegisterWindow(
                win.minMidi(), state.pianoMaxPitch >= 76 ? 81 : win.maxMidi(), win.climaxExtensionAllowed());
            int[] swell = voiceLeadStringSwell(chord, prevStringSwellVoices, state.finalBar, swellWin);
            int vel = clamp((int) Math.round((state.moodBaseVelocity - 16) * state.barDynFactor), 34, 90);
            List<TrackNoteInfo> notes = List.of(
                createTrackNote("strings", 1, 48, state.barNumber, swell[0], clamp(vel - 3, 30, 86),
                    startTick, durTick, holdEighths, state.secondsPerTick),
                createTrackNote("strings", 1, 48, state.barNumber, swell[1], vel,
                    startTick, durTick, holdEighths, state.secondsPerTick)
            );
            return new StringsBarResult(notes, prevStringsPitch, swell);
        }

        if (style == StringsPhraseStyle.LONG_CHORD_TONE) {
            int startAnchor = prevStringsPitch > 0 ? prevStringsPitch : 72;
            int dir = (state.pianoSlopeSemitones != 0) ? -Integer.signum(state.pianoSlopeSemitones) : 1;
            int v1 = nearestChordToneVoice(chord, new int[]{1, 2, 0}, Math.max(62, win.minMidi()), 84, startAnchor, false);
            int vel = clamp((int) Math.round((state.moodBaseVelocity - 20) * state.barDynFactor), 32, 86);
            if (state.sectionRole == SectionRole.BUILDUP && state.sectionProgress >= 0.4) {
                long halfDur = state.barDurationTick / 2L;
                int v2 = chooseChordStepInDirection(state.scalePitchClasses, chord, v1, dir, 62, 84);
                return new StringsBarResult(List.of(
                    createTrackNote("strings", 1, 48, state.barNumber, v1, vel,
                        state.barStartTick, halfDur - 25L, 4, state.secondsPerTick),
                    createTrackNote("strings", 1, 48, state.barNumber, v2, clamp(vel + 3, 32, 88),
                        state.barStartTick + halfDur, halfDur - 30L, 4, state.secondsPerTick)
                ), v2, prevStringSwellVoices);
            }
            return new StringsBarResult(List.of(
                createTrackNote("strings", 1, 48, state.barNumber, v1, vel,
                    state.barStartTick, state.barDurationTick - 35L, 8, state.secondsPerTick)
            ), v1, prevStringSwellVoices);
        }

        if (style == StringsPhraseStyle.OSTINATO_PULSE) {
            // Bow-friendly offbeat / syncopated pulses leaving Beat 1 open for Piano & Bass impact
            int[] pulseEighths = (state.bpm >= 116 || state.barIndex % 2 == 1)
                ? new int[]{-2, 4, 2}
                : new int[]{-2, 2, -2, 2};
            EffectiveRegisterWindow pulseWin = new EffectiveRegisterWindow(62, 84, true);
            int[] dyad = voiceLeadStringSwell(chord, prevStringSwellVoices, false, pulseWin);
            int baseVel = clamp((int) Math.round((state.moodBaseVelocity - 20) * state.barDynFactor), 34, 90);
            List<TrackNoteInfo> notes = new ArrayList<>(4);
            long t = state.barStartTick;
            for (int idx = 0; idx < pulseEighths.length; idx++) {
                int len = pulseEighths[idx];
                long tickDur = Math.abs(len) * (long) CinematicEngineCore.EIGHTH;
                if (len > 0) {
                    long bowDur = Math.max(120L, (long) Math.round(tickDur * 0.86));
                    int v = clamp(baseVel + (idx <= 1 ? 3 : -1), 34, 92);
                    notes.add(createTrackNote("strings", 1, 48, state.barNumber, dyad[0], v, t, bowDur, len, state.secondsPerTick));
                    if (len >= 4 || idx == 1) {
                        notes.add(createTrackNote("strings", 1, 48, state.barNumber, dyad[1], clamp(v - 4, 30, 88), t, bowDur, len, state.secondsPerTick));
                    }
                }
                t += tickDur;
            }
            return new StringsBarResult(notes, prevStringsPitch, dyad);
        }

        if (style == StringsPhraseStyle.PHRASE_RESPONSE) {
            // Enters after Beat 1 or at Piano's breath rest with a motif-linked upper-harmony answer
            int[] pattern;
            if (state.dialogue.role() == DialogueRole.BREATH_EXCHANGE
                    && state.dialogue.responseStartEighth() >= 2
                    && state.dialogue.responseStartEighth() <= 6) {
                int restLen = state.dialogue.responseStartEighth();
                int rem = 8 - restLen;
                pattern = (rem >= 4) ? new int[]{-restLen, 2, rem - 2} : new int[]{-restLen, rem};
            } else {
                pattern = (state.barIndex % 4 == 3
                        || (state.barPlan != null && (state.barPlan.sentenceFunction() == SentenceFunction.HALF_CADENCE
                            || state.barPlan.sentenceFunction() == SentenceFunction.FINAL_CADENCE)))
                    ? new int[]{-2, 2, 4}
                    : new int[]{-2, 2, 2, 2};
            }
            int minStr = Math.max(62, win.minMidi());
            int maxStr = Math.min(86, Math.max(minStr + 12, win.maxMidi()));
            int anchor = prevStringsPitch > 0 ? prevStringsPitch : Math.min(82, Math.max(66, state.pianoMaxPitch + 4));
            int cur = nearestChordToneVoice(chord, new int[]{1, 2, 0}, minStr, maxStr, anchor, true);
            int invertDir = (state.pianoSlopeSemitones > 0) ? -1 : 1;
            int[] motifOffsets = (state.motifCell != null && state.motifCell.scaleStepOffsets != null)
                ? state.motifCell.scaleStepOffsets
                : new int[]{0, 1, 2};
            int vel = clamp((int) Math.round((state.moodBaseVelocity - 18) * state.barDynFactor), 36, 92);
            List<TrackNoteInfo> notes = new ArrayList<>(4);
            long t = state.barStartTick;
            int stepIdx = 0;
            for (int pIdx = 0; pIdx < pattern.length; pIdx++) {
                int eLen = pattern[pIdx];
                long tickDur = Math.abs(eLen) * (long) CinematicEngineCore.EIGHTH;
                if (eLen > 0) {
                    boolean isFinalHold = (pIdx == pattern.length - 1);
                    if (stepIdx > 0) {
                        if (isFinalHold) {
                            cur = nearestChordToneVoice(chord, new int[]{1, 2, 0}, minStr, maxStr, cur, false);
                        } else {
                            int rawOffset = motifOffsets[Math.min(stepIdx, motifOffsets.length - 1)]
                                - motifOffsets[Math.min(stepIdx - 1, motifOffsets.length - 1)];
                            int delta = (rawOffset == 0 ? 1 : clamp(rawOffset, -2, 2)) * invertDir;
                            cur = chooseDiatonicStepsFrom(state.scalePitchClasses, cur, delta, minStr, maxStr);
                        }
                    }
                    notes.add(createTrackNote("strings", 1, 48, state.barNumber, cur, vel,
                        t, Math.max(120L, tickDur - 25L), eLen, state.secondsPerTick));
                    vel = clamp(vel + 2, 34, 94);
                    stepIdx++;
                }
                t += tickDur;
            }
            return new StringsBarResult(notes, cur, prevStringSwellVoices);
        }

        // SELECTIVE_OCTAVE_DOUBLE: reserved for deliberate Climax peak emphasis without bowing rapid 1-eighth spam
        List<TrackNoteInfo> notes = new ArrayList<>(state.pianoLeadEvents.size());
        int currentPrev = prevStringsPitch;
        long t = state.barStartTick;
        List<NoteEvent> lead = state.pianoLeadEvents;
        for (int i = 0; i < lead.size(); i++) {
            NoteEvent e = lead.get(i);
            long dur = e.eighths * (long) CinematicEngineCore.EIGHTH;
            int consumedEighths = e.eighths;
            if (e.pitch >= 0) {
                if (e.eighths == 1) {
                    boolean nextIsSoundingEighth = (i + 1 < lead.size())
                        && lead.get(i + 1).pitch >= 0 && lead.get(i + 1).eighths == 1;
                    boolean nextIsRest = (i + 1 < lead.size()) && lead.get(i + 1).pitch < 0 && lead.get(i + 1).eighths >= 1;
                    if (nextIsSoundingEighth) {
                        // Coalesce adjacent 1-eighth notes into a bowable quarter span without overlap
                        consumedEighths = 2;
                        dur = 2L * CinematicEngineCore.EIGHTH;
                        i++;
                    } else if (nextIsRest) {
                        // Extend cleanly by 1 eighth into following breathing rest; do not advance i so timeline t stays exact
                        consumedEighths = 2;
                        long extDurTick = 2L * CinematicEngineCore.EIGHTH - 25L;
                        int prefOct = (state.sectionRole == SectionRole.CLIMAX) ? e.pitch + 12 : e.pitch;
                        int stringPitch = (state.modes.stringsMode() == StringsMode.UPPER_HARMONY)
                            ? voiceLeadUpperString(e.pitch, chord, currentPrev, win)
                            : fitOctaveInRange(e.pitch, win.minMidi(), win.maxMidi(), prefOct);
                        currentPrev = stringPitch;
                        int rawStrVel = (int) Math.round((e.velocity - 22) * Math.max(0.78, state.barDynFactor));
                        int stringVel = clamp(rawStrVel, 36, 96);
                        notes.add(createTrackNote(
                            "strings", 1, 48, state.barNumber, stringPitch, stringVel,
                            t, Math.max(120L, extDurTick), consumedEighths, state.secondsPerTick
                        ));
                        t += dur;
                        continue;
                    } else {
                        // Isolated 1-eighth followed immediately by another note or bar boundary: omit short doubling to avoid overlap
                        t += dur;
                        continue;
                    }
                }
                int prefOct = (state.sectionRole == SectionRole.CLIMAX) ? e.pitch + 12 : e.pitch;
                int stringPitch = (state.modes.stringsMode() == StringsMode.UPPER_HARMONY)
                    ? voiceLeadUpperString(e.pitch, chord, currentPrev, win)
                    : fitOctaveInRange(e.pitch, win.minMidi(), win.maxMidi(), prefOct);
                currentPrev = stringPitch;
                int rawStrVel = (int) Math.round((e.velocity - 22) * Math.max(0.78, state.barDynFactor));
                int stringVel = clamp(rawStrVel, 36, 96);
                notes.add(createTrackNote(
                    "strings", 1, 48, state.barNumber, stringPitch, stringVel,
                    t, Math.max(120L, dur - 25L), consumedEighths, state.secondsPerTick
                ));
            }
            t += dur;
        }
        return new StringsBarResult(notes, currentPrev, prevStringSwellVoices);
    }

    public static StringsPhraseStyle selectStringsPhraseStyle(BarOrchestrationState state, Random strRng) {
        if (state.finalBar || state.modes.stringsMode() == StringsMode.SUSTAINED_SWELL) {
            return StringsPhraseStyle.SUSTAINED_BED;
        }
        if (state.sectionRole == SectionRole.INTRO || state.sectionRole == SectionRole.RESOLUTION) {
            if (state.archetype == ArrangementArchetype.CALL_AND_RESPONSE
                    && (state.dialogue.role() == DialogueRole.STRINGS_RESPONSE
                        || (state.dialogue.role() == DialogueRole.BREATH_EXCHANGE && state.dialogue.responder() == InstrumentId.STRINGS))) {
                return StringsPhraseStyle.PHRASE_RESPONSE;
            }
            return StringsPhraseStyle.SUSTAINED_BED;
        }
        return switch (state.archetype) {
            case INTIMATE_SOLO_BUILD -> (state.sectionRole == SectionRole.BUILDUP)
                ? ((state.secondHalfBar || state.sectionProgress >= 0.65)
                    ? StringsPhraseStyle.LONG_CHORD_TONE
                    : StringsPhraseStyle.DELAYED_SWELL)
                : StringsPhraseStyle.SUSTAINED_BED;
            case AMBIENT_DRIFT -> (state.secondHalfBar && state.sectionRole == SectionRole.BUILDUP)
                ? StringsPhraseStyle.LONG_CHORD_TONE
                : StringsPhraseStyle.SUSTAINED_BED;
            case DRIVING_OSTINATO -> (state.sectionRole == SectionRole.BUILDUP && state.sectionProgress < 0.35)
                ? StringsPhraseStyle.DELAYED_SWELL
                : StringsPhraseStyle.OSTINATO_PULSE;
            case CALL_AND_RESPONSE -> {
                if (state.sectionRole == SectionRole.CLIMAX && state.dialogue.role() == DialogueRole.CONVERGENT_TUTTI) {
                    yield StringsPhraseStyle.SUSTAINED_BED;
                }
                if (state.dialogue.role() == DialogueRole.PIANO_CALL && state.sectionRole == SectionRole.CLIMAX) {
                    yield StringsPhraseStyle.DELAYED_SWELL;
                }
                yield StringsPhraseStyle.PHRASE_RESPONSE;
            }
            case SYMPHONIC_SWELL -> {
                if (state.sectionRole == SectionRole.CLIMAX) {
                    yield (state.modes.stringsMode() == StringsMode.OCTAVE_DOUBLE || state.barIndex % 2 == 0)
                        ? StringsPhraseStyle.SELECTIVE_OCTAVE_DOUBLE
                        : StringsPhraseStyle.SUSTAINED_BED;
                }
                yield (state.sectionProgress < 0.45)
                    ? StringsPhraseStyle.DELAYED_SWELL
                    : (strRng.nextBoolean() ? StringsPhraseStyle.LONG_CHORD_TONE : StringsPhraseStyle.SUSTAINED_BED);
            }
        };
    }

    public static PadTextureStyle selectPadTextureStyle(BarOrchestrationState state, Random padRng) {
        if (!state.activation.padActive()) {
            return PadTextureStyle.TACET;
        }
        // Preserve 3-voice beat-1 pad continuity for short <= 8-bar cues while upgrading dynamics and register separation
        if (state.totalBars <= 8) {
            if (state.sectionRole == SectionRole.CLIMAX
                    && (state.archetype == ArrangementArchetype.SYMPHONIC_SWELL
                        || state.archetype == ArrangementArchetype.DRIVING_OSTINATO
                        || state.modes.padMode() == PadMode.HALF_BAR_SWELL)) {
                return PadTextureStyle.FULL_RESONANCE;
            }
            return PadTextureStyle.SUSTAINED_HALO;
        }
        if (state.archetype == ArrangementArchetype.CALL_AND_RESPONSE
                && state.sectionRole != SectionRole.CLIMAX
                && (state.dialogue.role() == DialogueRole.PIANO_CALL
                    || (state.dialogue.role() == DialogueRole.BREATH_EXCHANGE && state.sectionRole == SectionRole.INTRO))) {
            return PadTextureStyle.TACET;
        }
        if (state.sectionRole == SectionRole.CLIMAX) {
            if (!state.finalBar
                    && (state.archetype == ArrangementArchetype.SYMPHONIC_SWELL
                        || state.archetype == ArrangementArchetype.DRIVING_OSTINATO
                        || state.modes.padMode() == PadMode.HALF_BAR_SWELL)) {
                return PadTextureStyle.FULL_RESONANCE;
            }
            return state.lowMidCongestionRisk ? PadTextureStyle.UPPER_OPEN_DYAD : PadTextureStyle.FULL_RESONANCE;
        }
        if (state.lowMidCongestionRisk) {
            if (state.secondHalfBar && state.sectionRole == SectionRole.BUILDUP) {
                return PadTextureStyle.SUSTAINED_HALO;
            }
            return (state.dialogue.role() == DialogueRole.BREATH_EXCHANGE)
                ? PadTextureStyle.DELAYED_BLOOM
                : PadTextureStyle.UPPER_OPEN_DYAD;
        }
        if (state.secondHalfBar && state.sectionRole == SectionRole.BUILDUP && !state.finalBar) {
            return PadTextureStyle.FULL_RESONANCE;
        }
        if (!state.finalBar
                && (state.dialogue.role() == DialogueRole.BREATH_EXCHANGE
                    || (state.sectionRole == SectionRole.BUILDUP && state.sectionProgress < 0.35))) {
            return PadTextureStyle.DELAYED_BLOOM;
        }
        if (state.sectionRole == SectionRole.RESOLUTION && state.finalBar && state.archetype == ArrangementArchetype.DRIVING_OSTINATO) {
            return PadTextureStyle.UPPER_OPEN_DYAD;
        }
        return PadTextureStyle.SUSTAINED_HALO;
    }

    public static PadBarResult buildPadBar(BarOrchestrationState state, int[] prevPadVoices) {
        if (!state.activation.padActive()) {
            return new PadBarResult(List.of(), prevPadVoices);
        }
        Random padRng = state.trackRandom(InstrumentId.PAD);
        PadTextureStyle style = selectPadTextureStyle(state, padRng);
        if (style == PadTextureStyle.TACET) {
            return new PadBarResult(List.of(), prevPadVoices);
        }

        int[] chord = state.chord.toTriadArray();
        EffectiveRegisterWindow padWin = state.registerWindowFor(InstrumentId.PAD);
        int[] voiced = voiceLeadPad(chord, prevPadVoices, state.modes.padMode(), padWin);

        int baseVel = clamp((int) Math.round(42 * state.barDynFactor), 24, 72);
        List<TrackNoteInfo> out = new ArrayList<>(3);

        switch (style) {
            case UPPER_OPEN_DYAD -> {
                int vLow = (voiced[1] < 56 && voiced[1] + 12 <= 79) ? voiced[1] + 12 : Math.max(55, voiced[1]);
                int vHigh = (voiced[2] <= vLow + 2 && voiced[2] + 12 <= 81) ? voiced[2] + 12 : voiced[2];
                long hold = state.barDurationTick - 40L;
                int vel = clamp(baseVel - 3, 24, 68);
                out.add(createTrackNote("pad", 3, 89, state.barNumber, vLow, vel, state.barStartTick, hold, 8, state.secondsPerTick));
                if (vHigh != vLow) {
                    out.add(createTrackNote("pad", 3, 89, state.barNumber, vHigh, clamp(vel - 3, 22, 66), state.barStartTick, hold, 8, state.secondsPerTick));
                }
            }
            case DELAYED_BLOOM -> {
                long start = state.barStartTick + CinematicEngineCore.PPQ;
                long dur = 6L * CinematicEngineCore.EIGHTH - 35L;
                int vel = clamp(baseVel - 1, 24, 70);
                if (state.lowMidCongestionRisk) {
                    out.add(createTrackNote("pad", 3, 89, state.barNumber, voiced[1], vel, start, dur, 6, state.secondsPerTick));
                    out.add(createTrackNote("pad", 3, 89, state.barNumber, voiced[2], clamp(vel - 3, 22, 68), start, dur, 6, state.secondsPerTick));
                } else {
                    for (int idx = 0; idx < voiced.length; idx++) {
                        out.add(createTrackNote("pad", 3, 89, state.barNumber, voiced[idx], clamp(vel - idx * 2, 22, 70), start, dur, 6, state.secondsPerTick));
                    }
                }
            }
            case FULL_RESONANCE -> {
                // Single sustained whole-bar chord per voice shaped by CC11 swells (eliminates unnatural Beat-3 slow-pad reattacks)
                long hold = state.barDurationTick - 35L;
                int resVel = clamp(baseVel + 5, 28, 76);
                for (int idx = 0; idx < voiced.length; idx++) {
                    out.add(createTrackNote("pad", 3, 89, state.barNumber, voiced[idx],
                        clamp(resVel - idx * 2, 26, 76), state.barStartTick, hold, 8, state.secondsPerTick));
                }
                if (state.directionActive && state.chord.extensionPc >= 0) {
                    int extVoice = fitOctaveInRange(state.chord.extensionPc, 60, 79, voiced[2] + 3);
                    if (extVoice >= 60 && extVoice != voiced[1] && extVoice != voiced[2]) {
                        out.add(createTrackNote("pad", 3, 89, state.barNumber, extVoice,
                            clamp(resVel - 7, 24, 68), state.barStartTick, hold, 8, state.secondsPerTick));
                    }
                }
            }
            case SUSTAINED_HALO -> {
                long hold = state.barDurationTick - 40L;
                int startIdx = (state.totalBars > 8 && state.sectionRole == SectionRole.RESOLUTION && voiced[0] < 54) ? 1 : 0;
                for (int idx = startIdx; idx < voiced.length; idx++) {
                    out.add(createTrackNote("pad", 3, 89, state.barNumber, voiced[idx],
                        clamp(baseVel - idx * 2, 24, 70), state.barStartTick, hold, 8, state.secondsPerTick));
                }
                if (state.directionActive && state.chord.extensionPc >= 0 && !state.finalBar
                        && (state.sectionRole == SectionRole.BUILDUP || state.sectionRole == SectionRole.CLIMAX || state.secondHalfBar)) {
                    int extVoice = fitOctaveInRange(state.chord.extensionPc, 60, 78, voiced[2] + 2);
                    if (extVoice >= 60 && extVoice != voiced[1] && extVoice != voiced[2]) {
                        out.add(createTrackNote("pad", 3, 89, state.barNumber, extVoice,
                            clamp(baseVel - 6, 22, 66), state.barStartTick, hold, 8, state.secondsPerTick));
                    }
                }
            }
            case TACET -> {
                // Handled above
            }
        }
        return new PadBarResult(out, voiced);
    }

    public static BassPhraseStyle selectBassPhraseStyle(BarOrchestrationState state, Random bassRng) {
        if (!state.activation.bassActive()) {
            return BassPhraseStyle.TACET;
        }
        if (state.finalBar) {
            return BassPhraseStyle.PEDAL_FOUNDATION;
        }
        boolean chordChangesNext = state.nextChord != null
            && state.nextChord.toTriadArray()[0] != state.chord.toTriadArray()[0];
        boolean isHalfCadence = state.barPlan != null && state.barPlan.sentenceFunction() == SentenceFunction.HALF_CADENCE;
        boolean phraseBoundary = ((state.barIndex + 1) % 4 == 0) || isHalfCadence || state.sectionProgress >= 0.72;

        if (state.sectionRole == SectionRole.RESOLUTION) {
            if (state.sectionProgress >= 0.45 || state.archetype == ArrangementArchetype.INTIMATE_SOLO_BUILD || state.pianoHasRest) {
                return BassPhraseStyle.RESTRAINED_RESOLUTION_STEP;
            }
            return chordChangesNext ? BassPhraseStyle.CADENTIAL_APPROACH_WALK : BassPhraseStyle.PEDAL_FOUNDATION;
        }

        if (state.archetype == ArrangementArchetype.AMBIENT_DRIFT) {
            if (state.sectionRole == SectionRole.BUILDUP && chordChangesNext && phraseBoundary && bassRng.nextDouble() < 0.65) {
                return BassPhraseStyle.CADENTIAL_APPROACH_WALK;
            }
            return BassPhraseStyle.PEDAL_FOUNDATION;
        }

        if (state.archetype == ArrangementArchetype.DRIVING_OSTINATO) {
            if (state.sectionRole == SectionRole.CLIMAX) {
                return state.bpm >= 92 ? BassPhraseStyle.DRIVING_QUARTER_PULSE : BassPhraseStyle.DRIVING_DOTTED_DRIVE;
            }
            if (state.sectionRole == SectionRole.BUILDUP) {
                if (chordChangesNext && phraseBoundary && bassRng.nextBoolean()) {
                    return BassPhraseStyle.CADENTIAL_APPROACH_WALK;
                }
                return state.bpm >= 100 ? BassPhraseStyle.DRIVING_QUARTER_PULSE : BassPhraseStyle.DRIVING_DOTTED_DRIVE;
            }
            return BassPhraseStyle.HALF_NOTE_GROUND;
        }

        if (chordChangesNext && (state.modes.bassMode() == BassMode.CADENTIAL_WALK || phraseBoundary)) {
            return BassPhraseStyle.CADENTIAL_APPROACH_WALK;
        }

        String mood = state.mood != null ? state.mood : "EMOTIONAL";
        boolean urgentMood = "EPIC".equals(mood) || "TENSE".equals(mood) || "DARK".equals(mood) || "TRIUMPHANT".equals(mood);
        if (state.sectionRole == SectionRole.CLIMAX) {
            if (state.archetype == ArrangementArchetype.SYMPHONIC_SWELL && urgentMood && state.bpm >= 94) {
                return bassRng.nextBoolean() ? BassPhraseStyle.DRIVING_DOTTED_DRIVE : BassPhraseStyle.HALF_NOTE_GROUND;
            }
            return (state.modes.bassMode() == BassMode.ROOT_FIFTH_PULSE || state.bpm >= 82)
                ? BassPhraseStyle.HALF_NOTE_GROUND
                : BassPhraseStyle.PEDAL_FOUNDATION;
        }

        if (state.sectionRole == SectionRole.BUILDUP) {
            if (state.archetype == ArrangementArchetype.INTIMATE_SOLO_BUILD && state.sectionProgress < 0.5) {
                return BassPhraseStyle.PEDAL_FOUNDATION;
            }
            if (chordChangesNext && state.bpm >= 80 && bassRng.nextDouble() < 0.45) {
                return BassPhraseStyle.CADENTIAL_APPROACH_WALK;
            }
            return (state.modes.bassMode() == BassMode.ROOT_FIFTH_PULSE || state.sectionProgress >= 0.55)
                ? BassPhraseStyle.HALF_NOTE_GROUND
                : BassPhraseStyle.PEDAL_FOUNDATION;
        }

        return BassPhraseStyle.PEDAL_FOUNDATION;
    }

    /**
     * Phase 6.2 contextual pedal-point selector for tonic pedal, dominant pedal,
     * and unresolved suspense pedal foundations. Returns -1 when standard chord-root
     * bass movement is preferred or when direction is inactive.
     */
    public static int selectContextualPedalPc(BarOrchestrationState state) {
        if (!state.directionActive) {
            return -1;
        }
        if (state.archetype == ArrangementArchetype.DRIVING_OSTINATO
                || state.archetype == ArrangementArchetype.CALL_AND_RESPONSE) {
            return -1;
        }
        int tonic = Math.floorMod(state.tonicPc, 12);
        int dom = Math.floorMod(tonic + 7, 12);
        boolean hasDom = state.scalePitchClasses != null && state.scalePitchClasses.contains(dom);
        String mood = state.mood != null ? state.mood : "EMOTIONAL";

        // Penultimate non-suspense cadence bar releases pedal cleanly onto chord root / approach
        if (!state.finalBar && state.barIndex == state.totalBars - 2
                && state.endingStyle != EndingStyle.UNRESOLVED_SUSPENSE) {
            return -1;
        }
        if (state.endingStyle == EndingStyle.UNRESOLVED_SUSPENSE && (state.finalBar || state.barIndex == state.totalBars - 2)) {
            return hasDom ? dom : tonic;
        }
        if (state.harmonicStrategy == HarmonicStrategy.SUSPENSE_PEDAL) {
            if (state.sectionRole == SectionRole.INTRO || state.sectionRole == SectionRole.RESOLUTION) {
                return tonic;
            }
            if (state.sectionRole == SectionRole.BUILDUP && (state.barIndex % 4 < 2)) {
                return tonic;
            }
            if (state.sectionRole == SectionRole.CLIMAX && hasDom) {
                return dom;
            }
        }
        if (state.sectionRole == SectionRole.INTRO && (state.archetype == ArrangementArchetype.AMBIENT_DRIFT
                || ("DARK".equals(mood) && state.barIndex <= 1))) {
            return tonic;
        }
        if (state.sectionRole == SectionRole.BUILDUP && hasDom
                && ("EPIC".equals(mood) || "DARK".equals(mood) || state.harmonicStrategy == HarmonicStrategy.ANTHEMIC_LIFT)
                && state.sectionProgress >= 0.72) {
            return dom;
        }
        return -1;
    }

    public static BassBarResult buildBassBar(BarOrchestrationState state, int prevBassPitch) {
        if (!state.activation.bassActive()) {
            return new BassBarResult(List.of(), prevBassPitch);
        }
        int[] chord = state.chord.toTriadArray();
        int[] nextChord = state.nextChord.toTriadArray();
        EffectiveRegisterWindow bassWin = state.registerWindowFor(InstrumentId.BASS);
        Random bassRng = state.trackRandom(InstrumentId.BASS);
        int pedalPc = selectContextualPedalPc(state);
        boolean pedalActive = pedalPc >= 0;
        BassPhraseStyle style = selectBassPhraseStyle(state, bassRng);
        if (style == BassPhraseStyle.TACET) {
            return new BassBarResult(List.of(), prevBassPitch);
        }
        if (pedalActive && !state.finalBar && state.sectionRole != SectionRole.RESOLUTION) {
            style = (state.sectionRole == SectionRole.CLIMAX && state.bpm >= 88)
                ? BassPhraseStyle.HALF_NOTE_GROUND
                : BassPhraseStyle.PEDAL_FOUNDATION;
        }

        int bassFloor = bassWin.minMidi();
        int bassCeiling = Math.min(52, bassWin.maxMidi() + 4);
        int bassTargetPc = pedalActive ? pedalPc : chord[0];
        int root = state.finalBar
            ? fitOctaveInRange(bassTargetPc, bassFloor, 46, bassFloor)
            : (prevBassPitch < 0
                ? fitOctaveInRange(bassTargetPc, bassFloor, 46, bassFloor)
                : fitOctaveInRange(bassTargetPc, bassFloor, 48, prevBassPitch));
        int fifth = fitOctaveInRange(chord[2], bassFloor, bassCeiling, root + 7);
        int nextRoot = fitOctaveInRange(nextChord[0], bassFloor, bassCeiling, root);
        int approach = chooseBassApproachPitch(state.scalePitchClasses, root, nextRoot, chord, bassWin);
        if (approach > bassCeiling) {
            approach = fitOctaveInRange(approach, bassFloor, bassCeiling, root);
        }
        if (pedalActive && style == BassPhraseStyle.HALF_NOTE_GROUND) {
            int pedalOct = (root + 12 <= bassCeiling) ? (root + 12) : root;
            fifth = pedalOct;
            approach = root;
        }
        int baseVel = clamp((int) Math.round(66 * state.barDynFactor), 38, 92);
        long halfDur = state.barDurationTick / 2L;
        long quarter = CinematicEngineCore.PPQ;
        long eighth = CinematicEngineCore.EIGHTH;

        return switch (style) {
            case TACET -> new BassBarResult(List.of(), prevBassPitch);
            case PEDAL_FOUNDATION -> new BassBarResult(List.of(
                createTrackNote("bass", 4, 43, state.barNumber, root, clamp(baseVel - 2, 36, 90),
                    state.barStartTick, state.barDurationTick - 35L, 8, state.secondsPerTick)
            ), root);
            case HALF_NOTE_GROUND -> {
                int second = (fifth != root && Math.abs(fifth - root) >= 4) ? fifth : approach;
                yield new BassBarResult(List.of(
                    createTrackNote("bass", 4, 43, state.barNumber, root, baseVel,
                        state.barStartTick, halfDur - 30L, 4, state.secondsPerTick),
                    createTrackNote("bass", 4, 43, state.barNumber, second, clamp(baseVel - 7, 34, 86),
                        state.barStartTick + halfDur, halfDur - 30L, 4, state.secondsPerTick)
                ), second);
            }
            case CADENTIAL_APPROACH_WALK -> {
                if (state.bpm <= 84) {
                    long beat3Ticks = 3L * quarter;
                    yield new BassBarResult(List.of(
                        createTrackNote("bass", 4, 43, state.barNumber, root, baseVel,
                            state.barStartTick, beat3Ticks - 25L, 6, state.secondsPerTick),
                        createTrackNote("bass", 4, 43, state.barNumber, approach, clamp(baseVel - 8, 34, 84),
                            state.barStartTick + beat3Ticks, quarter - 25L, 2, state.secondsPerTick)
                    ), approach);
                } else {
                    int midPass = (fifth != root && fifth != approach) ? fifth : fitOctaveInRange(chord[1], bassFloor, bassCeiling, root);
                    yield new BassBarResult(List.of(
                        createTrackNote("bass", 4, 43, state.barNumber, root, baseVel,
                            state.barStartTick, halfDur - 25L, 4, state.secondsPerTick),
                        createTrackNote("bass", 4, 43, state.barNumber, midPass, clamp(baseVel - 6, 34, 86),
                            state.barStartTick + halfDur, quarter - 20L, 2, state.secondsPerTick),
                        createTrackNote("bass", 4, 43, state.barNumber, approach, clamp(baseVel - 5, 34, 86),
                            state.barStartTick + halfDur + quarter, quarter - 25L, 2, state.secondsPerTick)
                    ), approach);
                }
            }
            case DRIVING_DOTTED_DRIVE -> {
                int thirdBeatPitch = (fifth != root) ? fifth : root;
                int finalPitch = (nextChord[0] != chord[0] && bassRng.nextBoolean()) ? approach : root;
                long d3 = 3L * eighth;
                long d2 = 2L * eighth;
                yield new BassBarResult(List.of(
                    createTrackNote("bass", 4, 43, state.barNumber, root, clamp(baseVel + 4, 40, 94),
                        state.barStartTick, (long) Math.round(d3 * 0.86), 3, state.secondsPerTick),
                    createTrackNote("bass", 4, 43, state.barNumber, thirdBeatPitch, clamp(baseVel - 4, 36, 88),
                        state.barStartTick + d3, (long) Math.round(d3 * 0.84), 3, state.secondsPerTick),
                    createTrackNote("bass", 4, 43, state.barNumber, finalPitch, clamp(baseVel - 2, 36, 90),
                        state.barStartTick + 2L * d3, (long) Math.round(d2 * 0.84), 2, state.secondsPerTick)
                ), finalPitch);
            }
            case DRIVING_QUARTER_PULSE -> {
                int upperRoot = (root + 12 <= bassCeiling) ? (root + 12) : fifth;
                int q3Pitch = (fifth != root) ? fifth : upperRoot;
                int q4Pitch = (nextChord[0] != chord[0]) ? approach : root;
                int[] pulses = new int[]{root, root, q3Pitch, q4Pitch};
                List<TrackNoteInfo> notes = new ArrayList<>(4);
                long qDur = Math.max(90L, (long) Math.round(quarter * 0.82));
                for (int beat = 0; beat < 4; beat++) {
                    int v = clamp(baseVel + (beat == 0 ? 4 : (beat == 2 ? 0 : -6)), 34, 94);
                    notes.add(createTrackNote("bass", 4, 43, state.barNumber, pulses[beat], v,
                        state.barStartTick + beat * quarter, qDur, 2, state.secondsPerTick));
                }
                yield new BassBarResult(notes, q4Pitch);
            }
            case RESTRAINED_RESOLUTION_STEP -> {
                boolean releaseSilence = state.pianoHasRest
                    || (state.barPlan != null && state.barPlan.sentenceFunction() == SentenceFunction.HALF_CADENCE)
                    || state.sectionProgress >= 0.65;
                if (releaseSilence) {
                    yield new BassBarResult(List.of(
                        createTrackNote("bass", 4, 43, state.barNumber, root, clamp(baseVel - 6, 32, 82),
                            state.barStartTick, halfDur - 35L, 4, state.secondsPerTick)
                    ), root);
                }
                int resTarget = (nextChord[0] != chord[0]) ? approach : root;
                yield new BassBarResult(List.of(
                    createTrackNote("bass", 4, 43, state.barNumber, root, clamp(baseVel - 4, 32, 84),
                        state.barStartTick, 3L * quarter - 25L, 6, state.secondsPerTick),
                    createTrackNote("bass", 4, 43, state.barNumber, resTarget, clamp(baseVel - 10, 30, 78),
                        state.barStartTick + 3L * quarter, quarter - 25L, 2, state.secondsPerTick)
                ), resTarget);
            }
        };
    }

    public static CelloBarResult buildCelloBar(BarOrchestrationState state, int prevCelloPitch) {
        if (!state.activation.celloActive()) {
            return new CelloBarResult(List.of(), prevCelloPitch);
        }
        int[] chord = state.chord.toTriadArray();
        int[] nextChord = state.nextChord.toTriadArray();
        EffectiveRegisterWindow celloWin = state.registerWindowFor(InstrumentId.CELLO);
        // Yield < C3 room when Contrabass anchors below; sing in warm tenor-baritone [50..67]
        int pedalPc = state.directionActive ? selectContextualPedalPc(state) : -1;
        int minMidi = state.activation.bassActive() ? Math.max(celloWin.minMidi(), pedalPc >= 0 ? 50 : 48) : celloWin.minMidi();
        int maxMidi = state.activation.bassActive() ? Math.min(67, celloWin.maxMidi() + 3) : celloWin.maxMidi();
        int anchor = (prevCelloPitch < 0) ? (state.activation.bassActive() ? 57 : 54) : prevCelloPitch;
        int baseVel = clamp((int) Math.round(56 * state.barDynFactor), 32, 86);

        Random celloRng = state.trackRandom(InstrumentId.CELLO);
        CelloPhraseStyle style = selectCelloPhraseStyle(state, celloRng);

        if (style == CelloPhraseStyle.CADENTIAL_SETTLE) {
            int resolved = fitOctaveInRange(chord[0], 48, 60, anchor);
            return new CelloBarResult(List.of(
                createTrackNote("cello", 2, 42, state.barNumber, resolved, clamp(baseVel - 4, 30, 74),
                    state.barStartTick, state.barDurationTick - 35L, 8, state.secondsPerTick)
            ), resolved);
        }

        if (style == CelloPhraseStyle.HALF_CADENCE_FILL) {
            int restEighthStart = findPianoRestStartEighth(state.pianoLeadEvents);
            int leadLen = clamp(restEighthStart, 2, 6);
            int fillTotal = 8 - leadLen;
            int p1 = chooseDistinctCelloPitch(chord, new int[]{1, 2, 0}, minMidi, maxMidi, anchor, state.pianoMinPitch);
            int dir = (nextChord[0] >= chord[0]) ? 1 : -1;
            int p2 = chooseDiatonicStepInDirection(state.scalePitchClasses, p1, dir, minMidi, maxMidi);
            int nextTarget = fitOctaveInRange(nextChord[0], minMidi, maxMidi, p2);
            int p3 = chooseDiatonicStepInDirection(state.scalePitchClasses, p2, Integer.signum(nextTarget - p2), minMidi, maxMidi);

            long beat1Dur = leadLen * (long) CinematicEngineCore.EIGHTH - 25L;
            long fillStart = state.barStartTick + leadLen * (long) CinematicEngineCore.EIGHTH;
            if (fillTotal >= 4) {
                long q = 2L * CinematicEngineCore.EIGHTH;
                long tail = (fillTotal - 2) * (long) CinematicEngineCore.EIGHTH - 20L;
                return new CelloBarResult(List.of(
                    createTrackNote("cello", 2, 42, state.barNumber, p1, clamp(baseVel - 4, 30, 78),
                        state.barStartTick, beat1Dur, leadLen, state.secondsPerTick),
                    createTrackNote("cello", 2, 42, state.barNumber, p2, clamp(baseVel + 2, 34, 84),
                        fillStart, q - 20L, 2, state.secondsPerTick),
                    createTrackNote("cello", 2, 42, state.barNumber, p3, clamp(baseVel + 4, 36, 86),
                        fillStart + q, tail, fillTotal - 2, state.secondsPerTick)
                ), p3);
            }
            long fillDur = fillTotal * (long) CinematicEngineCore.EIGHTH - 20L;
            return new CelloBarResult(List.of(
                createTrackNote("cello", 2, 42, state.barNumber, p1, clamp(baseVel - 4, 30, 78),
                    state.barStartTick, beat1Dur, leadLen, state.secondsPerTick),
                createTrackNote("cello", 2, 42, state.barNumber, p2, clamp(baseVel + 3, 34, 86),
                    fillStart, fillDur, fillTotal, state.secondsPerTick)
            ), p2);
        }

        if (style == CelloPhraseStyle.REST_AND_ENTER) {
            int delayEighths;
            if (state.dialogue.role() == DialogueRole.BREATH_EXCHANGE && state.dialogue.responseStartEighth() >= 2 && state.dialogue.responseStartEighth() <= 6) {
                delayEighths = state.dialogue.responseStartEighth();
            } else {
                delayEighths = (state.barIndex % 4 == 1 || state.sectionRole == SectionRole.BUILDUP) ? 2 : 4;
            }
            int playEighths = 8 - delayEighths;
            long startTick = state.barStartTick + delayEighths * (long) CinematicEngineCore.EIGHTH;
            int p1 = chooseDistinctCelloPitch(chord, new int[]{1, 2, 0}, minMidi, maxMidi, anchor, state.pianoMinPitch);
            int[] motifOffsets = (state.motifCell != null && state.motifCell.scaleStepOffsets != null)
                ? state.motifCell.scaleStepOffsets
                : new int[]{0, 1, 2};
            int dir = (state.pianoSlopeSemitones != 0) ? -Integer.signum(state.pianoSlopeSemitones) : 1;
            int stepSpan = (motifOffsets.length >= 2) ? clamp(motifOffsets[1] - motifOffsets[0], -2, 2) : 1;
            if (stepSpan == 0) stepSpan = 1;
            if (playEighths >= 6) {
                long q = 2L * CinematicEngineCore.EIGHTH;
                long tail = (playEighths - 4) * (long) CinematicEngineCore.EIGHTH - 25L;
                int p2 = chooseDiatonicStepsFrom(state.scalePitchClasses, p1, dir * Math.abs(stepSpan), minMidi, maxMidi);
                int p3 = nearestChordToneVoice(chord, new int[]{1, 2, 0}, minMidi, maxMidi, p2, false);
                return new CelloBarResult(List.of(
                    createTrackNote("cello", 2, 42, state.barNumber, p1, baseVel, startTick, q - 20L, 2, state.secondsPerTick),
                    createTrackNote("cello", 2, 42, state.barNumber, p2, clamp(baseVel + 2, 32, 86),
                        startTick + q, q - 20L, 2, state.secondsPerTick),
                    createTrackNote("cello", 2, 42, state.barNumber, p3, clamp(baseVel + 4, 34, 88),
                        startTick + 2L * q, Math.max(120L, tail), playEighths - 4, state.secondsPerTick)
                ), p3);
            }
            if (playEighths >= 4) {
                int half1 = playEighths / 2;
                int half2 = playEighths - half1;
                long dur1 = half1 * (long) CinematicEngineCore.EIGHTH - 22L;
                long dur2 = half2 * (long) CinematicEngineCore.EIGHTH - 25L;
                int p2 = chooseDiatonicStepsFrom(state.scalePitchClasses, p1, dir * Math.abs(stepSpan), minMidi, maxMidi);
                if (Math.floorMod(p2, 12) != chord[0] && Math.floorMod(p2, 12) != chord[1] && Math.floorMod(p2, 12) != chord[2]) {
                    p2 = chooseChordStepInDirection(state.scalePitchClasses, chord, p1, dir, minMidi, maxMidi);
                }
                return new CelloBarResult(List.of(
                    createTrackNote("cello", 2, 42, state.barNumber, p1, baseVel, startTick, dur1, half1, state.secondsPerTick),
                    createTrackNote("cello", 2, 42, state.barNumber, p2, clamp(baseVel + 2, 32, 84),
                        startTick + half1 * (long) CinematicEngineCore.EIGHTH, dur2, half2, state.secondsPerTick)
                ), p2);
            }
            return new CelloBarResult(List.of(
                createTrackNote("cello", 2, 42, state.barNumber, p1, baseVel,
                    startTick, playEighths * (long) CinematicEngineCore.EIGHTH - 25L, playEighths, state.secondsPerTick)
            ), p1);
        }

        if (style == CelloPhraseStyle.CONTRARY_COUNTERLINE) {
            int dir = (state.pianoSlopeSemitones != 0)
                ? -Integer.signum(state.pianoSlopeSemitones)
                : (celloRng.nextBoolean() ? 1 : -1);
            int p1Pref = (dir < 0) ? Math.min(maxMidi, Math.max(anchor, 58)) : Math.max(minMidi, Math.min(anchor, 53));
            int p1 = chooseDistinctCelloPitch(chord, new int[]{1, 2, 0}, minMidi, maxMidi, p1Pref, state.pianoMinPitch);
            // Stepwise diatonic passing tone followed by chord-tone resolution in contrary direction
            int p2 = chooseDiatonicStepInDirection(state.scalePitchClasses, p1, dir, minMidi, maxMidi);
            int p3 = chooseChordStepInDirection(state.scalePitchClasses, chord, p2, dir, minMidi, maxMidi);

            long h = 2L * CinematicEngineCore.PPQ;
            long q = CinematicEngineCore.PPQ;
            if (state.sectionRole == SectionRole.CLIMAX || celloRng.nextBoolean()) {
                return new CelloBarResult(List.of(
                    createTrackNote("cello", 2, 42, state.barNumber, p1, baseVel,
                        state.barStartTick, q - 22L, 2, state.secondsPerTick),
                    createTrackNote("cello", 2, 42, state.barNumber, p2, clamp(baseVel - 3, 30, 82),
                        state.barStartTick + q, q - 22L, 2, state.secondsPerTick),
                    createTrackNote("cello", 2, 42, state.barNumber, p3, clamp(baseVel + 2, 32, 86),
                        state.barStartTick + h, h - 28L, 4, state.secondsPerTick)
                ), p3);
            }
            return new CelloBarResult(List.of(
                createTrackNote("cello", 2, 42, state.barNumber, p1, baseVel,
                    state.barStartTick, h - 25L, 4, state.secondsPerTick),
                createTrackNote("cello", 2, 42, state.barNumber, p2, clamp(baseVel - 4, 30, 80),
                    state.barStartTick + h, q - 20L, 2, state.secondsPerTick),
                createTrackNote("cello", 2, 42, state.barNumber, p3, clamp(baseVel, 32, 84),
                    state.barStartTick + h + q, q - 22L, 2, state.secondsPerTick)
            ), p3);
        }

        if (style == CelloPhraseStyle.LYRICAL_TENOR_SONG) {
            long h = 2L * CinematicEngineCore.PPQ;
            long q = CinematicEngineCore.PPQ;
            int p1 = chooseDistinctCelloPitch(chord, new int[]{1, 2, 0}, minMidi, maxMidi, anchor, state.pianoMinPitch);
            int p2 = chooseChordStepInDirection(state.scalePitchClasses, chord, p1, 1, minMidi, maxMidi);
            int p3 = chooseChordStepInDirection(state.scalePitchClasses, chord, p2, -1, minMidi, maxMidi);
            if (p3 == p2) {
                p3 = nearestChordToneVoice(chord, new int[]{0, 2, 1}, minMidi, maxMidi, p2, true);
            }
            return new CelloBarResult(List.of(
                createTrackNote("cello", 2, 42, state.barNumber, p1, baseVel, state.barStartTick, h - 25L, 4, state.secondsPerTick),
                createTrackNote("cello", 2, 42, state.barNumber, p2, clamp(baseVel - 3, 30, 80), state.barStartTick + h, q - 20L, 2, state.secondsPerTick),
                createTrackNote("cello", 2, 42, state.barNumber, p3, clamp(baseVel + 1, 32, 84), state.barStartTick + h + q, q - 22L, 2, state.secondsPerTick)
            ), p3);
        }

        // SUSTAINED_COUNTER
        int target = chooseDistinctCelloPitch(chord, new int[]{1, 2, 0}, minMidi, maxMidi, anchor, state.pianoMinPitch);
        return new CelloBarResult(List.of(
            createTrackNote("cello", 2, 42, state.barNumber, target, baseVel,
                state.barStartTick, state.barDurationTick - 35L, 8, state.secondsPerTick)
        ), target);
    }

    public static CelloPhraseStyle selectCelloPhraseStyle(BarOrchestrationState state, Random celloRng) {
        if (state.finalBar) {
            return CelloPhraseStyle.CADENTIAL_SETTLE;
        }
        if (state.dialogue.role() == DialogueRole.BREATH_EXCHANGE && state.dialogue.responder() == InstrumentId.CELLO) {
            return (findPianoRestStartEighth(state.pianoLeadEvents) < 8)
                ? CelloPhraseStyle.HALF_CADENCE_FILL
                : CelloPhraseStyle.REST_AND_ENTER;
        }
        if (state.dialogue.role() == DialogueRole.CELLO_RESPONSE) {
            return CelloPhraseStyle.REST_AND_ENTER;
        }
        if (state.archetype == ArrangementArchetype.CALL_AND_RESPONSE
                && state.dialogue.role() == DialogueRole.PIANO_CALL
                && state.sectionRole != SectionRole.CLIMAX) {
            return CelloPhraseStyle.SUSTAINED_COUNTER;
        }
        boolean isHalfCadence = (state.barPlan != null && state.barPlan.sentenceFunction() == SentenceFunction.HALF_CADENCE)
            || state.pianoHasRest;
        if (isHalfCadence && findPianoRestStartEighth(state.pianoLeadEvents) < 8) {
            return CelloPhraseStyle.HALF_CADENCE_FILL;
        }
        if (state.sectionRole == SectionRole.RESOLUTION) {
            return (state.sectionProgress < 0.4 && Math.abs(state.pianoSlopeSemitones) >= 2)
                ? CelloPhraseStyle.CONTRARY_COUNTERLINE
                : CelloPhraseStyle.SUSTAINED_COUNTER;
        }
        if (state.sectionRole == SectionRole.INTRO && state.archetype == ArrangementArchetype.AMBIENT_DRIFT) {
            return CelloPhraseStyle.SUSTAINED_COUNTER;
        }
        // Selective rests when Piano is dense so Cello speaks in alternating space
        if (state.pianoSoundingCount >= 5 && state.barIndex > 0
                && (state.archetype == ArrangementArchetype.INTIMATE_SOLO_BUILD || state.archetype == ArrangementArchetype.AMBIENT_DRIFT)
                && celloRng.nextDouble() < 0.45) {
            return CelloPhraseStyle.REST_AND_ENTER;
        }
        if (Math.abs(state.pianoSlopeSemitones) >= 2
                && (state.sectionRole == SectionRole.BUILDUP || state.sectionRole == SectionRole.CLIMAX || celloRng.nextDouble() < 0.65)) {
            return CelloPhraseStyle.CONTRARY_COUNTERLINE;
        }
        if (state.modes.celloMode() == CelloMode.SUSTAINED_COUNTER && state.archetype == ArrangementArchetype.AMBIENT_DRIFT) {
            return CelloPhraseStyle.SUSTAINED_COUNTER;
        }
        return (state.modes.celloMode() == CelloMode.SUSTAINED_COUNTER && state.sectionRole == SectionRole.INTRO)
            ? CelloPhraseStyle.SUSTAINED_COUNTER
            : CelloPhraseStyle.LYRICAL_TENOR_SONG;
    }

    private static int findPianoRestStartEighth(List<NoteEvent> leadEvents) {
        int sum = 0;
        for (NoteEvent ne : leadEvents) {
            if (ne.pitch < 0) return sum;
            sum += ne.eighths;
        }
        return 8;
    }

    private static int chooseDistinctCelloPitch(
            int[] chord, int[] roleOrder, int minMidi, int maxMidi, int anchor, int rhAvoidPitch) {
        int best = nearestChordToneVoice(chord, roleOrder, minMidi, maxMidi, anchor, false);
        int avoidPc = (rhAvoidPitch >= 0) ? Math.floorMod(rhAvoidPitch, 12) : -1;
        if (avoidPc >= 0 && Math.floorMod(best, 12) == avoidPc) {
            for (int role : roleOrder) {
                if (chord[role] != avoidPc) {
                    int alt = fitOctaveInRange(chord[role], minMidi, maxMidi, anchor);
                    if (alt >= minMidi && alt <= maxMidi) return alt;
                }
            }
        }
        return best;
    }

    private static int chooseDiatonicStepsFrom(
            List<Integer> scalePcs, int fromPitch, int signedSteps, int minMidi, int maxMidi) {
        List<Integer> scalePool = new ArrayList<>();
        Set<Integer> pcs = new HashSet<>(scalePcs);
        for (int m = minMidi; m <= maxMidi; m++) {
            if (pcs.contains(Math.floorMod(m, 12))) {
                scalePool.add(m);
            }
        }
        if (scalePool.isEmpty()) return clamp(fromPitch, minMidi, maxMidi);
        int idx = 0;
        int bestDist = Integer.MAX_VALUE;
        for (int i = 0; i < scalePool.size(); i++) {
            int d = Math.abs(scalePool.get(i) - fromPitch);
            if (d < bestDist) {
                bestDist = d;
                idx = i;
            }
        }
        int nextIdx = clamp(idx + signedSteps, 0, scalePool.size() - 1);
        if (nextIdx == idx && signedSteps != 0) {
            int revStep = -Integer.signum(signedSteps);
            nextIdx = clamp(idx + revStep, 0, scalePool.size() - 1);
        }
        return scalePool.get(nextIdx);
    }

    private static int chooseDiatonicStepInDirection(
            List<Integer> scalePcs, int fromPitch, int dir, int minMidi, int maxMidi) {
        return chooseDiatonicStepsFrom(scalePcs, fromPitch, (dir == 0) ? 1 : Integer.signum(dir), minMidi, maxMidi);
    }

    private static int chooseChordStepInDirection(
            List<Integer> scalePcs, int[] chord, int fromPitch, int dir, int minMidi, int maxMidi) {
        int step = (dir == 0) ? 1 : Integer.signum(dir);
        int best = -1;
        int bestDist = Integer.MAX_VALUE;
        for (int m = minMidi; m <= maxMidi; m++) {
            int pc = Math.floorMod(m, 12);
            if (pc != chord[0] && pc != chord[1] && pc != chord[2]) continue;
            int delta = m - fromPitch;
            if (delta == 0) continue;
            if (Integer.signum(delta) == step && Math.abs(delta) < bestDist) {
                bestDist = Math.abs(delta);
                best = m;
            }
        }
        if (best >= 0) return best;
        return chooseDiatonicStepInDirection(scalePcs, fromPitch, -step, minMidi, maxMidi);
    }

    public static List<ExpressionEvent> buildBarExpressionEvents(BarOrchestrationState state) {
        List<ExpressionEvent> out = new ArrayList<>(14);
        int startExpr = dynFactorToCc(state.barDynFactor, state.directionActive);
        int midExpr = dynFactorToCc((state.barDynFactor + state.nextBarDynFactor) * 0.5, state.directionActive);
        long halfBar = state.barDurationTick / 2L;
        long beat3 = 3L * CinematicEngineCore.PPQ;

        out.add(createExpressionEvent("piano", 0, 11, startExpr, state.barStartTick, state.barNumber, "CC11_EXPRESSION"));
        out.add(createExpressionEvent("piano", 0, 11, midExpr, state.barStartTick + halfBar, state.barNumber, "CC11_EXPRESSION"));
        if (!(state.archetype == ArrangementArchetype.DRIVING_OSTINATO && state.sectionRole == SectionRole.CLIMAX)) {
            out.add(createExpressionEvent("piano", 0, 64, 127, state.barStartTick, state.barNumber, "CC64_SUSTAIN"));
            out.add(createExpressionEvent("piano", 0, 64, 0, state.barStartTick + state.barDurationTick - 30L, state.barNumber, "CC64_SUSTAIN"));
        }

        int modVal = switch (state.sectionRole) {
            case INTRO -> 24;
            case BUILDUP -> 48;
            case CLIMAX -> 78;
            case RESOLUTION -> 26;
        };

        if (state.activation.stringsActive()) {
            out.add(createExpressionEvent("strings", 1, 11, startExpr, state.barStartTick, state.barNumber, "CC11_EXPRESSION"));
            out.add(createExpressionEvent("strings", 1, 11, midExpr, state.barStartTick + halfBar, state.barNumber, "CC11_EXPRESSION"));
            out.add(createExpressionEvent("strings", 1, 1, modVal, state.barStartTick, state.barNumber, "CC1_MODULATION"));
        }
        if (state.activation.celloActive()) {
            out.add(createExpressionEvent("cello", 2, 11, startExpr, state.barStartTick, state.barNumber, "CC11_EXPRESSION"));
            out.add(createExpressionEvent("cello", 2, 11, midExpr, state.barStartTick + halfBar, state.barNumber, "CC11_EXPRESSION"));
            out.add(createExpressionEvent("cello", 2, 1, Math.max(16, modVal - 10), state.barStartTick, state.barNumber, "CC1_MODULATION"));
        }
        if (state.activation.padActive()) {
            PadTextureStyle padStyle = selectPadTextureStyle(state, state.trackRandom(InstrumentId.PAD));
            if (padStyle == PadTextureStyle.FULL_RESONANCE || padStyle == PadTextureStyle.DELAYED_BLOOM) {
                int pStart = clamp(startExpr - 10, 38, 122);
                int pMid = clamp(midExpr + 4, 42, 127);
                int pPeak = clamp(midExpr + 8, 44, 127);
                out.add(createExpressionEvent("pad", 3, 11, pStart, state.barStartTick, state.barNumber, "CC11_EXPRESSION"));
                out.add(createExpressionEvent("pad", 3, 11, pMid, state.barStartTick + halfBar, state.barNumber, "CC11_EXPRESSION"));
                out.add(createExpressionEvent("pad", 3, 11, pPeak, state.barStartTick + beat3, state.barNumber, "CC11_EXPRESSION"));
            } else if (state.sectionRole == SectionRole.RESOLUTION) {
                out.add(createExpressionEvent("pad", 3, 11, clamp(startExpr - 4, 38, 120), state.barStartTick, state.barNumber, "CC11_EXPRESSION"));
                out.add(createExpressionEvent("pad", 3, 11, clamp(startExpr - 12, 34, 112), state.barStartTick + halfBar, state.barNumber, "CC11_EXPRESSION"));
            } else if (padStyle != PadTextureStyle.TACET) {
                out.add(createExpressionEvent("pad", 3, 11, clamp(startExpr - 6, 40, 127), state.barStartTick, state.barNumber, "CC11_EXPRESSION"));
                out.add(createExpressionEvent("pad", 3, 11, clamp(midExpr - 4, 40, 127), state.barStartTick + halfBar, state.barNumber, "CC11_EXPRESSION"));
            }
        }
        if (state.activation.bassActive()) {
            out.add(createExpressionEvent("bass", 4, 11, startExpr, state.barStartTick, state.barNumber, "CC11_EXPRESSION"));
            if (state.sectionRole == SectionRole.BUILDUP || state.sectionRole == SectionRole.CLIMAX) {
                out.add(createExpressionEvent("bass", 4, 11, midExpr, state.barStartTick + halfBar, state.barNumber, "CC11_EXPRESSION"));
            }
        }
        return out;
    }

    // ---------------- SECTION & ARCHETYPE RULES ----------------

    private static DialogueDirective computeDialogueDirective(
            ArrangementArchetype archetype,
            SectionRole role,
            BarPlan plan,
            List<NoteEvent> leadCopy,
            double sectionProgress,
            int barZeroBased,
            int totalBars,
            boolean isFinalBar) {

        int restStart = findPianoRestStartEighth(leadCopy);
        boolean hasIntraBarBreath = restStart >= 2 && restStart <= 6;
        SentenceFunction fn = (plan != null) ? plan.sentenceFunction() : null;
        int soundingNotes = 0;
        for (NoteEvent ne : leadCopy) {
            if (ne.pitch >= 0) soundingNotes++;
        }

        if (archetype != ArrangementArchetype.CALL_AND_RESPONSE) {
            if (isFinalBar || (role == SectionRole.CLIMAX && archetype == ArrangementArchetype.SYMPHONIC_SWELL)) {
                return new DialogueDirective(DialogueRole.CONVERGENT_TUTTI, InstrumentId.STRINGS, 0);
            }
            if (!isFinalBar && (hasIntraBarBreath || fn == SentenceFunction.HALF_CADENCE)) {
                return new DialogueDirective(
                    DialogueRole.BREATH_EXCHANGE, InstrumentId.CELLO, clamp(restStart, 2, 6)
                );
            }
            return new DialogueDirective(DialogueRole.NONE, InstrumentId.PIANO, 0);
        }

        if (isFinalBar) {
            return new DialogueDirective(DialogueRole.CONVERGENT_TUTTI, InstrumentId.STRINGS, 0);
        }
        if (role == SectionRole.INTRO) {
            if (barZeroBased == 0) {
                return new DialogueDirective(DialogueRole.PIANO_CALL, InstrumentId.PIANO, 0);
            }
            if (hasIntraBarBreath) {
                return new DialogueDirective(DialogueRole.BREATH_EXCHANGE, InstrumentId.CELLO, restStart);
            }
            return (fn == SentenceFunction.ANTECEDENT_REPLY || fn == SentenceFunction.HALF_CADENCE || barZeroBased % 4 == 1)
                ? new DialogueDirective(DialogueRole.CELLO_RESPONSE, InstrumentId.CELLO, 2)
                : new DialogueDirective(DialogueRole.PIANO_CALL, InstrumentId.PIANO, 0);
        }
        if (role == SectionRole.RESOLUTION) {
            if (hasIntraBarBreath) {
                return new DialogueDirective(DialogueRole.BREATH_EXCHANGE, InstrumentId.CELLO, restStart);
            }
            return (sectionProgress < 0.70)
                ? new DialogueDirective(DialogueRole.CELLO_RESPONSE, InstrumentId.CELLO, 2)
                : new DialogueDirective(DialogueRole.PIANO_CALL, InstrumentId.PIANO, 0);
        }
        if (role == SectionRole.CLIMAX) {
            if (fn == SentenceFunction.FINAL_CADENCE || fn == SentenceFunction.CONSEQUENT_PEAK || sectionProgress >= 0.70) {
                return new DialogueDirective(DialogueRole.CONVERGENT_TUTTI, InstrumentId.STRINGS, 0);
            }
            if (hasIntraBarBreath) {
                return new DialogueDirective(DialogueRole.BREATH_EXCHANGE, InstrumentId.STRINGS, restStart);
            }
            return (barZeroBased % 4 == 1 || barZeroBased % 4 == 3 || soundingNotes <= 2)
                ? new DialogueDirective(DialogueRole.STRINGS_RESPONSE, InstrumentId.STRINGS, 2)
                : new DialogueDirective(DialogueRole.PIANO_CALL, InstrumentId.PIANO, 0);
        }

        // BUILDUP phrase-and-breath rotation (Statement -> Cello Answer -> Escalation -> Strings Answer)
        if (hasIntraBarBreath) {
            InstrumentId responder = (sectionProgress >= 0.5 || barZeroBased % 4 == 3)
                ? InstrumentId.STRINGS
                : InstrumentId.CELLO;
            return new DialogueDirective(DialogueRole.BREATH_EXCHANGE, responder, restStart);
        }
        int barInPhrase = barZeroBased % 4;
        if (barInPhrase == 1 || fn == SentenceFunction.ANTECEDENT_REPLY) {
            return new DialogueDirective(DialogueRole.CELLO_RESPONSE, InstrumentId.CELLO, 2);
        }
        if (barInPhrase == 3 || fn == SentenceFunction.HALF_CADENCE || fn == SentenceFunction.CONSEQUENT_RELEASE || soundingNotes <= 2) {
            return new DialogueDirective(DialogueRole.STRINGS_RESPONSE, InstrumentId.STRINGS, 2);
        }
        return new DialogueDirective(DialogueRole.PIANO_CALL, InstrumentId.PIANO, 0);
    }

    private static boolean shouldStringsPlayInBar(
            EngineConfig config, ArrangementArchetype archetype, SectionRole role,
            SectionArcInfo sec, int barZeroBased, int totalBars, boolean isFinalBar, int stringsEntryBar,
            DialogueDirective dialogue) {
        if (!config.addStrings) return false;
        return switch (archetype) {
            case INTIMATE_SOLO_BUILD -> role == SectionRole.CLIMAX
                || (role == SectionRole.BUILDUP && barZeroBased >= Math.max(1, (sec.startBar + sec.endBar) / 2 - 1));
            case DRIVING_OSTINATO, AMBIENT_DRIFT -> role == SectionRole.BUILDUP
                || role == SectionRole.CLIMAX
                || (role == SectionRole.RESOLUTION && !isFinalBar);
            case CALL_AND_RESPONSE -> role == SectionRole.CLIMAX
                || dialogue.role() == DialogueRole.STRINGS_RESPONSE
                || dialogue.role() == DialogueRole.CONVERGENT_TUTTI
                || (dialogue.role() == DialogueRole.BREATH_EXCHANGE && dialogue.responder() == InstrumentId.STRINGS);
            case SYMPHONIC_SWELL -> barZeroBased >= Math.min(stringsEntryBar, Math.max(0, totalBars - 2))
                && !(totalBars >= 12 && isFinalBar);
        };
    }

    private static boolean shouldCelloPlayInBar(
            EngineConfig config, ArrangementArchetype archetype, SectionRole role,
            SectionArcInfo sec, int barZeroBased, int totalBars, boolean isFinalBar,
            DialogueDirective dialogue) {
        if (!config.addCello) return false;
        return switch (archetype) {
            case INTIMATE_SOLO_BUILD, AMBIENT_DRIFT -> barZeroBased >= 1 || totalBars <= 4;
            case DRIVING_OSTINATO -> barZeroBased >= 1 || totalBars <= 4;
            case CALL_AND_RESPONSE -> role == SectionRole.CLIMAX
                || isFinalBar
                || dialogue.role() == DialogueRole.CELLO_RESPONSE
                || dialogue.role() == DialogueRole.CONVERGENT_TUTTI
                || (dialogue.role() == DialogueRole.BREATH_EXCHANGE && dialogue.responder() == InstrumentId.CELLO);
            case SYMPHONIC_SWELL -> true;
        };
    }

    private static boolean shouldPadPlayInBar(
            EngineConfig config, ArrangementArchetype archetype, SectionRole role,
            SectionArcInfo sec, int barZeroBased, int totalBars, boolean isFinalBar,
            DialogueDirective dialogue) {
        if (!config.addPads) return false;
        if (totalBars <= 8) return true;
        return switch (archetype) {
            case INTIMATE_SOLO_BUILD -> role != SectionRole.INTRO || barZeroBased >= Math.max(1, sec.endBar - 1);
            case SYMPHONIC_SWELL -> barZeroBased >= 1;
            case DRIVING_OSTINATO -> (role != SectionRole.INTRO || barZeroBased >= Math.max(1, sec.endBar - 1)) && !isFinalBar;
            case CALL_AND_RESPONSE -> role != SectionRole.INTRO || dialogue.role() != DialogueRole.PIANO_CALL;
            case AMBIENT_DRIFT -> true;
        };
    }

    private static boolean shouldBassPlayInBar(
            EngineConfig config, ArrangementArchetype archetype, SectionRole role,
            SectionArcInfo sec, int barZeroBased, int totalBars, boolean isFinalBar) {
        if (!config.addBass) return false;
        return switch (archetype) {
            case INTIMATE_SOLO_BUILD, AMBIENT_DRIFT -> role != SectionRole.INTRO || (totalBars <= 4 && isFinalBar);
            case SYMPHONIC_SWELL -> totalBars <= 4 || barZeroBased >= 1;
            case CALL_AND_RESPONSE -> role != SectionRole.INTRO || barZeroBased >= 1 || totalBars <= 4;
            case DRIVING_OSTINATO -> true;
        };
    }

    private static StringsMode sectionStringsMode(ArrangementArchetype archetype, SectionRole role, StringsMode base) {
        if (role == SectionRole.INTRO || role == SectionRole.RESOLUTION) return StringsMode.SUSTAINED_SWELL;
        if (role == SectionRole.CLIMAX && archetype == ArrangementArchetype.SYMPHONIC_SWELL) return StringsMode.OCTAVE_DOUBLE;
        if (archetype == ArrangementArchetype.AMBIENT_DRIFT) return StringsMode.SUSTAINED_SWELL;
        return base;
    }

    private static CelloMode sectionCelloMode(ArrangementArchetype archetype, SectionRole role, CelloMode base, int pianoNoteCount) {
        if (role == SectionRole.INTRO || role == SectionRole.RESOLUTION) return CelloMode.SUSTAINED_COUNTER;
        if (archetype == ArrangementArchetype.CALL_AND_RESPONSE && pianoNoteCount <= 3) return CelloMode.LYRICAL_STEP;
        if (role == SectionRole.CLIMAX && archetype == ArrangementArchetype.DRIVING_OSTINATO) return CelloMode.TWO_BEAT_COUNTER;
        return base;
    }

    private static PadMode sectionPadMode(ArrangementArchetype archetype, SectionRole role, PadMode base) {
        if (role == SectionRole.INTRO || role == SectionRole.RESOLUTION) {
            return archetype == ArrangementArchetype.AMBIENT_DRIFT ? PadMode.OPEN_SPREAD : PadMode.CLOSE_TRIAD;
        }
        if (role == SectionRole.CLIMAX && (archetype == ArrangementArchetype.SYMPHONIC_SWELL || archetype == ArrangementArchetype.DRIVING_OSTINATO)) {
            return PadMode.HALF_BAR_SWELL;
        }
        return base;
    }

    private static BassMode sectionBassMode(ArrangementArchetype archetype, SectionRole role, BassMode base) {
        if (role == SectionRole.INTRO || role == SectionRole.RESOLUTION) return BassMode.PEDAL_WHOLE;
        if (role == SectionRole.CLIMAX && archetype == ArrangementArchetype.DRIVING_OSTINATO) return BassMode.ROOT_FIFTH_PULSE;
        return base;
    }

    // ---------------- VOICE LEADING & HELPERS ----------------

    private static int[] voiceLeadPad(
            int[] chord, int[] prevVoices, PadMode mode, EffectiveRegisterWindow padWin) {
        int minMidi = padWin.minMidi();
        int maxMidi = padWin.maxMidi();
        int minSpan = (mode == PadMode.OPEN_SPREAD) ? 6 : 3;
        boolean hasDuplicatePc = (chord[0] == chord[1] || chord[1] == chord[2] || chord[0] == chord[2]);
        int maxSpan = (mode == PadMode.OPEN_SPREAD || hasDuplicatePc) ? 19 : 14;

        int[] best = findBestPadTriad(chord, prevVoices, minMidi, maxMidi, minSpan, maxSpan);
        if (prevVoices != null && minMidi > 52 && (best == null || totalMotion(best, prevVoices) > 15 || maxVoiceJump(best, prevVoices) > 8)) {
            int[] smoothed = findBestPadTriad(chord, prevVoices, 52, maxMidi, minSpan, maxSpan);
            if (smoothed != null && (best == null || totalMotion(smoothed, prevVoices) < totalMotion(best, prevVoices))) {
                best = smoothed;
            }
        }
        if (best != null) return best;
        return new int[]{
            fitOctaveInRange(chord[0], Math.max(minMidi, 50), 61, 53),
            fitOctaveInRange(chord[1], 55, 67, 59),
            fitOctaveInRange(chord[2], 58, 72, 64)
        };
    }

    private static int[] findBestPadTriad(
            int[] chord, int[] prevVoices, int minMidi, int maxMidi, int minSpan, int maxSpan) {
        List<Integer> p0s = pitchesInRange(chord[0], minMidi, maxMidi);
        List<Integer> p1s = pitchesInRange(chord[1], minMidi, maxMidi);
        List<Integer> p2s = pitchesInRange(chord[2], minMidi, maxMidi);

        int[] best = null;
        int bestCost = Integer.MAX_VALUE;

        for (int a : p0s) {
            for (int b : p1s) {
                for (int c : p2s) {
                    int[] tri = new int[]{a, b, c};
                    Arrays.sort(tri);
                    if (tri[1] - tri[0] < 2 || tri[2] - tri[1] < 2) continue;
                    if (tri[2] - tri[0] < minSpan || tri[2] - tri[0] > maxSpan) continue;

                    int cost;
                    if (prevVoices == null) {
                        cost = Math.abs(tri[0] - Math.max(minMidi + 3, 55))
                            + Math.abs(tri[1] - 60) + Math.abs(tri[2] - 65);
                        if (Math.floorMod(tri[0], 12) == chord[0]) cost -= 4;
                    } else {
                        int d0 = Math.abs(tri[0] - prevVoices[0]);
                        int d1 = Math.abs(tri[1] - prevVoices[1]);
                        int d2 = Math.abs(tri[2] - prevVoices[2]);
                        cost = d0 + d1 + d2;
                        if (d0 == 0) cost -= 1;
                        if (d1 == 0) cost -= 1;
                        if (d2 == 0) cost -= 1;
                        if (Math.max(d0, Math.max(d1, d2)) > 5) cost += 6;
                        cost += Math.abs(tri[1] - 62) / 2;
                    }
                    if (cost < bestCost) {
                        bestCost = cost;
                        best = tri;
                    }
                }
            }
        }
        return best;
    }

    private static int totalMotion(int[] a, int[] b) {
        return Math.abs(a[0] - b[0]) + Math.abs(a[1] - b[1]) + Math.abs(a[2] - b[2]);
    }

    private static int maxVoiceJump(int[] a, int[] b) {
        return Math.max(Math.abs(a[0] - b[0]), Math.max(Math.abs(a[1] - b[1]), Math.abs(a[2] - b[2])));
    }

    private static int chooseBassApproachPitch(
            List<Integer> scalePitchClasses, int currentRoot, int nextRoot, int[] chord, EffectiveRegisterWindow bassWin) {
        int minMidi = bassWin.minMidi();
        int maxMidi = Math.min(52, bassWin.maxMidi() + 4);
        int curPc = Math.floorMod(currentRoot, 12);
        int best = -1;
        int bestScore = Integer.MAX_VALUE;
        for (int pc : scalePitchClasses) {
            for (int cand : pitchesInRange(pc, minMidi, maxMidi)) {
                if (cand == currentRoot || Math.floorMod(cand, 12) == curPc) continue;
                int distToNext = Math.abs(cand - nextRoot);
                if (distToNext == 0 || distToNext > 4) continue;
                int leapFromCur = Math.abs(cand - currentRoot);
                int score = distToNext * 3 + (leapFromCur > 7 ? 5 : 0);
                if (score < bestScore) {
                    bestScore = score;
                    best = cand;
                }
            }
        }
        if (best >= 0) return best;
        int fifth = fitOctaveInRange(chord[2], minMidi, maxMidi, currentRoot + 7);
        if (fifth != currentRoot) return fifth;
        return chooseDiatonicStepInDirection(scalePitchClasses, currentRoot, Integer.signum(nextRoot - currentRoot), minMidi, maxMidi);
    }

    private static int nearestChordToneVoice(
            int[] chord, int[] roleOrder, int minMidi, int maxMidi, int prevPitch, boolean preferMove) {
        int best = fitOctaveInRange(chord[roleOrder[0]], minMidi, maxMidi, prevPitch);
        int bestScore = Integer.MAX_VALUE;
        for (int role : roleOrder) {
            int pc = chord[role];
            for (int cand : pitchesInRange(pc, minMidi, maxMidi)) {
                int dist = Math.abs(cand - prevPitch);
                int score = dist + (preferMove && dist == 0 ? 3 : 0);
                if (score < bestScore) {
                    bestScore = score;
                    best = cand;
                }
            }
        }
        return best;
    }

    private static int voiceLeadUpperString(
            int leadPitch, int[] chord, int prevStringPitch, EffectiveRegisterWindow win) {
        int leadPc = Math.floorMod(leadPitch, 12);
        int targetMin = Math.max(win.minMidi(), leadPitch + 3);
        int targetMax = win.maxMidi();
        int anchor = prevStringPitch > 0 ? prevStringPitch : Math.min(86, leadPitch + 7);
        int best = -1;
        int bestDist = Integer.MAX_VALUE;

        for (int pc : chord) {
            if (pc == leadPc) continue;
            for (int cand : pitchesInRange(pc, targetMin, targetMax)) {
                int dist = Math.abs(cand - anchor);
                if (dist < bestDist) {
                    bestDist = dist;
                    best = cand;
                }
            }
        }
        if (best >= 0) return best;
        return fitOctaveInRange(chooseUpperHarmonyPc(leadPitch, chord), win.minMidi(), win.maxMidi(), anchor);
    }

    private static int[] voiceLeadStringSwell(
            int[] chord, int[] prevVoices, boolean isFinalBar, EffectiveRegisterWindow win) {
        int p1Target = prevVoices != null ? prevVoices[0] : 69;
        int p2Target = prevVoices != null ? prevVoices[1] : 76;

        int v1 = isFinalBar
            ? fitOctaveInRange(chord[1], Math.max(64, win.minMidi()), 79, p1Target)
            : nearestChordToneVoice(chord, new int[]{2, 1, 0}, Math.max(62, win.minMidi()), 79, p1Target, false);
        int v2 = isFinalBar
            ? fitOctaveInRange(chord[0], Math.max(72, v1 + 3), win.maxMidi(), p2Target)
            : nearestChordToneVoice(chord, new int[]{1, 0, 2}, Math.max(68, v1 + 3), win.maxMidi(), p2Target, false);

        if (v2 <= v1) {
            v2 = fitOctaveInRange(chord[0], Math.min(88, v1 + 3), win.maxMidi(), p2Target);
        }
        return new int[]{v1, v2};
    }

    private static List<Integer> pitchesInRange(int pc, int minMidi, int maxMidi) {
        int norm = Math.floorMod(pc, 12);
        List<Integer> list = new ArrayList<>();
        for (int m = minMidi; m <= maxMidi; m++) {
            if (Math.floorMod(m, 12) == norm) {
                list.add(m);
            }
        }
        return list;
    }

    private static int chooseUpperHarmonyPc(int leadPitch, int[] chord) {
        int leadPc = Math.floorMod(leadPitch, 12);
        for (int pc : chord) {
            if (pc != leadPc) return pc;
        }
        return chord[0];
    }

    private static int fitOctaveInRange(int pitchOrPc, int minMidi, int maxMidi, int preferredPitch) {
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

    private static double computeBarDynamicFactor(
            int barZeroBased, SectionArcInfo sec, ArrangementArchetype archetype, boolean directionActive) {
        return CinematicEngineCore.computeBarDynamicFactor(barZeroBased, sec, archetype, directionActive);
    }

    private static SectionArcInfo sectionForBar(List<SectionArcInfo> sections, int barOneBased) {
        for (SectionArcInfo s : sections) {
            if (barOneBased >= s.startBar && barOneBased <= s.endBar) return s;
        }
        return sections.get(sections.size() - 1);
    }

    private static void recordActiveTrack(SectionArcInfo sec, String track) {
        if (!sec.activeTracks.contains(track)) {
            sec.activeTracks.add(track);
        }
    }

    private static int dynFactorToCc(double dynFactor, boolean directionActive) {
        if (!directionActive) {
            double norm = (dynFactor - 0.54) / (1.22 - 0.54);
            return clamp((int) Math.round(56 + norm * 68), 48, 126);
        }
        double norm = Math.max(0.0, Math.min(1.0, (dynFactor - 0.46) / (1.24 - 0.46)));
        return clamp((int) Math.round(42 + norm * 84), 38, 126);
    }

    private static ExpressionEvent createExpressionEvent(
            String track, int channel, int controller, int value, long tick, int bar, String type) {
        ExpressionEvent evt = new ExpressionEvent();
        evt.track = track;
        evt.channel = channel;
        evt.controller = controller;
        evt.value = clamp(value, 0, 127);
        evt.tick = Math.max(0L, tick);
        evt.bar = bar;
        evt.type = type;
        return evt;
    }

    private static TrackNoteInfo createTrackNote(
            String track, int channel, int program, int bar,
            int pitch, int velocity, long startTick, long durationTick,
            int eighths, double secondsPerTick) {
        TrackNoteInfo info = new TrackNoteInfo();
        info.track = track;
        info.channel = channel;
        info.program = program;
        info.bar = bar;
        info.pitch = pitch;
        info.noteName = pitch < 0 ? "Rest" : CinematicEngineCore.midiToNoteName(pitch);
        info.velocity = velocity;
        info.startTick = startTick;
        info.durationTick = durationTick;
        info.startBeat = round4((double) startTick / CinematicEngineCore.PPQ);
        info.durationBeats = round4((double) durationTick / CinematicEngineCore.PPQ);
        info.startSeconds = round4(startTick * secondsPerTick);
        info.durationSeconds = round4(durationTick * secondsPerTick);
        info.eighths = eighths;
        return info;
    }

    private static <E extends Enum<E>> E parseEnumOrDefault(String value, E fallback) {
        if (value == null || value.isBlank()) return fallback;
        try {
            @SuppressWarnings("unchecked")
            Class<E> cls = (Class<E>) fallback.getClass();
            return Enum.valueOf(cls, value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return fallback;
        }
    }

    private static int clamp(int n, int min, int max) {
        return Math.max(min, Math.min(max, n));
    }

    private static double round4(double v) {
        return Math.round(v * 10000.0) / 10000.0;
    }
}
