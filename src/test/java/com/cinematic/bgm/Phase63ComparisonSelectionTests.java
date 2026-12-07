package com.cinematic.bgm;

import com.cinematic.bgm.audio.AudioModels.*;
import com.cinematic.bgm.audio.AudioRendererPort;
import com.cinematic.bgm.engine.CinematicEngineCore;
import com.cinematic.bgm.engine.CinematicEngineCore.*;
import com.cinematic.bgm.engine.CompositionIdentityAnalyzer;
import com.cinematic.bgm.engine.CompositionIdentityAnalyzer.FeatureProfile;
import com.cinematic.bgm.engine.MotifSentenceEngine.BarPlan;
import com.cinematic.bgm.engine.MotifSentenceEngine.MelodicTransform;
import com.cinematic.bgm.engine.MotifSentenceEngine.SentenceFunction;
import com.cinematic.bgm.service.AudioRenderJobService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import javax.sound.midi.MidiSystem;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class Phase63ComparisonSelectionTests {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private AudioRenderJobService audioRenderJobService;

    @Autowired
    private AudioRendererPort audioRenderer;

    private String registerUser(String tag) throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 6);
        String username = "p63_" + tag + "_" + suffix;
        String body = String.format(Locale.ROOT,
            "{\"username\":\"%s\",\"email\":\"%s@example.com\",\"password\":\"password123\"}",
            username, username);
        MvcResult res = mockMvc.perform(post("/api/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
            .andExpect(status().isCreated())
            .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString()).get("token").asText();
    }

    private EngineConfig sampleConfig(String notesStr, String mood, int bpm, int bars, int count) {
        EngineConfig cfg = new EngineConfig();
        cfg.notes = notesStr.split("\\s+");
        cfg.mood = mood;
        cfg.bpm = bpm;
        cfg.bars = bars;
        cfg.melodiesToGenerate = count;
        cfg.motifEnabled = true;
        cfg.motifLength = 4;
        cfg.motifVariation = 2;
        cfg.addStrings = true;
        cfg.addCello = true;
        cfg.addPads = true;
        cfg.addBass = true;
        return cfg;
    }

    // 1. Deterministic repeatability & exact duplicate filtering
    @Test
    void deterministicGenerationAndExactDuplicateRejectionWork() {
        EngineConfig cfg1 = sampleConfig("D E F G A B C D E F G A", "EMOTIONAL", 84, 8, 5);
        EngineConfig cfg2 = sampleConfig("D E F G A B C D E F G A", "EMOTIONAL", 84, 8, 5);

        BatchResult b1 = new CinematicEngineCore(cfg1, 6301L).generateBatch(Set.of());
        BatchResult b2 = new CinematicEngineCore(cfg2, 6301L).generateBatch(Set.of());

        assertEquals(5, b1.created);
        assertEquals(5, b2.created);
        for (int i = 0; i < 5; i++) {
            assertEquals(b1.compositions.get(i).fingerprint, b2.compositions.get(i).fingerprint,
                "Identical seeds and inputs must produce identical compositions");
        }

        // Known fingerprints block exact duplicates cleanly
        Set<String> knownHashes = new HashSet<>();
        for (Composition c : b1.compositions) {
            knownHashes.add(CinematicEngineCore.sha256Hex(c.fingerprint));
        }
        BatchResult b3 = new CinematicEngineCore(sampleConfig("D E F G A B C D E F G A", "EMOTIONAL", 84, 8, 5), 6301L)
            .generateBatch(knownHashes);
        assertEquals(5, b3.created);
        for (Composition c : b3.compositions) {
            assertFalse(knownHashes.contains(CinematicEngineCore.sha256Hex(c.fingerprint)),
                "Must never emit exact duplicate of an already known fingerprint");
        }
    }

    // 2. Near-duplicate detection vs shared key/scale/chords & intentional similarity tolerance
    @Test
    void nearDuplicateDetectionHandlesSingleNoteTweaksWithoutRejectingSharedScaleOrChords() {
        EngineConfig cfg = sampleConfig("A B C D E F G A B C D E", "SAD", 76, 8, 1);
        CinematicEngineCore core = new CinematicEngineCore(cfg, 6302L);
        Composition base = core.compose();
        FeatureProfile baseProf = CompositionIdentityAnalyzer.extractProfile(base, cfg);

        // Clone composition and alter only 1 non-structural note in bar 7 -> near-duplicate
        Composition tweaked = cloneComposition(base);
        List<NoteEvent> bar7 = new ArrayList<>(tweaked.bars.get(6));
        if (!bar7.isEmpty()) {
            NoteEvent old = bar7.get(bar7.size() - 1);
            NoteEvent modified = new NoteEvent(old.pitch >= 0 ? old.pitch + 2 : 72, old.eighths, old.velocity);
            bar7.set(bar7.size() - 1, modified);
            tweaked.bars.set(6, bar7);
        }
        FeatureProfile tweakedProf = CompositionIdentityAnalyzer.extractProfile(tweaked, cfg);
        double nearSim = CompositionIdentityAnalyzer.computeSimilarity(baseProf, tweakedProf);
        assertTrue(nearSim >= CompositionIdentityAnalyzer.NEAR_DUPLICATE_THRESHOLD,
            "Trivial single-note tweak must be recognized as near-duplicate (sim=" + nearSim + ")");

        // Construct another composition sharing EXACT key, scale, and chord progression but distinct melody/rhythm/orchestration
        Composition sameChordsDiffMelody = cloneComposition(base);
        sameChordsDiffMelody.archetype = "DRIVING_OSTINATO";
        sameChordsDiffMelody.rhythmProfile = "DRIVING";
        sameChordsDiffMelody.contourProfile = "ASCENDING";
        sameChordsDiffMelody.stringsEntryBar = 1;
        sameChordsDiffMelody.phrasePlan = new ArrayList<>();
        for (int b = 0; b < 8; b++) {
            sameChordsDiffMelody.phrasePlan.add(new BarPlan(b,
                SentenceFunction.CONSEQUENT_CALL,
                b % 2 == 0 ? MelodicTransform.INVERSION : MelodicTransform.DIMINUTION,
                2, b == 5 ? 7 : 0));
            List<NoteEvent> denseRisingBar = List.of(
                new NoteEvent(60 + b, 1, 75), new NoteEvent(62 + b, 1, 78),
                new NoteEvent(64 + b, 1, 80), new NoteEvent(67 + b, 1, 82),
                new NoteEvent(69 + b, 2, 85), new NoteEvent(72 + b, 2, 88)
            );
            sameChordsDiffMelody.bars.set(b, denseRisingBar);
        }
        FeatureProfile diffMelodyProf = CompositionIdentityAnalyzer.extractProfile(sameChordsDiffMelody, cfg);
        double sharedChordsSim = CompositionIdentityAnalyzer.computeSimilarity(baseProf, diffMelodyProf);
        assertTrue(sharedChordsSim < CompositionIdentityAnalyzer.NEAR_DUPLICATE_THRESHOLD,
            "Compositions sharing key/scale/chords but distinct melody & orchestration must NOT be rejected (sim=" + sharedChordsSim + ")");

        // Constrained intentional variations still preserve requested count without collapsing
        EngineConfig tightCfg = sampleConfig("C D E G A B C D E G A B", "EMOTIONAL", 80, 8, 8);
        tightCfg.motifVariation = 0;
        BatchResult tightBatch = new CinematicEngineCore(tightCfg, 6303L).generateBatch(Set.of());
        assertEquals(8, tightBatch.created, "Intentional similar scene variations must preserve requested count");
        assertNotNull(tightBatch.similaritySummary);
        assertFalse(tightBatch.similaritySummary.isBlank());
    }

    // 3. Comparison API, custom scale preservation, 5-track comparison, and difference highlights
    @Test
    void comparisonApiPreservesCustomPoolInspectsAllFiveTracksAndHighlightsDifferences() throws Exception {
        String token = registerUser("compare");
        String customNotes = "C Db E F G Ab B C Db E F G";
        String batchPayload = String.format(Locale.ROOT, """
            {
              "title": "Desert Ritual Suite",
              "notes": "%s",
              "bpm": 86,
              "mood": "DARK",
              "count": 3,
              "bars": 8,
              "motifEnabled": true,
              "motifLength": 4,
              "motifVariation": 2,
              "addStrings": true,
              "addCello": true,
              "addPads": true,
              "addBass": true
            }
            """, customNotes);

        MvcResult genRes = mockMvc.perform(post("/api/compositions/generate")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(batchPayload))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.created").value(3))
            .andExpect(jsonPath("$.batchId").isNotEmpty())
            .andExpect(jsonPath("$.similaritySummary").isNotEmpty())
            .andReturn();

        JsonNode genJson = objectMapper.readTree(genRes.getResponse().getContentAsString());
        List<Long> ids = new ArrayList<>();
        for (JsonNode c : genJson.get("compositions")) {
            ids.add(c.get("id").asLong());
            assertTrue(customNotes.equalsIgnoreCase(c.get("notesInput").asText()),
                "Custom note pool must not be silently changed: " + c.get("notesInput").asText());
            assertEquals(86, c.get("bpm").asInt());
            assertEquals(8, c.get("bars").asInt());
            assertTrue(c.get("variationLabel").asText().length() > 3);
        }

        String idsParam = ids.get(0) + "," + ids.get(1) + "," + ids.get(2);
        MvcResult cmpRes = mockMvc.perform(get("/api/compositions/compare?ids=" + idsParam)
                .header("Authorization", "Bearer " + token))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items.length()").value(3))
            .andExpect(jsonPath("$.keyDifferences").isArray())
            .andReturn();

        JsonNode cmpJson = objectMapper.readTree(cmpRes.getResponse().getContentAsString());
        for (JsonNode item : cmpJson.get("items")) {
            assertEquals("DARK", item.get("mood").asText());
            assertEquals(86, item.get("bpm").asInt());
            assertEquals(8, item.get("bars").asInt());
            assertTrue(item.get("chordLabels").size() == 8);
            assertTrue(item.get("motifContourTokens").size() >= 1);
            assertEquals(5, item.get("tracks").size(), "Comparison must expose all 5 tracks");
            Set<String> trackIds = new HashSet<>();
            for (JsonNode tr : item.get("tracks")) {
                trackIds.add(tr.get("trackId").asText());
            }
            assertEquals(Set.of("piano", "strings", "cello", "pad", "bass"), trackIds);
        }
    }

    // 4. Favourites, Preferred selection, non-destructive unfavourite, and strict user ownership
    @Test
    void favouriteSelectionPersistenceAndUserOwnershipEnforcedStrictly() throws Exception {
        String tokenA = registerUser("ownerA");
        String tokenB = registerUser("ownerB");

        String payload = """
            {
              "title": "Dawn Chorus",
              "notes": "C D E F G A B C D E F G",
              "bpm": 88,
              "mood": "HOPEFUL",
              "count": 2,
              "bars": 8,
              "motifEnabled": true,
              "motifLength": 4,
              "motifVariation": 2,
              "addStrings": true,
              "addCello": true,
              "addPads": true,
              "addBass": true
            }
            """;
        MvcResult resA = mockMvc.perform(post("/api/compositions/generate")
                .header("Authorization", "Bearer " + tokenA)
                .contentType(MediaType.APPLICATION_JSON)
                .content(payload))
            .andExpect(status().isCreated())
            .andReturn();

        JsonNode arrA = objectMapper.readTree(resA.getResponse().getContentAsString()).get("compositions");
        long idA1 = arrA.get(0).get("id").asLong();
        long idA2 = arrA.get(1).get("id").asLong();

        // Mark idA1 favourite
        mockMvc.perform(patch("/api/compositions/" + idA1 + "/favourite")
                .header("Authorization", "Bearer " + tokenA)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"value\":true}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.favourite").value(true));

        // Select idA2 as preferred in this batch, then switch selection to idA1 (only 1 selected in batch)
        mockMvc.perform(patch("/api/compositions/" + idA2 + "/select")
                .header("Authorization", "Bearer " + tokenA)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"value\":true}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.selected").value(true));

        mockMvc.perform(patch("/api/compositions/" + idA1 + "/select")
                .header("Authorization", "Bearer " + tokenA)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"value\":true}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.selected").value(true));

        // Confirm idA2 was unselected cleanly while staying intact
        mockMvc.perform(get("/api/compositions/" + idA2)
                .header("Authorization", "Bearer " + tokenA))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.selected").value(false));

        // Filter endpoints reflect persisted state
        mockMvc.perform(get("/api/compositions?filter=FAVOURITES")
                .header("Authorization", "Bearer " + tokenA))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(1))
            .andExpect(jsonPath("$[0].id").value(idA1));

        mockMvc.perform(get("/api/compositions?filter=SELECTED")
                .header("Authorization", "Bearer " + tokenA))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(1))
            .andExpect(jsonPath("$[0].id").value(idA1));

        // Unfavourite MUST NOT delete the composition
        mockMvc.perform(patch("/api/compositions/" + idA1 + "/favourite")
                .header("Authorization", "Bearer " + tokenA)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"value\":false}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.favourite").value(false));

        mockMvc.perform(get("/api/compositions/" + idA1)
                .header("Authorization", "Bearer " + tokenA))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.id").value(idA1));

        // User B CANNOT view, favourite, select, compare, refine, or delete User A's compositions
        mockMvc.perform(get("/api/compositions/" + idA1).header("Authorization", "Bearer " + tokenB))
            .andExpect(status().isNotFound());
        mockMvc.perform(patch("/api/compositions/" + idA1 + "/favourite").header("Authorization", "Bearer " + tokenB)
                .contentType(MediaType.APPLICATION_JSON).content("{\"value\":true}"))
            .andExpect(status().isNotFound());
        mockMvc.perform(patch("/api/compositions/" + idA1 + "/select").header("Authorization", "Bearer " + tokenB)
                .contentType(MediaType.APPLICATION_JSON).content("{\"value\":true}"))
            .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/compositions/" + idA1 + "/refine").header("Authorization", "Bearer " + tokenB)
                .contentType(MediaType.APPLICATION_JSON).content("{\"preset\":\"MORE_DRAMATIC\"}"))
            .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/compositions/compare?ids=" + idA1).header("Authorization", "Bearer " + tokenB))
            .andExpect(status().isNotFound());
        mockMvc.perform(delete("/api/compositions/" + idA1).header("Authorization", "Bearer " + tokenB))
            .andExpect(status().isNotFound());
    }

    // 5. Refinement workflow creates new variation(s) and preserves parent score, notes & exports bit-for-bit
    @Test
    void refinementCreatesNewVariationsWithoutModifyingOriginalCompositionOrExports() throws Exception {
        String token = registerUser("refine");
        String genBody = """
            {
              "title": "Winter Farewell",
              "notes": "A B C D E F G A B C D E",
              "bpm": 74,
              "mood": "SAD",
              "count": 1,
              "bars": 8,
              "motifEnabled": true,
              "motifLength": 4,
              "motifVariation": 1,
              "addStrings": true,
              "addCello": true,
              "addPads": true,
              "addBass": true
            }
            """;
        MvcResult genRes = mockMvc.perform(post("/api/compositions/generate")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(genBody))
            .andExpect(status().isCreated())
            .andReturn();

        JsonNode orig = objectMapper.readTree(genRes.getResponse().getContentAsString()).get("compositions").get(0);
        long origId = orig.get("id").asLong();
        String origFp = orig.get("fingerprint").asText();
        byte[] origMidi = mockMvc.perform(get("/api/compositions/" + origId + "/midi")
                .header("Authorization", "Bearer " + token))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        String origXml = mockMvc.perform(get("/api/compositions/" + origId + "/musicxml")
                .header("Authorization", "Bearer " + token))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        // Refine using MORE_DRAMATIC preset + tempo bump + explicit refinement note
        String refineBody = """
            {
              "preset": "MORE_DRAMATIC",
              "energyAdjustment": 10,
              "tempoAdjustmentBpm": 6,
              "count": 2,
              "refinementNote": "Larger cliff climax without losing winter motif"
            }
            """;
        MvcResult refRes = mockMvc.perform(post("/api/compositions/" + origId + "/refine")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(refineBody))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.created").value(2))
            .andReturn();

        JsonNode refComps = objectMapper.readTree(refRes.getResponse().getContentAsString()).get("compositions");
        for (JsonNode child : refComps) {
            long childId = child.get("id").asLong();
            assertNotEquals(origId, childId, "Refinement must create a new persisted ID");
            assertEquals(origId, child.get("parentCompositionId").asLong());
            assertEquals("A B C D E F G A B C D E", child.get("notesInput").asText(), "Parent scale/note pool preserved");
            assertEquals(80, child.get("bpm").asInt());
            assertEquals("Larger cliff climax without losing winter motif", child.get("refinementNote").asText());
            assertNotEquals(origFp, child.get("fingerprint").asText());

            byte[] childMidi = mockMvc.perform(get("/api/compositions/" + childId + "/midi")
                    .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
            assertNotNull(MidiSystem.getSequence(new ByteArrayInputStream(childMidi)));
        }

        // Verify original parent composition, fingerprint, MIDI, and MusicXML remain unchanged
        MvcResult origAfterRes = mockMvc.perform(get("/api/compositions/" + origId)
                .header("Authorization", "Bearer " + token))
            .andExpect(status().isOk())
            .andReturn();
        JsonNode origAfter = objectMapper.readTree(origAfterRes.getResponse().getContentAsString());
        assertEquals(origFp, origAfter.get("fingerprint").asText());
        assertEquals(74, origAfter.get("bpm").asInt());
        assertArrayEquals(origMidi, mockMvc.perform(get("/api/compositions/" + origId + "/midi")
                .header("Authorization", "Bearer " + token))
            .andReturn().getResponse().getContentAsByteArray());
        assertEquals(origXml, mockMvc.perform(get("/api/compositions/" + origId + "/musicxml")
                .header("Authorization", "Bearer " + token))
            .andReturn().getResponse().getContentAsString());
    }

    // 6. Full 100-composition API batch + zero auto audio jobs + Phase 4 safeguards + static UI verification
    @Test
    void batch100ApiTriggersZeroAutoAudioJobsKeepsPhase4SafeguardsAndRendersSelectedOnDemand() throws Exception {
        String token = registerUser("batch100");
        int jobsBefore = audioRenderJobService.getLimitsSnapshot().retainedJobs();

        String payload100 = """
            {
              "title": "Odyssey 100",
              "notes": "D E F G A B C D E F G A",
              "bpm": 90,
              "mood": "EPIC",
              "count": 100,
              "bars": 8,
              "motifEnabled": true,
              "motifLength": 4,
              "motifVariation": 2,
              "addStrings": true,
              "addCello": true,
              "addPads": true,
              "addBass": true
            }
            """;

        long t0 = System.nanoTime();
        MvcResult res = mockMvc.perform(post("/api/compositions/generate")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(payload100))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.requested").value(100))
            .andExpect(jsonPath("$.created").value(100))
            .andReturn();
        long wallMs = (System.nanoTime() - t0) / 1_000_000L;
        System.out.printf(Locale.US, "PHASE63_BENCHMARK: batch100ApiWallMs=%d%n", wallMs);

        // Zero automatic audio jobs during 100-composition batch
        AudioResourceLimitsDto limits = audioRenderJobService.getLimitsSnapshot();
        assertEquals(jobsBefore, limits.retainedJobs(), "100-batch must NEVER trigger automatic WAV/MP3 jobs");
        assertEquals(1, limits.workers());
        assertEquals(4, limits.queueCapacity());
        assertEquals(32, limits.maxRenderBars());
        assertEquals(270.0, limits.maxRenderDurationSeconds(), 0.001);
        assertEquals(52428800L, limits.maxRetainedBytes());

        // Audition & render ONLY the selected candidate on demand (WAV + MP3)
        JsonNode first = objectMapper.readTree(res.getResponse().getContentAsString()).get("compositions").get(0);
        ArrangementData firstArr = objectMapper.treeToValue(first.get("arrangement"), ArrangementData.class);
        AudioRenderResult wav = audioRenderer.render(
            new AudioRenderRequest(first.get("id").asLong(), first.get("stem").asText(), firstArr,
                90, null, AudioEffectsSettings.defaults(), AudioFormatType.WAV));
        assertTrue(wav.bytes().length > 10000);
        assertEquals('R', (char) wav.bytes()[0]);

        AudioRenderResult mp3 = audioRenderer.render(
            new AudioRenderRequest(first.get("id").asLong(), first.get("stem").asText(), firstArr,
                90, null, AudioEffectsSettings.defaults(), AudioFormatType.MP3));
        assertTrue(mp3.bytes().length > 2000);

        // Verify frontend assets contain Phase 6.3 controls and non-overlapping playback switching
        String html = new ClassPathResource("static/index.html").getContentAsString(StandardCharsets.UTF_8);
        String audioJs = new ClassPathResource("static/js/audio.js").getContentAsString(StandardCharsets.UTF_8);
        String appJs = new ClassPathResource("static/js/app.js").getContentAsString(StandardCharsets.UTF_8);

        assertTrue(html.contains("id=\"comparison-panel\""));
        assertTrue(html.contains("id=\"compare-grid\""));
        assertTrue(html.contains("id=\"btn-cue-favourite\""));
        assertTrue(html.contains("id=\"btn-cue-select\""));
        assertTrue(html.contains("id=\"btn-cue-refine\""));
        assertTrue(html.contains("id=\"refine-modal\""));
        assertTrue(html.contains("id=\"history-filter-tabs\""));

        assertTrue(audioJs.contains("Tone.Transport.cancel(0)"));
        assertTrue(audioJs.contains("switchAndPlay(composition)"));
        assertTrue(appJs.contains("switchCandidatePlayback"));
        assertTrue(appJs.contains("stopRenderedHtmlPreview"));
    }

    private static Composition cloneComposition(Composition src) {
        Composition c = new Composition();
        c.bars = new ArrayList<>();
        for (List<NoteEvent> bar : src.bars) c.bars.add(new ArrayList<>(bar));
        c.motif = new ArrayList<>(src.motif);
        c.archetype = src.archetype;
        c.rhythmProfile = src.rhythmProfile;
        c.contourProfile = src.contourProfile;
        c.progressionIndex = src.progressionIndex;
        c.barChordDegrees = new ArrayList<>(src.barChordDegrees);
        c.barChordQualities = new ArrayList<>(src.barChordQualities);
        c.stringsMode = src.stringsMode;
        c.stringsEntryBar = src.stringsEntryBar;
        c.celloMode = src.celloMode;
        c.padMode = src.padMode;
        c.bassMode = src.bassMode;
        c.sections = new ArrayList<>(src.sections);
        c.phrasePlan = new ArrayList<>(src.phrasePlan);
        c.fingerprint = src.fingerprint;
        return c;
    }
}
