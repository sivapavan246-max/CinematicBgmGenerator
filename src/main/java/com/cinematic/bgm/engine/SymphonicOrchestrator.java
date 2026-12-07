package com.cinematic.bgm.engine;

import com.cinematic.bgm.audio.OrchestralInstrumentCatalog;
import com.cinematic.bgm.engine.CinematicEngineCore.ArrangementData;
import com.cinematic.bgm.engine.CinematicEngineCore.DiatonicChord;
import com.cinematic.bgm.engine.CinematicEngineCore.EngineConfig;
import com.cinematic.bgm.engine.CinematicEngineCore.ExpressionEvent;
import com.cinematic.bgm.engine.CinematicEngineCore.NoteEvent;
import com.cinematic.bgm.engine.CinematicEngineCore.SectionArcInfo;
import com.cinematic.bgm.engine.CinematicEngineCore.SectionRole;
import com.cinematic.bgm.engine.CinematicEngineCore.TrackNoteInfo;
import com.cinematic.bgm.engine.MoodCompositionProfile.MoodSpec;
import com.cinematic.bgm.engine.MoodCompositionProfile.NarrativeStage;
import com.cinematic.bgm.engine.OrchestrationIntelligenceEngine.BarOrchestrationState;
import com.cinematic.bgm.engine.SceneTensionAnalyzer.OrchestrationConstraint;
import com.cinematic.bgm.engine.SceneTensionAnalyzer.SceneCompositionDirective;
import com.cinematic.bgm.engine.SceneTensionAnalyzer.SuspenseTrajectory;

import java.util.*;

/**
 * Phase 7.2 Full Hollywood Symphonic Orchestrator.
 * Uses {@link OrchestralInstrumentCatalog}, {@link MoodCompositionProfile}, and shared
 * {@link BarOrchestrationState} contexts to distribute motif melody, counterlines,
 * inner voice leading, brass thematic accents, and purposeful Bank 128 percussion
 * across the 18 curated FluidR3 GM presets without register mud or flat loud tutti.
 */
public final class SymphonicOrchestrator {

    private static final int PPQ = CinematicEngineCore.PPQ;
    private static final int EIGHTH = CinematicEngineCore.EIGHTH;

    private SymphonicOrchestrator() {}

    public static void populateSymphonicArrangement(
            ArrangementData data,
            CinematicEngineCore.Composition c,
            List<DiatonicChord> barChords,
            List<SectionArcInfo> sections,
            int[] pitchClasses,
            EngineConfig config,
            String tonicName,
            int moodBaseVelocity,
            double secondsPerTick) {

        List<BarOrchestrationState> states = OrchestrationIntelligenceEngine.prepareBarStates(
            c, barChords, sections, pitchClasses, config, tonicName, moodBaseVelocity, secondsPerTick
        );

        MoodSpec moodSpec = MoodCompositionProfile.resolve(config.mood);
        SceneCompositionDirective sceneDir = (c.sceneDirective != null && c.sceneDirective.active())
            ? c.sceneDirective
            : SceneTensionAnalyzer.analyze(config);
        boolean tensionMode = sceneDir.active();
        SuspenseTrajectory traj = sceneDir.trajectory();
        OrchestrationConstraint oc = sceneDir.constraints();

        boolean allowBrass = !Boolean.FALSE.equals(config.addBrass);
        boolean allowPerc = !Boolean.FALSE.equals(config.addPercussion);

        // Assign guaranteed non-colliding MIDI channel between timpani, pizzicato (8), muted_trumpet (14), and trumpet (11)
        boolean pizzPotential = (moodSpec.favorPizzicatoPulse() || oc.preferPizzicatoOstinato()) && config.addStrings;
        int timpaniChannel = pizzPotential
            ? ((!oc.allowHeroicBrassChoir() || "THRILLER".equals(moodSpec.moodKey()) || "HORROR".equals(moodSpec.moodKey())) ? 11 : 14)
            : 8;

        Map<String, Integer> lastPitchByTrack = new HashMap<>();
        int[] prevPadVoices = null;
        int prevPianoLh = -1;
        int soundingNotes = 0;

        int climaxStartBar = -1;
        for (SectionArcInfo sec : sections) {
            if (SectionRole.CLIMAX.name().equals(sec.role) && climaxStartBar < 0) {
                climaxStartBar = sec.startBar - 1;
            }
        }

        for (BarOrchestrationState state : states) {
            int b = state.barIndex;
            SectionArcInfo sec = sectionForBar(sections, state.barNumber);
            NarrativeStage stage = resolveNarrativeStage(sec, state);
            boolean isIntro = stage == NarrativeStage.INTRODUCTION;
            boolean isTheme = stage == NarrativeStage.THEME_PRESENTATION;
            boolean isDev = stage == NarrativeStage.THEME_DEVELOPMENT;
            boolean isBuild = stage == NarrativeStage.EMOTIONAL_BUILD;
            boolean isClimax = stage == NarrativeStage.CLIMAX;
            boolean isResolution = stage == NarrativeStage.RESOLUTION_ENDING;

            Random barRng = new Random(state.barOrchestrationSeed ^ 0x72A91E35L);
            double dyn = computeSymphonicDynamicCurve(state, stage, moodSpec);
            DiatonicChord chord = state.chord;

            // 1. Piano (Lead intro / arpeggiated support; yields melodic spotlight during Climax swell or stays sparse in Horror/Isolation)
            OrchestrationIntelligenceEngine.PianoBarResult pianoRes =
                OrchestrationIntelligenceEngine.buildPianoBarWithCarry(state, prevPianoLh);
            prevPianoLh = pianoRes.lastLhAnchor();
            for (TrackNoteInfo pn : pianoRes.notes()) {
                if (pn.pitch >= 0) {
                    if (tensionMode && oc.preferSparsePiano() && (isIntro || isResolution || b % 2 == 1) && pn.pitch < 60) {
                        // Drop dense left-hand chord mud in sparse horror/thriller textures
                        continue;
                    }
                    int scaledVel = isClimax && allowBrass
                        ? clamp((int) Math.round(pn.velocity * 0.82), 45, 98)
                        : pn.velocity;
                    pn.velocity = scaledVel;
                    data.notes.add(pn);
                    soundingNotes++;
                } else {
                    data.notes.add(pn);
                }
            }
            markActive(sec, "piano");

            // 2. Contrabass (Low drone foundation in horror/isolation, ticking root in countdown, normal anchor otherwise)
            boolean bassOn = config.addBass && (tensionMode
                ? (traj == SuspenseTrajectory.ISOLATION ? (isIntro || b % 2 == 0 || isClimax) : true)
                : (!isIntro || "DARK".equals(moodSpec.moodKey()) || "EPIC".equals(moodSpec.moodKey())));
            if (bassOn) {
                OrchestrationIntelligenceEngine.BassBarResult bassRes =
                    OrchestrationIntelligenceEngine.buildBassBar(state, lastPitchByTrack.getOrDefault("bass", -1));
                for (TrackNoteInfo bn : bassRes.notes()) {
                    bn.pitch = clampIntoRange(bn.pitch, 28, 50);
                    double droneScale = (tensionMode && oc.preferLowDrones()) ? 0.68 : (0.85 + 0.25 * dyn);
                    bn.velocity = clamp((int) Math.round(bn.velocity * droneScale), 34, 102);
                    soundingNotes++;
                }
                data.notes.addAll(bassRes.notes());
                if (bassRes.lastPitch() > 0) lastPitchByTrack.put("bass", clampIntoRange(bassRes.lastPitch(), 28, 50));
                if (!bassRes.notes().isEmpty()) markActive(sec, "bass");
            }

            // 3. Cello (Lyrical counterline & low-mid tension anchor)
            boolean celloOn = config.addCello && (tensionMode
                ? (traj == SuspenseTrajectory.ISOLATION ? (!isIntro && b % 2 == 1) : (traj == SuspenseTrajectory.SUPERNATURAL_DREAD ? (isTheme || isDev || isBuild) : !isIntro))
                : (moodSpec.favorSoloCelloCounter() || !isIntro || isResolution));
            if (celloOn) {
                OrchestrationIntelligenceEngine.CelloBarResult celloRes =
                    OrchestrationIntelligenceEngine.buildCelloBar(state, lastPitchByTrack.getOrDefault("cello", -1));
                for (TrackNoteInfo cn : celloRes.notes()) {
                    cn.pitch = clampIntoRange(cn.pitch, 36, tensionMode ? 58 : 64);
                    if (tensionMode && oc.preferLowDrones()) {
                        cn.velocity = clamp((int) Math.round(cn.velocity * 0.78), 36, 86);
                    }
                    soundingNotes++;
                }
                data.notes.addAll(celloRes.notes());
                if (celloRes.lastPitch() > 0) lastPitchByTrack.put("cello", clampIntoRange(celloRes.lastPitch(), 36, 64));
                if (!celloRes.notes().isEmpty()) markActive(sec, "cello");
            }

            // 4. Warm Pad (Low atmospheric drone in suspense/horror, subtle glue otherwise)
            boolean padOn = config.addPads && (tensionMode
                ? (isIntro || isResolution || (traj == SuspenseTrajectory.SUPERNATURAL_DREAD && isTheme))
                : (isIntro || isResolution || isTheme));
            if (padOn) {
                OrchestrationIntelligenceEngine.PadBarResult padRes =
                    OrchestrationIntelligenceEngine.buildPadBar(state, prevPadVoices);
                prevPadVoices = padRes.lastVoices();
                for (TrackNoteInfo pd : padRes.notes()) {
                    double pScale = tensionMode ? 0.62 : 0.85;
                    pd.velocity = clamp((int) Math.round(pd.velocity * pScale), 28, 82);
                    soundingNotes++;
                }
                data.notes.addAll(padRes.notes());
                if (!padRes.notes().isEmpty()) markActive(sec, "pad");
            }

            if (config.addStrings) {
                // 5. Violin (Soaring upper-register theme — suppressed in thriller/horror/isolation when allowSoaringViolinTheme=false)
                boolean violinOn = !isIntro && (!tensionMode || oc.allowSoaringViolinTheme());
                if (violinOn) {
                    int prevVln = lastPitchByTrack.getOrDefault("violin", 72);
                    List<TrackNoteInfo> vlnNotes = buildViolinLine(state, dyn, prevVln, isTheme, isClimax, isResolution);
                    data.notes.addAll(vlnNotes);
                    soundingNotes += vlnNotes.size();
                    if (!vlnNotes.isEmpty()) lastPitchByTrack.put("violin", vlnNotes.get(vlnNotes.size() - 1).pitch);
                    markActive(sec, "violin");
                    emitSwellExpression(data.expressionEvents, "violin", 5, state, dyn, true);
                }

                // 6. Viola (Smooth inner-voice support — skipped in ISOLATION; selective in dread/thriller)
                boolean violaOn = tensionMode
                    ? (traj != SuspenseTrajectory.ISOLATION && (isBuild || isClimax || (traj == SuspenseTrajectory.COUNTDOWN_SUSPENSE && isDev)))
                    : (isTheme || isDev || isBuild || isClimax || isResolution);
                if (violaOn) {
                    int prevVla = lastPitchByTrack.getOrDefault("viola", 57);
                    List<TrackNoteInfo> vlaNotes = buildVoiceLedInnerLine(
                        "viola", 6, 41, state, chord, prevVla, 48, 67,
                        isResolution ? 8 : 4, clamp((int) Math.round((tensionMode ? 52 : 62) * dyn + 14), 40, 88)
                    );
                    data.notes.addAll(vlaNotes);
                    soundingNotes += vlaNotes.size();
                    if (!vlaNotes.isEmpty()) lastPitchByTrack.put("viola", vlaNotes.get(vlaNotes.size() - 1).pitch);
                    markActive(sec, "viola");
                }

                // 7. Slow Strings (000:049 emotional warm background bed)
                if (moodSpec.favorSlowStringsGlue() && !tensionMode && (isIntro || isBuild || isClimax || isResolution)) {
                    int prevSlow = lastPitchByTrack.getOrDefault("slow_strings", 64);
                    List<TrackNoteInfo> slowNotes = buildVoiceLedInnerLine(
                        "slow_strings", 10, 49, state, chord, prevSlow, 55, 76,
                        8, clamp((int) Math.round(58 * dyn + 14), 40, 88)
                    );
                    data.notes.addAll(slowNotes);
                    soundingNotes += slowNotes.size();
                    if (!slowNotes.isEmpty()) lastPitchByTrack.put("slow_strings", slowNotes.get(slowNotes.size() - 1).pitch);
                    markActive(sec, "slow_strings");
                }

                // 8. Tremolo Strings (000:044 tension & suspense shimmer)
                boolean tremOn = tensionMode
                    ? (oc.preferTremoloCluster() && (traj == SuspenseTrajectory.ISOLATION ? (isDev && b % 2 == 0) : (isTheme || isDev || isBuild || isClimax)))
                    : (moodSpec.favorTremoloTension() && (isDev || isBuild || isClimax));
                if (tremOn) {
                    int prevTrem = lastPitchByTrack.getOrDefault("tremolo_strings", 67);
                    int tremVel = clamp((int) Math.round((tensionMode ? 56 : 64) * dyn + (isClimax ? 14 : 8)), 42, 92);
                    List<TrackNoteInfo> tremNotes = buildVoiceLedInnerLine(
                        "tremolo_strings", 7, 44, state, chord, prevTrem, 57, 79, 4, tremVel
                    );
                    data.notes.addAll(tremNotes);
                    soundingNotes += tremNotes.size();
                    if (!tremNotes.isEmpty()) lastPitchByTrack.put("tremolo_strings", tremNotes.get(tremNotes.size() - 1).pitch);
                    markActive(sec, "tremolo_strings");
                    emitSwellExpression(data.expressionEvents, "tremolo_strings", 7, state, dyn, false);
                }

                // 9. Pizzicato Strings (000:045 rhythmic pulse in Theme/Dev/Build or ticking countdown ostinato)
                boolean pizzOn = tensionMode
                    ? (oc.preferPizzicatoOstinato() && !isFinalBar(state) && (traj == SuspenseTrajectory.COUNTDOWN_SUSPENSE ? !isResolution : (isTheme || isDev || isBuild)))
                    : (moodSpec.favorPizzicatoPulse() && (isTheme || isDev || isBuild) && !isFinalBar(state));
                if (pizzOn) {
                    List<TrackNoteInfo> pizzNotes = buildPizzicatoPulse(state, chord, dyn, barRng);
                    data.notes.addAll(pizzNotes);
                    soundingNotes += pizzNotes.size();
                    markActive(sec, "pizzicato_strings");
                }
            }

            // 10. Brass Choir (Restricted in horror/isolation/psychological thriller to prevent heroic war-march feel)
            if (allowBrass) {
                boolean hornOn = tensionMode
                    ? (traj == SuspenseTrajectory.COUNTDOWN_SUSPENSE ? (isBuild || isClimax) : (traj == SuspenseTrajectory.PSYCHOLOGICAL_BUILD && isClimax))
                    : ((isDev || isBuild || isClimax) && (!"SAD".equals(moodSpec.moodKey()) || isClimax));
                if (hornOn) {
                    int prevHn = lastPitchByTrack.getOrDefault("horn", 55);
                    List<TrackNoteInfo> hornNotes = buildHornLine(state, chord, dyn, prevHn, isClimax);
                    data.notes.addAll(hornNotes);
                    soundingNotes += hornNotes.size();
                    if (!hornNotes.isEmpty()) lastPitchByTrack.put("horn", hornNotes.get(hornNotes.size() - 1).pitch);
                    markActive(sec, "horn");
                    emitSwellExpression(data.expressionEvents, "horn", 15, state, dyn, true);
                }

                boolean mutedTptOn = tensionMode
                    ? ((traj == SuspenseTrajectory.PSYCHOLOGICAL_BUILD || traj == SuspenseTrajectory.SUPERNATURAL_DREAD)
                        && (isTheme || isDev || isBuild) && (b % 2 == 1))
                    : ("DARK".equals(moodSpec.moodKey()) && (isTheme || isDev) && (b % 2 == 1));
                if (mutedTptOn) {
                    int prevMt = lastPitchByTrack.getOrDefault("muted_trumpet", 67);
                    List<TrackNoteInfo> mtNotes = buildVoiceLedInnerLine(
                        "muted_trumpet", 14, 59, state, chord, prevMt, 60, 77,
                        3, clamp((int) Math.round(58 * dyn), 40, 82)
                    );
                    data.notes.addAll(mtNotes);
                    soundingNotes += mtNotes.size();
                    markActive(sec, "muted_trumpet");
                }

                // Trumpet (000:056 bright thematic accent disabled when allowHeroicBrassChoir=false)
                if ((!tensionMode || oc.allowHeroicBrassChoir()) && moodSpec.allowTrumpetAccent() && isClimax) {
                    int prevTpt = lastPitchByTrack.getOrDefault("trumpet", 72);
                    List<TrackNoteInfo> tptNotes = buildTrumpetAccentLine(state, chord, dyn, prevTpt);
                    data.notes.addAll(tptNotes);
                    soundingNotes += tptNotes.size();
                    if (!tptNotes.isEmpty()) lastPitchByTrack.put("trumpet", tptNotes.get(tptNotes.size() - 1).pitch);
                    markActive(sec, "trumpet");
                    emitSwellExpression(data.expressionEvents, "trumpet", 11, state, dyn, true);
                }

                // Trombone & Tuba: disabled in ISOLATION; quiet dark swell only in DREAD/PSYCHOLOGICAL_BUILD; full weight in COUNTDOWN/EPIC
                boolean lowBrassOn = tensionMode
                    ? ((traj == SuspenseTrajectory.COUNTDOWN_SUSPENSE && (isBuild || isClimax))
                        || (traj == SuspenseTrajectory.SUPERNATURAL_DREAD && isBuild)
                        || (traj == SuspenseTrajectory.PSYCHOLOGICAL_BUILD && isBuild))
                    : (moodSpec.allowLowBrassWeight() && (isBuild || isClimax));
                if (lowBrassOn) {
                    int prevTbn = lastPitchByTrack.getOrDefault("trombone", 50);
                    int tbnVel = tensionMode && traj != SuspenseTrajectory.COUNTDOWN_SUSPENSE
                        ? clamp((int) Math.round(54 * dyn), 42, 74)
                        : clamp((int) Math.round(68 * dyn + (isClimax ? 18 : 6)), 52, 102);
                    List<TrackNoteInfo> tbnNotes = buildVoiceLedInnerLine(
                        "trombone", 12, 57, state, chord, prevTbn, 43, 62,
                        4, tbnVel
                    );
                    data.notes.addAll(tbnNotes);
                    soundingNotes += tbnNotes.size();
                    if (!tbnNotes.isEmpty()) lastPitchByTrack.put("trombone", tbnNotes.get(tbnNotes.size() - 1).pitch);
                    markActive(sec, "trombone");

                    if (config.addBass && isClimax && (!tensionMode || traj == SuspenseTrajectory.COUNTDOWN_SUSPENSE)) {
                        int tubaPitch = fitPcInWindow(chord.rootPc, 33, 52, lastPitchByTrack.getOrDefault("tuba", 40));
                        TrackNoteInfo tubaNote = makeNote(
                            "tuba", 13, 0, 58, state.barNumber, tubaPitch,
                            clamp((int) Math.round(74 * dyn + 14), 56, 104),
                            state.barStartTick, 4L * PPQ, secondsPerTick
                        );
                        data.notes.add(tubaNote);
                        lastPitchByTrack.put("tuba", tubaPitch);
                        soundingNotes++;
                        markActive(sec, "tuba");
                    }
                }
            }

            // 11. Timpani & Orchestra Kit (Bank 128 Channel 9) — suppressed in sparse horror/dread (relies on STINGER_IMPACT)
            if (allowPerc && (!tensionMode || !oc.suppressContinuousPercussion())) {
                List<TrackNoteInfo> timpNotes = buildTimpaniBar(state, stage, moodSpec, timpaniChannel);
                if (!timpNotes.isEmpty()) {
                    data.notes.addAll(timpNotes);
                    soundingNotes += timpNotes.size();
                    markActive(sec, "timpani");
                }

                List<TrackNoteInfo> kitNotes = buildOrchestraKitBar(state, stage, moodSpec, b == climaxStartBar);
                if (!kitNotes.isEmpty()) {
                    data.notes.addAll(kitNotes);
                    soundingNotes += kitNotes.size();
                    markActive(sec, "percussion");
                }
            } else if (allowPerc && tensionMode && traj == SuspenseTrajectory.PSYCHOLOGICAL_BUILD && isBuild && b % 2 == 0) {
                // Soft low muffled timpani heartbeat only during creeping escalation in Psychological Thriller
                int hbPitch = fitPcInWindow(chord.rootPc, 38, 48, 42);
                data.notes.add(makeNote("timpani", timpaniChannel, 0, 47, state.barNumber, hbPitch, 56,
                    state.barStartTick, PPQ, secondsPerTick));
                soundingNotes++;
                markActive(sec, "timpani");
            }
        }

        data.totalNotes = soundingNotes;
        data.totalBeats = c.bars.size() * 4.0;
        long totalTicks = states.isEmpty()
            ? 0L
            : (states.get(states.size() - 1).barStartTick + states.get(states.size() - 1).barDurationTick);
        data.durationSeconds = Math.round((totalTicks * secondsPerTick) * 10000.0) / 10000.0;
    }

    private static List<TrackNoteInfo> buildViolinLine(
            BarOrchestrationState state, double dyn, int prevVln, boolean isTheme, boolean isClimax, boolean isResolution) {
        List<TrackNoteInfo> out = new ArrayList<>();
        long cursor = state.barStartTick;
        int prev = prevVln;
        int octaveBoost = isClimax ? 12 : (isTheme || isResolution ? 0 : 12);

        for (NoteEvent ne : state.pianoLeadEvents) {
            long durTicks = Math.max(1, ne.eighths) * (long) EIGHTH;
            if (ne.pitch >= 0) {
                // Keep violin cantabile in upper-register treble window (C4=60 .. G6=91)
                int target = clampIntoRange(ne.pitch + octaveBoost, 62, isClimax ? 89 : 81);
                if (prev > 0 && Math.abs(target - prev) > 12) {
                    target = clampIntoRange(target + (target > prev ? -12 : 12), 62, 88);
                }
                int vel = clamp((int) Math.round(ne.velocity * (isClimax ? 1.04 : 0.90) * (0.82 + 0.20 * dyn)), 46, 114);
                out.add(makeNote("violin", 5, 0, 40, state.barNumber, target, vel, cursor, durTicks, state.secondsPerTick));
                prev = target;
            }
            cursor += durTicks;
        }
        return out;
    }

    private static List<TrackNoteInfo> buildHornLine(
            BarOrchestrationState state, DiatonicChord chord, double dyn, int prevHorn, boolean isClimax) {
        List<TrackNoteInfo> out = new ArrayList<>();
        int targetPc = isClimax ? chord.fifthPc : chord.rootPc;
        int p1 = fitPcInWindow(targetPc, 48, 69, prevHorn);
        int vel1 = clamp((int) Math.round(68 * dyn + (isClimax ? 18 : 6)), 50, 108);
        if (isClimax && state.barDurationTick >= 4L * PPQ) {
            int p2 = fitPcInWindow(chord.thirdPc, 48, 70, p1);
            out.add(makeNote("horn", 15, 0, 60, state.barNumber, p1, vel1, state.barStartTick, 2L * PPQ, state.secondsPerTick));
            out.add(makeNote("horn", 15, 0, 60, state.barNumber, p2, clamp(vel1 + 4, 52, 110), state.barStartTick + 2L * PPQ, 2L * PPQ, state.secondsPerTick));
        } else {
            out.add(makeNote("horn", 15, 0, 60, state.barNumber, p1, vel1, state.barStartTick, 4L * PPQ, state.secondsPerTick));
        }
        return out;
    }

    private static List<TrackNoteInfo> buildTrumpetAccentLine(
            BarOrchestrationState state, DiatonicChord chord, double dyn, int prevTpt) {
        List<TrackNoteInfo> out = new ArrayList<>();
        // Play heroic half/dotted-quarter accent rather than cluttered constant fast stream
        int p1 = fitPcInWindow(chord.rootPc, 62, 81, prevTpt);
        int p2 = fitPcInWindow(chord.fifthPc, 62, 83, p1);
        int vel = clamp((int) Math.round(78 * dyn + 16), 64, 114);
        out.add(makeNote("trumpet", 11, 0, 56, state.barNumber, p1, vel, state.barStartTick, 2L * PPQ, state.secondsPerTick));
        out.add(makeNote("trumpet", 11, 0, 56, state.barNumber, p2, vel - 4, state.barStartTick + 2L * PPQ + PPQ / 2, 3L * EIGHTH, state.secondsPerTick));
        return out;
    }

    private static List<TrackNoteInfo> buildPizzicatoPulse(
            BarOrchestrationState state, DiatonicChord chord, double dyn, Random rng) {
        List<TrackNoteInfo> out = new ArrayList<>();
        int[] pattern = rng.nextBoolean() ? new int[]{0, 2, 4, 6} : new int[]{0, 2, 3, 4, 6};
        int[] pcs = {chord.rootPc, chord.fifthPc, chord.thirdPc, chord.fifthPc, chord.rootPc};
        int baseVel = clamp((int) Math.round(58 * dyn + 14), 44, 94);
        int idx = 0;
        for (int eighthPos : pattern) {
            int p = fitPcInWindow(pcs[idx % pcs.length], 48, 69, 58);
            int accent = (eighthPos == 0 || eighthPos == 4) ? 6 : -4;
            out.add(makeNote(
                "pizzicato_strings", 8, 0, 45, state.barNumber, p, clamp(baseVel + accent, 42, 98),
                state.barStartTick + (long) eighthPos * EIGHTH, EIGHTH, state.secondsPerTick
            ));
            idx++;
        }
        return out;
    }

    private static List<TrackNoteInfo> buildTimpaniBar(
            BarOrchestrationState state, NarrativeStage stage, MoodSpec mood, int channel) {
        List<TrackNoteInfo> out = new ArrayList<>();
        if (stage == NarrativeStage.INTRODUCTION || stage == NarrativeStage.THEME_PRESENTATION) {
            return out;
        }
        if ("SAD".equals(mood.moodKey()) && stage != NarrativeStage.CLIMAX) {
            return out;
        }
        int pitch = fitPcInWindow(state.chord.rootPc, 38, 53, 45);
        int domPitch = fitPcInWindow(state.chord.fifthPc, 38, 53, pitch);
        if (stage == NarrativeStage.RESOLUTION_ENDING) {
            // Single warm final resolve stroke on resolution entry only
            if (state.finalBar) {
                out.add(makeNote("timpani", channel, 0, 47, state.barNumber, pitch, 68, state.barStartTick, 2L * PPQ, state.secondsPerTick));
            }
            return out;
        }
        int hitVel = stage == NarrativeStage.CLIMAX ? 104 : 84;
        if ("ROMANTIC".equals(mood.moodKey())) hitVel -= 14;
        out.add(makeNote("timpani", channel, 0, 47, state.barNumber, pitch, clamp(hitVel, 54, 110),
            state.barStartTick, PPQ, state.secondsPerTick));
        if (stage == NarrativeStage.CLIMAX && !state.finalBar) {
            out.add(makeNote("timpani", channel, 0, 47, state.barNumber, domPitch, clamp(hitVel - 8, 50, 104),
                state.barStartTick + 2L * PPQ, PPQ, state.secondsPerTick));
        }
        return out;
    }

    private static List<TrackNoteInfo> buildOrchestraKitBar(
            BarOrchestrationState state, NarrativeStage stage, MoodSpec mood, boolean climaxEntry) {
        List<TrackNoteInfo> out = new ArrayList<>();
        if (stage == NarrativeStage.INTRODUCTION || stage == NarrativeStage.RESOLUTION_ENDING) {
            return out;
        }
        if ("SAD".equals(mood.moodKey())) {
            return out; // SAD relies on intimate strings/piano without percussion hits
        }

        // Crash cymbal (57) reserved strictly for genuine dramatic Climax arrival
        if (climaxEntry && !"DARK".equals(mood.moodKey())) {
            int crashVel = "ROMANTIC".equals(mood.moodKey()) ? 76 : 102;
            out.add(makePercNote(state.barNumber, 57, crashVel, state.barStartTick, 2L * PPQ, state.secondsPerTick));
        }

        // Triangle shimmer + choke (81 open -> 80 muted) in HOPEFUL / ROMANTIC build & climax
        if (mood.favorTriangleSparkle() && (stage == NarrativeStage.EMOTIONAL_BUILD || stage == NarrativeStage.CLIMAX)) {
            out.add(makePercNote(state.barNumber, 81, 68, state.barStartTick + PPQ, PPQ, state.secondsPerTick));
            out.add(makePercNote(state.barNumber, 80, 62, state.barStartTick + 2L * PPQ, EIGHTH, state.secondsPerTick));
        }

        // Orchestra Bass Drum (36) + optional Snare (38) & Taiko (86) ONLY where dramatic momentum justifies them
        if (stage == NarrativeStage.EMOTIONAL_BUILD || stage == NarrativeStage.CLIMAX) {
            int bdVel = stage == NarrativeStage.CLIMAX ? 102 : 78;
            if (!"ROMANTIC".equals(mood.moodKey())) {
                out.add(makePercNote(state.barNumber, 36, bdVel, state.barStartTick, PPQ, state.secondsPerTick));
            }
            if (mood.allowHeavySnareOrTaiko()) {
                int snareVel = stage == NarrativeStage.CLIMAX ? 88 : 68;
                out.add(makePercNote(state.barNumber, 38, snareVel, state.barStartTick + 2L * PPQ, EIGHTH, state.secondsPerTick));
                if (stage == NarrativeStage.CLIMAX && "EPIC".equals(mood.moodKey())) {
                    out.add(makePercNote(state.barNumber, 86, 96, state.barStartTick + 3L * PPQ, EIGHTH, state.secondsPerTick));
                }
            }
        }
        return out;
    }

    private static List<TrackNoteInfo> buildVoiceLedInnerLine(
            String track, int channel, int program, BarOrchestrationState state, DiatonicChord chord,
            int prevPitch, int minMidi, int maxMidi, int noteUnitsEighths, int vel) {
        List<TrackNoteInfo> out = new ArrayList<>();
        int pcsCount = chord.thirdPc != chord.fifthPc ? 2 : 1;
        int targetPc = (state.barIndex % 2 == 0 || pcsCount == 1) ? chord.thirdPc : chord.fifthPc;
        if (noteUnitsEighths >= 8) {
            int p = fitPcInWindow(targetPc, minMidi, maxMidi, prevPitch);
            out.add(makeNote(track, channel, 0, program, state.barNumber, p, vel, state.barStartTick, 4L * PPQ, state.secondsPerTick));
        } else {
            int p1 = fitPcInWindow(chord.thirdPc, minMidi, maxMidi, prevPitch);
            int p2 = fitPcInWindow(chord.fifthPc, minMidi, maxMidi, p1);
            long stepTicks = noteUnitsEighths * (long) EIGHTH;
            long cursor = state.barStartTick;
            boolean toggle = true;
            while (cursor < state.barStartTick + state.barDurationTick) {
                long dur = Math.min(stepTicks, state.barStartTick + state.barDurationTick - cursor);
                out.add(makeNote(track, channel, 0, program, state.barNumber, toggle ? p1 : p2, vel, cursor, dur, state.secondsPerTick));
                cursor += dur;
                toggle = !toggle;
            }
        }
        return out;
    }

    private static void emitSwellExpression(
            List<ExpressionEvent> out, String track, int channel, BarOrchestrationState state, double dyn, boolean vibrato) {
        int valStart = clamp((int) Math.round(70 + dyn * 30), 58, 114);
        int valMid = clamp((int) Math.round(80 + state.nextBarDynFactor * 36), 64, 122);
        out.add(makeCc(track, channel, 11, valStart, state.barStartTick, state.barNumber, "CC11"));
        out.add(makeCc(track, channel, 11, valMid, state.barStartTick + 2L * PPQ, state.barNumber, "CC11"));
        if (vibrato) {
            out.add(makeCc(track, channel, 1, clamp((int) Math.round(42 + dyn * 38), 32, 88), state.barStartTick + PPQ, state.barNumber, "CC1"));
        }
    }

    private static NarrativeStage resolveNarrativeStage(SectionArcInfo sec, BarOrchestrationState state) {
        if (sec != null && sec.narrativeStage != null && !sec.narrativeStage.isBlank()) {
            try {
                return NarrativeStage.valueOf(sec.narrativeStage);
            } catch (IllegalArgumentException ignored) {}
        }
        return switch (state.sectionRole) {
            case INTRO -> NarrativeStage.INTRODUCTION;
            case BUILDUP -> state.sectionProgress < 0.5 ? NarrativeStage.THEME_PRESENTATION : NarrativeStage.EMOTIONAL_BUILD;
            case CLIMAX -> NarrativeStage.CLIMAX;
            case RESOLUTION -> NarrativeStage.RESOLUTION_ENDING;
        };
    }

    private static double computeSymphonicDynamicCurve(
            BarOrchestrationState state, NarrativeStage stage, MoodSpec moodSpec) {
        double base = state.barDynFactor;
        return switch (stage) {
            case INTRODUCTION -> Math.min(base, 0.62);
            case THEME_PRESENTATION -> 0.72 + 0.08 * state.sectionProgress;
            case THEME_DEVELOPMENT -> 0.80 + 0.08 * state.sectionProgress;
            case EMOTIONAL_BUILD -> 0.88 + 0.12 * state.sectionProgress;
            case CLIMAX -> Math.max(base, moodSpec.climaxEnergy() / 92.0);
            case RESOLUTION_ENDING -> Math.max(0.45, 0.72 - 0.25 * state.sectionProgress);
        };
    }

    private static int fitPcInWindow(int pc, int minMidi, int maxMidi, int anchor) {
        int normPc = Math.floorMod(pc, 12);
        int best = -1;
        int bestDist = Integer.MAX_VALUE;
        for (int m = minMidi; m <= maxMidi; m++) {
            if (Math.floorMod(m, 12) == normPc) {
                int dist = anchor > 0 ? Math.abs(m - anchor) : Math.abs(m - (minMidi + maxMidi) / 2);
                if (dist < bestDist) {
                    bestDist = dist;
                    best = m;
                }
            }
        }
        return best >= 0 ? best : clampIntoRange(anchor, minMidi, maxMidi);
    }

    private static int clampIntoRange(int pitch, int minMidi, int maxMidi) {
        int p = pitch;
        while (p < minMidi) p += 12;
        while (p > maxMidi) p -= 12;
        return Math.max(minMidi, Math.min(maxMidi, p));
    }

    private static boolean isFinalBar(BarOrchestrationState state) {
        return state.finalBar;
    }

    private static SectionArcInfo sectionForBar(List<SectionArcInfo> sections, int barOneBased) {
        for (SectionArcInfo s : sections) {
            if (barOneBased >= s.startBar && barOneBased <= s.endBar) return s;
        }
        return sections.get(sections.size() - 1);
    }

    private static void markActive(SectionArcInfo sec, String track) {
        if (sec != null && sec.activeTracks != null && !sec.activeTracks.contains(track)) {
            sec.activeTracks.add(track);
        }
    }

    private static TrackNoteInfo makePercNote(int bar, int pitch, int vel, long startTick, long durTick, double secPerTick) {
        return makeNote("percussion", OrchestralInstrumentCatalog.PERCUSSION_CHANNEL,
            OrchestralInstrumentCatalog.PERCUSSION_BANK, OrchestralInstrumentCatalog.ORCHESTRA_KIT_PROGRAM,
            bar, pitch, vel, startTick, durTick, secPerTick);
    }

    private static TrackNoteInfo makeNote(
            String track, int channel, int bank, int program, int bar, int pitch, int vel,
            long startTick, long durTick, double secPerTick) {
        TrackNoteInfo n = new TrackNoteInfo();
        n.track = track;
        n.channel = channel;
        n.bank = bank;
        n.program = program;
        n.bar = bar;
        n.pitch = pitch;
        n.noteName = pitch < 0 ? "Rest" : CinematicEngineCore.midiToNoteName(pitch);
        n.velocity = vel;
        n.startTick = startTick;
        n.durationTick = Math.max(1L, durTick);
        n.startBeat = Math.round((startTick / (double) PPQ) * 10000.0) / 10000.0;
        n.durationBeats = Math.round((n.durationTick / (double) PPQ) * 10000.0) / 10000.0;
        n.startSeconds = Math.round((startTick * secPerTick) * 10000.0) / 10000.0;
        n.durationSeconds = Math.round((n.durationTick * secPerTick) * 10000.0) / 10000.0;
        n.eighths = Math.max(1, (int) Math.round(n.durationTick / (double) EIGHTH));
        return n;
    }

    private static ExpressionEvent makeCc(
            String track, int ch, int cc, int val, long tick, int bar, String type) {
        ExpressionEvent e = new ExpressionEvent();
        e.track = track;
        e.channel = ch;
        e.controller = cc;
        e.value = clamp(val, 0, 127);
        e.tick = Math.max(0L, tick);
        e.bar = bar;
        e.type = type;
        return e;
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
