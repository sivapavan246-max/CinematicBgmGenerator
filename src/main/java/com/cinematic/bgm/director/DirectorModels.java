package com.cinematic.bgm.director;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;

public class DirectorModels {

    public record SceneBriefRequest(
        @NotBlank(message = "Scene description is required")
        @Size(max = 1000, message = "Scene description must be under 1000 characters")
        String sceneDescription,

        @Min(value = 1, message = "Interpretations count must be between 1 and 10")
        @Max(value = 10, message = "Interpretations count must be between 1 and 10")
        Integer interpretationCount,

        String preferredMood,

        @Min(value = 30, message = "Preferred BPM must be between 30 and 240")
        @Max(value = 240, message = "Preferred BPM must be between 30 and 240")
        Integer preferredBpm,

        @Min(value = 4, message = "Preferred bars must be between 4 and 32")
        @Max(value = 32, message = "Preferred bars must be between 4 and 32")
        Integer preferredBars,

        String preferredScalePreset,

        @Size(max = 120, message = "Preferred custom notes must be under 120 characters")
        String preferredCustomNotes
    ) {
        public SceneBriefRequest(
                String sceneDescription,
                Integer interpretationCount,
                String preferredMood,
                Integer preferredBpm,
                Integer preferredBars,
                String preferredScalePreset) {
            this(sceneDescription, interpretationCount, preferredMood, preferredBpm, preferredBars, preferredScalePreset, null);
        }
    }

    public record CompositionDirective(
        String rhythmProfileHint,
        String contourProfileHint,
        String harmonicStrategy,
        Boolean climaxApexLift,
        String endingStyle,
        String semanticSummary
    ) {}

    public record DirectorProviderInfo(
        String providerId,
        String displayName,
        boolean offlineCapable,
        boolean externalAiEnabled,
        String status
    ) {}

    public record SectionDirection(
        String sectionName,
        int startBar,
        int endBar,
        String musicalRole,
        int targetEnergy,
        String dynamicMarking,
        String textureHint
    ) {}

    public record HarmonicDirection(
        String tonicNote,
        String scaleName,
        String notesPool,
        String harmonicColor,
        String progressionFocus,
        String cadenceStyle
    ) {}

    public record InstrumentationDirective(
        boolean pianoLead,
        boolean strings,
        boolean cello,
        boolean pads,
        boolean bass,
        String arrangementNotes
    ) {}

    public record DirectorPlan(
        String interpretationId,
        String interpretationTitle,
        String narrativeSummary,
        String emotionalArc,
        String mood,
        int bpm,
        int bars,
        String notes,
        boolean motifEnabled,
        int motifLength,
        int motifVariation,
        HarmonicDirection harmony,
        InstrumentationDirective instrumentation,
        String dynamicsSummary,
        List<SectionDirection> sections,
        List<String> matchedThemes,
        String suggestedArchetype,
        CompositionDirective directive
    ) {
        public DirectorPlan(
                String interpretationId, String interpretationTitle, String narrativeSummary,
                String emotionalArc, String mood, int bpm, int bars, String notes,
                boolean motifEnabled, int motifLength, int motifVariation,
                HarmonicDirection harmony, InstrumentationDirective instrumentation,
                String dynamicsSummary, List<SectionDirection> sections, List<String> matchedThemes) {
            this(interpretationId, interpretationTitle, narrativeSummary, emotionalArc, mood,
                bpm, bars, notes, motifEnabled, motifLength, motifVariation, harmony,
                instrumentation, dynamicsSummary, sections, matchedThemes, null, null);
        }

        public DirectorPlan(
                String interpretationId, String interpretationTitle, String narrativeSummary,
                String emotionalArc, String mood, int bpm, int bars, String notes,
                boolean motifEnabled, int motifLength, int motifVariation,
                HarmonicDirection harmony, InstrumentationDirective instrumentation,
                String dynamicsSummary, List<SectionDirection> sections, List<String> matchedThemes,
                String suggestedArchetype) {
            this(interpretationId, interpretationTitle, narrativeSummary, emotionalArc, mood,
                bpm, bars, notes, motifEnabled, motifLength, motifVariation, harmony,
                instrumentation, dynamicsSummary, sections, matchedThemes, suggestedArchetype, null);
        }
    }

    public record DirectorResponse(
        String sceneDescription,
        DirectorProviderInfo provider,
        List<DirectorPlan> interpretations
    ) {}
}
