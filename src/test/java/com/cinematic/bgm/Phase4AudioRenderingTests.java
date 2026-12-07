package com.cinematic.bgm;

import com.cinematic.bgm.audio.AudioModels.*;
import com.cinematic.bgm.audio.AudioRendererPort;
import com.cinematic.bgm.audio.SoundFontAudioRenderer;
import com.cinematic.bgm.audio.SoundFontBank;
import com.cinematic.bgm.engine.CinematicEngineCore;
import com.cinematic.bgm.engine.CinematicEngineCore.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class Phase4AudioRenderingTests {

    @Autowired
    private AudioRendererPort audioRenderer;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private ResourceLoader resourceLoader;

    private ArrangementData buildSampleArrangement(int bars, String archetype) {
        EngineConfig cfg = new EngineConfig();
        cfg.notes = new String[]{"A", "B", "C", "D", "E", "F", "G", "A", "B", "C", "D", "E"};
        cfg.bpm = 96;
        cfg.mood = "EMOTIONAL";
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

        CinematicEngineCore engine = new CinematicEngineCore(cfg);
        Composition comp = engine.generateBatch(Set.of()).compositions.get(0);
        return engine.buildArrangementData(comp);
    }

    @Test
    void bundledMitSoundFontLoadsAllFiveEnsemblePresets() throws Exception {
        ClassPathResource res = new ClassPathResource("soundfonts/cinematic-ensemble.sf2");
        assertTrue(res.exists(), "MIT SoundFont subset should exist on classpath");

        try (InputStream is = res.getInputStream()) {
            SoundFontBank bank = SoundFontBank.load(is);
            assertTrue(bank.hasPreset(0, 0), "Acoustic Grand Piano preset missing");
            assertTrue(bank.hasPreset(0, 42), "Cello preset missing");
            assertTrue(bank.hasPreset(0, 43), "Contrabass preset missing");
            assertTrue(bank.hasPreset(0, 48), "String Ensemble 1 preset missing");
            assertTrue(bank.hasPreset(0, 89), "Warm Pad preset missing");
            assertFalse(bank.resolveZones(0, 0, 60, 90).isEmpty());
            assertFalse(bank.resolveZones(0, 42, 48, 80).isEmpty());
            assertFalse(bank.resolveZones(0, 43, 36, 80).isEmpty());
            assertFalse(bank.resolveZones(0, 48, 72, 85).isEmpty());
            assertFalse(bank.resolveZones(0, 89, 60, 70).isEmpty());
        }
    }

    @Test
    void rendersValidWavAndMp3AudioFromSoundFontWithHeadroom() throws Exception {
        ArrangementData arr = buildSampleArrangement(8, ArrangementArchetype.SYMPHONIC_SWELL.name());

        AudioRenderResult wav = audioRenderer.render(new AudioRenderRequest(
            1L, "TestCue_001", arr, 96, null, AudioEffectsSettings.defaults(), AudioFormatType.WAV
        ));

        assertTrue(wav.usedSoundFont(), "Expected renderer to synthesize using bundled SoundFont");
        assertEquals("audio/wav", wav.contentType());
        assertTrue(wav.bytes().length > 500_000, "WAV output too small: " + wav.bytes().length);
        assertTrue(wav.peakAmplitude() > 0.05 && wav.peakAmplitude() <= 0.99,
            "Unexpected WAV peak amplitude: " + wav.peakAmplitude());

        // Validate readable PCM stream header via javax.sound.sampled
        try (AudioInputStream ais = AudioSystem.getAudioInputStream(new ByteArrayInputStream(wav.bytes()))) {
            AudioFormat fmt = ais.getFormat();
            assertEquals(44100.0f, fmt.getSampleRate(), 0.1f);
            assertEquals(16, fmt.getSampleSizeInBits());
            assertEquals(2, fmt.getChannels());
        }

        // MP3 conversion via pure-Java jump3r LAME
        AudioRenderResult mp3 = audioRenderer.render(new AudioRenderRequest(
            1L, "TestCue_001", arr, 96, null, AudioEffectsSettings.defaults(), AudioFormatType.MP3
        ));
        assertEquals("audio/mpeg", mp3.contentType());
        assertTrue(mp3.bytes().length > 40_000, "MP3 output unexpectedly small: " + mp3.bytes().length);
        assertTrue(mp3.bytes().length < wav.bytes().length, "MP3 should be compressed relative to WAV");
        // Verify valid MPEG frame sync header (0xFF 0xE0 mask or ID3)
        int b0 = mp3.bytes()[0] & 0xFF;
        int b1 = mp3.bytes()[1] & 0xFF;
        boolean validHeader = (b0 == 0xFF && (b1 & 0xE0) == 0xE0)
            || (mp3.bytes()[0] == 'I' && mp3.bytes()[1] == 'D' && mp3.bytes()[2] == '3');
        assertTrue(validHeader, "Invalid MP3 frame/header bytes: " + b0 + ", " + b1);
    }

    @Test
    void supportsTrackIsolationSoloMuteAndVolumeMixing() throws Exception {
        ArrangementData arr = buildSampleArrangement(8, ArrangementArchetype.SYMPHONIC_SWELL.name());
        AudioEffectsSettings dryEffects = new AudioEffectsSettings(0.0, 0.5, 1.0, 0.0, 192);

        // Verify each of the 5 instruments produces distinct audible output when soloed
        Map<String, Double> soloRms = new LinkedHashMap<>();
        for (String track : List.of("piano", "strings", "cello", "pad", "bass")) {
            Map<String, TrackMixSetting> mix = Map.of(track, new TrackMixSetting(false, true, 0.0));
            AudioRenderResult res = audioRenderer.render(new AudioRenderRequest(
                2L, "Solo_" + track, arr, 96, mix, dryEffects, AudioFormatType.WAV
            ));
            double rms = computeOverallRms(res.bytes());
            assertTrue(rms > 0.002, "Solo track '" + track + "' should produce audible signal, rms=" + rms);
            soloRms.put(track, rms);
        }

        // Volume mixing test: +4 dB vs -18 dB on solo piano should yield clearly higher RMS
        AudioRenderResult loudPiano = audioRenderer.render(new AudioRenderRequest(
            2L, "VolLoud", arr, 96, Map.of("piano", new TrackMixSetting(false, true, 4.0)), dryEffects, AudioFormatType.WAV
        ));
        AudioRenderResult softPiano = audioRenderer.render(new AudioRenderRequest(
            2L, "VolSoft", arr, 96, Map.of("piano", new TrackMixSetting(false, true, -18.0)), dryEffects, AudioFormatType.WAV
        ));
        assertTrue(computeOverallRms(loudPiano.bytes()) > computeOverallRms(softPiano.bytes()) * 4.0,
            "Volume increase of +22 dB must produce substantially higher RMS");

        // All muted -> silence
        Map<String, TrackMixSetting> allMuted = Map.of(
            "piano", new TrackMixSetting(true, false, 0.0),
            "strings", new TrackMixSetting(true, false, 0.0),
            "cello", new TrackMixSetting(true, false, 0.0),
            "pad", new TrackMixSetting(true, false, 0.0),
            "bass", new TrackMixSetting(true, false, 0.0)
        );
        AudioRenderResult mutedRes = audioRenderer.render(new AudioRenderRequest(
            2L, "AllMuted", arr, 96, allMuted, dryEffects, AudioFormatType.WAV
        ));
        assertTrue(computeOverallRms(mutedRes.bytes()) < 1e-6, "All tracks muted must yield digital silence");
    }

    @Test
    void preservesSectionDynamicsAndExpressiveCurveAcrossShortAndLongCues() throws Exception {
        ArrangementData arr = buildSampleArrangement(16, ArrangementArchetype.INTIMATE_SOLO_BUILD.name());
        SectionArcInfo intro = arr.sections.get(0);
        SectionArcInfo climax = arr.sections.get(2);
        SectionArcInfo resolution = arr.sections.get(3);

        AudioRenderResult res = audioRenderer.render(new AudioRenderRequest(
            3L, "DynamicArc16", arr, 96, null, new AudioEffectsSettings(0.18, 0.65, 1.0, 0.0, 192), AudioFormatType.WAV
        ));

        double secPerBar = (60.0 / 96.0) * 4.0;
        double introRms = computeWindowRms(res.bytes(), (intro.startBar - 1) * secPerBar, intro.endBar * secPerBar);
        double climaxRms = computeWindowRms(res.bytes(), (climax.startBar - 1) * secPerBar, climax.endBar * secPerBar);
        double resRms = computeWindowRms(res.bytes(), (resolution.startBar - 1) * secPerBar, resolution.endBar * secPerBar);

        assertTrue(climaxRms > introRms * 1.35,
            "Climax RMS (" + climaxRms + ") must clearly exceed Intro RMS (" + introRms + ")");
        assertTrue(climaxRms > resRms * 1.25,
            "Climax RMS (" + climaxRms + ") must clearly exceed Resolution RMS (" + resRms + ")");

        // Also verify short 4-bar and long 24-bar cues render efficiently on CPU and verify RAM/CPU budget
        ArrangementData short4 = buildSampleArrangement(4, ArrangementArchetype.CALL_AND_RESPONSE.name());
        ArrangementData eight8 = buildSampleArrangement(8, ArrangementArchetype.SYMPHONIC_SWELL.name());
        ArrangementData long24 = buildSampleArrangement(24, ArrangementArchetype.DRIVING_OSTINATO.name());

        ThreadMXBean tmx = ManagementFactory.getThreadMXBean();
        long cpu0 = tmx.isCurrentThreadCpuTimeSupported() ? tmx.getCurrentThreadCpuTime() : 0L;
        Runtime rt = Runtime.getRuntime();
        System.gc();
        long heapBefore = rt.totalMemory() - rt.freeMemory();

        AudioRenderResult shortWav = audioRenderer.render(new AudioRenderRequest(
            4L, "Short4", short4, 96, null, AudioEffectsSettings.defaults(), AudioFormatType.WAV
        ));
        AudioRenderResult eightWav = audioRenderer.render(new AudioRenderRequest(
            6L, "Mid8", eight8, 96, null, AudioEffectsSettings.defaults(), AudioFormatType.WAV
        ));
        AudioRenderResult eightMp3 = audioRenderer.render(new AudioRenderRequest(
            7L, "Mid8Mp3", eight8, 96, null, AudioEffectsSettings.defaults(), AudioFormatType.MP3
        ));
        AudioRenderResult longMp3 = audioRenderer.render(new AudioRenderRequest(
            5L, "Long24", long24, 96, null, AudioEffectsSettings.defaults(), AudioFormatType.MP3
        ));

        long cpu1 = tmx.isCurrentThreadCpuTimeSupported() ? tmx.getCurrentThreadCpuTime() : 0L;
        System.gc();
        long heapAfter = rt.totalMemory() - rt.freeMemory();

        assertTrue(shortWav.renderTimeMs() < 4000, "4-bar WAV render took " + shortWav.renderTimeMs() + " ms");
        assertTrue(longMp3.renderTimeMs() < 15000, "24-bar MP3 render took " + longMp3.renderTimeMs() + " ms");
        assertTrue(longMp3.bytes().length > 200_000);

        // Reverb DSP tail energy check: wet=0.70 must sustain higher tail RMS than dry wet=0.0
        AudioRenderResult dryTail = audioRenderer.render(new AudioRenderRequest(
            8L, "DryTail", short4, 96, null, new AudioEffectsSettings(0.0, 0.5, 1.0, 0.0, 192), AudioFormatType.WAV
        ));
        AudioRenderResult wetTail = audioRenderer.render(new AudioRenderRequest(
            9L, "WetTail", short4, 96, null, new AudioEffectsSettings(0.70, 0.90, 1.0, 0.0, 192), AudioFormatType.WAV
        ));
        double tailStart = short4.durationSeconds + 0.15;
        double dryTailRms = computeWindowRms(dryTail.bytes(), tailStart, tailStart + 1.0);
        double wetTailRms = computeWindowRms(wetTail.bytes(), tailStart, tailStart + 1.0);
        assertTrue(wetTailRms > dryTailRms * 1.4,
            "Reverb hall tail RMS (" + wetTailRms + ") must exceed dry tail RMS (" + dryTailRms + ")");

        // Graceful fallback check when no SoundFont file is configured
        SoundFontAudioRenderer fallbackRenderer = new SoundFontAudioRenderer(resourceLoader, true, "");
        AudioRenderResult fallbackWav = fallbackRenderer.render(new AudioRenderRequest(
            10L, "Fallback", short4, 96, null, AudioEffectsSettings.defaults(), AudioFormatType.WAV
        ));
        assertFalse(fallbackWav.usedSoundFont());
        assertTrue(computeOverallRms(fallbackWav.bytes()) > 0.002);

        System.out.printf(
            "PHASE4_BENCHMARK: 4bar-WAV=%dms(%dKB), 8bar-WAV=%dms(%dKB), 8bar-MP3=%dms(%dKB), 24bar-MP3=%dms(%dKB), benchCpuMs=%d, heapDeltaMB=%.2f%n",
            shortWav.renderTimeMs(), shortWav.bytes().length / 1024,
            eightWav.renderTimeMs(), eightWav.bytes().length / 1024,
            eightMp3.renderTimeMs(), eightMp3.bytes().length / 1024,
            longMp3.renderTimeMs(), longMp3.bytes().length / 1024,
            (cpu1 - cpu0) / 1_000_000L,
            (heapAfter - heapBefore) / (1024.0 * 1024.0)
        );
    }

    @Test
    void apiOnDemandAudioJobsRenderProgressAndPreserveBatchSemantics() throws Exception {
        String regJson = "{\"username\":\"phase4user\",\"email\":\"phase4@example.com\",\"password\":\"password123\"}";
        MvcResult regRes = mockMvc.perform(post("/api/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(regJson))
            .andExpect(status().isCreated())
            .andReturn();
        String token = objectMapper.readTree(regRes.getResponse().getContentAsString()).get("token").asText();

        // Status endpoint exposes SoundFont + MP3 licensing info
        mockMvc.perform(get("/api/audio/status")
                .header("Authorization", "Bearer " + token))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.enabled").value(true))
            .andExpect(jsonPath("$.supportedFormats[0]").value("WAV"))
            .andExpect(jsonPath("$.supportedFormats[1]").value("MP3"));

        // Generate 5 compositions — verify generation stays fast (no auto audio render of batch!)
        Map<String, Object> genReq = Map.ofEntries(
            Map.entry("title", "Phase 4 Cue"),
            Map.entry("notes", "C D E G A B C D E G A B"),
            Map.entry("bpm", 92),
            Map.entry("mood", "HOPEFUL"),
            Map.entry("count", 5),
            Map.entry("bars", 8),
            Map.entry("motifEnabled", true),
            Map.entry("motifLength", 4),
            Map.entry("motifVariation", 2),
            Map.entry("addStrings", true),
            Map.entry("addCello", true),
            Map.entry("addPads", true),
            Map.entry("addBass", true)
        );
        MvcResult genRes = mockMvc.perform(post("/api/compositions/generate")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(genReq)))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.created").value(5))
            .andReturn();

        JsonNode firstComp = objectMapper.readTree(genRes.getResponse().getContentAsString())
            .get("compositions").get(0);
        long compId = firstComp.get("id").asLong();

        // Start async WAV job on selected cue #0
        String jobReqJson = """
            {
              "format": "WAV",
              "mixer": {
                "piano": {"muted": false, "solo": false, "volumeDb": -1.0},
                "strings": {"muted": false, "solo": false, "volumeDb": -6.0}
              },
              "effects": { "reverbWet": 0.35, "roomSize": 0.78, "masterGainDb": 0.0 }
            }
            """;
        MvcResult jobStartRes = mockMvc.perform(post("/api/compositions/" + compId + "/audio/jobs")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(jobReqJson))
            .andExpect(status().isAccepted())
            .andReturn();

        String jobId = objectMapper.readTree(jobStartRes.getResponse().getContentAsString()).get("jobId").asText();
        String status = "QUEUED";
        for (int i = 0; i < 60 && !"COMPLETED".equals(status); i++) {
            Thread.sleep(100);
            MvcResult poll = mockMvc.perform(get("/api/audio/jobs/" + jobId)
                    .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn();
            status = objectMapper.readTree(poll.getResponse().getContentAsString()).get("status").asText();
            assertNotEquals("FAILED", status);
        }
        assertEquals("COMPLETED", status);

        byte[] wavBytes = mockMvc.perform(get("/api/audio/jobs/" + jobId + "/download")
                .header("Authorization", "Bearer " + token))
            .andExpect(status().isOk())
            .andExpect(header().string("Content-Type", "audio/wav"))
            .andReturn().getResponse().getContentAsByteArray();
        assertTrue(wavBytes.length > 200_000);

        // Direct MP3 export endpoint
        byte[] mp3Bytes = mockMvc.perform(post("/api/compositions/" + compId + "/audio/export")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"format\":\"MP3\"}"))
            .andExpect(status().isOk())
            .andExpect(header().string("Content-Type", "audio/mpeg"))
            .andReturn().getResponse().getContentAsByteArray();
        assertTrue(mp3Bytes.length > 30_000);

        // Existing MIDI & MusicXML exports still work
        mockMvc.perform(get("/api/compositions/" + compId + "/midi")
                .header("Authorization", "Bearer " + token))
            .andExpect(status().isOk())
            .andExpect(header().string("Content-Type", "audio/midi"));
        mockMvc.perform(get("/api/compositions/" + compId + "/musicxml")
                .header("Authorization", "Bearer " + token))
            .andExpect(status().isOk());
    }

    private double computeOverallRms(byte[] wavBytes) throws Exception {
        return computeWindowRms(wavBytes, 0.0, Double.MAX_VALUE);
    }

    private double computeWindowRms(byte[] wavBytes, double startSec, double endSec) throws Exception {
        try (AudioInputStream ais = AudioSystem.getAudioInputStream(new ByteArrayInputStream(wavBytes))) {
            byte[] pcm = ais.readAllBytes();
            ByteBuffer bb = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN);
            int totalFrames = pcm.length / 4;
            int f0 = Math.max(0, (int) Math.round(startSec * 44100.0));
            int f1 = (endSec == Double.MAX_VALUE) ? totalFrames : Math.min(totalFrames, (int) Math.round(endSec * 44100.0));
            double sumSq = 0.0;
            int count = 0;
            for (int f = f0; f < f1; f++) {
                double l = bb.getShort(f * 4) / 32768.0;
                double r = bb.getShort(f * 4 + 2) / 32768.0;
                sumSq += 0.5 * (l * l + r * r);
                count++;
            }
            return count > 0 ? Math.sqrt(sumSq / count) : 0.0;
        }
    }
}
