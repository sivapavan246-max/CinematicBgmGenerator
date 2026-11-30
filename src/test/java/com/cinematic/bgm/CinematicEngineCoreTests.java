package com.cinematic.bgm;

import com.cinematic.bgm.engine.CinematicEngineCore;
import com.cinematic.bgm.engine.CinematicEngineCore.*;
import org.junit.jupiter.api.Test;

import javax.sound.midi.*;
import java.io.ByteArrayInputStream;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class CinematicEngineCoreTests {

    @Test
    void defaultConfigSets100Compositions() {
        EngineConfig defaults = new EngineConfig();
        assertEquals(100, defaults.melodiesToGenerate);
    }

    @Test
    void generatesFiveTracksValidMidiAndMusicXml() throws Exception {
        EngineConfig config = new EngineConfig();
        config.notes = new String[]{"C","D","E","G","A","B","C","D","E","G","A","B"};
        config.bpm = 82;
        config.mood = "EMOTIONAL";
        config.melodiesToGenerate = 2;
        config.bars = 8;
        config.motifEnabled = true;
        config.motifLength = 4;
        config.motifVariation = 2;
        config.addStrings = true;
        config.addCello = true;
        config.addPads = true;
        config.addBass = true;

        CinematicEngineCore engine = new CinematicEngineCore(config);
        BatchResult batch = engine.generateBatch(Set.of());

        assertEquals(2, batch.created);
        Composition c = batch.compositions.get(0);
        assertEquals(8, c.bars.size());
        assertFalse(c.motif.isEmpty());
        assertTrue(c.motif.size() <= 4);

        ArrangementData arrangement = engine.buildArrangementData(c);
        assertTrue(arrangement.notes.stream().anyMatch(n -> n.track.equals("piano")));
        assertTrue(arrangement.notes.stream().anyMatch(n -> n.track.equals("strings")));
        assertTrue(arrangement.notes.stream().anyMatch(n -> n.track.equals("cello")));
        assertTrue(arrangement.notes.stream().anyMatch(n -> n.track.equals("pad")));
        assertTrue(arrangement.notes.stream().anyMatch(n -> n.track.equals("bass")));

        byte[] midiBytes = engine.writeMidiToBytes(c);
        Sequence seq = MidiSystem.getSequence(new ByteArrayInputStream(midiBytes));
        assertEquals(5, seq.getTracks().length);

        String xml = engine.writeMusicXmlToString(c, "Cinematic_00001");
        assertTrue(xml.contains("<score-partwise version=\"4.0\">"));
        assertTrue(xml.contains("<work-title>Cinematic_00001</work-title>"));
        assertTrue(xml.contains("<measure number=\"8\">"));
    }

    @Test
    void generates1And10And100UniqueCompositionsWithConstraintsAndVariation() throws Exception {
        String[] scaleNotes = {"D", "E", "F", "G", "A", "B", "C", "D", "E", "F", "G", "A"};
        Set<Integer> allowedPitchClasses = Set.of(2, 4, 5, 7, 9, 11, 0); // D E F G A B C
        int tonicPc = 2; // D

        for (int count : new int[]{1, 10, 100}) {
            EngineConfig config = new EngineConfig();
            config.notes = scaleNotes;
            config.bpm = 96;
            config.mood = "DARK";
            config.melodiesToGenerate = count;
            config.bars = 8;
            config.motifEnabled = true;
            config.motifLength = 4;
            config.motifVariation = 2;
            config.addStrings = true;
            config.addCello = false; // deliberately disabled
            config.addPads = true;
            config.addBass = true;

            CinematicEngineCore engine = new CinematicEngineCore(config);
            List<Integer> progressCounts = new ArrayList<>();
            BatchResult batch = engine.generateBatch(Set.of(), (created, requested, comp) -> {
                assertEquals(count, requested);
                progressCounts.add(created);
            });

            assertEquals(count, batch.created, "Expected full batch for count=" + count);
            assertFalse(batch.exhausted);
            assertEquals(count, progressCounts.size());
            assertEquals(count, progressCounts.get(progressCounts.size() - 1));

            Set<String> fingerprints = new HashSet<>();
            Set<String> leadSignatures = new HashSet<>();
            Set<String> rhythmSignatures = new HashSet<>();
            Set<Integer> progressionIndices = new HashSet<>();
            Set<String> orchProfiles = new HashSet<>();

            for (Composition c : batch.compositions) {
                assertTrue(fingerprints.add(c.fingerprint), "Duplicate fingerprint in batch of " + count);
                assertTrue(leadSignatures.add(engine.leadSignature(c)), "Duplicate lead melody in batch of " + count);
                assertEquals(8, c.bars.size());
                assertEquals(4, c.motif.size());

                // Verify rhythmic sum per bar == 8 eighths and ending resolves on tonic
                StringBuilder rSig = new StringBuilder();
                for (int b = 0; b < c.bars.size(); b++) {
                    List<NoteEvent> bar = c.bars.get(b);
                    int eighthsSum = bar.stream().mapToInt(e -> e.eighths).sum();
                    assertEquals(8, eighthsSum, "Bar " + (b + 1) + " must sum to 8 eighths");
                    for (NoteEvent e : bar) {
                        rSig.append(e.eighths).append(',');
                        if (e.pitch >= 0) {
                            assertTrue(allowedPitchClasses.contains(Math.floorMod(e.pitch, 12)));
                        }
                    }
                    rSig.append('|');
                }
                rhythmSignatures.add(rSig.toString());

                List<NoteEvent> lastBar = c.bars.get(c.bars.size() - 1);
                NoteEvent lastNote = lastBar.get(lastBar.size() - 1);
                assertTrue(lastNote.pitch >= 0, "Final note must not be a rest");
                assertEquals(tonicPc, Math.floorMod(lastNote.pitch, 12), "Final note must resolve on tonic");

                ArrangementData arr = engine.buildArrangementData(c);
                assertEquals(32.0, arr.totalBeats, 0.001);
                assertEquals(20.0, arr.durationSeconds, 0.01);
                assertTrue(arr.notes.stream().anyMatch(n -> "piano".equals(n.track)));
                assertTrue(arr.notes.stream().anyMatch(n -> "strings".equals(n.track)));
                assertFalse(arr.notes.stream().anyMatch(n -> "cello".equals(n.track)), "Disabled cello track must have 0 notes");
                assertTrue(arr.notes.stream().anyMatch(n -> "pad".equals(n.track)));
                assertTrue(arr.notes.stream().anyMatch(n -> "bass".equals(n.track)));

                for (TrackNoteInfo n : arr.notes) {
                    if (n.pitch >= 0) {
                        assertTrue(allowedPitchClasses.contains(Math.floorMod(n.pitch, 12)),
                            "Track " + n.track + " emitted pitch outside user's scale: " + n.noteName);
                    }
                }

                progressionIndices.add(c.progressionIndex);
                orchProfiles.add(c.stringsMode + "|" + c.padMode + "|" + c.bassMode);

                // Verify MIDI export honors disabled track (channel 2 = cello has no NOTE_ON)
                byte[] midiBytes = engine.writeMidiToBytes(c);
                Sequence seq = MidiSystem.getSequence(new ByteArrayInputStream(midiBytes));
                assertEquals(5, seq.getTracks().length);
                Track celloTrack = seq.getTracks()[2];
                for (int i = 0; i < celloTrack.size(); i++) {
                    MidiMessage msg = celloTrack.get(i).getMessage();
                    if (msg instanceof ShortMessage sm) {
                        assertNotEquals(ShortMessage.NOTE_ON, sm.getCommand());
                    }
                }
            }

            if (count == 100) {
                assertTrue(rhythmSignatures.size() > 20, "Expected rich rhythmic variety across 100 cues");
                assertTrue(progressionIndices.size() > 1, "Expected chord progression variation across 100 cues");
                assertTrue(orchProfiles.size() > 5, "Expected orchestration variation across 100 cues");
            }
        }
    }

    @Test
    void rejectsInvalidInputParameters() {
        EngineConfig badNotes = new EngineConfig();
        badNotes.notes = new String[]{"C","D","E"};
        assertThrows(IllegalArgumentException.class, () -> new CinematicEngineCore(badNotes));

        EngineConfig lowVariety = new EngineConfig();
        lowVariety.notes = new String[]{"C","C","C","D","D","D","E","E","E","C","D","E"};
        assertThrows(IllegalArgumentException.class, () -> new CinematicEngineCore(lowVariety));

        EngineConfig badBpm = new EngineConfig();
        badBpm.notes = new String[]{"C","D","E","G","A","B","C","D","E","G","A","B"};
        badBpm.bpm = 250;
        assertThrows(IllegalArgumentException.class, () -> new CinematicEngineCore(badBpm));

        EngineConfig countTooLow = new EngineConfig();
        countTooLow.notes = new String[]{"C","D","E","G","A","B","C","D","E","G","A","B"};
        countTooLow.melodiesToGenerate = 0;
        assertThrows(IllegalArgumentException.class, () -> new CinematicEngineCore(countTooLow));

        EngineConfig countTooHigh = new EngineConfig();
        countTooHigh.notes = new String[]{"C","D","E","G","A","B","C","D","E","G","A","B"};
        countTooHigh.melodiesToGenerate = 101;
        assertThrows(IllegalArgumentException.class, () -> new CinematicEngineCore(countTooHigh));
    }
}
