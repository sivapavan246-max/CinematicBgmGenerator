package com.cinematic.bgm.service;

import com.cinematic.bgm.audio.AudioModels.*;
import com.cinematic.bgm.audio.AudioRendererPort;
import com.cinematic.bgm.audio.SoundFontAudioRenderer;
import com.cinematic.bgm.engine.CinematicEngineCore.ArrangementData;
import com.cinematic.bgm.entity.CompositionEntity;
import com.cinematic.bgm.exception.ApiException;
import com.cinematic.bgm.repository.CompositionRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Coordinates on-demand audio rendering with bounded concurrency, a bounded job queue,
 * strict duration/sample-count guards, total-bytes result retention bounds, and TTL expiry.
 * Conservative defaults target 512 MB cloud containers while remaining configurable for local workstations.
 */
@Service
public class AudioRenderJobService {

    private final AudioRendererPort audioRenderer;
    private final CompositionRepository compositionRepository;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    private final boolean audioEnabled;
    private final int workers;
    private final int queueCapacity;
    private final int maxInFlight;
    private final long syncWaitTimeoutMs;
    private final int maxRenderBars;
    private final double maxRenderDurationSeconds;
    private final int maxRenderSamples;
    private final int maxRetainedJobs;
    private final long maxRetainedBytes;
    private final long jobTtlSeconds;

    private final Semaphore activeRenderPermits;
    private final AtomicInteger inFlightCount = new AtomicInteger(0);
    private final ThreadPoolExecutor executor;
    private final ScheduledExecutorService cleanupScheduler;

    private final Object jobsLock = new Object();
    private final Map<String, JobRecord> jobs = new LinkedHashMap<>();
    private long retainedBytes = 0L;

    @Autowired
    public AudioRenderJobService(
            AudioRendererPort audioRenderer,
            CompositionRepository compositionRepository,
            ObjectMapper objectMapper,
            @Value("${app.audio.enabled:true}") boolean audioEnabled,
            @Value("${app.audio.workers:1}") int workers,
            @Value("${app.audio.queue-capacity:4}") int queueCapacity,
            @Value("${app.audio.sync-wait-timeout-ms:30000}") long syncWaitTimeoutMs,
            @Value("${app.audio.max-render-bars:32}") int maxRenderBars,
            @Value("${app.audio.max-render-duration-seconds:270}") double maxRenderDurationSeconds,
            @Value("${app.audio.max-render-samples:11907000}") int maxRenderSamples,
            @Value("${app.audio.max-retained-jobs:8}") int maxRetainedJobs,
            @Value("${app.audio.max-retained-bytes:52428800}") long maxRetainedBytes,
            @Value("${app.audio.job-ttl-seconds:300}") long jobTtlSeconds) {
        this(
            audioRenderer, compositionRepository, objectMapper, Clock.systemUTC(),
            audioEnabled, workers, queueCapacity, syncWaitTimeoutMs,
            maxRenderBars, maxRenderDurationSeconds, maxRenderSamples,
            maxRetainedJobs, maxRetainedBytes, jobTtlSeconds, true
        );
    }

    public AudioRenderJobService(
            AudioRendererPort audioRenderer,
            CompositionRepository compositionRepository,
            ObjectMapper objectMapper,
            Clock clock,
            boolean audioEnabled,
            int workers,
            int queueCapacity,
            long syncWaitTimeoutMs,
            int maxRenderBars,
            double maxRenderDurationSeconds,
            int maxRenderSamples,
            int maxRetainedJobs,
            long maxRetainedBytes,
            long jobTtlSeconds,
            boolean startBackgroundCleaner) {
        this.audioRenderer = audioRenderer;
        this.compositionRepository = compositionRepository;
        this.objectMapper = objectMapper;
        this.clock = clock != null ? clock : Clock.systemUTC();
        this.audioEnabled = audioEnabled;
        this.workers = Math.max(1, Math.min(8, workers));
        this.queueCapacity = Math.max(1, Math.min(64, queueCapacity));
        this.maxInFlight = this.workers + this.queueCapacity;
        this.syncWaitTimeoutMs = Math.max(50L, syncWaitTimeoutMs);
        this.maxRenderBars = Math.max(4, maxRenderBars);
        this.maxRenderDurationSeconds = Math.max(5.0, maxRenderDurationSeconds);
        this.maxRenderSamples = Math.max(SoundFontAudioRenderer.SAMPLE_RATE * 5, maxRenderSamples);
        this.maxRetainedJobs = Math.max(1, maxRetainedJobs);
        this.maxRetainedBytes = Math.max(64 * 1024L, maxRetainedBytes);
        this.jobTtlSeconds = Math.max(1L, jobTtlSeconds);

        this.activeRenderPermits = new Semaphore(this.workers, true);
        this.executor = new ThreadPoolExecutor(
            this.workers,
            this.workers,
            30L,
            TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(this.queueCapacity),
            r -> {
                Thread t = new Thread(r, "audio-render-worker");
                t.setDaemon(true);
                return t;
            },
            new ThreadPoolExecutor.AbortPolicy()
        );

        if (startBackgroundCleaner) {
            this.cleanupScheduler = Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "audio-job-cleaner");
                t.setDaemon(true);
                return t;
            });
            long sweepPeriod = Math.max(5L, Math.min(30L, this.jobTtlSeconds));
            this.cleanupScheduler.scheduleWithFixedDelay(this::cleanupExpiredJobs, sweepPeriod, sweepPeriod, TimeUnit.SECONDS);
        } else {
            this.cleanupScheduler = null;
        }
    }

    public AudioRendererInfo getStatus() {
        return audioRenderer.rendererInfo();
    }

    public AudioResourceLimitsDto getLimitsSnapshot() {
        cleanupExpiredJobs();
        int active = Math.max(0, workers - activeRenderPermits.availablePermits());
        int totalInFlight = inFlightCount.get();
        int queued = Math.max(0, totalInFlight - active);
        synchronized (jobsLock) {
            int retainedCount = 0;
            for (JobRecord r : jobs.values()) {
                if (r.payloadBytes > 0) retainedCount++;
            }
            return new AudioResourceLimitsDto(
                workers,
                queueCapacity,
                active,
                queued,
                retainedCount,
                retainedBytes,
                maxRetainedBytes,
                maxRetainedJobs,
                jobTtlSeconds,
                maxRenderBars,
                maxRenderDurationSeconds,
                maxRenderSamples
            );
        }
    }

    @Transactional(readOnly = true)
    public AudioJobStatusDto startJob(Long userId, Long compositionId, AudioExportRequestDto exportReq) {
        cleanupExpiredJobs();
        AudioRenderRequest renderReq = buildValidatedRenderRequest(userId, compositionId, exportReq);

        reserveInFlightSlotOrThrow();

        String jobId = UUID.randomUUID().toString();
        JobRecord rec = new JobRecord(jobId, userId, compositionId, renderReq.format().name(), clock.instant());
        synchronized (jobsLock) {
            jobs.put(rec.jobId, rec);
        }

        try {
            executor.execute(() -> runAsyncJob(rec, renderReq));
        } catch (RejectedExecutionException rejected) {
            inFlightCount.decrementAndGet();
            synchronized (jobsLock) {
                jobs.remove(rec.jobId);
            }
            throw new ApiException(
                HttpStatus.TOO_MANY_REQUESTS,
                "Audio render queue is full (" + maxInFlight + " concurrent/queued renders max). Please retry shortly."
            );
        }

        return rec.toStatusDto();
    }

    private void runAsyncJob(JobRecord rec, AudioRenderRequest renderReq) {
        boolean permitAcquired = false;
        try {
            activeRenderPermits.acquire();
            permitAcquired = true;
            rec.markRunning("Queued for synthesis", 2, clock.instant());
            AudioRenderResult result = audioRenderer.render(renderReq, (stage, pct) -> rec.markRunning(stage, pct, clock.instant()));
            completeJobWithMemoryBudget(rec, result);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            synchronized (jobsLock) {
                rec.markFailed("Audio render interrupted", clock.instant());
            }
        } catch (Throwable ex) {
            synchronized (jobsLock) {
                rec.markFailed(ex.getMessage() != null ? ex.getMessage() : "Audio rendering failed", clock.instant());
            }
        } finally {
            if (permitAcquired) {
                activeRenderPermits.release();
            }
            inFlightCount.decrementAndGet();
        }
    }

    @Transactional(readOnly = true)
    public AudioRenderResult renderSynchronously(Long userId, Long compositionId, AudioExportRequestDto exportReq) {
        cleanupExpiredJobs();
        AudioRenderRequest renderReq = buildValidatedRenderRequest(userId, compositionId, exportReq);

        reserveInFlightSlotOrThrow();
        boolean permitAcquired = false;
        try {
            permitAcquired = activeRenderPermits.tryAcquire(syncWaitTimeoutMs, TimeUnit.MILLISECONDS);
            if (!permitAcquired) {
                throw new ApiException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Audio renderer is busy and wait timeout elapsed. Please retry shortly."
                );
            }
            return audioRenderer.render(renderReq);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "Audio render request was interrupted.");
        } finally {
            if (permitAcquired) {
                activeRenderPermits.release();
            }
            inFlightCount.decrementAndGet();
        }
    }

    public AudioJobStatusDto getJobStatus(Long userId, String jobId) {
        synchronized (jobsLock) {
            cleanupExpiredJobsLocked();
            JobRecord rec = findOwnedJobLocked(userId, jobId);
            return rec.toStatusDto();
        }
    }

    public AudioRenderResult getJobDownload(Long userId, String jobId) {
        synchronized (jobsLock) {
            cleanupExpiredJobsLocked();
            JobRecord rec = findOwnedJobLocked(userId, jobId);
            if ("FAILED".equals(rec.status)) {
                throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "Audio rendering failed: " + rec.error);
            }
            if ("EXPIRED".equals(rec.status) || "EVICTED".equals(rec.status)) {
                throw new ApiException(
                    HttpStatus.GONE,
                    "Rendered audio has expired or been evicted to stay within server memory limits. Please render again."
                );
            }
            if (!"COMPLETED".equals(rec.status) || rec.result == null) {
                throw new ApiException(HttpStatus.CONFLICT, "Audio render job is not completed yet (" + rec.status + ").");
            }
            AudioRenderResult snapshot = rec.result;
            rec.lastAccessedAt = clock.instant();
            return snapshot;
        }
    }

    /**
     * Removes expired jobs and evicts stale completed byte payloads according to TTL and maxRetainedBytes.
     */
    public void cleanupExpiredJobs() {
        synchronized (jobsLock) {
            cleanupExpiredJobsLocked();
        }
    }

    private void cleanupExpiredJobsLocked() {
        Instant now = clock.instant();
        Iterator<Map.Entry<String, JobRecord>> it = jobs.entrySet().iterator();
        while (it.hasNext()) {
            JobRecord rec = it.next().getValue();
            boolean terminal = "COMPLETED".equals(rec.status) || "FAILED".equals(rec.status)
                || "EXPIRED".equals(rec.status) || "EVICTED".equals(rec.status);
            if (!terminal) {
                continue;
            }
            Instant refTime = rec.completedAt != null ? rec.completedAt : rec.createdAt;
            long ageSec = now.getEpochSecond() - refTime.getEpochSecond();
            if (ageSec >= jobTtlSeconds * 2) {
                clearPayloadLocked(rec);
                it.remove();
            } else if (ageSec >= jobTtlSeconds && rec.result != null) {
                clearPayloadLocked(rec);
                rec.status = "EXPIRED";
                rec.stage = "Expired";
            }
        }
        enforceRetentionBudgetLocked(null);
    }

    private void completeJobWithMemoryBudget(JobRecord rec, AudioRenderResult result) {
        long resultSize = (result != null && result.bytes() != null) ? result.bytes().length : 0L;
        synchronized (jobsLock) {
            if (resultSize > maxRetainedBytes) {
                // Keep result reference cleared so heap stays strictly within maxRetainedBytes
                rec.markCompleted(null, result, clock.instant());
                rec.status = "EVICTED";
                rec.stage = "Evicted (exceeded retained memory budget)";
                enforceRetentionBudgetLocked(null);
                return;
            }
            rec.markCompleted(result, result, clock.instant());
            retainedBytes += resultSize;
            enforceRetentionBudgetLocked(rec.jobId);
        }
    }

    private void enforceRetentionBudgetLocked(String protectJobId) {
        int retainedCompleted = 0;
        for (JobRecord r : jobs.values()) {
            if (r.result != null) retainedCompleted++;
        }
        if (retainedBytes <= maxRetainedBytes && retainedCompleted <= maxRetainedJobs) {
            return;
        }
        for (JobRecord candidate : jobs.values()) {
            if (retainedBytes <= maxRetainedBytes && retainedCompleted <= maxRetainedJobs) {
                break;
            }
            if (candidate.result != null && !Objects.equals(candidate.jobId, protectJobId)) {
                clearPayloadLocked(candidate);
                candidate.status = "EVICTED";
                candidate.stage = "Evicted for newer audio job";
                retainedCompleted--;
            }
        }
    }

    private void clearPayloadLocked(JobRecord rec) {
        if (rec.payloadBytes > 0) {
            retainedBytes = Math.max(0L, retainedBytes - rec.payloadBytes);
            rec.payloadBytes = 0L;
        }
        rec.result = null;
    }

    private void reserveInFlightSlotOrThrow() {
        while (true) {
            int cur = inFlightCount.get();
            if (cur >= maxInFlight) {
                throw new ApiException(
                    HttpStatus.TOO_MANY_REQUESTS,
                    "Audio render capacity is busy (" + workers + " workers, " + queueCapacity + " queued max). Please retry shortly."
                );
            }
            if (inFlightCount.compareAndSet(cur, cur + 1)) {
                return;
            }
        }
    }

    private AudioRenderRequest buildValidatedRenderRequest(Long userId, Long compositionId, AudioExportRequestDto exportReq) {
        if (!audioEnabled || !audioRenderer.rendererInfo().enabled()) {
            throw new ApiException(
                HttpStatus.SERVICE_UNAVAILABLE,
                "Audio rendering is disabled on this server instance."
            );
        }

        CompositionEntity entity = compositionRepository.findByIdAndUserId(compositionId, userId)
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Composition not found."));

        if (entity.getBars() > maxRenderBars) {
            throw new ApiException(
                HttpStatus.BAD_REQUEST,
                "Composition length (" + entity.getBars() + " bars) exceeds server render limit (" + maxRenderBars + " bars)."
            );
        }

        ArrangementData arr = deserializeArrangement(entity.getArrangementJson());
        AudioFormatType format = AudioFormatType.fromString(exportReq != null ? exportReq.format() : "WAV");
        Map<String, TrackMixSetting> mixer = exportReq != null ? exportReq.mixer() : null;
        AudioEffectsSettings effects = exportReq != null ? exportReq.effects() : null;

        // Pre-check estimated duration & sample count BEFORE queueing or allocating synthesis buffers
        double estimatedDuration = SoundFontAudioRenderer.estimateTotalDurationSeconds(arr, effects);
        long estimatedSamples = (long) Math.ceil(estimatedDuration * SoundFontAudioRenderer.SAMPLE_RATE);
        if (estimatedDuration > maxRenderDurationSeconds || estimatedSamples > maxRenderSamples) {
            throw new ApiException(
                HttpStatus.BAD_REQUEST,
                String.format(
                    "Estimated audio duration (%.1fs, %d frames) exceeds server safety limit (%.1fs / %d frames).",
                    estimatedDuration, estimatedSamples, maxRenderDurationSeconds, maxRenderSamples
                )
            );
        }

        return new AudioRenderRequest(
            entity.getId(),
            entity.getStem(),
            arr,
            entity.getBpm(),
            mixer,
            effects,
            format
        );
    }

    private ArrangementData deserializeArrangement(String json) {
        try {
            return objectMapper.readValue(json, ArrangementData.class);
        } catch (Exception e) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "Failed to parse composition arrangement.");
        }
    }

    private JobRecord findOwnedJobLocked(Long userId, String jobId) {
        JobRecord rec = jobs.get(jobId);
        if (rec == null || !Objects.equals(rec.userId, userId)) {
            throw new ApiException(HttpStatus.NOT_FOUND, "Audio render job not found.");
        }
        return rec;
    }

    @PreDestroy
    public void shutdown() {
        if (cleanupScheduler != null) {
            cleanupScheduler.shutdownNow();
        }
        executor.shutdownNow();
        synchronized (jobsLock) {
            for (JobRecord r : jobs.values()) {
                r.result = null;
                r.payloadBytes = 0L;
            }
            retainedBytes = 0L;
            jobs.clear();
        }
    }

    private static final class JobRecord {
        final String jobId;
        final Long userId;
        final Long compositionId;
        final String format;
        final Instant createdAt;

        volatile Instant completedAt = null;
        volatile Instant lastAccessedAt = null;
        volatile String status = "QUEUED";
        volatile String stage = "Queued";
        volatile int percent = 0;
        volatile String error = null;

        volatile AudioRenderResult result = null;
        volatile long payloadBytes = 0L;
        volatile String metaFilename = null;
        volatile Long metaSizeBytes = null;
        volatile Long metaRenderTimeMs = null;
        volatile Double metaDurationSeconds = null;
        volatile Boolean metaUsedSoundFont = null;

        JobRecord(String jobId, Long userId, Long compositionId, String format, Instant createdAt) {
            this.jobId = jobId;
            this.userId = userId;
            this.compositionId = compositionId;
            this.format = format;
            this.createdAt = createdAt;
        }

        void markRunning(String stage, int percent, Instant now) {
            this.status = "RUNNING";
            this.stage = stage;
            this.percent = percent;
            this.lastAccessedAt = now;
        }

        void markCompleted(AudioRenderResult retainedRes, AudioRenderResult metadataSource, Instant now) {
            this.result = retainedRes;
            this.payloadBytes = (retainedRes != null && retainedRes.bytes() != null) ? retainedRes.bytes().length : 0L;
            this.completedAt = now;
            this.lastAccessedAt = now;
            this.status = "COMPLETED";
            this.stage = "Ready for download";
            this.percent = 100;
            if (metadataSource != null) {
                this.metaFilename = metadataSource.filename();
                this.metaSizeBytes = metadataSource.bytes() != null ? (long) metadataSource.bytes().length : null;
                this.metaRenderTimeMs = metadataSource.renderTimeMs();
                this.metaDurationSeconds = metadataSource.durationSeconds();
                this.metaUsedSoundFont = metadataSource.usedSoundFont();
            }
        }

        void markFailed(String errMsg, Instant now) {
            this.error = errMsg;
            this.completedAt = now;
            this.status = "FAILED";
            this.stage = "Failed";
        }

        AudioJobStatusDto toStatusDto() {
            return new AudioJobStatusDto(
                jobId,
                compositionId,
                format,
                status,
                stage,
                percent,
                error,
                metaFilename,
                metaSizeBytes,
                metaRenderTimeMs,
                metaDurationSeconds,
                metaUsedSoundFont
            );
        }
    }
}
