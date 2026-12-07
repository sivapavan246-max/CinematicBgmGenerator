package com.cinematic.bgm.engine;

import com.cinematic.bgm.engine.CinematicEngineCore.ContourProfile;
import com.cinematic.bgm.engine.CinematicEngineCore.EndingStyle;
import com.cinematic.bgm.engine.CinematicEngineCore.HarmonicStrategy;
import com.cinematic.bgm.engine.CinematicEngineCore.RhythmProfile;

import java.util.*;

/**
 * Phase 7.2 unified mood profile driving authentic emotional differentiation across
 * harmonic progression color, melodic interval character, register anchor, phrase rhythm,
 * dynamic arc, and orchestral section role assignment.
 */
public final class MoodCompositionProfile {

    public enum NarrativeStage {
        INTRODUCTION("Introduction"),
        THEME_PRESENTATION("Theme Presentation"),
        THEME_DEVELOPMENT("Theme Development"),
        EMOTIONAL_BUILD("Emotional Build"),
        CLIMAX("Climax"),
        RESOLUTION_ENDING("Resolution & Ending");

        private final String displayName;

        NarrativeStage(String displayName) {
            this.displayName = displayName;
        }

        public String displayName() {
            return displayName;
        }
    }

    public record MoodSpec(
            String moodKey,
            int baseVelocity,
            double ascendingWeight,
            double descendingWeight,
            double restChance,
            int preferredRegisterCenter,
            int maxScaleRunSteps,
            HarmonicStrategy defaultHarmonicStrategy,
            EndingStyle defaultEndingStyle,
            List<RhythmProfile> rhythmChoices,
            List<ContourProfile> contourChoices,
            double introShare,
            double climaxEnergy,
            boolean allowTrumpetAccent,
            boolean allowLowBrassWeight,
            boolean allowHeavySnareOrTaiko,
            boolean favorTremoloTension,
            boolean favorPizzicatoPulse,
            boolean favorSoloCelloCounter,
            boolean favorSlowStringsGlue,
            boolean favorTriangleSparkle
    ) {}

    private static final Map<String, MoodSpec> SPECS = buildSpecs();

    private MoodCompositionProfile() {}

    private static Map<String, MoodSpec> buildSpecs() {
        Map<String, MoodSpec> m = new LinkedHashMap<>();
        m.put("ROMANTIC", new MoodSpec(
            "ROMANTIC", 72, 1.12, 1.05, 0.10, 67, 3,
            HarmonicStrategy.TONAL_FOUNDATION, EndingStyle.PLAGAL_WARM,
            List.of(RhythmProfile.LYRICAL, RhythmProfile.FLOWING, RhythmProfile.SPACIOUS),
            List.of(ContourProfile.ARCH, ContourProfile.WAVE, ContourProfile.CLIMAX_LATE),
            0.25, 86,
            false, false, false, false, true, true, true, true
        ));
        m.put("SAD", new MoodSpec(
            "SAD", 62, 0.78, 1.35, 0.15, 63, 3,
            HarmonicStrategy.TONAL_FOUNDATION, EndingStyle.PLAGAL_WARM,
            List.of(RhythmProfile.SPACIOUS, RhythmProfile.LYRICAL),
            List.of(ContourProfile.DESCENDING, ContourProfile.ARCH, ContourProfile.WAVE),
            0.30, 80,
            false, false, false, false, false, true, true, false
        ));
        m.put("DARK", new MoodSpec(
            "DARK", 82, 0.88, 1.12, 0.08, 60, 2,
            HarmonicStrategy.SUSPENSE_PEDAL, EndingStyle.UNRESOLVED_SUSPENSE,
            List.of(RhythmProfile.DRIVING, RhythmProfile.SYNCOPATED, RhythmProfile.SPACIOUS),
            List.of(ContourProfile.DESCENDING, ContourProfile.WAVE, ContourProfile.CLIMAX_LATE),
            0.25, 92,
            false, true, true, true, false, false, false, false
        ));
        m.put("THRILLER", new MoodSpec(
            "THRILLER", 74, 0.92, 1.08, 0.16, 58, 2,
            HarmonicStrategy.TENSE_CHROMATIC_COLOR, EndingStyle.UNRESOLVED_SUSPENSE,
            List.of(RhythmProfile.SYNCOPATED, RhythmProfile.DRIVING, RhythmProfile.SPACIOUS),
            List.of(ContourProfile.WAVE, ContourProfile.CLIMAX_LATE, ContourProfile.DESCENDING),
            0.28, 86,
            false, true, false, true, true, true, false, false
        ));
        m.put("HORROR", new MoodSpec(
            "HORROR", 58, 0.80, 1.24, 0.28, 54, 1,
            HarmonicStrategy.TENSE_CHROMATIC_COLOR, EndingStyle.UNRESOLVED_SUSPENSE,
            List.of(RhythmProfile.SPACIOUS, RhythmProfile.SYNCOPATED),
            List.of(ContourProfile.DESCENDING, ContourProfile.WAVE),
            0.35, 76,
            false, false, false, true, false, true, false, false
        ));
        m.put("HOPEFUL", new MoodSpec(
            "HOPEFUL", 84, 1.40, 0.86, 0.06, 68, 3,
            HarmonicStrategy.ANTHEMIC_LIFT, EndingStyle.PLAGAL_WARM,
            List.of(RhythmProfile.FLOWING, RhythmProfile.LYRICAL, RhythmProfile.SYNCOPATED),
            List.of(ContourProfile.ASCENDING, ContourProfile.ARCH, ContourProfile.CLIMAX_LATE),
            0.20, 90,
            true, false, false, false, true, true, true, true
        ));
        m.put("EPIC", new MoodSpec(
            "EPIC", 98, 1.36, 0.90, 0.03, 69, 3,
            HarmonicStrategy.ANTHEMIC_LIFT, EndingStyle.AUTHENTIC_RESOLVE,
            List.of(RhythmProfile.DRIVING, RhythmProfile.SYNCOPATED, RhythmProfile.LYRICAL),
            List.of(ContourProfile.CLIMAX_LATE, ContourProfile.ASCENDING, ContourProfile.ARCH),
            0.18, 98,
            true, true, true, true, true, false, false, false
        ));
        m.put("EMOTIONAL", new MoodSpec(
            "EMOTIONAL", 76, 1.05, 1.15, 0.11, 66, 3,
            HarmonicStrategy.TONAL_FOUNDATION, EndingStyle.AUTHENTIC_RESOLVE,
            List.of(RhythmProfile.LYRICAL, RhythmProfile.FLOWING, RhythmProfile.SPACIOUS),
            List.of(ContourProfile.ARCH, ContourProfile.CLIMAX_LATE, ContourProfile.WAVE),
            0.25, 88,
            false, true, false, false, true, true, true, false
        ));
        return Collections.unmodifiableMap(m);
    }

    public static MoodSpec resolve(String rawMood) {
        if (rawMood == null || rawMood.isBlank()) {
            return SPECS.get("EMOTIONAL");
        }
        String norm = rawMood.trim().toUpperCase(Locale.ROOT);
        return SPECS.getOrDefault(norm, SPECS.get("EMOTIONAL"));
    }

    /**
     * Scores candidate harmonic progressions in a pool according to emotional color
     * (e.g. ROMANTIC warm vi/IV movement, DARK bII/sus-pedal tension, EPIC anthemic VI-VII-i).
     */
    public static int pickWeightedProgressionIndex(
            String mood, List<int[]> progressions, long composeIndex, Random rng) {
        if (progressions == null || progressions.size() <= 1) {
            return 0;
        }
        String norm = resolve(mood).moodKey();
        List<Integer> preferred = new ArrayList<>();
        for (int i = 0; i < progressions.size(); i++) {
            int[] prog = progressions.get(i);
            if (prog.length >= 6) {
                preferred.add(i); // favor multi-bar extended periods for developed harmony
            }
            boolean hasTwo = contains(prog, 1);
            boolean hasFour = contains(prog, 3);
            boolean hasFive = contains(prog, 4);
            boolean hasSix = contains(prog, 5);
            boolean hasSeven = contains(prog, 6);
            switch (norm) {
                case "ROMANTIC" -> {
                    if (hasSix && hasFour) preferred.add(i);
                }
                case "SAD" -> {
                    if (hasFour && hasSix) preferred.add(i);
                }
                case "DARK" -> {
                    if (hasTwo || (hasSeven && hasFive)) preferred.add(i);
                }
                case "THRILLER" -> {
                    if (hasTwo || hasSeven || hasSix) preferred.add(i);
                }
                case "HORROR" -> {
                    if (hasTwo || hasSix || hasFour) preferred.add(i);
                }
                case "HOPEFUL" -> {
                    if (hasFour && hasFive) preferred.add(i);
                }
                case "EPIC" -> {
                    if ((hasSix && hasSeven) || prog.length >= 6) preferred.add(i);
                }
                default -> preferred.add(i);
            }
        }
        if (preferred.isEmpty()) {
            return rng.nextInt(progressions.size());
        }
        // Rotate deterministically + randomly across preferred pool so multi-cue batches stay rich & diverse
        int offset = Math.floorMod((int) composeIndex + rng.nextInt(preferred.size()), preferred.size());
        return preferred.get(offset);
    }

    private static boolean contains(int[] arr, int target) {
        for (int v : arr) {
            if (v == target) return true;
        }
        return false;
    }
}
