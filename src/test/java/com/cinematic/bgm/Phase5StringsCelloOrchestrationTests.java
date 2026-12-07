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

class Phase5StringsCelloOrchestrationTests {

    private EngineConfig configFor(String[] notes, String mood, int bpm, int bars, String archetype) {
        EngineConfig cfg = new EngineConfig();
        cfg.notes = notes;
        cfg.bpm = bpm;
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
    void stringsMaintainRhythmicIndependenceFromPianoOutsideSustainedSwell() {
        String[] dDorian = {"D", "E", "F", "G", "A", "B", "C", "D", "E", "F", "G", "A"};

        for (ArrangementArchetype arch : List.of(
            ArrangementArchetype.INTIMATE_SOLO_BUILD,
            ArrangementArchetype.DRIVING_OSTINATO,
            ArrangementArchetype.CALL_AND_RESPONSE
        )) {
            EngineConfig cfg = configFor(dDorian, "EPIC", 88, 16, arch.name());
            CinematicEngineCore core = new CinematicEngineCore(cfg, 6300L + arch.ordinal());
            Composition comp = core.compose();
            ArrangementData arr = core.buildArrangementData(comp);

            // Compare both pure onset overlap (outside sustained swell) AND exact rhythm event duplication (startTick + duration)
            Set<Long> rhOnsets = new HashSet<>();
            Set<String> rhTickDurKeys = new HashSet<>();
            Map<Integer, Integer> rhCountByBar = new HashMap<>();
            long curTick = 0L;
            int barIdx = 0;
            for (List<NoteEvent> bar : comp.bars) {
                barIdx++;
                int cnt = 0;
                for (NoteEvent rh : bar) {
                    if (rh.pitch >= 0) {
                        rhOnsets.add(curTick);
                        rhTickDurKeys.add(curTick + ":" + rh.eighths);
                        cnt++;
                    }
                    curTick += rh.eighths * (long) CinematicEngineCore.EIGHTH;
                }
                rhCountByBar.put(barIdx, cnt);
            }

            List<TrackNoteInfo> strings = arr.notes.stream()
                .filter(n -> "strings".equals(n.track) && n.pitch >= 0).toList();
            assertFalse(strings.isEmpty(), arch + " should emit active strings");

            long exactEventCopies = strings.stream()
                .filter(n -> rhTickDurKeys.contains(n.startTick + ":" + n.eighths))
                .count();
            double copyRatio = (double) exactEventCopies / strings.size();
            assertTrue(copyRatio < 0.35,
                arch + " strings must not duplicate Piano RH rhythm events (copyRatio=" + copyRatio + ")");

            if (!StringsMode.SUSTAINED_SWELL.name().equals(comp.stringsMode)) {
                Set<Long> strOnsets = new HashSet<>();
                for (TrackNoteInfo sn : strings) {
                    strOnsets.add(sn.startTick);
                }
                Set<Long> activeBarRhOnsets = new HashSet<>();
                Set<Integer> activeStrBars = new HashSet<>();
                for (TrackNoteInfo sn : strings) activeStrBars.add(sn.bar);
                long barStartTickCursor = 0L;
                for (int b = 0; b < comp.bars.size(); b++) {
                    for (NoteEvent rh : comp.bars.get(b)) {
                        if (rh.pitch >= 0 && activeStrBars.contains(b + 1)) {
                            activeBarRhOnsets.add(barStartTickCursor);
                        }
                        barStartTickCursor += rh.eighths * (long) CinematicEngineCore.EIGHTH;
                    }
                }
                long inter = strOnsets.stream().filter(activeBarRhOnsets::contains).count();
                Set<Long> union = new HashSet<>(strOnsets);
                union.addAll(activeBarRhOnsets);
                double jaccard = union.isEmpty() ? 0.0 : (double) inter / union.size();
                assertTrue(jaccard < 0.65,
                    arch + " strings outside SUSTAINED_SWELL must have independent onset timing (jaccard=" + jaccard + ")");
            } else {
                // Even in SUSTAINED_SWELL mode, Strings hold longer sustained harmonies than active multi-note Piano bars
                assertTrue(strings.stream().anyMatch(n -> n.eighths >= 6),
                    arch + " sustained swell strings should hold dotted-half/whole harmonies");
            }

            // Slow-attack SoundFont safety: Strings must not be flooded with 1-eighth note spam
            long fastEighthStrings = strings.stream().filter(n -> n.eighths == 1).count();
            assertEquals(0L, fastEighthStrings,
                arch + " should keep Strings bowable (>= quarter notes), found " + fastEighthStrings + " eighth notes");
        }
    }

    @Test
    void stringsAdaptOrchestrationStyleAcrossArchetypesAndSections() {
        String[] aMinor = {"A", "B", "C", "D", "E", "F", "G", "A", "B", "C", "D", "E"};
        Map<ArrangementArchetype, Set<StringsPhraseStyle>> stylesByArch = new EnumMap<>(ArrangementArchetype.class);

        for (ArrangementArchetype arch : ArrangementArchetype.values()) {
            EngineConfig cfg = configFor(aMinor, "EPIC", 92, 16, arch.name());
            CinematicEngineCore core = new CinematicEngineCore(cfg, 7400L + arch.ordinal());
            Composition comp = core.compose();
            List<BarOrchestrationState> states = core.buildBarStatesForComposition(comp);

            Set<StringsPhraseStyle> seen = EnumSet.noneOf(StringsPhraseStyle.class);
            for (BarOrchestrationState st : states) {
                if (st.activation.stringsActive()) {
                    seen.add(OrchestrationIntelligenceEngine.selectStringsPhraseStyle(st, st.trackRandom(InstrumentId.STRINGS)));
                }
            }
            stylesByArch.put(arch, seen);
            assertFalse(seen.isEmpty());
        }

        assertTrue(stylesByArch.get(ArrangementArchetype.DRIVING_OSTINATO).contains(StringsPhraseStyle.OSTINATO_PULSE));
        assertTrue(stylesByArch.get(ArrangementArchetype.CALL_AND_RESPONSE).contains(StringsPhraseStyle.PHRASE_RESPONSE));
        assertEquals(Set.of(StringsPhraseStyle.SUSTAINED_BED), stylesByArch.get(ArrangementArchetype.AMBIENT_DRIFT));
        assertTrue(stylesByArch.get(ArrangementArchetype.INTIMATE_SOLO_BUILD).contains(StringsPhraseStyle.DELAYED_SWELL));
    }

    @Test
    void celloReactsToPianoContourHalfCadenceRestsAndSelectiveRests() {
        String[] cMinor = {"C", "D", "Eb", "F", "G", "Ab", "Bb", "C", "D", "Eb", "F", "G"};

        int contraryMovesObserved = 0;
        int halfCadenceFillsObserved = 0;
        int delayedRestEntriesObserved = 0;
        int totalCelloNotes = 0;
        int exactOctaveCopyCount = 0;

        for (long seed = 100L; seed < 112L; seed++) {
            ArrangementArchetype arch = (seed % 2 == 0)
                ? ArrangementArchetype.INTIMATE_SOLO_BUILD
                : ArrangementArchetype.SYMPHONIC_SWELL;
            EngineConfig cfg = configFor(cMinor, "EMOTIONAL", 84, 16, arch.name());
            CinematicEngineCore core = new CinematicEngineCore(cfg, seed);
            Composition comp = core.compose();
            List<BarOrchestrationState> states = core.buildBarStatesForComposition(comp);

            int prevCello = -1;
            for (BarOrchestrationState st : states) {
                if (!st.activation.celloActive()) continue;
                CelloPhraseStyle style = OrchestrationIntelligenceEngine.selectCelloPhraseStyle(
                    st, st.trackRandom(InstrumentId.CELLO));
                CelloBarResult res = OrchestrationIntelligenceEngine.buildCelloBar(st, prevCello);
                prevCello = res.lastPitch();

                List<TrackNoteInfo> celloNotes = res.notes();
                totalCelloNotes += celloNotes.size();

                if (style == CelloPhraseStyle.CONTRARY_COUNTERLINE && celloNotes.size() >= 2 && Math.abs(st.pianoSlopeSemitones) >= 2) {
                    int celloDelta = celloNotes.get(celloNotes.size() - 1).pitch - celloNotes.get(0).pitch;
                    if (Integer.signum(celloDelta) == -Integer.signum(st.pianoSlopeSemitones)) {
                        contraryMovesObserved++;
                    }
                }
                if (style == CelloPhraseStyle.HALF_CADENCE_FILL) {
                    // Cello enters at/inside the Piano Beat 3..4 breathing space
                    boolean hasPickupInRest = celloNotes.stream().anyMatch(n -> n.startTick > st.barStartTick);
                    assertTrue(hasPickupInRest, "HALF_CADENCE_FILL should emit response note during Piano breath");
                    halfCadenceFillsObserved++;
                }
                if (style == CelloPhraseStyle.REST_AND_ENTER) {
                    assertTrue(celloNotes.get(0).startTick > st.barStartTick,
                        "REST_AND_ENTER should leave Beat-1 space before entering");
                    delayedRestEntriesObserved++;
                }
                if (celloNotes.size() == st.pianoSoundingCount && celloNotes.size() >= 3) {
                    boolean allOctaveDown = true;
                    for (int k = 0; k < celloNotes.size(); k++) {
                        if (k >= st.pianoLeadEvents.size()
                                || Math.abs(st.pianoLeadEvents.get(k).pitch - celloNotes.get(k).pitch) != 12) {
                            allOctaveDown = false;
                            break;
                        }
                    }
                    if (allOctaveDown) exactOctaveCopyCount++;
                }
            }
        }

        assertTrue(contraryMovesObserved >= 4, "Expected genuine contrary-motion cello bars, got " + contraryMovesObserved);
        assertTrue(halfCadenceFillsObserved >= 6, "Expected half-cadence cello response fills, got " + halfCadenceFillsObserved);
        assertTrue(delayedRestEntriesObserved >= 2, "Expected selective delayed cello entries, got " + delayedRestEntriesObserved);
        assertTrue(totalCelloNotes > 50);
        assertEquals(0, exactOctaveCopyCount, "Cello must not replicate Piano melody in parallel octaves");
    }

    @Test
    void registerCoordinationAndPianoPreservationUnderStringsCelloChanges() {
        String[] dDorian = {"D", "E", "F", "G", "A", "B", "C", "D", "E", "F", "G", "A"};
        EngineConfig cfg = configFor(dDorian, "EPIC", 92, 16, ArrangementArchetype.SYMPHONIC_SWELL.name());
        CinematicEngineCore core = new CinematicEngineCore(cfg, 8801L);
        Composition comp = core.compose();
        List<BarOrchestrationState> states = core.buildBarStatesForComposition(comp);

        // 1. Piano RH & LH remain identical regardless of Strings/Cello calls
        List<TrackNoteInfo> pianoBefore = new ArrayList<>();
        int prevAnchor = -1;
        for (BarOrchestrationState st : states) {
            var res = OrchestrationIntelligenceEngine.buildPianoBarWithCarry(st, prevAnchor);
            pianoBefore.addAll(res.notes());
            prevAnchor = res.lastLhAnchor();
        }

        // Advance Strings & Cello RNG repeatedly without affecting Piano or Phase 5.1 RH
        for (BarOrchestrationState st : states) {
            st.trackRandom(InstrumentId.STRINGS).nextInt(100);
            st.trackRandom(InstrumentId.CELLO).nextInt(100);
        }

        List<TrackNoteInfo> pianoAfter = new ArrayList<>();
        prevAnchor = -1;
        for (BarOrchestrationState st : states) {
            var res = OrchestrationIntelligenceEngine.buildPianoBarWithCarry(st, prevAnchor);
            pianoAfter.addAll(res.notes());
            prevAnchor = res.lastLhAnchor();
        }
        assertEquals(pianoBefore.size(), pianoAfter.size());
        for (int i = 0; i < pianoBefore.size(); i++) {
            assertEquals(pianoBefore.get(i).pitch, pianoAfter.get(i).pitch);
            assertEquals(pianoBefore.get(i).startTick, pianoAfter.get(i).startTick);
            assertEquals(pianoBefore.get(i).velocity, pianoAfter.get(i).velocity);
        }

        // 2. Cello occupies melodic tenor register when Contrabass anchors below, while Strings stay supportive 60..91
        ArrangementData arr = core.buildArrangementData(comp);
        List<TrackNoteInfo> celloWhenBass = arr.notes.stream()
            .filter(n -> "cello".equals(n.track) && n.pitch >= 0).toList();
        assertTrue(celloWhenBass.stream().allMatch(n -> n.pitch >= 45 && n.pitch <= 67));
        assertTrue(celloWhenBass.stream().mapToInt(n -> n.pitch).average().orElse(0) >= 51.0,
            "Cello should sing comfortably above deep bass fundamentals");

        List<TrackNoteInfo> strNotes = arr.notes.stream()
            .filter(n -> "strings".equals(n.track) && n.pitch >= 0).toList();
        assertTrue(strNotes.stream().allMatch(n -> n.pitch >= 60 && n.pitch <= 91));
    }

    @Test
    void preservesAll13ScalesWithFiveTrackMidiAndMusicXmlCompatibility() throws Exception {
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
            EngineConfig cfg = configFor(entry.notes(), "EPIC", 88, 16, ArrangementArchetype.SYMPHONIC_SWELL.name());
            CinematicEngineCore core = new CinematicEngineCore(cfg, 8400L + entry.type().ordinal());
            assertEquals(entry.type(), core.getScaleType());

            Set<Integer> allowedPcs = new HashSet<>();
            for (String s : entry.notes()) allowedPcs.add(CinematicEngineCore.noteToPc(s));

            Composition comp = core.compose();
            ArrangementData arr = core.buildArrangementData(comp);

            Set<String> activeTracks = new HashSet<>();
            for (TrackNoteInfo tn : arr.notes) {
                if (tn.pitch < 0) continue;
                activeTracks.add(tn.track);
                assertTrue(allowedPcs.contains(Math.floorMod(tn.pitch, 12)),
                    entry.type() + " track " + tn.track + " emitted chromatic note " + tn.pitch);
            }
            assertEquals(Set.of("piano", "strings", "cello", "pad", "bass"), activeTracks);

            byte[] midi = core.writeMidiFromArrangement(arr);
            Sequence seq = MidiSystem.getSequence(new ByteArrayInputStream(midi));
            assertEquals(5, seq.getTracks().length);
            assertTrue(core.writeMusicXmlToString(comp, entry.type().name()).contains("<measure number=\"16\">"));
        }
    }

    @Test
    void selectiveOctaveDoubleNeverEmitsIsolatedEighthsOrOverlapsAcrossSymphonicClimax() {
        String[] dDorian = {"D", "E", "F", "G", "A", "B", "C", "D", "E", "F", "G", "A"};

        // Case 1: Synthetic Climax bars testing adjacent 1e, isolated 1e before note, isolated 1e before rest, and trailing 1e
        EngineConfig baseCfg = configFor(dDorian, "EPIC", 92, 8, ArrangementArchetype.SYMPHONIC_SWELL.name());
        CinematicEngineCore core = new CinematicEngineCore(baseCfg, 5239L);
        Composition synthetic = core.compose();
        synthetic.stringsMode = StringsMode.OCTAVE_DOUBLE.name();

        // Find Climax bar index in 8-bar cue and replace ONLY Climax bar with adversarial 1-eighth patterns
        int climaxBarIdx = -1;
        for (int b = 0; b < synthetic.bars.size(); b++) {
            int barNum = b + 1;
            for (SectionArcInfo sec : synthetic.sections) {
                if (barNum >= sec.startBar && barNum <= sec.endBar && "CLIMAX".equals(sec.role)) {
                    climaxBarIdx = b;
                    break;
                }
            }
            if (climaxBarIdx >= 0) break;
        }
        assertTrue(climaxBarIdx >= 0);

        // Bar pattern: 3e note + 1e isolated (followed by 2e note -> must be skipped!) + 2e note + 1e + 1e (coalesced -> 2e)
        synthetic.bars.set(climaxBarIdx, List.of(
            new NoteEvent(62, 3, 98),
            new NoteEvent(64, 1, 90), // isolated 1e followed immediately by 2e note
            new NoteEvent(65, 2, 102),
            new NoteEvent(67, 1, 95),
            new NoteEvent(69, 1, 96)  // adjacent 1e+1e pair -> coalesced into 2e
        ));
        BarOrchestrationState st1 = core.buildBarStatesForComposition(synthetic).get(climaxBarIdx);
        StringsBarResult res1 = OrchestrationIntelligenceEngine.buildStringsBar(st1, -1, null);
        assertEquals(3, res1.notes().size(), "Expected 3e + skipped isolated 1e + 2e + coalesced 2e = 3 notes");
        assertTrue(res1.notes().stream().allMatch(n -> n.eighths >= 2), "Strings must never emit 1-eighth notes");
        for (int i = 1; i < res1.notes().size(); i++) {
            TrackNoteInfo prev = res1.notes().get(i - 1);
            TrackNoteInfo cur = res1.notes().get(i);
            assertTrue(prev.startTick + prev.durationTick <= cur.startTick,
                "Adjacent Strings notes must never overlap in time");
        }

        // Pattern B: isolated 1e followed by 1e rest + 2e note + 3e note + trailing isolated 1e (must skip trailing 1e!)
        synthetic.bars.set(climaxBarIdx, List.of(
            new NoteEvent(62, 1, 98), // isolated 1e before rest -> extends to 2e cleanly
            new NoteEvent(-1, 1, 0),  // rest
            new NoteEvent(65, 2, 100),
            new NoteEvent(67, 3, 104),
            new NoteEvent(69, 1, 92)  // trailing isolated 1e -> omitted safely
        ));
        BarOrchestrationState st2 = core.buildBarStatesForComposition(synthetic).get(climaxBarIdx);
        StringsBarResult res2 = OrchestrationIntelligenceEngine.buildStringsBar(st2, -1, null);
        assertEquals(3, res2.notes().size(), "Expected extended 2e + 2e + 3e (omitting trailing isolated 1e)");
        assertTrue(res2.notes().stream().allMatch(n -> n.eighths >= 2));
        for (int i = 1; i < res2.notes().size(); i++) {
            TrackNoteInfo prev = res2.notes().get(i - 1);
            TrackNoteInfo cur = res2.notes().get(i);
            assertTrue(prev.startTick + prev.durationTick <= cur.startTick,
                "Extended 1e into rest must end strictly before subsequent note onset");
        }

        // Case 2: Multiple real SYMPHONIC_SWELL Climax cues across deterministic seeds
        for (long seed = 5230L; seed < 5260L; seed++) {
            CinematicEngineCore eng = new CinematicEngineCore(baseCfg, seed);
            Composition comp = eng.compose();
            comp.stringsMode = StringsMode.OCTAVE_DOUBLE.name();
            ArrangementData arr = eng.buildArrangementData(comp);
            List<TrackNoteInfo> allStr = arr.notes.stream()
                .filter(n -> "strings".equals(n.track) && n.pitch >= 0)
                .sorted(Comparator.comparingLong((TrackNoteInfo n) -> n.startTick).thenComparingInt(n -> n.pitch))
                .toList();
            assertTrue(allStr.stream().allMatch(n -> n.eighths >= 2),
                "SYMPHONIC_SWELL seed=" + seed + " emitted short <2e Strings note");
        }
    }
}
