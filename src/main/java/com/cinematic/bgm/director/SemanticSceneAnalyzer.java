package com.cinematic.bgm.director;

import com.cinematic.bgm.director.DirectorModels.SceneBriefRequest;
import com.cinematic.bgm.engine.CinematicEngineCore;
import com.cinematic.bgm.engine.CinematicEngineCore.ArrangementArchetype;
import com.cinematic.bgm.engine.CinematicEngineCore.ContourProfile;
import com.cinematic.bgm.engine.CinematicEngineCore.EndingStyle;
import com.cinematic.bgm.engine.CinematicEngineCore.HarmonicStrategy;
import com.cinematic.bgm.engine.CinematicEngineCore.RhythmProfile;
import com.cinematic.bgm.engine.CinematicEngineCore.ScaleType;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Phase 6.1 lightweight, offline-capable deterministic semantic analyzer.
 * Segments scene descriptions into temporal clauses, applies local negation
 * scope handling, tracks intensity modifiers and emotional transitions, and
 * emits structured musical parameters across all 13 ScaleType families.
 */
public final class SemanticSceneAnalyzer {

    public record ScaleOption(
        String id,
        ScaleType scaleType,
        String tonicNote,
        String scaleName,
        String notesPool,
        String harmonicColor,
        String progressionFocus,
        String cadenceStyle
    ) {}

    public record ClauseProfile(
        String text,
        String dominantMood,
        int arousalScore,
        int calmScore,
        int darknessScore,
        int hopefulScore,
        int tensionScore,
        boolean hasEscalationCue,
        boolean hasDescentCue
    ) {}

    public record SemanticAnalysis(
        String primaryMood,
        String secondaryMood,
        String openingMood,
        String closingMood,
        boolean hasTransition,
        boolean customNotesPreserved,
        boolean explicitScaleSelected,
        ScaleOption primaryScale,
        int baseBpm,
        int baseBars,
        boolean intimateOpening,
        boolean orchestralCue,
        boolean drivingCue,
        boolean dialogueCue,
        ArrangementArchetype recommendedArchetype,
        RhythmProfile recommendedRhythm,
        ContourProfile recommendedContour,
        HarmonicStrategy recommendedHarmonicStrategy,
        EndingStyle recommendedEndingStyle,
        boolean climaxApexLift,
        int introEnergy,
        int buildupEnergy,
        int climaxEnergy,
        int resolutionEnergy,
        List<String> matchedThemes,
        List<String> negatedThemes,
        List<ClauseProfile> clauses,
        String semanticSummary
    ) {}

    private static final Pattern CLAUSE_SPLIT_PATTERN = Pattern.compile(
        "(?i)(?:\\s*(?:->|[.;]|\\bthen\\b|\\buntil\\b|\\bbefore\\b|\\bafter\\b|\\bwhile\\b|\\bgradually\\b|\\bslowly\\s+(?:becomes?|turns?\\s+into|erupts?\\s+into|grows?\\s+into|fades?\\s+into)\\b|\\berupts?\\s+into\\b|\\bturns?\\s+into\\b|\\bgrows?\\s+into\\b|\\bfades?\\s+into\\b|\\bbuilds?\\s+into\\b|\\bbecomes?\\b)\\s*)"
    );

    private static final Set<String> NEGATION_TRIGGERS = Set.of(
        "not", "no", "without", "never", "lacking", "lack", "free", "void", "avoid", "absent", "zero", "neither", "nor"
    );

    private static final Set<String> CONTRAST_RESET_TOKENS = Set.of(
        "but", "yet", "however", "though", "although", "instead"
    );

    private static final Set<String> INTENSIFIERS = Set.of(
        "very", "deeply", "utterly", "relentless", "relentlessly", "urgent", "urgently",
        "massive", "overwhelming", "colossal", "pure", "suddenly", "explosive", "intense", "fierce"
    );

    private static final Map<String, ScaleOption> SCALE_CATALOG = buildScaleCatalog();

    private static final Map<String, List<String>> MOOD_KEYWORDS = Map.of(
        "SAD", List.of("sad", "grief", "loss", "lonely", "solitude", "cry", "tears", "funeral", "farewell", "goodbye", "mourning", "melancholy", "tragic", "tragedy", "heartbreak", "winter", "rain", "sorrow", "sorrowful", "desolate", "bereft", "weeping", "aching"),
        "ROMANTIC", List.of("love", "romantic", "embrace", "kiss", "tender", "wedding", "sunset", "gentle", "warm", "affection", "passion", "intimate", "beloved", "rose", "heart", "lullaby", "cradle", "serenade"),
        "DARK", List.of("dark", "darkness", "shadow", "betrayal", "ominous", "storm", "abyss", "suspenseful", "dungeon", "creep", "fear", "noir", "tension", "tense", "cursed", "ritual", "dread", "sinister"),
        "THRILLER", List.of("thriller", "paranoia", "suspicion", "watching", "following", "stalk", "stalker", "detective", "countdown", "timer", "trapped", "ticking", "intruder", "footsteps", "behind them", "suspense"),
        "HORROR", List.of("horror", "haunted", "mansion", "ghost", "supernatural", "whisper", "creak", "unnatural", "should not exist", "nightmare", "terror", "terrifying", "demon", "possession", "silhouette"),
        "HOPEFUL", List.of("hope", "hopeful", "dawn", "sunrise", "rebirth", "journey", "horizon", "freedom", "soar", "fly", "miracle", "light", "healing", "peace", "peaceful", "awaken", "wonder", "magic", "space", "radiant", "bloom"),
        "EPIC", List.of("epic", "battle", "war", "hero", "heroic", "triumph", "victory", "trailer", "clash", "titan", "army", "kingdom", "glory", "chase", "pursuit", "climactic", "thunder", "colossal", "erupts", "conquest", "rebellion", "urgent", "relentless"),
        "EMOTIONAL", List.of("emotional", "memory", "memories", "nostalgia", "letter", "dream", "reflection", "bittersweet", "cinema", "drama", "story", "soul", "stillness", "fragile", "quiet", "aftermath")
    );

    private static final Map<String, List<String>> SCALE_KEYWORDS = buildScaleKeywords();

    private static final List<String> SLOW_KEYWORDS = List.of(
        "slow", "slowly", "still", "quiet", "whisper", "calm", "gentle", "adagio", "glacial", "sleeping", "linger", "soft", "silence", "alone", "farewell", "lullaby", "peaceful"
    );

    private static final List<String> FAST_KEYWORDS = List.of(
        "fast", "chase", "run", "running", "urgent", "ticking", "clock", "battle", "war", "attack", "pursuit", "gallop", "rush", "panic", "storm", "intense", "race", "relentless", "driving", "frantic", "sprint"
    );

    private static final List<String> INTIMATE_KEYWORDS = List.of(
        "intimate", "solo", "chamber", "whisper", "fragile", "close", "small", "bedroom", "letter", "music box", "minimal", "sparse", "quiet", "lonely", "lullaby", "opening"
    );

    private static final List<String> ORCHESTRAL_KEYWORDS = List.of(
        "orchestra", "orchestral", "symphonic", "vast", "cathedral", "trailer", "army", "sweeping", "grand", "mountain", "ocean", "cinematic", "epic", "huge", "towering", "victory", "triumph"
    );

    private static final List<String> DIALOGUE_KEYWORDS = List.of(
        "dialogue", "conversation", "duet", "echo", "answer", "answering", "call", "response", "debate", "trading", "exchange", "confrontation"
    );

    private static final int MAX_CACHE_ENTRIES = 64;
    private final Map<String, SemanticAnalysis> analysisCache = Collections.synchronizedMap(
        new LinkedHashMap<>(MAX_CACHE_ENTRIES, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, SemanticAnalysis> eldest) {
                return size() > MAX_CACHE_ENTRIES;
            }
        }
    );

    public SemanticAnalysis analyze(SceneBriefRequest req) {
        String rawScene = req.sceneDescription().trim();
        String cacheKey = buildCacheKey(rawScene, req);
        SemanticAnalysis cached = analysisCache.get(cacheKey);
        if (cached != null) {
            return cached;
        }
        SemanticAnalysis computed = computeAnalysis(rawScene, req);
        analysisCache.put(cacheKey, computed);
        return computed;
    }

    public ScaleOption scaleById(String id) {
        return SCALE_CATALOG.getOrDefault(id, SCALE_CATALOG.get("ENGINE_DEFAULT"));
    }

    public List<String> supportedCatalogIds() {
        return List.copyOf(SCALE_CATALOG.keySet());
    }

    private SemanticAnalysis computeAnalysis(String rawScene, SceneBriefRequest req) {
        String lower = rawScene.toLowerCase(Locale.ROOT);
        List<String> rawClauses = splitIntoClauses(rawScene);

        LinkedHashSet<String> positiveThemes = new LinkedHashSet<>();
        LinkedHashSet<String> negatedThemes = new LinkedHashSet<>();

        Map<String, Integer> globalMoodScores = new LinkedHashMap<>();
        for (String m : List.of("SAD", "DARK", "THRILLER", "HORROR", "HOPEFUL", "ROMANTIC", "EPIC", "EMOTIONAL")) {
            globalMoodScores.put(m, 0);
        }

        int totalSlow = 0;
        int totalFast = 0;
        int totalIntimate = 0;
        int totalOrch = 0;
        int totalDialogue = 0;
        int negAggressiveCount = 0;

        List<ClauseProfile> clauseProfiles = new ArrayList<>(rawClauses.size());

        for (int cIdx = 0; cIdx < rawClauses.size(); cIdx++) {
            String clauseText = rawClauses.get(cIdx);
            List<TokenFlag> tokens = tokenizeWithNegation(clauseText);

            Map<String, Integer> clauseMood = new LinkedHashMap<>();
            for (String m : globalMoodScores.keySet()) clauseMood.put(m, 0);

            int arousal = 0;
            int calm = 0;
            int darkness = 0;
            int hopeful = 0;
            int tension = 0;
            boolean hasEsc = false;
            boolean hasDesc = false;

            for (TokenFlag tf : tokens) {
                int weight = tf.intensified ? 3 : 2;
                String w = tf.word;

                if (tf.negated) {
                    if (isKnownMoodOrStyleTerm(w)) {
                        negatedThemes.add(w);
                    }
                    if (MOOD_KEYWORDS.get("DARK").contains(w) || MOOD_KEYWORDS.get("EPIC").contains(w) || FAST_KEYWORDS.contains(w)) {
                        negAggressiveCount++;
                    }
                    continue;
                }

                for (var entry : MOOD_KEYWORDS.entrySet()) {
                    if (entry.getValue().contains(w)) {
                        int clauseBias = (cIdx == rawClauses.size() - 1 && rawClauses.size() > 1) ? weight + 1 : weight;
                        clauseMood.merge(entry.getKey(), clauseBias, Integer::sum);
                        globalMoodScores.merge(entry.getKey(), clauseBias, Integer::sum);
                        positiveThemes.add(w);
                    }
                }
                if (SLOW_KEYWORDS.contains(w)) {
                    totalSlow++;
                    calm += 2;
                    positiveThemes.add(w);
                }
                if (FAST_KEYWORDS.contains(w)) {
                    totalFast++;
                    arousal += tf.intensified ? 3 : 2;
                    positiveThemes.add(w);
                }
                if (INTIMATE_KEYWORDS.contains(w)) {
                    totalIntimate++;
                    calm += 1;
                    positiveThemes.add(w);
                }
                if (ORCHESTRAL_KEYWORDS.contains(w)) {
                    totalOrch++;
                    arousal += 2;
                    positiveThemes.add(w);
                }
                if (DIALOGUE_KEYWORDS.contains(w)) {
                    totalDialogue++;
                    positiveThemes.add(w);
                }

                if ("dark".equals(w) || "darkness".equals(w) || "ominous".equals(w) || "tragic".equals(w) || "tragedy".equals(w)) {
                    darkness += 2;
                }
                if ("tension".equals(w) || "suspense".equals(w) || "suspenseful".equals(w) || "tense".equals(w) || "unresolved".equals(w)) {
                    tension += 2;
                }
                if ("heroic".equals(w) || "victory".equals(w) || "triumph".equals(w) || "hope".equals(w) || "hopeful".equals(w) || "radiant".equals(w)) {
                    hopeful += 2;
                }
                if ("erupts".equals(w) || "victory".equals(w) || "climax".equals(w) || "soar".equals(w) || "surge".equals(w)) {
                    hasEsc = true;
                }
                if ("tragic".equals(w) || "tragedy".equals(w) || "farewell".equals(w) || "loss".equals(w) || "grief".equals(w) || "fades".equals(w)) {
                    hasDesc = true;
                }
            }

            // Phrase multi-word check using sub-segment negation scope
            PhraseOutcome musicBox = analyzeTermInSegments(splitContrastSegments(clauseText), "music box");
            if (musicBox.hasPositive) {
                totalIntimate++;
                positiveThemes.add("music box");
            } else if (musicBox.hasNegated) {
                negatedThemes.add("music box");
            }

            String domClauseMood = clauseMood.entrySet().stream()
                .max(Map.Entry.comparingByValue())
                .filter(e -> e.getValue() > 0)
                .map(Map.Entry::getKey)
                .orElse("EMOTIONAL");

            clauseProfiles.add(new ClauseProfile(
                clauseText, domClauseMood, arousal, calm, darkness, hopeful, tension, hasEsc, hasDesc
            ));
        }

        // Rank global moods (applying small boost to gentle moods when aggressive words are explicitly negated)
        if (negAggressiveCount > 0 && globalMoodScores.get("EPIC") == 0 && globalMoodScores.get("DARK") == 0) {
            if (globalMoodScores.get("ROMANTIC") > 0 || globalMoodScores.get("HOPEFUL") > 0) {
                globalMoodScores.merge("ROMANTIC", 1, Integer::sum);
            } else {
                globalMoodScores.merge("EMOTIONAL", 1, Integer::sum);
            }
        }

        List<Map.Entry<String, Integer>> rankedMoods = globalMoodScores.entrySet().stream()
            .sorted((a, b) -> Integer.compare(b.getValue(), a.getValue()))
            .toList();

        String detectedMood = rankedMoods.get(0).getValue() > 0 ? rankedMoods.get(0).getKey() : "EMOTIONAL";
        String secondaryMood = (rankedMoods.size() > 1 && rankedMoods.get(1).getValue() > 0)
            ? rankedMoods.get(1).getKey()
            : complementaryMood(detectedMood);

        ClauseProfile openClause = clauseProfiles.get(0);
        ClauseProfile closeClause = clauseProfiles.get(clauseProfiles.size() - 1);
        String openingMood = openClause.dominantMood();
        String closingMood = closeClause.dominantMood();

        boolean hasEscalationTransition = clauseProfiles.size() >= 2
            && (openClause.calmScore() > openClause.arousalScore() || "SAD".equals(openingMood) || "EMOTIONAL".equals(openingMood))
            && (closeClause.arousalScore() > 0 || closeClause.hopefulScore() > 0 || closeClause.hasEscalationCue() || "EPIC".equals(closingMood));

        boolean hasTragicTransition = clauseProfiles.size() >= 2
            && ("HOPEFUL".equals(openingMood) || "ROMANTIC".equals(openingMood) || openClause.calmScore() > 0)
            && ("SAD".equals(closingMood) || "DARK".equals(closingMood) || closeClause.hasDescentCue());

        boolean hasTransition = hasEscalationTransition || hasTragicTransition
            || (clauseProfiles.size() >= 2 && !openingMood.equals(closingMood));

        if (hasTragicTransition && !"SAD".equals(detectedMood) && globalMoodScores.get("SAD") >= globalMoodScores.get("HOPEFUL")) {
            detectedMood = "SAD";
        }
        if (req.preferredMood() != null && !req.preferredMood().isBlank()) {
            String upper = req.preferredMood().trim().toUpperCase(Locale.ROOT);
            if (CinematicEngineCore.SUPPORTED_MOODS.contains(upper)) {
                detectedMood = upper;
                if (secondaryMood.equals(detectedMood)) {
                    secondaryMood = complementaryMood(detectedMood);
                }
            }
        }

        // Scan scale keywords with sub-segment negation scope (both single words and multi-word phrases)
        List<String> allSegments = new ArrayList<>();
        for (String clauseText : rawClauses) {
            allSegments.addAll(splitContrastSegments(clauseText));
        }
        Map<String, Boolean> scaleTermPositive = new HashMap<>();
        for (List<String> kwList : SCALE_KEYWORDS.values()) {
            for (String kw : kwList) {
                if (scaleTermPositive.containsKey(kw)) continue;
                PhraseOutcome po = analyzeTermInSegments(allSegments, kw);
                if (po.hasNegated) {
                    negatedThemes.add(kw);
                }
                scaleTermPositive.put(kw, po.hasPositive);
            }
        }

        // Preserve user custom notes cleanly without inventing CUSTOM pools
        boolean customNotesPreserved = false;
        boolean explicitScaleSelected = false;
        ScaleOption primaryScale = null;
        if (req.preferredCustomNotes() != null && !req.preferredCustomNotes().isBlank()) {
            String[] parsedCustom = req.preferredCustomNotes().trim().split("[\\s,]+");
            if (parsedCustom.length == 12) {
                customNotesPreserved = true;
                explicitScaleSelected = true;
                String normPool = String.join(" ", Arrays.stream(parsedCustom).map(String::trim).toList());
                primaryScale = new ScaleOption(
                    "CUSTOM", ScaleType.CUSTOM, parsedCustom[0].trim(), "Custom Mode",
                    normPool, "User-supplied custom tonal collection", "User-preserved pitch pool chords",
                    "Resolves to user tonic " + parsedCustom[0].trim()
                );
            }
        }
        if (primaryScale == null) {
            if (req.preferredScalePreset() != null && !req.preferredScalePreset().isBlank()
                    && !"AUTO".equalsIgnoreCase(req.preferredScalePreset().trim())) {
                explicitScaleSelected = true;
            }
            primaryScale = detectScale(detectedMood, positiveThemes, scaleTermPositive, req.preferredScalePreset());
        }

        int baseBpm = switch (detectedMood) {
            case "SAD" -> 66;
            case "ROMANTIC" -> 74;
            case "EMOTIONAL" -> 80;
            case "HOPEFUL" -> 92;
            case "DARK" -> 84;
            case "THRILLER" -> 88;
            case "HORROR" -> 60;
            case "EPIC" -> 114;
            default -> 82;
        };
        if (hasEscalationTransition) {
            baseBpm = Math.max(baseBpm - 10, 92); // balanced pacing bridging quiet intro to heroic peak
        }
        baseBpm += (totalFast * 10) - (totalSlow * 8);
        baseBpm = clamp(baseBpm, 48, 156);
        if (req.preferredBpm() != null) {
            baseBpm = clamp(req.preferredBpm(), 30, 240);
        }

        int baseBars = 8;
        if (containsWord(lower, "short") || containsWord(lower, "sting") || containsWord(lower, "brief")) {
            baseBars = 6;
        } else if (hasTransition || containsWord(lower, "extended") || containsWord(lower, "suite")
                || containsWord(lower, "long") || containsWord(lower, "climax")) {
            baseBars = 12;
        }
        if (req.preferredBars() != null) {
            baseBars = clamp(req.preferredBars(), 4, 32);
        }

        boolean intimateOpening = (totalIntimate > 0 && totalOrch == 0) || hasEscalationTransition || negAggressiveCount >= 2;
        boolean drivingCue = (totalFast > 0 || ("EPIC".equals(detectedMood) && totalSlow == 0 && totalIntimate == 0));
        boolean orchestralCue = totalOrch > 0 || hasEscalationTransition;
        boolean dialogueCue = totalDialogue > 0;

        ArrangementArchetype recArch;
        if (dialogueCue) {
            recArch = ArrangementArchetype.CALL_AND_RESPONSE;
        } else if (drivingCue && !intimateOpening) {
            recArch = ArrangementArchetype.DRIVING_OSTINATO;
        } else if (hasEscalationTransition || (totalIntimate > 0 && orchestralCue)) {
            recArch = ArrangementArchetype.INTIMATE_SOLO_BUILD;
        } else if (totalIntimate > 0 || "SAD".equals(detectedMood) || "ROMANTIC".equals(detectedMood)) {
            recArch = ArrangementArchetype.INTIMATE_SOLO_BUILD;
        } else if ("DARK".equals(detectedMood) && !drivingCue) {
            recArch = ArrangementArchetype.AMBIENT_DRIFT;
        } else if (orchestralCue || "EPIC".equals(detectedMood)) {
            recArch = ArrangementArchetype.SYMPHONIC_SWELL;
        } else {
            recArch = ArrangementArchetype.SYMPHONIC_SWELL;
        }

        RhythmProfile recRhythm;
        if (drivingCue) {
            recRhythm = containsWord(lower, "syncopated") || containsWord(lower, "suspense")
                ? RhythmProfile.SYNCOPATED : RhythmProfile.DRIVING;
        } else if (totalSlow > 0 && ("DARK".equals(detectedMood) || closeClause.tensionScore() > 0)) {
            recRhythm = RhythmProfile.SPACIOUS;
        } else if ("ROMANTIC".equals(detectedMood) || "SAD".equals(detectedMood)) {
            recRhythm = totalSlow > 0 ? RhythmProfile.SPACIOUS : RhythmProfile.LYRICAL;
        } else if (hasEscalationTransition) {
            recRhythm = RhythmProfile.FLOWING;
        } else {
            recRhythm = RhythmProfile.LYRICAL;
        }

        ContourProfile recContour;
        if (hasTragicTransition || ("SAD".equals(detectedMood) && closeClause.hasDescentCue())) {
            recContour = ContourProfile.DESCENDING;
        } else if (hasEscalationTransition) {
            recContour = ContourProfile.CLIMAX_LATE;
        } else if ("HOPEFUL".equals(detectedMood) || ("EPIC".equals(detectedMood) && closeClause.hopefulScore() > 0)) {
            recContour = ContourProfile.ASCENDING;
        } else if ("DARK".equals(detectedMood)) {
            recContour = ContourProfile.WAVE;
        } else {
            recContour = ContourProfile.ARCH;
        }

        EndingStyle recEnding = detectEndingStyle(lower, closeClause);
        if ("THRILLER".equals(detectedMood) || "HORROR".equals(detectedMood)) {
            recEnding = EndingStyle.UNRESOLVED_SUSPENSE;
        }
        HarmonicStrategy recHarmonicStrategy;
        if ("THRILLER".equals(detectedMood) || "HORROR".equals(detectedMood)) {
            recHarmonicStrategy = HarmonicStrategy.TENSE_CHROMATIC_COLOR;
        } else if (recEnding == EndingStyle.UNRESOLVED_SUSPENSE || (closeClause.tensionScore() > 0 && "DARK".equals(detectedMood))) {
            recHarmonicStrategy = HarmonicStrategy.SUSPENSE_PEDAL;
        } else if (primaryScale.scaleType() == ScaleType.PHRYGIAN || primaryScale.scaleType() == ScaleType.HARMONIC_MINOR || primaryScale.scaleType() == ScaleType.LOCRIAN) {
            recHarmonicStrategy = HarmonicStrategy.TENSE_CHROMATIC_COLOR;
        } else if (hasEscalationTransition || "EPIC".equals(detectedMood) || "HOPEFUL".equals(detectedMood)) {
            recHarmonicStrategy = HarmonicStrategy.ANTHEMIC_LIFT;
        } else if (primaryScale.scaleType() == ScaleType.DORIAN || primaryScale.scaleType() == ScaleType.LYDIAN || primaryScale.scaleType() == ScaleType.MIXOLYDIAN) {
            recHarmonicStrategy = HarmonicStrategy.MODAL_DRIFT;
        } else {
            recHarmonicStrategy = HarmonicStrategy.TONAL_FOUNDATION;
        }

        boolean climaxApexLift = !intimateOpening || hasEscalationTransition || orchestralCue || drivingCue;
        int introEnergy = intimateOpening ? 26 : (drivingCue ? 48 : 34);
        int buildupEnergy = hasEscalationTransition ? 68 : (drivingCue ? 78 : 64);
        int climaxEnergy = (orchestralCue || drivingCue || hasEscalationTransition) ? 95 : (intimateOpening ? 78 : 88);
        int resolutionEnergy = (recEnding == EndingStyle.UNRESOLVED_SUSPENSE)
            ? 46
            : (hasTragicTransition ? 24 : (hasEscalationTransition && closeClause.hopefulScore() > 0 ? 54 : 34));

        if (positiveThemes.isEmpty()) {
            positiveThemes.add("cinematic underscore");
            positiveThemes.add(detectedMood.toLowerCase(Locale.ROOT));
        }

        String summary = String.format(Locale.ROOT,
            "Clauses=%d, Transition=%s (%s->%s), Scale=%s, Arch=%s, Rhythm=%s, Contour=%s, Harmony=%s, Ending=%s",
            clauseProfiles.size(), hasTransition, openingMood, closingMood,
            primaryScale.scaleType().name(), recArch.name(), recRhythm.name(), recContour.name(),
            recHarmonicStrategy.name(), recEnding.name()
        );

        return new SemanticAnalysis(
            detectedMood,
            secondaryMood,
            openingMood,
            closingMood,
            hasTransition,
            customNotesPreserved,
            explicitScaleSelected,
            primaryScale,
            baseBpm,
            baseBars,
            intimateOpening,
            orchestralCue,
            drivingCue,
            dialogueCue,
            recArch,
            recRhythm,
            recContour,
            recHarmonicStrategy,
            recEnding,
            climaxApexLift,
            introEnergy,
            buildupEnergy,
            climaxEnergy,
            resolutionEnergy,
            new ArrayList<>(positiveThemes).subList(0, Math.min(6, positiveThemes.size())),
            new ArrayList<>(negatedThemes),
            List.copyOf(clauseProfiles),
            summary
        );
    }

    private EndingStyle detectEndingStyle(String lower, ClauseProfile closeClause) {
        if (lower.contains("unresolved") || lower.contains("cliffhanger") || lower.contains("open ending")
                || lower.contains("left hanging") || lower.contains("unanswered") || lower.contains("without resolution")) {
            return EndingStyle.UNRESOLVED_SUSPENSE;
        }
        if (lower.contains("warm resolution") || lower.contains("peaceful closure") || lower.contains("plagal")
                || closeClause.hopefulScore() > 0) {
            return EndingStyle.PLAGAL_WARM;
        }
        return EndingStyle.AUTHENTIC_RESOLVE;
    }

    private ScaleOption detectScale(
            String mood,
            Set<String> positiveThemes,
            Map<String, Boolean> scaleTermPositive,
            String preferredPreset) {

        if (preferredPreset != null && !preferredPreset.isBlank()
                && !"AUTO".equalsIgnoreCase(preferredPreset.trim())) {
            String p = preferredPreset.trim().toUpperCase(Locale.ROOT);
            for (ScaleOption opt : SCALE_CATALOG.values()) {
                if (opt.id().equals(p)
                        || opt.scaleType().name().equals(p)
                        || opt.scaleName().equalsIgnoreCase(p)) {
                    return opt;
                }
            }
            for (ScaleOption opt : SCALE_CATALOG.values()) {
                if (opt.scaleName().toUpperCase(Locale.ROOT).contains(p)) {
                    return opt;
                }
            }
        }

        String bestKey = null;
        int bestScore = 0;
        for (var entry : SCALE_KEYWORDS.entrySet()) {
            int score = 0;
            for (String kw : entry.getValue()) {
                if (Boolean.TRUE.equals(scaleTermPositive.get(kw))) {
                    score += kw.contains(" ") ? 3 : 2;
                    positiveThemes.add(kw);
                }
            }
            if (score > bestScore) {
                bestScore = score;
                bestKey = entry.getKey();
            }
        }
        if (bestKey != null) {
            return SCALE_CATALOG.get(bestKey);
        }

        return switch (mood) {
            case "SAD" -> SCALE_CATALOG.get("A_MINOR");
            case "DARK" -> SCALE_CATALOG.get("C_SHARP_PHRYGIAN");
            case "THRILLER" -> SCALE_CATALOG.get("A_HARMONIC_MINOR");
            case "HORROR" -> SCALE_CATALOG.get("C_SHARP_PHRYGIAN");
            case "HOPEFUL" -> SCALE_CATALOG.get("F_LYDIAN");
            case "ROMANTIC" -> SCALE_CATALOG.get("C_MAJOR_PENTATONIC");
            case "EPIC" -> SCALE_CATALOG.get("D_DORIAN");
            default -> SCALE_CATALOG.get("D_DORIAN");
        };
    }

    private static List<String> splitIntoClauses(String text) {
        String[] parts = CLAUSE_SPLIT_PATTERN.split(text.trim());
        List<String> out = new ArrayList<>();
        for (String p : parts) {
            String t = p.trim();
            if (!t.isBlank()) out.add(t);
        }
        if (out.isEmpty()) out.add(text.trim());
        return out;
    }

    private record TokenFlag(String word, boolean negated, boolean intensified) {}

    private static List<TokenFlag> tokenizeWithNegation(String clauseText) {
        List<TokenFlag> out = new ArrayList<>();
        Matcher m = Pattern.compile("[a-zA-Z']+|[.,;!]").matcher(clauseText.toLowerCase(Locale.ROOT));
        boolean inNegation = false;
        int negTokensLeft = 0;
        boolean intensifyNext = false;

        while (m.find()) {
            String tok = m.group();
            if (";".equals(tok) || ".".equals(tok) || "!".equals(tok)) {
                inNegation = false;
                negTokensLeft = 0;
                intensifyNext = false;
                continue;
            }
            if (",".equals(tok)) {
                // Commas inside a negated list ("without darkness, battle or tension") preserve negation
                if (!inNegation) intensifyNext = false;
                continue;
            }
            if (CONTRAST_RESET_TOKENS.contains(tok)) {
                inNegation = false;
                negTokensLeft = 0;
                intensifyNext = false;
                continue;
            }
            if (NEGATION_TRIGGERS.contains(tok)) {
                inNegation = true;
                negTokensLeft = 6;
                intensifyNext = false;
                continue;
            }
            if ("or".equals(tok) || "and".equals(tok) || "the".equals(tok) || "a".equals(tok) || "an".equals(tok) || "of".equals(tok)) {
                continue;
            }
            if (INTENSIFIERS.contains(tok)) {
                intensifyNext = true;
            }
            out.add(new TokenFlag(tok, inNegation && negTokensLeft > 0, intensifyNext));
            if (inNegation) {
                negTokensLeft--;
                if (negTokensLeft <= 0) inNegation = false;
            }
            if (!INTENSIFIERS.contains(tok)) {
                intensifyNext = false;
            }
        }
        return out;
    }

    private record PhraseOutcome(boolean hasPositive, boolean hasNegated) {}

    private static List<String> splitContrastSegments(String clauseText) {
        String[] parts = clauseText.toLowerCase(Locale.ROOT)
            .split("[.;!?]+|\\b(?:but|yet|however|though|although|instead)\\b");
        List<String> out = new ArrayList<>();
        for (String p : parts) {
            String t = p.trim();
            if (!t.isBlank()) out.add(t);
        }
        return out;
    }

    private static PhraseOutcome analyzeTermInSegments(List<String> segments, String term) {
        boolean pos = false;
        boolean neg = false;
        for (String seg : segments) {
            int idx = seg.indexOf(term);
            while (idx >= 0) {
                boolean leftOk = idx == 0 || !Character.isLetterOrDigit(seg.charAt(idx - 1));
                int end = idx + term.length();
                boolean rightOk = end >= seg.length() || !Character.isLetterOrDigit(seg.charAt(end));
                if (leftOk && rightOk) {
                    if (isPhraseNegatedInPrefix(seg.substring(0, idx))) {
                        neg = true;
                    } else {
                        pos = true;
                    }
                }
                idx = seg.indexOf(term, idx + 1);
            }
        }
        return new PhraseOutcome(pos, neg);
    }

    private static boolean isPhraseNegatedInPrefix(String prefixLower) {
        Matcher m = Pattern.compile("[a-zA-Z']+").matcher(prefixLower);
        List<String> nonStopWords = new ArrayList<>();
        while (m.find()) {
            String tok = m.group();
            if ("or".equals(tok) || "and".equals(tok) || "the".equals(tok)
                    || "a".equals(tok) || "an".equals(tok) || "of".equals(tok)
                    || "by".equals(tok) || "with".equals(tok) || "in".equals(tok)) {
                continue;
            }
            nonStopWords.add(tok);
        }
        int start = Math.max(0, nonStopWords.size() - 6);
        for (int i = nonStopWords.size() - 1; i >= start; i--) {
            if (NEGATION_TRIGGERS.contains(nonStopWords.get(i))) {
                return true;
            }
        }
        return false;
    }

    private static boolean isKnownMoodOrStyleTerm(String word) {
        for (List<String> list : MOOD_KEYWORDS.values()) {
            if (list.contains(word)) return true;
        }
        for (List<String> list : SCALE_KEYWORDS.values()) {
            if (list.contains(word)) return true;
        }
        return FAST_KEYWORDS.contains(word) || SLOW_KEYWORDS.contains(word) || ORCHESTRAL_KEYWORDS.contains(word);
    }

    private static boolean containsWord(String lowerText, String keyword) {
        if (keyword.contains(" ")) {
            return lowerText.contains(keyword);
        }
        int idx = lowerText.indexOf(keyword);
        while (idx >= 0) {
            boolean leftOk = idx == 0 || !Character.isLetterOrDigit(lowerText.charAt(idx - 1));
            int end = idx + keyword.length();
            boolean rightOk = end >= lowerText.length() || !Character.isLetterOrDigit(lowerText.charAt(end));
            if (leftOk && rightOk) return true;
            idx = lowerText.indexOf(keyword, idx + 1);
        }
        return false;
    }

    private String complementaryMood(String mood) {
        return switch (mood) {
            case "SAD" -> "EMOTIONAL";
            case "DARK" -> "EPIC";
            case "THRILLER" -> "DARK";
            case "HORROR" -> "THRILLER";
            case "EPIC" -> "HOPEFUL";
            case "HOPEFUL" -> "ROMANTIC";
            case "ROMANTIC" -> "EMOTIONAL";
            default -> "HOPEFUL";
        };
    }

    private String buildCacheKey(String scene, SceneBriefRequest req) {
        return scene + "|" + Objects.toString(req.preferredMood(), "")
            + "|" + Objects.toString(req.preferredBpm(), "")
            + "|" + Objects.toString(req.preferredBars(), "")
            + "|" + Objects.toString(req.preferredScalePreset(), "")
            + "|" + Objects.toString(req.preferredCustomNotes(), "");
    }

    private static int clamp(int n, int min, int max) {
        return Math.max(min, Math.min(max, n));
    }

    private static Map<String, ScaleOption> buildScaleCatalog() {
        Map<String, ScaleOption> map = new LinkedHashMap<>();
        map.put("ENGINE_DEFAULT", new ScaleOption(
            "ENGINE_DEFAULT", ScaleType.MAJOR_HEXATONIC, "C", "Major Hexatonic", "C D E G A B C D E G A B",
            "Open, resonant cinematic space without harsh tritone tension",
            "I – V – vi – iii open progressions with warm sus4 color",
            "Warm authentic or plagal resolution to C"
        ));
        map.put("C_MAJOR", new ScaleOption(
            "C_MAJOR", ScaleType.MAJOR, "C", "Major (Ionian)", "C D E F G A B C D E F G",
            "Clear, uplifting, and emotionally direct major tonality",
            "I – V – vi – IV and I – IV – V – I cinematic phrasing",
            "Strong dominant V -> I tonic closure"
        ));
        map.put("A_MINOR", new ScaleOption(
            "A_MINOR", ScaleType.NATURAL_MINOR, "A", "Natural Minor (Aeolian)", "A B C D E F G A B C D E",
            "Lyrical melancholy, gravity, and poignant dramatic depth",
            "i – VI – III – VII and i – iv – v – i emotional progressions",
            "Modal VII -> i or v -> i resolution to Am"
        ));
        map.put("A_HARMONIC_MINOR", new ScaleOption(
            "A_HARMONIC_MINOR", ScaleType.HARMONIC_MINOR, "A", "Harmonic Minor", "A B C D E F G# A B C D E",
            "Dramatic classical tragedy, sharp leading-tone pull, and gothic grandeur",
            "i – VI – ii° – V and i – iv – V – i cadential tension",
            "Strong harmonic minor V (E) -> Am tonic closure"
        ));
        map.put("A_MELODIC_MINOR", new ScaleOption(
            "A_MELODIC_MINOR", ScaleType.MELODIC_MINOR, "A", "Melodic Minor", "A B C D E F# G# A B C D E",
            "Sophisticated psychological suspense, bittersweet noir, and lucid tension",
            "i – ii – IV – V and i – V – IV – i asymmetric noir progressions",
            "Rising melodic leading tone V -> Am tonic resolution"
        ));
        map.put("D_DORIAN", new ScaleOption(
            "D_DORIAN", ScaleType.DORIAN, "D", "Dorian", "D E F G A B C D E F G A",
            "Bittersweet nobility, mystery, and warm major IV inflection over minor i",
            "i – IV – VII – i and i – III – IV – v cinematic modal cycles",
            "Dorian IV/VII -> Dm tonic resolution"
        ));
        map.put("C_SHARP_PHRYGIAN", new ScaleOption(
            "C_SHARP_PHRYGIAN", ScaleType.PHRYGIAN, "C#", "Phrygian", "C# D E F# G# A B C# D E F# G#",
            "Dark exotic tension, ancient ritual weight, and ominous bII pull",
            "i – II – vii – i and i – VI – II – i Neapolitan-colored motion",
            "Phrygian bII (D) -> C#m tonic cadence"
        ));
        map.put("F_LYDIAN", new ScaleOption(
            "F_LYDIAN", ScaleType.LYDIAN, "F", "Lydian", "F G A B C D E F G A B C",
            "Luminous wonder, cosmic floating lift, and #4 fantasy shimmer",
            "I – II – vii – I and I – vi – II – V Lydian harmonic lift",
            "Lydian II/V -> F major resolution"
        ));
        map.put("G_MIXOLYDIAN", new ScaleOption(
            "G_MIXOLYDIAN", ScaleType.MIXOLYDIAN, "G", "Mixolydian", "G A B C D E F G A B C D",
            "Grounded frontier spirit, rugged adventure, and heroic bVII drive",
            "I – VII – IV – I and I – v – VII – IV open anthem motion",
            "Mixolydian bVII -> G major arrival"
        ));
        map.put("B_LOCRIAN", new ScaleOption(
            "B_LOCRIAN", ScaleType.LOCRIAN, "B", "Locrian", "B C D E F G A B C D E F",
            "Unsettled dread, dissonant abyssal tension, and unstable diminished ground",
            "i° – II – VI – iv unstable suspense progressions",
            "Tense modal gravity toward B diminished/suspended stasis"
        ));
        map.put("C_MAJOR_PENTATONIC", new ScaleOption(
            "C_MAJOR_PENTATONIC", ScaleType.MAJOR_PENTATONIC, "C", "Major Pentatonic", "C D E G A C D E G A C D",
            "Pure pastoral clarity, tender folk serenity, and semitone-free warmth",
            "I – vi – Vsus4 – I open pentatonic accompaniment",
            "Gentle open cadence to C"
        ));
        map.put("F_SHARP_MINOR_PENTATONIC", new ScaleOption(
            "F_SHARP_MINOR_PENTATONIC", ScaleType.MINOR_PENTATONIC, "F#", "Minor Pentatonic", "F# A B C# E F# A B C# E F# A",
            "Stoic introspection, blues-inflected solitude, and stripped-back desolation",
            "i – III – IV – VII spacious pentatonic harmonic frame",
            "Quiet modal settling to F#m"
        ));
        return Collections.unmodifiableMap(map);
    }

    private static Map<String, List<String>> buildScaleKeywords() {
        Map<String, List<String>> m = new LinkedHashMap<>();
        m.put("C_SHARP_PHRYGIAN", List.of("desert", "ancient", "ritual", "temple", "sand", "middle east", "ominous", "cursed", "assassin", "crypt", "dune", "threat", "predator"));
        m.put("F_LYDIAN", List.of("space", "cosmic", "stars", "galaxy", "magic", "fantasy", "wonder", "ethereal", "aurora", "floating", "sky", "flight", "alien", "miracle"));
        m.put("A_HARMONIC_MINOR", List.of("gothic", "baroque", "betrayal", "cathedral", "operatic", "vengeance", "tragic fate", "doom", "castle"));
        m.put("A_MELODIC_MINOR", List.of("noir", "psychological", "investigative", "detective", "twisted", "paradox", "ambiguous"));
        m.put("B_LOCRIAN", List.of("abyss", "claustrophobic", "nightmare", "dissolving", "unsettled dread", "void", "chaos"));
        m.put("G_MIXOLYDIAN", List.of("adventure", "frontier", "march", "rebellion", "cavalry", "road", "spirited", "voyage", "expedition"));
        m.put("D_DORIAN", List.of("rain", "forest", "medieval", "quest", "noble", "knight", "mist", "fog", "city night", "wanderer", "mystery"));
        m.put("A_MINOR", List.of("grief", "tragedy", "tragic", "funeral", "winter", "farewell", "sorrow", "loss", "heartbreak", "lonely", "grave", "ashes", "ruin"));
        m.put("C_MAJOR_PENTATONIC", List.of("pastoral", "village", "lullaby", "meadow", "cradle", "innocence", "gentle morning", "tranquil"));
        m.put("F_SHARP_MINOR_PENTATONIC", List.of("desolate", "lone", "solitary", "dust", "ash", "wander", "bleak"));
        m.put("C_MAJOR", List.of("sunrise", "celebration", "childhood", "wedding", "joy", "bright", "homecoming", "victory"));
        m.put("ENGINE_DEFAULT", List.of("horizon", "landscape", "memory", "calm", "open", "ocean", "reflection"));
        return Collections.unmodifiableMap(m);
    }
}
