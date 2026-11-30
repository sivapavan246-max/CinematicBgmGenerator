package com.cinematic.bgm.service;

import com.cinematic.bgm.dto.CompositionDtos.*;
import com.cinematic.bgm.engine.CinematicEngineCore;
import com.cinematic.bgm.engine.CinematicEngineCore.*;
import com.cinematic.bgm.entity.CompositionEntity;
import com.cinematic.bgm.entity.UsedFingerprintEntity;
import com.cinematic.bgm.entity.UserEntity;
import com.cinematic.bgm.exception.ApiException;
import com.cinematic.bgm.repository.CompositionRepository;
import com.cinematic.bgm.repository.UsedFingerprintRepository;
import com.cinematic.bgm.repository.UserRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.*;
import java.util.concurrent.atomic.AtomicLong;

@Service
public class CompositionService {

    @FunctionalInterface
    public interface GenerationProgressCallback {
        void onCompositionSaved(int current, int requested, CompositionDetail detail);
    }

    private final CompositionRepository compositionRepository;
    private final UsedFingerprintRepository fingerprintRepository;
    private final UserRepository userRepository;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transactionTemplate;

    private final Object stemInitLock = new Object();
    private final Object fingerprintClaimLock = new Object();
    private final AtomicLong stemSequence = new AtomicLong(-1);

    public CompositionService(
            CompositionRepository compositionRepository,
            UsedFingerprintRepository fingerprintRepository,
            UserRepository userRepository,
            ObjectMapper objectMapper,
            PlatformTransactionManager transactionManager) {
        this.compositionRepository = compositionRepository;
        this.fingerprintRepository = fingerprintRepository;
        this.userRepository = userRepository;
        this.objectMapper = objectMapper;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    public GenerateResponse generateAndSave(Long userId, GenerateRequest req) {
        return generateAndSave(userId, req, null);
    }

    public GenerateResponse generateAndSave(
            Long userId,
            GenerateRequest req,
            GenerationProgressCallback progressCallback) {

        if (!userRepository.existsById(userId)) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "User session invalid.");
        }

        // Request-scoped configuration and engine instance (never shared across requests)
        String[] parsedNotes = parseNotes(req.notes());
        EngineConfig config = toConfig(req, parsedNotes);
        CinematicEngineCore engine = new CinematicEngineCore(config);

        Set<String> knownHashes = new HashSet<>(fingerprintRepository.findAllFingerprintHashes());
        BatchResult batch = engine.generateBatch(knownHashes);

        String baseTitle = (req.title() != null && !req.title().isBlank())
            ? req.title().trim()
            : null;

        List<CompositionDetail> savedDetails = new ArrayList<>(batch.compositions.size());
        Set<String> batchLeadSignatures = new HashSet<>();
        for (Composition comp : batch.compositions) {
            batchLeadSignatures.add(engine.leadSignature(comp));
        }

        int idx = 0;
        for (Composition comp : batch.compositions) {
            idx++;
            Composition candidate = comp;
            CompositionDetail detail = tryPersistSingleComposition(
                userId, engine, config, parsedNotes, baseTitle, idx, batch.requested, candidate
            );

            // Handle rare concurrent collision with another user's simultaneous batch
            int replacementAttempt = 0;
            while (detail == null && replacementAttempt < 40) {
                replacementAttempt++;
                Composition extra = engine.compose();
                extra.fingerprint = engine.fingerprint(extra);
                String extraLead = engine.leadSignature(extra);
                if (!batchLeadSignatures.add(extraLead)) {
                    continue;
                }
                detail = tryPersistSingleComposition(
                    userId, engine, config, parsedNotes, baseTitle, idx, batch.requested, extra
                );
            }

            if (detail != null) {
                savedDetails.add(detail);
                if (progressCallback != null) {
                    progressCallback.onCompositionSaved(savedDetails.size(), batch.requested, detail);
                }
            }
        }

        int created = savedDetails.size();
        boolean exhausted = created < batch.requested;
        String warning = exhausted
            ? "Could not find enough unseen sequences (" + created + "/" + batch.requested
                + " created). Try more diverse notes, bars, or settings."
            : null;

        return new GenerateResponse(batch.requested, created, exhausted, warning, savedDetails);
    }

    private CompositionDetail tryPersistSingleComposition(
            Long userId,
            CinematicEngineCore engine,
            EngineConfig config,
            String[] parsedNotes,
            String baseTitle,
            int indexInBatch,
            int requestedCount,
            Composition comp) {

        ArrangementData arrangement = engine.buildArrangementData(comp);
        String arrangementJson = serializeArrangement(arrangement);
        String fpHash = CinematicEngineCore.sha256Hex(comp.fingerprint);

        synchronized (fingerprintClaimLock) {
            try {
                return transactionTemplate.execute(status -> {
                    if (fingerprintRepository.existsByFingerprintHash(fpHash)) {
                        return null;
                    }

                    long seqNum = nextStemNumber();
                    String stem = String.format(Locale.ROOT, "Cinematic_%05d", seqNum);
                    String title = baseTitle != null
                        ? (requestedCount > 1 ? baseTitle + " #" + indexInBatch : baseTitle)
                        : stem + " (" + config.mood + " " + config.bpm + " BPM)";

                    UsedFingerprintEntity fpEntity = new UsedFingerprintEntity();
                    fpEntity.setFingerprintHash(fpHash);
                    fpEntity.setFingerprint(comp.fingerprint);
                    fingerprintRepository.save(fpEntity);

                    UserEntity userRef = userRepository.getReferenceById(userId);

                    CompositionEntity entity = new CompositionEntity();
                    entity.setUser(userRef);
                    entity.setTitle(title.length() > 120 ? title.substring(0, 120) : title);
                    entity.setStem(stem);
                    entity.setFingerprintHash(fpHash);
                    entity.setFingerprint(comp.fingerprint);
                    entity.setNotesInput(String.join(" ", parsedNotes));
                    entity.setBpm(config.bpm);
                    entity.setMood(config.mood);
                    entity.setBars(config.bars);
                    entity.setMotifEnabled(config.motifEnabled);
                    entity.setMotifLength(config.motifLength);
                    entity.setMotifVariation(config.motifVariation);
                    entity.setAddStrings(config.addStrings);
                    entity.setAddCello(config.addCello);
                    entity.setAddPads(config.addPads);
                    entity.setAddBass(config.addBass);
                    entity.setTotalNotes(arrangement.totalNotes);
                    entity.setDurationSeconds(arrangement.durationSeconds);
                    entity.setArrangementJson(arrangementJson);

                    entity = compositionRepository.save(entity);
                    return toDetail(entity, arrangement);
                });
            } catch (DataIntegrityViolationException ex) {
                return null;
            }
        }
    }

    private long nextStemNumber() {
        if (stemSequence.get() < 0) {
            synchronized (stemInitLock) {
                if (stemSequence.get() < 0) {
                    long base = Math.max(fingerprintRepository.count(), compositionRepository.count());
                    stemSequence.set(base);
                }
            }
        }
        return stemSequence.incrementAndGet();
    }

    @Transactional(readOnly = true)
    public List<CompositionSummary> listUserHistory(Long userId) {
        return compositionRepository.findByUserIdOrderByCreatedAtDesc(userId)
            .stream()
            .map(this::toSummary)
            .toList();
    }

    @Transactional(readOnly = true)
    public CompositionDetail getCompositionDetail(Long id, Long userId) {
        CompositionEntity entity = findOwnedComposition(id, userId);
        ArrangementData arrangement = deserializeArrangement(entity.getArrangementJson());
        return toDetail(entity, arrangement);
    }

    @Transactional(readOnly = true)
    public ExportPayload exportMidi(Long id, Long userId) {
        CompositionEntity entity = findOwnedComposition(id, userId);
        CinematicEngineCore engine = new CinematicEngineCore(toConfig(entity));
        ArrangementData arrangement = deserializeArrangement(entity.getArrangementJson());
        try {
            byte[] bytes = (arrangement.notes != null && !arrangement.notes.isEmpty())
                ? engine.writeMidiFromArrangement(arrangement)
                : engine.writeMidiToBytes(reconstructComposition(entity, arrangement));
            return new ExportPayload(entity.getStem() + ".mid", bytes);
        } catch (Exception e) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "Failed to build MIDI file: " + e.getMessage());
        }
    }

    @Transactional(readOnly = true)
    public ExportTextPayload exportMusicXml(Long id, Long userId) {
        CompositionEntity entity = findOwnedComposition(id, userId);
        CinematicEngineCore engine = new CinematicEngineCore(toConfig(entity));
        ArrangementData arrangement = deserializeArrangement(entity.getArrangementJson());
        Composition comp = reconstructComposition(entity, arrangement);
        String xml = engine.writeMusicXmlToString(comp, entity.getStem());
        return new ExportTextPayload(entity.getStem() + ".musicxml", xml);
    }

    @Transactional
    public void deleteComposition(Long id, Long userId) {
        CompositionEntity entity = findOwnedComposition(id, userId);
        compositionRepository.delete(entity);
    }

    private CompositionEntity findOwnedComposition(Long id, Long userId) {
        return compositionRepository.findByIdAndUserId(id, userId)
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Composition not found."));
    }

    private String[] parseNotes(String rawNotes) {
        if (rawNotes == null || rawNotes.isBlank()) {
            throw new IllegalArgumentException("You must enter exactly 12 note names.");
        }
        String[] tokens = rawNotes.trim().split("[\\s,]+");
        if (tokens.length != 12) {
            throw new IllegalArgumentException("You must enter exactly 12 note names (received " + tokens.length + ").");
        }
        for (int i = 0; i < tokens.length; i++) {
            tokens[i] = tokens[i].trim().toUpperCase(Locale.ROOT);
        }
        return tokens;
    }

    private EngineConfig toConfig(GenerateRequest req, String[] notes) {
        EngineConfig c = new EngineConfig();
        c.notes = notes;
        c.bpm = req.bpm();
        c.mood = req.mood();
        c.melodiesToGenerate = req.count();
        c.bars = req.bars();
        c.motifEnabled = req.motifEnabled();
        c.motifLength = req.motifLength();
        c.motifVariation = req.motifVariation();
        c.addStrings = req.addStrings();
        c.addCello = req.addCello();
        c.addPads = req.addPads();
        c.addBass = req.addBass();
        return c;
    }

    private EngineConfig toConfig(CompositionEntity entity) {
        EngineConfig c = new EngineConfig();
        c.notes = entity.getNotesInput().trim().split("\\s+");
        c.bpm = entity.getBpm();
        c.mood = entity.getMood();
        c.melodiesToGenerate = 1;
        c.bars = entity.getBars();
        c.motifEnabled = entity.isMotifEnabled();
        c.motifLength = entity.getMotifLength();
        c.motifVariation = entity.getMotifVariation();
        c.addStrings = entity.isAddStrings();
        c.addCello = entity.isAddCello();
        c.addPads = entity.isAddPads();
        c.addBass = entity.isAddBass();
        return c;
    }

    private Composition reconstructComposition(CompositionEntity entity, ArrangementData arrangement) {
        Composition c = new Composition();
        c.bars = arrangement.bars != null ? arrangement.bars : List.of();
        c.motif = arrangement.motifPitches != null ? arrangement.motifPitches : List.of();
        c.fingerprint = entity.getFingerprint();
        c.orchestrationSummary = arrangement.orchestrationSummary != null ? arrangement.orchestrationSummary : "";
        return c;
    }

    private String serializeArrangement(ArrangementData data) {
        try {
            return objectMapper.writeValueAsString(data);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to serialize arrangement data", e);
        }
    }

    private ArrangementData deserializeArrangement(String json) {
        try {
            return objectMapper.readValue(json, ArrangementData.class);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to parse saved arrangement data", e);
        }
    }

    private CompositionSummary toSummary(CompositionEntity e) {
        return new CompositionSummary(
            e.getId(), e.getTitle(), e.getStem(), e.getNotesInput(),
            e.getBpm(), e.getMood(), e.getBars(),
            e.isMotifEnabled(), e.getMotifLength(), e.getMotifVariation(),
            e.isAddStrings(), e.isAddCello(), e.isAddPads(), e.isAddBass(),
            e.getTotalNotes(), e.getDurationSeconds(), e.getCreatedAt()
        );
    }

    private CompositionDetail toDetail(CompositionEntity e, ArrangementData arrangement) {
        return new CompositionDetail(
            e.getId(), e.getTitle(), e.getStem(), e.getFingerprint(), e.getNotesInput(),
            e.getBpm(), e.getMood(), e.getBars(),
            e.isMotifEnabled(), e.getMotifLength(), e.getMotifVariation(),
            e.isAddStrings(), e.isAddCello(), e.isAddPads(), e.isAddBass(),
            e.getTotalNotes(), e.getDurationSeconds(), e.getCreatedAt(),
            "/api/compositions/" + e.getId() + "/midi",
            "/api/compositions/" + e.getId() + "/musicxml",
            arrangement.orchestrationSummary,
            arrangement
        );
    }

    public record ExportPayload(String filename, byte[] bytes) {}
    public record ExportTextPayload(String filename, String content) {}
}
