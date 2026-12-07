package com.cinematic.bgm;

import com.cinematic.bgm.director.DirectorModels.*;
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

import javax.sound.midi.*;
import java.io.ByteArrayInputStream;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class Phase3CinematicIntelligenceTests {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    private EngineConfig baseConfig(int bars, int count, String archetype) {
        EngineConfig c = new EngineConfig();
        c.notes = new String[]{"A", "B", "C", "D", "E", "F", "G", "A", "B", "C", "D", "E"};
        c.bpm = 88;
        c.mood = "EMOTIONAL";
        c.bars = bars;
        c.melodiesToGenerate = count;
        c.motifEnabled = true;
        c.motifLength = 4;
        c.motifVariation = 2;
        c.addStrings = true;
        c.addCello = true;
        c.addPads = true;
        c.addBass = true;
        c.archetype = archetype;
        return c;
    }

    @Test
    void sectionAwareOrchestrationAndDynamicsEvolveAcrossIntroBuildupClimaxResolution() {
        for (int bars : new int[]{4, 8, 16}) {
            EngineConfig cfg = baseConfig(bars, 1, ArrangementArchetype.INTIMATE_SOLO_BUILD.name());
            CinematicEngineCore engine = new CinematicEngineCore(cfg);
            Composition comp = engine.generateBatch(Set.of()).compositions.get(0);
            ArrangementData arr = engine.buildArrangementData(comp);

            assertEquals(4, arr.sections.size(), "Expected 4 emotional sections for bars=" + bars);
            SectionArcInfo intro = arr.sections.get(0);
            SectionArcInfo climax = arr.sections.get(2);
            SectionArcInfo resolution = arr.sections.get(3);

            assertEquals("INTRO", intro.role);
            assertEquals("CLIMAX", climax.role);
            assertEquals("RESOLUTION", resolution.role);

            // In INTIMATE_SOLO_BUILD, Strings and Bass stay silent in Intro and enter by Climax
            long introStrings = arr.notes.stream()
                .filter(n -> "strings".equals(n.track) && n.bar >= intro.startBar && n.bar <= intro.endBar)
                .count();
            long climaxStrings = arr.notes.stream()
                .filter(n -> "strings".equals(n.track) && n.bar >= climax.startBar && n.bar <= climax.endBar)
                .count();
            assertEquals(0, introStrings, "INTIMATE_SOLO_BUILD should withhold strings during Intro (bars=" + bars + ")");
            assertTrue(climaxStrings > 0, "INTIMATE_SOLO_BUILD must bring strings in during Climax (bars=" + bars + ")");

            if (bars >= 8) {
                long introBass = arr.notes.stream()
                    .filter(n -> "bass".equals(n.track) && n.bar >= intro.startBar && n.bar <= intro.endBar)
                    .count();
                long climaxBass = arr.notes.stream()
                    .filter(n -> "bass".equals(n.track) && n.bar >= climax.startBar && n.bar <= climax.endBar)
                    .count();
                assertEquals(0, introBass, "INTIMATE_SOLO_BUILD should withhold bass in Intro");
                assertTrue(climaxBass > 0, "INTIMATE_SOLO_BUILD should engage bass in Climax");
            }

            // Dynamic curve: Climax average velocity must exceed Intro and Resolution
            double introAvgVel = avgVelocityInBars(arr, intro.startBar, intro.endBar);
            double climaxAvgVel = avgVelocityInBars(arr, climax.startBar, climax.endBar);
            double resAvgVel = avgVelocityInBars(arr, resolution.startBar, resolution.endBar);

            assertTrue(climaxAvgVel > introAvgVel + 5.0,
                "Climax avg velocity (" + climaxAvgVel + ") should clearly exceed Intro (" + introAvgVel + ")");
            assertTrue(climaxAvgVel > resAvgVel + 5.0,
                "Climax avg velocity (" + climaxAvgVel + ") should clearly exceed Resolution (" + resAvgVel + ")");

            // CC11 expression curve in arrangement must also peak in Climax
            double introCc11 = avgCcInBars(arr, 11, intro.startBar, intro.endBar);
            double climaxCc11 = avgCcInBars(arr, 11, climax.startBar, climax.endBar);
            double resCc11 = avgCcInBars(arr, 11, resolution.startBar, resolution.endBar);
            assertTrue(climaxCc11 > introCc11 && climaxCc11 > resCc11,
                "CC11 expression should peak in Climax: intro=" + introCc11 + " climax=" + climaxCc11 + " res=" + resCc11);
        }
    }

    @Test
    void midiExportContainsExpressiveControlChangesAndHonorsDisabledTracks() throws Exception {
        EngineConfig cfg = baseConfig(8, 1, ArrangementArchetype.SYMPHONIC_SWELL.name());
        cfg.addCello = false; // disabled track must have neither NOTE_ON nor CONTROL_CHANGE
        CinematicEngineCore engine = new CinematicEngineCore(cfg);
        Composition comp = engine.generateBatch(Set.of()).compositions.get(0);
        ArrangementData arr = engine.buildArrangementData(comp);

        assertFalse(arr.expressionEvents.isEmpty());
        assertFalse(arr.expressionEvents.stream().anyMatch(e -> "cello".equals(e.track)));

        byte[] midi = engine.writeMidiFromArrangement(arr);
        Sequence seq = MidiSystem.getSequence(new ByteArrayInputStream(midi));
        assertEquals(5, seq.getTracks().length);

        int cc11Count = 0;
        int cc1Count = 0;
        int cc64Count = 0;
        for (int t = 0; t < seq.getTracks().length; t++) {
            Track track = seq.getTracks()[t];
            for (int i = 0; i < track.size(); i++) {
                MidiMessage msg = track.get(i).getMessage();
                if (msg instanceof ShortMessage sm) {
                    if (t == 2) { // Cello track disabled
                        assertNotEquals(ShortMessage.NOTE_ON, sm.getCommand());
                        assertNotEquals(ShortMessage.CONTROL_CHANGE, sm.getCommand());
                    }
                    if (sm.getCommand() == ShortMessage.CONTROL_CHANGE) {
                        if (sm.getData1() == 11) cc11Count++;
                        if (sm.getData1() == 1) cc1Count++;
                        if (sm.getData1() == 64) cc64Count++;
                    }
                }
            }
        }

        assertTrue(cc11Count >= 16, "Expected CC11 expression events across tracks/bars, got " + cc11Count);
        assertTrue(cc1Count >= 4, "Expected CC1 modulation events on strings, got " + cc1Count);
        assertTrue(cc64Count >= 8, "Expected CC64 sustain pedal events on piano, got " + cc64Count);
    }

    @Test
    void structuralArchetypesProduceMeasurablyDifferentArrangements() {
        // Compare INTIMATE_SOLO_BUILD vs DRIVING_OSTINATO vs AMBIENT_DRIFT on actual ArrangementData
        CinematicEngineCore intimateEngine = new CinematicEngineCore(
            baseConfig(8, 1, ArrangementArchetype.INTIMATE_SOLO_BUILD.name())
        );
        CinematicEngineCore drivingEngine = new CinematicEngineCore(
            baseConfig(8, 1, ArrangementArchetype.DRIVING_OSTINATO.name())
        );
        CinematicEngineCore ambientEngine = new CinematicEngineCore(
            baseConfig(8, 1, ArrangementArchetype.AMBIENT_DRIFT.name())
        );

        ArrangementData intimate = intimateEngine.buildArrangementData(intimateEngine.generateBatch(Set.of()).compositions.get(0));
        ArrangementData driving = drivingEngine.buildArrangementData(drivingEngine.generateBatch(Set.of()).compositions.get(0));
        ArrangementData ambient = ambientEngine.buildArrangementData(ambientEngine.generateBatch(Set.of()).compositions.get(0));

        // 1. Intro track activity differs structurally: driving engages bass in bar 1, intimate/ambient do not
        long drivingIntroBass = driving.notes.stream().filter(n -> "bass".equals(n.track) && n.bar <= 2).count();
        long intimateIntroBass = intimate.notes.stream().filter(n -> "bass".equals(n.track) && n.bar <= 2).count();
        long ambientIntroBass = ambient.notes.stream().filter(n -> "bass".equals(n.track) && n.bar <= 2).count();
        assertTrue(drivingIntroBass > 0);
        assertEquals(0, intimateIntroBass);
        assertEquals(0, ambientIntroBass);

        // 2. Rhythmic density differs structurally: driving has significantly more sounding lead notes than ambient
        long drivingLeadNotes = driving.notes.stream().filter(n -> "piano".equals(n.track) && n.pitch >= 0).count();
        long ambientLeadNotes = ambient.notes.stream().filter(n -> "piano".equals(n.track) && n.pitch >= 0).count();
        assertTrue(drivingLeadNotes > ambientLeadNotes,
            "DRIVING_OSTINATO lead notes (" + drivingLeadNotes + ") should exceed AMBIENT_DRIFT (" + ambientLeadNotes + ")");

        // 3. Driving Climax omits piano sustain CC64 for crisp articulation, whereas Ambient uses sustain CC64
        SectionArcInfo drivingClimax = driving.sections.stream()
            .filter(s -> "CLIMAX".equals(s.role))
            .findFirst()
            .orElseThrow();
        SectionArcInfo ambientClimax = ambient.sections.stream()
            .filter(s -> "CLIMAX".equals(s.role))
            .findFirst()
            .orElseThrow();
        long drivingClimaxSustain = driving.expressionEvents.stream()
            .filter(e -> "piano".equals(e.track) && e.controller == 64
                && e.bar >= drivingClimax.startBar && e.bar <= drivingClimax.endBar)
            .count();
        long ambientClimaxSustain = ambient.expressionEvents.stream()
            .filter(e -> "piano".equals(e.track) && e.controller == 64
                && e.bar >= ambientClimax.startBar && e.bar <= ambientClimax.endBar)
            .count();
        assertEquals(0, drivingClimaxSustain);
        assertTrue(ambientClimaxSustain > 0);
    }

    @Test
    void autoBatchOf100UsesMultipleArchetypesAndMaintainsFullUniqueness() {
        for (int count : new int[]{1, 10, 100}) {
            EngineConfig cfg = baseConfig(8, count, null); // AUTO archetype selection
            CinematicEngineCore engine = new CinematicEngineCore(cfg);
            BatchResult batch = engine.generateBatch(Set.of());

            assertEquals(count, batch.created);
            assertFalse(batch.exhausted);

            Set<String> fps = new HashSet<>();
            Set<String> archetypes = new HashSet<>();
            for (Composition comp : batch.compositions) {
                assertTrue(fps.add(comp.fingerprint));
                archetypes.add(comp.archetype);
                ArrangementData arr = engine.buildArrangementData(comp);
                assertFalse(arr.sections.isEmpty());
                assertFalse(arr.expressionEvents.isEmpty());
            }
            if (count == 100) {
                assertTrue(archetypes.size() >= 3,
                    "Expected multiple structural archetypes across 100 cues, got " + archetypes);
            }
        }
    }

    @Test
    void directorPlanIntegratesWithPhase3SectionsArchetypeAndMidiExport() throws Exception {
        String regJson = "{\"username\":\"phase3user\",\"email\":\"phase3@example.com\",\"password\":\"password123\"}";
        MvcResult regRes = mockMvc.perform(post("/api/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(regJson))
            .andExpect(status().isCreated())
            .andReturn();
        String token = objectMapper.readTree(regRes.getResponse().getContentAsString()).get("token").asText();

        RuleBasedCreativeDirector director = new RuleBasedCreativeDirector();
        DirectorResponse dirRes = director.planScene(new SceneBriefRequest(
            "An intimate quiet letter at midnight building into an emotional orchestral memory",
            3, null, null, 8, null
        ));
        DirectorPlan plan = dirRes.interpretations().get(0);
        assertNotNull(plan.suggestedArchetype());

        Map<String, Object> req = new LinkedHashMap<>();
        req.put("title", plan.interpretationTitle());
        req.put("notes", plan.notes());
        req.put("bpm", plan.bpm());
        req.put("mood", plan.mood());
        req.put("count", 3);
        req.put("bars", plan.bars());
        req.put("motifEnabled", plan.motifEnabled());
        req.put("motifLength", plan.motifLength());
        req.put("motifVariation", plan.motifVariation());
        req.put("addStrings", plan.instrumentation().strings());
        req.put("addCello", plan.instrumentation().cello());
        req.put("addPads", plan.instrumentation().pads());
        req.put("addBass", plan.instrumentation().bass());
        req.put("sceneDescription", dirRes.sceneDescription());
        req.put("directorInterpretation", plan.interpretationTitle());
        req.put("emotionalArc", plan.emotionalArc());
        req.put("dynamicsSummary", plan.dynamicsSummary());
        req.put("archetype", plan.suggestedArchetype());
        req.put("sectionHints", plan.sections());

        MvcResult genRes = mockMvc.perform(post("/api/compositions/generate")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(req)))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.created").value(3))
            .andReturn();

        JsonNode comp = objectMapper.readTree(genRes.getResponse().getContentAsString())
            .get("compositions").get(0);
        long compId = comp.get("id").asLong();
        assertEquals(plan.suggestedArchetype(), comp.get("arrangement").get("archetype").asText());
        assertEquals(4, comp.get("arrangement").get("sections").size());
        assertTrue(comp.get("arrangement").get("expressionEvents").size() > 0);

        byte[] midi = mockMvc.perform(get("/api/compositions/" + compId + "/midi")
                .header("Authorization", "Bearer " + token))
            .andExpect(status().isOk())
            .andExpect(header().string("Content-Type", "audio/midi"))
            .andReturn().getResponse().getContentAsByteArray();

        Sequence seq = MidiSystem.getSequence(new ByteArrayInputStream(midi));
        boolean foundCc = false;
        for (Track track : seq.getTracks()) {
            for (int i = 0; i < track.size(); i++) {
                if (track.get(i).getMessage() instanceof ShortMessage sm
                        && sm.getCommand() == ShortMessage.CONTROL_CHANGE) {
                    foundCc = true;
                    break;
                }
            }
        }
        assertTrue(foundCc, "Exported MIDI must contain expressive CONTROL_CHANGE events");
    }

    private double avgVelocityInBars(ArrangementData arr, int startBar, int endBar) {
        return arr.notes.stream()
            .filter(n -> n.pitch >= 0 && n.bar >= startBar && n.bar <= endBar)
            .mapToInt(n -> n.velocity)
            .average()
            .orElse(0.0);
    }

    private double avgCcInBars(ArrangementData arr, int controller, int startBar, int endBar) {
        return arr.expressionEvents.stream()
            .filter(e -> e.controller == controller && e.bar >= startBar && e.bar <= endBar)
            .mapToInt(e -> e.value)
            .average()
            .orElse(0.0);
    }
}
