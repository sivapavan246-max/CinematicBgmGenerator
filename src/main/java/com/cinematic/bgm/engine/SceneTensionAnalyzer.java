package com.cinematic.bgm.engine;

import com.cinematic.bgm.engine.CinematicEngineCore.EndingStyle;
import com.cinematic.bgm.engine.CinematicEngineCore.EngineConfig;
import com.cinematic.bgm.engine.CinematicEngineCore.HarmonicStrategy;

import java.util.*;

/**
 * Deterministic, offline scene-to-composition analyzer for thriller, suspense, and horror cues.
 * Translates scene concepts and moods into structured {@link SceneCompositionDirective} plans
 * without modifying user-selected tempo, bars, or track toggles, and without changing
 * non-suspense behavior of legacy moods (ROMANTIC, SAD, HOPEFUL, EPIC, EMOTIONAL).
 */
public final class SceneTensionAnalyzer {

    public enum SuspenseTrajectory {
        NONE,
        PSYCHOLOGICAL_BUILD,
        SUPERNATURAL_DREAD,
        COUNTDOWN_SUSPENSE,
        ISOLATION
    }

    public enum TensionEventType {
        CAESURA_SILENCE,
        STINGER_IMPACT,
        SUBITO_PIANO,
        CLUSTER_SWELL
    }

    public record TensionEvent(
            TensionEventType type,
            int bar,
            double beatOffset,
            double durationBeats,
            double intensity,
            String targetGroup,
            String rationale
    ) {}

    public record OrchestrationConstraint(
            int maxConcurrentTracksOutsideStinger,
            boolean allowSoaringViolinTheme,
            boolean allowHeroicBrassChoir,
            boolean suppressContinuousPercussion,
            boolean preferLowDrones,
            boolean preferPizzicatoOstinato,
            boolean preferTremoloCluster,
            boolean preferSparsePiano,
            boolean allowAbruptEnding
    ) {
        public static OrchestrationConstraint unrestricted() {
            return new OrchestrationConstraint(18, true, true, false, false, false, false, false, false);
        }
    }

    public record SceneCompositionDirective(
            boolean active,
            String effectiveGenre,
            SuspenseTrajectory trajectory,
            HarmonicStrategy harmonicStrategy,
            EndingStyle endingStyle,
            boolean allowChromaticInflections,
            OrchestrationConstraint constraints,
            List<TensionEvent> tensionEvents,
            List<String> detectedConcepts,
            String directiveSummary
    ) {
        public static SceneCompositionDirective inactive() {
            return new SceneCompositionDirective(
                false, "STANDARD", SuspenseTrajectory.NONE,
                HarmonicStrategy.AUTO, EndingStyle.AUTO, false,
                OrchestrationConstraint.unrestricted(), List.of(), List.of(), ""
            );
        }
    }

    private SceneTensionAnalyzer() {}

    public static SceneCompositionDirective analyze(EngineConfig config) {
        if (config == null) {
            return SceneCompositionDirective.inactive();
        }
        String mood = config.mood != null ? config.mood.trim().toUpperCase(Locale.ROOT) : "EMOTIONAL";
        String scene = config.sceneDescription != null ? config.sceneDescription.trim().toLowerCase(Locale.ROOT) : "";
        int bars = Math.max(4, config.bars);
        int bpm = Math.max(30, config.bpm);

        boolean isThrillerMood = "THRILLER".equals(mood);
        boolean isHorrorMood = "HORROR".equals(mood);
        boolean isDarkMood = "DARK".equals(mood);

        List<String> concepts = new ArrayList<>();
        int psychScore = 0;
        int horrorScore = 0;
        int countdownScore = 0;
        int isolationScore = 0;
        boolean hasSuddenReveal = false;
        boolean hasApproachingThreat = false;

        if (!scene.isEmpty()) {
            int psychHits = countMatches(scene, "watching", "following", "behind", "stalk", "shadow", "detective", "paranoia", "suspicion", "someone", "footsteps", "suspect", "intruder", "faint sound", "apartment", "relax");
            if (psychHits > 0) {
                concepts.add("psychological_surveillance");
                psychScore += 2 + psychHits * 2;
            }
            int horrorHits = countMatches(scene, "haunted", "mansion", "ghost", "supernatural", "whisper", "creak", "unnatural", "should not exist", "spirit", "curse", "possession", "eerie", "dread", "victorian", "upstairs", "hallway", "presence");
            if (horrorHits > 0) {
                concepts.add("supernatural_presence");
                horrorScore += 2 + horrorHits * 2;
            }
            int countdownHits = countMatches(scene, "countdown", "timer", "trapped", "ticking", "seconds", "pressure", "unbearable", "urgent", "clock", "escape", "running out", "breach", "terminal", "gate");
            if (countdownHits > 0) {
                concepts.add("countdown_urgency");
                countdownScore += 3 + countdownHits * 2;
            }
            int isolationHits = countMatches(scene, "alone", "lone", "forest", "isolated", "isolation", "no wind", "no movement", "no wildlife", "silhouette", "disappears", "unknown", "impossible to determine", "empty", "abandoned", "fog", "misty", "midnight", "trees");
            if (isolationHits > 0) {
                concepts.add("isolation_unknown");
                isolationScore += 1 + isolationHits * 2;
            }
            if (matchesAny(scene, "sudden", "terrifying", "realization", "opens by itself", "revealing", "attack", "impact", "scream", "frightening", "behind them", "discovery", "shock", "shatters")) {
                concepts.add("sudden_reveal_or_attack");
                hasSuddenReveal = true;
            }
            if (matchesAny(scene, "approaches", "approaching", "closer", "creeping", "growing", "increasingly", "closing in")) {
                concepts.add("approaching_threat");
                hasApproachingThreat = true;
            }
        }

        boolean sceneHasThrillerOrHorrorSignals =
            psychScore > 0 || horrorScore > 0 || countdownScore > 0 || isolationScore > 0 || hasSuddenReveal;

        // Preserve legacy behavior untouched for non-THRILLER/HORROR moods unless thriller/horror scene signals are present
        if (!isThrillerMood && !isHorrorMood && !(isDarkMood && sceneHasThrillerOrHorrorSignals) && countdownScore == 0) {
            return SceneCompositionDirective.inactive();
        }

        if (isThrillerMood) {
            psychScore += (bpm >= 106 ? 1 : 2);
            if (bpm >= 108) countdownScore += 2;
        }
        if (isHorrorMood) {
            horrorScore += 2;
            if (bpm <= 60) isolationScore += 2;
        }

        SuspenseTrajectory trajectory = pickTrajectory(
            mood, bpm, psychScore, horrorScore, countdownScore, isolationScore
        );

        String effectiveGenre = (trajectory == SuspenseTrajectory.SUPERNATURAL_DREAD || trajectory == SuspenseTrajectory.ISOLATION || isHorrorMood)
            ? "HORROR"
            : "THRILLER";

        OrchestrationConstraint constraints = buildConstraints(trajectory, hasApproachingThreat, isHorrorMood);
        List<TensionEvent> events = buildTensionTimeline(trajectory, bars, hasSuddenReveal, hasApproachingThreat, bpm);
        HarmonicStrategy hStrat = trajectory == SuspenseTrajectory.COUNTDOWN_SUSPENSE
            ? HarmonicStrategy.TENSE_CHROMATIC_COLOR
            : (trajectory == SuspenseTrajectory.SUPERNATURAL_DREAD || trajectory == SuspenseTrajectory.ISOLATION
                ? HarmonicStrategy.TENSE_CHROMATIC_COLOR
                : HarmonicStrategy.SUSPENSE_PEDAL);

        EndingStyle endStyle = EndingStyle.UNRESOLVED_SUSPENSE;
        String summary = buildSummary(effectiveGenre, trajectory, concepts, events);

        return new SceneCompositionDirective(
            true,
            effectiveGenre,
            trajectory,
            hStrat,
            endStyle,
            true,
            constraints,
            events,
            List.copyOf(concepts),
            summary
        );
    }

    private static SuspenseTrajectory pickTrajectory(
            String mood, int bpm, int psychScore, int horrorScore, int countdownScore, int isolationScore) {
        if (countdownScore > 0 && countdownScore >= psychScore && countdownScore >= horrorScore && countdownScore >= isolationScore) {
            return SuspenseTrajectory.COUNTDOWN_SUSPENSE;
        }
        if (isolationScore > horrorScore && isolationScore >= psychScore && (!"THRILLER".equals(mood) || bpm <= 64)) {
            return SuspenseTrajectory.ISOLATION;
        }
        if (horrorScore > psychScore || "HORROR".equals(mood)) {
            if (isolationScore > 0 && bpm <= 58 && horrorScore <= isolationScore) {
                return SuspenseTrajectory.ISOLATION;
            }
            return SuspenseTrajectory.SUPERNATURAL_DREAD;
        }
        if (psychScore > 0 || "THRILLER".equals(mood)) {
            return bpm >= 114 && countdownScore > 0 ? SuspenseTrajectory.COUNTDOWN_SUSPENSE : SuspenseTrajectory.PSYCHOLOGICAL_BUILD;
        }
        return bpm <= 64 ? SuspenseTrajectory.SUPERNATURAL_DREAD : SuspenseTrajectory.PSYCHOLOGICAL_BUILD;
    }

    private static OrchestrationConstraint buildConstraints(
            SuspenseTrajectory traj, boolean approaching, boolean isHorrorMood) {
        return switch (traj) {
            case ISOLATION -> new OrchestrationConstraint(
                4, false, false, true, true, false, true, true, true
            );
            case SUPERNATURAL_DREAD -> new OrchestrationConstraint(
                6, false, false, true, true, false, true, true, true
            );
            case PSYCHOLOGICAL_BUILD -> new OrchestrationConstraint(
                approaching ? 7 : 6, false, false, true, true, true, true, true, true
            );
            case COUNTDOWN_SUSPENSE -> new OrchestrationConstraint(
                9, false, isHorrorMood ? false : false, false, false, true, true, false, false
            );
            case NONE -> OrchestrationConstraint.unrestricted();
        };
    }

    private static List<TensionEvent> buildTensionTimeline(
            SuspenseTrajectory traj, int bars, boolean hasSuddenReveal, boolean hasApproachingThreat, int bpm) {
        List<TensionEvent> events = new ArrayList<>();
        if (bars < 4) return events;

        int midBar = Math.max(2, bars / 2);
        int stingBar = Math.max(3, bars - Math.max(2, bars / 5));
        if (stingBar >= bars) stingBar = bars - 1;

        switch (traj) {
            case PSYCHOLOGICAL_BUILD -> {
                // Early interruption (subito-piano suspicion) around bar 4..6
                int subBar = Math.min(bars - 2, Math.max(3, bars / 3));
                events.add(new TensionEvent(
                    TensionEventType.SUBITO_PIANO, subBar, 0.0, 4.0, 0.72,
                    "ALL", "Sudden dynamic withdrawal as tension drops into suspicion"
                ));
                // Caesura silence right before the reveal stinger
                int preStingBar = Math.max(subBar + 1, stingBar - 1);
                events.add(new TensionEvent(
                    TensionEventType.CAESURA_SILENCE, preStingBar, 2.0, 2.0, 0.90,
                    "ALL", "Breathless silence before revelation"
                ));
                events.add(new TensionEvent(
                    TensionEventType.STINGER_IMPACT, stingBar, 0.0, 1.5, 0.92,
                    "BRASS_STRINGS_PERC", "Sharp psychological shock stinger on reveal"
                ));
            }
            case SUPERNATURAL_DREAD -> {
                events.add(new TensionEvent(
                    TensionEventType.CLUSTER_SWELL, midBar, 0.0, 4.0, 0.78,
                    "STRINGS", "Dissonant minor-second string cluster swell"
                ));
                int silenceBar = Math.max(midBar + 1, stingBar - 1);
                events.add(new TensionEvent(
                    TensionEventType.CAESURA_SILENCE, silenceBar, 1.0, 3.0, 0.95,
                    "ALL", "Unnatural silence before supernatural apparition"
                ));
                events.add(new TensionEvent(
                    TensionEventType.STINGER_IMPACT, stingBar, 0.0, 1.5, 0.96,
                    "HORROR_STINGER", "Frightening dissonant orchestral horror accent"
                ));
            }
            case COUNTDOWN_SUSPENSE -> {
                if (hasApproachingThreat || bars >= 8) {
                    events.add(new TensionEvent(
                        TensionEventType.SUBITO_PIANO, midBar, 0.0, 2.0, 0.65,
                        "MELODIC", "Momentary catch in breath as countdown tightens"
                    ));
                }
                int holdBar = Math.max(3, stingBar - 1);
                events.add(new TensionEvent(
                    TensionEventType.CAESURA_SILENCE, holdBar, 2.5, 1.5, 0.90,
                    "ALL", "Near-silence hold right before countdown zero"
                ));
                events.add(new TensionEvent(
                    TensionEventType.STINGER_IMPACT, stingBar, 0.0, 2.0, 0.98,
                    "FULL_IMPACT", "Dramatic countdown impact accent"
                ));
            }
            case ISOLATION -> {
                events.add(new TensionEvent(
                    TensionEventType.CAESURA_SILENCE, Math.max(3, midBar), 0.0, 3.0, 0.85,
                    "ALL", "Empty forest stillness void"
                ));
                events.add(new TensionEvent(
                    TensionEventType.CLUSTER_SWELL, Math.min(bars - 2, midBar + 2), 0.0, 3.0, 0.62,
                    "STRINGS", "Distant unplaceable shadow shimmer"
                ));
                if (hasSuddenReveal) {
                    int nearEnd = Math.max(4, bars - 2);
                    events.add(new TensionEvent(
                        TensionEventType.CAESURA_SILENCE, nearEnd, 2.0, 2.0, 0.92,
                        "ALL", "Sudden stillness when silhouette vanishes"
                    ));
                    events.add(new TensionEvent(
                        TensionEventType.STINGER_IMPACT, Math.min(bars, nearEnd + 1), 0.0, 1.0, 0.78,
                        "SPARSE_STING", "Restrained eerie shock sting"
                    ));
                }
            }
            case NONE -> {}
        }
        return events;
    }

    private static String buildSummary(
            String genre, SuspenseTrajectory traj, List<String> concepts, List<TensionEvent> events) {
        String cStr = concepts.isEmpty() ? "mood-driven" : String.join(", ", concepts);
        return String.format("%s [%s] • Signals: %s • Tension Events: %d",
            genre, traj.name(), cStr, events.size());
    }

    private static boolean matchesAny(String text, String... terms) {
        return countMatches(text, terms) > 0;
    }

    private static int countMatches(String text, String... terms) {
        int count = 0;
        for (String t : terms) {
            if (text.contains(t)) count++;
        }
        return count;
    }
}
