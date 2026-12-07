package com.cinematic.bgm;

import com.cinematic.bgm.engine.CinematicEngineCore;
import com.cinematic.bgm.engine.CinematicEngineCore.*;
import com.cinematic.bgm.engine.MotifSentenceEngine.SentenceFunction;
import com.cinematic.bgm.engine.OrchestrationIntelligenceEngine;
import com.cinematic.bgm.engine.OrchestrationIntelligenceEngine.*;
import org.junit.jupiter.api.Test;

import javax.sound.midi.MidiSystem;
import javax.sound.midi.Sequence;
import java.io.ByteArrayInputStream;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class Phase5OrchestrationContextTests {

    private EngineConfig configFor(String[] notes, String mood, int bars, String archetype) {
        EngineConfig cfg = new EngineConfig();
        cfg.notes = notes;
        cfg.bpm = 88;
        cfg.mood = mood;
        cfg.bars = bars;
        cfg.melodiesToGenerate = 1;
        cfg.motifEnabled = true;
        cfg.motifLength = 4;
        cfg.motifVariation = 2;
        cfg.addStrings = true;
        cfg.addCello = true;
        cfg.addPads = true;
        cfg.addBass = true;
        cfg.archetype = archetype;
        return cfg;
    }

    @Test
    void constructsImmutableBarOrchestrationStateWithSectionArchetypeAndHarmony() {
        String[] dDorian = {"D", "E", "F", "G", "A", "B", "C", "D", "E", "F", "G", "A"};

        for (ArrangementArchetype arch : ArrangementArchetype.values()) {
            EngineConfig cfg = configFor(dDorian, "EPIC", 16, arch.name());
            CinematicEngineCore engine = new CinematicEngineCore(cfg, 4100L + arch.ordinal());
            Composition comp = engine.compose();
            List<BarOrchestrationState> states = engine.buildBarStatesForComposition(comp);

            assertEquals(16, states.size());
            Set<SectionRole> seenRoles = EnumSet.noneOf(SectionRole.class);

            for (int b = 0; b < states.size(); b++) {
                BarOrchestrationState st = states.get(b);
                assertEquals(b, st.barIndex);
                assertEquals(b + 1, st.barNumber);
                assertEquals(16, st.totalBars);
                assertEquals(b == 15, st.finalBar);
                assertEquals(arch, st.archetype);
                assertNotNull(st.chord);
                assertNotNull(st.nextChord);
                assertNotNull(st.motifCell);
                assertNotNull(st.barPlan);
                assertEquals(comp.bars.get(b).size(), st.pianoLeadEvents.size());
                assertTrue(st.activation.pianoActive());
                assertTrue(st.pianoSoundingCount >= 1);
                seenRoles.add(st.sectionRole);

                // Collections on shared state must be immutable
                assertThrows(UnsupportedOperationException.class, () -> st.pianoLeadEvents.add(new NoteEvent(60, 2, 70)));
                assertThrows(UnsupportedOperationException.class, () -> st.scalePitchClasses.add(0));
            }
            assertEquals(EnumSet.allOf(SectionRole.class), seenRoles,
                "All 4 section roles should propagate into BarOrchestrationState for " + arch);
        }
    }

    @Test
    void trackBuildersOperateIndependentlyRegardlessOfExecutionOrder() {
        String[] aMinor = {"A", "B", "C", "D", "E", "F", "G", "A", "B", "C", "D", "E"};
        EngineConfig cfg = configFor(aMinor, "EMOTIONAL", 16, ArrangementArchetype.SYMPHONIC_SWELL.name());
        CinematicEngineCore engine = new CinematicEngineCore(cfg, 5201L);
        Composition comp = engine.compose();
        List<BarOrchestrationState> states = engine.buildBarStatesForComposition(comp);

        // Order A: Piano -> Strings -> Pad -> Bass -> Cello
        List<TrackNoteInfo> orderA = new ArrayList<>();
        // Order B: Bass -> Cello -> Pad -> Strings -> Piano (strictly reversed, no inter-track reads)
        Map<String, List<TrackNoteInfo>> byTrackB = new LinkedHashMap<>();
        byTrackB.put("piano", new ArrayList<>());
        byTrackB.put("strings", new ArrayList<>());
        byTrackB.put("pad", new ArrayList<>());
        byTrackB.put("bass", new ArrayList<>());
        byTrackB.put("cello", new ArrayList<>());

        int prevStr = -1;
        int[] prevStrSwell = null;
        int[] prevPad = null;
        int prevBass = -1;
        int prevCello = -1;

        int prevStrB = -1;
        int[] prevStrSwellB = null;
        int[] prevPadB = null;
        int prevBassB = -1;
        int prevCelloB = -1;

        for (BarOrchestrationState state : states) {
            orderA.addAll(OrchestrationIntelligenceEngine.buildPianoBar(state));
            var sA = OrchestrationIntelligenceEngine.buildStringsBar(state, prevStr, prevStrSwell);
            orderA.addAll(sA.notes());
            prevStr = sA.lastPitch();
            prevStrSwell = sA.lastSwellVoices();

            var pA = OrchestrationIntelligenceEngine.buildPadBar(state, prevPad);
            orderA.addAll(pA.notes());
            prevPad = pA.lastVoices();

            var bA = OrchestrationIntelligenceEngine.buildBassBar(state, prevBass);
            orderA.addAll(bA.notes());
            prevBass = bA.lastPitch();

            var cA = OrchestrationIntelligenceEngine.buildCelloBar(state, prevCello);
            orderA.addAll(cA.notes());
            prevCello = cA.lastPitch();

            // Reversed execution order per bar
            var bB = OrchestrationIntelligenceEngine.buildBassBar(state, prevBassB);
            byTrackB.get("bass").addAll(bB.notes());
            prevBassB = bB.lastPitch();

            var cB = OrchestrationIntelligenceEngine.buildCelloBar(state, prevCelloB);
            byTrackB.get("cello").addAll(cB.notes());
            prevCelloB = cB.lastPitch();

            var pB = OrchestrationIntelligenceEngine.buildPadBar(state, prevPadB);
            byTrackB.get("pad").addAll(pB.notes());
            prevPadB = pB.lastVoices();

            var sB = OrchestrationIntelligenceEngine.buildStringsBar(state, prevStrB, prevStrSwellB);
            byTrackB.get("strings").addAll(sB.notes());
            prevStrB = sB.lastPitch();
            prevStrSwellB = sB.lastSwellVoices();

            byTrackB.get("piano").addAll(OrchestrationIntelligenceEngine.buildPianoBar(state));
        }

        for (String track : List.of("piano", "strings", "cello", "pad", "bass")) {
            List<Integer> pitchesA = orderA.stream().filter(n -> track.equals(n.track)).map(n -> n.pitch).toList();
            List<Integer> pitchesB = byTrackB.get(track).stream().map(n -> n.pitch).toList();
            assertEquals(pitchesA, pitchesB, "Track " + track + " output must not depend on builder execution order");
        }
    }

    @Test
    void definesInstrumentRegisterPreferencesAllowsIntentionalOverlapAndAvoidsLowMidPileups() {
        InstrumentRegisterProfile profile = InstrumentRegisterProfile.defaults();

        assertEquals(0, profile.preferenceFor(InstrumentId.PIANO).channel());
        assertEquals(48, profile.preferenceFor(InstrumentId.STRINGS).program());
        assertEquals(42, profile.preferenceFor(InstrumentId.CELLO).program());
        assertEquals(89, profile.preferenceFor(InstrumentId.PAD).program());
        assertEquals(43, profile.preferenceFor(InstrumentId.BASS).program());

        DiatonicChord dm = new DiatonicChord(0, 2, 5, 9, ChordQuality.MINOR, "Dm", "i");

        // Intentional Climax octave doubling (D4 Piano + D5 Strings) is allowed and classified intentionally
        assertEquals(
            OverlapClassification.INTENTIONAL_OCTAVE_DOUBLING,
            InstrumentRegisterProfile.classifyOverlap(InstrumentId.PIANO, InstrumentId.STRINGS, 62, 74, SectionRole.CLIMAX, dm)
        );
        // Intentional harmonic chord reinforcement (F3 Cello + A3 Pad) is expressive layering, not collision
        assertEquals(
            OverlapClassification.EXPRESSIVE_CHORD_LAYERING,
            InstrumentRegisterProfile.classifyOverlap(InstrumentId.CELLO, InstrumentId.PAD, 53, 57, SectionRole.BUILDUP, dm)
        );
        // Low-mid 1..2 semitone rub below F3 between non-lead instruments IS flagged
        assertEquals(
            OverlapClassification.POTENTIAL_LOW_MID_CONGESTION,
            InstrumentRegisterProfile.classifyOverlap(InstrumentId.CELLO, InstrumentId.PAD, 48, 50, SectionRole.BUILDUP, dm)
        );

        // Verify generated Pad voices keep floor >= 50 when Bass+Cello+Pad overlap outside Climax
        String[] dDorian = {"D", "E", "F", "G", "A", "B", "C", "D", "E", "F", "G", "A"};
        EngineConfig cfg = configFor(dDorian, "EPIC", 16, ArrangementArchetype.SYMPHONIC_SWELL.name());
        CinematicEngineCore engine = new CinematicEngineCore(cfg, 7001L);
        Composition comp = engine.compose();
        List<BarOrchestrationState> states = engine.buildBarStatesForComposition(comp);
        ArrangementData arr = engine.buildArrangementData(comp);

        for (BarOrchestrationState st : states) {
            if (st.lowMidCongestionRisk) {
                EffectiveRegisterWindow padWin = st.registerWindowFor(InstrumentId.PAD);
                assertTrue(padWin.minMidi() >= 50, "Pad window should gently avoid Bass+Cello <D3 zone outside Climax");
                List<TrackNoteInfo> padBarNotes = arr.notes.stream()
                    .filter(n -> "pad".equals(n.track) && n.bar == st.barNumber && n.pitch >= 0).toList();
                assertTrue(padBarNotes.stream().allMatch(n -> n.pitch >= 50),
                    "Pad notes in lowMidCongestionRisk bar " + st.barNumber + " should stay >= 50, got "
                        + padBarNotes.stream().map(n -> n.pitch).toList());
            }
        }
    }

    @Test
    void orchestrationDeterminismAndStrictIsolationFromPhase51MelodyRng() {
        String[] phrygian = {"C#", "D", "E", "F#", "G#", "A", "B", "C#", "D", "E", "F#", "G#"};
        EngineConfig cfg = configFor(phrygian, "DARK", 16, ArrangementArchetype.AMBIENT_DRIFT.name());

        CinematicEngineCore e1 = new CinematicEngineCore(cfg, 5103L);
        CinematicEngineCore e2 = new CinematicEngineCore(cfg, 5103L);

        Composition c1 = e1.compose();
        Composition c2 = e2.compose();
        assertEquals(c1.orchestrationSeed, c2.orchestrationSeed);
        assertEquals(e1.leadSignature(c1), e2.leadSignature(c2));

        ArrangementData a1 = e1.buildArrangementData(c1);
        ArrangementData a2 = e2.buildArrangementData(c2);
        assertEquals(a1.notes.size(), a2.notes.size());
        for (int i = 0; i < a1.notes.size(); i++) {
            assertEquals(a1.notes.get(i).track, a2.notes.get(i).track);
            assertEquals(a1.notes.get(i).pitch, a2.notes.get(i).pitch);
            assertEquals(a1.notes.get(i).startTick, a2.notes.get(i).startTick);
            assertEquals(a1.notes.get(i).velocity, a2.notes.get(i).velocity);
        }

        // Changing orchestration RNG decisions or mode overrides must NEVER change Phase 5.1 melody RNG or c.bars
        CinematicEngineCore e3 = new CinematicEngineCore(cfg, 5103L);
        Composition c3 = e3.compose();
        String originalLeadSig = e3.leadSignature(c3);

        c3.orchestrationSeed = OrchestrationIntelligenceEngine.deriveOrchestrationSeed(999999L, 7L, "EPIC", 16, 2);
        c3.stringsMode = StringsMode.OCTAVE_DOUBLE.name();
        c3.celloMode = CelloMode.LYRICAL_STEP.name();
        c3.padMode = PadMode.CLOSE_TRIAD.name();
        c3.bassMode = BassMode.CADENTIAL_WALK.name();

        ArrangementData mutatedOrch = e3.buildArrangementData(c3);
        assertEquals(originalLeadSig, e3.leadSignature(c3),
            "Changing orchestration decisions must never alter Phase 5.1 lead melody");
        assertEquals(a1.bars.size(), mutatedOrch.bars.size());

        // Advancing trackRandom on InstrumentId multiple times never affects subsequent melody draws or sibling tracks
        List<BarOrchestrationState> states = e1.buildBarStatesForComposition(c1);
        BarOrchestrationState st0 = states.get(0);
        int pianoRollBefore = st0.trackRandom(InstrumentId.PIANO).nextInt(10000);
        Random celloRng = st0.trackRandom(InstrumentId.CELLO);
        for (int k = 0; k < 50; k++) celloRng.nextInt();
        int pianoRollAfter = st0.trackRandom(InstrumentId.PIANO).nextInt(10000);
        assertEquals(pianoRollBefore, pianoRollAfter);
    }

    @Test
    void preservesAll13ScaleFamiliesAndFiveTrackMidiMusicXmlExports() throws Exception {
        record ScaleEntry(ScaleType type, String[] notes) {}
        List<ScaleEntry> scales = List.of(
            new ScaleEntry(ScaleType.MAJOR, new String[]{"C", "D", "E", "F", "G", "A", "B", "C", "D", "E", "F", "G"}),
            new ScaleEntry(ScaleType.NATURAL_MINOR, new String[]{"A", "B", "C", "D", "E", "F", "G", "A", "B", "C", "D", "E"}),
            new ScaleEntry(ScaleType.HARMONIC_MINOR, new String[]{"E", "F#", "G", "A", "B", "C", "D#", "E", "F#", "G", "A", "B"}),
            new ScaleEntry(ScaleType.MELODIC_MINOR, new String[]{"A", "B", "C", "D", "E", "F#", "G#", "A", "B", "C", "D", "E"}),
            new ScaleEntry(ScaleType.DORIAN, new String[]{"D", "E", "F", "G", "A", "B", "C", "D", "E", "F", "G", "A"}),
            new ScaleEntry(ScaleType.PHRYGIAN, new String[]{"C#", "D", "E", "F#", "G#", "A", "B", "C#", "D", "E", "F#", "G#"}),
            new ScaleEntry(ScaleType.LYDIAN, new String[]{"F", "G", "A", "B", "C", "D", "E", "F", "G", "A", "B", "C"}),
            new ScaleEntry(ScaleType.MIXOLYDIAN, new String[]{"G", "A", "B", "C", "D", "E", "F", "G", "A", "B", "C", "D"}),
            new ScaleEntry(ScaleType.LOCRIAN, new String[]{"B", "C", "D", "E", "F", "G", "A", "B", "C", "D", "E", "F"}),
            new ScaleEntry(ScaleType.MAJOR_HEXATONIC, new String[]{"Bb", "C", "D", "F", "G", "A", "Bb", "C", "D", "F", "G", "A"}),
            new ScaleEntry(ScaleType.MAJOR_PENTATONIC, new String[]{"D", "E", "F#", "A", "B", "D", "E", "F#", "A", "B", "D", "E"}),
            new ScaleEntry(ScaleType.MINOR_PENTATONIC, new String[]{"F#", "A", "B", "C#", "E", "F#", "A", "B", "C#", "E", "F#", "A"}),
            new ScaleEntry(ScaleType.CUSTOM, new String[]{"C", "Db", "E", "F", "G", "Ab", "B", "C", "Db", "E", "F", "G"})
        );

        for (ScaleEntry entry : scales) {
            EngineConfig cfg = configFor(entry.notes(), "EMOTIONAL", 8, ArrangementArchetype.SYMPHONIC_SWELL.name());
            CinematicEngineCore engine = new CinematicEngineCore(cfg, 6500L + entry.type().ordinal());
            assertEquals(entry.type(), engine.getScaleType());

            Set<Integer> allowedPcs = new HashSet<>();
            for (String s : entry.notes()) allowedPcs.add(CinematicEngineCore.noteToPc(s));

            Composition comp = engine.compose();
            ArrangementData arr = engine.buildArrangementData(comp);

            Set<String> tracksPresent = new HashSet<>();
            for (TrackNoteInfo tn : arr.notes) {
                if (tn.pitch < 0) continue;
                tracksPresent.add(tn.track);
                assertTrue(allowedPcs.contains(Math.floorMod(tn.pitch, 12)),
                    "Track " + tn.track + " emitted out-of-scale pitch in " + entry.type());
            }
            assertEquals(Set.of("piano", "strings", "cello", "pad", "bass"), tracksPresent);

            byte[] midi = engine.writeMidiFromArrangement(arr);
            Sequence seq = MidiSystem.getSequence(new ByteArrayInputStream(midi));
            assertEquals(5, seq.getTracks().length);
            assertTrue(engine.writeMusicXmlToString(comp, entry.type().name()).contains("<measure number=\"8\">"));
        }
    }
}
