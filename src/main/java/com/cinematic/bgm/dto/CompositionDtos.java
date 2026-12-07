package com.cinematic.bgm.dto;

import com.cinematic.bgm.director.DirectorModels.CompositionDirective;
import com.cinematic.bgm.engine.CinematicEngineCore.ArrangementData;
import jakarta.validation.constraints.*;

import java.time.Instant;
import java.util.List;

public class CompositionDtos {

    public record SectionHintDto(
        String sectionName,
        int startBar,
        int endBar,
        int targetEnergy,
        String dynamicMarking
    ) {}

    public record GenerateRequest(
        @Size(max = 120, message = "Title must be under 120 characters")
        String title,

        @NotBlank(message = "12 note names are required")
        String notes,

        @NotNull(message = "BPM is required")
        @Min(value = 30, message = "BPM must be between 30 and 240")
        @Max(value = 240, message = "BPM must be between 30 and 240")
        Integer bpm,

        @NotBlank(message = "Mood is required")
        String mood,

        @NotNull(message = "Composition count is required")
        @Min(value = 1, message = "Count must be between 1 and 100")
        @Max(value = 100, message = "Count cannot exceed 100 per batch")
        Integer count,

        @NotNull(message = "Bars count is required")
        @Min(value = 4, message = "Bars must be between 4 and 32")
        @Max(value = 32, message = "Bars must be between 4 and 32")
        Integer bars,

        boolean motifEnabled,

        @NotNull(message = "Motif length is required")
        @Min(value = 1, message = "Motif length must be between 1 and 8")
        @Max(value = 8, message = "Motif length must be between 1 and 8")
        Integer motifLength,

        @NotNull(message = "Motif variation is required")
        @Min(value = 0, message = "Motif variation must be 0, 1, or 2")
        @Max(value = 2, message = "Motif variation must be 0, 1, or 2")
        Integer motifVariation,

        boolean addStrings,
        boolean addCello,
        boolean addPads,
        boolean addBass,

        @Size(max = 1000, message = "Scene description must be under 1000 characters")
        String sceneDescription,

        @Size(max = 120, message = "Director interpretation must be under 120 characters")
        String directorInterpretation,

        @Size(max = 240, message = "Emotional arc must be under 240 characters")
        String emotionalArc,

        @Size(max = 120, message = "Dynamics summary must be under 120 characters")
        String dynamicsSummary,

        @Size(max = 60, message = "Archetype must be under 60 characters")
        String archetype,

        List<SectionHintDto> sectionHints,

        CompositionDirective directive,

        @Size(max = 40, message = "Orchestration mode must be under 40 characters")
        String orchestrationMode
    ) {
        public GenerateRequest(
                String title, String notes, Integer bpm, String mood, Integer count, Integer bars,
                boolean motifEnabled, Integer motifLength, Integer motifVariation,
                boolean addStrings, boolean addCello, boolean addPads, boolean addBass) {
            this(title, notes, bpm, mood, count, bars, motifEnabled, motifLength, motifVariation,
                addStrings, addCello, addPads, addBass, null, null, null, null, null, null, null, null);
        }

        public GenerateRequest(
                String title, String notes, Integer bpm, String mood, Integer count, Integer bars,
                boolean motifEnabled, Integer motifLength, Integer motifVariation,
                boolean addStrings, boolean addCello, boolean addPads, boolean addBass,
                String sceneDescription, String directorInterpretation, String emotionalArc,
                String dynamicsSummary, String archetype, List<SectionHintDto> sectionHints) {
            this(title, notes, bpm, mood, count, bars, motifEnabled, motifLength, motifVariation,
                addStrings, addCello, addPads, addBass, sceneDescription, directorInterpretation,
                emotionalArc, dynamicsSummary, archetype, sectionHints, null, null);
        }

        public GenerateRequest(
                String title, String notes, Integer bpm, String mood, Integer count, Integer bars,
                boolean motifEnabled, Integer motifLength, Integer motifVariation,
                boolean addStrings, boolean addCello, boolean addPads, boolean addBass,
                String sceneDescription, String directorInterpretation, String emotionalArc,
                String dynamicsSummary, String archetype, List<SectionHintDto> sectionHints,
                CompositionDirective directive) {
            this(title, notes, bpm, mood, count, bars, motifEnabled, motifLength, motifVariation,
                addStrings, addCello, addPads, addBass, sceneDescription, directorInterpretation,
                emotionalArc, dynamicsSummary, archetype, sectionHints, directive, null);
        }
    }

    public record CompositionSummary(
        Long id,
        String title,
        String stem,
        String notesInput,
        int bpm,
        String mood,
        int bars,
        boolean motifEnabled,
        int motifLength,
        int motifVariation,
        boolean addStrings,
        boolean addCello,
        boolean addPads,
        boolean addBass,
        int totalNotes,
        double durationSeconds,
        Instant createdAt,
        boolean favourite,
        boolean selected,
        String batchId,
        String variationLabel,
        String variationSummary,
        Long parentCompositionId,
        String refinementNote
    ) {
        public CompositionSummary(
                Long id, String title, String stem, String notesInput, int bpm, String mood, int bars,
                boolean motifEnabled, int motifLength, int motifVariation,
                boolean addStrings, boolean addCello, boolean addPads, boolean addBass,
                int totalNotes, double durationSeconds, Instant createdAt) {
            this(id, title, stem, notesInput, bpm, mood, bars, motifEnabled, motifLength, motifVariation,
                addStrings, addCello, addPads, addBass, totalNotes, durationSeconds, createdAt,
                false, false, null, null, null, null, null);
        }
    }

    public record CompositionDetail(
        Long id,
        String title,
        String stem,
        String fingerprint,
        String notesInput,
        int bpm,
        String mood,
        int bars,
        boolean motifEnabled,
        int motifLength,
        int motifVariation,
        boolean addStrings,
        boolean addCello,
        boolean addPads,
        boolean addBass,
        int totalNotes,
        double durationSeconds,
        Instant createdAt,
        String midiUrl,
        String musicXmlUrl,
        String orchestrationSummary,
        ArrangementData arrangement,
        boolean favourite,
        boolean selected,
        String batchId,
        String variationLabel,
        String variationSummary,
        Long parentCompositionId,
        String refinementNote
    ) {
        public CompositionDetail(
                Long id, String title, String stem, String fingerprint, String notesInput,
                int bpm, String mood, int bars, boolean motifEnabled, int motifLength, int motifVariation,
                boolean addStrings, boolean addCello, boolean addPads, boolean addBass,
                int totalNotes, double durationSeconds, Instant createdAt,
                String midiUrl, String musicXmlUrl, String orchestrationSummary, ArrangementData arrangement) {
            this(id, title, stem, fingerprint, notesInput, bpm, mood, bars, motifEnabled, motifLength, motifVariation,
                addStrings, addCello, addPads, addBass, totalNotes, durationSeconds, createdAt,
                midiUrl, musicXmlUrl, orchestrationSummary, arrangement,
                false, false, null,
                arrangement != null ? arrangement.variationLabel : null,
                arrangement != null ? arrangement.variationSummary : null,
                null, null);
        }
    }

    public record GenerateResponse(
        int requested,
        int created,
        boolean exhausted,
        String warning,
        List<CompositionDetail> compositions,
        String batchId,
        int nearDuplicatesRejected,
        String similaritySummary,
        List<String> closeSimilarityWarnings
    ) {
        public GenerateResponse(
                int requested, int created, boolean exhausted, String warning, List<CompositionDetail> compositions) {
            this(requested, created, exhausted, warning, compositions, null, 0, null, List.of());
        }
    }

    public record GenerationProgressEvent(
        String type,
        int current,
        int requested,
        Long id,
        String title,
        String stem,
        GenerateResponse result,
        String message
    ) {}

    public record SelectionToggleRequest(
        Boolean value
    ) {}

    public record RefineRequest(
        @Size(max = 120, message = "Title must be under 120 characters")
        String title,
        String preset,
        @Min(value = -25, message = "Energy adjustment must be between -25 and +25")
        @Max(value = 25, message = "Energy adjustment must be between -25 and +25")
        Integer energyAdjustment,
        @Min(value = -20, message = "Tempo adjustment must be between -20 and +20 BPM")
        @Max(value = 20, message = "Tempo adjustment must be between -20 and +20 BPM")
        Integer tempoAdjustmentBpm,
        @Min(value = 0, message = "Motif variation must be 0, 1, or 2")
        @Max(value = 2, message = "Motif variation must be 0, 1, or 2")
        Integer motifVariation,
        Boolean addStrings,
        Boolean addCello,
        Boolean addPads,
        Boolean addBass,
        @Min(value = 1, message = "Count must be between 1 and 10")
        @Max(value = 10, message = "Refinement count cannot exceed 10")
        Integer count,
        @Size(max = 240, message = "Refinement note must be under 240 characters")
        String refinementNote
    ) {}

    public record TrackComparisonSummary(
        String trackId,
        String displayName,
        boolean enabled,
        int noteCount,
        int firstBar,
        String pitchRange,
        String roleSummary
    ) {}

    public record SectionDynamicsSummary(
        String sectionName,
        String role,
        int startBar,
        int endBar,
        int targetEnergy,
        String dynamicMarking
    ) {}

    public record ComparisonItemDto(
        Long id,
        String title,
        String stem,
        String variationLabel,
        String variationSummary,
        boolean favourite,
        boolean selected,
        Long parentCompositionId,
        String refinementNote,
        String mood,
        String scaleDisplay,
        int bpm,
        int bars,
        double durationSeconds,
        int totalNotes,
        String archetype,
        String archetypeDisplay,
        List<String> chordLabels,
        List<String> motifNoteNames,
        List<String> motifContourTokens,
        List<TrackComparisonSummary> tracks,
        List<SectionDynamicsSummary> sections,
        String orchestrationSummary
    ) {}

    public record ComparisonReportResponse(
        List<ComparisonItemDto> items,
        List<String> keyDifferences,
        List<String> closelyRelatedPairs
    ) {}
}
