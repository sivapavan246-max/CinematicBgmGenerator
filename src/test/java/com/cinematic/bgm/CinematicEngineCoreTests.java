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
        assertEquals("C", arrangement.tonicNoteName);
        assertEquals("Major Hexatonic", arrangement.scaleName);

        byte[] midiBytes = engine.writeMidiToBytes(c);
        Sequence seq = MidiSystem.getSequence(new ByteArrayInputStream(midiBytes));
        assertEquals(5, seq.getTracks().length);

        String xml = engine.writeMusicXmlToString(c, "Cinematic_00001");
        assertTrue(xml.contains("<score-partwise version=\"4.0\">"));
        assertTrue(xml.contains("<work-title>Cinematic_00001</work-title>"));
        assertTrue(xml.contains("<measure number=\"8\">"));
    }

    @Test
    void supportsAllScalePresetsWithCorrectTonicDiatonicChordsAndResolution() {
        record PresetExpectation(
            String name,
            String notes,
            int expectedTonicPc,
            ScaleType expectedScale,
            String expectedTonicSymbol,
            ChordQuality expectedTonicQuality,
            Map<String, ChordQuality> expectedDegreeChords
        ) {}

        List<PresetExpectation> presets = List.of(
            new PresetExpectation(
                "Engine Default",
                "C D E G A B C D E G A B",
                0,
                ScaleType.MAJOR_HEXATONIC,
                "C",
                ChordQuality.MAJOR,
                Map.of("C", ChordQuality.MAJOR, "Dsus4", ChordQuality.SUS4, "Em", ChordQuality.MINOR, "G", ChordQuality.MAJOR, "Am", ChordQuality.MINOR)
            ),
            new PresetExpectation(
                "A Minor",
                "A B C D E F G A B C D E",
                9,
                ScaleType.NATURAL_MINOR,
                "Am",
                ChordQuality.MINOR,
                Map.of("Am", ChordQuality.MINOR, "Bdim", ChordQuality.DIMINISHED, "C", ChordQuality.MAJOR, "Dm", ChordQuality.MINOR, "Em", ChordQuality.MINOR, "F", ChordQuality.MAJOR, "G", ChordQuality.MAJOR)
            ),
            new PresetExpectation(
                "D Dorian",
                "D E F G A B C D E F G A",
                2,
                ScaleType.DORIAN,
                "Dm",
                ChordQuality.MINOR,
                Map.of("Dm", ChordQuality.MINOR, "Em", ChordQuality.MINOR, "F", ChordQuality.MAJOR, "G", ChordQuality.MAJOR, "Am", ChordQuality.MINOR, "Bdim", ChordQuality.DIMINISHED, "C", ChordQuality.MAJOR)
            ),
            new PresetExpectation(
                "C# Phrygian",
                "C# D E F# G# A B C# D E F# G#",
                1,
                ScaleType.PHRYGIAN,
                "C#m",
                ChordQuality.MINOR,
                Map.of("C#m", ChordQuality.MINOR, "D", ChordQuality.MAJOR, "E", ChordQuality.MAJOR, "F#m", ChordQuality.MINOR, "G#dim", ChordQuality.DIMINISHED, "A", ChordQuality.MAJOR, "Bm", ChordQuality.MINOR)
            ),
            new PresetExpectation(
                "F Lydian",
                "F G A B C D E F G A B C",
                5,
                ScaleType.LYDIAN,
                "F",
                ChordQuality.MAJOR,
                Map.of("F", ChordQuality.MAJOR, "G", ChordQuality.MAJOR, "Am", ChordQuality.MINOR, "Bdim", ChordQuality.DIMINISHED, "C", ChordQuality.MAJOR, "Dm", ChordQuality.MINOR, "Em", ChordQuality.MINOR)
            )
        );

        for (PresetExpectation preset : presets) {
            EngineConfig config = new EngineConfig();
            config.notes = preset.notes().split("\\s+");
            config.bpm = 84;
            config.mood = "EMOTIONAL";
            config.melodiesToGenerate = 20;
            config.bars = 8;
            config.motifEnabled = true;
            config.motifLength = 4;
            config.motifVariation = 2;

            CinematicEngineCore engine = new CinematicEngineCore(config);
            assertEquals(preset.expectedTonicPc(), engine.getTonic(), preset.name() + " tonic");
            assertEquals(preset.expectedScale(), engine.getScaleType(), preset.name() + " scale type");

            DiatonicChord[] chords = engine.getScaleChords();
            assertEquals(preset.expectedTonicSymbol(), chords[0].symbol, preset.name() + " tonic chord symbol");
            assertEquals(preset.expectedTonicQuality(), chords[0].quality, preset.name() + " tonic chord quality");

            Map<String, ChordQuality> actualMap = new HashMap<>();
            for (DiatonicChord ch : chords) {
                actualMap.put(ch.symbol, ch.quality);
            }
            preset.expectedDegreeChords().forEach((sym, qual) -> {
                assertTrue(actualMap.containsKey(sym), preset.name() + " missing chord " + sym + " (got " + actualMap.keySet() + ")");
                assertEquals(qual, actualMap.get(sym), preset.name() + " quality mismatch for " + sym);
            });

            BatchResult batch = engine.generateBatch(Set.of());
            assertEquals(20, batch.created, preset.name() + " should generate 20 unique compositions");
            assertFalse(batch.exhausted);

            Set<String> progressionPatterns = new HashSet<>();
            for (Composition comp : batch.compositions) {
                ArrangementData arr = engine.buildArrangementData(comp);
                assertEquals(8, arr.chords.size());

                // Final bar must resolve to the tonic chord and tonic melody pitch
                BarChordInfo finalChord = arr.chords.get(arr.chords.size() - 1);
                assertEquals(preset.expectedTonicSymbol(), finalChord.chordSymbol,
                    preset.name() + " final chord must resolve to tonic");
                assertEquals(preset.expectedTonicPc(), finalChord.pitchClasses.get(0));

                List<NoteEvent> lastBar = comp.bars.get(comp.bars.size() - 1);
                NoteEvent finalNote = lastBar.get(lastBar.size() - 1);
                assertEquals(preset.expectedTonicPc(), Math.floorMod(finalNote.pitch, 12),
                    preset.name() + " final melody note must resolve to tonic");

                // Final bass note must also resolve to tonic root
                List<TrackNoteInfo> finalBass = arr.notes.stream()
                    .filter(n -> "bass".equals(n.track) && n.bar == 8)
                    .toList();
                assertFalse(finalBass.isEmpty());
                assertEquals(preset.expectedTonicPc(), Math.floorMod(finalBass.get(finalBass.size() - 1).pitch, 12),
                    preset.name() + " final bass must resolve to tonic");

                StringBuilder progSig = new StringBuilder();
                for (BarChordInfo bc : arr.chords) {
                    progSig.append(bc.chordSymbol).append('-');
                }
                progressionPatterns.add(progSig.toString());

                // Verify smooth voice leading on pad chords between consecutive bars
                verifySmoothPadVoiceLeading(arr, 8, preset.name(), comp.padMode);
            }

            assertTrue(progressionPatterns.size() >= 3,
                preset.name() + " should generate varied harmonic progressions across 20 compositions");
        }
    }

    @Test
    void recognizesHarmonicMinorAugmentedAndDiminishedChords() {
        EngineConfig config = new EngineConfig();
        config.notes = new String[]{"A", "B", "C", "D", "E", "F", "G#", "A", "B", "C", "D", "E"};
        config.melodiesToGenerate = 5;
        config.bars = 8;

        CinematicEngineCore engine = new CinematicEngineCore(config);
        assertEquals(9, engine.getTonic());
        assertEquals(ScaleType.HARMONIC_MINOR, engine.getScaleType());

        Map<String, ChordQuality> bySymbol = new HashMap<>();
        for (DiatonicChord ch : engine.getScaleChords()) {
            bySymbol.put(ch.symbol, ch.quality);
        }
        assertEquals(ChordQuality.MINOR, bySymbol.get("Am"));
        assertEquals(ChordQuality.DIMINISHED, bySymbol.get("Bdim"));
        assertEquals(ChordQuality.AUGMENTED, bySymbol.get("Caug"));
        assertEquals(ChordQuality.MAJOR, bySymbol.get("E"));
        assertEquals(ChordQuality.DIMINISHED, bySymbol.get("G#dim"));

        BatchResult batch = engine.generateBatch(Set.of());
        assertEquals(5, batch.created);
        for (Composition comp : batch.compositions) {
            ArrangementData arr = engine.buildArrangementData(comp);
            assertEquals("Am", arr.chords.get(arr.chords.size() - 1).chordSymbol);
        }
    }

    private void verifySmoothPadVoiceLeading(ArrangementData arr, int bars, String presetName, String padMode) {
        List<List<Integer>> padPerBar = new ArrayList<>();
        for (int b = 1; b <= bars; b++) {
            final int barNum = b;
            List<Integer> voices = arr.notes.stream()
                .filter(n -> "pad".equals(n.track) && n.bar == barNum && n.startBeat == (barNum - 1) * 4.0)
                .map(n -> n.pitch)
                .sorted()
                .toList();
            assertEquals(3, voices.size(), "Pad should voice 3 notes at bar " + barNum);
            padPerBar.add(voices);
        }
        for (int i = 1; i < padPerBar.size(); i++) {
            List<Integer> prev = padPerBar.get(i - 1);
            List<Integer> curr = padPerBar.get(i);
            int totalMotion = Math.abs(curr.get(0) - prev.get(0))
                + Math.abs(curr.get(1) - prev.get(1))
                + Math.abs(curr.get(2) - prev.get(2));
            int maxSingleVoiceJump = Math.max(
                Math.abs(curr.get(0) - prev.get(0)),
                Math.max(Math.abs(curr.get(1) - prev.get(1)), Math.abs(curr.get(2) - prev.get(2)))
            );
            String diag = presetName + " (" + padMode + ") "
                + arr.chords.get(i - 1).chordSymbol + prev + " -> "
                + arr.chords.get(i).chordSymbol + curr;
            assertTrue(totalMotion <= 15,
                "Pad voice leading motion between bar " + i + " and " + (i + 1) + " should be smooth, was " + totalMotion + " [" + diag + "]");
            assertTrue(maxSingleVoiceJump <= 8,
                "Pad individual voice leap between bar " + i + " and " + (i + 1) + " should be <= 8 semitones, was " + maxSingleVoiceJump + " [" + diag + "]");
        }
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
                assertEquals("Dorian", arr.scaleName);
                assertEquals("D", arr.tonicNoteName);
                assertEquals("Dm", arr.chords.get(arr.chords.size() - 1).chordSymbol);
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
