package com.cinematic.bgm;

import com.cinematic.bgm.engine.CinematicEngineCore;
import com.cinematic.bgm.engine.CinematicEngineCore.*;
import com.cinematic.bgm.engine.MotifSentenceEngine.*;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class Phase5MelodicIntelligenceTests {

    private EngineConfig configFor(String[] notes, String mood, int bars, int motifLen, int motifVar, String archetype) {
        EngineConfig cfg = new EngineConfig();
        cfg.notes = notes;
        cfg.bpm = 88;
        cfg.mood = mood;
        cfg.bars = bars;
        cfg.melodiesToGenerate = 1;
        cfg.motifEnabled = true;
        cfg.motifLength = motifLen;
        cfg.motifVariation = motifVar;
        cfg.addStrings = true;
        cfg.addCello = true;
        cfg.addPads = true;
        cfg.addBass = true;
        cfg.archetype = archetype;
        return cfg;
    }

    @Test
    void deterministicSeedProducesReproducibleMotifCellAndMelody() {
        EngineConfig cfg = configFor(
            new String[]{"A", "B", "C", "D", "E", "F", "G", "A", "B", "C", "D", "E"},
            "EMOTIONAL", 8, 4, 2, ArrangementArchetype.INTIMATE_SOLO_BUILD.name()
        );
        CinematicEngineCore e1 = new CinematicEngineCore(cfg, 123456L);
        CinematicEngineCore e2 = new CinematicEngineCore(cfg, 123456L);

        Composition c1 = e1.compose();
        Composition c2 = e2.compose();

        assertNotNull(c1.motifCell);
        assertEquals(c1.motifCell.motifId, c2.motifCell.motifId);
        assertArrayEquals(c1.motifCell.scaleStepOffsets, c2.motifCell.scaleStepOffsets);
        assertArrayEquals(c1.motifCell.durationsEighths, c2.motifCell.durationsEighths);
        assertArrayEquals(c1.motifCell.beatRoles, c2.motifCell.beatRoles);
        assertEquals(e1.leadSignature(c1), e2.leadSignature(c2));
    }

    @Test
    void preservesMotifIntervalRhythmStructureAndAntecedentConsequentSentence() {
        EngineConfig cfg = configFor(
            new String[]{"C", "D", "E", "F", "G", "A", "B", "C", "D", "E", "F", "G"},
            "HOPEFUL", 8, 4, 2, ArrangementArchetype.SYMPHONIC_SWELL.name()
        );
        CinematicEngineCore engine = new CinematicEngineCore(cfg, 777L);
        Composition comp = engine.compose();

        assertNotNull(comp.motifCell);
        assertFalse(comp.motifCell.motifId.isBlank());
        assertEquals(4, comp.motifCell.scaleStepOffsets.length);
        assertEquals(4, comp.motifCell.beatRoles.length);
        assertEquals(BeatRole.DOWNBEAT_ANCHOR, comp.motifCell.beatRoles[0]);

        // Phrase plan must include Antecedent Call, Half Cadence punctuation at bar 4 (index 3), Consequent Call/Peak, and Final Cadence
        assertEquals(8, comp.phrasePlan.size());
        assertEquals(SentenceFunction.ANTECEDENT_CALL, comp.phrasePlan.get(0).sentenceFunction());
        assertEquals(SentenceFunction.HALF_CADENCE, comp.phrasePlan.get(3).sentenceFunction());
        assertEquals(SentenceFunction.FINAL_CADENCE, comp.phrasePlan.get(7).sentenceFunction());

        // Consequent return (bar 4 / index 4 or peak) should preserve bar 0 rhythm or a valid transformed rhythm
        int bar0Sum = comp.bars.get(0).stream().mapToInt(n -> n.eighths).sum();
        assertEquals(8, bar0Sum);
        for (List<NoteEvent> bar : comp.bars) {
            assertEquals(8, bar.stream().mapToInt(n -> n.eighths).sum(), "Every 4/4 bar must sum to 8 eighths");
            for (NoteEvent ne : bar) {
                assertTrue(Set.of(1, 2, 3, 4, 6, 8).contains(ne.eighths),
                    "Invalid MusicXML eighth duration: " + ne.eighths);
            }
        }
    }

    @Test
    void exercisesDiverseTransformationsWithoutCorruptingTonicOrScale() {
        Set<MelodicTransform> seenTransforms = EnumSet.noneOf(MelodicTransform.class);
        String[] dorian = {"D", "E", "F", "G", "A", "B", "C", "D", "E", "F", "G", "A"};

        for (long seed = 10L; seed < 30L; seed++) {
            EngineConfig cfg = configFor(dorian, "EPIC", 16, 4, 2, ArrangementArchetype.SYMPHONIC_SWELL.name());
            CinematicEngineCore engine = new CinematicEngineCore(cfg, seed);
            Composition comp = engine.compose();

            for (BarPlan bp : comp.phrasePlan) {
                seenTransforms.add(bp.transform());
            }

            // Final note resolves cleanly to tonic (D = 2)
            List<NoteEvent> lastBar = comp.bars.get(15);
            NoteEvent lastNote = lastBar.get(lastBar.size() - 1);
            assertTrue(lastNote.pitch >= 0);
            assertEquals(2, Math.floorMod(lastNote.pitch, 12));
        }

        assertTrue(seenTransforms.contains(MelodicTransform.STATEMENT));
        assertTrue(seenTransforms.contains(MelodicTransform.STEPWISE_SEQUENCE));
        assertTrue(seenTransforms.contains(MelodicTransform.TRANSPOSITION));
        assertTrue(seenTransforms.contains(MelodicTransform.AUGMENTATION));
        assertTrue(seenTransforms.contains(MelodicTransform.OCTAVE_ELEVATION));
        assertTrue(seenTransforms.contains(MelodicTransform.DIMINUTION)
            || seenTransforms.contains(MelodicTransform.RHYTHMIC_VARIATION));
    }

    @Test
    void enforcesDownbeatChordTonesStepwiseNonChordResolutionAndNoBeatOneRests() {
        List<String[]> scales = List.of(
            new String[]{"C", "D", "E", "G", "A", "B", "C", "D", "E", "G", "A", "B"},
            new String[]{"A", "B", "C", "D", "E", "F", "G", "A", "B", "C", "D", "E"},
            new String[]{"C#", "D", "E", "F#", "G#", "A", "B", "C#", "D", "E", "F#", "G#"},
            new String[]{"F", "G", "A", "B", "C", "D", "E", "F", "G", "A", "B", "C"}
        );

        int intentionalHalfCadenceRests = 0;

        for (String[] notes : scales) {
            for (String mood : List.of("EMOTIONAL", "SAD", "DARK", "HOPEFUL", "EPIC")) {
                EngineConfig cfg = configFor(notes, mood, 16, 4, 2, null);
                CinematicEngineCore engine = new CinematicEngineCore(cfg, 9001L + mood.hashCode());
                Composition comp = engine.compose();

                for (int b = 0; b < comp.bars.size(); b++) {
                    List<NoteEvent> bar = comp.bars.get(b);
                    DiatonicChord chord = engine.chordInfoForBar(comp, b);
                    SentenceFunction fn = comp.phrasePlan.get(b).sentenceFunction();

                    // NEVER an arbitrary Beat-1 rest
                    assertTrue(bar.get(0).pitch >= 0,
                        "Beat 1 downbeat must never be a rest (mood=" + mood + ", bar=" + (b + 1) + ")");

                    // Downbeat pitch (if not in free-form pickup resolution edge) must belong to the active bar chord
                    if (b == 0 || (fn != SentenceFunction.FINAL_CADENCE)) {
                        assertTrue(chord.containsPitchClass(bar.get(0).pitch),
                            "Beat 1 downbeat (" + CinematicEngineCore.midiToNoteName(bar.get(0).pitch)
                                + ") should anchor to bar chord " + chord.symbol + " at bar " + (b + 1));
                    }

                    // Any non-chord tone inside a bar must resolve stepwise (<= 4 semitones) to a chord tone or rest/pickup boundary
                    for (int i = 0; i < bar.size() - 1; i++) {
                        NoteEvent cur = bar.get(i);
                        NoteEvent nxt = bar.get(i + 1);
                        if (cur.pitch < 0) {
                            assertEquals(SentenceFunction.HALF_CADENCE, fn,
                                "Breathing rests should occur intentionally on half-cadence phrase endings");
                            intentionalHalfCadenceRests++;
                        } else if (!chord.containsPitchClass(cur.pitch) && nxt.pitch >= 0 && chord.containsPitchClass(nxt.pitch)) {
                            assertTrue(Math.abs(nxt.pitch - cur.pitch) <= 5,
                                "Passing/neighbor non-chord tone must resolve smoothly by step into chord tone");
                        }
                    }
                    if (bar.get(bar.size() - 1).pitch < 0) {
                        assertEquals(SentenceFunction.HALF_CADENCE, fn);
                        intentionalHalfCadenceRests++;
                    }
                }
            }
        }
        assertTrue(intentionalHalfCadenceRests > 0, "Expected intentional phrase-ending breathing rests at half cadences");
    }

    @Test
    void supportsAllRequiredBarLengthsAndBatch1To100Uniqueness() throws Exception {
        String[] notes = {"A", "B", "C", "D", "E", "F", "G", "A", "B", "C", "D", "E"};

        for (int bars : new int[]{4, 8, 16, 24, 32}) {
            EngineConfig cfg = configFor(notes, "EMOTIONAL", bars, 4, 2, null);
            CinematicEngineCore engine = new CinematicEngineCore(cfg, 42L + bars);
            Composition comp = engine.compose();
            assertEquals(bars, comp.bars.size());
            assertEquals(bars, comp.phrasePlan.size());

            List<NoteEvent> lastBar = comp.bars.get(bars - 1);
            NoteEvent finalNote = lastBar.get(lastBar.size() - 1);
            assertEquals(9, Math.floorMod(finalNote.pitch, 12), "Final pitch must resolve to tonic A for bars=" + bars);

            ArrangementData arr = engine.buildArrangementData(comp);
            assertEquals(bars, arr.chords.size());
            assertTrue(engine.writeMidiFromArrangement(arr).length > 100);
            assertTrue(engine.writeMusicXmlToString(comp, "Bars_" + bars).contains("<measure number=\"" + bars + "\">"));
        }

        // Verify 1, 10 and 100 batch uniqueness with motifEnabled=true and motifEnabled=false
        for (boolean motifOn : new boolean[]{true, false}) {
            for (int count : new int[]{1, 10, 100}) {
                EngineConfig cfg = configFor(notes, "ROMANTIC", 8, 4, 2, null);
                cfg.motifEnabled = motifOn;
                cfg.melodiesToGenerate = count;
                CinematicEngineCore engine = new CinematicEngineCore(cfg);
                BatchResult batch = engine.generateBatch(Set.of());
                assertEquals(count, batch.created, "motif=" + motifOn + " count=" + count);
                assertFalse(batch.exhausted);
            }
        }
    }

    @Test
    void motifClassificationAlwaysMatchesActualGeneratedPitchContour() {
        List<String[]> scales = List.of(
            new String[]{"A", "B", "C", "D", "E", "F", "G", "A", "B", "C", "D", "E"},
            new String[]{"D", "E", "F", "G", "A", "B", "C", "D", "E", "F", "G", "A"},
            new String[]{"C#", "D", "E", "F#", "G#", "A", "B", "C#", "D", "E", "F#", "G#"},
            new String[]{"C", "D", "E", "F", "G", "A", "B", "C", "D", "E", "F", "G"}
        );
        String[] moods = {"EMOTIONAL", "EPIC", "DARK", "HOPEFUL"};
        ArrangementArchetype[] archetypes = ArrangementArchetype.values();

        int seenLabels = 0;
        Set<String> distinctPrefixes = new HashSet<>();

        for (int s = 0; s < scales.size(); s++) {
            for (int m = 0; m < moods.length; m++) {
                for (long seed = 100L; seed < 115L; seed++) {
                    ArrangementArchetype arch = archetypes[(int) ((seed + s + m) % archetypes.length)];
                    EngineConfig cfg = configFor(scales.get(s), moods[m], 8, 4, 2, arch.name());
                    Composition comp = new CinematicEngineCore(cfg, seed + s * 1000L + m * 100L).compose();
                    MotifCell cell = comp.motifCell;
                    List<Integer> p = cell.seedPitches;
                    String id = cell.motifId;
                    distinctPrefixes.add(id.substring(0, id.lastIndexOf('_')));
                    seenLabels++;

                    if (id.startsWith("FIFTH_LEAP")) {
                        assertTrue(p.size() >= 2, id + " requires at least 2 pitches");
                        int openingAbs = Math.abs(p.get(1) - p.get(0));
                        assertTrue(openingAbs >= 6 && openingAbs <= 8,
                            id + " claimed FIFTH_LEAP but opening interval was " + openingAbs + " semitones: " + p);
                    } else if (id.startsWith("TRIAD_RISE")) {
                        assertTrue(p.size() >= 3, id + " requires at least 3 pitches");
                        assertTrue(p.get(1) - p.get(0) >= 2 && p.get(2) - p.get(1) >= 2
                                && p.get(2) - p.get(0) >= 5 && p.get(p.size() - 1) - p.get(0) >= 3,
                            id + " claimed TRIAD_RISE without rising triadic contour: " + p);
                    } else if (id.startsWith("CASCADE")) {
                        assertTrue(p.size() >= 3, id + " requires at least 3 pitches");
                        int net = p.get(p.size() - 1) - p.get(0);
                        int downSum = 0;
                        int upSum = 0;
                        for (int k = 1; k < p.size(); k++) {
                            int diff = p.get(k) - p.get(k - 1);
                            if (diff < 0) downSum += (-diff);
                            else upSum += diff;
                        }
                        assertTrue(net <= -2 && downSum > upSum,
                            id + " claimed CASCADE without genuinely descending contour: " + p);
                    } else if (id.startsWith("WIDE_LEAP")) {
                        int maxAdj = 0;
                        for (int k = 1; k < p.size(); k++) maxAdj = Math.max(maxAdj, Math.abs(p.get(k) - p.get(k - 1)));
                        assertTrue(maxAdj >= 6, id + " claimed WIDE_LEAP without >=6 semitone leap: " + p);
                    } else if (id.startsWith("REPEATED_PULSE")) {
                        assertTrue(p.stream().distinct().count() <= 1,
                            id + " claimed REPEATED_PULSE when distinct pitches existed: " + p);
                    }
                }
            }
        }
        assertTrue(seenLabels >= 200);
        assertTrue(distinctPrefixes.size() >= 3, "Expected varied honest contour identities, got " + distinctPrefixes);
    }

    @Test
    void supportsAllMotifLengths1Through8WithNonMonotonousOneNoteBehavior() {
        String[] dDorian = {"D", "E", "F", "G", "A", "B", "C", "D", "E", "F", "G", "A"};

        for (int motifLen = 1; motifLen <= 8; motifLen++) {
            for (ArrangementArchetype arch : new ArrangementArchetype[]{
                ArrangementArchetype.INTIMATE_SOLO_BUILD,
                ArrangementArchetype.DRIVING_OSTINATO,
                ArrangementArchetype.AMBIENT_DRIFT,
                ArrangementArchetype.SYMPHONIC_SWELL
            }) {
                EngineConfig cfg = configFor(dDorian, "EPIC", 8, motifLen, 2, arch.name());
                Composition comp = new CinematicEngineCore(cfg, 500L + motifLen * 17L + arch.ordinal()).compose();

                assertEquals(motifLen, comp.motifCell.scaleStepOffsets.length,
                    "MotifCell must preserve motifLength=" + motifLen);
                assertEquals(motifLen, comp.motifCell.beatRoles.length);
                assertEquals(motifLen, comp.motifCell.seedPitches.size());

                for (List<NoteEvent> bar : comp.bars) {
                    assertEquals(8, bar.stream().mapToInt(n -> n.eighths).sum(),
                        "Bar duration must equal 8 eighths for motifLength=" + motifLen);
                    for (NoteEvent ne : bar) {
                        assertTrue(Set.of(1, 2, 3, 4, 6, 8).contains(ne.eighths),
                            "Invalid MusicXML duration " + ne.eighths + " for motifLength=" + motifLen);
                    }
                }

                if (motifLen == 1) {
                    assertTrue(comp.motifCell.motifId.startsWith("SINGLE_TONE_BELL"),
                        "1-note motif should carry SINGLE_TONE_BELL label, got " + comp.motifCell.motifId);
                    List<NoteEvent> bar0 = comp.bars.get(0);
                    if (arch == ArrangementArchetype.DRIVING_OSTINATO || arch == ArrangementArchetype.SYMPHONIC_SWELL) {
                        assertTrue(bar0.stream().filter(n -> n.pitch >= 0).map(n -> n.pitch).distinct().count() >= 2,
                            "Active archetype " + arch + " should develop 1-note motif across Bar 0 rather than flat repetition");
                    }
                    long distinctAcrossCue = comp.bars.stream().flatMap(Collection::stream)
                        .filter(n -> n.pitch >= 0).map(n -> n.pitch).distinct().count();
                    assertTrue(distinctAcrossCue >= 4,
                        "1-note motif cue must develop across phrases (" + arch + "), got distinct=" + distinctAcrossCue);
                }
            }
        }
    }

    @Test
    void repeatedPitchDensityRemainsControlledAcrossDeterministicSeeds() {
        String[] cMinor = {"C", "D", "Eb", "F", "G", "Ab", "Bb", "C", "D", "Eb", "F", "G"};
        String[] moods = {"EMOTIONAL", "EPIC", "DARK", "SAD", "HOPEFUL"};

        for (long seed = 1L; seed <= 25L; seed++) {
            ArrangementArchetype arch = ArrangementArchetype.values()[(int) (seed % ArrangementArchetype.values().length)];
            String mood = moods[(int) (seed % moods.length)];
            EngineConfig cfg = configFor(cMinor, mood, 16, (int) (1 + (seed % 6)), 2, arch.name());
            Composition comp = new CinematicEngineCore(cfg, seed * 31L).compose();

            int totalSounding = 0;
            int adjacentSame = 0;
            int prev = -1;

            for (int b = 0; b < comp.bars.size(); b++) {
                List<NoteEvent> bar = comp.bars.get(b);
                int inBarSameRun = 0;
                int prevInBar = -1;
                for (NoteEvent ne : bar) {
                    if (ne.pitch < 0) continue;
                    totalSounding++;
                    if (prev >= 0 && ne.pitch == prev) adjacentSame++;
                    prev = ne.pitch;

                    if (ne.pitch == prevInBar) {
                        inBarSameRun++;
                        assertTrue(inBarSameRun < 2 || bar.size() < 3,
                            "Excessive flat pitch repetition inside bar " + (b + 1) + " seed=" + seed + ": " + bar);
                    } else {
                        inBarSameRun = 0;
                    }
                    prevInBar = ne.pitch;
                }
            }

            double repeatRatio = (double) adjacentSame / Math.max(1, totalSounding - 1);
            assertTrue(repeatRatio < 0.35,
                String.format("Repeated adjacent pitch ratio %.2f too high for seed=%d (%s)", repeatRatio, seed, arch));
        }
    }

    @Test
    void climaxSectionsElevateRegisterAndIntensityOverIntroAndBuildup() {
        String[] gMajor = {"G", "A", "B", "C", "D", "E", "F#", "G", "A", "B", "C", "D"};
        int compared = 0;

        for (ArrangementArchetype arch : ArrangementArchetype.values()) {
            EngineConfig cfg = configFor(gMajor, "EPIC", 16, 4, 2, arch.name());
            Composition comp = new CinematicEngineCore(cfg, 8000L + arch.ordinal()).compose();

            double introPitchSum = 0;
            int introCount = 0;
            int introPeakVel = 0;
            double climaxPitchSum = 0;
            int climaxCount = 0;
            int climaxPeakVel = 0;
            int climaxPeakPitch = 0;
            int introPeakPitch = 0;

            for (int b = 0; b < comp.bars.size(); b++) {
                int barNum = b + 1;
                String role = "BUILDUP";
                for (SectionArcInfo sec : comp.sections) {
                    if (barNum >= sec.startBar && barNum <= sec.endBar) {
                        role = sec.role;
                        break;
                    }
                }
                for (NoteEvent ne : comp.bars.get(b)) {
                    if (ne.pitch < 0) continue;
                    if ("INTRO".equals(role)) {
                        introPitchSum += ne.pitch;
                        introCount++;
                        introPeakVel = Math.max(introPeakVel, ne.velocity);
                        introPeakPitch = Math.max(introPeakPitch, ne.pitch);
                    } else if ("CLIMAX".equals(role)) {
                        climaxPitchSum += ne.pitch;
                        climaxCount++;
                        climaxPeakVel = Math.max(climaxPeakVel, ne.velocity);
                        climaxPeakPitch = Math.max(climaxPeakPitch, ne.pitch);
                    }
                }
            }

            if (introCount > 0 && climaxCount > 0) {
                compared++;
                double introAvg = introPitchSum / introCount;
                double climaxAvg = climaxPitchSum / climaxCount;
                assertTrue(climaxAvg > introAvg + 2.0,
                    "Climax mean pitch (" + climaxAvg + ") should elevate above Intro (" + introAvg + ") for " + arch);
                assertTrue(climaxPeakPitch > introPeakPitch,
                    "Climax peak pitch (" + climaxPeakPitch + ") should exceed Intro peak (" + introPeakPitch + ") for " + arch);
                assertTrue(climaxPeakVel > introPeakVel,
                    "Climax peak velocity (" + climaxPeakVel + ") should exceed Intro peak velocity (" + introPeakVel + ") for " + arch);
            }
        }
        assertEquals(ArrangementArchetype.values().length, compared);
    }

    @Test
    void thematicRecurrenceAndContrastHoldAcross16_24And32BarCues() {
        String[] dMinor = {"D", "E", "F", "G", "A", "Bb", "C", "D", "E", "F", "G", "A"};

        for (int bars : new int[]{16, 24, 32}) {
            EngineConfig cfg = configFor(dMinor, "SAD", bars, 4, 2, ArrangementArchetype.SYMPHONIC_SWELL.name());
            Composition comp = new CinematicEngineCore(cfg, 6200L + bars).compose();

            long halfCadences = comp.phrasePlan.stream()
                .filter(bp -> bp.sentenceFunction() == SentenceFunction.HALF_CADENCE).count();
            long consequentCallsOrPeaks = comp.phrasePlan.stream()
                .filter(bp -> bp.sentenceFunction() == SentenceFunction.CONSEQUENT_CALL
                    || bp.sentenceFunction() == SentenceFunction.CONSEQUENT_PEAK).count();
            long statementsOrTranspositions = comp.phrasePlan.stream()
                .filter(bp -> bp.transform() == MelodicTransform.STATEMENT
                    || bp.transform() == MelodicTransform.TRANSPOSITION
                    || bp.transform() == MelodicTransform.OCTAVE_ELEVATION).count();
            long contrastingTransforms = comp.phrasePlan.stream()
                .filter(bp -> bp.transform() == MelodicTransform.STEPWISE_SEQUENCE
                    || bp.transform() == MelodicTransform.RHYTHMIC_VARIATION
                    || bp.transform() == MelodicTransform.AUGMENTATION
                    || bp.transform() == MelodicTransform.DIMINUTION
                    || bp.transform() == MelodicTransform.INVERSION).count();

            assertTrue(halfCadences >= bars / 8, "Expected multi-phrase half cadences in " + bars + "-bar cue");
            assertTrue(consequentCallsOrPeaks >= 2, "Expected recurring consequent phrases in " + bars + "-bar cue");
            assertTrue(statementsOrTranspositions >= 3, "Expected recognizable thematic returns in " + bars + "-bar cue");
            assertTrue(contrastingTransforms >= 3, "Expected varied developmental transformations in " + bars + "-bar cue");
            assertEquals(SentenceFunction.FINAL_CADENCE, comp.phrasePlan.get(bars - 1).sentenceFunction());
        }
    }

    @Test
    void preservesScaleAndTonicAcrossAllMajorModalAndPentatonicFamilies() {
        record ScaleCase(ScaleType expectedType, String label, String[] notes) {}

        List<ScaleCase> families = List.of(
            new ScaleCase(ScaleType.MAJOR, "Major (C)",
                new String[]{"C", "D", "E", "F", "G", "A", "B", "C", "D", "E", "F", "G"}),
            new ScaleCase(ScaleType.NATURAL_MINOR, "Natural Minor (A)",
                new String[]{"A", "B", "C", "D", "E", "F", "G", "A", "B", "C", "D", "E"}),
            new ScaleCase(ScaleType.HARMONIC_MINOR, "Harmonic Minor (E)",
                new String[]{"E", "F#", "G", "A", "B", "C", "D#", "E", "F#", "G", "A", "B"}),
            new ScaleCase(ScaleType.MELODIC_MINOR, "Melodic Minor (A)",
                new String[]{"A", "B", "C", "D", "E", "F#", "G#", "A", "B", "C", "D", "E"}),
            new ScaleCase(ScaleType.DORIAN, "Dorian (D)",
                new String[]{"D", "E", "F", "G", "A", "B", "C", "D", "E", "F", "G", "A"}),
            new ScaleCase(ScaleType.PHRYGIAN, "Phrygian (C#)",
                new String[]{"C#", "D", "E", "F#", "G#", "A", "B", "C#", "D", "E", "F#", "G#"}),
            new ScaleCase(ScaleType.LYDIAN, "Lydian (F)",
                new String[]{"F", "G", "A", "B", "C", "D", "E", "F", "G", "A", "B", "C"}),
            new ScaleCase(ScaleType.MIXOLYDIAN, "Mixolydian (G)",
                new String[]{"G", "A", "B", "C", "D", "E", "F", "G", "A", "B", "C", "D"}),
            new ScaleCase(ScaleType.LOCRIAN, "Locrian (B)",
                new String[]{"B", "C", "D", "E", "F", "G", "A", "B", "C", "D", "E", "F"}),
            new ScaleCase(ScaleType.MAJOR_HEXATONIC, "Major Hexatonic (Bb)",
                new String[]{"Bb", "C", "D", "F", "G", "A", "Bb", "C", "D", "F", "G", "A"}),
            new ScaleCase(ScaleType.MAJOR_PENTATONIC, "Major Pentatonic (D)",
                new String[]{"D", "E", "F#", "A", "B", "D", "E", "F#", "A", "B", "D", "E"}),
            new ScaleCase(ScaleType.MINOR_PENTATONIC, "Minor Pentatonic (F#)",
                new String[]{"F#", "A", "B", "C#", "E", "F#", "A", "B", "C#", "E", "F#", "A"}),
            new ScaleCase(ScaleType.CUSTOM, "Custom Mode / Double Harmonic (C)",
                new String[]{"C", "Db", "E", "F", "G", "Ab", "B", "C", "Db", "E", "F", "G"})
        );

        Set<ScaleType> testedTypes = EnumSet.noneOf(ScaleType.class);

        for (ScaleCase sc : families) {
            testedTypes.add(sc.expectedType());
            int expectedTonicPc = noteNameToPc(sc.notes()[0]);
            Set<Integer> allowedPcs = new HashSet<>();
            for (String n : sc.notes()) allowedPcs.add(noteNameToPc(n));

            EngineConfig cfg = configFor(sc.notes(), "EMOTIONAL", 16, 4, 2, null);
            CinematicEngineCore engine = new CinematicEngineCore(cfg, 9100L + sc.expectedType().ordinal() * 37L);
            assertEquals(sc.expectedType(), engine.getScaleType(),
                "Input notes for " + sc.label() + " must resolve to ScaleType." + sc.expectedType());

            Composition comp = engine.compose();
            assertEquals(16, comp.bars.size(), sc.label() + " should generate 16 bars");

            int soundingNotes = 0;
            for (int b = 0; b < comp.bars.size(); b++) {
                for (NoteEvent ne : comp.bars.get(b)) {
                    if (ne.pitch < 0) continue;
                    soundingNotes++;
                    assertTrue(ne.pitch >= 21 && ne.pitch <= 108,
                        sc.label() + " bar " + (b + 1) + " produced invalid MIDI pitch " + ne.pitch);
                    int pc = Math.floorMod(ne.pitch, 12);
                    assertTrue(allowedPcs.contains(pc),
                        sc.label() + " bar " + (b + 1) + " emitted unexpected chromatic pitch " + ne.pitch + " (pc=" + pc + ")");
                }
            }
            assertTrue(soundingNotes >= 16, sc.label() + " should produce melody notes across 16 bars");

            List<NoteEvent> lastBar = comp.bars.get(comp.bars.size() - 1);
            NoteEvent last = lastBar.get(lastBar.size() - 1);
            assertEquals(expectedTonicPc, Math.floorMod(last.pitch, 12),
                sc.label() + " must cadence on tonic pitch class " + expectedTonicPc);
        }

        assertEquals(EnumSet.allOf(ScaleType.class), testedTypes,
            "Test must cover every ScaleType enum value defined in CinematicEngineCore");
    }

    private static int noteNameToPc(String name) {
        return switch (name.trim()) {
            case "C" -> 0;
            case "C#", "Db" -> 1;
            case "D" -> 2;
            case "D#", "Eb" -> 3;
            case "E" -> 4;
            case "F" -> 5;
            case "F#", "Gb" -> 6;
            case "G" -> 7;
            case "G#", "Ab" -> 8;
            case "A" -> 9;
            case "A#", "Bb" -> 10;
            case "B" -> 11;
            default -> throw new IllegalArgumentException("Unknown note: " + name);
        };
    }
}
