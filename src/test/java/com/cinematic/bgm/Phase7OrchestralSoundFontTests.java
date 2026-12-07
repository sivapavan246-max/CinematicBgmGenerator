package com.cinematic.bgm;

import com.cinematic.bgm.audio.AudioModels.*;
import com.cinematic.bgm.audio.OrchestralInstrumentCatalog;
import com.cinematic.bgm.audio.SoundFontAudioRenderer;
import com.cinematic.bgm.audio.SoundFontBank;
import com.cinematic.bgm.audio.SoundFontBank.ResolvedZone;
import com.cinematic.bgm.engine.CinematicEngineCore;
import com.cinematic.bgm.engine.CinematicEngineCore.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.test.context.ActiveProfiles;

import javax.sound.midi.*;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@ActiveProfiles("test")
class Phase7OrchestralSoundFontTests {

    private static final String LEGACY_SF2_SHA256 =
        "659b8b579bd61e6ffc8c0c64fe15ce2e88d7c90ecf8548abb22fef62c8ed9719";
    private static final String CURATED_SF2_SHA256 =
        "2ef92dbcfb34cd396c1f63f32f57407a0bf6d626b85e01620eb1a7263bd7d87f";

    @Autowired
    private ResourceLoader resourceLoader;

    @Test
    void legacyAndCuratedSoundFontsExistIntactWithExpectedPresets() throws Exception {
        ClassPathResource legacyRes = new ClassPathResource("soundfonts/cinematic-ensemble.sf2");
        assertTrue(legacyRes.exists(), "Legacy cinematic-ensemble.sf2 must be preserved");
        byte[] legacyBytes = legacyRes.getContentAsByteArray();
        assertEquals(20_260_462, legacyBytes.length, "Legacy SF2 size must remain unmodified");
        assertEquals(LEGACY_SF2_SHA256, sha256(legacyBytes), "Legacy SF2 hash must remain unmodified");

        ClassPathResource curatedRes = new ClassPathResource("soundfonts/darkwood-orchestral.sf2");
        assertTrue(curatedRes.exists(), "Curated darkwood-orchestral.sf2 must exist");
        byte[] curatedBytes = curatedRes.getContentAsByteArray();
        assertEquals(43_910_412, curatedBytes.length, "Curated SF2 byte count mismatch");
        assertEquals(CURATED_SF2_SHA256, sha256(curatedBytes), "Curated SF2 SHA-256 mismatch");

        SoundFontBank bank;
        try (InputStream is = curatedRes.getInputStream()) {
            bank = SoundFontBank.load(is);
        }

        // Verify all 18 curated presets load cleanly
        int[][] requiredPresets = {
            {0, 0}, {0, 40}, {0, 41}, {0, 42}, {0, 43}, {0, 44}, {0, 45}, {0, 47},
            {0, 48}, {0, 49}, {0, 56}, {0, 57}, {0, 58}, {0, 59}, {0, 60}, {0, 61},
            {0, 89}, {128, 48}
        };
        for (int[] bp : requiredPresets) {
            assertTrue(bank.hasPreset(bp[0], bp[1]),
                String.format("Missing curated preset %03d:%03d", bp[0], bp[1]));
        }
        assertEquals(18, bank.listPresetSummaries().size());

        // Verify playable sample zones for melodic orchestral & Bank 128 percussion keys
        assertFalse(bank.resolveZones(0, 40, 72, 95).isEmpty(), "Violin zone missing");
        assertFalse(bank.resolveZones(0, 41, 60, 85).isEmpty(), "Viola zone missing");
        assertFalse(bank.resolveZones(0, 47, 45, 100).isEmpty(), "Timpani zone missing");
        assertFalse(bank.resolveZones(0, 60, 55, 92).isEmpty(), "French Horn zone missing");
        assertFalse(bank.resolveZones(0, 56, 67, 96).isEmpty(), "Trumpet zone missing");
        assertFalse(bank.resolveZones(0, 57, 50, 92).isEmpty(), "Trombone zone missing");
        assertFalse(bank.resolveZones(0, 58, 38, 90).isEmpty(), "Tuba zone missing");
        assertFalse(bank.resolveZones(128, 48, 36, 110).isEmpty(), "Orch Bass Drum zone missing");
        assertFalse(bank.resolveZones(128, 48, 38, 100).isEmpty(), "Orch Snare zone missing");
        assertFalse(bank.resolveZones(128, 48, 57, 110).isEmpty(), "Orch Crash Cymbal zone missing");
        assertFalse(bank.resolveZones(128, 48, 86, 105).isEmpty(), "Taiko Hit zone missing");

        // Triangle open (81) & muted (80) carry matching non-zero exclusiveClass in 128:048
        List<ResolvedZone> triOpen = bank.resolveZones(128, 48, 81, 90);
        List<ResolvedZone> triClosed = bank.resolveZones(128, 48, 80, 90);
        assertFalse(triOpen.isEmpty());
        assertFalse(triClosed.isEmpty());
        assertTrue(triOpen.get(0).exclusiveClass() > 0, "Expected non-zero exclusiveClass on open triangle");
        assertEquals(triOpen.get(0).exclusiveClass(), triClosed.get(0).exclusiveClass());
    }

    @Test
    void rendersAllNewOrchestralInstrumentsAndPercussionToValidWavAndMp3() throws Exception {
        SoundFontAudioRenderer upgradedRenderer = new SoundFontAudioRenderer(
            resourceLoader, true, "classpath:soundfonts/darkwood-orchestral.sf2"
        );
        AudioEffectsSettings effects = new AudioEffectsSettings(0.28, 0.78, 1.08, 0.0, 192);

        ArrangementData fullOrch = buildMultiSectionOrchestralCue(96);
        AudioRenderResult fullWav = upgradedRenderer.render(
            new AudioRenderRequest(701L, "Phase7_Orch_Check", fullOrch, 96, null, effects, AudioFormatType.WAV)
        );
        assertTrue(fullWav.usedSoundFont());
        assertTrue(fullWav.peakAmplitude() > 0.08 && fullWav.peakAmplitude() <= 0.99);
        assertEquals(18, upgradedRenderer.rendererInfo().loadedInstruments().size());

        try (AudioInputStream ais = AudioSystem.getAudioInputStream(new ByteArrayInputStream(fullWav.bytes()))) {
            AudioFormat fmt = ais.getFormat();
            assertEquals(44100.0f, fmt.getSampleRate(), 0.1f);
            assertEquals(16, fmt.getSampleSizeInBits());
            assertEquals(2, fmt.getChannels());
        }

        // Verify EVERY orchestral track present in the test cue is independently audible when soloed (18 presets!)
        Set<String> tracksInCue = new LinkedHashSet<>();
        for (TrackNoteInfo n : fullOrch.notes) {
            tracksInCue.add(OrchestralInstrumentCatalog.normalizeTrackKey(n.track));
        }
        assertEquals(18, tracksInCue.size(), "Expected all 18 canonical tracks covered in orchestral verification cue");
        for (String track : tracksInCue) {
            Map<String, TrackMixSetting> soloMix = Map.of(track, new TrackMixSetting(false, true, 0.0));
            AudioRenderResult soloWav = upgradedRenderer.render(
                new AudioRenderRequest(702L, "Solo_" + track, fullOrch, 96, soloMix, effects, AudioFormatType.WAV)
            );
            double rms = computeRms(soloWav.bytes());
            assertTrue(rms > 0.0015, "Solo orchestral track '" + track + "' rendered too quietly: rms=" + rms);
        }

        AudioRenderResult fullMp3 = upgradedRenderer.render(
            new AudioRenderRequest(703L, "Phase7_Orch_Check_MP3", fullOrch, 96, null, effects, AudioFormatType.MP3)
        );
        assertTrue(fullMp3.bytes().length > 40_000);
        assertTrue(fullMp3.bytes().length < fullWav.bytes().length);
    }

    @Test
    void expandedMidiExportWritesNonCollidingChannelsAndPercussionChannel9() throws Exception {
        EngineConfig cfg = new EngineConfig();
        cfg.notes = new String[]{"D", "E", "F", "G", "A", "Bb", "C", "D", "E", "F", "G", "A"};
        cfg.bpm = 96;
        cfg.bars = 8;
        CinematicEngineCore core = new CinematicEngineCore(cfg, 42L);

        ArrangementData arr = buildMultiSectionOrchestralCue(96);
        byte[] midi = core.writeMidiFromArrangement(arr);
        assertTrue(midi.length > 200);

        Sequence seq = MidiSystem.getSequence(new ByteArrayInputStream(midi));
        assertTrue(seq.getTracks().length >= 10, "Expected separate MIDI tracks for extended orchestral sections");

        Map<Integer, Integer> channelPrograms = new HashMap<>();
        Map<Integer, Integer> channelNotes = new HashMap<>();
        for (Track tr : seq.getTracks()) {
            for (int i = 0; i < tr.size(); i++) {
                MidiMessage msg = tr.get(i).getMessage();
                if (msg instanceof ShortMessage sm) {
                    if (sm.getCommand() == ShortMessage.PROGRAM_CHANGE) {
                        channelPrograms.put(sm.getChannel(), sm.getData1());
                    } else if (sm.getCommand() == ShortMessage.NOTE_ON && sm.getData2() > 0) {
                        channelNotes.merge(sm.getChannel(), 1, Integer::sum);
                    }
                }
            }
        }
        assertEquals(48, channelPrograms.get(9), "Channel 9 must select GM Orchestra Kit (program 48)");
        assertTrue(channelNotes.getOrDefault(9, 0) >= 6, "Expected percussion hits on Channel 9");
        assertTrue(channelPrograms.size() >= 8, "Expected non-colliding MIDI channels across sections: " + channelPrograms);
    }

    @Test
    void comparesLegacyVsUpgradedSoundFontsAndMeasuresRenderHeapUsage() throws Exception {
        SoundFontAudioRenderer legacyRenderer = new SoundFontAudioRenderer(
            resourceLoader, true, "classpath:soundfonts/cinematic-ensemble.sf2"
        );
        SoundFontAudioRenderer upgradedRenderer = new SoundFontAudioRenderer(
            resourceLoader, true, "classpath:soundfonts/darkwood-orchestral.sf2"
        );

        long legacyLoadHeapDelta = measureLoadHeapBytes("soundfonts/cinematic-ensemble.sf2");
        long upgradedLoadHeapDelta = measureLoadHeapBytes("soundfonts/darkwood-orchestral.sf2");

        ArrangementData orchCue = buildMultiSectionOrchestralCue(96);
        AudioEffectsSettings effects = new AudioEffectsSettings(0.32, 0.78, 1.08, 0.0, 192);

        AudioRenderResult oldOrchWav = legacyRenderer.render(
            new AudioRenderRequest(801L, "Legacy_Orch", orchCue, 96, null, effects, AudioFormatType.WAV)
        );
        AudioRenderResult newOrchWav = upgradedRenderer.render(
            new AudioRenderRequest(802L, "Darkwood_Orch", orchCue, 96, null, effects, AudioFormatType.WAV)
        );
        AudioRenderResult oldOrchMp3 = legacyRenderer.render(
            new AudioRenderRequest(803L, "Legacy_Orch", orchCue, 96, null, effects, AudioFormatType.MP3)
        );
        AudioRenderResult newOrchMp3 = upgradedRenderer.render(
            new AudioRenderRequest(804L, "Darkwood_Orch", orchCue, 96, null, effects, AudioFormatType.MP3)
        );

        assertTrue(oldOrchWav.usedSoundFont() && newOrchWav.usedSoundFont());
        assertFalse(Arrays.equals(oldOrchWav.bytes(), newOrchWav.bytes()),
            "Curated orchestral SoundFont must differ substantially from legacy 5-preset bank on full orchestral cue");

        // Save comparison artifacts if property phase7.comparison.dir is set cleanly for manual review
        String outDirProp = System.getProperty("phase7.comparison.dir");
        if (outDirProp != null && !outDirProp.isBlank()) {
            Path dir = Paths.get(outDirProp);
            Files.createDirectories(dir);
            Files.write(dir.resolve("old_cinematic_ensemble_orch.wav"), oldOrchWav.bytes());
            Files.write(dir.resolve("new_darkwood_orchestral_orch.wav"), newOrchWav.bytes());
            Files.write(dir.resolve("old_cinematic_ensemble_orch.mp3"), oldOrchMp3.bytes());
            Files.write(dir.resolve("new_darkwood_orchestral_orch.mp3"), newOrchMp3.bytes());
        }

        double legacyMb = legacyLoadHeapDelta / (1024.0 * 1024.0);
        double upgradedMb = upgradedLoadHeapDelta / (1024.0 * 1024.0);
        assertTrue(upgradedMb < 95.0, "Loaded SoundFont retained heap should stay well under Render 512 MB cap: " + upgradedMb + " MB");

        System.out.printf(
            "PHASE71_COMPARISON: legacyHeapMB=%.2f, upgradedHeapMB=%.2f, oldWavMs=%d(rms=%.4f,peak=%.4f), newWavMs=%d(rms=%.4f,peak=%.4f), oldMp3KB=%d, newMp3KB=%d%n",
            legacyMb, upgradedMb,
            oldOrchWav.renderTimeMs(), computeRms(oldOrchWav.bytes()), oldOrchWav.peakAmplitude(),
            newOrchWav.renderTimeMs(), computeRms(newOrchWav.bytes()), newOrchWav.peakAmplitude(),
            oldOrchMp3.bytes().length / 1024, newOrchMp3.bytes().length / 1024
        );
    }

    private static long measureLoadHeapBytes(String classpathLocation) throws Exception {
        forceGc();
        long before = usedHeap();
        SoundFontBank bank;
        try (InputStream is = new ClassPathResource(classpathLocation).getInputStream()) {
            bank = SoundFontBank.load(is);
        }
        assertNotNull(bank);
        forceGc();
        long after = usedHeap();
        int keepAlive = bank.samplePool().length;
        assertTrue(keepAlive > 0);
        return Math.max(0L, after - before);
    }

    private static void forceGc() throws InterruptedException {
        System.gc();
        Thread.sleep(40);
        System.gc();
    }

    private static long usedHeap() {
        Runtime rt = Runtime.getRuntime();
        return rt.totalMemory() - rt.freeMemory();
    }

    private static ArrangementData buildMultiSectionOrchestralCue(int bpm) {
        ArrangementData arr = new ArrangementData();
        arr.bars = List.of();
        arr.chords = List.of();
        arr.notes = new ArrayList<>();
        arr.expressionEvents = new ArrayList<>();
        arr.durationSeconds = 12.0;
        arr.totalBeats = 19.2;

        double secPerBeat = 60.0 / bpm;
        int ppq = 480;

        // Strings + Brass + Piano + Timpani + Bank 128 Orchestra Kit over D minor cinematic cadence (Dm - Bb - Gm - A)
        int[] chordRoots = {50, 46, 43, 45};
        for (int bar = 0; bar < 4; bar++) {
            double bStartSec = bar * 4 * secPerBeat;
            long bTick = (long) bar * 4 * ppq;
            int root = chordRoots[bar];

            addTrackNote(arr, "violin", 5, 0, 40, bar + 1, root + 24, 92, bStartSec, 2.0 * secPerBeat, bTick, 2L * ppq);
            addTrackNote(arr, "viola", 6, 0, 41, bar + 1, root + 15, 82, bStartSec, 3.8 * secPerBeat, bTick, 4L * ppq);
            addTrackNote(arr, "tremolo_strings", 7, 0, 44, bar + 1, root + 19, 80, bStartSec, 2.0 * secPerBeat, bTick, 2L * ppq);
            addTrackNote(arr, "pizzicato_strings", 8, 0, 45, bar + 1, root + 12, 92, bStartSec + 1.0 * secPerBeat, 0.5 * secPerBeat, bTick + ppq, ppq / 2);
            addTrackNote(arr, "strings", 1, 0, 48, bar + 1, root + 12, 80, bStartSec, 3.8 * secPerBeat, bTick, 4L * ppq);
            addTrackNote(arr, "slow_strings", 10, 0, 49, bar + 1, root + 7, 78, bStartSec, 3.8 * secPerBeat, bTick, 4L * ppq);
            addTrackNote(arr, "cello", 2, 0, 42, bar + 1, root + 7, 88, bStartSec, 3.8 * secPerBeat, bTick, 4L * ppq);
            addTrackNote(arr, "bass", 4, 0, 43, bar + 1, root - 12, 92, bStartSec, 3.9 * secPerBeat, bTick, 4L * ppq);
            addTrackNote(arr, "horn", 15, 0, 60, bar + 1, root + 12, 94, bStartSec, 3.5 * secPerBeat, bTick, 3L * ppq);
            addTrackNote(arr, "trumpet", 11, 0, 56, bar + 1, root + 24, 90, bStartSec + 1.0 * secPerBeat, 1.5 * secPerBeat, bTick + ppq, (long) (1.5 * ppq));
            addTrackNote(arr, "muted_trumpet", 14, 0, 59, bar + 1, root + 24, 86, bStartSec + 2.5 * secPerBeat, 1.0 * secPerBeat, bTick + (long) (2.5 * ppq), ppq);
            addTrackNote(arr, "brass_section", 11, 0, 61, bar + 1, root + 12, 90, bStartSec + 2.0 * secPerBeat, 1.8 * secPerBeat, bTick + 2L * ppq, 2L * ppq);
            addTrackNote(arr, "trombone", 12, 0, 57, bar + 1, root + 3, 88, bStartSec, 3.0 * secPerBeat, bTick, 3L * ppq);
            addTrackNote(arr, "tuba", 13, 0, 58, bar + 1, root - 12, 90, bStartSec, 3.5 * secPerBeat, bTick, 3L * ppq);
            addTrackNote(arr, "piano", 0, 0, 0, bar + 1, root + 19, 86, bStartSec + 0.5 * secPerBeat, 1.5 * secPerBeat, bTick + ppq / 2, (long) (1.5 * ppq));
            addTrackNote(arr, "pad", 3, 0, 89, bar + 1, root + 12, 74, bStartSec, 4.0 * secPerBeat, bTick, 4L * ppq);
            addTrackNote(arr, "timpani", 8, 0, 47, bar + 1, root - 12, 108, bStartSec, 1.2 * secPerBeat, bTick, ppq);

            // Bank 128 Orchestra Kit on MIDI Channel 9 (bass drum 36, orch snare 38, crash 57, triangle choke 81->80)
            addTrackNote(arr, "percussion", 9, 128, 48, bar + 1, 36, 112, bStartSec, 0.5 * secPerBeat, bTick, ppq / 2);
            addTrackNote(arr, "percussion", 9, 128, 48, bar + 1, 38, 96, bStartSec + 2.0 * secPerBeat, 0.4 * secPerBeat, bTick + 2L * ppq, ppq / 2);
            addTrackNote(arr, "percussion", 9, 128, 48, bar + 1, 81, 84, bStartSec + 1.0 * secPerBeat, 0.8 * secPerBeat, bTick + ppq, ppq);
            addTrackNote(arr, "percussion", 9, 128, 48, bar + 1, 80, 90, bStartSec + 1.5 * secPerBeat, 0.25 * secPerBeat, bTick + (long) (1.5 * ppq), ppq / 4);
            if (bar == 0 || bar == 3) {
                addTrackNote(arr, "percussion", 9, 128, 48, bar + 1, 57, 108, bStartSec, 1.5 * secPerBeat, bTick, ppq);
            }
        }

        // Swell CC11 expression curve on horns & strings
        ExpressionEvent cc = new ExpressionEvent();
        cc.track = "horn";
        cc.channel = 15;
        cc.controller = 11;
        cc.value = 118;
        cc.tick = 4L * ppq;
        cc.bar = 2;
        cc.type = "CC11";
        arr.expressionEvents.add(cc);

        arr.totalNotes = arr.notes.size();
        return arr;
    }

    private static void addTrackNote(
            ArrangementData arr, String track, int ch, int bank, int prog, int bar,
            int pitch, int vel, double startSec, double durSec, long startTick, long durTick) {
        TrackNoteInfo n = new TrackNoteInfo();
        n.track = track;
        n.channel = ch;
        n.bank = bank;
        n.program = prog;
        n.bar = bar;
        n.pitch = pitch;
        n.noteName = "N" + pitch;
        n.velocity = vel;
        n.startSeconds = startSec;
        n.durationSeconds = durSec;
        n.startTick = startTick;
        n.durationTick = durTick;
        n.eighths = Math.max(1, (int) Math.round(durTick / 240.0));
        arr.notes.add(n);
    }

    private static double computeRms(byte[] wavBytes) throws Exception {
        try (AudioInputStream ais = AudioSystem.getAudioInputStream(new ByteArrayInputStream(wavBytes))) {
            byte[] pcm = ais.readAllBytes();
            ByteBuffer bb = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN);
            int frames = pcm.length / 4;
            double sumSq = 0.0;
            for (int f = 0; f < frames; f++) {
                double l = bb.getShort(f * 4) / 32768.0;
                double r = bb.getShort(f * 4 + 2) / 32768.0;
                sumSq += 0.5 * (l * l + r * r);
            }
            return frames > 0 ? Math.sqrt(sumSq / frames) : 0.0;
        }
    }

    private static String sha256(byte[] data) throws Exception {
        byte[] dig = MessageDigest.getInstance("SHA-256").digest(data);
        StringBuilder sb = new StringBuilder();
        for (byte b : dig) sb.append(String.format("%02x", b & 0xFF));
        return sb.toString();
    }
}
