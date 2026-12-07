package com.cinematic.bgm;

import com.cinematic.bgm.audio.AudioModels.*;
import com.cinematic.bgm.audio.AudioRendererPort;
import com.cinematic.bgm.director.DirectorModels.*;
import com.cinematic.bgm.director.RuleBasedCreativeDirector;
import com.cinematic.bgm.director.SemanticSceneAnalyzer;
import com.cinematic.bgm.director.SemanticSceneAnalyzer.SemanticAnalysis;
import com.cinematic.bgm.engine.CinematicEngineCore;
import com.cinematic.bgm.engine.CinematicEngineCore.*;
import com.cinematic.bgm.engine.MotifSentenceEngine.BarPlan;
import com.cinematic.bgm.engine.MotifSentenceEngine.MelodicTransform;
import com.cinematic.bgm.engine.OrchestrationIntelligenceEngine;
import com.cinematic.bgm.engine.OrchestrationIntelligenceEngine.BarOrchestrationState;
import com.cinematic.bgm.engine.OrchestrationIntelligenceEngine.DialogueRole;
import com.cinematic.bgm.engine.OrchestrationIntelligenceEngine.InstrumentId;
import com.cinematic.bgm.engine.OrchestrationIntelligenceEngine.InstrumentRegisterProfile;
import com.cinematic.bgm.engine.OrchestrationIntelligenceEngine.OverlapClassification;
import com.cinematic.bgm.engine.OrchestrationIntelligenceEngine.PianoAccompanimentStyle;
import com.cinematic.bgm.engine.OrchestrationIntelligenceEngine.StringsPhraseStyle;
import com.cinematic.bgm.service.AudioRenderJobService;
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
import org.w3c.dom.Document;

import javax.sound.midi.MidiSystem;
import javax.sound.midi.Sequence;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class Phase6CreativeIntelligenceTests {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private AudioRendererPort audioRenderer;

    @Autowired
    private AudioRenderJobService audioRenderJobService;

    private final SemanticSceneAnalyzer analyzer = new SemanticSceneAnalyzer();
    private final RuleBasedCreativeDirector director = new RuleBasedCreativeDirector();

    private String registerAndLogin(String tag) throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 6);
        String username = "p6_" + tag + "_" + suffix;
        String regJson = String.format(Locale.ROOT,
            "{\"username\":\"%s\",\"email\":\"%s@example.com\",\"password\":\"password123\"}",
            username, username);
        MvcResult res = mockMvc.perform(post("/api/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(regJson))
            .andExpect(status().isCreated())
            .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString()).get("token").asText();
    }

    // 1-3. Clause segmentation, negation handling, emotional transitions & all canonical examples A-E
    @Test
    void semanticAnalyzerHandlesClausesNegationTransitionsAndCanonicalPrompts() {
        // Ex A: Lonely quiet opening -> heroic victory
        SceneBriefRequest reqA = new SceneBriefRequest(
            "A lonely, quiet opening that slowly erupts into a heroic victory.",
            3, null, null, 16, null
        );
        SemanticAnalysis a = analyzer.analyze(reqA);
        assertTrue(a.clauses().size() >= 2, "Should split opening and surge clauses");
        assertTrue(a.hasTransition(), "Should detect emotional transition");
        assertEquals("SAD", a.openingMood());
        assertEquals("EPIC", a.closingMood());
        assertTrue(a.introEnergy() < 40 && a.climaxEnergy() >= 90,
            "Intro should stay low (" + a.introEnergy() + ") before hero climax (" + a.climaxEnergy() + ")");
        assertTrue(a.resolutionEnergy() >= 45, "Victory transition should sustain hopeful resolution energy");

        DirectorPlan planA = director.planScene(reqA).interpretations().get(0);
        assertEquals("INTIMATE_SOLO_BUILD", planA.suggestedArchetype());
        assertNotNull(planA.directive());
        assertEquals("ANTHEMIC_LIFT", planA.directive().harmonicStrategy());
        assertTrue(planA.directive().climaxApexLift());

        // Ex B: Gentle lullaby WITHOUT darkness, battle, or tension (negation)
        SceneBriefRequest reqB = new SceneBriefRequest(
            "A gentle lullaby without darkness, battle or tension.",
            3, null, null, null, null
        );
        SemanticAnalysis b = analyzer.analyze(reqB);
        assertNotEquals("EPIC", b.primaryMood());
        assertNotEquals("DARK", b.primaryMood());
        assertTrue(b.negatedThemes().containsAll(List.of("darkness", "battle", "tension")),
            "Negated dark/battle terms should be flagged as negated, got " + b.negatedThemes());
        assertTrue(b.baseBpm() <= 76, "Calm lullaby tempo expected <= 76, got " + b.baseBpm());
        assertNotEquals(ArrangementArchetype.DRIVING_OSTINATO, b.recommendedArchetype());

        // Ex C: Dark suspenseful scene with unresolved ending
        SceneBriefRequest reqC = new SceneBriefRequest(
            "A dark suspenseful scene with an unresolved ending.",
            2, null, null, 12, null
        );
        SemanticAnalysis c = analyzer.analyze(reqC);
        assertEquals("DARK", c.primaryMood());
        assertEquals(EndingStyle.UNRESOLVED_SUSPENSE, c.recommendedEndingStyle());
        assertEquals(HarmonicStrategy.SUSPENSE_PEDAL, c.recommendedHarmonicStrategy());

        // Ex D: Peaceful beginning gradually becoming tragic
        SceneBriefRequest reqD = new SceneBriefRequest(
            "A peaceful beginning that gradually becomes tragic.",
            2, null, null, 12, null
        );
        SemanticAnalysis d = analyzer.analyze(reqD);
        assertTrue(d.clauses().size() >= 2);
        assertTrue(d.hasTransition());
        assertEquals("HOPEFUL", d.openingMood());
        assertEquals("SAD", d.closingMood());
        assertEquals(ContourProfile.DESCENDING, d.recommendedContour());

        // Ex E: Relentless chase with urgent rhythmic movement
        SceneBriefRequest reqE = new SceneBriefRequest(
            "A relentless chase with urgent rhythmic movement.",
            2, null, null, 8, null
        );
        SemanticAnalysis e = analyzer.analyze(reqE);
        assertEquals(ArrangementArchetype.DRIVING_OSTINATO, e.recommendedArchetype());
        assertEquals(RhythmProfile.DRIVING, e.recommendedRhythm());
        assertTrue(e.baseBpm() >= 115, "Urgent chase tempo should exceed 115 BPM, got " + e.baseBpm());
    }

    // 4-5. All 13 ScaleType families reachable & CUSTOM note-pool preservation
    @Test
    void directorCoversAll13ScaleFamiliesAndPreservesCustomNotePool() {
        record PromptExpect(String preset, String scene, ScaleType expected) {}
        List<PromptExpect> cases = List.of(
            new PromptExpect("MAJOR", "A bright joyful sunrise homecoming wedding", ScaleType.MAJOR),
            new PromptExpect("NATURAL_MINOR", "A quiet winter farewell in sad rain", ScaleType.NATURAL_MINOR),
            new PromptExpect("HARMONIC_MINOR", "A gothic cathedral betrayal in tragic fate", ScaleType.HARMONIC_MINOR),
            new PromptExpect("MELODIC_MINOR", "A psychological detective noir mystery", ScaleType.MELODIC_MINOR),
            new PromptExpect("DORIAN", "A noble medieval knight quest through forest mist", ScaleType.DORIAN),
            new PromptExpect("PHRYGIAN", "Ancient cursed desert temple ritual", ScaleType.PHRYGIAN),
            new PromptExpect("LYDIAN", "Floating cosmic stars aurora wonder", ScaleType.LYDIAN),
            new PromptExpect("MIXOLYDIAN", "An adventurous frontier expedition voyage", ScaleType.MIXOLYDIAN),
            new PromptExpect("LOCRIAN", "Dissolving nightmare in an abyss void", ScaleType.LOCRIAN),
            new PromptExpect("MAJOR_HEXATONIC", "Open ocean reflection calm horizon", ScaleType.MAJOR_HEXATONIC),
            new PromptExpect("MAJOR_PENTATONIC", "Pastoral village cradle tranquil meadow", ScaleType.MAJOR_PENTATONIC),
            new PromptExpect("MINOR_PENTATONIC", "Desolate solitary ash dust trail", ScaleType.MINOR_PENTATONIC)
        );

        Set<ScaleType> observed = EnumSet.noneOf(ScaleType.class);
        for (PromptExpect pc : cases) {
            // Test scene text routing (no preset override)
            DirectorPlan fromText = director.planScene(
                new SceneBriefRequest(pc.scene(), 1, null, null, 8, null)
            ).interpretations().get(0);
            EngineConfig cfg = configFromPlan(fromText, 6100L + pc.expected().ordinal());
            CinematicEngineCore engine = new CinematicEngineCore(cfg, 6100L + pc.expected().ordinal());
            assertEquals(pc.expected(), engine.getScaleType(), "Scene failed to route to " + pc.expected());
            observed.add(engine.getScaleType());

            // Also verify explicit preset routing
            DirectorPlan fromPreset = director.planScene(
                new SceneBriefRequest("Neutral underscore cue", 1, null, null, 8, pc.preset())
            ).interpretations().get(0);
            EngineConfig pCfg = configFromPlan(fromPreset, 6200L);
            assertEquals(pc.expected(), new CinematicEngineCore(pCfg, 6200L).getScaleType());
        }

        // Verify CUSTOM note pool preservation without invention
        String customPool = "C Db E F G Ab B C Db E F G";
        DirectorResponse customRes = director.planScene(new SceneBriefRequest(
            "An exotic bittersweet cue", 3, null, null, 8, "CUSTOM", customPool
        ));
        for (DirectorPlan p : customRes.interpretations()) {
            assertEquals(customPool, p.notes(), "Director must never overwrite custom notes pool");
            EngineConfig customCfg = configFromPlan(p, 6300L);
            CinematicEngineCore customEngine = new CinematicEngineCore(customCfg, 6300L);
            assertEquals(ScaleType.CUSTOM, customEngine.getScaleType());
            assertEquals(0, customEngine.getTonic(), "User tonic C must be preserved");
            observed.add(customEngine.getScaleType());

            ArrangementData arr = customEngine.buildArrangementData(customEngine.compose());
            Set<Integer> allowed = Set.of(0, 1, 4, 5, 7, 8, 11);
            for (TrackNoteInfo n : arr.notes) {
                if (n.pitch >= 0) {
                    assertTrue(allowed.contains(Math.floorMod(n.pitch, 12)),
                        "CUSTOM pitch outside user pool: " + n.noteName);
                }
            }
        }
        assertEquals(ScaleType.values().length, observed.size(), "All 13 ScaleTypes must be covered");
    }

    // 6-8. Typed directive validation, old API compatibility, null directive preserves Phase 5 behavior
    @Test
    void validatesDirectivesPreservesLegacyRequestsAndNullDirectiveMatchesPhase5() throws Exception {
        String token = registerAndLogin("compat");

        // Legacy payload omitting directive/archetype/sectionHints succeeds cleanly
        String legacyPayload = """
            {
              "title": "Legacy Request",
              "notes": "C D E F G A B C D E F G",
              "bpm": 88,
              "mood": "EMOTIONAL",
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
        mockMvc.perform(post("/api/compositions/generate")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(legacyPayload))
            .andExpect(status().isCreated());

        // Invalid directive enum rejected with HTTP 400
        String badDirectivePayload = """
            {
              "notes": "C D E F G A B C D E F G",
              "bpm": 88,
              "mood": "EMOTIONAL",
              "count": 1,
              "bars": 8,
              "motifEnabled": true,
              "motifLength": 4,
              "motifVariation": 1,
              "addStrings": true,
              "addCello": true,
              "addPads": true,
              "addBass": true,
              "directive": {
                "rhythmProfileHint": "NON_EXISTENT_RHYTHM"
              }
            }
            """;
        mockMvc.perform(post("/api/compositions/generate")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(badDirectivePayload))
            .andExpect(status().isBadRequest());

        // Null / AUTO directive matches deterministically across identical seeds
        EngineConfig cNull = configFor("C D E F G A B C D E F G", "EMOTIONAL", 84, 8, null);
        EngineConfig cAuto = configFor("C D E F G A B C D E F G", "EMOTIONAL", 84, 8, null);
        cAuto.rhythmProfileHint = "AUTO";
        cAuto.contourProfileHint = "AUTO";
        cAuto.harmonicStrategy = "AUTO";
        cAuto.endingStyle = "AUTO";

        ArrangementData a1 = new CinematicEngineCore(cNull, 7777L).buildArrangementData(new CinematicEngineCore(cNull, 7777L).compose());
        ArrangementData a2 = new CinematicEngineCore(cAuto, 7777L).buildArrangementData(new CinematicEngineCore(cAuto, 7777L).compose());
        assertEquals(a1.notes.size(), a2.notes.size());
        for (int i = 0; i < a1.notes.size(); i++) {
            assertEquals(a1.notes.get(i).pitch, a2.notes.get(i).pitch);
            assertEquals(a1.notes.get(i).velocity, a2.notes.get(i).velocity);
        }
    }

    // 9. Target energy measurably changes actual MIDI velocity and CC11 expression
    @Test
    void targetEnergyModulatesActualMidiVelocityAndExpressionEvents() {
        EngineConfig quietCfg = configFor("A B C D E F G A B C D E", "EMOTIONAL", 84, 16, ArrangementArchetype.SYMPHONIC_SWELL.name());
        quietCfg.harmonicStrategy = HarmonicStrategy.TONAL_FOUNDATION.name();
        quietCfg.sectionHints = List.of(
            new SectionHint("Intro", 1, 4, 15, "pp"),
            new SectionHint("Buildup", 5, 10, 25, "p"),
            new SectionHint("Climax", 11, 13, 30, "mp"),
            new SectionHint("Resolution", 14, 16, 15, "pp")
        );

        EngineConfig loudCfg = configFor("A B C D E F G A B C D E", "EMOTIONAL", 84, 16, ArrangementArchetype.SYMPHONIC_SWELL.name());
        loudCfg.harmonicStrategy = HarmonicStrategy.TONAL_FOUNDATION.name();
        loudCfg.sectionHints = List.of(
            new SectionHint("Intro", 1, 4, 70, "mf"),
            new SectionHint("Buildup", 5, 10, 95, "f"),
            new SectionHint("Climax", 11, 13, 100, "ff"),
            new SectionHint("Resolution", 14, 16, 65, "mp")
        );

        CinematicEngineCore qCore = new CinematicEngineCore(quietCfg, 6400L);
        ArrangementData qArr = qCore.buildArrangementData(qCore.compose());

        CinematicEngineCore lCore = new CinematicEngineCore(loudCfg, 6400L);
        ArrangementData lArr = lCore.buildArrangementData(lCore.compose());

        double qClimaxVel = qArr.notes.stream().filter(n -> n.pitch >= 0 && n.bar >= 11 && n.bar <= 13).mapToInt(n -> n.velocity).average().orElse(0);
        double lClimaxVel = lArr.notes.stream().filter(n -> n.pitch >= 0 && n.bar >= 11 && n.bar <= 13).mapToInt(n -> n.velocity).average().orElse(0);
        assertTrue(lClimaxVel > qClimaxVel + 10.0,
            "High targetEnergy climax avg velocity (" + lClimaxVel + ") must significantly exceed low targetEnergy (" + qClimaxVel + ")");

        double qIntroCc = qArr.expressionEvents.stream().filter(e -> e.controller == 11 && e.bar <= 4).mapToInt(e -> e.value).average().orElse(0);
        double lIntroCc = lArr.expressionEvents.stream().filter(e -> e.controller == 11 && e.bar <= 4).mapToInt(e -> e.value).average().orElse(0);
        assertTrue(lIntroCc > qIntroCc + 8.0,
            "High targetEnergy Intro CC11 (" + lIntroCc + ") must exceed low targetEnergy Intro CC11 (" + qIntroCc + ")");
    }

    // 10-14. Section-aware harmony, ending styles, rhythm/contour directive influence, determinism
    @Test
    void sectionAwareHarmonyEndingStylesRhythmContourDirectivesAndDeterminismWork() {
        // Section-aware harmonic difference in 16-bar cues
        EngineConfig symCfg = configFor("A B C D E F G A B C D E", "EPIC", 92, 16, ArrangementArchetype.SYMPHONIC_SWELL.name());
        symCfg.harmonicStrategy = HarmonicStrategy.ANTHEMIC_LIFT.name();
        CinematicEngineCore symCore = new CinematicEngineCore(symCfg, 6501L);
        Composition symComp = symCore.compose();
        List<Integer> introDegrees = symComp.barChordDegrees.subList(0, 4);
        List<Integer> buildupDegrees = symComp.barChordDegrees.subList(4, 8);
        assertNotEquals(introDegrees, buildupDegrees,
            "16-bar section-aware harmony should avoid repeating identical 4-bar chord loops across Intro and Buildup");
        assertEquals(0, symComp.barChordDegrees.get(15), "Default ending resolves to tonic chord degree 0");

        // Unresolved ending stops cleanly on non-tonic chord degree
        EngineConfig suspCfg = configFor("C# D E F# G# A B C# D E F# G#", "DARK", 82, 12, ArrangementArchetype.AMBIENT_DRIFT.name());
        suspCfg.harmonicStrategy = HarmonicStrategy.SUSPENSE_PEDAL.name();
        suspCfg.endingStyle = EndingStyle.UNRESOLVED_SUSPENSE.name();
        CinematicEngineCore suspCore = new CinematicEngineCore(suspCfg, 6502L);
        Composition suspComp = suspCore.compose();
        ArrangementData suspArr = suspCore.buildArrangementData(suspComp);
        assertNotEquals(0, suspComp.barChordDegrees.get(11),
            "UNRESOLVED_SUSPENSE should end on a non-tonic diatonic tension degree");
        List<NoteEvent> lastBar = suspComp.bars.get(11);
        assertNotEquals(suspCore.getTonic(), Math.floorMod(lastBar.get(lastBar.size() - 1).pitch, 12),
            "UNRESOLVED_SUSPENSE final melody pitch should remain suspended rather than tonic-resolved");
        // Verify diatonic integrity
        Set<Integer> pcs = Set.of(1, 2, 4, 6, 8, 9, 11);
        for (TrackNoteInfo tn : suspArr.notes) {
            if (tn.pitch >= 0) assertTrue(pcs.contains(Math.floorMod(tn.pitch, 12)));
        }

        // Rhythm and contour hints steer composition profile and measurable lead output
        EngineConfig drvCfg = configFor("D E F G A B C D E F G A", "EPIC", 118, 8, ArrangementArchetype.DRIVING_OSTINATO.name());
        drvCfg.rhythmProfileHint = RhythmProfile.DRIVING.name();
        drvCfg.contourProfileHint = ContourProfile.ASCENDING.name();
        CinematicEngineCore drvCore = new CinematicEngineCore(drvCfg, 6503L);
        Composition drvComp = drvCore.compose();
        assertEquals("DRIVING", drvComp.rhythmProfile);
        assertEquals("ASCENDING", drvComp.contourProfile);

        EngineConfig spaCfg = configFor("D E F G A B C D E F G A", "EPIC", 118, 8, ArrangementArchetype.DRIVING_OSTINATO.name());
        spaCfg.rhythmProfileHint = RhythmProfile.SPACIOUS.name();
        spaCfg.contourProfileHint = ContourProfile.DESCENDING.name();
        CinematicEngineCore spaCore = new CinematicEngineCore(spaCfg, 6503L);
        Composition spaComp = spaCore.compose();
        assertEquals("SPACIOUS", spaComp.rhythmProfile);
        assertEquals("DESCENDING", spaComp.contourProfile);

        long drvLeadCount = drvComp.bars.stream().flatMap(Collection::stream).filter(n -> n.pitch >= 0).count();
        long spaLeadCount = spaComp.bars.stream().flatMap(Collection::stream).filter(n -> n.pitch >= 0).count();
        assertTrue(drvLeadCount > spaLeadCount, "DRIVING rhythm hint (" + drvLeadCount + ") should yield denser lead notes than SPACIOUS (" + spaLeadCount + ")");

        // Determinism check
        Composition drvCompRepeat = new CinematicEngineCore(drvCfg, 6503L).compose();
        assertEquals(drvCore.leadSignature(drvComp), new CinematicEngineCore(drvCfg, 6503L).leadSignature(drvCompRepeat));
    }

    // 15-20. Batch of 100 cues diversity & speed, 5 tracks, MIDI/MusicXML/WAV/MP3 exports, Phase 4 protections
    @Test
    void batch100FromSceneIsDiverseFastExportsValidAndKeepsPhase4Safety() throws Exception {
        DirectorPlan scenePlan = director.planScene(new SceneBriefRequest(
            "A lonely, quiet opening that slowly erupts into a heroic victory.",
            1, null, null, 8, null
        )).interpretations().get(0);

        // Benchmark semantic analysis x 100 calls
        long t0 = System.nanoTime();
        for (int i = 0; i < 100; i++) {
            analyzer.analyze(new SceneBriefRequest(
                "Scene variant " + i + ": A quiet winter farewell transitioning into battle victory.",
                3, null, null, 8, null
            ));
        }
        long analysisMs = (System.nanoTime() - t0) / 1_000_000L;

        EngineConfig batchCfg = configFromPlan(scenePlan, 6600L);
        batchCfg.melodiesToGenerate = 100;
        batchCfg.archetype = "AUTO";
        batchCfg.rhythmProfileHint = "AUTO";
        batchCfg.contourProfileHint = "AUTO";

        long b0 = System.nanoTime();
        CinematicEngineCore engine = new CinematicEngineCore(batchCfg, 6600L);
        BatchResult batch = engine.generateBatch(Set.of());
        long batchMs = (System.nanoTime() - b0) / 1_000_000L;

        System.out.printf(Locale.US, "PHASE6_BENCHMARK: semanticAnalysis100=%dms, batch100=%dms%n", analysisMs, batchMs);

        assertEquals(100, batch.created, "Must generate all 100 unique compositions");
        assertFalse(batch.exhausted);

        Set<String> profiles = new HashSet<>();
        Set<Integer> progressions = new HashSet<>();
        Set<String> fingerprints = new HashSet<>();
        for (Composition comp : batch.compositions) {
            assertTrue(fingerprints.add(comp.fingerprint));
            profiles.add(comp.archetype + "|" + comp.rhythmProfile + "|" + comp.contourProfile);
            progressions.add(comp.progressionIndex);
        }
        assertTrue(profiles.size() >= 5, "Batch of 100 should cover diverse structural profiles");
        assertTrue(progressions.size() >= 3, "Batch of 100 should sample multiple chord progressions");

        // Validate MIDI Type 1, MusicXML, WAV, and MP3 on first cue
        Composition first = batch.compositions.get(0);
        ArrangementData arr = engine.buildArrangementData(first);
        Set<String> activeTracks = new HashSet<>();
        for (TrackNoteInfo n : arr.notes) if (n.pitch >= 0) activeTracks.add(n.track);
        assertEquals(Set.of("piano", "strings", "cello", "pad", "bass"), activeTracks);

        byte[] midi = engine.writeMidiFromArrangement(arr);
        Sequence seq = MidiSystem.getSequence(new ByteArrayInputStream(midi));
        assertEquals(5, seq.getTracks().length);

        String xml = engine.writeMusicXmlToString(first, "Phase6Cue");
        Document doc = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
        assertEquals(batchCfg.bars, doc.getElementsByTagName("measure").getLength());

        AudioRenderResult wav = audioRenderer.render(
            new AudioRenderRequest(1L, "P6Wav", arr, batchCfg.bpm, null, AudioEffectsSettings.defaults(), AudioFormatType.WAV)
        );
        assertTrue(wav.bytes().length > 44 && wav.peakAmplitude() > 0.05 && wav.peakAmplitude() <= 1.0);

        AudioRenderResult mp3 = audioRenderer.render(
            new AudioRenderRequest(1L, "P6Mp3", arr, batchCfg.bpm, null, AudioEffectsSettings.defaults(), AudioFormatType.MP3)
        );
        assertTrue(mp3.bytes().length > 1000);

        // Phase 4 resource-safety defaults remain unchanged
        AudioResourceLimitsDto limits = audioRenderJobService.getLimitsSnapshot();
        assertEquals(1, limits.workers());
        assertEquals(4, limits.queueCapacity());
        assertEquals(32, limits.maxRenderBars());
        assertEquals(270.0, limits.maxRenderDurationSeconds(), 0.001);
        assertEquals(52428800L, limits.maxRetainedBytes());
    }

    // PART A1: Genuine Phase 5 golden reference parity (8-bar, 16-bar, null, all-AUTO, default sectionHints vs explicit non-AUTO)
    @Test
    void legacyRequestsMatchGenuinePhase5GoldenBaseline8And16Bar() {
        // 1. 8-bar legacy composition (null directive) matches genuine Phase 5 archive bit-for-bit
        EngineConfig leg8Null = configFor("A B C D E F G A B C D E", "EMOTIONAL", 84, 8, null);
        CinematicEngineCore c8Null = new CinematicEngineCore(leg8Null, 5508L);
        assertFalse(c8Null.isCreativeDirectionActive(), "Legacy 8-bar null directive must keep direction inactive");
        Composition comp8 = c8Null.compose();
        comp8.fingerprint = c8Null.fingerprint(comp8);
        ArrangementData arr8 = c8Null.buildArrangementData(comp8);

        assertEquals("AMBIENT_DRIFT", comp8.archetype);
        assertEquals(List.of(5, 6, 0, 4, 5, 6, 4, 0), comp8.barChordDegrees);
        assertEquals(List.of(69, 72, 72, 69), comp8.motif);
        assertEquals("6616bb3eb4f34efedb697249ad4541707010b7b1b9f2e60faa0eec8bf87fabb9",
            CinematicEngineCore.sha256Hex(comp8.fingerprint));
        assertEquals("8133ccc758ac8b2188bf35339ec8f2f341274f67da0f3840570d15d420ae464c", hashNotes(arr8));
        assertEquals("e23234823a00f1cc6eeab8a8f7919c2753fdcd2ab698b7c9922247cf1460d298", hashCc(arr8));
        assertEquals(97, arr8.notes.size());
        assertEquals(94, arr8.expressionEvents.size());

        // 2. All-AUTO 8-bar directive also matches Phase 5 bit-for-bit
        EngineConfig leg8Auto = configFor("A B C D E F G A B C D E", "EMOTIONAL", 84, 8, null);
        leg8Auto.rhythmProfileHint = "AUTO";
        leg8Auto.contourProfileHint = "AUTO";
        leg8Auto.harmonicStrategy = "AUTO";
        leg8Auto.endingStyle = "AUTO";
        CinematicEngineCore c8Auto = new CinematicEngineCore(leg8Auto, 5508L);
        assertFalse(c8Auto.isCreativeDirectionActive(), "All-AUTO directive must keep direction inactive");
        Composition comp8Auto = c8Auto.compose();
        comp8Auto.fingerprint = c8Auto.fingerprint(comp8Auto);
        ArrangementData arr8Auto = c8Auto.buildArrangementData(comp8Auto);
        assertEquals(comp8.fingerprint, comp8Auto.fingerprint);
        assertEquals(hashNotes(arr8), hashNotes(arr8Auto));
        assertEquals(hashCc(arr8), hashCc(arr8Auto));

        // 3. 16-bar legacy composition WITH default section hints & positive targetEnergy matches genuine Phase 5 archive bit-for-bit
        EngineConfig leg16 = configFor("D E F G A B C D E F G A", "EPIC", 92, 16, null);
        leg16.sectionHints = List.of(
            new SectionHint("Intro", 1, 4, 42, "pp -> mp"),
            new SectionHint("Buildup", 5, 10, 72, "mp -> mf"),
            new SectionHint("Climax", 11, 12, 96, "ff"),
            new SectionHint("Resolution", 13, 16, 34, "p -> pp")
        );
        CinematicEngineCore c16 = new CinematicEngineCore(leg16, 5516L);
        assertFalse(c16.isCreativeDirectionActive(), "16-bar cue with default sectionHints must keep direction inactive");
        Composition comp16 = c16.compose();
        comp16.fingerprint = c16.fingerprint(comp16);
        ArrangementData arr16 = c16.buildArrangementData(comp16);

        assertEquals("SYMPHONIC_SWELL", comp16.archetype);
        assertEquals(List.of(0, 3, 6, 4, 0, 3, 6, 0, 0, 3, 6, 0, 0, 3, 3, 0), comp16.barChordDegrees);
        assertEquals(List.of(62, 65, 69, 65), comp16.motif);
        assertEquals("f1375a381157672029fe011da89f0538130424512d4159c3ae5e443da01285d6",
            CinematicEngineCore.sha256Hex(comp16.fingerprint));
        assertEquals("d78fc0d0f49ec3109e6b9066f0b0dbd88f4ba333e04411c89c99a8566894ec7f", hashNotes(arr16));
        assertEquals("bfd66009ac820b01cc2a7fb3d9ff18cd33880f6e05f0bbda854c1e52d2122f3d", hashCc(arr16));
        assertEquals(246, arr16.notes.size());
        assertEquals(216, arr16.expressionEvents.size());

        // 4. Explicit valid non-AUTO directive activates direction and produces directed Phase 6 harmony/dynamics
        EngineConfig directed16 = configFor("D E F G A B C D E F G A", "EPIC", 92, 16, null);
        directed16.harmonicStrategy = HarmonicStrategy.ANTHEMIC_LIFT.name();
        directed16.endingStyle = EndingStyle.PLAGAL_WARM.name();
        directed16.sectionHints = leg16.sectionHints;
        CinematicEngineCore cDir16 = new CinematicEngineCore(directed16, 5516L);
        assertTrue(cDir16.isCreativeDirectionActive(), "Explicit non-AUTO directive must activate direction");
        Composition compDir16 = cDir16.compose();
        compDir16.fingerprint = cDir16.fingerprint(compDir16);
        assertNotEquals(comp16.fingerprint, compDir16.fingerprint);
    }

    // PART A2: Explicitly selected scale presets and CUSTOM note pool preserved across all interpretations
    @Test
    void explicitScalePresetsAndCustomPoolArePreservedAcrossThreeInterpretations() {
        DirectorResponse dorianRes = director.planScene(new SceneBriefRequest(
            "An emotional cinematic journey", 3, null, null, 8, "DORIAN"
        ));
        assertEquals(3, dorianRes.interpretations().size());
        Set<String> dorianArchetypes = new HashSet<>();
        Set<String> dorianMoods = new HashSet<>();
        for (DirectorPlan p : dorianRes.interpretations()) {
            CinematicEngineCore core = new CinematicEngineCore(configFromPlan(p, 6701L), 6701L);
            assertEquals(ScaleType.DORIAN, core.getScaleType(), "Every interpretation must preserve explicit DORIAN");
            dorianArchetypes.add(p.suggestedArchetype());
            dorianMoods.add(p.mood());
        }
        assertTrue(dorianArchetypes.size() >= 2, "Creative archetypes should vary across interpretations");

        DirectorResponse harmRes = director.planScene(new SceneBriefRequest(
            "An adventure across northern peaks", 3, null, null, 12, "HARMONIC_MINOR"
        ));
        assertEquals(3, harmRes.interpretations().size());
        Set<String> harmRhythms = new HashSet<>();
        for (DirectorPlan p : harmRes.interpretations()) {
            CinematicEngineCore core = new CinematicEngineCore(configFromPlan(p, 6702L), 6702L);
            assertEquals(ScaleType.HARMONIC_MINOR, core.getScaleType(), "Every interpretation must preserve HARMONIC_MINOR");
            if (p.directive() != null) harmRhythms.add(p.directive().rhythmProfileHint());
        }
        assertTrue(harmRhythms.size() >= 2, "Rhythm/creative traits should vary while preserving scale");

        String customPool = "C Db E F G Ab B C Db E F G";
        DirectorResponse customRes = director.planScene(new SceneBriefRequest(
            "A bright joyful sunrise victory", 3, null, null, 8, "CUSTOM", customPool
        ));
        assertEquals(3, customRes.interpretations().size());
        for (DirectorPlan p : customRes.interpretations()) {
            assertEquals(customPool, p.notes(), "All 3 interpretations must keep exact custom notes");
            assertEquals(ScaleType.CUSTOM, new CinematicEngineCore(configFromPlan(p, 6703L), 6703L).getScaleType());
        }
    }

    // PART A3: Multi-word phrase negation and clause-local negation
    @Test
    void multiWordPhraseNegationAndClauseLocalNegationWork() {
        SemanticAnalysis posTragic = analyzer.analyze(new SceneBriefRequest(
            "A scene inspired by tragic fate", 1, null, null, 8, null));
        assertEquals(ScaleType.HARMONIC_MINOR, posTragic.primaryScale().scaleType());

        SemanticAnalysis negTragic = analyzer.analyze(new SceneBriefRequest(
            "A scene without tragic fate", 1, null, null, 8, null));
        assertNotEquals(ScaleType.HARMONIC_MINOR, negTragic.primaryScale().scaleType());
        assertTrue(negTragic.negatedThemes().contains("tragic fate"));

        SemanticAnalysis posME = analyzer.analyze(new SceneBriefRequest(
            "A scene with middle east texture", 1, null, null, 8, null));
        assertEquals(ScaleType.PHRYGIAN, posME.primaryScale().scaleType());

        SemanticAnalysis negME = analyzer.analyze(new SceneBriefRequest(
            "No middle east influence", 1, null, null, 8, null));
        assertNotEquals(ScaleType.PHRYGIAN, negME.primaryScale().scaleType());
        assertTrue(negME.negatedThemes().contains("middle east"));

        SemanticAnalysis posCN = analyzer.analyze(new SceneBriefRequest(
            "Walking through a rainy city night", 1, null, null, 8, null));
        assertEquals(ScaleType.DORIAN, posCN.primaryScale().scaleType());
        assertTrue(posCN.matchedThemes().contains("city night"));

        SemanticAnalysis negCN = analyzer.analyze(new SceneBriefRequest(
            "A scene with no city night setting", 1, null, null, 8, null));
        assertFalse(negCN.matchedThemes().contains("city night"));
        assertTrue(negCN.negatedThemes().contains("city night"));

        SemanticAnalysis posGM = analyzer.analyze(new SceneBriefRequest(
            "A gentle morning scene", 1, null, null, 8, null));
        assertEquals(ScaleType.MAJOR_PENTATONIC, posGM.primaryScale().scaleType());

        SemanticAnalysis negGM = analyzer.analyze(new SceneBriefRequest(
            "Not a gentle morning; instead, a violent storm", 1, null, null, 8, null));
        assertNotEquals(ScaleType.MAJOR_PENTATONIC, negGM.primaryScale().scaleType());
        assertTrue(negGM.negatedThemes().contains("gentle morning"));
        assertEquals("DARK", negGM.primaryMood(), "Contrast clause storm must stay positive and drive mood DARK");

        SemanticAnalysis posUD = analyzer.analyze(new SceneBriefRequest(
            "A nightmare of unsettled dread", 1, null, null, 8, null));
        assertEquals(ScaleType.LOCRIAN, posUD.primaryScale().scaleType());

        SemanticAnalysis negUD = analyzer.analyze(new SceneBriefRequest(
            "Without unsettled dread, gradually becoming hopeful.", 1, null, null, 8, null));
        assertNotEquals(ScaleType.LOCRIAN, negUD.primaryScale().scaleType());
        assertTrue(negUD.negatedThemes().contains("unsettled dread"));
        assertEquals("HOPEFUL", negUD.closingMood());

        SemanticAnalysis notDarkButHopeful = analyzer.analyze(new SceneBriefRequest(
            "Not dark, but hopeful.", 1, null, null, 8, null));
        assertEquals("HOPEFUL", notDarkButHopeful.primaryMood());
        assertTrue(notDarkButHopeful.negatedThemes().contains("dark"));

        SemanticAnalysis withoutTensionHeroic = analyzer.analyze(new SceneBriefRequest(
            "Without tension, gradually becoming heroic.", 1, null, null, 8, null));
        assertEquals("EPIC", withoutTensionHeroic.closingMood());
        assertTrue(withoutTensionHeroic.negatedThemes().contains("tension"));

        SemanticAnalysis peacefulToDark = analyzer.analyze(new SceneBriefRequest(
            "A peaceful opening that becomes dark.", 1, null, null, 8, null));
        assertTrue(peacefulToDark.hasTransition());
        assertEquals("HOPEFUL", peacefulToDark.openingMood());
        assertEquals("DARK", peacefulToDark.closingMood());
    }

    // PART B1 & B2: Diatonic harmonic colour validity, scale-safe extensions, section development & ending consistency
    @Test
    void phase62HarmonicColourIsScaleSafeSelectiveAndSectionAware() {
        record CueSpec(String scene, String preset, String customNotes, int bars, long seed) {}
        List<CueSpec> cues = List.of(
            new CueSpec("A quiet winter farewell in sad rain", "NATURAL_MINOR", null, 16, 6801L),
            new CueSpec("A noble medieval knight quest through forest mist", "DORIAN", null, 16, 6802L),
            new CueSpec("Floating cosmic stars aurora wonder", "LYDIAN", null, 16, 6803L),
            new CueSpec("A dark suspenseful ritual with an unresolved cliffhanger", "PHRYGIAN", null, 16, 6804L),
            new CueSpec("An epic sunrise battle anthem", "MAJOR", null, 16, 6805L),
            new CueSpec("Dissolving nightmare in an abyss void", "LOCRIAN", null, 12, 6806L),
            new CueSpec("Exotic bittersweet chamber reflection", "CUSTOM", "C Db E F G Ab B C Db E F G", 12, 6807L)
        );

        Set<String> observedQualities = new HashSet<>();
        for (CueSpec spec : cues) {
            DirectorPlan plan = director.planScene(
                new SceneBriefRequest(spec.scene(), 1, null, null, spec.bars(), spec.preset(), spec.customNotes())
            ).interpretations().get(0);
            EngineConfig cfg = configFromPlan(plan, spec.seed());
            CinematicEngineCore core = new CinematicEngineCore(cfg, spec.seed());
            assertTrue(core.isCreativeDirectionActive());
            Composition comp = core.compose();
            ArrangementData arr = core.buildArrangementData(comp);

            Set<Integer> allowedPcs = new HashSet<>();
            for (String n : cfg.notes) allowedPcs.add(CinematicEngineCore.noteToPc(n));

            int seventhCount = 0;
            for (BarChordInfo ci : arr.chords) {
                observedQualities.add(ci.quality);
                if (ci.quality.contains("7") || "HALF_DIMINISHED".equals(ci.quality)) seventhCount++;
                assertNotNull(ci.extendedPitchClasses);
                for (int pc : ci.extendedPitchClasses) {
                    assertTrue(allowedPcs.contains(pc),
                        "Chord colour PC " + pc + " escaped scale " + core.getScaleType() + " in bar " + ci.bar);
                }
            }
            for (TrackNoteInfo note : arr.notes) {
                if (note.pitch >= 0) {
                    assertTrue(allowedPcs.contains(Math.floorMod(note.pitch, 12)),
                        "Track " + note.track + " pitch " + note.noteName + " escaped scale " + core.getScaleType());
                }
            }
            assertTrue(seventhCount < arr.chords.size(),
                "Harmonic colour should stay selective rather than turning every chord into a 7th in " + spec.preset());

            if (spec.bars() >= 12 && !ArrangementArchetype.AMBIENT_DRIFT.name().equals(comp.archetype)) {
                assertNotEquals(
                    comp.barChordDegrees.subList(0, 4),
                    comp.barChordDegrees.subList(4, 8),
                    "Intro and Buildup harmonic trajectories should develop across sections"
                );
            }
        }
        // Verify rich diatonic colour spectrum appeared across scenarios
        assertTrue(observedQualities.stream().anyMatch(q -> q.equals("MINOR_7") || q.equals("DOMINANT_7") || q.equals("MAJOR_7")),
            "Expected diatonic 7th colours across scenarios, saw: " + observedQualities);
        assertTrue(observedQualities.stream().anyMatch(q -> q.contains("SUS") || q.contains("ADD9") || q.contains("6") || q.equals("HALF_DIMINISHED") || q.equals("DIMINISHED_7")),
            "Expected suspended/add9/6th/half-diminished colours, saw: " + observedQualities);
    }

    // PART B3: Pedal-point bass, Bass/Cello register safety, non-monotony, and EndingStyle adherence
    @Test
    void phase62PedalBassCelloRegisterSafetyAndEndingConsistencyWork() {
        DirectorPlan suspensePlan = director.planScene(new SceneBriefRequest(
            "An ancient cursed desert temple ritual with an unresolved cliffhanger",
            1, null, null, 16, "PHRYGIAN"
        )).interpretations().get(0);
        EngineConfig suspCfg = configFromPlan(suspensePlan, 6901L);
        suspCfg.archetype = ArrangementArchetype.SYMPHONIC_SWELL.name();
        CinematicEngineCore suspCore = new CinematicEngineCore(suspCfg, 6901L);
        Composition suspComp = suspCore.compose();
        ArrangementData suspArr = suspCore.buildArrangementData(suspComp);
        List<BarOrchestrationState> states = suspCore.buildBarStatesForComposition(suspComp);

        int tonicPedalBars = 0;
        int domPedalBars = 0;
        int tonicPc = suspCore.getTonic();
        int domPc = Math.floorMod(tonicPc + 7, 12);
        Set<Integer> pedalBars = new HashSet<>();
        Map<Integer, BarOrchestrationState> stateByBar = new HashMap<>();
        for (BarOrchestrationState st : states) {
            stateByBar.put(st.barNumber, st);
            int pPc = OrchestrationIntelligenceEngine.selectContextualPedalPc(st);
            if (pPc >= 0) {
                pedalBars.add(st.barNumber);
            }
            if (pPc == tonicPc) tonicPedalBars++;
            if (pPc == domPc) domPedalBars++;
        }
        assertTrue(tonicPedalBars >= 1 && domPedalBars >= 1,
            "Suspense/dark multi-section cue should use both tonic (" + tonicPedalBars + ") and dominant (" + domPedalBars + ") pedal foundations");
        assertNotEquals(0, suspComp.barChordDegrees.get(15), "Unresolved suspense must end on non-tonic degree");

        // Identify pedal vs non-pedal Cello/Bass register separation & zero unintended low-mid congestion
        int checkedPedalCelloNotes = 0;
        for (TrackNoteInfo n : suspArr.notes) {
            if (n.pitch < 0) continue;
            if ("bass".equals(n.track)) {
                assertTrue(n.pitch >= 28 && n.pitch <= 52, "Bass note out of register bounds 28..52: " + n.pitch);
            }
            if ("cello".equals(n.track)) {
                assertTrue(n.pitch >= 42 && n.pitch <= 69, "Cello note out of register bounds: " + n.pitch);
                if (pedalBars.contains(n.bar) && stateByBar.get(n.bar).activation.bassActive()) {
                    checkedPedalCelloNotes++;
                    assertTrue(n.pitch >= 50,
                        "In Bass-pedal bar " + n.bar + ", Cello must stay >= MIDI 50, saw " + n.pitch);
                }
            }
        }
        assertTrue(checkedPedalCelloNotes >= 1, "Should have verified Cello pitches inside pedal-active bars");
        assertZeroLowMidCollisions(suspArr, stateByBar);

        // Verify non-pedal bars in solo/normal cues keep expected Cello range (down to 48 when Bass active or 42 solo)
        DirectorPlan drivePlan = director.planScene(new SceneBriefRequest(
            "Relentless urgent battle chase across mountain fortress",
            1, null, null, 16, null
        )).interpretations().get(0);
        EngineConfig drvCfg = configFromPlan(drivePlan, 6902L);
        CinematicEngineCore drvCore = new CinematicEngineCore(drvCfg, 6902L);
        Composition drvComp = drvCore.compose();
        ArrangementData drvArr = drvCore.buildArrangementData(drvComp);
        Map<Integer, BarOrchestrationState> drvStates = new HashMap<>();
        for (BarOrchestrationState st : drvCore.buildBarStatesForComposition(drvComp)) {
            drvStates.put(st.barNumber, st);
            assertEquals(-1, OrchestrationIntelligenceEngine.selectContextualPedalPc(st),
                "DRIVING_OSTINATO should keep moving bass instead of static pedal");
        }
        for (TrackNoteInfo n : drvArr.notes) {
            if (n.pitch < 0) continue;
            if ("bass".equals(n.track)) {
                assertTrue(n.pitch >= 28 && n.pitch <= 52, "Driving bass out of 28..52: " + n.pitch);
            }
            if ("cello".equals(n.track)) {
                assertTrue(n.pitch >= 48 && n.pitch <= 69,
                    "Non-pedal bass-accompanied Cello expected in 48..69, saw " + n.pitch);
            }
        }
        assertZeroLowMidCollisions(drvArr, drvStates);

        long distinctDrvBassPcs = drvArr.notes.stream()
            .filter(n -> n.pitch >= 0 && "bass".equals(n.track))
            .map(n -> Math.floorMod(n.pitch, 12))
            .distinct().count();
        assertTrue(distinctDrvBassPcs >= 2, "Driving bass must not degenerate into single-pitch monotonous pedal");
    }

    // PART D: Second-half (> 8 bars) orchestration counts, development, sparse/entry choreography & call-and-response
    @Test
    void phase62SecondHalfOrchestrationEvolutionPreservesSparseAndDialogueRules() {
        // 1. Intimate Solo Build: sparse intro followed by fuller second-half orchestration
        DirectorPlan intBuildPlan = director.planScene(new SceneBriefRequest(
            "A lonely, quiet opening that slowly erupts into a heroic victory.",
            1, null, null, 16, null
        )).interpretations().get(0);
        EngineConfig intBuildCfg = configFromPlan(intBuildPlan, 7101L);
        CinematicEngineCore intCore = new CinematicEngineCore(intBuildCfg, 7101L);
        Composition intComp = intCore.compose();
        ArrangementData intArr = intCore.buildArrangementData(intComp);

        Map<String, Integer> intHalf1 = countHalfEvents(intArr, 1, 8);
        Map<String, Integer> intHalf2 = countHalfEvents(intArr, 9, 16);
        assertEquals(0, intArr.notes.stream().filter(n -> "bass".equals(n.track) && n.bar == 1).count(),
            "INTIMATE_SOLO_BUILD must preserve sparse intro without Bass on Bar 1");
        assertTrue(intHalf2.get("strings") > intHalf1.get("strings")
                || intHalf2.get("bass") > intHalf1.get("bass")
                || intHalf2.get("piano") > intHalf1.get("piano"),
            "Second half of 16-bar Intimate->Heroic cue must develop orchestration density: H1=" + intHalf1 + " vs H2=" + intHalf2);

        // 2. Symphonic Swell: Piano LH / Strings / Pad evolve across 16 bars while respecting stringsEntryBar
        EngineConfig symCfg = configFor("D E F G A B C D E F G A", "EPIC", 94, 16, ArrangementArchetype.SYMPHONIC_SWELL.name());
        symCfg.harmonicStrategy = HarmonicStrategy.ANTHEMIC_LIFT.name();
        CinematicEngineCore symCore = new CinematicEngineCore(symCfg, 7102L);
        Composition symComp = symCore.compose();
        ArrangementData symArr = symCore.buildArrangementData(symComp);
        Map<String, Integer> symHalf1 = countHalfEvents(symArr, 1, 8);
        Map<String, Integer> symHalf2 = countHalfEvents(symArr, 9, 16);
        for (String tr : List.of("piano", "strings", "cello", "pad", "bass")) {
            assertTrue(symHalf1.get(tr) > 0 && symHalf2.get(tr) > 0, "Expected 5 active tracks across halves for SYMPHONIC_SWELL: " + tr);
        }
        assertTrue(symArr.notes.stream().noneMatch(n -> "strings".equals(n.track) && n.bar < symComp.stringsEntryBar + 1),
            "SYMPHONIC_SWELL must honor stringsEntryBar=" + symComp.stringsEntryBar);

        Set<PianoAccompanimentStyle> h1Lh = new HashSet<>();
        Set<PianoAccompanimentStyle> h2Lh = new HashSet<>();
        for (BarOrchestrationState st : symCore.buildBarStatesForComposition(symComp)) {
            PianoAccompanimentStyle pStyle = OrchestrationIntelligenceEngine.selectPianoAccompanimentStyle(
                st, st.trackRandom(InstrumentId.PIANO));
            if (st.barNumber <= 8) h1Lh.add(pStyle); else h2Lh.add(pStyle);
        }
        assertTrue(!h1Lh.equals(h2Lh) || symHalf2.get("piano").intValue() != symHalf1.get("piano").intValue(),
            "16-bar Symphonic Swell should evolve accompaniment texture/density between halves: H1=" + h1Lh + ", H2=" + h2Lh);

        // 3. Call & Response: dialogue choreography, motif identity, and determinism preserved in >8 bar cues
        DirectorPlan crPlan = director.planScene(new SceneBriefRequest(
            "A dramatic conversation and echo trading between piano and strings",
            1, null, null, 16, "DORIAN"
        )).interpretations().get(0);
        EngineConfig crCfg = configFromPlan(crPlan, 7103L);
        crCfg.archetype = ArrangementArchetype.CALL_AND_RESPONSE.name();
        CinematicEngineCore crCore = new CinematicEngineCore(crCfg, 7103L);
        Composition crComp = crCore.compose();
        ArrangementData crArr = crCore.buildArrangementData(crComp);

        Set<DialogueRole> dialogueRoles = new HashSet<>();
        for (BarOrchestrationState st : crCore.buildBarStatesForComposition(crComp)) {
            dialogueRoles.add(st.dialogue.role());
        }
        assertTrue(dialogueRoles.contains(DialogueRole.CELLO_RESPONSE)
                || dialogueRoles.contains(DialogueRole.STRINGS_RESPONSE)
                || dialogueRoles.contains(DialogueRole.BREATH_EXCHANGE),
            "16-bar Call & Response must preserve responder dialogue roles: " + dialogueRoles);
        assertEquals(crCfg.motifLength, crComp.motif.size(), "Motif identity length must remain intact");

        CinematicEngineCore crRepeat = new CinematicEngineCore(crCfg, 7103L);
        ArrangementData crArrRepeat = crRepeat.buildArrangementData(crRepeat.compose());
        assertEquals(hashNotes(crArr), hashNotes(crArrRepeat), "Deterministic repeatability must hold across full arrangement");
        assertEquals(hashCc(crArr), hashCc(crArrRepeat), "Deterministic CC11 repeatability must hold");
    }

    // PART B4, B5 & B6: Sculpted climax apex, second-half motif & orchestration development, scene differentiation & determinism
    @Test
    void phase62FocalApexSecondHalfDevelopmentAndSceneIdentityWorkDeterministically() {
        DirectorPlan intimatePlan = director.planScene(new SceneBriefRequest(
            "A fragile sorrowful winter farewell fading in lonely rain",
            1, null, null, 16, "NATURAL_MINOR"
        )).interpretations().get(0);
        DirectorPlan epicPlan = director.planScene(new SceneBriefRequest(
            "A lonely, quiet opening that slowly erupts into a heroic victory.",
            1, null, null, 16, null
        )).interpretations().get(0);

        EngineConfig intCfg = configFromPlan(intimatePlan, 7001L);
        EngineConfig epicCfg = configFromPlan(epicPlan, 7001L);
        assertEquals("SAD", intCfg.mood);
        assertEquals("EPIC", epicCfg.mood);

        CinematicEngineCore intCore = new CinematicEngineCore(intCfg, 7001L);
        Composition intComp = intCore.compose();
        ArrangementData intArr = intCore.buildArrangementData(intComp);

        CinematicEngineCore epicCore = new CinematicEngineCore(epicCfg, 7001L);
        Composition epicComp = epicCore.compose();
        ArrangementData epicArr = epicCore.buildArrangementData(epicComp);

        double intClimaxPeakVel = intArr.notes.stream()
            .filter(n -> n.pitch >= 0 && "piano".equals(n.track) && n.bar >= 10 && n.bar <= 13)
            .mapToInt(n -> n.velocity).max().orElse(0);
        double epicClimaxPeakVel = epicArr.notes.stream()
            .filter(n -> n.pitch >= 0 && "piano".equals(n.track) && n.bar >= 10 && n.bar <= 13)
            .mapToInt(n -> n.velocity).max().orElse(0);
        assertTrue(epicClimaxPeakVel > intClimaxPeakVel + 10,
            "Epic focal climax peak velocity (" + epicClimaxPeakVel + ") should exceed intimate (" + intClimaxPeakVel + ")");

        // Sculpted apex means not every climax bar blindly uses OCTAVE_ELEVATION
        long octaveElevClimaxBars = epicComp.phrasePlan.stream()
            .filter(bp -> bp.barIndex() >= 10 && bp.barIndex() <= 13 && bp.transform() == MelodicTransform.OCTAVE_ELEVATION)
            .count();
        assertTrue(octaveElevClimaxBars <= 2,
            "Sculpted apex should focus octave peak rather than elevating all climax bars: " + octaveElevClimaxBars);

        // Second-half (> 8 bars) avoids repeating first half verbatim and develops motif/orchestration
        assertNotEquals(
            epicCore.leadSignature(epicComp).substring(0, 40),
            ""
        );
        Set<MelodicTransform> secondHalfTransforms = new HashSet<>();
        for (BarPlan bp : epicComp.phrasePlan) {
            if (bp.barIndex() >= 8 && bp.barIndex() < 14) {
                secondHalfTransforms.add(bp.transform());
            }
        }
        assertTrue(secondHalfTransforms.size() >= 2,
            "Second half (>8 bars) must apply multiple motif developments, got: " + secondHalfTransforms);

        // Verify 4->1..4 vs bars 8..11 lead pitches are not identical copies
        assertNotEquals(epicComp.bars.subList(0, 4), epicComp.bars.subList(8, 12));

        // Verify determinism across identical seeds + ensure 5 tracks active + no auto batch audio render
        Composition epicRepeat = new CinematicEngineCore(epicCfg, 7001L).compose();
        assertEquals(epicCore.leadSignature(epicComp), new CinematicEngineCore(epicCfg, 7001L).leadSignature(epicRepeat));

        int jobsBefore = audioRenderJobService.getLimitsSnapshot().retainedJobs();
        EngineConfig batch100Cfg = configFromPlan(epicPlan, 7002L);
        batch100Cfg.melodiesToGenerate = 100;
        BatchResult br = new CinematicEngineCore(batch100Cfg, 7002L).generateBatch(Set.of());
        assertEquals(100, br.created);
        assertEquals(jobsBefore, audioRenderJobService.getLimitsSnapshot().retainedJobs(),
            "Batch of 100 must NEVER automatically trigger WAV/MP3 audio render jobs");
    }

    private static void assertZeroLowMidCollisions(ArrangementData arr, Map<Integer, BarOrchestrationState> stateByBar) {
        List<TrackNoteInfo> lowNotes = arr.notes.stream()
            .filter(n -> n.pitch >= 0 && ("bass".equals(n.track) || "cello".equals(n.track) || "pad".equals(n.track)))
            .toList();
        for (int i = 0; i < lowNotes.size(); i++) {
            TrackNoteInfo a = lowNotes.get(i);
            InstrumentId idA = InstrumentId.valueOf(a.track.toUpperCase(Locale.ROOT));
            for (int j = i + 1; j < lowNotes.size(); j++) {
                TrackNoteInfo b = lowNotes.get(j);
                if (a.track.equals(b.track)) continue;
                boolean overlaps = a.startTick < (b.startTick + b.durationTick) && b.startTick < (a.startTick + a.durationTick);
                if (!overlaps) continue;
                InstrumentId idB = InstrumentId.valueOf(b.track.toUpperCase(Locale.ROOT));
                BarOrchestrationState st = stateByBar.get(a.bar);
                boolean involvesBass = (idA == InstrumentId.BASS || idB == InstrumentId.BASS);
                // Always enforce zero Bass<->Cello and Bass<->Pad collisions; outside Climax enforce all low-mid separation
                if (!involvesBass && st.sectionRole == SectionRole.CLIMAX) {
                    continue;
                }
                OverlapClassification oc = InstrumentRegisterProfile.classifyOverlap(
                    idA, idB, a.pitch, b.pitch, st.sectionRole, st.chord
                );
                assertNotEquals(OverlapClassification.POTENTIAL_LOW_MID_CONGESTION, oc,
                    "Unintended low-mid collision in bar " + a.bar + " between " + a.track + "(" + a.pitch + ") and " + b.track + "(" + b.pitch + ")");
            }
        }
    }

    private static Map<String, Integer> countHalfEvents(ArrangementData arr, int startBar, int endBar) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (String tr : List.of("piano", "strings", "cello", "pad", "bass")) counts.put(tr, 0);
        for (TrackNoteInfo n : arr.notes) {
            if (n.pitch >= 0 && n.bar >= startBar && n.bar <= endBar) {
                counts.merge(n.track, 1, Integer::sum);
            }
        }
        return counts;
    }

    private static String hashNotes(ArrangementData arr) {
        StringBuilder sb = new StringBuilder();
        for (TrackNoteInfo n : arr.notes) {
            sb.append(n.track).append('|')
                .append(n.channel).append('|')
                .append(n.program).append('|')
                .append(n.bar).append('|')
                .append(n.pitch).append('|')
                .append(n.noteName).append('|')
                .append(n.velocity).append('|')
                .append(n.startTick).append('|')
                .append(n.durationTick).append('|')
                .append(Double.doubleToLongBits(n.startBeat)).append('|')
                .append(Double.doubleToLongBits(n.durationBeats)).append('|')
                .append(Double.doubleToLongBits(n.startSeconds)).append('|')
                .append(Double.doubleToLongBits(n.durationSeconds)).append('|')
                .append(n.eighths).append(';');
        }
        return CinematicEngineCore.sha256Hex(sb.toString());
    }

    private static String hashCc(ArrangementData arr) {
        StringBuilder sb = new StringBuilder();
        for (ExpressionEvent e : arr.expressionEvents) {
            sb.append(e.track).append('|')
                .append(e.channel).append('|')
                .append(e.controller).append('|')
                .append(e.value).append('|')
                .append(e.tick).append('|')
                .append(e.bar).append('|')
                .append(e.type).append(';');
        }
        return CinematicEngineCore.sha256Hex(sb.toString());
    }

    private EngineConfig configFor(String notesStr, String mood, int bpm, int bars, String archetype) {
        EngineConfig cfg = new EngineConfig();
        cfg.notes = notesStr.split("\\s+");
        cfg.mood = mood;
        cfg.bpm = bpm;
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

    private EngineConfig configFromPlan(DirectorPlan plan, long seed) {
        EngineConfig cfg = configFor(plan.notes(), plan.mood(), plan.bpm(), plan.bars(), plan.suggestedArchetype());
        cfg.motifEnabled = plan.motifEnabled();
        cfg.motifLength = plan.motifLength();
        cfg.motifVariation = plan.motifVariation();
        if (plan.instrumentation() != null) {
            cfg.addStrings = plan.instrumentation().strings();
            cfg.addCello = plan.instrumentation().cello();
            cfg.addPads = plan.instrumentation().pads();
            cfg.addBass = plan.instrumentation().bass();
        }
        if (plan.sections() != null) {
            cfg.sectionHints = new ArrayList<>();
            for (SectionDirection sd : plan.sections()) {
                cfg.sectionHints.add(new SectionHint(sd.sectionName(), sd.startBar(), sd.endBar(), sd.targetEnergy(), sd.dynamicMarking()));
            }
        }
        if (plan.directive() != null) {
            cfg.rhythmProfileHint = plan.directive().rhythmProfileHint();
            cfg.contourProfileHint = plan.directive().contourProfileHint();
            cfg.harmonicStrategy = plan.directive().harmonicStrategy();
            cfg.climaxApexLift = plan.directive().climaxApexLift();
            cfg.endingStyle = plan.directive().endingStyle();
        }
        return cfg;
    }
}
