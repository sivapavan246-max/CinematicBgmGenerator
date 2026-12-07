package com.cinematic.bgm;

import com.cinematic.bgm.engine.CinematicEngineCore;
import com.cinematic.bgm.engine.CinematicEngineCore.*;
import com.cinematic.bgm.engine.OrchestrationIntelligenceEngine;
import com.cinematic.bgm.engine.OrchestrationIntelligenceEngine.*;
import org.junit.jupiter.api.Test;

import javax.sound.midi.MidiEvent;
import javax.sound.midi.MidiSystem;
import javax.sound.midi.Sequence;
import javax.sound.midi.ShortMessage;
import javax.sound.midi.Track;
import java.io.ByteArrayInputStream;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class Phase5PianoLeftHandTests {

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
    void generatesComplementaryLeftHandAcrossAllFiveArchetypesPreservingRhMelody() {
        String[] dDorian = {"D", "E", "F", "G", "A", "B", "C", "D", "E", "F", "G", "A"};

        for (ArrangementArchetype arch : ArrangementArchetype.values()) {
            EngineConfig cfg = configFor(dDorian, "EMOTIONAL", 88, 16, arch.name());
            CinematicEngineCore engine = new CinematicEngineCore(cfg, 6200L + arch.ordinal());
            Composition comp = engine.compose();
            ArrangementData arr = engine.buildArrangementData(comp);

            long rhSoundingCount = comp.bars.stream().flatMap(Collection::stream).filter(n -> n.pitch >= 0).count();
            List<TrackNoteInfo> pianoSounding = arr.notes.stream()
                .filter(n -> "piano".equals(n.track) && n.pitch >= 0).toList();

            assertTrue(pianoSounding.size() > rhSoundingCount,
                arch + " must emit left-hand accompaniment notes beyond RH count (" + rhSoundingCount + "), got " + pianoSounding.size());

            // Verify every single RH NoteEvent from Phase 5.1 is faithfully present in piano track at exact bar & pitch
            int barIdx = 0;
            for (List<NoteEvent> bar : comp.bars) {
                barIdx++;
                int bNum = barIdx;
                long tick = (bNum - 1L) * 4L * CinematicEngineCore.PPQ;
                for (NoteEvent rh : bar) {
                    if (rh.pitch >= 0) {
                        long expectedTick = tick;
                        assertTrue(pianoSounding.stream().anyMatch(n ->
                            n.bar == bNum && n.startTick == expectedTick && n.pitch == rh.pitch && n.velocity == rh.velocity),
                            arch + " lost Phase 5.1 RH note at bar " + bNum + " tick " + expectedTick);
                    }
                    tick += rh.eighths * (long) CinematicEngineCore.EIGHTH;
                }
            }
        }
    }

    @Test
    void adaptsAccompanimentDensityArticulationAndDialogueToArchetypeAndTempo() {
        String[] aMinor = {"A", "B", "C", "D", "E", "F", "G", "A", "B", "C", "D", "E"};

        // Compare DRIVING_OSTINATO vs AMBIENT_DRIFT vs CALL_AND_RESPONSE
        CinematicEngineCore drivingCore = new CinematicEngineCore(
            configFor(aMinor, "EPIC", 92, 16, ArrangementArchetype.DRIVING_OSTINATO.name()), 5501L);
        ArrangementData driving = drivingCore.buildArrangementData(drivingCore.compose());

        CinematicEngineCore ambientCore = new CinematicEngineCore(
            configFor(aMinor, "DARK", 74, 16, ArrangementArchetype.AMBIENT_DRIFT.name()), 5502L);
        ArrangementData ambient = ambientCore.buildArrangementData(ambientCore.compose());

        long drivingPianoCount = driving.notes.stream().filter(n -> "piano".equals(n.track) && n.pitch >= 0).count();
        long ambientPianoCount = ambient.notes.stream().filter(n -> "piano".equals(n.track) && n.pitch >= 0).count();
        assertTrue(drivingPianoCount > ambientPianoCount + 25,
            "DRIVING_OSTINATO piano texture (" + drivingPianoCount + ") should be much denser than AMBIENT_DRIFT (" + ambientPianoCount + ")");

        // Verify fast tempo DRIVING_OSTINATO prefers clean quarter-note subdivisions over rapid eighth clutter
        CinematicEngineCore fastDrivingCore = new CinematicEngineCore(
            configFor(aMinor, "EPIC", 128, 8, ArrangementArchetype.DRIVING_OSTINATO.name()), 5503L);
        Composition fastComp = fastDrivingCore.compose();
        List<BarOrchestrationState> fastStates = fastDrivingCore.buildBarStatesForComposition(fastComp);
        PianoBarResult fastBar2 = OrchestrationIntelligenceEngine.buildPianoBarWithCarry(fastStates.get(1), -1);
        assertEquals(PianoAccompanimentStyle.OSTINATO_PULSE, fastBar2.style());
        // No 1-eighth rapid LH clutter at 128 BPM
        assertTrue(fastBar2.notes().stream().noneMatch(n -> n.pitch < 60 && n.eighths == 1),
            "High-tempo ostinato LH should use clean quarter+ pulses without dense eighth low-end churn");

        // Verify CALL_AND_RESPONSE leaves space (TACET_BREATH) on odd dialogue response bars outside Climax
        CinematicEngineCore callRespCore = new CinematicEngineCore(
            configFor(aMinor, "EMOTIONAL", 88, 16, ArrangementArchetype.CALL_AND_RESPONSE.name()), 5504L);
        Composition crComp = callRespCore.compose();
        List<BarOrchestrationState> crStates = callRespCore.buildBarStatesForComposition(crComp);
        long tacetResponseBars = crStates.stream()
            .filter(st -> !st.finalBar && st.sectionRole != SectionRole.CLIMAX && st.barIndex % 2 == 1)
            .filter(st -> OrchestrationIntelligenceEngine.selectPianoAccompanimentStyle(st, st.trackRandom(InstrumentId.PIANO))
                == PianoAccompanimentStyle.TACET_BREATH)
            .count();
        assertTrue(tacetResponseBars >= 2, "CALL_AND_RESPONSE should create LH breathing space on response bars");
    }

    @Test
    void enforcesRegisterSeparationVoiceLimitsAndAntiMudSpacing() {
        String[] fLydian = {"F", "G", "A", "B", "C", "D", "E", "F", "G", "A", "B", "C"};

        for (ArrangementArchetype arch : ArrangementArchetype.values()) {
            EngineConfig cfg = configFor(fLydian, "EPIC", 88, 16, arch.name());
            CinematicEngineCore engine = new CinematicEngineCore(cfg, 8100L + arch.ordinal());
            Composition comp = engine.compose();
            List<BarOrchestrationState> states = engine.buildBarStatesForComposition(comp);

            int prevAnchor = -1;
            for (BarOrchestrationState st : states) {
                PianoBarResult res = OrchestrationIntelligenceEngine.buildPianoBarWithCarry(st, prevAnchor);
                prevAnchor = res.lastLhAnchor();

                // Build exact RH pitch ranges per tick inside this bar
                List<TrackNoteInfo> barRh = OrchestrationIntelligenceEngine.buildPianoBar(st).stream()
                    .filter(n -> n.pitch >= 0).toList();
                // Separate purely RH vs LH using comp.bars exact startTicks & pitches
                List<long[]> rhIntervals = new ArrayList<>();
                long t = st.barStartTick;
                int rhVelSum = 0;
                int rhCount = 0;
                for (NoteEvent ne : st.pianoLeadEvents) {
                    long dur = ne.eighths * (long) CinematicEngineCore.EIGHTH;
                    if (ne.pitch >= 0) {
                        rhIntervals.add(new long[]{t, t + dur, ne.pitch});
                        rhVelSum += ne.velocity;
                        rhCount++;
                    }
                    t += dur;
                }
                double avgRhVel = rhCount > 0 ? (double) rhVelSum / rhCount : 80.0;

                // Identify LH notes (those matching LH characteristics: startTick + pitch not matching exact RH event)
                List<TrackNoteInfo> sounding = res.notes().stream().filter(n -> n.pitch >= 0).toList();

                // Check max simultaneous polyphony across entire bar beats (at most 4 total piano voices)
                for (long checkTick = st.barStartTick; checkTick < st.barStartTick + st.barDurationTick; checkTick += CinematicEngineCore.EIGHTH / 2) {
                    long ct = checkTick;
                    List<TrackNoteInfo> activeAtTick = sounding.stream()
                        .filter(n -> n.startTick <= ct && (n.startTick + n.durationTick) > ct)
                        .toList();
                    assertTrue(activeAtTick.size() <= 4,
                        arch + " bar " + st.barNumber + " exceeded max playable simultaneous Piano voices (4): " + activeAtTick.size());

                    // Check no narrow low-register mud (<48 with spacing 1..4 semitones)
                    List<Integer> lowMidi = activeAtTick.stream().map(n -> n.pitch).filter(p -> p < 48).sorted().toList();
                    for (int k = 1; k < lowMidi.size(); k++) {
                        int gap = lowMidi.get(k) - lowMidi.get(k - 1);
                        assertTrue(gap >= 5 || gap == 0,
                            arch + " bar " + st.barNumber + " created narrow low-register interval (" + gap + " semis): " + lowMidi);
                    }
                }

                // Check LH velocity hierarchy remains calmer than RH melody
                for (TrackNoteInfo n : sounding) {
                    boolean isRh = rhIntervals.stream().anyMatch(iv -> iv[0] == n.startTick && iv[2] == n.pitch);
                    if (!isRh) {
                        assertTrue(n.pitch >= 36 && n.pitch <= 64, "LH pitch out of piano LH range: " + n.pitch);
                        assertTrue(n.velocity <= Math.max(45, (int) Math.ceil(avgRhVel)),
                            "LH accompaniment velocity (" + n.velocity + ") should not overpower RH melody (" + avgRhVel + ")");
                    }
                }
            }
        }
    }

    @Test
    void deterministicOutputAndLeftHandNeverAltersRightHandMelody() {
        String[] gMix = {"G", "A", "B", "C", "D", "E", "F", "G", "A", "B", "C", "D"};
        EngineConfig cfg = configFor(gMix, "HOPEFUL", 90, 16, ArrangementArchetype.INTIMATE_SOLO_BUILD.name());

        CinematicEngineCore e1 = new CinematicEngineCore(cfg, 9911L);
        CinematicEngineCore e2 = new CinematicEngineCore(cfg, 9911L);
        Composition c1 = e1.compose();
        Composition c2 = e2.compose();

        ArrangementData a1 = e1.buildArrangementData(c1);
        ArrangementData a2 = e2.buildArrangementData(c2);

        List<TrackNoteInfo> p1 = a1.notes.stream().filter(n -> "piano".equals(n.track)).toList();
        List<TrackNoteInfo> p2 = a2.notes.stream().filter(n -> "piano".equals(n.track)).toList();
        assertEquals(p1.size(), p2.size());
        for (int i = 0; i < p1.size(); i++) {
            assertEquals(p1.get(i).pitch, p2.get(i).pitch);
            assertEquals(p1.get(i).startTick, p2.get(i).startTick);
            assertEquals(p1.get(i).durationTick, p2.get(i).durationTick);
            assertEquals(p1.get(i).velocity, p2.get(i).velocity);
        }

        // Changing orchestration seed alters Piano LH accompaniment WITHOUT affecting c.bars RH melody
        String originalLeadSig = e1.leadSignature(c1);
        c1.orchestrationSeed = OrchestrationIntelligenceEngine.deriveOrchestrationSeed(44444L, 5L, "EPIC", 16, 1);
        e1.buildArrangementData(c1);
        assertEquals(originalLeadSig, e1.leadSignature(c1), "LH orchestration must never modify RH melody");
    }

    @Test
    void preservesAll13ScalesWithValidMidiPolyphonyAndMusicXmlExports() throws Exception {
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
            EngineConfig cfg = configFor(entry.notes(), "EMOTIONAL", 84, 8, ArrangementArchetype.INTIMATE_SOLO_BUILD.name());
            CinematicEngineCore engine = new CinematicEngineCore(cfg, 7300L + entry.type().ordinal());
            assertEquals(entry.type(), engine.getScaleType());

            Set<Integer> allowedPcs = new HashSet<>();
            for (String s : entry.notes()) allowedPcs.add(CinematicEngineCore.noteToPc(s));

            Composition comp = engine.compose();
            ArrangementData arr = engine.buildArrangementData(comp);
            long rhCount = comp.bars.stream().flatMap(Collection::stream).filter(n -> n.pitch >= 0).count();

            for (TrackNoteInfo tn : arr.notes) {
                if (tn.pitch < 0) continue;
                assertTrue(allowedPcs.contains(Math.floorMod(tn.pitch, 12)),
                    entry.type() + " emitted out-of-scale note " + tn.pitch + " on track " + tn.track);
            }

            // MIDI Format 1 keeps 5 tracks and exports both RH + LH on track 0 (channel 0)
            byte[] midiBytes = engine.writeMidiFromArrangement(arr);
            Sequence seq = MidiSystem.getSequence(new ByteArrayInputStream(midiBytes));
            assertEquals(5, seq.getTracks().length);

            Track pianoTrack = seq.getTracks()[0];
            int midiPianoNoteOns = 0;
            for (int i = 0; i < pianoTrack.size(); i++) {
                MidiEvent ev = pianoTrack.get(i);
                if (ev.getMessage() instanceof ShortMessage sm && sm.getCommand() == ShortMessage.NOTE_ON && sm.getData2() > 0) {
                    midiPianoNoteOns++;
                }
            }
            assertTrue(midiPianoNoteOns > rhCount,
                entry.type() + " MIDI Piano track must export both RH (" + rhCount + ") and LH notes, got " + midiPianoNoteOns);

            String xml = engine.writeMusicXmlToString(comp, entry.type().name());
            assertTrue(xml.contains("<measure number=\"8\">"));
        }
    }
}
