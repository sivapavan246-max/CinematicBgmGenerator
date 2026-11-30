package com.cinematic.bgm.dto;

import com.cinematic.bgm.engine.CinematicEngineCore.ArrangementData;
import jakarta.validation.constraints.*;

import java.time.Instant;
import java.util.List;

public class CompositionDtos {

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
        boolean addBass
    ) {}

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
        Instant createdAt
    ) {}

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
        ArrangementData arrangement
    ) {}

    public record GenerateResponse(
        int requested,
        int created,
        boolean exhausted,
        String warning,
        List<CompositionDetail> compositions
    ) {}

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
}
