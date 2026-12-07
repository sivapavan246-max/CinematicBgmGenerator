package com.cinematic.bgm;

import com.cinematic.bgm.audio.AudioModels.*;
import com.cinematic.bgm.audio.AudioRendererPort;
import com.cinematic.bgm.audio.SoundFontAudioRenderer;
import com.cinematic.bgm.engine.CinematicEngineCore;
import com.cinematic.bgm.engine.CinematicEngineCore.*;
import com.cinematic.bgm.entity.CompositionEntity;
import com.cinematic.bgm.entity.UserEntity;
import com.cinematic.bgm.exception.ApiException;
import com.cinematic.bgm.repository.CompositionRepository;
import com.cinematic.bgm.repository.UserRepository;
import com.cinematic.bgm.service.AudioRenderJobService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ResourceLoader;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import java.io.ByteArrayInputStream;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class Phase4HardeningTests {

    @Autowired
    private AudioRendererPort audioRenderer;

    @Autowired
    private ResourceLoader resourceLoader;

    @Autowired
    private CompositionRepository compositionRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private MockMvc mockMvc;

    private ArrangementData buildArrangement(int bpm, int bars) {
        EngineConfig cfg = new EngineConfig();
        cfg.notes = new String[]{"C", "D", "E", "F", "G", "A", "B", "C", "D", "E", "F", "G"};
        cfg.bpm = bpm;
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
        cfg.archetype = ArrangementArchetype.SYMPHONIC_SWELL.name();

        CinematicEngineCore engine = new CinematicEngineCore(cfg);
        Composition comp = engine.generateBatch(Set.of()).compositions.get(0);
        return engine.buildArrangementData(comp);
    }

    private CompositionEntity persistTestComposition(String usernameSuffix, int bpm, int bars) throws Exception {
        UserEntity user = new UserEntity();
        user.setUsername("harden_" + usernameSuffix + "_" + UUID.randomUUID().toString().substring(0, 6));
        user.setEmail(user.getUsername() + "@example.com");
        user.setPasswordHash("hashed");
        user = userRepository.save(user);

        ArrangementData arr = buildArrangement(bpm, bars);
        CompositionEntity entity = new CompositionEntity();
        entity.setUser(user);
        entity.setTitle("Harden Cue");
        entity.setStem("Harden_" + user.getId());
        entity.setNotesInput("C D E F G A B C D E F G");
        entity.setBpm(bpm);
        entity.setMood("EMOTIONAL");
        entity.setBars(bars);
        entity.setMotifEnabled(true);
        entity.setMotifLength(4);
        entity.setMotifVariation(2);
        entity.setAddStrings(true);
        entity.setAddCello(true);
        entity.setAddPads(true);
        entity.setAddBass(true);
        String fp = "fp-" + UUID.randomUUID();
        entity.setFingerprint(fp);
        entity.setFingerprintHash(CinematicEngineCore.sha256Hex(fp));
        entity.setTotalNotes(arr.notes.size());
        entity.setDurationSeconds(arr.durationSeconds);
        entity.setArrangementJson(objectMapper.writeValueAsString(arr));
        return compositionRepository.save(entity);
    }

    @Test
    void enforcesMaxRenderDurationBeforeBufferAllocation() throws Exception {
        // Strict renderer budget: 10s max
        SoundFontAudioRenderer tightRenderer = new SoundFontAudioRenderer(
            resourceLoader, true, "", 10.0, 10 * 44100
        );
        ArrangementData arr8 = buildArrangement(60, 8); // 32s score + tail > 10s
        assertThrows(IllegalArgumentException.class, () ->
            tightRenderer.render(new AudioRenderRequest(1L, "TooLong", arr8, 60, null, AudioEffectsSettings.defaults(), AudioFormatType.WAV))
        );

        // Service layer also validates duration BEFORE queueing or calling renderer
        CompositionEntity saved = persistTestComposition("dur", 60, 8);
        AtomicInteger renderCalls = new AtomicInteger(0);
        AudioRendererPort spyRenderer = new AudioRendererPort() {
            @Override public AudioRendererInfo rendererInfo() { return audioRenderer.rendererInfo(); }
            @Override public AudioRenderResult render(AudioRenderRequest req, RenderProgressListener l) {
                renderCalls.incrementAndGet();
                return null;
            }
        };
        AudioRenderJobService tightSvc = new AudioRenderJobService(
            spyRenderer, compositionRepository, objectMapper, Clock.systemUTC(),
            true, 1, 2, 5000, 32, 12.0, 12 * 44100, 4, 2_000_000L, 60L, false
        );
        try {
            ApiException ex = assertThrows(ApiException.class, () ->
                tightSvc.startJob(saved.getUser().getId(), saved.getId(), new AudioExportRequestDto("WAV", null, null))
            );
            assertEquals(HttpStatus.BAD_REQUEST, ex.getStatus());
            assertEquals(0, renderCalls.get(), "Renderer must never be invoked when estimated duration exceeds limit");
        } finally {
            tightSvc.shutdown();
        }
    }

    @Test
    void rendersSlowestBpmAndLongestCompositionWithinDefaultSafeLimits() throws Exception {
        // Slowest allowed BPM = 30, longest allowed Bars = 32 -> 256.0s score + tail (~259s total <= 270s default limit)
        ArrangementData maxCue = buildArrangement(30, 32);
        assertEquals(256.0, maxCue.durationSeconds, 0.5);

        Runtime rt = Runtime.getRuntime();
        System.gc();
        long heapBefore = rt.totalMemory() - rt.freeMemory();

        AudioRenderResult wav = audioRenderer.render(new AudioRenderRequest(
            99L, "MaxCue_30bpm_32bars", maxCue, 30, null, AudioEffectsSettings.defaults(), AudioFormatType.WAV
        ));

        assertEquals("audio/wav", wav.contentType());
        assertTrue(wav.durationSeconds() > 256.0 && wav.durationSeconds() <= 270.0);
        assertTrue(wav.peakAmplitude() > 0.05 && wav.peakAmplitude() <= 0.99);

        try (AudioInputStream ais = AudioSystem.getAudioInputStream(new ByteArrayInputStream(wav.bytes()))) {
            assertEquals(44100.0f, ais.getFormat().getSampleRate(), 0.1f);
        }

        // Release result reference and verify memory can be reclaimed cleanly
        int wavSizeKb = wav.bytes().length / 1024;
        long renderMs = wav.renderTimeMs();
        wav = null;
        System.gc();
        long heapAfter = rt.totalMemory() - rt.freeMemory();

        System.out.printf("HARDENING_MAX_CUE: 30BPM/32bars WAV=%d ms (%d KB), post-GC heapDelta=%.2f MB%n",
            renderMs, wavSizeKb, (heapAfter - heapBefore) / (1024.0 * 1024.0));
        assertTrue(renderMs < 20000, "Max cue render unexpectedly slow: " + renderMs + " ms");
    }

    @Test
    void boundedQueueRejectsOverflowWith429AcrossAsyncAndSync() throws Exception {
        CompositionEntity saved = persistTestComposition("sat", 96, 4);
        Long userId = saved.getUser().getId();
        Long compId = saved.getId();

        CountDownLatch workerEntered = new CountDownLatch(1);
        CountDownLatch releaseWorkers = new CountDownLatch(1);

        AudioRendererPort blockingRenderer = new AudioRendererPort() {
            @Override public AudioRendererInfo rendererInfo() { return audioRenderer.rendererInfo(); }
            @Override public AudioRenderResult render(AudioRenderRequest req, RenderProgressListener l) {
                workerEntered.countDown();
                try {
                    assertTrue(releaseWorkers.await(10, TimeUnit.SECONDS));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return new AudioRenderResult(AudioFormatType.WAV, "ok.wav", "audio/wav", new byte[1024], 5.0, 44100, 2, 10, true, "stub", 0.5);
            }
        };

        // workers=1, queueCapacity=2 -> maxInFlight = 3
        AudioRenderJobService svc = new AudioRenderJobService(
            blockingRenderer, compositionRepository, objectMapper, Clock.systemUTC(),
            true, 1, 2, 5000, 32, 270.0, 11_907_000, 8, 5_000_000L, 60L, false
        );
        try {
            AudioJobStatusDto j1 = svc.startJob(userId, compId, new AudioExportRequestDto("WAV", null, null));
            assertTrue(workerEntered.await(5, TimeUnit.SECONDS));
            AudioJobStatusDto j2 = svc.startJob(userId, compId, new AudioExportRequestDto("WAV", null, null));
            AudioJobStatusDto j3 = svc.startJob(userId, compId, new AudioExportRequestDto("WAV", null, null));
            assertNotNull(j2.jobId());
            assertNotNull(j3.jobId());

            // 4th async job and 4th sync export must both be rejected immediately with 429 TOO_MANY_REQUESTS
            ApiException asyncSat = assertThrows(ApiException.class, () ->
                svc.startJob(userId, compId, new AudioExportRequestDto("WAV", null, null))
            );
            assertEquals(HttpStatus.TOO_MANY_REQUESTS, asyncSat.getStatus());

            ApiException syncSat = assertThrows(ApiException.class, () ->
                svc.renderSynchronously(userId, compId, new AudioExportRequestDto("WAV", null, null))
            );
            assertEquals(HttpStatus.TOO_MANY_REQUESTS, syncSat.getStatus());

            // Unblock workers -> queue drains and accepts new renders again
            releaseWorkers.countDown();
            String st = "QUEUED";
            for (int i = 0; i < 40 && !"COMPLETED".equals(st); i++) {
                Thread.sleep(50);
                st = svc.getJobStatus(userId, j1.jobId()).status();
            }
            assertEquals("COMPLETED", st);

            AudioRenderResult postDrain = svc.renderSynchronously(userId, compId, new AudioExportRequestDto("WAV", null, null));
            assertNotNull(postDrain.bytes());
        } finally {
            releaseWorkers.countDown();
            svc.shutdown();
        }
    }

    @Test
    void asyncAndSyncRendersShareStrictWorkerConcurrencyLimit() throws Exception {
        CompositionEntity saved = persistTestComposition("conc", 96, 4);
        Long userId = saved.getUser().getId();
        Long compId = saved.getId();

        AtomicInteger concurrentNow = new AtomicInteger(0);
        AtomicInteger maxConcurrent = new AtomicInteger(0);

        AudioRendererPort instrumentedRenderer = new AudioRendererPort() {
            @Override public AudioRendererInfo rendererInfo() { return audioRenderer.rendererInfo(); }
            @Override public AudioRenderResult render(AudioRenderRequest req, RenderProgressListener l) {
                int c = concurrentNow.incrementAndGet();
                maxConcurrent.accumulateAndGet(c, Math::max);
                try {
                    Thread.sleep(60);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    concurrentNow.decrementAndGet();
                }
                return new AudioRenderResult(AudioFormatType.WAV, "conc.wav", "audio/wav", new byte[2048], 4.0, 44100, 2, 60, true, "stub", 0.5);
            }
        };

        // workers=1, queueCapacity=8 -> maxConcurrent must NEVER exceed 1 even under mixed async+sync bursts
        AudioRenderJobService svc = new AudioRenderJobService(
            instrumentedRenderer, compositionRepository, objectMapper, Clock.systemUTC(),
            true, 1, 8, 10_000, 32, 270.0, 11_907_000, 8, 5_000_000L, 60L, false
        );

        ExecutorService callers = Executors.newFixedThreadPool(6);
        try {
            List<Future<?>> futures = new ArrayList<>();
            List<String> asyncJobIds = Collections.synchronizedList(new ArrayList<>());

            for (int i = 0; i < 3; i++) {
                futures.add(callers.submit(() -> {
                    AudioJobStatusDto st = svc.startJob(userId, compId, new AudioExportRequestDto("WAV", null, null));
                    asyncJobIds.add(st.jobId());
                }));
                futures.add(callers.submit(() -> {
                    AudioRenderResult res = svc.renderSynchronously(userId, compId, new AudioExportRequestDto("WAV", null, null));
                    assertNotNull(res.bytes());
                }));
            }
            for (Future<?> f : futures) {
                f.get(15, TimeUnit.SECONDS);
            }
            for (String jid : asyncJobIds) {
                String status = "QUEUED";
                for (int i = 0; i < 60 && !"COMPLETED".equals(status); i++) {
                    Thread.sleep(50);
                    status = svc.getJobStatus(userId, jid).status();
                }
                assertEquals("COMPLETED", status);
            }

            assertEquals(1, maxConcurrent.get(),
                "Shared concurrency semaphore must limit simultaneous async + sync renders to workers=1");
        } finally {
            callers.shutdownNow();
            svc.shutdown();
        }
    }

    @Test
    void enforcesRetainedBytesBudgetAndTtlExpiryCleanup() throws Exception {
        CompositionEntity saved = persistTestComposition("ttl", 96, 4);
        Long userId = saved.getUser().getId();
        Long compId = saved.getId();

        AtomicReference<Instant> fakeNow = new AtomicReference<>(Instant.parse("2026-12-04T12:00:00Z"));
        Clock mutableClock = new Clock() {
            @Override public java.time.ZoneId getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(java.time.ZoneId zone) { return this; }
            @Override public Instant instant() { return fakeNow.get(); }
        };

        AudioRendererPort sizedRenderer = new AudioRendererPort() {
            @Override public AudioRendererInfo rendererInfo() { return audioRenderer.rendererInfo(); }
            @Override public AudioRenderResult render(AudioRenderRequest req, RenderProgressListener l) {
                // 120 KB per job
                return new AudioRenderResult(AudioFormatType.WAV, "sized.wav", "audio/wav", new byte[120_000], 2.0, 44100, 2, 5, true, "stub", 0.4);
            }
        };

        // maxRetainedBytes = 200 KB (< 2 * 120 KB), ttl = 60s
        AudioRenderJobService svc = new AudioRenderJobService(
            sizedRenderer, compositionRepository, objectMapper, mutableClock,
            true, 1, 4, 5000, 32, 270.0, 11_907_000, 10, 200_000L, 60L, false
        );
        try {
            AudioJobStatusDto j1 = svc.startJob(userId, compId, new AudioExportRequestDto("WAV", null, null));
            waitForTerminal(svc, userId, j1.jobId());
            assertEquals(120_000L, svc.getLimitsSnapshot().retainedBytes());

            // 2nd 120 KB job exceeds 200 KB budget -> j1 payload must be evicted while j2 stays retained
            AudioJobStatusDto j2 = svc.startJob(userId, compId, new AudioExportRequestDto("WAV", null, null));
            waitForTerminal(svc, userId, j2.jobId());
            assertTrue(svc.getLimitsSnapshot().retainedBytes() <= 200_000L);
            assertEquals(120_000L, svc.getLimitsSnapshot().retainedBytes());
            assertEquals("EVICTED", svc.getJobStatus(userId, j1.jobId()).status());

            ApiException evictedEx = assertThrows(ApiException.class, () -> svc.getJobDownload(userId, j1.jobId()));
            assertEquals(HttpStatus.GONE, evictedEx.getStatus());
            assertEquals(120_000, svc.getJobDownload(userId, j2.jobId()).bytes().length);

            // Advance clock past TTL (65s) -> j2 expires and bytes drop to 0
            fakeNow.set(fakeNow.get().plusSeconds(65));
            svc.cleanupExpiredJobs();
            assertEquals(0L, svc.getLimitsSnapshot().retainedBytes());
            assertEquals("EXPIRED", svc.getJobStatus(userId, j2.jobId()).status());
            ApiException expiredEx = assertThrows(ApiException.class, () -> svc.getJobDownload(userId, j2.jobId()));
            assertEquals(HttpStatus.GONE, expiredEx.getStatus());

            // Advance clock past 2 * TTL -> metadata records purged completely
            fakeNow.set(fakeNow.get().plusSeconds(70));
            svc.cleanupExpiredJobs();
            ApiException purgedEx = assertThrows(ApiException.class, () -> svc.getJobStatus(userId, j2.jobId()));
            assertEquals(HttpStatus.NOT_FOUND, purgedEx.getStatus());
        } finally {
            svc.shutdown();
        }
    }

    @Test
    void apiExposesConservativeLimitsEndpointFor512MbServer() throws Exception {
        String regJson = "{\"username\":\"limitsuser\",\"email\":\"limits@example.com\",\"password\":\"password123\"}";
        MvcResult regRes = mockMvc.perform(post("/api/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(regJson))
            .andExpect(status().isCreated())
            .andReturn();
        String token = objectMapper.readTree(regRes.getResponse().getContentAsString()).get("token").asText();

        mockMvc.perform(get("/api/audio/limits")
                .header("Authorization", "Bearer " + token))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.workers").value(1))
            .andExpect(jsonPath("$.queueCapacity").value(4))
            .andExpect(jsonPath("$.maxRenderBars").value(32))
            .andExpect(jsonPath("$.maxRenderDurationSeconds").value(270.0))
            .andExpect(jsonPath("$.maxRetainedBytes").value(52428800))
            .andExpect(jsonPath("$.jobTtlSeconds").value(300));
    }

    @Test
    void verifiesRenderPortFallbackLocalAudioDefaultAndThirdPartyNotices() throws Exception {
        String appProps = java.nio.file.Files.readString(
            java.nio.file.Path.of("src", "main", "resources", "application.properties")
        );
        assertTrue(appProps.contains("server.port=${PORT:${SERVER_PORT:8080}}"),
            "application.properties must support Render PORT fallback to SERVER_PORT:8080");
        assertTrue(appProps.contains("app.audio.enabled=${AUDIO_RENDERING_ENABLED:true}"),
            "Local development audio rendering must remain enabled by default");

        String readme = java.nio.file.Files.readString(java.nio.file.Path.of("README.md"));
        assertTrue(readme.contains("AUDIO_RENDER_WORKERS=1"));
        assertTrue(readme.contains("AUDIO_QUEUE_CAPACITY=2"));
        assertTrue(readme.contains("AUDIO_MAX_RENDER_DURATION_SECONDS=120"));
        assertTrue(readme.contains("AUDIO_MAX_RETAINED_BYTES=26214400"));
        assertTrue(readme.contains("AUDIO_MAX_RETAINED_JOBS=4"));

        String notices = java.nio.file.Files.readString(java.nio.file.Path.of("THIRD-PARTY-NOTICES.md"));
        assertTrue(notices.contains("io.github.raphimc:jump3r:1.0.6"));
        assertTrue(notices.contains("LGPL v2.1+"));
        assertTrue(notices.contains("FluidR3_GM.sf2"));
        assertTrue(java.nio.file.Files.exists(java.nio.file.Path.of("licenses", "LGPL-2.1.txt")));
        assertTrue(java.nio.file.Files.exists(
            java.nio.file.Path.of("src", "main", "resources", "soundfonts", "LICENSE-FLUIDR3.txt")
        ));
    }

    @Test
    void downloadAndExpiryRaceNeverReturnsNullAndHonorsAllStatusCodes() throws Exception {
        CompositionEntity saved = persistTestComposition("race", 92, 4);
        Long ownerId = saved.getUser().getId();
        Long otherUserId = ownerId + 9999L;
        Long compId = saved.getId();

        // 1. Unfinished (409), failed (500), unknown/wrong-user (404) checks without holding lock during render
        CountDownLatch slowEntered = new CountDownLatch(1);
        CountDownLatch releaseSlow = new CountDownLatch(1);
        AtomicInteger callSeq = new AtomicInteger(0);
        AudioRendererPort controlledRenderer = new AudioRendererPort() {
            @Override public AudioRendererInfo rendererInfo() { return audioRenderer.rendererInfo(); }
            @Override public AudioRenderResult render(AudioRenderRequest req, RenderProgressListener l) {
                int idx = callSeq.incrementAndGet();
                if (idx == 1) {
                    slowEntered.countDown();
                    try {
                        assertTrue(releaseSlow.await(10, TimeUnit.SECONDS));
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    return new AudioRenderResult(AudioFormatType.WAV, "done.wav", "audio/wav", new byte[4096], 2.0, 44100, 2, 10, true, "stub", 0.5);
                }
                if (idx == 2) {
                    throw new IllegalStateException("Simulated DSP failure");
                }
                return new AudioRenderResult(AudioFormatType.WAV, "ok.wav", "audio/wav", new byte[8192], 2.0, 44100, 2, 5, true, "stub", 0.5);
            }
        };

        AtomicReference<Instant> fakeNow = new AtomicReference<>(Instant.parse("2026-12-04T14:00:00Z"));
        Clock mutableClock = new Clock() {
            @Override public java.time.ZoneId getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(java.time.ZoneId zone) { return this; }
            @Override public Instant instant() { return fakeNow.get(); }
        };

        AudioRenderJobService svc = new AudioRenderJobService(
            controlledRenderer, compositionRepository, objectMapper, mutableClock,
            true, 2, 8, 5000, 32, 270.0, 11_907_000, 16, 4_000_000L, 60L, false
        );
        try {
            AudioJobStatusDto pendingJob = svc.startJob(ownerId, compId, new AudioExportRequestDto("WAV", null, null));
            assertTrue(slowEntered.await(5, TimeUnit.SECONDS));

            // Concurrent download while job is running must return 409 CONFLICT immediately (lock not held by renderer)
            ApiException conflictEx = assertThrows(ApiException.class, () -> svc.getJobDownload(ownerId, pendingJob.jobId()));
            assertEquals(HttpStatus.CONFLICT, conflictEx.getStatus());

            // Unknown job / another user must return 404 NOT_FOUND
            assertEquals(HttpStatus.NOT_FOUND,
                assertThrows(ApiException.class, () -> svc.getJobDownload(ownerId, "non-existent")).getStatus());
            assertEquals(HttpStatus.NOT_FOUND,
                assertThrows(ApiException.class, () -> svc.getJobDownload(otherUserId, pendingJob.jobId())).getStatus());

            releaseSlow.countDown();
            waitForTerminal(svc, ownerId, pendingJob.jobId());
            AudioRenderResult completed = svc.getJobDownload(ownerId, pendingJob.jobId());
            assertNotNull(completed);
            assertNotNull(completed.bytes());
            assertEquals(4096, completed.bytes().length);

            // Failed job retains 500 error behavior
            AudioJobStatusDto failedJob = svc.startJob(ownerId, compId, new AudioExportRequestDto("WAV", null, null));
            waitForTerminal(svc, ownerId, failedJob.jobId());
            ApiException failedEx = assertThrows(ApiException.class, () -> svc.getJobDownload(ownerId, failedJob.jobId()));
            assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, failedEx.getStatus());

            // 2. Race test: hammer getJobDownload concurrently with clock-advance + cleanupExpiredJobs
            ExecutorService pool = Executors.newFixedThreadPool(6);
            try {
                for (int round = 0; round < 15; round++) {
                    fakeNow.set(Instant.parse("2026-12-04T14:10:00Z"));
                    AudioJobStatusDto raceJob = svc.startJob(ownerId, compId, new AudioExportRequestDto("WAV", null, null));
                    waitForTerminal(svc, ownerId, raceJob.jobId());

                    CountDownLatch go = new CountDownLatch(1);
                    List<Future<?>> tasks = new ArrayList<>();
                    for (int t = 0; t < 4; t++) {
                        tasks.add(pool.submit(() -> {
                            go.await();
                            for (int k = 0; k < 40; k++) {
                                try {
                                    AudioRenderResult r = svc.getJobDownload(ownerId, raceJob.jobId());
                                    assertNotNull(r, "Completed download must never return null");
                                    assertNotNull(r.bytes(), "Download bytes must never be null");
                                    assertTrue(r.bytes().length > 0);
                                } catch (ApiException ex) {
                                    assertTrue(
                                        ex.getStatus() == HttpStatus.GONE || ex.getStatus() == HttpStatus.NOT_FOUND,
                                        "Unexpected status during expiry race: " + ex.getStatus()
                                    );
                                }
                            }
                            return null;
                        }));
                    }
                    tasks.add(pool.submit(() -> {
                        go.await();
                        fakeNow.set(Instant.parse("2026-12-04T14:11:05Z")); // > 60s TTL
                        svc.cleanupExpiredJobs();
                        fakeNow.set(Instant.parse("2026-12-04T14:12:15Z")); // > 120s purge
                        svc.cleanupExpiredJobs();
                        return null;
                    }));

                    go.countDown();
                    for (Future<?> f : tasks) {
                        f.get(10, TimeUnit.SECONDS);
                    }
                }
            } finally {
                pool.shutdownNow();
            }
        } finally {
            releaseSlow.countDown();
            svc.shutdown();
        }
    }

    private void waitForTerminal(AudioRenderJobService svc, Long userId, String jobId) throws InterruptedException {
        String st = "QUEUED";
        for (int i = 0; i < 60 && ("QUEUED".equals(st) || "RUNNING".equals(st)); i++) {
            Thread.sleep(25);
            st = svc.getJobStatus(userId, jobId).status();
        }
    }
}
