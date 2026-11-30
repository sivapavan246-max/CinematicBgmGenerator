import javax.sound.midi.*;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/**
 * Cinematic BGM Composition Engine
 * Java 17+
 *
 * Generates:
 *  - Multi-track MIDI: lead, strings, cello, pad, bass
 *  - MusicXML lead sheet for MuseScore
 *  - Persistent fingerprints to avoid exact repeats between runs
 *
 * This is a creative sketch generator, not a substitute for musical editing.
 */
public class CinematicBGMEngine {

    // ---------------- USER SETTINGS ----------------
    static String[] NOTES = {
        "C", "D", "E", "G", "A", "B",
        "C", "D", "E", "G", "A", "B"
    };
    static int BPM = 82;
    static String MOOD = "EMOTIONAL"; // EMOTIONAL, ROMANTIC, SAD, DARK, HOPEFUL, EPIC
    static int MELODIES_TO_GENERATE = 100;
    static int BARS = 8;
    static boolean MOTIF_ENABLED = true;
    static int MOTIF_LENGTH = 4;       // notes in the seed motif
    static int MOTIF_VARIATION = 2;    // 0=subtle, 1=moderate, 2=strong
    static boolean ADD_STRINGS = true;
    static boolean ADD_CELLO = true;
    static boolean ADD_PADS = true;
    static boolean ADD_BASS = true;
    static String OUTPUT_FOLDER = "CinematicBGM_Output";
    // ------------------------------------------------

    static final int PPQ = 480;
    static final int EIGHTH = PPQ / 2;
    static final Random RNG = new Random();

    static int[] pitchClasses;
    static int[] melodyPool;
    static int tonic;
    static final Set<String> USED = new HashSet<>();

    static class NoteEvent {
        int pitch;       // -1 means rest
        int eighths;     // duration in eighth-note units
        int velocity;

        NoteEvent(int pitch, int eighths, int velocity) {
            this.pitch = pitch;
            this.eighths = eighths;
            this.velocity = velocity;
        }
    }

    static class Composition {
        List<List<NoteEvent>> bars = new ArrayList<>();
        List<Integer> motif = new ArrayList<>();
        String fingerprint;
    }

    static final int[][] RHYTHMS = {
        {2,2,2,2}, {1,1,1,1,1,1,1,1}, {3,1,2,2},
        {4,2,2}, {2,1,1,2,2}, {1,3,2,2},
        {2,2,1,1,2}, {3,1,1,1,2}, {4,1,1,2}
    };

    public static void main(String[] args) throws Exception {
        Scanner in = new Scanner(System.in);

        System.out.println("\n=== CINEMATIC BGM COMPOSITION ENGINE ===");
        System.out.println("Enter exactly 12 note names (example: C D E F G A B C D E F G)");
        System.out.print("12 notes: ");
        NOTES = in.nextLine().trim().split("\\s+");

        System.out.print("Tempo BPM: ");
        BPM = Integer.parseInt(in.nextLine().trim());

        System.out.print("Mood (EMOTIONAL/ROMANTIC/SAD/DARK/HOPEFUL/EPIC): ");
        MOOD = in.nextLine().trim().toUpperCase(Locale.ROOT);

        System.out.print("Number of compositions to generate: ");
        MELODIES_TO_GENERATE = Integer.parseInt(in.nextLine().trim());

        System.out.print("Use motif development? (yes/no): ");
        MOTIF_ENABLED = in.nextLine().trim().equalsIgnoreCase("yes");

        if (BPM < 30 || BPM > 240) throw new IllegalArgumentException("BPM must be 30–240.");
        if (MELODIES_TO_GENERATE < 1) throw new IllegalArgumentException("Count must be at least 1.");
        if (BARS < 4) throw new IllegalArgumentException("Use at least 4 bars.");

        initializePitchPool();

        Path output = Paths.get(OUTPUT_FOLDER);
        Files.createDirectories(output);
        Path database = output.resolve("used_fingerprints.txt");
        if (Files.exists(database)) USED.addAll(Files.readAllLines(database));

        int created = 0;
        int attempts = 0;
        while (created < MELODIES_TO_GENERATE && attempts < MELODIES_TO_GENERATE * 300) {
            attempts++;
            Composition c = compose();
            c.fingerprint = fingerprint(c);
            if (!USED.add(c.fingerprint)) continue;

            String stem = String.format(Locale.ROOT, "Cinematic_%05d", USED.size());
            writeMidi(c, output.resolve(stem + ".mid").toFile());
            writeMusicXml(c, output.resolve(stem + ".musicxml").toFile(), stem);
            created++;
            System.out.printf(Locale.ROOT, "Created %d/%d: %s%n",
                    created, MELODIES_TO_GENERATE, stem);
        }

        Files.write(database, USED, StandardCharsets.UTF_8);
        System.out.println("\nFinished. New compositions: " + created);
        System.out.println("Files saved in: " + output.toAbsolutePath());
        System.out.println("Open .mid in Logic Pro; open .musicxml in MuseScore.");
        if (created < MELODIES_TO_GENERATE) {
            System.out.println("Could not find enough unseen sequences. Try more notes, bars, or rhythm options.");
        }
    }

    // Convert the user's note collection into a pitch pool across several octaves.
    static void initializePitchPool() {
        if (NOTES.length != 12) {
            throw new IllegalArgumentException("You must enter exactly 12 note names.");
        }

        TreeSet<Integer> pcs = new TreeSet<>();
        for (String n : NOTES) pcs.add(noteToPc(n));
        if (pcs.size() < 4) {
            throw new IllegalArgumentException("Please provide at least four different pitch classes.");
        }

        pitchClasses = pcs.stream().mapToInt(Integer::intValue).toArray();
        tonic = noteToPc(NOTES[0]);

        ArrayList<Integer> pool = new ArrayList<>();
        // Comfortable lead register, roughly C3–C6.
        for (int midi = 48; midi <= 84; midi++) {
            if (pcs.contains(midi % 12)) pool.add(midi);
        }
        melodyPool = pool.stream().mapToInt(Integer::intValue).toArray();
    }

    static int noteToPc(String raw) {
        String n = raw.trim().toUpperCase(Locale.ROOT).replaceAll("[0-9]", "");
        Map<String,Integer> m = Map.ofEntries(
            Map.entry("C",0), Map.entry("B#",0),
            Map.entry("C#",1), Map.entry("DB",1),
            Map.entry("D",2), Map.entry("D#",3), Map.entry("EB",3),
            Map.entry("E",4), Map.entry("FB",4),
            Map.entry("F",5), Map.entry("E#",5),
            Map.entry("F#",6), Map.entry("GB",6),
            Map.entry("G",7), Map.entry("G#",8), Map.entry("AB",8),
            Map.entry("A",9), Map.entry("A#",10), Map.entry("BB",10),
            Map.entry("B",11), Map.entry("CB",11)
        );
        Integer pc = m.get(n);
        if (pc == null) throw new IllegalArgumentException("Unknown note: " + raw);
        return pc;
    }

    // ---------------- COMPOSITION / MOTIF ----------------

    static Composition compose() {
        Composition c = new Composition();
        int[] firstRhythm = chooseRhythm();
        List<NoteEvent> seedBar = new ArrayList<>();
        int previous = nearestTonic(60);

        for (int i = 0; i < firstRhythm.length; i++) {
            int p = chooseLeadPitch(previous, false, false);
            int vel = moodVelocity() + RNG.nextInt(9) - 4;
            seedBar.add(new NoteEvent(p, firstRhythm[i], clamp(vel, 48, 112)));
            c.motif.add(p);
            previous = p;
        }

        if (MOTIF_ENABLED && c.motif.size() > MOTIF_LENGTH) {
            c.motif = new ArrayList<>(c.motif.subList(0, MOTIF_LENGTH));
        }

        for (int bar = 0; bar < BARS; bar++) {
            if (bar == 0) {
                c.bars.add(seedBar);
                continue;
            }

            int[] rhythm = chooseRhythm();
            List<NoteEvent> events = new ArrayList<>();
            previous = lastSoundingPitch(c.bars.get(bar - 1), nearestTonic(60));

            for (int i = 0; i < rhythm.length; i++) {
                int pitch;

                if (MOTIF_ENABLED && !c.motif.isEmpty()) {
                    pitch = motifPitch(c, bar, i, previous);
                } else {
                    pitch = chooseLeadPitch(previous, bar == BARS - 1, false);
                }

                // Let the final phrase settle on the tonic or a stable note.
                if (bar == BARS - 1 && i == rhythm.length - 1) {
                    pitch = nearestTonic(previous);
                }

                boolean restAllowed = bar > 0 && bar < BARS - 1;
                boolean rest = restAllowed && RNG.nextDouble() < moodRestProbability();
                if (rest) {
                    events.add(new NoteEvent(-1, rhythm[i], 0));
                } else {
                    int velocity = moodVelocity() + (bar * 2) + RNG.nextInt(9) - 4;
                    events.add(new NoteEvent(pitch, rhythm[i], clamp(velocity, 42, 118)));
                    previous = pitch;
                }
            }
            c.bars.add(events);
        }
        return c;
    }

    static int motifPitch(Composition c, int bar, int eventIndex, int previous) {
        int base = c.motif.get(eventIndex % c.motif.size());
        int mode = bar % 6;
        int shiftSteps = 0;

        // Different phrase roles: repeat, answer, sequence, climax, release.
        if (mode == 1) shiftSteps = RNG.nextInt(3) - 1;            // decorated repeat
        if (mode == 2) shiftSteps = 1 + RNG.nextInt(2);           // rising sequence
        if (mode == 3) shiftSteps = -1 - RNG.nextInt(2);          // falling answer
        if (mode == 4) shiftSteps = RNG.nextInt(5) - 2;           // climax variation
        if (mode == 5) shiftSteps = 0;                            // recall original

        if (MOTIF_VARIATION == 0) shiftSteps = Integer.signum(shiftSteps);
        if (MOTIF_VARIATION == 2 && RNG.nextDouble() < 0.35) shiftSteps *= 2;

        int p = moveInPool(base, shiftSteps);
        // Keep the line singable; occasionally connect to previous note.
        if (Math.abs(p - previous) > 12 && RNG.nextDouble() < 0.75) {
            p = nearestPoolPitch(previous + Integer.signum(p - previous) * 5);
        }
        return p;
    }

    static int chooseLeadPitch(int previous, boolean ending, boolean unused) {
        double[] weights = new double[melodyPool.length];
        double total = 0;

        for (int i = 0; i < melodyPool.length; i++) {
            int p = melodyPool[i];
            int interval = Math.abs(p - previous);
            double w = 1.0;

            if (interval <= 2) w *= 3.0;
            else if (interval <= 5) w *= 2.0;
            else if (interval <= 9) w *= 0.85;
            else w *= 0.22;

            if (p > previous) w *= moodAscendingWeight();
            else if (p < previous) w *= moodDescendingWeight();

            if (ending && (p % 12 == tonic)) w *= 9.0;
            if (p < 55 || p > 79) w *= 0.55;

            weights[i] = w;
            total += w;
        }

        double r = RNG.nextDouble() * total;
        for (int i = 0; i < weights.length; i++) {
            r -= weights[i];
            if (r <= 0) return melodyPool[i];
        }
        return melodyPool[melodyPool.length / 2];
    }

    static int[] chooseRhythm() {
        // Mood influences rhythm selection: sad/emotional gets more space.
        int idx;
        if (MOOD.equals("SAD") || MOOD.equals("EMOTIONAL") || MOOD.equals("ROMANTIC")) {
            int[] preferred = {0,2,3,4,5,8};
            idx = preferred[RNG.nextInt(preferred.length)];
        } else {
            idx = RNG.nextInt(RHYTHMS.length);
        }
        return RHYTHMS[idx].clone();
    }

    static int[] chordForBar(int bar) {
        // Diatonic-like triads built from the supplied ordered pitch collection.
        int rootIndex = switch (bar % 4) {
            case 0 -> 0;
            case 1 -> Math.min(2, pitchClasses.length - 1);
            case 2 -> Math.min(4, pitchClasses.length - 1);
            default -> Math.min(1, pitchClasses.length - 1);
        };
        int root = pitchClasses[rootIndex];
        int third = pitchClasses[(rootIndex + 2) % pitchClasses.length];
        int fifth = pitchClasses[(rootIndex + 4) % pitchClasses.length];
        return new int[] { root, third, fifth };
    }

    // ---------------- MIDI ARRANGEMENT ----------------

    static void writeMidi(Composition c, File file) throws Exception {
        Sequence seq = new Sequence(Sequence.PPQ, PPQ);
        Track lead = seq.createTrack();
        addTempo(lead);
        addProgram(lead, 0, 0);          // Acoustic Grand Piano

        Track strings = seq.createTrack();
        if (ADD_STRINGS) addProgram(strings, 1, 48); // String Ensemble 1

        Track cello = seq.createTrack();
        if (ADD_CELLO) addProgram(cello, 2, 42);      // Cello

        Track pad = seq.createTrack();
        if (ADD_PADS) addProgram(pad, 3, 89);         // Warm Pad

        Track bass = seq.createTrack();
        if (ADD_BASS) addProgram(bass, 4, 43);        // Contrabass

        long barStart = 0;
        for (int b = 0; b < c.bars.size(); b++) {
            List<NoteEvent> bar = c.bars.get(b);
            long t = barStart;

            for (NoteEvent e : bar) {
                long dur = e.eighths * (long) EIGHTH;
                if (e.pitch >= 0) {
                    addNote(lead, 0, e.pitch, e.velocity, t, Math.max(60, dur - 18));

                    if (ADD_STRINGS && (b >= 1)) {
                        int stringPitch = clamp(e.pitch + 12, 60, 91);
                        addNote(strings, 1, stringPitch,
                                clamp(e.velocity - 28, 35, 78), t,
                                Math.max(80, dur - 25));
                    }
                }
                t += dur;
            }

            int[] chord = chordForBar(b);
            long barDuration = 4L * PPQ;

            if (ADD_PADS) {
                for (int pc : chord) {
                    int p = 48 + pc;
                    while (p < 48) p += 12;
                    addNote(pad, 3, p, 42, barStart, barDuration - 40);
                }
            }

            if (ADD_BASS) {
                int bassPitch = 36 + chord[0];
                addNote(bass, 4, bassPitch, 65, barStart, barDuration - 35);
            }

            if (ADD_CELLO) {
                // A simple long-note counter-layer, deliberately quieter than lead.
                int celloPc = chord[(b + 1) % chord.length];
                int celloPitch = 48 + celloPc;
                addNote(cello, 2, celloPitch, 52, barStart, barDuration - 35);
            }

            barStart += barDuration;
        }

        MidiSystem.write(seq, 1, file);
    }

    static void addTempo(Track track) throws Exception {
        int micros = 60000000 / BPM;
        byte[] data = {
            (byte) ((micros >> 16) & 0xFF),
            (byte) ((micros >> 8) & 0xFF),
            (byte) (micros & 0xFF)
        };
        MetaMessage tempo = new MetaMessage();
        tempo.setMessage(0x51, data, 3);
        track.add(new MidiEvent(tempo, 0));
    }

    static void addProgram(Track track, int channel, int program) throws Exception {
        ShortMessage pc = new ShortMessage();
        pc.setMessage(ShortMessage.PROGRAM_CHANGE, channel, program, 0);
        track.add(new MidiEvent(pc, 0));
    }

    static void addNote(Track track, int channel, int pitch, int velocity,
                        long start, long duration) throws Exception {
        ShortMessage on = new ShortMessage();
        on.setMessage(ShortMessage.NOTE_ON, channel, clamp(pitch, 0, 127),
                clamp(velocity, 1, 127));
        track.add(new MidiEvent(on, start));

        ShortMessage off = new ShortMessage();
        off.setMessage(ShortMessage.NOTE_OFF, channel, clamp(pitch, 0, 127), 0);
        track.add(new MidiEvent(off, start + Math.max(1, duration)));
    }

    // ---------------- MUSICXML LEAD SHEET ----------------

    static void writeMusicXml(Composition c, File file, String title) throws Exception {
        StringBuilder x = new StringBuilder();
        x.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        x.append("<score-partwise version=\"4.0\"><work><work-title>")
         .append(xmlEscape(title))
         .append("</work-title></work>");
        x.append("<part-list><score-part id=\"P1\"><part-name>Lead Melody</part-name>")
         .append("</score-part></part-list><part id=\"P1\">");

        int divisions = 2; // one quarter note = 2 divisions; eighth = 1
        for (int b = 0; b < c.bars.size(); b++) {
            x.append("<measure number=\"").append(b + 1).append("\">");
            if (b == 0) {
                x.append("<attributes><divisions>").append(divisions)
                 .append("</divisions><time><beats>4</beats><beat-type>4</beat-type></time>")
                 .append("<clef><sign>G</sign><line>2</line></clef></attributes>");
                x.append("<direction placement=\"above\"><direction-type><metronome>")
                 .append("<beat-unit>quarter</beat-unit><per-minute>").append(BPM)
                 .append("</per-minute></metronome></direction-type></direction>");
            }

            for (NoteEvent e : c.bars.get(b)) {
                x.append("<note>");
                if (e.pitch < 0) {
                    x.append("<rest/>");
                } else {
                    appendXmlPitch(x, e.pitch);
                }
                x.append("<duration>").append(e.eighths).append("</duration>");
                x.append("<type>").append(noteType(e.eighths)).append("</type>");
                if (e.eighths == 3 || e.eighths == 6) x.append("<dot/>");
                x.append("</note>");
            }
            x.append("</measure>");
        }
        x.append("</part></score-partwise>");
        Files.writeString(file.toPath(), x.toString(), StandardCharsets.UTF_8);
    }

    static void appendXmlPitch(StringBuilder x, int midi) {
        String[] step = {"C","C","D","D","E","F","F","G","G","A","A","B"};
        int[] alter =      {0, 1, 0, 1, 0, 0, 1, 0, 1, 0, 1, 0};
        int pc = Math.floorMod(midi, 12);
        int octave = midi / 12 - 1;
        x.append("<pitch><step>").append(step[pc]).append("</step>");
        if (alter[pc] != 0) x.append("<alter>").append(alter[pc]).append("</alter>");
        x.append("<octave>").append(octave).append("</octave></pitch>");
    }

    static String noteType(int eighths) {
        return switch (eighths) {
            case 1 -> "eighth";
            case 2 -> "quarter";
            case 3 -> "quarter";
            case 4 -> "half";
            case 6 -> "half";
            case 8 -> "whole";
            default -> "eighth";
        };
    }

    // ---------------- HELPERS ----------------

    static int nearestTonic(int around) {
        int best = melodyPool[0];
        int distance = Integer.MAX_VALUE;
        for (int p : melodyPool) {
            if (p % 12 == tonic && Math.abs(p - around) < distance) {
                best = p;
                distance = Math.abs(p - around);
            }
        }
        return best;
    }

    static int nearestPoolPitch(int target) {
        int best = melodyPool[0];
        int distance = Integer.MAX_VALUE;
        for (int p : melodyPool) {
            if (Math.abs(p - target) < distance) {
                best = p;
                distance = Math.abs(p - target);
            }
        }
        return best;
    }

    static int moveInPool(int pitch, int steps) {
        int index = 0;
        for (int i = 0; i < melodyPool.length; i++) {
            if (melodyPool[i] == pitch) { index = i; break; }
        }
        return melodyPool[clamp(index + steps, 0, melodyPool.length - 1)];
    }

    static int lastSoundingPitch(List<NoteEvent> events, int fallback) {
        for (int i = events.size() - 1; i >= 0; i--) {
            if (events.get(i).pitch >= 0) return events.get(i).pitch;
        }
        return fallback;
    }

    static int moodVelocity() {
        return switch (MOOD) {
            case "SAD" -> 65;
            case "ROMANTIC" -> 73;
            case "DARK" -> 82;
            case "HOPEFUL" -> 84;
            case "EPIC" -> 100;
            default -> 76;
        };
    }

    static double moodAscendingWeight() {
        return switch (MOOD) {
            case "SAD" -> 0.85;
            case "DARK" -> 0.9;
            case "HOPEFUL", "EPIC" -> 1.35;
            default -> 1.0;
        };
    }

    static double moodDescendingWeight() {
        return switch (MOOD) {
            case "SAD", "EMOTIONAL" -> 1.2;
            case "HOPEFUL", "EPIC" -> 0.9;
            default -> 1.0;
        };
    }

    static double moodRestProbability() {
        return switch (MOOD) {
            case "SAD", "EMOTIONAL" -> 0.13;
            case "ROMANTIC" -> 0.10;
            case "DARK" -> 0.08;
            case "EPIC" -> 0.025;
            default -> 0.06;
        };
    }

    static String fingerprint(Composition c) {
        StringBuilder s = new StringBuilder();
        s.append(MOOD).append('|').append(BPM).append('|');
        for (List<NoteEvent> bar : c.bars) {
            s.append('/');
            for (NoteEvent e : bar) {
                s.append(e.pitch).append(':').append(e.eighths).append(',');
            }
        }
        return s.toString();
    }

    static int clamp(int n, int min, int max) {
        return Math.max(min, Math.min(max, n));
    }

    static String xmlEscape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;")
                .replace(">", "&gt;").replace("\"", "&quot;");
    }
}
