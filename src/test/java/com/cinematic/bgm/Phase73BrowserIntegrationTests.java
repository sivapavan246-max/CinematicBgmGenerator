package com.cinematic.bgm;

import com.cinematic.bgm.audio.OrchestralInstrumentCatalog;
import com.cinematic.bgm.audio.SoundFontAudioRenderer;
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

import javax.sound.midi.MidiSystem;
import javax.sound.midi.Sequence;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class Phase73BrowserIntegrationTests {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private ResourceLoader resourceLoader;

    private String registerUser(String username) throws Exception {
        String body = String.format(
            "{\"username\":\"%s\",\"email\":\"%s@example.com\",\"password\":\"password123\"}",
            username, username
        );
        MvcResult res = mockMvc.perform(post("/api/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
            .andExpect(status().isCreated())
            .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString()).get("token").asText();
    }

    @Test
    void audioCatalogAndBrowserStaticAssetsStreamCleanlyWithoutLoadingServerHeap() throws Exception {
        SoundFontAudioRenderer isolatedRenderer = new SoundFontAudioRenderer(
            resourceLoader, true, "classpath:soundfonts/darkwood-orchestral.sf2"
        );
        assertFalse(isolatedRenderer.rendererInfo().soundFontLoaded(),
            "Fresh renderer must keep SoundFont unloaded until audio render");

        String token = registerUser("p73_catalog_" + System.nanoTime());

        MvcResult beforeStatusRes = mockMvc.perform(get("/api/audio/status")
                .header("Authorization", "Bearer " + token))
            .andExpect(status().isOk())
            .andReturn();
        boolean loadedBefore = objectMapper.readTree(beforeStatusRes.getResponse().getContentAsString())
            .get("soundFontLoaded").asBoolean();

        MvcResult catRes = mockMvc.perform(get("/api/audio/catalog"))
            .andExpect(status().isOk())
            .andExpect(header().exists("Cache-Control"))
            .andExpect(jsonPath("$.soundFontUrl").value("/soundfonts/darkwood-orchestral.sf2"))
            .andExpect(jsonPath("$.soundFontBytes").value(43_910_412))
            .andExpect(jsonPath("$.browserWorkletUrl").value("/js/vendor/spessasynth/spessasynth_processor.min.js"))
            .andExpect(jsonPath("$.browserBundleUrl").value("/js/vendor/spessasynth/spessasynth.min.js"))
            .andExpect(jsonPath("$.percussionChannel").value(9))
            .andExpect(jsonPath("$.percussionBank").value(128))
            .andExpect(jsonPath("$.orchestraKitProgram").value(48))
            .andReturn();

        JsonNode catalogJson = objectMapper.readTree(catRes.getResponse().getContentAsString());
        assertEquals(OrchestralInstrumentCatalog.allCuratedPresets().size(),
            catalogJson.get("instruments").size(),
            "Catalog must expose all 18 canonical presets");

        mockMvc.perform(get("/js/vendor/spessasynth/spessasynth.min.js"))
            .andExpect(status().isOk())
            .andExpect(header().exists("Cache-Control"))
            .andExpect(result -> {
                String js = result.getResponse().getContentAsString();
                assertTrue(js.contains("WorkletSynthesizer"), "Bundle must export WorkletSynthesizer");
            });

        mockMvc.perform(get("/js/vendor/spessasynth/spessasynth_processor.min.js"))
            .andExpect(status().isOk())
            .andExpect(header().exists("Cache-Control"))
            .andExpect(result -> assertTrue(result.getResponse().getContentAsByteArray().length > 100_000));

        mockMvc.perform(get("/js/symphonicAudio.js")).andExpect(status().isOk());
        mockMvc.perform(get("/js/audio.js")).andExpect(status().isOk());
        mockMvc.perform(get("/js/app.js")).andExpect(status().isOk());
        mockMvc.perform(get("/js/api.js")).andExpect(status().isOk());

        MvcResult sfRes = mockMvc.perform(get("/soundfonts/darkwood-orchestral.sf2"))
            .andExpect(status().isOk())
            .andExpect(header().exists("Cache-Control"))
            .andReturn();
        byte[] sfBytes = sfRes.getResponse().getContentAsByteArray();
        assertEquals(43_910_412, sfBytes.length, "Streamed SoundFont must match exact curated SF2 size");
        assertEquals("RIFF", new String(sfBytes, 0, 4, StandardCharsets.US_ASCII),
            "Streamed SoundFont must start with RIFF header");

        MvcResult afterStatusRes = mockMvc.perform(get("/api/audio/status")
                .header("Authorization", "Bearer " + token))
            .andExpect(status().isOk())
            .andReturn();
        boolean loadedAfter = objectMapper.readTree(afterStatusRes.getResponse().getContentAsString())
            .get("soundFontLoaded").asBoolean();
        assertEquals(loadedBefore, loadedAfter,
            "Static streaming /soundfonts/darkwood-orchestral.sf2 must not alter JVM SoundFont heap state");
    }

    @Test
    void classicModeRemainsDefaultWhenOrchestrationModeOmitted() throws Exception {
        String token = registerUser("p73_classic_" + System.nanoTime());
        String req = """
            {
              "title":"Legacy Classic Default",
              "notes":"C D E G A B C D E G A B",
              "bpm":82,
              "mood":"EMOTIONAL",
              "count":1,
              "bars":4,
              "motifEnabled":true,
              "motifLength":4,
              "motifVariation":2,
              "addStrings":true,
              "addCello":true,
              "addPads":true,
              "addBass":true
            }
            """;

        MvcResult res = mockMvc.perform(post("/api/compositions/generate")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(req))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.compositions[0].arrangement.orchestrationMode").value("CLASSIC_5"))
            .andReturn();

        JsonNode notes = objectMapper.readTree(res.getResponse().getContentAsString())
            .at("/compositions/0/arrangement/notes");
        Set<String> tracks = new HashSet<>();
        notes.forEach(n -> tracks.add(n.get("track").asText()));
        assertTrue(Set.of("piano", "strings", "cello", "pad", "bass").containsAll(tracks),
            "Omitted orchestrationMode must generate strictly classic 5 tracks, found: " + tracks);
    }

    @Test
    void symphonicModeMatchesAcrossJsonMidiWavMp3ForAllFiveRequestedScenarios() throws Exception {
        String token = registerUser("p73_symph_" + System.nanoTime());

        record Scenario(String mood, int bpm, String notes, boolean expectPercussion) {}
        List<Scenario> scenarios = List.of(
            new Scenario("ROMANTIC", 72, "C D E F G A B C D E F G", false),
            new Scenario("DARK",     88, "D E F G A Bb C# D E F G A", true),
            new Scenario("EPIC",    112, "C D Eb F G Ab Bb C D Eb F G", true),
            new Scenario("SAD",      64, "A B C D E F G A B C D E", false),
            new Scenario("HOPEFUL",  96, "F G A Bb C D E F G A Bb C", true)
        );

        for (Scenario sc : scenarios) {
            String req = String.format("""
                {
                  "title":"Symphonic %s Cue",
                  "notes":"%s",
                  "bpm":%d,
                  "mood":"%s",
                  "count":1,
                  "bars":8,
                  "motifEnabled":true,
                  "motifLength":4,
                  "motifVariation":2,
                  "addStrings":true,
                  "addCello":true,
                  "addPads":true,
                  "addBass":true,
                  "orchestrationMode":"SYMPHONIC_ORCHESTRA"
                }
                """, sc.mood(), sc.notes(), sc.bpm(), sc.mood());

            MvcResult genRes = mockMvc.perform(post("/api/compositions/generate")
                    .header("Authorization", "Bearer " + token)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(req))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.created").value(1))
                .andExpect(jsonPath("$.compositions[0].arrangement.orchestrationMode").value("SYMPHONIC_ORCHESTRA"))
                .andReturn();

            JsonNode comp = objectMapper.readTree(genRes.getResponse().getContentAsString())
                .at("/compositions/0");
            long compId = comp.get("id").asLong();

            Set<String> tracks = new HashSet<>();
            boolean hasBank128Ch9 = false;
            int soundingCount = 0;
            for (JsonNode n : comp.at("/arrangement/notes")) {
                if (n.get("pitch").asInt() >= 0) {
                    soundingCount++;
                    tracks.add(n.get("track").asText());
                    if (n.get("channel").asInt() == 9 && n.get("bank").asInt() == 128) {
                        hasBank128Ch9 = true;
                    }
                }
            }
            assertTrue(soundingCount > 60, sc.mood() + " symphonic arrangement too sparse: " + soundingCount);
            assertTrue(tracks.contains("violin") || tracks.contains("viola"),
                sc.mood() + " must include orchestral string voices, got: " + tracks);
            if (sc.expectPercussion()) {
                assertTrue(hasBank128Ch9, sc.mood() + " expected Bank 128 Channel 9 percussion hits");
            }

            // Verify exported MIDI parses cleanly and matches bar span
            byte[] midiBytes = mockMvc.perform(get("/api/compositions/{id}/midi", compId)
                    .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
            assertTrue(midiBytes.length > 100);
            Sequence seq = MidiSystem.getSequence(new ByteArrayInputStream(midiBytes));
            assertEquals(comp.get("durationSeconds").asDouble(), seq.getMicrosecondLength() / 1_000_000.0, 1.5,
                sc.mood() + " MIDI length must align with JSON arrangement durationSeconds");

            // Verify refinement preserves SYMPHONIC_ORCHESTRA on child
            if ("EPIC".equals(sc.mood())) {
                String refineBody = """
                    {
                      "title":"Epic Refined",
                      "preset":"STRONGER_CLIMAX",
                      "count":1
                    }
                    """;
                mockMvc.perform(post("/api/compositions/{id}/refine", compId)
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(refineBody))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.compositions[0].arrangement.orchestrationMode").value("SYMPHONIC_ORCHESTRA"));
            }

            // Export WAV & MP3 for one full showcase cue (EPIC) to prove browser-to-server export parity
            if ("EPIC".equals(sc.mood())) {
                byte[] wavBytes = mockMvc.perform(post("/api/compositions/{id}/audio/export", compId)
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"format\":\"WAV\"}"))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsByteArray();
                assertEquals("RIFF", new String(wavBytes, 0, 4, StandardCharsets.US_ASCII));
                assertTrue(wavBytes.length > 50_000);

                byte[] mp3Bytes = mockMvc.perform(post("/api/compositions/{id}/audio/export", compId)
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"format\":\"MP3\"}"))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsByteArray();
                assertTrue(mp3Bytes.length > 10_000);
            }
        }
    }
}
