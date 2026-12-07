package com.cinematic.bgm.engine;

import com.cinematic.bgm.dto.CompositionDtos.*;
import com.cinematic.bgm.engine.CinematicEngineCore.*;
import com.cinematic.bgm.engine.MotifSentenceEngine.BarPlan;

import java.util.*;

/**
 * Deterministic Phase 6.3 musical identity, near-duplicate, variation-labeling,
 * and multi-candidate comparison analyzer.
 */
public final class CompositionIdentityAnalyzer {

    public static final double NEAR_DUPLICATE_THRESHOLD = 0.87;
    public static final double CLOSE_SIMILARITY_THRESHOLD = 0.72;

    private static final String[] TRACK_ORDER = {"piano", "strings", "cello", "pad", "bass"};
    private static final Map<String, String> TRACK_DISPLAY = Map.of(
        "piano", "Piano",
        "strings", "Strings",
        "cello", "Cello",
        "pad", "Pad",
        "bass", "Bass"
    );

    private CompositionIdentityAnalyzer() {}

    public static final class FeatureProfile {
        public final int[] contourCodes;
        public final int[] motifContourCodes;
        public final int[] barDensities;
        public final int[] eighthsHistogram;
        public final int[] chordDegrees;
        public final String[] chordQualities;
        public final int[] transformCodes;
        public final int[] sectionEnergies;
        public final int trackMask;
        public final String archetype;
        public final int stringsEntryBar;
        public final String orchModesKey;

        public FeatureProfile(
                int[] contourCodes,
                int[] motifContourCodes,
                int[] barDensities,
                int[] eighthsHistogram,
                int[] chordDegrees,
                String[] chordQualities,
                int[] transformCodes,
                int[] sectionEnergies,
                int trackMask,
                String archetype,
                int stringsEntryBar,
                String orchModesKey) {
            this.contourCodes = contourCodes;
            this.motifContourCodes = motifContourCodes;
            this.barDensities = barDensities;
            this.eighthsHistogram = eighthsHistogram;
            this.chordDegrees = chordDegrees;
            this.chordQualities = chordQualities;
            this.transformCodes = transformCodes;
            this.sectionEnergies = sectionEnergies;
            this.trackMask = trackMask;
            this.archetype = archetype != null ? archetype : "";
            this.stringsEntryBar = stringsEntryBar;
            this.orchModesKey = orchModesKey != null ? orchModesKey : "";
        }
    }

    public static FeatureProfile extractProfile(Composition comp, EngineConfig cfg) {
        List<List<NoteEvent>> bars = comp.bars != null ? comp.bars : List.of();
        int[] motifContour = computeMotifContour(comp.motif);
        ContourAndRhythm cr = extractContourAndRhythmFromBars(bars);

        int nBars = bars.size();
        int[] chordDegrees = new int[nBars];
        for (int i = 0; i < nBars; i++) {
            chordDegrees[i] = (comp.barChordDegrees != null && i < comp.barChordDegrees.size())
                ? comp.barChordDegrees.get(i)
                : 0;
        }
        String[] chordQualities = new String[nBars];
        for (int i = 0; i < nBars; i++) {
            chordQualities[i] = (comp.barChordQualities != null && i < comp.barChordQualities.size())
                ? comp.barChordQualities.get(i)
                : "MAJOR";
        }

        int[] transformCodes = new int[Math.max(1, nBars)];
        if (comp.phrasePlan != null && !comp.phrasePlan.isEmpty()) {
            transformCodes = new int[comp.phrasePlan.size()];
            for (int i = 0; i < comp.phrasePlan.size(); i++) {
                BarPlan bp = comp.phrasePlan.get(i);
                transformCodes[i] = bp != null && bp.transform() != null ? bp.transform().ordinal() + 1 : 0;
            }
        }

        int[] sectionEnergies = extractSectionEnergies(comp.sections);
        int mask = 1
            | (cfg.addStrings ? 2 : 0)
            | (cfg.addCello ? 4 : 0)
            | (cfg.addPads ? 8 : 0)
            | (cfg.addBass ? 16 : 0);
        String orchModes = safe(comp.stringsMode) + "|" + safe(comp.celloMode)
            + "|" + safe(comp.padMode) + "|" + safe(comp.bassMode)
            + "|" + safe(comp.rhythmProfile) + "|" + safe(comp.contourProfile);

        return new FeatureProfile(
            cr.contourCodes, motifContour, cr.barDensities, cr.eighthsHist,
            chordDegrees, chordQualities, transformCodes, sectionEnergies,
            mask, safe(comp.archetype), comp.stringsEntryBar, orchModes
        );
    }

    public static FeatureProfile extractProfileFromArrangement(
            ArrangementData arr,
            boolean addStrings,
            boolean addCello,
            boolean addPads,
            boolean addBass) {
        List<List<NoteEvent>> bars = arr != null && arr.bars != null ? arr.bars : List.of();
        int[] motifContour = computeMotifContour(arr != null ? arr.motifPitches : List.of());
        ContourAndRhythm cr = extractContourAndRhythmFromBars(bars);

        List<BarChordInfo> chords = arr != null && arr.chords != null ? arr.chords : List.of();
        int nBars = Math.max(bars.size(), chords.size());
        int[] chordRoots = new int[nBars];
        String[] chordQuals = new String[nBars];
        for (int i = 0; i < nBars; i++) {
            if (i < chords.size() && chords.get(i) != null) {
                BarChordInfo bc = chords.get(i);
                chordRoots[i] = (bc.pitchClasses != null && !bc.pitchClasses.isEmpty())
                    ? bc.pitchClasses.get(0)
                    : 0;
                chordQuals[i] = bc.quality != null && !bc.quality.isBlank()
                    ? bc.quality
                    : (bc.chordSymbol != null ? bc.chordSymbol : "TRIAD");
            } else {
                chordQuals[i] = "TRIAD";
            }
        }

        // Derive per-bar transform/density signature when phrasePlan is absent in saved JSON
        int[] transformProxy = new int[Math.max(1, cr.barDensities.length)];
        for (int i = 0; i < cr.barDensities.length; i++) {
            transformProxy[i] = cr.barDensities[i];
        }

        int[] sectionEnergies = extractSectionEnergies(arr != null ? arr.sections : List.of());
        int stringsEntry = 1;
        if (arr != null && arr.notes != null) {
            int earliestStrings = arr.notes.stream()
                .filter(n -> "strings".equals(n.track) && n.pitch >= 0)
                .mapToInt(n -> n.bar)
                .min().orElse(0);
            stringsEntry = earliestStrings > 0 ? earliestStrings - 1 : 99;
        }

        int mask = 1
            | (addStrings ? 2 : 0)
            | (addCello ? 4 : 0)
            | (addPads ? 8 : 0)
            | (addBass ? 16 : 0);

        String arch = arr != null && arr.archetype != null ? arr.archetype : "";
        String orch = arr != null ? (safe(arr.orchestrationSummary) + "|" + safe(arr.rhythmProfile) + "|" + safe(arr.contourProfile)) : "";

        return new FeatureProfile(
            cr.contourCodes, motifContour, cr.barDensities, cr.eighthsHist,
            chordRoots, chordQuals, transformProxy, sectionEnergies,
            mask, arch, stringsEntry, orch
        );
    }

    /**
     * Multi-dimensional similarity in [0.0, 1.0].
     * Key/scale equality alone never triggers rejection; harmonic similarity is bounded at 18%.
     */
    public static double computeSimilarity(FeatureProfile a, FeatureProfile b) {
        if (a == null || b == null) return 0.0;

        double contourSim = 0.72 * positionalMatch(a.contourCodes, b.contourCodes)
            + 0.28 * positionalMatch(a.motifContourCodes, b.motifContourCodes);
        double rhythmSim = 0.55 * vectorCosine(a.barDensities, b.barDensities)
            + 0.45 * vectorCosine(a.eighthsHistogram, b.eighthsHistogram);
        double chordSim = 0.65 * positionalMatch(a.chordDegrees, b.chordDegrees)
            + 0.35 * stringArrayMatch(a.chordQualities, b.chordQualities);
        double transformSim = positionalMatch(a.transformCodes, b.transformCodes);
        double orchSim = 0.35 * (a.archetype.equals(b.archetype) ? 1.0 : 0.0)
            + 0.25 * maskJaccard(a.trackMask, b.trackMask)
            + 0.15 * (a.stringsEntryBar == b.stringsEntryBar ? 1.0 : 0.0)
            + 0.25 * vectorCosine(a.sectionEnergies, b.sectionEnergies);

        double weighted = 0.34 * contourSim
            + 0.22 * rhythmSim
            + 0.18 * chordSim
            + 0.12 * transformSim
            + 0.14 * orchSim;
        return Math.max(0.0, Math.min(1.0, weighted));
    }

    public static String deriveVariationLabel(Composition comp) {
        String arch = safe(comp.archetype);
        String rhythm = safe(comp.rhythmProfile);
        String contour = safe(comp.contourProfile);
        String adj = switch (rhythm) {
            case "SPACIOUS" -> "Spacious";
            case "DRIVING" -> "Driven";
            case "PULSING" -> "Pulsing";
            default -> "Lyrical";
        };
        String shape = switch (contour) {
            case "ASCENDING" -> "Rising";
            case "DESCENDING" -> "Falling";
            case "WAVE" -> "Flowing";
            default -> "Arch";
        };
        String style = switch (arch) {
            case "INTIMATE_SOLO_BUILD" -> "Intimate Build";
            case "CALL_AND_RESPONSE" -> "Ensemble Dialogue";
            case "DRIVING_OSTINATO" -> "Action Pulse";
            case "AMBIENT_DRIFT" -> "Ambient Drift";
            default -> "Symphonic Swell";
        };
        return adj + " " + shape + " " + style;
    }

    public static String deriveVariationLabel(ArrangementData arr, String mood) {
        if (arr != null && arr.variationLabel != null && !arr.variationLabel.isBlank()) {
            return arr.variationLabel;
        }
        String arch = arr != null ? safe(arr.archetype) : "";
        String rhythm = arr != null ? safe(arr.rhythmProfile) : "";
        String contour = arr != null ? safe(arr.contourProfile) : "";
        if (!arch.isBlank() && (!rhythm.isBlank() || !contour.isBlank())) {
            Composition proxy = new Composition();
            proxy.archetype = arch;
            proxy.rhythmProfile = rhythm.isBlank() ? "LYRICAL" : rhythm;
            proxy.contourProfile = contour.isBlank() ? "ARCH" : contour;
            return deriveVariationLabel(proxy);
        }
        int barCount = arr != null && arr.bars != null ? arr.bars.size() : 8;
        int noteCount = arr != null ? arr.totalNotes : 0;
        double density = barCount > 0 ? (double) noteCount / barCount : 0;
        String pace = density >= 16 ? "Dense" : (density <= 8 ? "Sparse" : "Balanced");
        String moodTag = (mood == null || mood.isBlank()) ? "Cinematic"
            : Character.toUpperCase(mood.charAt(0)) + mood.substring(1).toLowerCase(Locale.ROOT);
        String archTag = formatArchetypeShort(arch);
        return pace + " " + moodTag + (archTag.isBlank() ? " Sketch" : " " + archTag);
    }

    public static String deriveVariationSummary(Composition comp, ArrangementData arr, EngineConfig cfg) {
        String archReadable = switch (safe(comp.archetype)) {
            case "INTIMATE_SOLO_BUILD" -> "Begins softly with solo voice before opening into fuller ensemble";
            case "CALL_AND_RESPONSE" -> "Trades phrases between solo piano lead and orchestral responders";
            case "DRIVING_OSTINATO" -> "Maintains rhythmic forward momentum across all active sections";
            case "AMBIENT_DRIFT" -> "Uses open sustained harmonies with spacious breathing room";
            default -> "Builds through a smooth orchestral swell into the central climax";
        };
        int activeTracks = 1 + (cfg.addStrings ? 1 : 0) + (cfg.addCello ? 1 : 0) + (cfg.addPads ? 1 : 0) + (cfg.addBass ? 1 : 0);
        String colorHint = hasExtendedChords(arr) ? "extended harmonic color" : "clean triadic harmony";
        return archReadable + " using " + activeTracks + " active tracks and " + colorHint + ".";
    }

    public static String deriveVariationSummary(ArrangementData arr, String mood,
            boolean addStrings, boolean addCello, boolean addPads, boolean addBass) {
        if (arr != null && arr.variationSummary != null && !arr.variationSummary.isBlank()) {
            return arr.variationSummary;
        }
        Composition proxy = new Composition();
        proxy.archetype = arr != null && arr.archetype != null ? arr.archetype : "SYMPHONIC_SWELL";
        EngineConfig cfg = new EngineConfig();
        cfg.addStrings = addStrings;
        cfg.addCello = addCello;
        cfg.addPads = addPads;
        cfg.addBass = addBass;
        return deriveVariationSummary(proxy, arr, cfg);
    }

    public static List<String> buildMotifContourTokens(ArrangementData arr) {
        if (arr == null || arr.motifNoteNames == null || arr.motifNoteNames.isEmpty()) {
            return List.of();
        }
        List<Integer> pitches = arr.motifPitches != null ? arr.motifPitches : List.of();
        List<String> out = new ArrayList<>(arr.motifNoteNames.size());
        Integer prev = null;
        for (int i = 0; i < arr.motifNoteNames.size(); i++) {
            String name = arr.motifNoteNames.get(i);
            Integer cur = (i < pitches.size() && pitches.get(i) != null && pitches.get(i) >= 0) ? pitches.get(i) : null;
            String arrow = "";
            if (prev != null && cur != null) {
                int diff = cur - prev;
                if (diff >= 5) arrow = " ⤴";
                else if (diff > 0) arrow = " ↗";
                else if (diff <= -5) arrow = " ⤵";
                else if (diff < 0) arrow = " ↘";
                else arrow = " →";
            }
            if (cur != null) prev = cur;
            out.add(name + arrow);
        }
        return out;
    }

    public static List<TrackComparisonSummary> buildTrackSummaries(
            ArrangementData arr,
            boolean addStrings,
            boolean addCello,
            boolean addPads,
            boolean addBass) {
        Map<String, List<TrackNoteInfo>> byTrack = new LinkedHashMap<>();
        for (String tr : TRACK_ORDER) byTrack.put(tr, new ArrayList<>());
        if (arr != null && arr.notes != null) {
            for (TrackNoteInfo n : arr.notes) {
                if (n != null && n.pitch >= 0 && byTrack.containsKey(n.track)) {
                    byTrack.get(n.track).add(n);
                }
            }
        }
        List<TrackComparisonSummary> result = new ArrayList<>(TRACK_ORDER.length);
        for (String tr : TRACK_ORDER) {
            boolean enabled = switch (tr) {
                case "piano" -> true;
                case "strings" -> addStrings;
                case "cello" -> addCello;
                case "pad" -> addPads;
                case "bass" -> addBass;
                default -> false;
            };
            List<TrackNoteInfo> notes = byTrack.get(tr);
            int minBar = notes.stream().mapToInt(n -> n.bar).min().orElse(0);
            int minPitch = notes.stream().mapToInt(n -> n.pitch).min().orElse(-1);
            int maxPitch = notes.stream().mapToInt(n -> n.pitch).max().orElse(-1);
            String range = minPitch >= 0
                ? CinematicEngineCore.midiToNoteName(minPitch) + "–" + CinematicEngineCore.midiToNoteName(maxPitch)
                : "—";
            String roleHint;
            if (!enabled) {
                roleHint = "Disabled";
            } else if (notes.isEmpty()) {
                roleHint = "Silent";
            } else {
                roleHint = switch (tr) {
                    case "piano" -> "Lead melody & LH (" + notes.size() + " notes)";
                    case "strings" -> "Enters Bar " + minBar + " (" + notes.size() + " notes)";
                    case "cello" -> "Counter-voice Bar " + minBar + "+ (" + notes.size() + " notes)";
                    case "pad" -> "Warm harmonic sustain (" + notes.size() + " notes)";
                    case "bass" -> "Sub/pedal anchor (" + notes.size() + " notes)";
                    default -> notes.size() + " notes";
                };
            }
            result.add(new TrackComparisonSummary(
                tr, TRACK_DISPLAY.get(tr), enabled, notes.size(), minBar, range, roleHint
            ));
        }
        return result;
    }

    public static List<SectionDynamicsSummary> buildSectionDynamics(ArrangementData arr) {
        if (arr == null || arr.sections == null || arr.sections.isEmpty()) {
            return List.of();
        }
        List<SectionDynamicsSummary> list = new ArrayList<>(arr.sections.size());
        for (SectionArcInfo sec : arr.sections) {
            if (sec == null) continue;
            list.add(new SectionDynamicsSummary(
                sec.sectionName, sec.role, sec.startBar, sec.endBar, sec.targetEnergy, sec.dynamicMarking
            ));
        }
        return list;
    }

    public static String summarizeChords(ArrangementData arr) {
        if (arr == null || arr.chords == null || arr.chords.isEmpty()) return "";
        List<String> labels = new ArrayList<>(arr.chords.size());
        for (BarChordInfo c : arr.chords) {
            if (c != null) {
                labels.add(c.chordLabel != null && !c.chordLabel.isBlank() ? c.chordLabel : safe(c.chordSymbol));
            }
        }
        return String.join(" → ", labels);
    }

    public static String formatArchetypeReadable(String archetype) {
        if (archetype == null || archetype.isBlank()) return "Symphonic Swell";
        return switch (archetype) {
            case "INTIMATE_SOLO_BUILD" -> "Intimate Solo Build";
            case "CALL_AND_RESPONSE" -> "Call & Response";
            case "DRIVING_OSTINATO" -> "Driving Ostinato";
            case "AMBIENT_DRIFT" -> "Ambient Drift";
            case "SYMPHONIC_SWELL" -> "Symphonic Swell";
            default -> archetype.replace('_', ' ');
        };
    }

    private static String formatArchetypeShort(String archetype) {
        if (archetype == null || archetype.isBlank()) return "";
        return switch (archetype) {
            case "INTIMATE_SOLO_BUILD" -> "Intimate Build";
            case "CALL_AND_RESPONSE" -> "Dialogue";
            case "DRIVING_OSTINATO" -> "Ostinato";
            case "AMBIENT_DRIFT" -> "Drift";
            case "SYMPHONIC_SWELL" -> "Swell";
            default -> "";
        };
    }

    public record CandidateSnapshot(
        CompositionSummary summary,
        ArrangementData arrangement,
        FeatureProfile profile
    ) {}

    public static ComparisonReportResponse buildComparisonReport(List<CandidateSnapshot> snapshots) {
        List<ComparisonItemDto> items = new ArrayList<>(snapshots.size());
        for (CandidateSnapshot s : snapshots) {
            CompositionSummary sum = s.summary();
            ArrangementData arr = s.arrangement();
            String scaleDisplay = (arr != null && arr.tonicNoteName != null && !arr.tonicNoteName.isBlank())
                ? (arr.tonicNoteName + " " + safe(arr.scaleName)).trim()
                : safe(sum.notesInput());
            String archetype = arr != null && arr.archetype != null ? arr.archetype : "SYMPHONIC_SWELL";
            List<String> chordLabels = new ArrayList<>();
            if (arr != null && arr.chords != null) {
                for (BarChordInfo bc : arr.chords) {
                    if (bc != null) chordLabels.add(bc.chordLabel != null ? bc.chordLabel : safe(bc.chordSymbol));
                }
            }
            items.add(new ComparisonItemDto(
                sum.id(),
                sum.title(),
                sum.stem(),
                sum.variationLabel(),
                sum.variationSummary(),
                sum.favourite(),
                sum.selected(),
                sum.parentCompositionId(),
                sum.refinementNote(),
                sum.mood(),
                scaleDisplay,
                sum.bpm(),
                sum.bars(),
                sum.durationSeconds(),
                sum.totalNotes(),
                archetype,
                formatArchetypeReadable(archetype),
                chordLabels,
                arr != null && arr.motifNoteNames != null ? arr.motifNoteNames : List.of(),
                buildMotifContourTokens(arr),
                buildTrackSummaries(arr, sum.addStrings(), sum.addCello(), sum.addPads(), sum.addBass()),
                buildSectionDynamics(arr),
                arr != null ? safe(arr.orchestrationSummary) : ""
            ));
        }

        List<String> keyDifferences = computeKeyDifferences(snapshots);
        List<String> similarPairs = new ArrayList<>();
        for (int i = 0; i < snapshots.size(); i++) {
            for (int j = i + 1; j < snapshots.size(); j++) {
                double sim = computeSimilarity(snapshots.get(i).profile(), snapshots.get(j).profile());
                if (sim >= CLOSE_SIMILARITY_THRESHOLD) {
                    similarPairs.add(snapshots.get(i).summary().title() + " ↔ " + snapshots.get(j).summary().title()
                        + " (" + Math.round(sim * 100) + "% musical similarity)");
                }
            }
        }
        return new ComparisonReportResponse(items, keyDifferences, similarPairs);
    }

    private static List<String> computeKeyDifferences(List<CandidateSnapshot> snapshots) {
        if (snapshots.size() < 2) {
            return List.of("Select two or more compositions to highlight musical differences.");
        }
        List<String> diffs = new ArrayList<>();

        Set<String> archetypes = new LinkedHashSet<>();
        Set<String> moods = new LinkedHashSet<>();
        Set<String> scales = new LinkedHashSet<>();
        Set<String> progressions = new LinkedHashSet<>();
        Set<String> contours = new LinkedHashSet<>();
        Set<Integer> trackMasks = new LinkedHashSet<>();
        int minBpm = Integer.MAX_VALUE, maxBpm = Integer.MIN_VALUE;
        int minNotes = Integer.MAX_VALUE, maxNotes = Integer.MIN_VALUE;

        for (CandidateSnapshot s : snapshots) {
            CompositionSummary sum = s.summary();
            ArrangementData arr = s.arrangement();
            archetypes.add(formatArchetypeReadable(arr != null ? arr.archetype : null));
            moods.add(safe(sum.mood()));
            if (arr != null && arr.scaleName != null && !arr.scaleName.isBlank()) {
                scales.add((safe(arr.tonicNoteName) + " " + arr.scaleName).trim());
            }
            progressions.add(summarizeChords(arr));
            contours.add(Arrays.toString(s.profile().contourCodes));
            trackMasks.add(s.profile().trackMask);
            minBpm = Math.min(minBpm, sum.bpm());
            maxBpm = Math.max(maxBpm, sum.bpm());
            minNotes = Math.min(minNotes, sum.totalNotes());
            maxNotes = Math.max(maxNotes, sum.totalNotes());
        }

        if (archetypes.size() > 1) {
            diffs.add("Arrangement structure differs: " + String.join(" vs. ", archetypes));
        }
        if (progressions.size() > 1) {
            diffs.add("Chord progressions & harmonic colors follow distinct paths (" + progressions.size() + " unique progressions).");
        }
        if (contours.size() > 1) {
            diffs.add("Lead melodies trace distinct melodic contours and phrasing curves.");
        }
        if (moods.size() > 1) {
            diffs.add("Mood profiles span: " + String.join(", ", moods) + ".");
        }
        if (scales.size() > 1) {
            diffs.add("Harmonic modes span: " + String.join(", ", scales) + ".");
        }
        if (maxBpm > minBpm) {
            diffs.add("Tempo ranges from " + minBpm + " to " + maxBpm + " BPM.");
        }
        if (trackMasks.size() > 1) {
            diffs.add("Active orchestral track combinations differ across candidates.");
        }
        if (maxNotes - minNotes >= 15) {
            diffs.add("Texture density varies noticeably (" + minNotes + "–" + maxNotes + " sounding notes).");
        }
        if (diffs.isEmpty()) {
            diffs.add("Variations share core mood, chords, and structure while varying subtle rhythmic & voicing details.");
        }
        return diffs;
    }

    // ---- Low-level feature helpers ----

    private record ContourAndRhythm(int[] contourCodes, int[] barDensities, int[] eighthsHist) {}

    private static ContourAndRhythm extractContourAndRhythmFromBars(List<List<NoteEvent>> bars) {
        List<Integer> contour = new ArrayList<>();
        int[] densities = new int[bars.size()];
        int[] eighthsHist = new int[9];

        Integer prevPitch = null;
        for (int b = 0; b < bars.size(); b++) {
            List<NoteEvent> bar = bars.get(b);
            int soundingCount = 0;
            for (NoteEvent ne : bar) {
                int clampedEighths = Math.max(1, Math.min(8, ne.eighths));
                eighthsHist[clampedEighths]++;
                if (ne.pitch < 0) {
                    contour.add(0); // Rest
                } else {
                    soundingCount++;
                    if (prevPitch != null) {
                        int d = ne.pitch - prevPitch;
                        if (d >= 5) contour.add(4);      // Big leap up
                        else if (d > 0) contour.add(3);  // Step/skip up
                        else if (d == 0) contour.add(2); // Repeated
                        else if (d <= -5) contour.add(5);// Big fall
                        else contour.add(1);             // Step/skip down
                    }
                    prevPitch = ne.pitch;
                }
            }
            densities[b] = soundingCount;
        }
        int[] cArr = new int[contour.size()];
        for (int i = 0; i < contour.size(); i++) cArr[i] = contour.get(i);
        return new ContourAndRhythm(cArr, densities, eighthsHist);
    }

    private static int[] computeMotifContour(List<Integer> motif) {
        if (motif == null || motif.size() < 2) return new int[0];
        int[] res = new int[motif.size() - 1];
        for (int i = 1; i < motif.size(); i++) {
            int d = motif.get(i) - motif.get(i - 1);
            res[i - 1] = Integer.compare(d, 0) + 1; // 0 down, 1 same, 2 up
        }
        return res;
    }

    private static int[] extractSectionEnergies(List<SectionArcInfo> sections) {
        if (sections == null || sections.isEmpty()) return new int[]{50, 50, 50, 50};
        int[] e = new int[sections.size()];
        for (int i = 0; i < sections.size(); i++) {
            e[i] = sections.get(i) != null ? sections.get(i).targetEnergy : 50;
        }
        return e;
    }

    private static boolean hasExtendedChords(ArrangementData arr) {
        if (arr == null || arr.chords == null) return false;
        for (BarChordInfo c : arr.chords) {
            if (c != null && c.quality != null && !c.quality.equals("MAJOR") && !c.quality.equals("MINOR")) {
                return true;
            }
        }
        return false;
    }

    private static double positionalMatch(int[] a, int[] b) {
        if (a == null || b == null || (a.length == 0 && b.length == 0)) return 1.0;
        int maxLen = Math.max(a.length, b.length);
        int minLen = Math.min(a.length, b.length);
        if (maxLen == 0) return 1.0;
        int matches = 0;
        for (int i = 0; i < minLen; i++) {
            if (a[i] == b[i]) matches++;
        }
        return (double) matches / maxLen;
    }

    private static double stringArrayMatch(String[] a, String[] b) {
        if (a == null || b == null || (a.length == 0 && b.length == 0)) return 1.0;
        int maxLen = Math.max(a.length, b.length);
        int minLen = Math.min(a.length, b.length);
        int matches = 0;
        for (int i = 0; i < minLen; i++) {
            if (Objects.equals(a[i], b[i])) matches++;
        }
        return (double) matches / maxLen;
    }

    private static double vectorCosine(int[] a, int[] b) {
        if (a == null || b == null) return 0.0;
        int len = Math.max(a.length, b.length);
        if (len == 0) return 1.0;
        double dot = 0.0, normA = 0.0, normB = 0.0;
        for (int i = 0; i < len; i++) {
            double va = i < a.length ? a[i] : 0.0;
            double vb = i < b.length ? b[i] : 0.0;
            dot += va * vb;
            normA += va * va;
            normB += vb * vb;
        }
        if (normA == 0.0 && normB == 0.0) return 1.0;
        if (normA == 0.0 || normB == 0.0) return 0.0;
        return dot / (Math.sqrt(normA) * Math.sqrt(normB));
    }

    private static double maskJaccard(int m1, int m2) {
        int inter = Integer.bitCount(m1 & m2);
        int union = Integer.bitCount(m1 | m2);
        return union == 0 ? 1.0 : (double) inter / union;
    }

    private static String safe(String s) {
        return s != null ? s : "";
    }
}
