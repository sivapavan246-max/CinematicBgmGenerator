package com.cinematic.bgm;

import com.cinematic.bgm.engine.CinematicEngineCore;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import javax.sound.midi.MidiSystem;
import javax.sound.midi.Sequence;
import java.io.ByteArrayInputStream;
import java.util.*;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class CinematicBgmApiTests {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    private String registerAndGetToken(String username, String email) throws Exception {
        String registerJson = String.format(
            "{\"username\":\"%s\",\"email\":\"%s\",\"password\":\"password123\"}",
            username, email
        );
        MvcResult regRes = mockMvc.perform(post("/api/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(registerJson))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.token").isNotEmpty())
            .andReturn();
        return objectMapper.readTree(regRes.getResponse().getContentAsString()).get("token").asText();
    }

    @Test
    void fullAuthGenerateHistoryAndExportFlow() throws Exception {
        // 1. Metadata endpoint is public and defaults count to 100
        mockMvc.perform(get("/api/engine/metadata"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.moods[0]").value("EMOTIONAL"))
            .andExpect(jsonPath("$.defaults.count").value(100))
            .andExpect(jsonPath("$.limits.countMin").value(1))
            .andExpect(jsonPath("$.limits.countMax").value(100));

        // 2. Unauthenticated generation is rejected
        mockMvc.perform(get("/api/compositions"))
            .andExpect(status().isUnauthorized());

        // 3. Register a user
        String token = registerAndGetToken("composer1", "composer1@example.com");

        // 4. Generate composition
        String genJson = """
            {
              "title":"Moonlit Overpass",
              "notes":"C D E G A B C D E G A B",
              "bpm":82,
              "mood":"EMOTIONAL",
              "count":1,
              "bars":8,
              "motifEnabled":true,
              "motifLength":4,
              "motifVariation":2,
              "addStrings":true,
              "addCello":true,
              "addPads":true,
              "addBass":true
            }
            """;
        MvcResult genRes = mockMvc.perform(post("/api/compositions/generate")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(genJson))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.created").value(1))
            .andExpect(jsonPath("$.compositions[0].arrangement.notes").isArray())
            .andExpect(jsonPath("$.compositions[0].midiUrl").isNotEmpty())
            .andExpect(jsonPath("$.compositions[0].musicXmlUrl").isNotEmpty())
            .andReturn();

        long compId = objectMapper.readTree(genRes.getResponse().getContentAsString())
            .get("compositions").get(0).get("id").asLong();

        // 5. History lists it
        mockMvc.perform(get("/api/compositions")
                .header("Authorization", "Bearer " + token))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[0].id").value(compId));

        // 6. Export MIDI & MusicXML
        mockMvc.perform(get("/api/compositions/" + compId + "/midi")
                .header("Authorization", "Bearer " + token))
            .andExpect(status().isOk())
            .andExpect(header().string("Content-Type", "audio/midi"));

        mockMvc.perform(get("/api/compositions/" + compId + "/musicxml")
                .header("Authorization", "Bearer " + token))
            .andExpect(status().isOk());

        // 7. Delete composition
        mockMvc.perform(delete("/api/compositions/" + compId)
                .header("Authorization", "Bearer " + token))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.deleted").value(true));
    }

    @Test
    void enforcesCountValidation1To100() throws Exception {
        String token = registerAndGetToken("validator1", "validator1@example.com");

        String zeroCount = """
            {"notes":"C D E G A B C D E G A B","bpm":82,"mood":"EMOTIONAL","count":0,"bars":8,"motifEnabled":true,"motifLength":4,"motifVariation":2,"addStrings":true,"addCello":true,"addPads":true,"addBass":true}
            """;
        mockMvc.perform(post("/api/compositions/generate")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(zeroCount))
            .andExpect(status().isBadRequest());

        String overLimit = """
            {"notes":"C D E G A B C D E G A B","bpm":82,"mood":"EMOTIONAL","count":101,"bars":8,"motifEnabled":true,"motifLength":4,"motifVariation":2,"addStrings":true,"addCello":true,"addPads":true,"addBass":true}
            """;
        mockMvc.perform(post("/api/compositions/generate")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(overLimit))
            .andExpect(status().isBadRequest());
    }

    @Test
    void generatesBatchOf10AndStreamOf100UniqueCompositionsWithIndividualExports() throws Exception {
        String token = registerAndGetToken("batchuser", "batchuser@example.com");

        // Batch of 10 via standard endpoint
        String batch10Json = """
            {
              "title":"Solaris Suite",
              "notes":"A B C D E F G A B C D E",
              "bpm":90,
              "mood":"HOPEFUL",
              "count":10,
              "bars":8,
              "motifEnabled":true,
              "motifLength":4,
              "motifVariation":2,
              "addStrings":true,
              "addCello":true,
              "addPads":true,
              "addBass":true
            }
            """;
        MvcResult res10 = mockMvc.perform(post("/api/compositions/generate")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(batch10Json))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.requested").value(10))
            .andExpect(jsonPath("$.created").value(10))
            .andReturn();

        JsonNode root10 = objectMapper.readTree(res10.getResponse().getContentAsString());
        Set<Long> ids10 = new HashSet<>();
        Set<String> fps10 = new HashSet<>();
        for (JsonNode item : root10.get("compositions")) {
            assertTrue(ids10.add(item.get("id").asLong()));
            assertTrue(fps10.add(item.get("fingerprint").asText()));
        }
        assertEquals(10, ids10.size());

        // Batch of 100 via streaming endpoint with progress verification
        String batch100Json = """
            {
              "title":"Nebula Sketch",
              "notes":"C D E G A B C D E G A B",
              "bpm":84,
              "mood":"ROMANTIC",
              "count":100,
              "bars":8,
              "motifEnabled":true,
              "motifLength":4,
              "motifVariation":2,
              "addStrings":true,
              "addCello":true,
              "addPads":true,
              "addBass":true
            }
            """;
        MvcResult streamRes = mockMvc.perform(post("/api/compositions/generate/stream")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(batch100Json))
            .andExpect(status().isOk())
            .andReturn();

        String[] lines = streamRes.getResponse().getContentAsString().split("\\R");
        List<Integer> progressSteps = new ArrayList<>();
        JsonNode finalResult = null;
        for (String line : lines) {
            if (line.isBlank()) continue;
            JsonNode evt = objectMapper.readTree(line);
            String type = evt.get("type").asText();
            if ("progress".equals(type)) {
                progressSteps.add(evt.get("current").asInt());
                assertEquals(100, evt.get("requested").asInt());
            } else if ("complete".equals(type)) {
                finalResult = evt.get("result");
            }
        }

        assertNotNull(finalResult);
        assertEquals(100, finalResult.get("requested").asInt());
        assertEquals(100, finalResult.get("created").asInt());
        assertEquals(100, progressSteps.size());
        assertEquals(1, progressSteps.get(0));
        assertEquals(100, progressSteps.get(99));

        JsonNode comps100 = finalResult.get("compositions");
        assertEquals(100, comps100.size());

        Set<Long> ids100 = new HashSet<>();
        Set<String> fps100 = new HashSet<>();
        for (JsonNode comp : comps100) {
            assertTrue(ids100.add(comp.get("id").asLong()));
            assertTrue(fps100.add(comp.get("fingerprint").asText()));
            assertEquals(84, comp.get("bpm").asInt());
            assertEquals("ROMANTIC", comp.get("mood").asText());
            assertEquals(8, comp.get("bars").asInt());
            assertTrue(comp.get("arrangement").get("notes").size() > 0);
        }

        // Verify individual MIDI & MusicXML exports for first, middle, and last items
        for (int idx : new int[]{0, 49, 99}) {
            JsonNode comp = comps100.get(idx);
            byte[] midiBytes = mockMvc.perform(get(comp.get("midiUrl").asText())
                    .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "audio/midi"))
                .andReturn().getResponse().getContentAsByteArray();

            Sequence seq = MidiSystem.getSequence(new ByteArrayInputStream(midiBytes));
            assertEquals(5, seq.getTracks().length);

            String xml = mockMvc.perform(get(comp.get("musicXmlUrl").asText())
                    .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
            assertTrue(xml.contains("<score-partwise version=\"4.0\">"));
            assertTrue(xml.contains("<per-minute>84</per-minute>"));
        }
    }

    @Test
    void concurrentUsersGenerateWithoutConfigurationInterference() throws Exception {
        String tokenA = registerAndGetToken("concurrentA", "concurrentA@example.com");
        String tokenB = registerAndGetToken("concurrentB", "concurrentB@example.com");

        String reqA = """
            {
              "title":"User A Sad Cue",
              "notes":"C D Eb F G Ab Bb C D Eb F G",
              "bpm":72,
              "mood":"SAD",
              "count":20,
              "bars":6,
              "motifEnabled":true,
              "motifLength":3,
              "motifVariation":1,
              "addStrings":true,
              "addCello":false,
              "addPads":true,
              "addBass":false
            }
            """;

        String reqB = """
            {
              "title":"User B Epic Cue",
              "notes":"D E F# G A B C# D E F# G A",
              "bpm":132,
              "mood":"EPIC",
              "count":20,
              "bars":10,
              "motifEnabled":true,
              "motifLength":5,
              "motifVariation":2,
              "addStrings":false,
              "addCello":true,
              "addPads":false,
              "addBass":true
            }
            """;

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        Callable<JsonNode> taskA = () -> {
            ready.countDown();
            start.await(5, TimeUnit.SECONDS);
            MvcResult r = mockMvc.perform(post("/api/compositions/generate")
                    .header("Authorization", "Bearer " + tokenA)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(reqA))
                .andExpect(status().isCreated())
                .andReturn();
            return objectMapper.readTree(r.getResponse().getContentAsString());
        };

        Callable<JsonNode> taskB = () -> {
            ready.countDown();
            start.await(5, TimeUnit.SECONDS);
            MvcResult r = mockMvc.perform(post("/api/compositions/generate")
                    .header("Authorization", "Bearer " + tokenB)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(reqB))
                .andExpect(status().isCreated())
                .andReturn();
            return objectMapper.readTree(r.getResponse().getContentAsString());
        };

        Future<JsonNode> futA = pool.submit(taskA);
        Future<JsonNode> futB = pool.submit(taskB);
        assertTrue(ready.await(5, TimeUnit.SECONDS));
        start.countDown();

        JsonNode resA = futA.get(30, TimeUnit.SECONDS);
        JsonNode resB = futB.get(30, TimeUnit.SECONDS);
        pool.shutdown();

        assertEquals(20, resA.get("created").asInt());
        assertEquals(20, resB.get("created").asInt());

        Set<Integer> allowedA = Set.of(0, 2, 3, 5, 7, 8, 10); // C D Eb F G Ab Bb
        Set<Integer> allowedB = Set.of(2, 4, 6, 7, 9, 11, 1); // D E F# G A B C#

        for (JsonNode comp : resA.get("compositions")) {
            assertEquals(72, comp.get("bpm").asInt());
            assertEquals("SAD", comp.get("mood").asText());
            assertEquals(6, comp.get("bars").asInt());
            assertTrue(comp.get("addStrings").asBoolean());
            assertFalse(comp.get("addCello").asBoolean());
            assertTrue(comp.get("addPads").asBoolean());
            assertFalse(comp.get("addBass").asBoolean());
            for (JsonNode n : comp.get("arrangement").get("notes")) {
                String track = n.get("track").asText();
                assertNotEquals("cello", track);
                assertNotEquals("bass", track);
                int pitch = n.get("pitch").asInt();
                if (pitch >= 0) {
                    assertTrue(allowedA.contains(Math.floorMod(pitch, 12)));
                }
            }
        }

        for (JsonNode comp : resB.get("compositions")) {
            assertEquals(132, comp.get("bpm").asInt());
            assertEquals("EPIC", comp.get("mood").asText());
            assertEquals(10, comp.get("bars").asInt());
            assertFalse(comp.get("addStrings").asBoolean());
            assertTrue(comp.get("addCello").asBoolean());
            assertFalse(comp.get("addPads").asBoolean());
            assertTrue(comp.get("addBass").asBoolean());
            for (JsonNode n : comp.get("arrangement").get("notes")) {
                String track = n.get("track").asText();
                assertNotEquals("strings", track);
                assertNotEquals("pad", track);
                int pitch = n.get("pitch").asInt();
                if (pitch >= 0) {
                    assertTrue(allowedB.contains(Math.floorMod(pitch, 12)));
                }
            }
        }

        // Verify user isolation in history
        MvcResult histA = mockMvc.perform(get("/api/compositions")
                .header("Authorization", "Bearer " + tokenA))
            .andExpect(status().isOk())
            .andReturn();
        JsonNode listA = objectMapper.readTree(histA.getResponse().getContentAsString());
        assertEquals(20, listA.size());
        for (JsonNode item : listA) {
            assertEquals("SAD", item.get("mood").asText());
        }
    }

    @Test
    void preservesScaleAndDiatonicChordsAcrossPresetsInApi() throws Exception {
        String token = registerAndGetToken("theoryuser", "theoryuser@example.com");

        String[][] presetCases = {
            {"C D E G A B C D E G A B", "C", "Major Hexatonic", "C"},
            {"A B C D E F G A B C D E", "A", "Natural Minor (Aeolian)", "Am"},
            {"D E F G A B C D E F G A", "D", "Dorian", "Dm"},
            {"C# D E F# G# A B C# D E F# G#", "C#", "Phrygian", "C#m"},
            {"F G A B C D E F G A B C", "F", "Lydian", "F"}
        };

        for (String[] preset : presetCases) {
            String req = String.format("""
                {
                  "notes":"%s",
                  "bpm":84,
                  "mood":"EMOTIONAL",
                  "count":3,
                  "bars":8,
                  "motifEnabled":true,
                  "motifLength":4,
                  "motifVariation":2,
                  "addStrings":true,
                  "addCello":true,
                  "addPads":true,
                  "addBass":true
                }
                """, preset[0]);

            MvcResult res = mockMvc.perform(post("/api/compositions/generate")
                    .header("Authorization", "Bearer " + token)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(req))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.created").value(3))
                .andReturn();

            JsonNode root = objectMapper.readTree(res.getResponse().getContentAsString());
            for (JsonNode comp : root.get("compositions")) {
                JsonNode arr = comp.get("arrangement");
                assertEquals(preset[1], arr.get("tonicNoteName").asText());
                assertEquals(preset[2], arr.get("scaleName").asText());
                JsonNode chords = arr.get("chords");
                assertEquals(8, chords.size());
                JsonNode lastChord = chords.get(chords.size() - 1);
                assertEquals(preset[3], lastChord.get("chordSymbol").asText());
                assertNotNull(lastChord.get("romanNumeral").asText());
                assertNotNull(lastChord.get("quality").asText());
            }
        }
    }
}
