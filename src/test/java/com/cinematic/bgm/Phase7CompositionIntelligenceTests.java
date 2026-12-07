package com.cinematic.bgm;

import com.cinematic.bgm.audio.AudioModels.*;
import com.cinematic.bgm.audio.AudioRendererPort;
import com.cinematic.bgm.audio.CinematicReverbDsp;
import com.cinematic.bgm.audio.SoundFontAudioRenderer;
import com.cinematic.bgm.engine.CinematicEngineCore;
import com.cinematic.bgm.engine.CinematicEngineCore.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ResourceLoader;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import javax.sound.midi.*;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import java.io.ByteArrayInputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class Phase7CompositionIntelligenceTests {

    @Autowired
    private AudioRendererPort audioRenderer;

    @Autowired
    private ResourceLoader resourceLoader;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    private EngineConfig symphonicConfig(String notesCsv, String mood, int bpm, int bars, int motifLen, int variation) {
        EngineConfig cfg = new EngineConfig();
        cfg.notes = notesCsv.trim().split("\\s+");
        cfg.bpm = bpm;
        cfg.mood = mood;
        cfg.bars = bars;
        cfg.melodiesToGenerate = 1;
        cfg.motifEnabled = true;
        cfg.motifLength = motifLen;
        cfg.motifVariation = variation;
        cfg.addStrings = true;
        cfg.addCello = true;
        cfg.addPads = true;
        cfg.addBass = true;
        cfg.orchestrationMode = "SYMPHONIC_ORCHESTRA";
        return cfg;
    }

    @Test
    void enforcesScaleComplianceChordAwareAnchorsMotifDevelopmentAndHarmonicEvolution() {
        String[][] scaleCases = {
            {"C D E F G A B C D E F G", "HOPEFUL"},
            {"A B C D E F G A B C D E", "SAD"},
            {"D E F G A Bb C# D E F G A", "DARK"},
            {"D E F G A B C D E F G A", "EPIC"},
            {"F G A B C D E F G A B C", "ROMANTIC"}
        };

        for (int idx = 0; idx < scaleCases.length; idx++) {
            String notes = scaleCases[idx][0];
            String mood = scaleCases[idx][1];
            EngineConfig cfg = symphonicConfig(notes, mood, 88, 12, 4, 2);
            CinematicEngineCore engine = new CinematicEngineCore(cfg, 7200L + idx);

            Set<Integer> allowedPcs = new HashSet<>();
            for (String n : cfg.notes) allowedPcs.add(CinematicEngineCore.noteToPc(n));

            Composition comp = engine.compose();
            ArrangementData arr = engine.buildArrangementData(comp);

            assertEquals("SYMPHONIC_ORCHESTRA", arr.orchestrationMode);
            assertNotNull(comp.motifCell);
            assertTrue(comp.motifCell.seedPitches.size() >= 2);
            assertEquals(12, comp.barChordDegrees.size());
            assertEquals(12, comp.phrasePlan.size());

            // Key & scale compliance across every melodic pitch (Ch 9 percussion exempt as unpitched drum keys)
            for (TrackNoteInfo tn : arr.notes) {
                if (tn.pitch < 0 || tn.channel == 9 || "percussion".equals(tn.track)) continue;
                assertTrue(allowedPcs.contains(Math.floorMod(tn.pitch, 12)),
                    mood + " emitted out-of-scale pitch " + tn.pitch + " on track " + tn.track);
            }

            // Anti-scale-run & chord-aware Beat 1 verification on lead melody
            int beat1ChordHits = 0;
            for (int b = 0; b < comp.bars.size(); b++) {
                List<NoteEvent> barEvents = comp.bars.get(b);
                DiatonicChord chord = engine.chordInfoForBar(comp, b);
                if (!barEvents.isEmpty() && barEvents.get(0).pitch >= 0) {
                    if (chord.containsPitchClass(barEvents.get(0).pitch)) beat1ChordHits++;
                }
                int sameDirSteps = 0;
                int prevDir = 0;
                int prevPitch = -1;
                for (NoteEvent ne : barEvents) {
                    if (ne.pitch < 0) { prevDir = 0; sameDirSteps = 0; continue; }
                    if (prevPitch >= 0) {
                        int d = ne.pitch - prevPitch;
                        int dir = Integer.signum(d);
                        if (dir != 0 && Math.abs(d) <= 2) {
                            sameDirSteps = (dir == prevDir) ? sameDirSteps + 1 : 1;
                            prevDir = dir;
                            assertTrue(sameDirSteps <= 4,
                                "Excessive scale run in " + mood + " bar " + (b + 1));
                        } else if (dir != 0) {
                            sameDirSteps = 0;
                            prevDir = dir;
                        }
                    }
                    prevPitch = ne.pitch;
                }
            }
            assertTrue(beat1ChordHits >= comp.bars.size() - 2,
                "Expected chord-aware downbeats across melody bars, got " + beat1ChordHits + "/" + comp.bars.size());

            // Non-trivial harmonic progression across 12 bars (not stuck on 1-chord repeat)
            assertTrue(new HashSet<>(comp.barChordDegrees).size() >= 3,
                "Harmonic progression should employ at least 3 distinct scale degrees");
        }
    }

    @Test
    void adaptsPhraseStructureRegisterBoundsVoiceLeadingAndDynamicsByBarCountAndMood() {
        // 1. Flexible section structure: 4 bars -> 4 sections, 8 bars -> 5 sections, 16 bars -> 6 narrative stages
        CinematicEngineCore e4 = new CinematicEngineCore(symphonicConfig("D E F G A Bb C D E F G A", "EPIC", 110, 4, 4, 2), 7210L);
        CinematicEngineCore e8 = new CinematicEngineCore(symphonicConfig("D E F G A Bb C D E F G A", "EPIC", 110, 8, 4, 2), 7210L);
        CinematicEngineCore e16 = new CinematicEngineCore(symphonicConfig("D E F G A Bb C D E F G A", "EPIC", 110, 16, 4, 2), 7210L);

        ArrangementData a4 = e4.buildArrangementData(e4.compose());
        ArrangementData a8 = e8.buildArrangementData(e8.compose());
        ArrangementData a16 = e16.buildArrangementData(e16.compose());

        assertEquals(4, a4.sections.size());
        assertEquals(5, a8.sections.size());
        assertEquals(6, a16.sections.size());
        assertEquals(Set.of("INTRODUCTION", "THEME_PRESENTATION", "THEME_DEVELOPMENT", "EMOTIONAL_BUILD", "CLIMAX", "RESOLUTION_ENDING"),
            a16.sections.stream().map(s -> s.narrativeStage).collect(java.util.stream.Collectors.toSet()));

        // Verify register constraints & voice leading smoothness across 16-bar EPIC cue
        Map<String, int[]> bounds = Map.ofEntries(
            Map.entry("bass", new int[]{28, 52}),
            Map.entry("tuba", new int[]{31, 55}),
            Map.entry("timpani", new int[]{38, 53}),
            Map.entry("cello", new int[]{36, 64}),
            Map.entry("trombone", new int[]{40, 64}),
            Map.entry("viola", new int[]{48, 69}),
            Map.entry("horn", new int[]{48, 72}),
            Map.entry("trumpet", new int[]{60, 84}),
            Map.entry("violin", new int[]{60, 91})
        );
        for (TrackNoteInfo tn : a16.notes) {
            if (tn.pitch < 0) continue;
            int[] lim = bounds.get(tn.track);
            if (lim != null) {
                assertTrue(tn.pitch >= lim[0] && tn.pitch <= lim[1],
                    "Pitch " + tn.pitch + " out of register [" + lim[0] + ".." + lim[1] + "] on " + tn.track);
            }
        }
        for (String track : List.of("viola", "horn", "trombone", "cello")) {
            List<Integer> pitches = a16.notes.stream()
                .filter(n -> track.equals(n.track) && n.pitch >= 0)
                .map(n -> n.pitch)
                .toList();
            if (pitches.size() >= 2) {
                double totalLeap = 0;
                for (int i = 1; i < pitches.size(); i++) totalLeap += Math.abs(pitches.get(i) - pitches.get(i - 1));
                assertTrue((totalLeap / (pitches.size() - 1)) <= 7.5,
                    "Voice leading on " + track + " should be smooth");
            }
        }

        // Dynamic curve: Climax velocity > Intro velocity & > Resolution velocity; CC11 + CC1 present
        SectionArcInfo intro = a16.sections.get(0);
        SectionArcInfo climax = a16.sections.stream().filter(s -> "CLIMAX".equals(s.role)).findFirst().orElseThrow();
        SectionArcInfo res = a16.sections.get(a16.sections.size() - 1);
        double introVel = meanVelocityInBars(a16.notes, intro.startBar, intro.endBar);
        double climaxVel = meanVelocityInBars(a16.notes, climax.startBar, climax.endBar);
        double resVel = meanVelocityInBars(a16.notes, res.startBar, res.endBar);
        assertTrue(climaxVel > introVel + 8.0, "Climax velocity (" + climaxVel + ") must clearly exceed Intro (" + introVel + ")");
        assertTrue(climaxVel > resVel + 8.0, "Climax velocity (" + climaxVel + ") must clearly exceed Resolution (" + resVel + ")");
        assertTrue(a16.expressionEvents.stream().anyMatch(e -> e.controller == 11));
        assertTrue(a16.expressionEvents.stream().anyMatch(e -> e.controller == 1));

        // 2. Mood differentiation: SAD omits trumpet/kit & has gentler velocity vs EPIC trumpet/kit/timpani
        CinematicEngineCore sadCore = new CinematicEngineCore(symphonicConfig("A B C D E F G A B C D E", "SAD", 66, 12, 4, 2), 7211L);
        ArrangementData sadArr = sadCore.buildArrangementData(sadCore.compose());
        assertEquals(0, sadArr.notes.stream().filter(n -> "trumpet".equals(n.track) || "percussion".equals(n.track)).count(),
            "SAD mood must omit bright trumpet and heavy drum kit");
        assertTrue(sadArr.notes.stream().anyMatch(n -> "cello".equals(n.track) || "slow_strings".equals(n.track)));

        assertTrue(a16.notes.stream().anyMatch(n -> "trumpet".equals(n.track)), "EPIC mood should deploy Trumpet accents");
        assertTrue(a16.notes.stream().anyMatch(n -> "percussion".equals(n.track) && n.channel == 9),
            "EPIC mood should route Orchestra Kit onto MIDI Channel 9");
        assertTrue(a16.notes.stream().anyMatch(n -> "timpani".equals(n.track)), "EPIC mood should use Timpani");
    }

    @Test
    void preservesBatchUniquenessDeterminismAndApiMidiMusicXmlCompatibility() throws Exception {
        EngineConfig cfg = symphonicConfig("C D E F G A B C D E F G", "HOPEFUL", 92, 8, 4, 2);
        cfg.melodiesToGenerate = 6;
        CinematicEngineCore batchEngineA = new CinematicEngineCore(cfg, 7250L);
        CinematicEngineCore batchEngineB = new CinematicEngineCore(cfg, 7250L);

        BatchResult bA = batchEngineA.generateBatch(Set.of());
        BatchResult bB = batchEngineB.generateBatch(Set.of());
        assertEquals(6, bA.created);
        assertFalse(bA.exhausted);
        assertEquals(bA.compositions.get(0).fingerprint, bB.compositions.get(0).fingerprint,
            "Same seed + EngineConfig must reproduce bit-for-bit identical composition");

        Set<String> leadSigs = new HashSet<>();
        for (Composition comp : bA.compositions) {
            assertTrue(leadSigs.add(batchEngineA.leadSignature(comp)));
        }

        // REST API + persistence + MIDI/MusicXML + WAV compatibility with optional orchestrationMode
        String regJson = "{\"username\":\"phase72user\",\"email\":\"phase72@example.com\",\"password\":\"password123\"}";
        MvcResult regRes = mockMvc.perform(post("/api/auth/register")
                .contentType(MediaType.APPLICATION_JSON).content(regJson))
            .andExpect(status().isCreated()).andReturn();
        String token = objectMapper.readTree(regRes.getResponse().getContentAsString()).get("token").asText();

        String genPayload = """
            {
              "title": "Hollywood Test Cue",
              "notes": "D E F G A Bb C D E F G A",
              "bpm": 100,
              "mood": "EPIC",
              "count": 2,
              "bars": 12,
              "motifEnabled": true,
              "motifLength": 4,
              "motifVariation": 2,
              "addStrings": true,
              "addCello": true,
              "addPads": true,
              "addBass": true,
              "orchestrationMode": "SYMPHONIC_ORCHESTRA"
            }
            """;
        MvcResult genRes = mockMvc.perform(post("/api/compositions/generate")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content(genPayload))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.created").value(2))
            .andReturn();
        JsonNode comps = objectMapper.readTree(genRes.getResponse().getContentAsString()).get("compositions");
        long compId = comps.get(0).get("id").asLong();
        assertEquals("SYMPHONIC_ORCHESTRA", comps.get(0).get("arrangement").get("orchestrationMode").asText());

        byte[] midi = mockMvc.perform(get("/api/compositions/" + compId + "/midi")
                .header("Authorization", "Bearer " + token))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        Sequence seq = MidiSystem.getSequence(new ByteArrayInputStream(midi));
        assertTrue(seq.getTracks().length >= 8, "Expected multi-section orchestral MIDI tracks");

        mockMvc.perform(get("/api/compositions/" + compId + "/musicxml")
                .header("Authorization", "Bearer " + token))
            .andExpect(status().isOk());
    }

    @Test
    void verifiesMasterDcRemovalSubBassPreservationPeakHeadroomAndGeneratesDemos() throws Exception {
        // 1. Objective low-frequency preservation test on Master DSP (41.2 Hz E1 Contrabass fundamental)
        int sr = 44100;
        int n = sr * 2;
        float[] testL = new float[n];
        float[] testR = new float[n];
        float[] send = new float[n];
        for (int i = 0; i < n; i++) {
            float tone = (float) (0.4 * Math.sin(2.0 * Math.PI * 41.2 * i / sr) + 0.08); // 41.2 Hz + artificial +0.08 DC!
            testL[i] = tone;
            testR[i] = tone;
        }
        CinematicReverbDsp.processMasterBus(testL, testR, send, n, sr, new AudioEffectsSettings(0.0, 0.5, 1.0, 0.0, 192));
        double sumAfter = 0, acSqAfter = 0;
        for (int i = sr / 2; i < n; i++) { // steady-state second half after DC blocker settles
            sumAfter += testL[i];
            acSqAfter += testL[i] * testL[i];
        }
        double meanDcAfter = Math.abs(sumAfter / (n - sr / 2));
        double subBassRms = Math.sqrt(acSqAfter / (n - sr / 2));
        assertTrue(meanDcAfter < 0.002, "Master DC blocker must remove DC offset (<0.002), got " + meanDcAfter);
        assertTrue(subBassRms > 0.275, "41.2 Hz Contrabass sub-bass must remain >97% intact (~0.2828), got " + subBassRms);

        // 2. Render all 5 controlled emotional scenes + small-section isolations using darkwood-orchestral.sf2
        SoundFontAudioRenderer renderer = new SoundFontAudioRenderer(
            resourceLoader, true, "classpath:soundfonts/darkwood-orchestral.sf2"
        );
        AudioEffectsSettings effects = new AudioEffectsSettings(0.32, 0.78, 1.08, 0.0, 192);

        record DemoScene(String slug, String notes, String mood, int bpm, int bars, long seed) {}
        List<DemoScene> scenes = List.of(
            new DemoScene("01_romantic_emotional_reunion", "F G A Bb C D E F G A Bb C", "ROMANTIC", 72, 12, 7201L),
            new DemoScene("02_dark_suspense", "D E F G A Bb C# D E F G A", "DARK", 84, 12, 7202L),
            new DemoScene("03_epic_orchestral_battle", "D E F G A Bb C D E F G A", "EPIC", 112, 16, 7203L),
            new DemoScene("04_sad_emotional_farewell", "A B C D E F G A B C D E", "SAD", 66, 12, 7204L),
            new DemoScene("05_hopeful_cinematic_transformation", "F G A B C D E F G A B C", "HOPEFUL", 92, 12, 7205L)
        );

        String demoDirProp = System.getProperty("phase72.demo.dir");
        Path demoDir = (demoDirProp != null && !demoDirProp.isBlank()) ? Paths.get(demoDirProp) : null;
        if (demoDir != null) Files.createDirectories(demoDir);
        StringBuilder doc = new StringBuilder();
        ArrangementData epicArr = null;
        ArrangementData hopefulArr = null;

        for (DemoScene s : scenes) {
            EngineConfig cfg = symphonicConfig(s.notes(), s.mood(), s.bpm(), s.bars(), 4, 2);
            CinematicEngineCore core = new CinematicEngineCore(cfg, s.seed());
            Composition comp = core.compose();
            ArrangementData arr = core.buildArrangementData(comp);
            if ("03_epic_orchestral_battle".equals(s.slug())) epicArr = arr;
            if ("05_hopeful_cinematic_transformation".equals(s.slug())) hopefulArr = arr;

            AudioRenderResult wav = renderer.render(new AudioRenderRequest(72L, s.slug(), arr, s.bpm(), null, effects, AudioFormatType.WAV));
            AudioRenderResult mp3 = renderer.render(new AudioRenderRequest(72L, s.slug(), arr, s.bpm(), null, effects, AudioFormatType.MP3));

            double[] stats = inspectWavStats(wav.bytes());
            assertEquals(0.0, stats[2], 0.001, "Full-scale clipping detected in " + s.slug());
            assertTrue(Math.abs(stats[0]) < 0.0025 && Math.abs(stats[1]) < 0.0025,
                "Master DC offset exceeded bound in " + s.slug() + ": L=" + stats[0] + ", R=" + stats[1]);
            assertTrue(wav.peakAmplitude() > 0.15 && wav.peakAmplitude() <= 0.945,
                "Unexpected peak headroom in " + s.slug() + ": " + wav.peakAmplitude());

            doc.append(String.format(Locale.US,
                "%s | mood=%s bpm=%d bars=%d seed=%d sections=%d notes=%d wavMs=%d peak=%.4f rms=%.4f dcL=%.6f dcR=%.6f%n",
                s.slug(), s.mood(), s.bpm(), s.bars(), s.seed(), arr.sections.size(), arr.totalNotes,
                wav.renderTimeMs(), wav.peakAmplitude(), stats[3], stats[0], stats[1]));

            if (demoDir != null) {
                Files.write(demoDir.resolve(s.slug() + ".wav"), wav.bytes());
                Files.write(demoDir.resolve(s.slug() + ".mp3"), mp3.bytes());
            }
        }

        // Section-isolated & solo demos for transparent listening without dense tutti masking
        assertNotNull(hopefulArr);
        assertNotNull(epicArr);
        record IsolatedDemo(String slug, ArrangementData arr, int bpm, Map<String, TrackMixSetting> mix) {}
        List<IsolatedDemo> isolated = List.of(
            new IsolatedDemo("06_solo_violin_melody", hopefulArr, 92,
                Map.of("violin", new TrackMixSetting(false, true, 0.0))),
            new IsolatedDemo("07_strings_section_only", hopefulArr, 92,
                Map.of("violin", new TrackMixSetting(false, true, -2.0),
                       "viola", new TrackMixSetting(false, true, -4.0),
                       "cello", new TrackMixSetting(false, true, -3.5),
                       "bass", new TrackMixSetting(false, true, -4.0))),
            new IsolatedDemo("08_brass_choir_only", epicArr, 112,
                Map.of("horn", new TrackMixSetting(false, true, -2.0),
                       "trumpet", new TrackMixSetting(false, true, -4.0),
                       "trombone", new TrackMixSetting(false, true, -3.0),
                       "tuba", new TrackMixSetting(false, true, -3.5))),
            new IsolatedDemo("09_percussion_timpani_and_kit", epicArr, 112,
                Map.of("timpani", new TrackMixSetting(false, true, -1.0),
                       "percussion", new TrackMixSetting(false, true, -1.0)))
        );

        for (IsolatedDemo iso : isolated) {
            AudioRenderResult wav = renderer.render(new AudioRenderRequest(73L, iso.slug(), iso.arr(), iso.bpm(), iso.mix(), effects, AudioFormatType.WAV));
            AudioRenderResult mp3 = renderer.render(new AudioRenderRequest(73L, iso.slug(), iso.arr(), iso.bpm(), iso.mix(), effects, AudioFormatType.MP3));
            double[] stats = inspectWavStats(wav.bytes());
            assertTrue(stats[3] > 0.001, "Isolated demo produced silence: " + iso.slug());
            doc.append(String.format(Locale.US, "%s | bpm=%d wavMs=%d peak=%.4f rms=%.4f dcL=%.6f%n",
                iso.slug(), iso.bpm(), wav.renderTimeMs(), wav.peakAmplitude(), stats[3], stats[0]));
            if (demoDir != null) {
                Files.write(demoDir.resolve(iso.slug() + ".wav"), wav.bytes());
                Files.write(demoDir.resolve(iso.slug() + ".mp3"), mp3.bytes());
            }
        }

        if (demoDir != null) {
            Files.writeString(demoDir.resolve("DEMO_MANIFEST.txt"), doc.toString(), StandardCharsets.UTF_8);
        }
        System.out.println("PHASE72_DEMO_SUMMARY:\n" + doc);
    }

    private static double meanVelocityInBars(List<TrackNoteInfo> notes, int startBar, int endBar) {
        return notes.stream()
            .filter(n -> n.pitch >= 0 && n.bar >= startBar && n.bar <= endBar)
            .mapToInt(n -> n.velocity)
            .average()
            .orElse(0.0);
    }

    private static double[] inspectWavStats(byte[] wavBytes) throws Exception {
        try (AudioInputStream ais = AudioSystem.getAudioInputStream(new ByteArrayInputStream(wavBytes))) {
            byte[] pcm = ais.readAllBytes();
            ByteBuffer bb = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN);
            int frames = pcm.length / 4;
            double sumL = 0, sumR = 0, sumSq = 0;
            int clips = 0;
            for (int f = 0; f < frames; f++) {
                short sl = bb.getShort(f * 4);
                short sr = bb.getShort(f * 4 + 2);
                if (sl == 32767 || sl == -32768 || sr == 32767 || sr == -32768) clips++;
                double l = sl / 32768.0;
                double r = sr / 32768.0;
                sumL += l;
                sumR += r;
                sumSq += 0.5 * (l * l + r * r);
            }
            return new double[]{
                frames > 0 ? sumL / frames : 0.0,
                frames > 0 ? sumR / frames : 0.0,
                clips,
                frames > 0 ? Math.sqrt(sumSq / frames) : 0.0
            };
        }
    }
}
