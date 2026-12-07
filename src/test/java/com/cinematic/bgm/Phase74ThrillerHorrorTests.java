package com.cinematic.bgm;

import com.cinematic.bgm.audio.AudioModels.AudioEffectsSettings;
import com.cinematic.bgm.audio.AudioModels.AudioFormatType;
import com.cinematic.bgm.audio.AudioModels.AudioRenderRequest;
import com.cinematic.bgm.audio.AudioModels.AudioRenderResult;
import com.cinematic.bgm.audio.AudioRendererPort;
import com.cinematic.bgm.engine.CinematicEngineCore;
import com.cinematic.bgm.engine.CinematicEngineCore.*;
import com.cinematic.bgm.engine.MoodCompositionProfile;
import com.cinematic.bgm.engine.MoodCompositionProfile.MoodSpec;
import com.cinematic.bgm.engine.SceneTensionAnalyzer;
import com.cinematic.bgm.engine.SceneTensionAnalyzer.*;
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
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class Phase74ThrillerHorrorTests {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private AudioRendererPort audioRenderer;

    private static final String[] DEFAULT_NOTE_POOL = {
        "C4", "D4", "E4", "G4", "A4", "B4",
        "C5", "D5", "E5", "G5", "A5", "B5"
    };

    private static final String SCENE_WATCHING =
        "A detective enters an apparently empty apartment at night. Everything seems normal, "
        + "but small details suggest someone has been inside. A faint sound comes from another room. "
        + "The detective slowly approaches. Just as the detective begins to relax, a terrifying "
        + "realization occurs: someone is standing directly behind them.";

    private static final String SCENE_HAUNTED =
        "An abandoned Victorian house at midnight. Shadows appear across broken walls. "
        + "Strange whispers echo down an empty hallway. A cold presence lingers in an upstairs room. "
        + "A sudden unseen movement shatters the silence.";

    private static final String SCENE_COUNTDOWN =
        "A high-stakes security team tracks an armed threat moving through a crowded terminal. "
        + "Time is running out. Surveillance cameras lose signal one by one. Suspect is approaching "
        + "the final gate. Every second counts until the final breach.";

    private static final String SCENE_FOREST =
        "A lone traveler walks through a misty dark forest at dusk. Branches snap in the distance "
        + "where nothing should be moving. Fog closes around the narrow trail. Something unseen "
        + "slowly begins following from behind the trees.";

    private EngineConfig baseConfig(String mood, String scene, int bpm, int bars, String orchMode) {
        EngineConfig cfg = new EngineConfig();
        cfg.notes = DEFAULT_NOTE_POOL.clone();
        cfg.bpm = bpm;
        cfg.bars = bars;
        cfg.mood = mood;
        cfg.sceneDescription = scene;
        cfg.melodiesToGenerate = 1;
        cfg.motifEnabled = true;
        cfg.motifLength = 4;
        cfg.motifVariation = 2;
        cfg.addStrings = true;
        cfg.addCello = true;
        cfg.addPads = true;
        cfg.addBass = true;
        cfg.orchestrationMode = orchMode;
        return cfg;
    }

    private String registerUser(String prefix) throws Exception {
        String username = prefix + "_" + System.nanoTime();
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

    private static double computeWindowRmsDbfs(byte[] wavBytes, double startSec, double endSec) {
        if (wavBytes == null || wavBytes.length < 44) return -120.0;
        ByteBuffer buf = ByteBuffer.wrap(wavBytes).order(ByteOrder.LITTLE_ENDIAN);
        int channels = buf.getShort(22) & 0xFFFF;
        int sampleRate = buf.getInt(24);
        int bitsPerSample = buf.getShort(34) & 0xFFFF;
        int bytesPerSample = Math.max(1, bitsPerSample / 8);

        int dataOffset = 12;
        int dataSize = 0;
        while (dataOffset + 8 <= wavBytes.length) {
            String chunkId = new String(wavBytes, dataOffset, 4);
            int chunkLen = buf.getInt(dataOffset + 4);
            if ("data".equals(chunkId)) {
                dataOffset += 8;
                dataSize = Math.min(chunkLen, wavBytes.length - dataOffset);
                break;
            }
            dataOffset += 8 + chunkLen;
        }
        if (dataSize <= 0) return -120.0;

        int frameSize = Math.max(1, channels * bytesPerSample);
        int totalFrames = dataSize / frameSize;
        int startFrame = Math.max(0, Math.min(totalFrames - 1, (int) Math.floor(startSec * sampleRate)));
        int endFrame = Math.max(startFrame + 1, Math.min(totalFrames, (int) Math.ceil(endSec * sampleRate)));

        double sumSq = 0.0;
        int count = 0;
        for (int f = startFrame; f < endFrame; f++) {
            int pos = dataOffset + f * frameSize;
            for (int c = 0; c < channels; c++) {
                short sample = buf.getShort(pos + c * 2);
                double norm = sample / 32768.0;
                sumSq += norm * norm;
                count++;
            }
        }
        if (count == 0 || sumSq <= 0.0) return -120.0;
        double rms = Math.sqrt(sumSq / count);
        return 20.0 * Math.log10(rms);
    }

    @Test
    void metadataIncludesThrillerAndHorrorWhilePreservingLegacyMoodsAndValidation() throws Exception {
        MvcResult res = mockMvc.perform(get("/api/engine/metadata"))
            .andExpect(status().isOk())
            .andReturn();
        JsonNode root = objectMapper.readTree(res.getResponse().getContentAsString());
        List<String> moods = new ArrayList<>();
        root.get("moods").forEach(n -> moods.add(n.asText()));
        assertEquals(
            List.of("EMOTIONAL", "ROMANTIC", "SAD", "DARK", "THRILLER", "HORROR", "HOPEFUL", "EPIC"),
            moods
        );

        MoodSpec thrillerSpec = MoodCompositionProfile.resolve("THRILLER");
        MoodSpec horrorSpec = MoodCompositionProfile.resolve("HORROR");
        assertNotEquals(thrillerSpec.moodKey(), horrorSpec.moodKey());
        assertTrue(thrillerSpec.favorPizzicatoPulse(), "Thriller mood should favor rhythmic pizzicato pulse");
        assertFalse(horrorSpec.favorPizzicatoPulse(), "Horror mood should avoid bright pizzicato clockwork pulse");
        assertFalse(horrorSpec.allowLowBrassWeight(), "Horror mood should restrain heroic low brass choir");
        assertTrue(horrorSpec.restChance() > thrillerSpec.restChance(), "Horror should breathe with more rest silence");

        String token = registerUser("p74_bad_mood");
        String badReq = """
            {
              "title": "Invalid Mood Test",
              "notes": "C4 D4 E4 G4",
              "bpm": 88,
              "bars": 8,
              "mood": "SPACE_OPERA",
              "count": 1,
              "orchestrationMode": "SYMPHONIC_ORCHESTRA"
            }
            """;
        mockMvc.perform(post("/api/compositions/generate")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(badReq))
            .andExpect(status().isBadRequest());
    }

    @Test
    void sceneTensionAnalyzerDetectsFourDistinctTrajectoriesAndLeavesLegacyMoodsUntouched() {
        SceneCompositionDirective watching = SceneTensionAnalyzer.analyze(
            baseConfig("DARK", SCENE_WATCHING, 88, 16, "SYMPHONIC_ORCHESTRA")
        );
        assertTrue(watching.active());
        assertEquals(SuspenseTrajectory.PSYCHOLOGICAL_BUILD, watching.trajectory());
        assertTrue(watching.tensionEvents().stream().anyMatch(e -> e.type() == TensionEventType.CAESURA_SILENCE));
        assertTrue(watching.tensionEvents().stream().anyMatch(e -> e.type() == TensionEventType.STINGER_IMPACT));

        SceneCompositionDirective haunted = SceneTensionAnalyzer.analyze(
            baseConfig("DARK", SCENE_HAUNTED, 60, 12, "SYMPHONIC_ORCHESTRA")
        );
        assertTrue(haunted.active());
        assertEquals(SuspenseTrajectory.SUPERNATURAL_DREAD, haunted.trajectory());
        assertTrue(haunted.constraints().suppressContinuousPercussion());
        assertFalse(haunted.constraints().allowHeroicBrassChoir());
        assertTrue(haunted.constraints().preferSparsePiano());

        SceneCompositionDirective countdown = SceneTensionAnalyzer.analyze(
            baseConfig("EPIC", SCENE_COUNTDOWN, 110, 16, "SYMPHONIC_ORCHESTRA")
        );
        assertTrue(countdown.active());
        assertEquals(SuspenseTrajectory.COUNTDOWN_SUSPENSE, countdown.trajectory());
        assertTrue(countdown.constraints().preferPizzicatoOstinato());

        SceneCompositionDirective forest = SceneTensionAnalyzer.analyze(
            baseConfig("DARK", SCENE_FOREST, 66, 12, "SYMPHONIC_ORCHESTRA")
        );
        assertTrue(forest.active());
        assertEquals(SuspenseTrajectory.ISOLATION, forest.trajectory());
        assertTrue(forest.constraints().maxConcurrentTracksOutsideStinger() <= 4);

        // Legacy non-suspense cues remain completely inactive
        SceneCompositionDirective hopeful = SceneTensionAnalyzer.analyze(
            baseConfig("HOPEFUL", "Warm nostalgic autumn sunrise over golden hills", 96, 12, "SYMPHONIC_ORCHESTRA")
        );
        assertFalse(hopeful.active());
        assertEquals(SuspenseTrajectory.NONE, hopeful.trajectory());

        SceneCompositionDirective romantic = SceneTensionAnalyzer.analyze(
            baseConfig("ROMANTIC", "Moonlit waltz across calm water", 80, 12, "SYMPHONIC_ORCHESTRA")
        );
        assertFalse(romantic.active());
    }

    @Test
    void defaultNotePoolBreaksOutOfCMajorTrapAndDirectApiRespectsSceneWithoutCreativeDirector() throws Exception {
        String token = registerUser("p74_direct_scene");
        String payload = objectMapper.writeValueAsString(Map.ofEntries(
            Map.entry("title", "Someone Is Watching"),
            Map.entry("sceneDescription", SCENE_WATCHING),
            Map.entry("notes", String.join(" ", DEFAULT_NOTE_POOL)),
            Map.entry("bpm", 88),
            Map.entry("bars", 16),
            Map.entry("mood", "DARK"),
            Map.entry("count", 1),
            Map.entry("motifEnabled", true),
            Map.entry("motifLength", 4),
            Map.entry("motifVariation", 2),
            Map.entry("addStrings", true),
            Map.entry("addCello", true),
            Map.entry("addPads", true),
            Map.entry("addBass", true),
            Map.entry("orchestrationMode", "SYMPHONIC_ORCHESTRA")
        ));

        MvcResult genRes = mockMvc.perform(post("/api/compositions/generate")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(payload))
            .andExpect(status().isCreated())
            .andReturn();

        JsonNode created = objectMapper.readTree(genRes.getResponse().getContentAsString());
        JsonNode comp = created.get("compositions").get(0);
        JsonNode arrNode = comp.get("arrangement");
        assertEquals(88, comp.get("bpm").asInt(), "User BPM must be preserved exactly");
        assertEquals(16, comp.get("bars").asInt(), "User bar count must be preserved exactly");
        assertEquals("PSYCHOLOGICAL_BUILD", arrNode.get("suspenseTrajectory").asText());
        assertTrue(arrNode.get("tensionEvents").size() >= 2, "Must schedule silence/stinger/subito tension events");

        // Verify chords are dark/minor/diminished/bII — NOT dominated by bright C Major triads
        int majorTriadCount = 0;
        int darkOrDissonantCount = 0;
        String lastChord = "";
        JsonNode chords = arrNode.get("chords");
        for (JsonNode c : chords) {
            String label = c.hasNonNull("chordSymbol") ? c.get("chordSymbol").asText("") : c.path("chordLabel").asText("");
            String quality = c.path("quality").asText("");
            lastChord = label;
            if (quality.contains("DIM") || quality.contains("AUG") || quality.contains("SUS")
                    || quality.contains("B5") || quality.contains("MINOR")
                    || label.contains("dim") || label.contains("m7b5") || label.contains("sus") || label.endsWith("m")) {
                darkOrDissonantCount++;
            } else {
                majorTriadCount++;
            }
        }
        assertTrue(darkOrDissonantCount > majorTriadCount,
            "Expected predominantly minor/diminished/suspended chords even with C D E G A B input, got: " + chords);
        assertFalse("C".equals(lastChord) || "G".equals(lastChord),
            "Thriller cue should not end on a resolved bright C or G major cadence, got ending: " + lastChord);

        // Verify melodic semitone/tritone tension intervals exist in the generated composition
        List<Integer> melodyPitches = new ArrayList<>();
        for (JsonNode n : arrNode.get("notes")) {
            String track = n.get("track").asText("");
            int p = n.get("pitch").asInt();
            if (p >= 60 && ("piano".equals(track) || "violin".equals(track) || "muted_trumpet".equals(track))) {
                melodyPitches.add(p);
            }
        }
        boolean hasMinorSecondOrTritone = false;
        for (int i = 1; i < melodyPitches.size(); i++) {
            int diff = Math.abs(melodyPitches.get(i) - melodyPitches.get(i - 1));
            if (diff == 1 || diff == 6) {
                hasMinorSecondOrTritone = true;
                break;
            }
        }
        assertTrue(hasMinorSecondOrTritone,
            "Expected at least one minor-2nd or tritone interval in thriller lead lines, got " + melodyPitches.size() + " lead notes");

        // Verify legacy EPIC with bright default pool stays unaffected
        EngineConfig brightEpic = baseConfig("EPIC", "", 112, 8, "SYMPHONIC_ORCHESTRA");
        CinematicEngineCore epicCore = new CinematicEngineCore(brightEpic, 99L);
        ArrangementData epicArr = epicCore.buildArrangementData(epicCore.compose());
        assertTrue(epicArr.suspenseTrajectory == null || "NONE".equals(epicArr.suspenseTrajectory));
        assertTrue(epicArr.tensionEvents == null || epicArr.tensionEvents.isEmpty());

        // Verify JSON / MIDI / WAV / MP3 consistency for generated cue
        long id = comp.get("id").asLong();
        byte[] midiBytes = mockMvc.perform(get("/api/compositions/" + id + "/midi")
                .header("Authorization", "Bearer " + token))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsByteArray();
        Sequence seq = MidiSystem.getSequence(new ByteArrayInputStream(midiBytes));
        assertTrue(seq.getTracks().length >= 2);

        byte[] wavBytes = mockMvc.perform(post("/api/compositions/" + id + "/audio/export")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"format\":\"WAV\"}"))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsByteArray();
        assertEquals("RIFF", new String(wavBytes, 0, 4));

        byte[] mp3Bytes = mockMvc.perform(post("/api/compositions/" + id + "/audio/export")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"format\":\"MP3\"}"))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsByteArray();
        assertTrue(mp3Bytes.length > 10_000, "MP3 export should contain real encoded audio frames");
    }

    @Test
    void caesuraSilencesAndStingerImpactsExecuteInArrangementAndRenderedWav() {
        EngineConfig cfg = baseConfig("HORROR", SCENE_HAUNTED, 60, 12, "SYMPHONIC_ORCHESTRA");
        CinematicEngineCore core = new CinematicEngineCore(cfg, 4444L);
        ArrangementData arr = core.buildArrangementData(core.compose());

        assertEquals("SUPERNATURAL_DREAD", arr.suspenseTrajectory);
        TensionEvent silenceEvt = arr.tensionEvents.stream()
            .filter(e -> e.type() == TensionEventType.CAESURA_SILENCE)
            .findFirst()
            .orElseThrow(() -> new AssertionError("Expected CAESURA_SILENCE in SUPERNATURAL_DREAD"));
        TensionEvent stingerEvt = arr.tensionEvents.stream()
            .filter(e -> e.type() == TensionEventType.STINGER_IMPACT)
            .findFirst()
            .orElseThrow(() -> new AssertionError("Expected STINGER_IMPACT in SUPERNATURAL_DREAD"));

        double secPerBeat = 60.0 / cfg.bpm;
        double silStartSec = ((silenceEvt.bar() - 1) * 4.0 + silenceEvt.beatOffset()) * secPerBeat;
        double silEndSec = silStartSec + silenceEvt.durationBeats() * secPerBeat;
        long silStartTick = Math.round(((silenceEvt.bar() - 1) * 4.0 + silenceEvt.beatOffset()) * CinematicEngineCore.PPQ);

        // Every sounding note must be cleared cleanly out of the caesura silence window
        for (TrackNoteInfo n : arr.notes) {
            if (n.startSeconds < silEndSec - 0.02 && (n.startSeconds + n.durationSeconds) > silStartSec + 0.02) {
                fail("Note on track " + n.track + " bar " + n.bar + " overlaps CAESURA_SILENCE window ["
                    + silStartSec + ", " + silEndSec + "]");
            }
        }

        // Sustain pedal CC64=0 must reset at the silence boundary
        boolean hasPedalKillAtSilence = arr.expressionEvents.stream()
            .anyMatch(e -> e.controller == 64 && e.value == 0 && Math.abs(e.tick - silStartTick) <= 24);
        assertTrue(hasPedalKillAtSilence, "CAESURA_SILENCE must emit CC64=0 sustain cutoff");

        // Stinger impact must place high-velocity shock notes (>=88, clipped cleanly below 110 for mix headroom)
        double stingerStartSec = ((stingerEvt.bar() - 1) * 4.0 + stingerEvt.beatOffset()) * secPerBeat;
        boolean hasShockNote = arr.notes.stream()
            .anyMatch(n -> Math.abs(n.startSeconds - stingerStartSec) < 0.05 && n.velocity >= 88);
        assertTrue(hasShockNote, "STINGER_IMPACT must emit high-velocity shock attack at target timestamp");

        // Render to WAV and measure silence drop followed by stinger spike
        AudioRenderResult rendered = audioRenderer.render(new AudioRenderRequest(
            999L, "haunted_silence_test", arr, cfg.bpm, Map.of(), AudioEffectsSettings.defaults(), AudioFormatType.WAV
        ));
        double lateSilenceRms = computeWindowRmsDbfs(rendered.bytes(), Math.max(silStartSec + 0.45, silEndSec - 1.0), silEndSec - 0.03);
        double stingerRms = computeWindowRmsDbfs(rendered.bytes(), stingerStartSec, stingerStartSec + 0.6);
        assertTrue(stingerRms - lateSilenceRms >= 10.0,
            String.format("Expected sharp dynamic jump from caesura pause (%.1f dBFS) into stinger impact (%.1f dBFS)",
                lateSilenceRms, stingerRms));
    }

    @Test
    void fourTrajectoriesShowDistinctOrchestrationTextureAndZeroChannelCollisions() {
        ArrangementData watching = generateArr("THRILLER", SCENE_WATCHING, 88, 16, 1001L);
        ArrangementData haunted = generateArr("HORROR", SCENE_HAUNTED, 60, 12, 1002L);
        ArrangementData countdown = generateArr("THRILLER", SCENE_COUNTDOWN, 110, 16, 1003L);
        ArrangementData forest = generateArr("HORROR", SCENE_FOREST, 66, 12, 1004L);

        assertEquals("PSYCHOLOGICAL_BUILD", watching.suspenseTrajectory);
        assertEquals("SUPERNATURAL_DREAD", haunted.suspenseTrajectory);
        assertEquals("COUNTDOWN_SUSPENSE", countdown.suspenseTrajectory);
        assertEquals("ISOLATION", forest.suspenseTrajectory);

        // Suppressed heroic trumpet choir in dread and isolation
        assertEquals(0, countTrackNotes(haunted, "trumpet"), "SUPERNATURAL_DREAD must not include bright heroic trumpet");
        assertEquals(0, countTrackNotes(forest, "trumpet"), "ISOLATION must not include bright heroic trumpet");

        // Continuous percussion suppressed in isolation/haunted (only optional stinger percussion permitted)
        assertTrue(countTrackNotes(haunted, "percussion") <= 4, "Horror dread must avoid continuous percussion loops");
        assertTrue(countTrackNotes(forest, "timpani") <= 2, "Isolation must keep timpani sparse/stinger-only");

        // Countdown suspense has high pizzicato density and more notes than sparse isolation
        int countdownPizz = countTrackNotes(countdown, "pizzicato_strings");
        assertTrue(countdownPizz >= 24, "Countdown suspense must drive active pizzicato pulse, got " + countdownPizz);
        assertTrue(countdown.totalNotes > forest.totalNotes * 2,
            "Countdown suspense density must clearly exceed sparse isolation cue");

        // Isolation stays sparse: non-stinger bars never blow up into 10-track tutti
        Set<Integer> stingerBars = new HashSet<>();
        for (TensionEvent ev : forest.tensionEvents) {
            if (ev.type() == TensionEventType.STINGER_IMPACT) stingerBars.add(ev.bar());
        }
        Map<Integer, Set<String>> tracksPerBar = new HashMap<>();
        for (TrackNoteInfo n : forest.notes) {
            if ("melody".equals(n.track) || n.bar <= 0) continue;
            tracksPerBar.computeIfAbsent(n.bar, k -> new HashSet<>()).add(n.track);
        }
        for (Map.Entry<Integer, Set<String>> e : tracksPerBar.entrySet()) {
            if (!stingerBars.contains(e.getKey())) {
                assertTrue(e.getValue().size() <= 4,
                    "Isolation bar " + e.getKey() + " should keep sparse texture <= 4 layers, got " + e.getValue());
            }
        }

        // Verify zero channel collision between timpani and muted_trumpet in any cue
        for (ArrangementData arr : List.of(watching, haunted, countdown, forest)) {
            Set<Integer> timpChannels = trackChannels(arr, "timpani");
            Set<Integer> mutedTptChannels = trackChannels(arr, "muted_trumpet");
            Set<Integer> overlap = new HashSet<>(timpChannels);
            overlap.retainAll(mutedTptChannels);
            assertTrue(overlap.isEmpty(),
                "timpani and muted_trumpet collided on MIDI channel(s) " + overlap + " in " + arr.suspenseTrajectory);
        }

        // Classic 5 mode supports THRILLER & HORROR cleanly
        EngineConfig classicHorror = baseConfig("HORROR", SCENE_HAUNTED, 64, 8, "CLASSIC_5");
        CinematicEngineCore classicCore = new CinematicEngineCore(classicHorror, 2026L);
        ArrangementData classicArr = classicCore.buildArrangementData(classicCore.compose());
        assertEquals("CLASSIC_5", classicArr.orchestrationMode);
        assertTrue(classicArr.totalNotes > 0);
    }

    private ArrangementData generateArr(String mood, String scene, int bpm, int bars, long seed) {
        EngineConfig cfg = baseConfig(mood, scene, bpm, bars, "SYMPHONIC_ORCHESTRA");
        CinematicEngineCore core = new CinematicEngineCore(cfg, seed);
        return core.buildArrangementData(core.compose());
    }

    private static int countTrackNotes(ArrangementData arr, String track) {
        int c = 0;
        for (TrackNoteInfo n : arr.notes) {
            if (track.equals(n.track)) c++;
        }
        return c;
    }

    private static Set<Integer> trackChannels(ArrangementData arr, String track) {
        Set<Integer> channels = new HashSet<>();
        for (TrackNoteInfo n : arr.notes) {
            if (track.equals(n.track)) channels.add(n.channel);
        }
        return channels;
    }
}
