package com.cinematic.bgm;

import com.cinematic.bgm.director.CreativeDirectorPort;
import com.cinematic.bgm.director.DirectorModels.*;
import com.cinematic.bgm.director.OllamaCreativeDirectorAdapter;
import com.cinematic.bgm.director.RuleBasedCreativeDirector;
import com.cinematic.bgm.engine.CinematicEngineCore;
import com.cinematic.bgm.engine.CinematicEngineCore.*;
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

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class CreativeDirectorTests {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private CreativeDirectorPort creativeDirector;

    @Test
    void activeBeanDefaultsToOfflineRuleBasedDirector() {
        DirectorProviderInfo info = creativeDirector.providerInfo();
        assertEquals("rule", info.providerId());
        assertTrue(info.offlineCapable());
        assertFalse(info.externalAiEnabled());
    }

    @Test
    void analyzesContrastingScenesAndProducesDistinctEngineCompatiblePlans() {
        RuleBasedCreativeDirector director = new RuleBasedCreativeDirector();

        // 1. Sad/grief scene
        DirectorResponse sadRes = director.planScene(new SceneBriefRequest(
            "A quiet winter farewell in the rain after a heartbreaking loss",
            3, null, null, null, null
        ));
        assertEquals(3, sadRes.interpretations().size());
        DirectorPlan sadPrimary = sadRes.interpretations().get(0);
        assertEquals("SAD", sadPrimary.mood());
        assertTrue(sadPrimary.bpm() < 80, "Expected slow tempo for sad scene, got " + sadPrimary.bpm());
        assertEquals("A", sadPrimary.harmony().tonicNote());

        // 2. Cosmic wonder scene -> Lydian
        DirectorResponse spaceRes = director.planScene(new SceneBriefRequest(
            "Floating among cosmic stars in quiet wonder and hopeful light",
            3, null, null, null, null
        ));
        DirectorPlan spacePrimary = spaceRes.interpretations().get(0);
        assertEquals("HOPEFUL", spacePrimary.mood());
        assertEquals("Lydian", spacePrimary.harmony().scaleName());
        assertEquals("F", spacePrimary.harmony().tonicNote());

        // 3. Ancient desert ominous ritual -> Phrygian
        DirectorResponse phrygianRes = director.planScene(new SceneBriefRequest(
            "Ancient cursed desert temple ritual with ominous tension",
            3, null, null, null, null
        ));
        DirectorPlan phrygianPrimary = phrygianRes.interpretations().get(0);
        assertEquals("DARK", phrygianPrimary.mood());
        assertEquals("Phrygian", phrygianPrimary.harmony().scaleName());
        assertEquals("C#", phrygianPrimary.harmony().tonicNote());

        // 4. Epic battle scene -> high tempo + full ensemble
        DirectorResponse epicRes = director.planScene(new SceneBriefRequest(
            "Colossal battle charge across mountains at full orchestral glory",
            5, null, null, null, null
        ));
        assertEquals(5, epicRes.interpretations().size());
        DirectorPlan epicPrimary = epicRes.interpretations().get(0);
        assertEquals("EPIC", epicPrimary.mood());
        assertTrue(epicPrimary.bpm() >= 100);
        assertTrue(epicPrimary.instrumentation().strings());
        assertTrue(epicPrimary.instrumentation().bass());

        // Every interpretation must be distinct and directly executable by CinematicEngineCore
        Set<String> signatures = new HashSet<>();
        for (DirectorPlan plan : epicRes.interpretations()) {
            assertFalse(plan.sections().isEmpty());
            assertEquals(1, plan.sections().get(0).startBar());
            assertEquals(plan.bars(), plan.sections().get(plan.sections().size() - 1).endBar());
            assertFalse(plan.emotionalArc().isBlank());
            assertFalse(plan.dynamicsSummary().isBlank());

            String sig = plan.mood() + "|" + plan.bpm() + "|" + plan.notes() + "|"
                + plan.instrumentation().strings() + "|" + plan.instrumentation().cello() + "|"
                + plan.instrumentation().pads() + "|" + plan.instrumentation().bass();
            assertTrue(signatures.add(sig), "Interpretations should be distinct: " + sig);

            EngineConfig cfg = new EngineConfig();
            cfg.notes = plan.notes().split("\\s+");
            cfg.bpm = plan.bpm();
            cfg.mood = plan.mood();
            cfg.bars = plan.bars();
            cfg.melodiesToGenerate = 2;
            cfg.motifEnabled = plan.motifEnabled();
            cfg.motifLength = plan.motifLength();
            cfg.motifVariation = plan.motifVariation();
            cfg.addStrings = plan.instrumentation().strings();
            cfg.addCello = plan.instrumentation().cello();
            cfg.addPads = plan.instrumentation().pads();
            cfg.addBass = plan.instrumentation().bass();

            CinematicEngineCore engine = new CinematicEngineCore(cfg);
            BatchResult batch = engine.generateBatch(Set.of());
            assertEquals(2, batch.created);
        }
    }

    @Test
    void ollamaAdapterFallsBackGracefullyWhenUnreachable() {
        OllamaCreativeDirectorAdapter adapter = new OllamaCreativeDirectorAdapter(
            objectMapper, "http://127.0.0.1:59999", "qwen2.5:7b-instruct"
        );
        DirectorResponse res = adapter.planScene(new SceneBriefRequest(
            "A tense midnight pursuit through narrow alleys", 2, null, null, null, null
        ));
        assertEquals("FALLBACK_ACTIVE", res.provider().status());
        assertEquals(2, res.interpretations().size());
    }

    @Test
    void directorEndpointAuthValidationAndEndToEndEngineIntegration() throws Exception {
        // 1. Unauthenticated requests rejected
        mockMvc.perform(get("/api/director/status"))
            .andExpect(status().isUnauthorized());

        mockMvc.perform(post("/api/director/plan")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"sceneDescription\":\"Sunrise over ocean\"}"))
            .andExpect(status().isUnauthorized());

        // 2. Register user
        String regJson = "{\"username\":\"directoruser\",\"email\":\"director@example.com\",\"password\":\"password123\"}";
        MvcResult regRes = mockMvc.perform(post("/api/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(regJson))
            .andExpect(status().isCreated())
            .andReturn();
        String token = objectMapper.readTree(regRes.getResponse().getContentAsString()).get("token").asText();

        // 3. Status endpoint works when authenticated
        mockMvc.perform(get("/api/director/status")
                .header("Authorization", "Bearer " + token))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.providerId").value("rule"))
            .andExpect(jsonPath("$.offlineCapable").value(true));

        // 4. Validation rejects blank scene and out-of-range interpretationCount
        mockMvc.perform(post("/api/director/plan")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"sceneDescription\":\"   \",\"interpretationCount\":3}"))
            .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/director/plan")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"sceneDescription\":\"Peaceful dawn\",\"interpretationCount\":11}"))
            .andExpect(status().isBadRequest());

        // 5. Plan scene via API
        String sceneReq = """
            {
              "sceneDescription":"A medieval knight riding through misty forest ruins into hopeful dawn",
              "interpretationCount":3
            }
            """;
        MvcResult planRes = mockMvc.perform(post("/api/director/plan")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(sceneReq))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.interpretations.length()").value(3))
            .andExpect(jsonPath("$.interpretations[0].sections").isArray())
            .andExpect(jsonPath("$.interpretations[0].harmony.notesPool").isNotEmpty())
            .andReturn();

        JsonNode planRoot = objectMapper.readTree(planRes.getResponse().getContentAsString());
        JsonNode chosen = planRoot.get("interpretations").get(0);

        // 6. Generate 10 unique compositions from the chosen DirectorPlan
        Map<String, Object> genPayload = new LinkedHashMap<>();
        genPayload.put("title", chosen.get("interpretationTitle").asText());
        genPayload.put("notes", chosen.get("notes").asText());
        genPayload.put("bpm", chosen.get("bpm").asInt());
        genPayload.put("mood", chosen.get("mood").asText());
        genPayload.put("count", 10);
        genPayload.put("bars", chosen.get("bars").asInt());
        genPayload.put("motifEnabled", chosen.get("motifEnabled").asBoolean());
        genPayload.put("motifLength", chosen.get("motifLength").asInt());
        genPayload.put("motifVariation", chosen.get("motifVariation").asInt());
        genPayload.put("addStrings", chosen.get("instrumentation").get("strings").asBoolean());
        genPayload.put("addCello", chosen.get("instrumentation").get("cello").asBoolean());
        genPayload.put("addPads", chosen.get("instrumentation").get("pads").asBoolean());
        genPayload.put("addBass", chosen.get("instrumentation").get("bass").asBoolean());
        genPayload.put("sceneDescription", planRoot.get("sceneDescription").asText());
        genPayload.put("directorInterpretation", chosen.get("interpretationTitle").asText());
        genPayload.put("emotionalArc", chosen.get("emotionalArc").asText());
        genPayload.put("dynamicsSummary", chosen.get("dynamicsSummary").asText());

        MvcResult genRes = mockMvc.perform(post("/api/compositions/generate")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(genPayload)))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.created").value(10))
            .andReturn();

        JsonNode genRoot = objectMapper.readTree(genRes.getResponse().getContentAsString());
        JsonNode firstComp = genRoot.get("compositions").get(0);
        long firstId = firstComp.get("id").asLong();
        assertEquals(planRoot.get("sceneDescription").asText(),
            firstComp.get("arrangement").get("sceneDescription").asText());
        assertEquals(chosen.get("interpretationTitle").asText(),
            firstComp.get("arrangement").get("directorInterpretation").asText());

        // 7. History, MIDI, and MusicXML export remain fully compatible
        mockMvc.perform(get("/api/compositions")
                .header("Authorization", "Bearer " + token))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(10));

        byte[] midi = mockMvc.perform(get("/api/compositions/" + firstId + "/midi")
                .header("Authorization", "Bearer " + token))
            .andExpect(status().isOk())
            .andExpect(header().string("Content-Type", "audio/midi"))
            .andReturn().getResponse().getContentAsByteArray();
        Sequence seq = MidiSystem.getSequence(new ByteArrayInputStream(midi));
        assertEquals(5, seq.getTracks().length);

        String xml = mockMvc.perform(get("/api/compositions/" + firstId + "/musicxml")
                .header("Authorization", "Bearer " + token))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString();
        assertTrue(xml.contains("<score-partwise version=\"4.0\">"));
    }
}
