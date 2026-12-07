package com.cinematic.bgm.service;

import com.cinematic.bgm.director.DirectorModels.CompositionDirective;
import com.cinematic.bgm.dto.CompositionDtos.*;
import com.cinematic.bgm.engine.CinematicEngineCore;
import com.cinematic.bgm.engine.CinematicEngineCore.*;
import com.cinematic.bgm.engine.CompositionIdentityAnalyzer;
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
        return generateAndSaveInternal(userId, req, progressCallback, null, null);
    }

    private GenerateResponse generateAndSaveInternal(
            Long userId,
            GenerateRequest req,
            GenerationProgressCallback progressCallback,
            Long parentCompositionId,
            String refinementNote) {

        if (!userRepository.existsById(userId)) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "User session invalid.");
        }

        // Request-scoped configuration and engine instance (never shared across requests)
        String[] parsedNotes = parseNotes(req.notes());
        EngineConfig config = toConfig(req, parsedNotes);
        CinematicEngineCore engine = new CinematicEngineCore(config);

        Set<String> knownHashes = new HashSet<>(fingerprintRepository.findAllFingerprintHashes());
        BatchResult batch = engine.generateBatch(knownHashes);
        String batchId = UUID.randomUUID().toString();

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
            CompositionDetail detail = tryPersistSingleComposition(
                userId, engine, config, parsedNotes, req, baseTitle, idx, batch.requested,
                comp, batchId, parentCompositionId, refinementNote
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
                    userId, engine, config, parsedNotes, req, baseTitle, idx, batch.requested,
                    extra, batchId, parentCompositionId, refinementNote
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

        return new GenerateResponse(
            batch.requested, created, exhausted, warning, savedDetails,
            batchId, batch.nearDuplicatesRejected, batch.similaritySummary, batch.closeSimilarityWarnings
        );
    }

    private CompositionDetail tryPersistSingleComposition(
            Long userId,
            CinematicEngineCore engine,
            EngineConfig config,
            String[] parsedNotes,
            GenerateRequest req,
            String baseTitle,
            int indexInBatch,
            int requestedCount,
            Composition comp,
            String batchId,
            Long parentCompositionId,
            String refinementNote) {

        ArrangementData arrangement = engine.buildArrangementData(comp);
        if (req.sceneDescription() != null && !req.sceneDescription().isBlank()) {
            arrangement.sceneDescription = req.sceneDescription().trim();
        }
        if (req.directorInterpretation() != null && !req.directorInterpretation().isBlank()) {
            arrangement.directorInterpretation = req.directorInterpretation().trim();
        }
        if (req.emotionalArc() != null && !req.emotionalArc().isBlank()) {
            arrangement.emotionalArc = req.emotionalArc().trim();
        }
        if (req.dynamicsSummary() != null && !req.dynamicsSummary().isBlank()) {
            arrangement.dynamicsSummary = req.dynamicsSummary().trim();
        }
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
                    entity.setBatchId(batchId);
                    entity.setVariationLabel(arrangement.variationLabel);
                    entity.setParentCompositionId(parentCompositionId);
                    entity.setRefinementNote(refinementNote);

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
        return listUserHistory(userId, "ALL");
    }

    @Transactional(readOnly = true)
    public List<CompositionSummary> listUserHistory(Long userId, String filter) {
        String norm = filter != null ? filter.trim().toUpperCase(Locale.ROOT) : "ALL";
        List<CompositionEntity> entities = switch (norm) {
            case "FAVOURITES", "FAVORITES" -> compositionRepository.findByUserIdAndFavouriteTrueOrderByCreatedAtDesc(userId);
            case "SELECTED" -> compositionRepository.findByUserIdAndSelectedTrueOrderByCreatedAtDesc(userId);
            default -> compositionRepository.findByUserIdOrderByCreatedAtDesc(userId);
        };
        return entities.stream().map(this::toSummary).toList();
    }

    @Transactional(readOnly = true)
    public CompositionDetail getCompositionDetail(Long id, Long userId) {
        CompositionEntity entity = findOwnedComposition(id, userId);
        ArrangementData arrangement = deserializeArrangement(entity.getArrangementJson());
        return toDetail(entity, arrangement);
    }

    @Transactional
    public CompositionSummary setFavourite(Long id, Long userId, Boolean value) {
        CompositionEntity entity = findOwnedComposition(id, userId);
        boolean next = value != null ? value : !entity.isFavourite();
        entity.setFavourite(next);
        entity = compositionRepository.save(entity);
        return toSummary(entity);
    }

    @Transactional
    public CompositionSummary selectComposition(Long id, Long userId, Boolean value) {
        CompositionEntity entity = findOwnedComposition(id, userId);
        boolean next = value != null ? value : !entity.isSelected();
        if (next && entity.getBatchId() != null && !entity.getBatchId().isBlank()) {
            List<CompositionEntity> batchSiblings = compositionRepository
                .findByUserIdAndBatchIdOrderByIdAsc(userId, entity.getBatchId());
            for (CompositionEntity sibling : batchSiblings) {
                if (!sibling.getId().equals(entity.getId()) && sibling.isSelected()) {
                    sibling.setSelected(false);
                    compositionRepository.save(sibling);
                }
            }
        }
        entity.setSelected(next);
        entity = compositionRepository.save(entity);
        return toSummary(entity);
    }

    public GenerateResponse refineComposition(Long parentId, Long userId, RefineRequest req) {
        CompositionEntity parent = findOwnedComposition(parentId, userId);
        ArrangementData parentArr = deserializeArrangement(parent.getArrangementJson());

        String preset = req.preset() != null && !req.preset().isBlank()
            ? req.preset().trim().toUpperCase(Locale.ROOT)
            : "SUBTLE_VARIATION";
        int energyDelta = req.energyAdjustment() != null ? req.energyAdjustment() : 0;
        int bpmDelta = req.tempoAdjustmentBpm() != null ? req.tempoAdjustmentBpm() : 0;
        int count = req.count() != null ? req.count() : 1;

        String nextMood = parent.getMood();
        String nextArch = parentArr.archetype;
        String rhythmHint = null;
        String contourHint = null;
        String harmonicStrategy = "AUTO";
        String endingStyle = "AUTO";
        Boolean apexLift = null;

        switch (preset) {
            case "MORE_MELODIC" -> {
                rhythmHint = RhythmProfile.LYRICAL.name();
                contourHint = ContourProfile.WAVE.name();
                harmonicStrategy = HarmonicStrategy.TONAL_FOUNDATION.name();
            }
            case "MORE_DRAMATIC" -> {
                energyDelta += 14;
                harmonicStrategy = HarmonicStrategy.ANTHEMIC_LIFT.name();
                apexLift = Boolean.TRUE;
                if ("AMBIENT_DRIFT".equals(nextArch)) {
                    nextArch = ArrangementArchetype.SYMPHONIC_SWELL.name();
                }
            }
            case "CALMER_INTIMATE" -> {
                energyDelta -= 14;
                nextArch = ArrangementArchetype.INTIMATE_SOLO_BUILD.name();
                rhythmHint = RhythmProfile.SPACIOUS.name();
                contourHint = ContourProfile.DESCENDING.name();
                apexLift = Boolean.FALSE;
            }
            case "FASTER_DRIVE" -> {
                bpmDelta += 10;
                nextArch = ArrangementArchetype.DRIVING_OSTINATO.name();
                rhythmHint = RhythmProfile.DRIVING.name();
            }
            case "BRIGHTER_HOPE" -> {
                nextMood = "HOPEFUL";
                harmonicStrategy = HarmonicStrategy.ANTHEMIC_LIFT.name();
                endingStyle = EndingStyle.PLAGAL_WARM.name();
                apexLift = Boolean.TRUE;
            }
            case "DARKER_TENSE" -> {
                nextMood = "DARK";
                harmonicStrategy = HarmonicStrategy.SUSPENSE_PEDAL.name();
                endingStyle = EndingStyle.UNRESOLVED_SUSPENSE.name();
            }
            default -> {
                // SUBTLE_VARIATION keeps parent character cleanly while producing a fresh variation
                harmonicStrategy = HarmonicStrategy.TONAL_FOUNDATION.name();
            }
        }

        int refinedBpm = Math.max(30, Math.min(240, parent.getBpm() + bpmDelta));
        int refinedMotifVar = req.motifVariation() != null
            ? req.motifVariation()
            : (preset.equals("MORE_MELODIC") || preset.equals("MORE_DRAMATIC")
                ? Math.max(1, parent.getMotifVariation())
                : parent.getMotifVariation());

        List<SectionHintDto> refinedSections = null;
        if (parentArr.sections != null && !parentArr.sections.isEmpty()) {
            refinedSections = new ArrayList<>(parentArr.sections.size());
            for (SectionArcInfo sec : parentArr.sections) {
                int adjustedEnergy = Math.max(12, Math.min(100, sec.targetEnergy + energyDelta));
                refinedSections.add(new SectionHintDto(
                    sec.sectionName, sec.startBar, sec.endBar, adjustedEnergy, sec.dynamicMarking
                ));
            }
        }

        String readablePreset = switch (preset) {
            case "MORE_MELODIC" -> "More flowing melody";
            case "MORE_DRAMATIC" -> "Bigger dramatic climax";
            case "CALMER_INTIMATE" -> "Calmer & intimate";
            case "FASTER_DRIVE" -> "Stronger rhythmic drive";
            case "BRIGHTER_HOPE" -> "Brighter hopeful lift";
            case "DARKER_TENSE" -> "Darker suspense";
            default -> "Fresh variation";
        };
        String noteText = (req.refinementNote() != null && !req.refinementNote().isBlank())
            ? req.refinementNote().trim()
            : readablePreset + " (from " + parent.getStem() + ")";

        String baseTitle = (req.title() != null && !req.title().isBlank())
            ? req.title().trim()
            : parent.getTitle() + " (Refined)";

        GenerateRequest refinedReq = new GenerateRequest(
            baseTitle,
            parent.getNotesInput(),
            refinedBpm,
            nextMood,
            count,
            parent.getBars(),
            parent.isMotifEnabled(),
            parent.getMotifLength(),
            refinedMotifVar,
            req.addStrings() != null ? req.addStrings() : parent.isAddStrings(),
            req.addCello() != null ? req.addCello() : parent.isAddCello(),
            req.addPads() != null ? req.addPads() : parent.isAddPads(),
            req.addBass() != null ? req.addBass() : parent.isAddBass(),
            parentArr.sceneDescription,
            parentArr.directorInterpretation,
            parentArr.emotionalArc,
            parentArr.dynamicsSummary,
            nextArch,
            refinedSections,
            new CompositionDirective(rhythmHint, contourHint, harmonicStrategy, apexLift, endingStyle, noteText),
            parentArr.orchestrationMode
        );

        return generateAndSaveInternal(userId, refinedReq, null, parent.getId(), noteText);
    }

    @Transactional(readOnly = true)
    public ComparisonReportResponse compareCompositions(Long userId, List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            throw new IllegalArgumentException("Please select at least one composition to compare.");
        }
        if (ids.size() > 100) {
            throw new IllegalArgumentException("Cannot compare more than 100 compositions at once.");
        }
        Set<Long> uniqueIds = new LinkedHashSet<>(ids);
        List<CompositionIdentityAnalyzer.CandidateSnapshot> snapshots = new ArrayList<>(uniqueIds.size());
        for (Long compId : uniqueIds) {
            CompositionEntity entity = findOwnedComposition(compId, userId);
            ArrangementData arr = deserializeArrangement(entity.getArrangementJson());
            CompositionSummary summary = toSummary(entity, arr);
            CompositionIdentityAnalyzer.FeatureProfile profile = CompositionIdentityAnalyzer.extractProfileFromArrangement(
                arr, entity.isAddStrings(), entity.isAddCello(), entity.isAddPads(), entity.isAddBass()
            );
            snapshots.add(new CompositionIdentityAnalyzer.CandidateSnapshot(summary, arr, profile));
        }
        return CompositionIdentityAnalyzer.buildComparisonReport(snapshots);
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
            String normalized = CinematicEngineCore.normalizeNoteDisplay(tokens[i]);
            CinematicEngineCore.noteToPc(normalized);
            tokens[i] = normalized;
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
        c.archetype = req.archetype();
        c.sceneDescription = req.sceneDescription();
        if (req.orchestrationMode() != null && !req.orchestrationMode().isBlank()) {
            c.orchestrationMode = req.orchestrationMode().trim();
        }
        if (req.sectionHints() != null && !req.sectionHints().isEmpty()) {
            c.sectionHints = new ArrayList<>(req.sectionHints().size());
            for (SectionHintDto h : req.sectionHints()) {
                if (h != null) {
                    c.sectionHints.add(new SectionHint(
                        h.sectionName(), h.startBar(), h.endBar(), h.targetEnergy(), h.dynamicMarking()
                    ));
                }
            }
        }
        if (req.directive() != null) {
            var dir = req.directive();
            c.rhythmProfileHint = validateOptionalDirectiveEnum(dir.rhythmProfileHint(), RhythmProfile.class, "rhythmProfileHint");
            c.contourProfileHint = validateOptionalDirectiveEnum(dir.contourProfileHint(), ContourProfile.class, "contourProfileHint");
            c.harmonicStrategy = validateOptionalDirectiveEnum(dir.harmonicStrategy(), HarmonicStrategy.class, "harmonicStrategy");
            c.climaxApexLift = dir.climaxApexLift();
            c.endingStyle = validateOptionalDirectiveEnum(dir.endingStyle(), EndingStyle.class, "endingStyle");
        }
        return c;
    }

    private static <E extends Enum<E>> String validateOptionalDirectiveEnum(
            String raw, Class<E> enumType, String fieldName) {
        if (raw == null || raw.isBlank() || "AUTO".equalsIgnoreCase(raw.trim())) {
            return raw != null && !raw.isBlank() ? "AUTO" : null;
        }
        try {
            return Enum.valueOf(enumType, raw.trim().toUpperCase(Locale.ROOT)).name();
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException(
                "Invalid directive field '" + fieldName + "': " + raw.trim()
                    + ". Expected one of " + Arrays.toString(enumType.getEnumConstants()) + " or AUTO."
            );
        }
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
        return toSummary(e, null);
    }

    private CompositionSummary toSummary(CompositionEntity e, ArrangementData arr) {
        String label = e.getVariationLabel();
        String summaryText = null;
        if (arr != null) {
            if (label == null || label.isBlank()) {
                label = CompositionIdentityAnalyzer.deriveVariationLabel(arr, e.getMood());
            }
            summaryText = CompositionIdentityAnalyzer.deriveVariationSummary(
                arr, e.getMood(), e.isAddStrings(), e.isAddCello(), e.isAddPads(), e.isAddBass()
            );
        } else if (label == null || label.isBlank()) {
            String moodLower = e.getMood() != null ? e.getMood().toLowerCase(Locale.ROOT) : "cinematic";
            label = Character.toUpperCase(moodLower.charAt(0)) + moodLower.substring(1) + " Sketch";
        }
        return new CompositionSummary(
            e.getId(), e.getTitle(), e.getStem(), e.getNotesInput(),
            e.getBpm(), e.getMood(), e.getBars(),
            e.isMotifEnabled(), e.getMotifLength(), e.getMotifVariation(),
            e.isAddStrings(), e.isAddCello(), e.isAddPads(), e.isAddBass(),
            e.getTotalNotes(), e.getDurationSeconds(), e.getCreatedAt(),
            e.isFavourite(), e.isSelected(), e.getBatchId(), label, summaryText,
            e.getParentCompositionId(), e.getRefinementNote()
        );
    }

    private CompositionDetail toDetail(CompositionEntity e, ArrangementData arrangement) {
        String label = e.getVariationLabel();
        if ((label == null || label.isBlank()) && arrangement != null) {
            label = CompositionIdentityAnalyzer.deriveVariationLabel(arrangement, e.getMood());
            arrangement.variationLabel = label;
        }
        String varSummary = arrangement != null
            ? CompositionIdentityAnalyzer.deriveVariationSummary(
                arrangement, e.getMood(), e.isAddStrings(), e.isAddCello(), e.isAddPads(), e.isAddBass())
            : null;
        if (arrangement != null && (arrangement.variationSummary == null || arrangement.variationSummary.isBlank())) {
            arrangement.variationSummary = varSummary;
        }
        return new CompositionDetail(
            e.getId(), e.getTitle(), e.getStem(), e.getFingerprint(), e.getNotesInput(),
            e.getBpm(), e.getMood(), e.getBars(),
            e.isMotifEnabled(), e.getMotifLength(), e.getMotifVariation(),
            e.isAddStrings(), e.isAddCello(), e.isAddPads(), e.isAddBass(),
            e.getTotalNotes(), e.getDurationSeconds(), e.getCreatedAt(),
            "/api/compositions/" + e.getId() + "/midi",
            "/api/compositions/" + e.getId() + "/musicxml",
            arrangement != null ? arrangement.orchestrationSummary : "",
            arrangement,
            e.isFavourite(), e.isSelected(), e.getBatchId(), label, varSummary,
            e.getParentCompositionId(), e.getRefinementNote()
        );
    }

    public record ExportPayload(String filename, byte[] bytes) {}
    public record ExportTextPayload(String filename, String content) {}
}
