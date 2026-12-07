package com.cinematic.bgm.engine;

import com.cinematic.bgm.engine.CinematicEngineCore.ArrangementArchetype;
import com.cinematic.bgm.engine.CinematicEngineCore.ContourProfile;
import com.cinematic.bgm.engine.CinematicEngineCore.CreativeDirectionProfile;
import com.cinematic.bgm.engine.CinematicEngineCore.DiatonicChord;
import com.cinematic.bgm.engine.CinematicEngineCore.EndingStyle;
import com.cinematic.bgm.engine.CinematicEngineCore.EngineConfig;
import com.cinematic.bgm.engine.CinematicEngineCore.NoteEvent;
import com.cinematic.bgm.engine.CinematicEngineCore.RhythmProfile;
import com.cinematic.bgm.engine.CinematicEngineCore.SectionArcInfo;
import com.cinematic.bgm.engine.CinematicEngineCore.SectionRole;

import java.util.*;

/**
 * Phase 5.1 Melodic Intelligence engine.
 * Constructs rhythm-aware {@link MotifCell} seeds and develops them across
 * antecedent/consequent musical phrases with scale-degree transformations,
 * chord-tone metric anchoring, intentional passing/neighbor-tone resolution,
 * phrase-end breathing rests, and pickup figures.
 */
public final class MotifSentenceEngine {

    public enum BeatRole {
        DOWNBEAT_ANCHOR,
        SECONDARY_ACCENT,
        METRIC_PASSING,
        WEAK_SUBDIVISION,
        PICKUP,
        CADENTIAL_ARRIVAL
    }

    public enum SentenceFunction {
        ANTECEDENT_CALL,
        ANTECEDENT_REPLY,
        ANTECEDENT_PREP,
        HALF_CADENCE,
        CONSEQUENT_CALL,
        CONSEQUENT_PEAK,
        CONSEQUENT_RELEASE,
        FINAL_CADENCE
    }

    public enum MelodicTransform {
        STATEMENT,
        TRANSPOSITION,
        STEPWISE_SEQUENCE,
        RHYTHMIC_VARIATION,
        AUGMENTATION,
        DIMINUTION,
        OCTAVE_ELEVATION,
        INVERSION
    }

    public static final class MotifCell {
        public final String motifId;
        public final int anchorPoolIndex;
        public final int[] scaleStepOffsets;
        public final int[] durationsEighths;
        public final BeatRole[] beatRoles;
        public final List<Integer> seedPitches;

        public MotifCell(
                String motifId,
                int anchorPoolIndex,
                int[] scaleStepOffsets,
                int[] durationsEighths,
                BeatRole[] beatRoles,
                List<Integer> seedPitches) {
            this.motifId = motifId;
            this.anchorPoolIndex = anchorPoolIndex;
            this.scaleStepOffsets = scaleStepOffsets.clone();
            this.durationsEighths = durationsEighths.clone();
            this.beatRoles = beatRoles.clone();
            this.seedPitches = List.copyOf(seedPitches);
        }
    }

    public record BarPlan(
        int barIndex,
        SentenceFunction sentenceFunction,
        MelodicTransform transform,
        int scaleStepShift,
        int octaveStepOffset
    ) {}

    public record MelodyOutput(
        List<List<NoteEvent>> bars,
        List<Integer> motifPitches,
        MotifCell motifCell,
        List<BarPlan> phrasePlan
    ) {}

    // All rhythmic cells sum to 8 eighths and use only valid MusicXML durations {1, 2, 3, 4, 6, 8}.
    private static final int[][] MOTIF_SEED_RHYTHMS = {
        {2, 2, 2, 2},             // 0: even lyrical quarters (4)
        {2, 1, 1, 4},             // 1: motif + long arrival (4)
        {3, 1, 2, 2},             // 2: dotted sigh (4)
        {1, 1, 2, 4},             // 3: rising eighth pickup to half (4)
        {4, 2, 2},                // 4: spacious 3-note call (3)
        {2, 2, 4},                // 5: 3-note settling motif (3)
        {4, 4},                   // 6: 2-note wide call (2)
        {2, 6},                   // 7: short-long 2-note call (2)
        {8},                      // 8: 1-note broad bell (1)
        {2, 1, 1, 2, 2},          // 9: 5-note flowing (5)
        {1, 2, 1, 2, 2},          // 10: 5-note syncopated (5)
        {1, 1, 2, 1, 1, 2},       // 11: 6-note double cell (6)
        {1, 1, 1, 1, 1, 1, 2},    // 12: 7-note surge (7)
        {1, 1, 1, 1, 1, 1, 1, 1}, // 13: 8-note ostinato (8)
        {2, 2, 1, 1, 2},          // 14: 5-note pickup tail (5)
        {4, 1, 1, 2}              // 15: half + eighth turn (4)
    };

    // Negative values encode intentional breathing rests in eighths at phrase endings (never at Beat 1).
    private static final int[][] HALF_CADENCE_PATTERNS = {
        {4, -4},          // half note settle + 2-beat breath
        {4, -2, 2},       // half note settle + beat-3 breath + beat-4 quarter pickup
        {4, -2, 1, 1},    // half note settle + beat-3 breath + eighth pickup pair
        {6, -2},          // dotted half + beat-4 breath
        {2, 2, -4},       // two-quarter cadence + breath
        {2, 4, -2}        // quarter appoggiatura + half resolve + breath
    };

    private static final int[][] FINAL_CADENCE_PATTERNS = {
        {2, 2, 4},
        {3, 1, 4},
        {2, 1, 1, 4},
        {4, 4},
        {2, 6}
    };

    // Classic cinematic intervallic shape templates in diatonic scale steps relative to beat 1
    private static final int[][] SHAPE_TEMPLATES = {
        {0, 1, 2, 1, 3, 2, 1, 0},     // lyrical arch
        {0, 4, 3, 2, 4, 3, 1, 0},     // open fifth leap + stepwise sigh (film score staple)
        {0, 2, 4, 3, 2, 1, 2, 0},     // ascending triad climb + warm settle
        {0, 1, 0, 2, 3, 2, 0, -1},    // neighbor dip then surge
        {0, 3, 2, 4, 5, 4, 2, 1},     // sweeping fourth/fifth rise
        {0, -1, 1, 0, 2, 1, -1, 0},   // tender pendulum
        {0, 2, 1, 3, 2, 4, 3, 2},     // hopeful terrace ascent
        {0, 4, 2, 3, 1, 2, 0, -1}     // noble Dorian/minor cascade
    };

    private MotifSentenceEngine() {}

    public static MelodyOutput composeMelodyBars(
            EngineConfig config,
            List<DiatonicChord> barChords,
            List<SectionArcInfo> sections,
            int[] melodyPool,
            int tonic,
            int octavePoolSpan,
            ArrangementArchetype archetype,
            RhythmProfile rhythmProfile,
            ContourProfile contourProfile,
            int moodBaseVelocity,
            double moodAscWeight,
            double moodDescWeight,
            Random rng) {

        CreativeDirectionProfile dirProfile = CinematicEngineCore.resolveDirectionProfile(config);
        SceneTensionAnalyzer.SceneCompositionDirective sceneDir = SceneTensionAnalyzer.analyze(config);
        boolean directionActive = dirProfile.active() || sceneDir.active();
        boolean symphonicMode = config.orchestrationMode != null
            && config.orchestrationMode.trim().toUpperCase(Locale.ROOT).contains("SYMPHONIC");
        boolean enhancedIntelligence = directionActive || symphonicMode;

        int totalBars = config.bars;
        int moodCenter = MoodCompositionProfile.resolve(config.mood).preferredRegisterCenter();
        int registerAnchor = enhancedIntelligence
            ? chooseRegisterAnchor(contourProfile, archetype, moodCenter, rng)
            : chooseLegacyRegisterAnchor(contourProfile, archetype, rng);
        int tonicCenter = nearestTonic(melodyPool, tonic, registerAnchor - 2);
        DiatonicChord bar0Chord = barChords.get(0);

        // 1. Construct structured Seed MotifCell in Bar 0 (valid durations, Beat-1 chord anchor)
        int[] seedRhythm = chooseSeedRhythm(config, rhythmProfile, archetype, rng);
        MotifCell motifCell = buildSeedMotifCell(
            config, seedRhythm, melodyPool, tonicCenter, bar0Chord,
            contourProfile, moodAscWeight, moodDescWeight, directionActive, sceneDir, rng
        );

        SectionArcInfo sec0 = sectionForBar(sections, 1);
        double introDyn = computeBarDynFactor(0, sec0, archetype, directionActive);
        List<NoteEvent> bar0Events = buildBar0Events(
            motifCell, seedRhythm, bar0Chord, melodyPool, contourProfile, moodBaseVelocity, introDyn, rng
        );

        // 2. Plan musical sentences across bars 0..totalBars-1
        int focalApexBar = findFocalClimaxBar(config, sections, contourProfile, directionActive);
        int focalPeakEventIdx = findFocalPeakOffsetIndex(motifCell);
        List<BarPlan> barPlans = buildSentencePlan(
            config, sections, archetype, contourProfile, directionActive, focalApexBar, rng
        );

        List<List<NoteEvent>> bars = new ArrayList<>(totalBars);
        bars.add(bar0Events);

        int previousPitch = lastSoundingPitch(bar0Events, tonicCenter);
        boolean nextNeedsResolution = false;

        boolean unresolvedEnding = (directionActive && dirProfile.endingStyle() == EndingStyle.UNRESOLVED_SUSPENSE)
            || (sceneDir.active() && sceneDir.endingStyle() == EndingStyle.UNRESOLVED_SUSPENSE);
        boolean suppressApexLift = directionActive && Boolean.FALSE.equals(dirProfile.climaxApexLift());

        for (int b = 1; b < totalBars; b++) {
            BarPlan plan = barPlans.get(b);
            DiatonicChord barChord = barChords.get(b);
            DiatonicChord nextChord = barChords.get(Math.min(totalBars - 1, b + 1));
            SectionArcInfo sec = sectionForBar(sections, b + 1);
            SectionRole role = parseSectionRole(sec.role);
            boolean isFinalBar = (b == totalBars - 1);
            boolean isHalfCadence = (plan.sentenceFunction == SentenceFunction.HALF_CADENCE);
            boolean isFocalApexBar = directionActive && (b == focalApexBar) && !suppressApexLift;

            int[] signedRhythm = selectSignedRhythmForBar(
                motifCell.durationsEighths, plan, archetype, rhythmProfile, role,
                isHalfCadence, isFinalBar, directionActive, sceneDir, b, rng
            );

            double barDyn = computeBarDynFactor(b, sec, archetype, directionActive);
            int barRegister = registerAnchor + sectionRegisterOffset(role, archetype)
                + (plan.octaveStepOffset > 0 ? 5 : 0);

            List<NoteEvent> events = new ArrayList<>(signedRhythm.length);
            int cumulativeEighths = 0;
            int consecutiveSamePitch = 0;
            int prevStepDir = 0;
            int sameDirScaleRun = 0;
            int maxScaleRun = MoodCompositionProfile.resolve(config.mood).maxScaleRunSteps();

            for (int i = 0; i < signedRhythm.length; i++) {
                int rawEighths = signedRhythm[i];
                if (rawEighths < 0) {
                    events.add(new NoteEvent(-1, -rawEighths, 0));
                    cumulativeEighths += -rawEighths;
                    consecutiveSamePitch = 0;
                    continue;
                }

                BeatRole beatRole = classifyBeatRole(cumulativeEighths, signedRhythm, i, isHalfCadence, isFinalBar);
                boolean isLastEvent = (i == signedRhythm.length - 1);
                boolean isPenultimateSounding = isFinalBar && isLastBeforeFinalSounding(signedRhythm, i);
                boolean isFocalPeakEvent = isFocalApexBar && (i == Math.min(focalPeakEventIdx, signedRhythm.length - 1));

                int pitch;
                if (isFinalBar && isLastEvent) {
                    pitch = unresolvedEnding
                        ? chooseChordToneNearest(melodyPool, barChord, previousPitch, barRegister, true)
                        : nearestTonic(melodyPool, tonic, previousPitch);
                    nextNeedsResolution = false;
                } else if (isPenultimateSounding) {
                    int targetPitch = unresolvedEnding
                        ? chooseChordToneNearest(melodyPool, barChord, previousPitch, barRegister, false)
                        : nearestTonic(melodyPool, tonic, previousPitch);
                    pitch = chooseCadentialApproachPitch(melodyPool, previousPitch, targetPitch, rng);
                    nextNeedsResolution = false;
                } else if (isHalfCadence && isCadentialRestPoint(signedRhythm, i)) {
                    pitch = chooseChordToneNearest(melodyPool, barChord, previousPitch, barRegister, true);
                    nextNeedsResolution = false;
                } else if (beatRole == BeatRole.PICKUP) {
                    // Anacrusis steps cleanly toward next bar's root/third downbeat
                    int nextDownbeatTarget = chooseChordToneNearest(melodyPool, nextChord, previousPitch, barRegister, false);
                    pitch = choosePassingApproachPitch(melodyPool, previousPitch, nextDownbeatTarget);
                    nextNeedsResolution = !barChord.containsPitchClass(pitch);
                } else if (nextNeedsResolution) {
                    // Explicit stepwise resolution of preceding non-chord tone into barChord
                    pitch = resolveStepwiseToChordTone(melodyPool, barChord, previousPitch, barRegister, directionActive);
                    nextNeedsResolution = false;
                } else if (config.motifEnabled) {
                    pitch = computeMotifTransformedPitch(
                        motifCell, plan, i, beatRole, barChord, melodyPool, octavePoolSpan,
                        previousPitch, barRegister, contourProfile, b, totalBars,
                        moodAscWeight, moodDescWeight, config.motifVariation, rng
                    );
                    nextNeedsResolution = !barChord.containsPitchClass(pitch);
                } else {
                    pitch = chooseFreePhrasePitch(
                        melodyPool, barChord, previousPitch, beatRole, barRegister,
                        contourProfile, b, totalBars, moodAscWeight, moodDescWeight, rng
                    );
                    nextNeedsResolution = !barChord.containsPitchClass(pitch);
                }

                // Prevent disruptive leaps > an octave unless deliberate octave peak lift
                if (isFocalPeakEvent && !isFinalBar && !isPenultimateSounding && !nextNeedsResolution) {
                    int moodApexBoost = climaxApexExtraSteps(config, archetype, dirProfile);
                    if (moodApexBoost > 0) {
                        int boosted = melodyPool[clamp(poolIndexOf(melodyPool, pitch) + moodApexBoost, 0, melodyPool.length - 1)];
                        while (boosted > 84 || (previousPitch > 0 && Math.abs(boosted - previousPitch) > 9)) {
                            int bIdx = poolIndexOf(melodyPool, boosted);
                            if (bIdx <= 0 || melodyPool[bIdx] <= pitch) break;
                            boosted = melodyPool[bIdx - 1];
                        }
                        if (boosted >= pitch) {
                            pitch = (beatRole == BeatRole.DOWNBEAT_ANCHOR || beatRole == BeatRole.SECONDARY_ACCENT)
                                ? chooseChordToneNearest(melodyPool, barChord, boosted, Math.min(82, boosted), true)
                                : boosted;
                            nextNeedsResolution = !barChord.containsPitchClass(pitch);
                        }
                    }
                }
                if (!isFinalBar && Math.abs(pitch - previousPitch) > 12 && plan.transform != MelodicTransform.OCTAVE_ELEVATION) {
                    pitch = nearestPoolPitch(melodyPool, previousPitch + Integer.signum(pitch - previousPitch) * 7);
                    if (beatRole == BeatRole.DOWNBEAT_ANCHOR) {
                        pitch = chooseChordToneNearest(melodyPool, barChord, pitch, barRegister, false);
                    }
                    nextNeedsResolution = !barChord.containsPitchClass(pitch);
                }

                // Prevent stagnant 3+ consecutive identical pitches inside multi-note bars (while keeping harmonic rules)
                if (!isFinalBar && !isPenultimateSounding && signedRhythm.length >= 3 && pitch == previousPitch) {
                    if (consecutiveSamePitch >= 1) {
                        if (beatRole == BeatRole.DOWNBEAT_ANCHOR || beatRole == BeatRole.SECONDARY_ACCENT
                                || nextNeedsResolution) {
                            pitch = chooseChordToneNearestExcluding(melodyPool, barChord, pitch, barRegister, pitch);
                            nextNeedsResolution = false;
                        } else {
                            int prevIdx = poolIndexOf(melodyPool, pitch);
                            int stepDir = (barRegister >= pitch) ? 1 : -1;
                            int nextIdx = clamp(prevIdx + stepDir, 0, melodyPool.length - 1);
                            if (nextIdx == prevIdx) nextIdx = clamp(prevIdx - stepDir, 0, melodyPool.length - 1);
                            pitch = melodyPool[nextIdx];
                            nextNeedsResolution = !barChord.containsPitchClass(pitch);
                        }
                    }
                }

                // Break excessive consecutive unidirectional scale steps (mechanical scale runs) when enhanced intelligence is active
                int adjDelta = pitch - previousPitch;
                int adjDir = Integer.signum(adjDelta);
                if (enhancedIntelligence && !isFinalBar && !isPenultimateSounding && !nextNeedsResolution
                        && adjDir != 0 && Math.abs(adjDelta) <= 2) {
                    sameDirScaleRun = (adjDir == prevStepDir) ? (sameDirScaleRun + 1) : 1;
                    prevStepDir = adjDir;
                    if (sameDirScaleRun > maxScaleRun) {
                        int pivotTarget = previousPitch - adjDir * 3;
                        pitch = (beatRole == BeatRole.DOWNBEAT_ANCHOR || beatRole == BeatRole.SECONDARY_ACCENT)
                            ? chooseChordToneNearestExcluding(melodyPool, barChord, pivotTarget, barRegister, previousPitch)
                            : nearestPoolPitch(melodyPool, pivotTarget);
                        nextNeedsResolution = !barChord.containsPitchClass(pitch);
                        sameDirScaleRun = 0;
                        prevStepDir = Integer.signum(pitch - previousPitch);
                    }
                } else if (adjDir != 0) {
                    prevStepDir = adjDir;
                    sameDirScaleRun = 0;
                }

                consecutiveSamePitch = (pitch == previousPitch) ? (consecutiveSamePitch + 1) : 0;

                int vel = computeMetricVelocity(
                    moodBaseVelocity, barDyn, beatRole, role, rawEighths, isFinalBar && isLastEvent, rng
                );
                if (isFocalPeakEvent && !(isFinalBar && isLastEvent)) {
                    int apexBoostVel = climaxApexVelocityBoost(config, archetype, dirProfile);
                    vel = clamp(vel + apexBoostVel, 40, 120);
                }
                events.add(new NoteEvent(pitch, rawEighths, vel));
                previousPitch = pitch;
                cumulativeEighths += rawEighths;
            }
            bars.add(events);
        }

        List<Integer> seedPitches = motifCell.seedPitches.size() > config.motifLength
            ? new ArrayList<>(motifCell.seedPitches.subList(0, config.motifLength))
            : new ArrayList<>(motifCell.seedPitches);

        return new MelodyOutput(bars, seedPitches, motifCell, barPlans);
    }

    private static MotifCell buildSeedMotifCell(
            EngineConfig config,
            int[] seedRhythm,
            int[] melodyPool,
            int tonicCenter,
            DiatonicChord bar0Chord,
            ContourProfile contour,
            double ascWeight,
            double descWeight,
            boolean directionActive,
            SceneTensionAnalyzer.SceneCompositionDirective sceneDir,
            Random rng) {

        int anchorIdx = poolIndexOf(melodyPool, tonicCenter);
        // Pick occasional starting 3rd/5th chord tone for variety across 100-cue batches (~35%) while staying in tonic harmony
        if (rng.nextDouble() < 0.38) {
            int altPc = rng.nextBoolean() ? bar0Chord.fifthPc : bar0Chord.thirdPc;
            int altPitch = nearestChordPcInPool(melodyPool, altPc, tonicCenter + rng.nextInt(5) - 2);
            anchorIdx = poolIndexOf(melodyPool, altPitch);
        }

        int shapeIdx = chooseShapeIndex(contour, rng);
        int[] template = (sceneDir != null && sceneDir.active())
            ? TensionPrimitives.pickTensionMotifSteps(sceneDir.trajectory(), Math.max(seedRhythm.length, 6), rng)
            : SHAPE_TEMPLATES[shapeIdx];

        int len = seedRhythm.length;
        int motifSize = Math.min(config.motifLength, len);
        int[] stepOffsets = new int[len];
        BeatRole[] roles = new BeatRole[len];
        List<Integer> seedPitches = new ArrayList<>(len);

        int cumulative = 0;
        int prevStep = anchorIdx;
        boolean prevUnresolved = false;

        for (int i = 0; i < len; i++) {
            BeatRole br = classifyBeatRole(cumulative, seedRhythm, i, false, false);
            roles[i] = br;

            int desiredStepOffset = template[i % template.length];
            if (i > 0 && !(shapeIdx == 1 && i == 1) && config.motifVariation >= 1 && rng.nextDouble() < 0.30) {
                desiredStepOffset += rng.nextInt(3) - 1;
            }
            if (i > 0 && !(shapeIdx == 1 && i == 1) && ascWeight > descWeight && rng.nextDouble() < 0.25) {
                desiredStepOffset += 1;
            } else if (i > 0 && !(shapeIdx == 1 && i == 1) && descWeight > ascWeight && rng.nextDouble() < 0.25) {
                desiredStepOffset -= 1;
            }

            int candidateIdx = clamp(anchorIdx + desiredStepOffset, 0, melodyPool.length - 1);
            int pitch = melodyPool[candidateIdx];

            if (br == BeatRole.DOWNBEAT_ANCHOR || br == BeatRole.SECONDARY_ACCENT) {
                // Strong beats lock onto chord tones of bar 0; avoid flattening multi-note motif onto identical pitch
                int prevPitch = seedPitches.isEmpty() ? -1 : seedPitches.get(seedPitches.size() - 1);
                boolean avoidSame = (i > 0 && desiredStepOffset != 0);
                pitch = avoidSame
                    ? chooseChordToneNearestExcluding(melodyPool, bar0Chord, pitch, melodyPool[anchorIdx], prevPitch)
                    : chooseChordToneNearest(melodyPool, bar0Chord, pitch, melodyPool[anchorIdx], false);
                prevUnresolved = false;
            } else if (prevUnresolved) {
                pitch = resolveStepwiseToChordTone(melodyPool, bar0Chord, melodyPool[prevStep], pitch, directionActive);
                prevUnresolved = false;
            } else {
                // Preserve template contour (including fifth leaps on weak beat 2), allowing optional subtle stepwise neighbor around candidateIdx
                if ((shapeIdx == 1 && i == 1) || rng.nextDouble() < 0.65) {
                    pitch = bar0Chord.containsPitchClass(pitch)
                        ? pitch
                        : chooseChordToneNearestExcluding(melodyPool, bar0Chord, pitch, melodyPool[anchorIdx], melodyPool[prevStep]);
                } else {
                    int nudge = rng.nextBoolean() ? 1 : -1;
                    int stepIdx = clamp(candidateIdx + nudge, 0, melodyPool.length - 1);
                    if (stepIdx == prevStep) {
                        stepIdx = clamp(candidateIdx, 0, melodyPool.length - 1);
                    }
                    pitch = melodyPool[stepIdx];
                    prevUnresolved = !bar0Chord.containsPitchClass(pitch);
                }
            }

            int resolvedIdx = poolIndexOf(melodyPool, pitch);
            stepOffsets[i] = resolvedIdx - anchorIdx;
            seedPitches.add(pitch);
            prevStep = resolvedIdx;
            cumulative += seedRhythm[i];
        }

        // Prevent a multi-note motif cell from collapsing onto one flat pitch
        if (motifSize >= 2 && seedPitches.subList(0, motifSize).stream().distinct().count() <= 1) {
            int alt = chooseChordToneNearestExcluding(
                melodyPool, bar0Chord, melodyPool[clamp(anchorIdx + 2, 0, melodyPool.length - 1)],
                melodyPool[anchorIdx], seedPitches.get(0)
            );
            int replaceIdx = motifSize - 1;
            seedPitches.set(replaceIdx, alt);
            stepOffsets[replaceIdx] = poolIndexOf(melodyPool, alt) - anchorIdx;
        }

        List<Integer> finalSeedPitches = seedPitches.subList(0, motifSize);
        int[] finalOffsets = Arrays.copyOf(stepOffsets, motifSize);
        BeatRole[] finalRoles = Arrays.copyOf(roles, motifSize);
        String motifName = deriveMotifIdentity(finalSeedPitches, finalOffsets) + "_" + motifSize;

        return new MotifCell(
            motifName,
            anchorIdx,
            finalOffsets,
            seedRhythm,
            finalRoles,
            finalSeedPitches
        );
    }

    private static List<NoteEvent> buildBar0Events(
            MotifCell cell,
            int[] seedRhythm,
            DiatonicChord bar0Chord,
            int[] melodyPool,
            ContourProfile contour,
            int moodBaseVel,
            double introDyn,
            Random rng) {
        List<NoteEvent> bar0 = new ArrayList<>(seedRhythm.length);
        // Generate pitches for full bar0 rhythm using seedPitches; prolong beyond motifLength without flat-pitch looping
        int prevPitch = cell.seedPitches.get(0);
        int cumulative = 0;
        int motifSize = cell.seedPitches.size();
        for (int i = 0; i < seedRhythm.length; i++) {
            BeatRole br = classifyBeatRole(cumulative, seedRhythm, i, false, false);
            int pitch;
            if (i < motifSize) {
                pitch = cell.seedPitches.get(i);
            } else if (motifSize == 1) {
                // Deliberate answer prolongation for a 1-note seed motif inside a multi-note Bar 0
                int stepBias = (contour == ContourProfile.DESCENDING) ? -i : (i % 2 == 1 ? 2 : 1);
                int candIdx = clamp(cell.anchorPoolIndex + stepBias, 0, melodyPool.length - 1);
                int cand = melodyPool[candIdx];
                if (br == BeatRole.DOWNBEAT_ANCHOR || br == BeatRole.SECONDARY_ACCENT) {
                    pitch = chooseChordToneNearestExcluding(melodyPool, bar0Chord, cand, cell.seedPitches.get(0), prevPitch);
                } else {
                    pitch = (cand == prevPitch) ? melodyPool[clamp(candIdx + 1, 0, melodyPool.length - 1)] : cand;
                }
            } else {
                int wrapIdx = i % motifSize;
                pitch = cell.seedPitches.get(wrapIdx);
                if (pitch == prevPitch) {
                    int candIdx = clamp(poolIndexOf(melodyPool, prevPitch) + (contour == ContourProfile.DESCENDING ? -1 : 1),
                        0, melodyPool.length - 1);
                    pitch = melodyPool[candIdx];
                }
                if (Math.abs(pitch - prevPitch) > 9) {
                    pitch = chooseChordToneNearestExcluding(melodyPool, bar0Chord, prevPitch, cell.seedPitches.get(0), prevPitch);
                }
            }
            int accent = (br == BeatRole.DOWNBEAT_ANCHOR) ? 5 : (br == BeatRole.SECONDARY_ACCENT ? 2 : 0);
            int vel = (int) Math.round(moodBaseVel * introDyn) + accent + rng.nextInt(5) - 2;
            bar0.add(new NoteEvent(pitch, seedRhythm[i], clamp(vel, 38, 114)));
            prevPitch = pitch;
            cumulative += seedRhythm[i];
        }
        return bar0;
    }

    private static int findFocalClimaxBar(
            EngineConfig config, List<SectionArcInfo> sections, ContourProfile contour, boolean directionActive) {
        if (!directionActive || sections == null || sections.isEmpty()) {
            return -1;
        }
        int climaxStart = -1;
        int climaxEnd = -1;
        for (int b = 0; b < config.bars; b++) {
            SectionArcInfo sec = sectionForBar(sections, b + 1);
            if (parseSectionRole(sec.role) == SectionRole.CLIMAX) {
                if (climaxStart < 0) climaxStart = b;
                climaxEnd = b;
            }
        }
        if (climaxStart < 0) return -1;
        int span = climaxEnd - climaxStart + 1;
        if (span <= 1) return climaxStart;
        String mood = config.mood != null ? config.mood : "EMOTIONAL";
        if ("EPIC".equals(mood) || "HOPEFUL".equals(mood) || contour == ContourProfile.CLIMAX_LATE) {
            return Math.min(climaxEnd, climaxStart + (int) Math.round((span - 1) * 0.65));
        }
        if ("DARK".equals(mood)) {
            return Math.min(climaxEnd, climaxStart + Math.max(1, span / 3));
        }
        return climaxStart + (span / 2);
    }

    private static int findFocalPeakOffsetIndex(MotifCell cell) {
        if (cell == null || cell.scaleStepOffsets == null || cell.scaleStepOffsets.length == 0) {
            return 0;
        }
        int bestIdx = 0;
        int bestVal = Integer.MIN_VALUE;
        for (int i = 0; i < cell.scaleStepOffsets.length; i++) {
            if (cell.scaleStepOffsets[i] > bestVal) {
                bestVal = cell.scaleStepOffsets[i];
                bestIdx = i;
            }
        }
        return bestIdx;
    }

    private static int climaxApexExtraSteps(
            EngineConfig config, ArrangementArchetype archetype, CreativeDirectionProfile dir) {
        if (Boolean.FALSE.equals(dir.climaxApexLift())) return 0;
        String mood = config.mood != null ? config.mood : "EMOTIONAL";
        if (archetype == ArrangementArchetype.INTIMATE_SOLO_BUILD || archetype == ArrangementArchetype.AMBIENT_DRIFT) {
            return "EPIC".equals(mood) ? 3 : 2;
        }
        return switch (mood) {
            case "EPIC" -> 4;
            case "HOPEFUL" -> 3;
            case "DARK" -> 3;
            default -> 2;
        };
    }

    private static int climaxApexVelocityBoost(
            EngineConfig config, ArrangementArchetype archetype, CreativeDirectionProfile dir) {
        if (Boolean.FALSE.equals(dir.climaxApexLift())) return 0;
        String mood = config.mood != null ? config.mood : "EMOTIONAL";
        if (archetype == ArrangementArchetype.INTIMATE_SOLO_BUILD || archetype == ArrangementArchetype.AMBIENT_DRIFT) {
            return 3;
        }
        return switch (mood) {
            case "EPIC" -> 8;
            case "HOPEFUL" -> 6;
            case "DARK" -> 5;
            default -> 4;
        };
    }

    private static List<BarPlan> buildSentencePlan(
            EngineConfig config, List<SectionArcInfo> sections, ArrangementArchetype archetype,
            ContourProfile contour, boolean directionActive, int focalApexBar, Random rng) {
        int bars = config.bars;
        int midBar = bars / 2;
        String mood = config.mood != null ? config.mood : "EMOTIONAL";
        List<BarPlan> plans = new ArrayList<>(bars);

        for (int b = 0; b < bars; b++) {
            SectionArcInfo sec = sectionForBar(sections, b + 1);
            SectionRole role = parseSectionRole(sec.role);
            boolean isFinal = (b == bars - 1);
            boolean isSecondHalf = directionActive && bars > 8 && b >= midBar;

            SentenceFunction fn;
            MelodicTransform tr;
            int stepShift = 0;
            int octSteps = 0;

            if (isFinal) {
                fn = SentenceFunction.FINAL_CADENCE;
                tr = MelodicTransform.STATEMENT;
            } else if (bars == 4) {
                fn = switch (b) {
                    case 0 -> SentenceFunction.ANTECEDENT_CALL;
                    case 1 -> SentenceFunction.ANTECEDENT_REPLY;
                    case 2 -> SentenceFunction.CONSEQUENT_PEAK;
                    default -> SentenceFunction.FINAL_CADENCE;
                };
                tr = switch (b) {
                    case 0 -> MelodicTransform.STATEMENT;
                    case 1 -> pickTransform(new MelodicTransform[]{
                        MelodicTransform.STEPWISE_SEQUENCE, MelodicTransform.RHYTHMIC_VARIATION, MelodicTransform.TRANSPOSITION
                    }, config.motifVariation, rng);
                    default -> (role == SectionRole.CLIMAX && (!directionActive || !Boolean.FALSE.equals(config.climaxApexLift)))
                        ? MelodicTransform.OCTAVE_ELEVATION
                        : MelodicTransform.DIMINUTION;
                };
                stepShift = (b == 1) ? (rng.nextBoolean() ? 1 : -1) : (b == 2 ? 2 : 0);
                octSteps = (role == SectionRole.CLIMAX && (!directionActive || !Boolean.FALSE.equals(config.climaxApexLift))) ? 1 : 0;
            } else {
                // Multi-phrase 4-bar Question (Antecedent) / Answer (Consequent) sentence design
                int phraseIdx = b / 4;
                int posInPhrase = b % 4;
                boolean antecedentPhrase = (phraseIdx % 2 == 0);
                boolean isLastBeforeFinal = (b == bars - 2);

                if (role == SectionRole.CLIMAX) {
                    int climaxOffset = Math.max(0, (b + 1) - sec.startBar);
                    boolean suppressOctaveLift = directionActive && Boolean.FALSE.equals(config.climaxApexLift);
                    fn = SentenceFunction.CONSEQUENT_PEAK;
                    if (!directionActive) {
                        // Exact Phase 5 climax planning
                        tr = switch (climaxOffset) {
                            case 0 -> suppressOctaveLift ? MelodicTransform.TRANSPOSITION : MelodicTransform.OCTAVE_ELEVATION;
                            case 1 -> (archetype == ArrangementArchetype.DRIVING_OSTINATO || rng.nextBoolean())
                                ? MelodicTransform.DIMINUTION : MelodicTransform.STEPWISE_SEQUENCE;
                            default -> (climaxOffset % 2 == 0 && !suppressOctaveLift)
                                ? MelodicTransform.OCTAVE_ELEVATION : MelodicTransform.TRANSPOSITION;
                        };
                        stepShift = (climaxOffset == 1) ? 2 : (climaxOffset == 2 ? 1 : 0);
                        octSteps = suppressOctaveLift ? 0 : 1;
                    } else {
                        // Phase 6.2 Sculpted Climax Apex (mood-aware approach -> ONE focal apex bar -> taper)
                        boolean isFocal = (b == focalApexBar);
                        boolean subduedAmbient = archetype == ArrangementArchetype.AMBIENT_DRIFT
                            && !"EPIC".equals(mood) && !"HOPEFUL".equals(mood) && !"DARK".equals(mood);
                        boolean intimateMode = "SAD".equals(mood) || subduedAmbient
                            || (archetype == ArrangementArchetype.INTIMATE_SOLO_BUILD
                                && !"EPIC".equals(mood) && !"HOPEFUL".equals(mood) && !Boolean.TRUE.equals(config.climaxApexLift));
                        boolean intenseOctave = !suppressOctaveLift && !intimateMode
                            && ("EPIC".equals(mood) || "HOPEFUL".equals(mood)
                                || archetype == ArrangementArchetype.DRIVING_OSTINATO
                                || (Boolean.TRUE.equals(config.climaxApexLift) && !"DARK".equals(mood)));

                        if (isFocal && !suppressOctaveLift) {
                            tr = intenseOctave ? MelodicTransform.OCTAVE_ELEVATION : MelodicTransform.STEPWISE_SEQUENCE;
                            octSteps = intenseOctave ? 1 : 0;
                            stepShift = "DARK".equals(mood) ? 5 : (intimateMode ? 4 : 3);
                        } else if (focalApexBar >= 0 && b < focalApexBar) {
                            tr = (climaxOffset % 2 == 0) ? MelodicTransform.STEPWISE_SEQUENCE : MelodicTransform.DIMINUTION;
                            octSteps = 0;
                            stepShift = Math.min(4, 2 + climaxOffset);
                        } else {
                            tr = (climaxOffset % 2 == 1) ? MelodicTransform.INVERSION : MelodicTransform.TRANSPOSITION;
                            octSteps = 0;
                            stepShift = "DARK".equals(mood) ? 2 : 1;
                        }
                    }
                } else if (posInPhrase == 3 && !isLastBeforeFinal) {
                    fn = SentenceFunction.HALF_CADENCE;
                    tr = MelodicTransform.AUGMENTATION;
                    stepShift = isSecondHalf ? 2 : (antecedentPhrase ? 1 : 0);
                } else if (role == SectionRole.RESOLUTION) {
                    fn = SentenceFunction.CONSEQUENT_RELEASE;
                    tr = (posInPhrase == 0)
                        ? (isSecondHalf && config.motifVariation >= 1 ? MelodicTransform.AUGMENTATION : MelodicTransform.STATEMENT)
                        : MelodicTransform.AUGMENTATION;
                    stepShift = isLastBeforeFinal ? -1 : 0;
                } else if (antecedentPhrase && !isSecondHalf) {
                    fn = switch (posInPhrase) {
                        case 0 -> SentenceFunction.ANTECEDENT_CALL;
                        case 1 -> SentenceFunction.ANTECEDENT_REPLY;
                        default -> SentenceFunction.ANTECEDENT_PREP;
                    };
                    tr = switch (posInPhrase) {
                        case 0 -> MelodicTransform.STATEMENT;
                        case 1 -> pickTransform(new MelodicTransform[]{
                            MelodicTransform.STEPWISE_SEQUENCE, MelodicTransform.RHYTHMIC_VARIATION, MelodicTransform.TRANSPOSITION
                        }, config.motifVariation, rng);
                        default -> pickTransform(new MelodicTransform[]{
                            MelodicTransform.TRANSPOSITION, MelodicTransform.DIMINUTION, MelodicTransform.INVERSION
                        }, config.motifVariation, rng);
                    };
                    stepShift = posInPhrase;
                } else {
                    // Consequent call & second-half motif development (> 8 bars develops motif rather than repeating first half)
                    fn = (posInPhrase == 0) ? SentenceFunction.CONSEQUENT_CALL : SentenceFunction.ANTECEDENT_REPLY;
                    if (isSecondHalf) {
                        tr = switch (posInPhrase) {
                            case 0 -> (role == SectionRole.BUILDUP)
                                ? MelodicTransform.STEPWISE_SEQUENCE
                                : MelodicTransform.TRANSPOSITION;
                            case 1 -> pickTransform(new MelodicTransform[]{
                                MelodicTransform.INVERSION, MelodicTransform.DIMINUTION, MelodicTransform.RHYTHMIC_VARIATION
                            }, Math.max(1, config.motifVariation), rng);
                            default -> MelodicTransform.STEPWISE_SEQUENCE;
                        };
                        stepShift = (role == SectionRole.BUILDUP ? 2 : 1) + (posInPhrase % 2);
                    } else {
                        tr = switch (posInPhrase) {
                            case 0 -> (role == SectionRole.BUILDUP ? MelodicTransform.TRANSPOSITION : MelodicTransform.STATEMENT);
                            case 1 -> pickTransform(new MelodicTransform[]{
                                MelodicTransform.RHYTHMIC_VARIATION, MelodicTransform.STEPWISE_SEQUENCE, MelodicTransform.INVERSION
                            }, config.motifVariation, rng);
                            default -> MelodicTransform.STEPWISE_SEQUENCE;
                        };
                        stepShift = (posInPhrase == 0 && role == SectionRole.BUILDUP) ? 2 : posInPhrase;
                    }
                }
            }

            if (config.motifVariation == 0 && tr == MelodicTransform.INVERSION) {
                tr = MelodicTransform.TRANSPOSITION;
            }
            plans.add(new BarPlan(b, fn, tr, stepShift, octSteps));
        }
        return plans;
    }

    private static int[] selectSignedRhythmForBar(
            int[] seedRhythm,
            BarPlan plan,
            ArrangementArchetype archetype,
            RhythmProfile profile,
            SectionRole role,
            boolean isHalfCadence,
            boolean isFinalBar,
            boolean directionActive,
            SceneTensionAnalyzer.SceneCompositionDirective sceneDir,
            int barIndex,
            Random rng) {

        if (sceneDir != null && sceneDir.active() && !isFinalBar) {
            SceneTensionAnalyzer.SuspenseTrajectory traj = sceneDir.trajectory();
            if (traj == SceneTensionAnalyzer.SuspenseTrajectory.ISOLATION) {
                if (role == SectionRole.INTRO || barIndex % 3 == 2) {
                    return rng.nextBoolean() ? new int[]{2, -6} : new int[]{-4, 2, -2};
                }
                if (role != SectionRole.CLIMAX) {
                    return rng.nextBoolean() ? new int[]{4, -4} : new int[]{2, -2, 2, -2};
                }
            } else if (traj == SceneTensionAnalyzer.SuspenseTrajectory.SUPERNATURAL_DREAD) {
                if (role == SectionRole.INTRO || (role == SectionRole.BUILDUP && barIndex % 2 == 1)) {
                    return rng.nextBoolean() ? new int[]{4, -4} : new int[]{-2, 2, -4};
                }
            } else if (traj == SceneTensionAnalyzer.SuspenseTrajectory.PSYCHOLOGICAL_BUILD) {
                if (barIndex % 4 == 3) {
                    return rng.nextBoolean() ? new int[]{-2, 2, 1, 1, 2} : new int[]{2, -2, 2, -2};
                }
            }
        }

        if (isFinalBar) {
            return FINAL_CADENCE_PATTERNS[rng.nextInt(FINAL_CADENCE_PATTERNS.length)].clone();
        }
        if (isHalfCadence) {
            // Driving ostinato maintains forward quarter/eighth motion into a brief Beat-4 breath
            if (archetype == ArrangementArchetype.DRIVING_OSTINATO && !(directionActive && profile == RhythmProfile.SPACIOUS)) {
                return rng.nextBoolean() ? new int[]{2, 2, 2, -2} : new int[]{4, -2, 1, 1};
            }
            if (archetype == ArrangementArchetype.AMBIENT_DRIFT || (directionActive && profile == RhythmProfile.SPACIOUS)) {
                return rng.nextBoolean() ? new int[]{6, -2} : new int[]{4, -4};
            }
            return HALF_CADENCE_PATTERNS[rng.nextInt(HALF_CADENCE_PATTERNS.length)].clone();
        }

        return switch (plan.transform) {
            case AUGMENTATION -> augmentRhythm(seedRhythm);
            case DIMINUTION -> (directionActive && profile == RhythmProfile.SPACIOUS)
                ? seedRhythm.clone()
                : diminishRhythm(seedRhythm, archetype, role, rng);
            case RHYTHMIC_VARIATION -> (archetype == ArrangementArchetype.AMBIENT_DRIFT
                    || (directionActive && profile == RhythmProfile.SPACIOUS))
                ? augmentRhythm(seedRhythm)
                : varyRhythmPreservingShape(seedRhythm, profile, rng);
            default -> {
                if (plan.sentenceFunction == SentenceFunction.ANTECEDENT_CALL) {
                    yield seedRhythm.clone();
                }
                if (directionActive && profile == RhythmProfile.SPACIOUS) {
                    yield augmentRhythm(seedRhythm);
                }
                if ((archetype == ArrangementArchetype.DRIVING_OSTINATO || (directionActive && profile == RhythmProfile.DRIVING))
                        && (role == SectionRole.BUILDUP || role == SectionRole.CLIMAX)) {
                    yield diminishRhythm(seedRhythm, archetype, role, rng);
                }
                if (archetype == ArrangementArchetype.AMBIENT_DRIFT && role != SectionRole.CLIMAX) {
                    yield augmentRhythm(seedRhythm);
                }
                // Keep seed motif rhythm strong in Statement/Sequence/Octave lift for high recognizability!
                if (plan.sentenceFunction == SentenceFunction.CONSEQUENT_CALL || rng.nextDouble() < 0.65) {
                    yield seedRhythm.clone();
                }
                yield varyRhythmPreservingShape(seedRhythm, profile, rng);
            }
        };
    }

    private static int[] augmentRhythm(int[] src) {
        if (src.length == 1) return new int[]{8};
        if (src.length == 2) return new int[]{src[0] >= 4 ? 6 : 4, src[0] >= 4 ? 2 : 4};
        if (src.length >= 4 && src[0] == 1 && src[1] == 1) {
            return new int[]{2, 2, 4};
        }
        if (src[0] == 2 && src.length >= 3) {
            return new int[]{4, 2, 2};
        }
        return new int[]{4, 4};
    }

    private static int[] diminishRhythm(int[] src, ArrangementArchetype archetype, SectionRole role, Random rng) {
        if (src.length >= 6) {
            return (archetype == ArrangementArchetype.DRIVING_OSTINATO && role == SectionRole.CLIMAX)
                ? new int[]{1, 1, 1, 1, 1, 1, 1, 1}
                : src.clone();
        }
        if (Arrays.equals(src, new int[]{4, 4})) {
            return new int[]{2, 2, 2, 2};
        }
        if (Arrays.equals(src, new int[]{2, 2, 4}) || Arrays.equals(src, new int[]{4, 2, 2})) {
            return rng.nextBoolean() ? new int[]{2, 1, 1, 2, 2} : new int[]{1, 1, 2, 1, 1, 2};
        }
        if (src.length == 4) {
            return rng.nextBoolean() ? new int[]{1, 1, 1, 1, 2, 2} : new int[]{2, 1, 1, 1, 1, 2};
        }
        return new int[]{2, 1, 1, 2, 2};
    }

    private static int[] varyRhythmPreservingShape(int[] src, RhythmProfile profile, Random rng) {
        if (Arrays.equals(src, new int[]{2, 2, 2, 2})) {
            return (profile == RhythmProfile.SYNCOPATED || rng.nextBoolean())
                ? new int[]{3, 1, 2, 2}
                : new int[]{2, 1, 1, 2, 2};
        }
        if (Arrays.equals(src, new int[]{2, 1, 1, 4})) {
            return rng.nextBoolean() ? new int[]{1, 2, 1, 4} : new int[]{2, 2, 1, 1, 2};
        }
        if (Arrays.equals(src, new int[]{3, 1, 2, 2})) {
            return rng.nextBoolean() ? new int[]{2, 2, 2, 2} : new int[]{1, 3, 2, 2};
        }
        if (Arrays.equals(src, new int[]{4, 2, 2})) {
            return rng.nextBoolean() ? new int[]{4, 1, 1, 2} : new int[]{2, 4, 2};
        }
        if (Arrays.equals(src, new int[]{4, 4})) {
            return new int[]{6, 2};
        }
        return src.clone();
    }

    private static int computeMotifTransformedPitch(
            MotifCell cell,
            BarPlan plan,
            int eventIndex,
            BeatRole beatRole,
            DiatonicChord barChord,
            int[] melodyPool,
            int octavePoolSpan,
            int previousPitch,
            int barRegister,
            ContourProfile contour,
            int bar,
            int totalBars,
            double ascWeight,
            double descWeight,
            int motifVariation,
            Random rng) {

        int mLen = cell.scaleStepOffsets.length;
        int relOffset;
        if (mLen == 1 && eventIndex > 0) {
            // Single-note motif expands across multi-note bars via contour prolongation instead of flat-pitch repetition
            int[] prolong = (contour == ContourProfile.DESCENDING)
                ? new int[]{0, -1, -2, -1, 0, -2, -1, 0}
                : new int[]{0, 2, 1, 3, 2, 4, 1, 0};
            relOffset = prolong[eventIndex % prolong.length];
        } else {
            int mIdx = eventIndex % mLen;
            relOffset = cell.scaleStepOffsets[mIdx];
        }

        if (plan.transform == MelodicTransform.INVERSION) {
            relOffset = -relOffset;
        }

        int totalStepShift = plan.scaleStepShift;
        if (plan.transform == MelodicTransform.STEPWISE_SEQUENCE && eventIndex >= mLen) {
            totalStepShift += 1;
        }
        if (plan.octaveStepOffset > 0) {
            totalStepShift += octavePoolSpan;
        }

        // Subtle phrase contour bias at high variation
        if (motifVariation >= 2 && rng.nextDouble() < 0.25) {
            double arc = phraseArcFactor(bar, totalBars, contour);
            if (arc > 0.7 && ascWeight >= 1.0) totalStepShift += 1;
            else if (arc < 0.25 && descWeight >= 1.0) totalStepShift -= 1;
        }

        int targetIdx = clamp(cell.anchorPoolIndex + relOffset + totalStepShift, 0, melodyPool.length - 1);
        int pitch = melodyPool[targetIdx];

        // Keep pitch anchored to register if elevated outside comfortable treble range
        if (pitch > 86) pitch = nearestPoolPitch(melodyPool, pitch - 12);
        if (pitch < 48) pitch = nearestPoolPitch(melodyPool, pitch + 12);

        if (beatRole == BeatRole.DOWNBEAT_ANCHOR || beatRole == BeatRole.SECONDARY_ACCENT) {
            // Metric accents lock to chord tones of current barChord while preserving direction
            pitch = chooseChordToneNearest(melodyPool, barChord, pitch, barRegister, false);
        } else if (beatRole == BeatRole.WEAK_SUBDIVISION && motifVariation >= 1 && !barChord.containsPitchClass(pitch)) {
            // Leave intentional passing/neighbor non-chord tone if smooth from previousPitch
            if (Math.abs(poolIndexOf(melodyPool, pitch) - poolIndexOf(melodyPool, previousPitch)) > 2) {
                int dir = Integer.signum(pitch - previousPitch);
                if (dir == 0) dir = 1;
                pitch = melodyPool[clamp(poolIndexOf(melodyPool, previousPitch) + dir, 0, melodyPool.length - 1)];
            }
        }
        return pitch;
    }

    private static int chooseFreePhrasePitch(
            int[] melodyPool,
            DiatonicChord barChord,
            int previous,
            BeatRole beatRole,
            int barRegister,
            ContourProfile contour,
            int bar,
            int totalBars,
            double ascWeight,
            double descWeight,
            Random rng) {

        double arc = phraseArcFactor(bar, totalBars, contour);
        int targetCenter = clamp((int) Math.round(barRegister + (arc - 0.4) * 8), 53, 80);

        if (beatRole == BeatRole.DOWNBEAT_ANCHOR) {
            return chooseChordToneNearest(melodyPool, barChord, previous, targetCenter, false);
        }

        double[] weights = new double[melodyPool.length];
        double total = 0;
        for (int i = 0; i < melodyPool.length; i++) {
            int p = melodyPool[i];
            int interval = Math.abs(p - previous);
            double w = 1.0;
            if (interval >= 1 && interval <= 2) w *= 3.2;
            else if (interval <= 5) w *= 2.0;
            else if (interval <= 9) w *= 0.8;
            else w *= 0.2;

            if (p > previous) w *= ascWeight;
            else if (p < previous) w *= descWeight;

            if (barChord.containsPitchClass(p)) {
                w *= (beatRole == BeatRole.SECONDARY_ACCENT ? 2.6 : 1.7);
            }
            if (Math.abs(p - targetCenter) <= 5) w *= 1.45;
            weights[i] = w;
            total += w;
        }
        double r = rng.nextDouble() * total;
        for (int i = 0; i < weights.length; i++) {
            r -= weights[i];
            if (r <= 0) return melodyPool[i];
        }
        return melodyPool[melodyPool.length / 2];
    }

    private static int[] chooseSeedRhythm(
            EngineConfig config, RhythmProfile profile, ArrangementArchetype archetype, Random rng) {
        if (!config.motifEnabled) {
            return MOTIF_SEED_RHYTHMS[rng.nextInt(4)].clone();
        }
        int mLen = config.motifLength;
        if (mLen == 1) {
            // Deliberate 1-note motif behavior: sustained cantus bell for Ambient/Intimate, or active continuation rhythm for kinetic styles
            if (archetype == ArrangementArchetype.AMBIENT_DRIFT
                    || archetype == ArrangementArchetype.INTIMATE_SOLO_BUILD) {
                return new int[]{8};
            }
            return (archetype == ArrangementArchetype.DRIVING_OSTINATO)
                ? new int[]{4, 2, 2}
                : (rng.nextBoolean() ? new int[]{4, 2, 2} : new int[]{4, 4});
        }
        // Match motifLength accurately when choosing seed rhythm length when possible
        List<int[]> exact = new ArrayList<>();
        List<int[]> fallback = new ArrayList<>();

        for (int[] pat : MOTIF_SEED_RHYTHMS) {
            if (pat.length == mLen) {
                exact.add(pat);
            } else if (pat.length >= Math.min(mLen, 5)) {
                fallback.add(pat);
            }
        }
        if (!exact.isEmpty()) {
            // Bias selection subtly by archetype
            if (mLen == 4) {
                return switch (archetype) {
                    case DRIVING_OSTINATO -> exact.get(rng.nextDouble() < 0.6 ? Math.min(2, exact.size() - 1) : rng.nextInt(exact.size())).clone();
                    case AMBIENT_DRIFT -> exact.get(rng.nextDouble() < 0.6 ? Math.min(1, exact.size() - 1) : rng.nextInt(exact.size())).clone();
                    default -> exact.get(rng.nextInt(exact.size())).clone();
                };
            }
            return exact.get(rng.nextInt(exact.size())).clone();
        }
        return fallback.isEmpty()
            ? MOTIF_SEED_RHYTHMS[0].clone()
            : fallback.get(rng.nextInt(fallback.size())).clone();
    }

    private static int chooseShapeIndex(ContourProfile contour, Random rng) {
        return switch (contour) {
            case ASCENDING -> rng.nextBoolean() ? 2 : (rng.nextBoolean() ? 4 : 6);
            case DESCENDING -> rng.nextBoolean() ? 5 : 7;
            case WAVE -> rng.nextBoolean() ? 3 : 5;
            case CLIMAX_LATE -> rng.nextBoolean() ? 4 : 1;
            default -> rng.nextInt(SHAPE_TEMPLATES.length);
        };
    }

    /**
     * Derives the motif classification strictly from the realized pitches and offsets
     * after chord-tone locking and variation, so labels never overclaim intervals.
     */
    private static String deriveMotifIdentity(List<Integer> pitches, int[] offsets) {
        int n = pitches.size();
        if (n <= 1) {
            return "SINGLE_TONE_BELL";
        }

        int p0 = pitches.get(0);
        int pLast = pitches.get(n - 1);
        int openingSemi = pitches.get(1) - p0;
        int netSemi = pLast - p0;
        int netSteps = offsets[n - 1] - offsets[0];

        int minP = p0;
        int maxP = p0;
        int peakIdx = 0;
        int maxAdjSemi = 0;
        int upMoves = 0;
        int downMoves = 0;
        int sameMoves = 0;
        int upSemis = 0;
        int downSemis = 0;

        for (int i = 1; i < n; i++) {
            int cur = pitches.get(i);
            int prev = pitches.get(i - 1);
            int diff = cur - prev;
            maxAdjSemi = Math.max(maxAdjSemi, Math.abs(diff));
            if (diff > 0) {
                upMoves++;
                upSemis += diff;
            } else if (diff < 0) {
                downMoves++;
                downSemis += (-diff);
            } else {
                sameMoves++;
            }
            if (cur > maxP) {
                maxP = cur;
                peakIdx = i;
            }
            if (cur < minP) {
                minP = cur;
            }
        }
        int span = maxP - minP;

        if (span == 0 || sameMoves >= n - 1) {
            return "REPEATED_PULSE";
        }
        // Genuine fifth-region opening leap (dim5 / P5 / min6: 6..8 semitones)
        if (Math.abs(openingSemi) >= 6 && Math.abs(openingSemi) <= 8) {
            return "FIFTH_LEAP";
        }
        // Recognisable rising triadic contour across first 3+ notes
        if (n >= 3 && (pitches.get(1) - p0) >= 2 && (pitches.get(2) - pitches.get(1)) >= 2
                && (pitches.get(2) - p0) >= 5 && netSemi >= 3) {
            return "TRIAD_RISE";
        }
        // Genuinely descending cascade contour
        if (n >= 3 && netSemi <= -2 && netSteps < 0 && downMoves >= upMoves
                && downSemis >= upSemis + 2 && peakIdx < n - 1) {
            return "CASCADE";
        }
        if (maxAdjSemi >= 6) {
            return "WIDE_LEAP";
        }
        if (n >= 3 && peakIdx > 0 && peakIdx < n - 1 && (maxP - p0) >= 2 && (maxP - pLast) >= 2) {
            return "ARCH_CONTOUR";
        }
        if (upMoves >= 1 && downMoves >= 1 && span >= 2 && Math.abs(netSemi) <= 3) {
            return "PENDULUM_WAVE";
        }
        if (netSemi >= 2 && upSemis > downSemis) {
            return "ASCENDING_LINE";
        }
        if (netSemi <= -2 && downSemis > upSemis) {
            return "DESCENDING_LINE";
        }
        return "STEPWISE_TURN";
    }

    private static MelodicTransform pickTransform(MelodicTransform[] choices, int variation, Random rng) {
        if (variation == 0) return choices[0];
        return choices[rng.nextInt(choices.length)];
    }

    private static BeatRole classifyBeatRole(
            int cumulativeEighths, int[] signedRhythm, int idx, boolean isHalfCadence, boolean isFinalBar) {
        if (cumulativeEighths == 0) {
            return BeatRole.DOWNBEAT_ANCHOR;
        }
        // Events following a breathing rest at end of a half cadence act as pickup notes into the next bar
        if (isHalfCadence && idx > 0 && signedRhythm[idx - 1] < 0) {
            return BeatRole.PICKUP;
        }
        if (isFinalBar && idx == signedRhythm.length - 1) {
            return BeatRole.CADENTIAL_ARRIVAL;
        }
        if (cumulativeEighths == 4) {
            return BeatRole.SECONDARY_ACCENT;
        }
        if (cumulativeEighths % 2 == 0) {
            return BeatRole.METRIC_PASSING;
        }
        return BeatRole.WEAK_SUBDIVISION;
    }

    private static boolean isLastBeforeFinalSounding(int[] signedRhythm, int idx) {
        int lastSoundingIdx = -1;
        int prevSoundingIdx = -1;
        for (int k = 0; k < signedRhythm.length; k++) {
            if (signedRhythm[k] > 0) {
                prevSoundingIdx = lastSoundingIdx;
                lastSoundingIdx = k;
            }
        }
        return idx == prevSoundingIdx;
    }

    private static boolean isCadentialRestPoint(int[] signedRhythm, int idx) {
        return idx == 0 || (idx + 1 < signedRhythm.length && signedRhythm[idx + 1] < 0);
    }

    private static int resolveStepwiseToChordTone(
            int[] melodyPool, DiatonicChord chord, int prevPitch, int prefCenter, boolean directionActive) {
        if (!directionActive) {
            // Exact Phase 5 pool-index distance stepwise resolution
            int prevIdx = poolIndexOf(melodyPool, prevPitch);
            int best = prevPitch;
            int bestScore = Integer.MAX_VALUE;
            for (int i = 0; i < melodyPool.length; i++) {
                if (!chord.containsPitchClass(melodyPool[i])) continue;
                int stepDist = Math.abs(i - prevIdx);
                if (stepDist == 0) stepDist = 2; // encourage resolution motion
                int score = stepDist * 4 + Math.abs(melodyPool[i] - prefCenter) / 4;
                if (score < bestScore) {
                    bestScore = score;
                    best = melodyPool[i];
                }
            }
            return best;
        }
        int best = prevPitch;
        int bestScore = Integer.MAX_VALUE;
        for (int p : melodyPool) {
            if (!chord.containsPitchClass(p)) continue;
            int semiDist = Math.abs(p - prevPitch);
            if (semiDist == 0) semiDist = 7; // penalize unison repeats so genuine stepwise chord-tone motion wins
            int widePenalty = (semiDist > 5) ? 40 : 0;
            int score = widePenalty + semiDist * 6 + Math.abs(p - prefCenter) / 8;
            if (score < bestScore) {
                bestScore = score;
                best = p;
            }
        }
        return best;
    }

    private static int chooseChordToneNearest(
            int[] melodyPool, DiatonicChord chord, int targetPitch, int registerBias, boolean avoidOctaveJump) {
        int best = targetPitch;
        int bestScore = Integer.MAX_VALUE;
        for (int p : melodyPool) {
            if (!chord.containsPitchClass(p)) continue;
            int dist = Math.abs(p - targetPitch);
            if (avoidOctaveJump && dist > 9) dist += 12;
            int score = dist * 2 + Math.abs(p - registerBias) / 2;
            if (score < bestScore) {
                bestScore = score;
                best = p;
            }
        }
        return best;
    }

    private static int chooseChordToneNearestExcluding(
            int[] melodyPool, DiatonicChord chord, int targetPitch, int registerBias, int forbiddenPitch) {
        int best = -1;
        int bestScore = Integer.MAX_VALUE;
        for (int p : melodyPool) {
            if (!chord.containsPitchClass(p) || p == forbiddenPitch) continue;
            int dist = Math.abs(p - targetPitch);
            int score = dist * 2 + Math.abs(p - registerBias) / 2;
            if (score < bestScore) {
                bestScore = score;
                best = p;
            }
        }
        return best >= 0 ? best : chooseChordToneNearest(melodyPool, chord, targetPitch, registerBias, false);
    }

    private static int choosePassingApproachPitch(int[] melodyPool, int prevPitch, int nextTarget) {
        int targetIdx = poolIndexOf(melodyPool, nextTarget);
        int approachIdx = prevPitch <= nextTarget
            ? Math.max(0, targetIdx - 1)
            : Math.min(melodyPool.length - 1, targetIdx + 1);
        return melodyPool[approachIdx];
    }

    private static int chooseCadentialApproachPitch(int[] melodyPool, int previous, int targetTonic, Random rng) {
        int tonicIdx = poolIndexOf(melodyPool, targetTonic);
        List<Integer> candidates = new ArrayList<>(3);
        if (tonicIdx - 1 >= 0) candidates.add(melodyPool[tonicIdx - 1]);
        if (tonicIdx + 1 < melodyPool.length) candidates.add(melodyPool[tonicIdx + 1]);
        if (tonicIdx - 2 >= 0) candidates.add(melodyPool[tonicIdx - 2]);
        if (candidates.isEmpty()) return targetTonic;
        candidates.sort(Comparator.comparingInt(p -> Math.abs(p - previous)));
        return candidates.get(rng.nextInt(Math.min(2, candidates.size())));
    }

    private static int computeMetricVelocity(
            int moodBaseVel, double barDyn, BeatRole beatRole, SectionRole sectionRole,
            int eighths, boolean isFinalNote, Random rng) {
        if (isFinalNote) {
            return clamp((int) Math.round(moodBaseVel * 0.72), 40, 96);
        }
        int metricDelta = switch (beatRole) {
            case DOWNBEAT_ANCHOR -> (sectionRole == SectionRole.BUILDUP || sectionRole == SectionRole.CLIMAX) ? 7 : 4;
            case SECONDARY_ACCENT -> 2;
            case METRIC_PASSING -> -2;
            case WEAK_SUBDIVISION -> -5;
            case PICKUP -> -1;
            case CADENTIAL_ARRIVAL -> -4;
        };
        if (sectionRole == SectionRole.CLIMAX && eighths >= 3) {
            metricDelta += 4;
        }
        int vel = (int) Math.round(moodBaseVel * barDyn) + metricDelta + rng.nextInt(5) - 2;
        return clamp(vel, 36, 122);
    }

    private static int chooseLegacyRegisterAnchor(ContourProfile contour, ArrangementArchetype archetype, Random rng) {
        int base = switch (contour) {
            case ASCENDING -> 59 + rng.nextInt(4);
            case DESCENDING -> 68 + rng.nextInt(4);
            default -> 61 + rng.nextInt(7);
        };
        return switch (archetype) {
            case INTIMATE_SOLO_BUILD -> base - 2;
            case AMBIENT_DRIFT -> base + 2;
            case DRIVING_OSTINATO -> clamp(base, 57, 66);
            default -> base;
        };
    }

    private static int chooseRegisterAnchor(
            ContourProfile contour, ArrangementArchetype archetype, int moodCenter, Random rng) {
        int base = switch (contour) {
            case ASCENDING -> moodCenter - 4 + rng.nextInt(4);
            case DESCENDING -> moodCenter + 3 + rng.nextInt(4);
            default -> (moodCenter - 2) + rng.nextInt(5);
        };
        int clampedBase = clamp(base, 56, 73);
        return switch (archetype) {
            case INTIMATE_SOLO_BUILD -> clampedBase - 2;
            case AMBIENT_DRIFT -> clampedBase + 2;
            case DRIVING_OSTINATO -> clamp(clampedBase, 57, 67);
            default -> clampedBase;
        };
    }

    private static double phraseArcFactor(int bar, int totalBars, ContourProfile contour) {
        double pos = totalBars <= 1 ? 0.5 : (double) bar / (totalBars - 1);
        return switch (contour) {
            case ARCH -> Math.sin(pos * Math.PI);
            case ASCENDING -> pos;
            case DESCENDING -> 1.0 - pos;
            case WAVE -> 0.5 + 0.5 * Math.sin(pos * Math.PI * 2.0);
            case CLIMAX_LATE -> pos < 0.72 ? (pos / 0.72) : Math.max(0.2, 1.0 - (pos - 0.72) / 0.28);
        };
    }

    private static double computeBarDynFactor(
            int barZeroBased, SectionArcInfo sec, ArrangementArchetype archetype, boolean directionActive) {
        return CinematicEngineCore.computeBarDynamicFactor(barZeroBased, sec, archetype, directionActive);
    }

    private static int sectionRegisterOffset(SectionRole role, ArrangementArchetype archetype) {
        int base = switch (role) {
            case INTRO -> -3;
            case BUILDUP -> 2;
            case CLIMAX -> 6;
            case RESOLUTION -> -1;
        };
        if (archetype == ArrangementArchetype.AMBIENT_DRIFT && role == SectionRole.CLIMAX) base += 2;
        return base;
    }

    private static SectionArcInfo sectionForBar(List<SectionArcInfo> sections, int barOneBased) {
        for (SectionArcInfo s : sections) {
            if (barOneBased >= s.startBar && barOneBased <= s.endBar) return s;
        }
        return sections.get(sections.size() - 1);
    }

    private static SectionRole parseSectionRole(String raw) {
        if (raw == null || raw.isBlank()) return SectionRole.BUILDUP;
        try {
            return SectionRole.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return SectionRole.BUILDUP;
        }
    }

    private static int nearestTonic(int[] melodyPool, int tonic, int around) {
        int best = melodyPool[0];
        int distance = Integer.MAX_VALUE;
        for (int p : melodyPool) {
            if (Math.floorMod(p, 12) == tonic && Math.abs(p - around) < distance) {
                best = p;
                distance = Math.abs(p - around);
            }
        }
        return best;
    }

    private static int nearestChordPcInPool(int[] melodyPool, int targetPc, int around) {
        int best = melodyPool[0];
        int bestDist = Integer.MAX_VALUE;
        for (int p : melodyPool) {
            if (Math.floorMod(p, 12) == Math.floorMod(targetPc, 12)) {
                int dist = Math.abs(p - around);
                if (dist < bestDist) {
                    bestDist = dist;
                    best = p;
                }
            }
        }
        return best;
    }

    private static int nearestPoolPitch(int[] melodyPool, int target) {
        int best = melodyPool[0];
        int distance = Integer.MAX_VALUE;
        for (int p : melodyPool) {
            int d = Math.abs(p - target);
            if (d < distance) {
                distance = d;
                best = p;
            }
        }
        return best;
    }

    private static int poolIndexOf(int[] melodyPool, int pitch) {
        int bestIdx = 0;
        int bestDist = Integer.MAX_VALUE;
        for (int i = 0; i < melodyPool.length; i++) {
            int d = Math.abs(melodyPool[i] - pitch);
            if (d < bestDist) {
                bestDist = d;
                bestIdx = i;
            }
        }
        return bestIdx;
    }

    private static int lastSoundingPitch(List<NoteEvent> events, int fallback) {
        for (int i = events.size() - 1; i >= 0; i--) {
            if (events.get(i).pitch >= 0) return events.get(i).pitch;
        }
        return fallback;
    }

    private static int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }
}
