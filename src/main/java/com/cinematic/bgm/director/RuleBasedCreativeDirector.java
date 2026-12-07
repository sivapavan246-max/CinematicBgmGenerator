package com.cinematic.bgm.director;

import com.cinematic.bgm.director.DirectorModels.*;
import com.cinematic.bgm.director.SemanticSceneAnalyzer.ScaleOption;
import com.cinematic.bgm.director.SemanticSceneAnalyzer.SemanticAnalysis;
import com.cinematic.bgm.engine.CinematicEngineCore.ContourProfile;
import com.cinematic.bgm.engine.CinematicEngineCore.EndingStyle;
import com.cinematic.bgm.engine.CinematicEngineCore.HarmonicStrategy;
import com.cinematic.bgm.engine.CinematicEngineCore.RhythmProfile;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.util.*;

/**
 * Deterministic, offline-first AI Creative Director implementation (Phase 6.1).
 * Delegates NLP parsing to {@link SemanticSceneAnalyzer} and maps scene briefs
 * into structured {@link DirectorPlan}s with typed {@link CompositionDirective} hints.
 */
@Service
@ConditionalOnProperty(name = "app.ai.director-provider", havingValue = "rule", matchIfMissing = true)
public class RuleBasedCreativeDirector implements CreativeDirectorPort {

    private final SemanticSceneAnalyzer analyzer = new SemanticSceneAnalyzer();

    @Override
    public DirectorProviderInfo providerInfo() {
        return new DirectorProviderInfo(
            "rule",
            "Offline Semantic Creative Director",
            true,
            false,
            "READY"
        );
    }

    @Override
    public DirectorResponse planScene(SceneBriefRequest request) {
        String scene = request.sceneDescription().trim();
        int count = request.interpretationCount() != null ? request.interpretationCount() : 3;

        SemanticAnalysis analysis = analyzer.analyze(request);
        List<DirectorPlan> plans = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            plans.add(buildInterpretation(i, count, scene, analysis, request));
        }
        return new DirectorResponse(scene, providerInfo(), plans);
    }

    private DirectorPlan buildInterpretation(
            int index,
            int totalCount,
            String scene,
            SemanticAnalysis a,
            SceneBriefRequest req) {

        int variant = index % 5;
        int cycle = index / 5;

        String interpTitle;
        String mood;
        ScaleOption scale;
        int bpm;
        int bars = a.baseBars();
        int motifLen;
        int motifVar;
        InstrumentationDirective instr;
        String emotionalArc;
        String dynamicsSummary;
        String narrative;
        String suggestedArchetype;

        RhythmProfile rhythmHint = a.recommendedRhythm();
        ContourProfile contourHint = a.recommendedContour();
        HarmonicStrategy harmonicStrat = a.recommendedHarmonicStrategy();
        EndingStyle endingStyle = a.recommendedEndingStyle();
        boolean apexLift = a.climaxApexLift();
        int introEnergy = a.introEnergy();
        int buildupEnergy = a.buildupEnergy();
        int climaxEnergy = a.climaxEnergy();
        int resolutionEnergy = a.resolutionEnergy();

        if (variant == 0) {
            interpTitle = "Primary Cinematic Vision";
            mood = a.primaryMood();
            scale = a.primaryScale();
            bpm = a.baseBpm();
            motifLen = 4;
            motifVar = 2;
            boolean useBass = !a.intimateOpening() || a.drivingCue() || a.orchestralCue();
            boolean usePads = !a.intimateOpening() || a.orchestralCue();
            instr = new InstrumentationDirective(
                true, true, true, usePads, useBass,
                a.intimateOpening()
                    ? "Intimate piano statement with responsive cello and progressive orchestral arrival."
                    : "Balanced ensemble: motif piano lead, cello counterline, harmonic pads, bass anchor, and strings."
            );
            emotionalArc = a.hasTransition()
                ? formatTransitionArc(a)
                : buildArcLabel(mood);
            dynamicsSummary = a.intimateOpening() ? "pp -> mp -> f -> p" : "mp -> mf -> ff -> p";
            narrative = "Semantic reading (" + (a.hasTransition() ? a.openingMood() + " -> " + a.closingMood() : mood)
                + ") of \"" + summarizeScene(scene) + "\" in "
                + scale.tonicNote() + " " + scale.scaleName() + " at " + bpm + " BPM.";
            suggestedArchetype = a.recommendedArchetype().name();
        } else if (variant == 1) {
            interpTitle = "Intimate Chamber Reflection";
            mood = ("EPIC".equals(a.primaryMood()) || "DARK".equals(a.primaryMood()))
                ? "EMOTIONAL"
                : ("HORROR".equals(a.primaryMood()) || "THRILLER".equals(a.primaryMood()) ? a.primaryMood() : a.primaryMood());
            scale = pickAlternateScale(a, List.of("D_DORIAN", "A_MINOR", "A_MELODIC_MINOR", "ENGINE_DEFAULT"));
            bpm = clamp(a.baseBpm() - 14 - (cycle * 3), 48, 128);
            bars = clamp(req.preferredBars() != null ? req.preferredBars() : Math.max(6, a.baseBars()), 4, 32);
            motifLen = 3;
            motifVar = 1;
            instr = new InstrumentationDirective(
                true, false, true, true, false,
                "Sparse chamber intimacy: expressive piano lead, warm cello counterline, and soft pads."
            );
            emotionalArc = "Quiet Vulnerability -> Delicate Memory -> Gentle Swell -> Whispered Stillness";
            dynamicsSummary = "pp -> p -> mp -> pp";
            narrative = "Restrained chamber perspective emphasizing space, lyrical motif clarity, and warm cello dialogue.";
            suggestedArchetype = "INTIMATE_SOLO_BUILD";
            rhythmHint = RhythmProfile.LYRICAL;
            contourHint = ContourProfile.ARCH;
            harmonicStrat = HarmonicStrategy.TONAL_FOUNDATION;
            apexLift = false;
            introEnergy = 24;
            buildupEnergy = 52;
            climaxEnergy = 74;
            resolutionEnergy = 26;
        } else if (variant == 2) {
            interpTitle = "Dramatic Orchestral Surge";
            mood = switch (a.primaryMood()) {
                case "SAD", "EMOTIONAL" -> "DARK".equals(a.secondaryMood()) ? "DARK" : "EPIC";
                case "ROMANTIC", "HOPEFUL" -> "EPIC";
                default -> a.primaryMood();
            };
            scale = pickAlternateScale(a, List.of("A_HARMONIC_MINOR", "C_SHARP_PHRYGIAN", "D_DORIAN", "G_MIXOLYDIAN"));
            bpm = clamp(a.baseBpm() + 16 + (cycle * 4), 60, 168);
            bars = clamp(req.preferredBars() != null ? req.preferredBars() : Math.min(16, a.baseBars() + 4), 4, 32);
            motifLen = 5;
            motifVar = 2;
            instr = new InstrumentationDirective(
                true, true, true, true, true,
                "Full 5-track symphonic layering with driving contrabass foundation, soaring strings, and apex lift."
            );
            emotionalArc = "Restless Pulse -> Rising Escalation -> Commanding Climax -> Resolute Cadence";
            dynamicsSummary = "mp -> f -> ff -> mf";
            narrative = "Heightened cinematic stakes amplifying harmonic tension, forward momentum, and full orchestra climax.";
            suggestedArchetype = ("DARK".equals(mood) || "EPIC".equals(mood)) ? "DRIVING_OSTINATO" : "SYMPHONIC_SWELL";
            rhythmHint = RhythmProfile.DRIVING;
            contourHint = ContourProfile.CLIMAX_LATE;
            harmonicStrat = HarmonicStrategy.ANTHEMIC_LIFT;
            apexLift = true;
            introEnergy = 44;
            buildupEnergy = 76;
            climaxEnergy = 98;
            resolutionEnergy = 48;
        } else if (variant == 3) {
            interpTitle = "Ethereal Atmospheric Drift";
            mood = "ROMANTIC".equals(a.primaryMood()) ? "ROMANTIC" : "HOPEFUL";
            scale = pickAlternateScale(a, List.of("F_LYDIAN", "C_MAJOR_PENTATONIC", "ENGINE_DEFAULT", "D_DORIAN"));
            bpm = clamp(a.baseBpm() - 6 + (cycle * 2), 52, 132);
            motifLen = 4;
            motifVar = 1;
            instr = new InstrumentationDirective(
                true, true, false, true, true,
                "Luminous suspended textures: open-dyad pads, upper strings halo, deep pedal bass, and lyrical piano."
            );
            emotionalArc = "Mist & Wonder -> Horizon Lift -> Luminous Glow -> Weightless Release";
            dynamicsSummary = "p -> mp -> f -> pp";
            narrative = "Spacious harmonic shimmer focused on Lydian/pentatonic color and sustained atmospheric bloom.";
            suggestedArchetype = "AMBIENT_DRIFT";
            rhythmHint = RhythmProfile.SPACIOUS;
            contourHint = ContourProfile.WAVE;
            harmonicStrat = HarmonicStrategy.MODAL_DRIFT;
            introEnergy = 28;
            buildupEnergy = 58;
            climaxEnergy = 82;
            resolutionEnergy = 28;
        } else {
            interpTitle = "Alternate Narrative Dialogue";
            mood = a.secondaryMood();
            scale = pickAlternateScale(a, List.of("G_MIXOLYDIAN", "D_DORIAN", "F_SHARP_MINOR_PENTATONIC", "A_MINOR"));
            bpm = clamp(a.baseBpm() + 8 + (cycle * 3), 54, 152);
            motifLen = 6;
            motifVar = 2;
            instr = new InstrumentationDirective(
                true, true, true, false, true,
                "Conversational piano call answered by agile cello and strings counterpoint without dense pad wash."
            );
            emotionalArc = "Narrative Hook -> Ensemble Dialogue -> Turning Point -> Grounded Ending";
            dynamicsSummary = "p -> mf -> f -> p";
            narrative = "Reframes the scene around \"" + mood.toLowerCase(Locale.ROOT) + "\" antiphonal ensemble interplay.";
            suggestedArchetype = "CALL_AND_RESPONSE";
            rhythmHint = RhythmProfile.SYNCOPATED;
            contourHint = ContourProfile.ARCH;
            harmonicStrat = HarmonicStrategy.MODAL_DRIFT;
        }

        if (req.preferredBpm() != null && index == 0) {
            bpm = clamp(req.preferredBpm(), 30, 240);
        }

        List<SectionDirection> sections = buildSections(
            bars, mood, introEnergy, buildupEnergy, climaxEnergy, resolutionEnergy, endingStyle
        );
        HarmonicDirection harmony = new HarmonicDirection(
            scale.tonicNote(),
            scale.scaleName(),
            scale.notesPool(),
            scale.harmonicColor(),
            scale.progressionFocus(),
            endingStyle == EndingStyle.UNRESOLVED_SUSPENSE
                ? "Unresolved half-cadence / suspended ending in " + scale.tonicNote() + " " + scale.scaleName()
                : scale.cadenceStyle()
        );
        CompositionDirective directive = new CompositionDirective(
            rhythmHint.name(),
            contourHint.name(),
            harmonicStrat.name(),
            apexLift,
            endingStyle.name(),
            a.semanticSummary()
        );

        return new DirectorPlan(
            "interp-" + (index + 1),
            interpTitle + (totalCount > 5 ? " (" + (cycle + 1) + ")" : ""),
            narrative,
            emotionalArc,
            mood,
            bpm,
            bars,
            scale.notesPool(),
            true,
            motifLen,
            motifVar,
            harmony,
            instr,
            dynamicsSummary,
            sections,
            a.matchedThemes(),
            suggestedArchetype,
            directive
        );
    }

    private ScaleOption pickAlternateScale(SemanticAnalysis analysis, List<String> candidates) {
        // Respect explicit user custom note pools or explicit scale preset selection across all interpretations
        if (analysis.customNotesPreserved() || analysis.explicitScaleSelected()) {
            return analysis.primaryScale();
        }
        String currentId = analysis.primaryScale().id();
        for (String id : candidates) {
            if (!id.equals(currentId)) {
                return analyzer.scaleById(id);
            }
        }
        return analysis.primaryScale();
    }

    private List<SectionDirection> buildSections(
            int bars,
            String mood,
            int introEnergy,
            int buildupEnergy,
            int climaxEnergy,
            int resolutionEnergy,
            EndingStyle endingStyle) {

        if (bars <= 4) {
            return List.of(
                new SectionDirection("Statement", 1, Math.max(1, bars - 1), "Establish motif and tonal center",
                    Math.max(introEnergy, 50), "mp", "Lead motif with light harmonic bed"),
                new SectionDirection("Resolution", bars, bars,
                    endingStyle == EndingStyle.UNRESOLVED_SUSPENSE ? "Suspend ending in tension" : "Cadence home to tonic",
                    resolutionEnergy, "p", "Settled cadential sustain")
            );
        }
        int introEnd = Math.max(1, bars / 4);
        int buildupEnd = Math.max(introEnd + 1, (bars * 5) / 8);
        int climaxEnd = Math.max(buildupEnd + 1, bars - Math.max(1, bars / 4));
        if (climaxEnd >= bars) climaxEnd = bars - 1;
        if (buildupEnd >= climaxEnd) buildupEnd = Math.max(introEnd + 1, climaxEnd - 1);

        boolean intense = "EPIC".equals(mood) || "DARK".equals(mood);
        return List.of(
            new SectionDirection(
                "Intro", 1, introEnd,
                "Establish tonal center, seed motif, and atmospheric space",
                introEnergy,
                introEnergy <= 30 ? "pp -> p" : "p -> mp",
                introEnergy <= 30 ? "Sparse piano + delicate cello whisper" : "Lead piano + foundational pedal/pad"
            ),
            new SectionDirection(
                "Buildup", introEnd + 1, buildupEnd,
                "Develop motif via sequence/transposition and shift harmonic momentum",
                buildupEnergy,
                "mp -> mf",
                "Strings enter and cello counterline thickens harmony"
            ),
            new SectionDirection(
                "Climax", buildupEnd + 1, climaxEnd,
                "Peak emotional intensity, harmonic lift, and focal melody climax",
                climaxEnergy,
                intense ? "ff" : "f",
                "Full enabled ensemble at peak velocity"
            ),
            new SectionDirection(
                "Resolution", climaxEnd + 1, bars,
                endingStyle == EndingStyle.UNRESOLVED_SUSPENSE
                    ? "Sustain lingering tension onto unresolved half cadence"
                    : "Release tension cleanly onto tonic closure",
                resolutionEnergy,
                resolutionEnergy >= 50 ? "mf -> mp" : "p -> pp",
                endingStyle == EndingStyle.UNRESOLVED_SUSPENSE
                    ? "Open lingering suspension fading without tonic resolve"
                    : "Longer cadential rhythms settling on tonic harmony"
            )
        );
    }

    private String formatTransitionArc(SemanticAnalysis a) {
        return capitalizeMood(a.openingMood()) + " Opening -> Gathering Momentum -> "
            + capitalizeMood(a.closingMood()) + " Climax -> "
            + (a.recommendedEndingStyle() == EndingStyle.UNRESOLVED_SUSPENSE ? "Lingering Suspense" : "Purposeful Resolve");
    }

    private String capitalizeMood(String mood) {
        String lower = mood.toLowerCase(Locale.ROOT);
        return Character.toUpperCase(lower.charAt(0)) + lower.substring(1);
    }

    private String buildArcLabel(String mood) {
        return switch (mood) {
            case "SAD" -> "Quiet Solitude -> Aching Memory -> Emotional Crest -> Tender Resignation";
            case "DARK" -> "Creeping Unease -> Tightening Suspense -> Confrontation -> Lingering Shadow";
            case "THRILLER" -> "Paranoia & Ostinato -> Sudden Withdrawal -> Caesura Breath -> Sharp Reveal";
            case "HORROR" -> "Low Drone Void -> Eerie Disquiet -> Extended Silence -> Unresolved Stinger";
            case "EPIC" -> "Call to Arms -> Gathering Momentum -> Heroic Summit -> Victorious Resolve";
            case "HOPEFUL" -> "First Light -> Expanding Horizon -> Uplifting Flight -> Serene Arrival";
            case "ROMANTIC" -> "Gentle Glance -> Warmth & Longing -> Heartfelt Bloom -> Lingering Embrace";
            default -> "Opening Theme -> Rising Feeling -> Expressive Peak -> Peaceful Closure";
        };
    }

    private String summarizeScene(String scene) {
        return scene.length() <= 72 ? scene : scene.substring(0, 69).trim() + "...";
    }

    private static int clamp(int n, int min, int max) {
        return Math.max(min, Math.min(max, n));
    }
}
