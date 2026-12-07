package com.cinematic.bgm.engine;

import com.cinematic.bgm.audio.OrchestralInstrumentCatalog;
import com.cinematic.bgm.engine.CinematicEngineCore.*;
import com.cinematic.bgm.engine.SceneTensionAnalyzer.SceneCompositionDirective;
import com.cinematic.bgm.engine.SceneTensionAnalyzer.SuspenseTrajectory;
import com.cinematic.bgm.engine.SceneTensionAnalyzer.TensionEvent;
import com.cinematic.bgm.engine.SceneTensionAnalyzer.TensionEventType;

import java.util.*;

/**
 * Phase 7.4 reusable musical tension primitives:
 * chromatic/minor-2nd/tritone harmonic coloring, unresolved suspense cadences,
 * subito-piano withdrawals, cluster swells, timeline-aware caesura silences,
 * and controlled horror/thriller orchestral stingers.
 */
public final class TensionPrimitives {

    private TensionPrimitives() {}

    /**
     * Generates thriller/horror motif pitch offsets in semitones or scale steps
     * featuring minor-second neighbor creep, tritone tension, and narrow anxious intervals.
     */
    public static int[] pickTensionMotifSteps(SuspenseTrajectory trajectory, int targetLen, Random rng) {
        int[][] templates = switch (trajectory) {
            case SUPERNATURAL_DREAD -> new int[][]{
                {0, 1, 0, -1, 1, 0},       // tight minor-second oscillation
                {0, 4, 1, 0, -1, 1},       // eerie leap + semitone sigh
                {0, -1, 3, 2, 0, -1}       // unsettling tritone/chromatic turn
            };
            case ISOLATION -> new int[][]{
                {0, 1, -2, 0, 1},          // fragile desolate step
                {0, 3, 1, 0, -1},          // sparse cold drop
                {0, -1, 0, 2, 0}           // ghostly echo
            };
            case COUNTDOWN_SUSPENSE -> new int[][]{
                {0, 1, 0, 1, 2, 1, 3, 2},  // escalating rhythmic pressure
                {0, 0, 1, 0, 2, 1, 3, 4},  // urgent chromatic climb
                {0, 2, 1, 3, 2, 4, 3, 5}   // driving ascending wedge
            };
            case PSYCHOLOGICAL_BUILD, NONE -> new int[][]{
                {0, 1, 0, 2, 1, 0},        // suspicious neighbor cell
                {0, -1, 0, 3, 2, 1},       // paranoid creep + drop
                {0, 1, 3, 1, 0, -1}        // tight minor-2nd/tritone cell
            };
        };
        int[] base = templates[rng.nextInt(templates.length)];
        int[] out = new int[Math.max(1, targetLen)];
        for (int i = 0; i < out.length; i++) {
            out[i] = base[i % base.length];
        }
        return out;
    }

    /**
     * Builds tense harmonic voicings (minor, diminished, half-diminished, augmented,
     * bII Neapolitan, sus4) for suspense/horror cues, bypassing generic major-key resolution
     * even when the user supplies Engine Default (C D E G A B).
     */
    public static List<DiatonicChord> buildTensionBarChords(
            Composition c,
            int tonic,
            DiatonicChord[] scaleChords,
            SceneCompositionDirective directive,
            Random rng) {

        int bars = c.barChordDegrees.size();
        List<DiatonicChord> result = new ArrayList<>(bars);
        SuspenseTrajectory traj = directive.trajectory();
        int stingBar = directive.tensionEvents().stream()
            .filter(e -> e.type() == TensionEventType.STINGER_IMPACT)
            .mapToInt(TensionEvent::bar)
            .max().orElse(-1);

        for (int b = 0; b < bars; b++) {
            int deg = c.barChordDegrees.get(b);
            DiatonicChord base = scaleChords[Math.max(0, Math.min(deg, scaleChords.length - 1))];
            boolean isIntro = b < Math.max(2, bars / 4);
            boolean isFinal = (b == bars - 1);
            boolean isPenultimate = (b == bars - 2);
            boolean isStingBar = (b + 1) == stingBar;
            boolean isMidBuild = b >= Math.max(2, bars / 4) && !isFinal;

            DiatonicChord tense;
            if (isFinal) {
                // Strictly unresolved ending — NEVER resolve cleanly to Major tonic
                if (traj == SuspenseTrajectory.SUPERNATURAL_DREAD || traj == SuspenseTrajectory.ISOLATION) {
                    // Half-diminished or minor-b2 cluster suspension over unstable root
                    int root = mod12(tonic + 1); // Phrygian / Neapolitan bII tension
                    tense = new DiatonicChord(deg, root, mod12(root + 3), mod12(root + 6), mod12(tonic),
                        ChordQuality.HALF_DIMINISHED,
                        chordName(root, "m7b5"), "bIIø7");
                } else {
                    // Thriller/countdown unresolved dominant/sus4 or dark minor add-b2
                    int root = (b % 2 == 0) ? mod12(tonic + 7) : tonic;
                    if (traj == SuspenseTrajectory.COUNTDOWN_SUSPENSE) {
                        tense = new DiatonicChord(deg, mod12(tonic + 6), mod12(tonic + 9), tonic, -1,
                            ChordQuality.DIMINISHED, chordName(mod12(tonic + 6), "dim"), "#iv°");
                    } else {
                        tense = new DiatonicChord(deg, root, mod12(root + 5), mod12(root + 7), mod12(root + 10),
                            ChordQuality.SUS4, chordName(root, "sus4"), root == tonic ? "isus4" : "Vsus4");
                    }
                }
            } else if (isStingBar) {
                // Sharp tritone diminished 7 chord on stinger reveal
                int root = mod12(tonic + 6);
                tense = new DiatonicChord(deg, root, mod12(root + 3), mod12(root + 6), mod12(root + 9),
                    ChordQuality.DIMINISHED_7, chordName(root, "dim7"), "#iv°7");
            } else if (isPenultimate) {
                int root = mod12(tonic + 7);
                tense = new DiatonicChord(deg, root, mod12(root + 4), mod12(root + 8), mod12(root + 1),
                    ChordQuality.AUGMENTED, chordName(root, "aug"), "V+");
            } else if (isIntro || (b % 4 == 0)) {
                // Anchor minor tonic pedal (shift tonic major -> tonic minor in thriller/horror!)
                int third = mod12(tonic + 3);
                int fifth = mod12(tonic + 7);
                int ext = (traj == SuspenseTrajectory.SUPERNATURAL_DREAD) ? mod12(tonic + 1) : mod12(tonic + 10);
                tense = new DiatonicChord(0, tonic, third, fifth, ext,
                    ChordQuality.MINOR, chordName(tonic, "m"), "i");
            } else if (isMidBuild && ((b % 3 == 2) || rng.nextDouble() < 0.42)) {
                // Chromatic neighbor / bII / tritone diminished tension chord
                int choice = (b + rng.nextInt(3)) % 3;
                if (choice == 0) {
                    int root = mod12(tonic + 1); // bII minor / Phrygian tension
                    tense = new DiatonicChord(deg, root, mod12(root + 3), mod12(root + 7), tonic,
                        ChordQuality.MINOR, chordName(root, "m"), "bii");
                } else if (choice == 1) {
                    int root = mod12(tonic + 2); // ii half-diminished
                    tense = new DiatonicChord(deg, root, mod12(root + 3), mod12(root + 6), mod12(root + 12),
                        ChordQuality.DIMINISHED, chordName(root, "dim"), "ii°");
                } else {
                    int root = base.rootPc == tonic ? mod12(tonic + 8) : base.rootPc; // bVI minor or minor-transformed root
                    tense = new DiatonicChord(deg, root, mod12(root + 3), mod12(root + 7),
                        ChordQuality.MINOR, chordName(root, "m"), "m");
                }
            } else {
                // Convert bright major triads cleanly to minor or sus4 for tense harmonic color
                if (base.quality == ChordQuality.MAJOR) {
                    boolean useSus = rng.nextDouble() < 0.38;
                    if (useSus) {
                        tense = new DiatonicChord(deg, base.rootPc, mod12(base.rootPc + 5), mod12(base.rootPc + 7),
                            ChordQuality.SUS4, chordName(base.rootPc, "sus4"), "sus4");
                    } else {
                        tense = new DiatonicChord(deg, base.rootPc, mod12(base.rootPc + 3), mod12(base.rootPc + 7),
                            ChordQuality.MINOR, chordName(base.rootPc, "m"), "m");
                    }
                } else {
                    tense = base;
                }
            }
            result.add(tense);
        }
        return result;
    }

    /**
     * Enforces timeline-aware TensionEvents directly on canonical ArrangementData so
     * JSON, MIDI, WAV, MP3, Tone.js, and SpessaSynth share identical silences, withdraws,
     * dissonant clusters, and stingers with zero dangling notes.
     */
    public static void applyTensionEventsToArrangement(
            ArrangementData data,
            EngineConfig config,
            SceneCompositionDirective directive,
            int tonic,
            double secondsPerTick) {

        if (data == null || directive == null || !directive.active() || directive.tensionEvents().isEmpty()) {
            return;
        }
        if (data.notes == null) {
            data.notes = new ArrayList<>();
        }
        if (data.expressionEvents == null) {
            data.expressionEvents = new ArrayList<>();
        }

        int ppq = CinematicEngineCore.PPQ;
        long barTicks = 4L * ppq;
        int totalBars = Math.max(4, config.bars);

        // Apply SUBITO_PIANO, CLUSTER_SWELL, STINGER_IMPACT first, then enforce CAESURA_SILENCE
        // last so silences strictly clear & choke everything inside their window.
        for (TensionEvent ev : directive.tensionEvents()) {
            long evStartTick = Math.max(0L, (ev.bar() - 1L) * barTicks + Math.round(ev.beatOffset() * ppq));
            long evDurTicks = Math.max(ppq / 4L, Math.round(ev.durationBeats() * ppq));
            long evEndTick = evStartTick + evDurTicks;

            switch (ev.type()) {
                case SUBITO_PIANO -> applySubitoPiano(data.notes, evStartTick, evEndTick);
                case CLUSTER_SWELL -> addClusterSwell(data, config, ev, tonic, evStartTick, evDurTicks, secondsPerTick);
                case STINGER_IMPACT -> addStingerImpact(data, config, ev, tonic, evStartTick, evDurTicks, secondsPerTick);
                case CAESURA_SILENCE -> {} // enforced in final pass below
            }
        }

        for (TensionEvent ev : directive.tensionEvents()) {
            if (ev.type() == TensionEventType.CAESURA_SILENCE) {
                long silStart = Math.max(0L, (ev.bar() - 1L) * barTicks + Math.round(ev.beatOffset() * ppq));
                long silDur = Math.max(ppq / 2L, Math.round(ev.durationBeats() * ppq));
                long silEnd = silStart + silDur;
                enforceSilenceWindow(data, silStart, silEnd, secondsPerTick);
            }
        }

        // Re-sort notes & expressionEvents chronologically and refresh totalNotes
        data.notes.sort(Comparator.comparingLong((TrackNoteInfo n) -> n.startTick)
            .thenComparing(n -> n.track != null ? n.track : ""));
        data.expressionEvents.sort(Comparator.comparingLong(e -> e.tick));
        data.totalNotes = (int) data.notes.stream().filter(n -> n.pitch >= 0).count();
        long maxTick = totalBars * barTicks;
        for (TrackNoteInfo n : data.notes) {
            if (n.pitch >= 0) {
                maxTick = Math.max(maxTick, n.startTick + n.durationTick);
            }
        }
        data.durationSeconds = Math.round((maxTick * secondsPerTick) * 10000.0) / 10000.0;
    }

    private static void applySubitoPiano(List<TrackNoteInfo> notes, long startTick, long endTick) {
        Iterator<TrackNoteInfo> it = notes.iterator();
        while (it.hasNext()) {
            TrackNoteInfo n = it.next();
            if (n.pitch < 0) continue;
            if (n.startTick >= startTick && n.startTick < endTick) {
                // Drop brass/percussion hits during sudden dynamic withdrawal
                if ("trumpet".equals(n.track) || "trombone".equals(n.track) || "tuba".equals(n.track)
                        || "horn".equals(n.track) || "percussion".equals(n.track) || "timpani".equals(n.track)) {
                    it.remove();
                } else {
                    n.velocity = Math.max(26, Math.min(54, (int) Math.round(n.velocity * 0.48)));
                }
            }
        }
    }

    private static void addClusterSwell(
            ArrangementData data, EngineConfig config, TensionEvent ev, int tonic,
            long startTick, long durTicks, double secondsPerTick) {

        if (!config.addStrings) return;
        int baseMidi = fitMidiNear(tonic, 60, 72);
        int minorSecond = baseMidi + 1;
        int tritone = baseMidi + 6;
        int bar = Math.max(1, ev.bar());

        TrackNoteInfo n1 = makeNote("tremolo_strings", 7, 0, 44, bar, baseMidi, 48, startTick, durTicks, secondsPerTick);
        TrackNoteInfo n2 = makeNote("tremolo_strings", 7, 0, 44, bar, minorSecond, 46, startTick, durTicks, secondsPerTick);
        TrackNoteInfo n3 = makeNote("viola", 6, 0, 41, bar, tritone - 12, 44, startTick, durTicks, secondsPerTick);
        data.notes.add(n1);
        data.notes.add(n2);
        data.notes.add(n3);

        // Crescendo swell across cluster duration via CC11
        data.expressionEvents.add(makeCc("tremolo_strings", 7, 11, 56, startTick, bar, "CC11"));
        data.expressionEvents.add(makeCc("tremolo_strings", 7, 11, 108, startTick + (durTicks * 3L) / 4L, bar, "CC11"));
        markTrackActiveInSections(data.sections, bar, "tremolo_strings", "viola");
    }

    private static void addStingerImpact(
            ArrangementData data, EngineConfig config, TensionEvent ev, int tonic,
            long startTick, long durTicks, double secondsPerTick) {

        int bar = Math.max(1, ev.bar());
        int vel = clamp((int) Math.round(92 * Math.max(0.75, ev.intensity())), 76, 106);

        // Tight dissonant sting (clipped short so it hits sharply without blooming into anthem)
        long stingTicks = Math.min(durTicks, Math.round(1.5 * CinematicEngineCore.PPQ));

        if (config.addBass) {
            int lowRoot = fitMidiNear(tonic, 34, 46);
            data.notes.add(makeNote("bass", 4, 0, 43, bar, lowRoot, vel, startTick, stingTicks, secondsPerTick));
            markTrackActiveInSections(data.sections, bar, "bass");
        }
        if (config.addCello) {
            int celloTritone = fitMidiNear(mod12(tonic + 6), 44, 56);
            data.notes.add(makeNote("cello", 2, 0, 42, bar, celloTritone, clamp(vel - 6, 68, 100), startTick, stingTicks, secondsPerTick));
            markTrackActiveInSections(data.sections, bar, "cello");
        }
        if (config.addStrings) {
            // Piercing minor-second horror cluster sting in upper strings
            int highRoot = fitMidiNear(tonic, 72, 83);
            int highMinor2 = highRoot + 1;
            data.notes.add(makeNote("tremolo_strings", 7, 0, 44, bar, highRoot, vel, startTick, stingTicks, secondsPerTick));
            data.notes.add(makeNote("violin", 5, 0, 40, bar, highMinor2, clamp(vel - 2, 72, 104), startTick, stingTicks, secondsPerTick));
            data.expressionEvents.add(makeCc("violin", 5, 11, 118, startTick, bar, "CC11"));
            markTrackActiveInSections(data.sections, bar, "tremolo_strings", "violin");
        }

        boolean allowBrass = !Boolean.FALSE.equals(config.addBrass);
        boolean allowPerc = !Boolean.FALSE.equals(config.addPercussion);
        if (isSymphonic(config) && allowBrass) {
            int tbnPitch = fitMidiNear(mod12(tonic + 1), 46, 56);
            data.notes.add(makeNote("trombone", 12, 0, 57, bar, tbnPitch, clamp(vel - 8, 68, 98), startTick, stingTicks, secondsPerTick));
            markTrackActiveInSections(data.sections, bar, "trombone");
        }
        if (isSymphonic(config) && allowPerc) {
            int timpPitch = fitMidiNear(tonic, 38, 50);
            int timpChannel = resolveNonCollidingTimpaniChannel(data);
            data.notes.add(makeNote("timpani", timpChannel, 0, 47, bar, timpPitch, clamp(vel + 4, 80, 108), startTick, stingTicks, secondsPerTick));
            // Bank 128:048 Orchestra Kit sharp impact (36 Bass Drum + 57 Crash Cymbal choke/accent)
            data.notes.add(makeNote("percussion", 9, 128, 48, bar, 36, clamp(vel + 2, 80, 108), startTick, CinematicEngineCore.PPQ, secondsPerTick));
            data.notes.add(makeNote("percussion", 9, 128, 48, bar, 57, clamp(vel - 10, 68, 96), startTick, CinematicEngineCore.PPQ, secondsPerTick));
            markTrackActiveInSections(data.sections, bar, "timpani", "percussion");
        }
    }

    private static int resolveNonCollidingTimpaniChannel(ArrangementData data) {
        Set<Integer> otherUsedChannels = new HashSet<>();
        if (data != null && data.notes != null) {
            for (TrackNoteInfo n : data.notes) {
                if ("timpani".equals(n.track) && n.channel >= 0 && n.channel != 9) {
                    return n.channel;
                }
                if (n.track != null && !"timpani".equals(n.track) && n.channel >= 0) {
                    otherUsedChannels.add(n.channel);
                }
            }
        }
        for (int candidate : new int[] {8, 11, 10, 14}) {
            if (!otherUsedChannels.contains(candidate)) {
                return candidate;
            }
        }
        return 8;
    }

    /**
     * Suppresses all notes inside [silStartTick, silEndTick), truncates overlapping notes
     * sustained into the silence window, and drops sustain pedal (CC64=0) cleanly at entry.
     */
    public static void enforceSilenceWindow(
            ArrangementData data, long silStartTick, long silEndTick, double secondsPerTick) {

        if (data == null || data.notes == null || silEndTick <= silStartTick) return;

        List<TrackNoteInfo> kept = new ArrayList<>(data.notes.size());
        Map<String, Integer> activeChannels = new LinkedHashMap<>();
        long trimMarginTicks = 24L;
        long minNoteTicks = 48L;

        for (TrackNoteInfo n : data.notes) {
            if (n.track != null && n.channel >= 0) {
                activeChannels.putIfAbsent(n.track, n.channel);
            }
            if (n.pitch < 0) {
                kept.add(n);
                continue;
            }
            long nStart = n.startTick;
            long nEnd = n.startTick + Math.max(1L, n.durationTick);

            // Drop any note whose attack starts inside the silence window
            if (nStart >= silStartTick - 8L && nStart < silEndTick - 8L) {
                continue;
            }

            // Trim any earlier note that rings across silStartTick so silence is truly silent
            if (nStart < silStartTick && nEnd > silStartTick) {
                long newDur = silStartTick - trimMarginTicks - nStart;
                if (newDur < minNoteTicks) {
                    continue;
                }
                n.durationTick = newDur;
                n.durationBeats = Math.round((newDur / (double) CinematicEngineCore.PPQ) * 10000.0) / 10000.0;
                n.durationSeconds = Math.round((newDur * secondsPerTick) * 10000.0) / 10000.0;
                n.eighths = Math.max(1, (int) Math.round(newDur / (double) CinematicEngineCore.EIGHTH));
            }
            kept.add(n);
        }
        data.notes = kept;

        // Release sustain pedal (CC64 = 0) across active melodic channels at silence entry
        if (data.expressionEvents == null) {
            data.expressionEvents = new ArrayList<>();
        }
        int bar = (int) (silStartTick / (4L * CinematicEngineCore.PPQ)) + 1;
        for (Map.Entry<String, Integer> entry : activeChannels.entrySet()) {
            if (entry.getValue() == OrchestralInstrumentCatalog.PERCUSSION_CHANNEL) continue;
            data.expressionEvents.add(makeCc(entry.getKey(), entry.getValue(), 64, 0, silStartTick, bar, "CC64"));
        }
    }

    private static void markTrackActiveInSections(List<SectionArcInfo> sections, int bar, String... tracks) {
        if (sections == null) return;
        for (SectionArcInfo sec : sections) {
            if (bar >= sec.startBar && bar <= sec.endBar) {
                if (sec.activeTracks == null) sec.activeTracks = new ArrayList<>();
                for (String t : tracks) {
                    if (!sec.activeTracks.contains(t)) sec.activeTracks.add(t);
                }
            }
        }
    }

    private static boolean isSymphonic(EngineConfig cfg) {
        if (cfg.orchestrationMode == null) return false;
        String m = cfg.orchestrationMode.trim().toUpperCase(Locale.ROOT);
        return "SYMPHONIC_ORCHESTRA".equals(m) || "SYMPHONIC".equals(m) || "HOLLYWOOD".equals(m);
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
        n.noteName = CinematicEngineCore.midiToNoteName(pitch);
        n.velocity = vel;
        n.startTick = startTick;
        n.durationTick = Math.max(1L, durTick);
        n.startBeat = Math.round((startTick / (double) CinematicEngineCore.PPQ) * 10000.0) / 10000.0;
        n.durationBeats = Math.round((n.durationTick / (double) CinematicEngineCore.PPQ) * 10000.0) / 10000.0;
        n.startSeconds = Math.round((startTick * secPerTick) * 10000.0) / 10000.0;
        n.durationSeconds = Math.round((n.durationTick * secPerTick) * 10000.0) / 10000.0;
        n.eighths = Math.max(1, (int) Math.round(n.durationTick / (double) CinematicEngineCore.EIGHTH));
        return n;
    }

    private static ExpressionEvent makeCc(String track, int ch, int cc, int val, long tick, int bar, String type) {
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

    private static int fitMidiNear(int pc, int minMidi, int maxMidi) {
        int norm = mod12(pc);
        for (int m = minMidi; m <= maxMidi; m++) {
            if (mod12(m) == norm) return m;
        }
        return clamp(minMidi, 24, 108);
    }

    private static String chordName(int pc, String suffix) {
        String[] names = {"C", "Db", "D", "Eb", "E", "F", "Gb", "G", "Ab", "A", "Bb", "B"};
        return names[mod12(pc)] + suffix;
    }

    private static int mod12(int v) {
        return Math.floorMod(v, 12);
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
