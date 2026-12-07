package com.cinematic.bgm.audio;

import com.cinematic.bgm.audio.AudioModels.*;
import com.cinematic.bgm.audio.OrchestralInstrumentCatalog.InstrumentSpec;
import com.cinematic.bgm.audio.SoundFontBank.ResolvedZone;
import com.cinematic.bgm.engine.CinematicEngineCore.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.*;

/**
 * High-efficiency pure-Java offline SoundFont 2 wavetable audio renderer.
 * Supports lazy SoundFont loading, track mixing (Mute/Solo/Volume dB),
 * MIDI expression (CC11), modulation (CC1 vibrato), sustain pedal (CC64),
 * stereo hall reverb + limiting, WAV output and pure-Java MP3 encoding.
 */
@Service
public class SoundFontAudioRenderer implements AudioRendererPort {

    private static final String RENDERER_ID = "soundfont-dsp-java17";
    private static final String RENDERER_NAME = "Pure-Java SoundFont 2.04 + Schroeder Stereo DSP";
    public static final int SAMPLE_RATE = 44100;
    private static final int CHANNELS = 2;

    private final ResourceLoader resourceLoader;
    private final boolean enabled;
    private final String soundFontPath;
    private final double maxRenderDurationSeconds;
    private final int maxRenderSamples;
    private final Object bankLock = new Object();

    private volatile SoundFontBank cachedBank;
    private volatile boolean bankAttempted = false;
    private volatile String bankLoadWarning = null;

    public SoundFontAudioRenderer(ResourceLoader resourceLoader, boolean enabled, String soundFontPath) {
        this(resourceLoader, enabled, soundFontPath, 270.0, 270 * SAMPLE_RATE);
    }

    @Autowired
    public SoundFontAudioRenderer(
            ResourceLoader resourceLoader,
            @Value("${app.audio.enabled:true}") boolean enabled,
            @Value("${app.audio.soundfont-path:classpath:soundfonts/darkwood-orchestral.sf2}") String soundFontPath,
            @Value("${app.audio.max-render-duration-seconds:270}") double maxRenderDurationSeconds,
            @Value("${app.audio.max-render-samples:11907000}") int maxRenderSamples) {
        this.resourceLoader = resourceLoader;
        this.enabled = enabled;
        this.soundFontPath = soundFontPath;
        this.maxRenderDurationSeconds = Math.max(5.0, maxRenderDurationSeconds);
        this.maxRenderSamples = Math.max(SAMPLE_RATE * 5, maxRenderSamples);
    }

    @Override
    public AudioRendererInfo rendererInfo() {
        SoundFontBank bank = cachedBank;
        boolean loaded = bank != null;
        boolean legacySf2 = soundFontPath != null && soundFontPath.contains("cinematic-ensemble");
        String defaultBankLabel = legacySf2
            ? "Cinematic Ensemble Subset (Lazy-Loaded MIT FluidR3_GM)"
            : "Darkwood Orchestral (Curated FluidR3 GM, Lazy-Loaded)";
        List<String> defaultPresets = legacySf2
            ? List.of("000:000 Yamaha Grand Piano", "000:042 Cello", "000:043 Contrabass", "000:048 Strings", "000:089 Warm Pad")
            : OrchestralInstrumentCatalog.curatedPresetSummaries();

        return new AudioRendererInfo(
            enabled,
            RENDERER_ID,
            RENDERER_NAME,
            loaded ? bank.bankName() : defaultBankLabel,
            loaded && !bank.copyright().isBlank() ? bank.copyright() : "MIT License (FluidR3_GM subset, Frank Wen)",
            loaded,
            loaded ? bank.listPresetSummaries() : defaultPresets,
            List.of("WAV", "MP3"),
            "LGPL v2.1+ (io.github.raphimc:jump3r Pure-Java LAME 3.98.4)",
            bankLoadWarning != null
                ? bankLoadWarning
                : "Offline CPU wavetable renderer; SoundFont loads lazily on first render to conserve RAM."
        );
    }

    @Override
    public AudioRenderResult render(AudioRenderRequest request, RenderProgressListener progressListener) {
        if (!enabled) {
            throw new IllegalStateException("Audio rendering is disabled on this server (app.audio.enabled=false).");
        }
        if (request == null || request.arrangement() == null || request.arrangement().notes == null) {
            throw new IllegalArgumentException("Arrangement data is required for audio rendering.");
        }

        long t0 = System.nanoTime();
        ArrangementData arr = request.arrangement();
        AudioEffectsSettings effects = (request.effects() != null ? request.effects() : AudioEffectsSettings.defaults()).sanitized();

        double totalDurationSeconds = estimateTotalDurationSeconds(arr, effects);
        long computedSamplesLong = (long) Math.ceil(totalDurationSeconds * SAMPLE_RATE);
        if (totalDurationSeconds > maxRenderDurationSeconds || computedSamplesLong > maxRenderSamples
                || computedSamplesLong * 4L + 44L > Integer.MAX_VALUE - 1024L) {
            throw new IllegalArgumentException(String.format(
                "Requested render duration (%.1fs, %d frames) exceeds safe server limit (%.1fs / %d frames).",
                totalDurationSeconds, computedSamplesLong, maxRenderDurationSeconds, maxRenderSamples
            ));
        }

        report(progressListener, "Loading SoundFont bank", 5);

        SoundFontBank bank = ensureSoundFontLoaded();
        boolean usingSf2 = bank != null;

        Map<String, TrackMixSetting> mixMap = normalizeMixer(request.mixer(), arr.notes);
        boolean anySolo = mixMap.values().stream().anyMatch(TrackMixSetting::solo);

        // Compute active tracks and gains dynamically across core + extended orchestral tracks
        Map<String, Double> trackGain = new HashMap<>();
        for (Map.Entry<String, TrackMixSetting> entry : mixMap.entrySet()) {
            TrackMixSetting m = entry.getValue();
            boolean active = anySolo ? (m.solo() && !m.muted()) : !m.muted();
            trackGain.put(entry.getKey(), active ? Math.pow(10.0, m.volumeDb() / 20.0) : 0.0);
        }

        double scoreDuration = estimateScoreDurationSeconds(arr);
        int totalSamples = (int) computedSamplesLong;

        // Memory-safe float32 buffers (3 arrays * 4 bytes = 12 bytes/frame vs 32 bytes/frame with 4 double arrays)
        float[] dryLeft = new float[totalSamples];
        float[] dryRight = new float[totalSamples];
        float[] sendMono = new float[totalSamples];

        // Build per-channel CC automation maps (CC11 Expression, CC1 Modulation, CC64 Sustain)
        Map<Integer, List<CcPoint>> cc11ByChannel = new HashMap<>();
        Map<Integer, List<CcPoint>> cc1ByChannel = new HashMap<>();
        Map<Integer, List<CcPoint>> cc64ByChannel = new HashMap<>();
        double secondsPerTick = 60.0 / (Math.max(30, request.bpm()) * 480.0);

        if (arr.expressionEvents != null) {
            for (ExpressionEvent evt : arr.expressionEvents) {
                double timeSec = Math.max(0.0, evt.tick * secondsPerTick);
                CcPoint pt = new CcPoint(timeSec, evt.value);
                if (evt.controller == 11) {
                    cc11ByChannel.computeIfAbsent(evt.channel, k -> new ArrayList<>()).add(pt);
                } else if (evt.controller == 1) {
                    cc1ByChannel.computeIfAbsent(evt.channel, k -> new ArrayList<>()).add(pt);
                } else if (evt.controller == 64) {
                    cc64ByChannel.computeIfAbsent(evt.channel, k -> new ArrayList<>()).add(pt);
                }
            }
        }
        sortCcMap(cc11ByChannel);
        sortCcMap(cc1ByChannel);
        sortCcMap(cc64ByChannel);

        List<TrackNoteInfo> playable = arr.notes.stream()
            .filter(n -> n.pitch >= 0
                && trackGain.getOrDefault(OrchestralInstrumentCatalog.normalizeTrackKey(n.track), 0.0) > 0.0)
            .sorted(Comparator.comparingDouble((TrackNoteInfo n) -> n.startSeconds))
            .toList();

        report(progressListener, "Synthesizing orchestral voices", 15);

        int noteIdx = 0;
        int totalPlayable = Math.max(1, playable.size());
        short[] pool = usingSf2 ? bank.samplePool() : null;

        // Pre-resolve SF2 zones once in chronological order so exclusive-class chokes (e.g. hi-hat open->closed) resolve cleanly
        record PlayableItem(TrackNoteInfo note, String normTrack, InstrumentSpec spec,
                            int effectiveChannel, int effectiveBank, int effectiveProgram,
                            List<ResolvedZone> zones) {}
        List<PlayableItem> resolvedItems = new ArrayList<>(playable.size());
        Map<Long, List<Double>> exclTimes = new HashMap<>();
        Set<String> activePlayableTracks = new HashSet<>();

        for (TrackNoteInfo note : playable) {
            String normTrack = OrchestralInstrumentCatalog.normalizeTrackKey(note.track);
            activePlayableTracks.add(normTrack);
            InstrumentSpec spec = OrchestralInstrumentCatalog.lookupByTrack(normTrack);
            boolean perc = OrchestralInstrumentCatalog.isPercussion(note.channel, note.bank, normTrack);
            int effectiveBank = perc ? OrchestralInstrumentCatalog.PERCUSSION_BANK : Math.max(0, note.bank);
            int effectiveChannel = perc ? OrchestralInstrumentCatalog.PERCUSSION_CHANNEL : Math.max(0, Math.min(15, note.channel));
            int effectiveProgram = resolveProgram(note, normTrack, spec, perc);
            List<ResolvedZone> zones = usingSf2
                ? bank.resolveZones(effectiveBank, effectiveProgram, note.pitch, note.velocity)
                : List.of();
            resolvedItems.add(new PlayableItem(note, normTrack, spec, effectiveChannel, effectiveBank, effectiveProgram, zones));
            for (ResolvedZone z : zones) {
                if (z.exclusiveClass() > 0) {
                    long gKey = (((long) effectiveChannel) << 16) | (z.exclusiveClass() & 0xFFFFL);
                    exclTimes.computeIfAbsent(gKey, k -> new ArrayList<>()).add(Math.max(0.0, note.startSeconds));
                }
            }
        }

        int activeTrackCount = activePlayableTracks.size();
        double ensembleHeadroom = activeTrackCount <= 5
            ? 1.0
            : Math.max(0.66, Math.sqrt(5.0 / activeTrackCount));

        for (PlayableItem item : resolvedItems) {
            TrackNoteInfo note = item.note();
            double tg = trackGain.getOrDefault(item.normTrack(), 0.0) * ensembleHeadroom;
            if (tg <= 0.0) {
                noteIdx++;
                continue;
            }

            double noteStartSec = Math.max(0.0, note.startSeconds);
            double noteEndSec = Math.max(noteStartSec + 0.05, note.startSeconds + note.durationSeconds);

            // Extend note release point if CC64 Sustain Pedal is down at note-off (disabled on Ch 9 percussion hits)
            double releaseTriggerSec = item.effectiveChannel() == OrchestralInstrumentCatalog.PERCUSSION_CHANNEL
                ? noteEndSec
                : resolveSustainHoldEnd(cc64ByChannel.get(note.channel), noteEndSec, scoreDuration + 0.4);

            List<CcPoint> chCc11 = cc11ByChannel.get(note.channel);
            List<CcPoint> chCc1 = cc1ByChannel.get(note.channel);

            double trackPan = item.spec().defaultPan();
            double trackReverbBase = item.spec().defaultReverbSend();
            double baseTrim = item.spec().baseTrim();

            if (usingSf2 && !item.zones().isEmpty()) {
                List<ResolvedZone> zones = item.zones();
                double zoneNorm = zones.size() > 2 ? (1.4 / Math.sqrt(zones.size())) : 1.0;
                for (ResolvedZone z : zones) {
                    double chokeSec = findExclusiveChokeTime(exclTimes, item.effectiveChannel(), z.exclusiveClass(), noteStartSec);
                    renderSf2Zone(
                        pool, z, note, baseTrim, noteStartSec, releaseTriggerSec, chokeSec,
                        tg * zoneNorm, trackPan, trackReverbBase,
                        chCc11, chCc1,
                        dryLeft, dryRight, sendMono, totalSamples
                    );
                }
            } else {
                renderAdditiveFallbackNote(
                    note, noteStartSec, releaseTriggerSec, tg, trackPan, trackReverbBase,
                    chCc11, chCc1, dryLeft, dryRight, sendMono, totalSamples
                );
            }

            noteIdx++;
            if (noteIdx % 16 == 0 || noteIdx == totalPlayable) {
                int pct = 15 + (int) Math.round((noteIdx / (double) totalPlayable) * 58.0);
                report(progressListener, "Synthesizing voices (" + noteIdx + "/" + totalPlayable + ")", Math.min(73, pct));
            }
        }

        report(progressListener, "Applying cinematic reverb & mastering limiter", 78);
        double peak = CinematicReverbDsp.processMasterBus(
            dryLeft, dryRight, sendMono, totalSamples, SAMPLE_RATE, effects
        );
        // Release reverb send buffer immediately before PCM/MP3 encoding
        sendMono = null;

        report(progressListener, "Encoding " + request.format().name(), 90);
        byte[] outBytes;
        if (request.format() == AudioFormatType.MP3) {
            byte[] pcmBytes = floatBuffersToPcm16(dryLeft, dryRight, totalSamples);
            dryLeft = null;
            dryRight = null;
            outBytes = Mp3Encoder.encodePcmToMp3(pcmBytes, SAMPLE_RATE, CHANNELS, effects.mp3BitrateKbps());
            pcmBytes = null;
        } else {
            outBytes = writeDirectWav(dryLeft, dryRight, totalSamples);
            dryLeft = null;
            dryRight = null;
        }

        long elapsedMs = Math.max(1L, (System.nanoTime() - t0) / 1_000_000L);
        String safeStem = (request.stem() == null || request.stem().isBlank()) ? "Cinematic_Cue" : request.stem();
        String filename = safeStem + "." + request.format().extension();

        report(progressListener, "Completed", 100);
        return new AudioRenderResult(
            request.format(),
            filename,
            request.format().mimeType(),
            outBytes,
            totalSamples / (double) SAMPLE_RATE,
            SAMPLE_RATE,
            CHANNELS,
            elapsedMs,
            usingSf2,
            RENDERER_NAME,
            peak
        );
    }

    public static double estimateScoreDurationSeconds(ArrangementData arr) {
        if (arr == null) return 1.0;
        double maxNoteEndSec = 0.0;
        if (arr.notes != null) {
            for (TrackNoteInfo n : arr.notes) {
                if (n.pitch >= 0) {
                    double endSec = n.startSeconds + Math.max(0.06, n.durationSeconds);
                    if (endSec > maxNoteEndSec) maxNoteEndSec = endSec;
                }
            }
        }
        return Math.max(Math.max(arr.durationSeconds, maxNoteEndSec), 1.0);
    }

    public static double estimateTotalDurationSeconds(ArrangementData arr, AudioEffectsSettings effects) {
        AudioEffectsSettings cfg = (effects != null ? effects : AudioEffectsSettings.defaults()).sanitized();
        double scoreDuration = estimateScoreDurationSeconds(arr);
        double tailSeconds = 1.6 + cfg.reverbWet() * 2.0 + cfg.roomSize() * 0.8;
        return scoreDuration + tailSeconds;
    }

    private SoundFontBank ensureSoundFontLoaded() {
        SoundFontBank existing = cachedBank;
        if (existing != null || bankAttempted) {
            return existing;
        }
        synchronized (bankLock) {
            if (cachedBank != null || bankAttempted) {
                return cachedBank;
            }
            bankAttempted = true;
            if (soundFontPath == null || soundFontPath.isBlank()) {
                bankLoadWarning = "No SoundFont configured; using pure-Java harmonic fallback synthesizer.";
                return null;
            }
            try {
                Resource res = resourceLoader.getResource(soundFontPath);
                if (!res.exists()) {
                    bankLoadWarning = "SoundFont resource not found (" + soundFontPath + "); using fallback synthesizer.";
                    return null;
                }
                try (InputStream is = res.getInputStream()) {
                    cachedBank = SoundFontBank.load(is);
                    bankLoadWarning = null;
                }
            } catch (Exception e) {
                bankLoadWarning = "Failed to load SoundFont (" + e.getMessage() + "); using fallback synthesizer.";
            }
            return cachedBank;
        }
    }

    /**
     * Releases the cached SoundFont sample pool if memory needs to be reclaimed.
     */
    public void unloadSoundFontCache() {
        synchronized (bankLock) {
            cachedBank = null;
            bankAttempted = false;
        }
    }

    private void renderSf2Zone(
            short[] pool,
            ResolvedZone z,
            TrackNoteInfo note,
            double baseTrim,
            double noteStartSec,
            double releaseTriggerSec,
            double chokeEndSec,
            double trackGain,
            double trackPan,
            double trackReverbBase,
            List<CcPoint> cc11,
            List<CcPoint> cc1,
            float[] dryLeft,
            float[] dryRight,
            float[] sendMono,
            int totalSamples) {

        int startIdx = (int) Math.round(noteStartSec * SAMPLE_RATE);
        int delaySamples = (int) Math.round(z.delaySec() * SAMPLE_RATE);
        int beginSample = startIdx + delaySamples;
        if (beginSample >= totalSamples || z.endSample() <= z.startSample()) {
            return;
        }

        double attackSamples = Math.max(1.0, z.attackSec() * SAMPLE_RATE);
        double holdSamples = Math.max(0.0, z.holdSec() * SAMPLE_RATE);
        double decaySamples = Math.max(1.0, z.decaySec() * SAMPLE_RATE);
        double sustainLvl = z.sustainLevel();
        double releaseSamples = Math.max(SAMPLE_RATE * 0.04, z.releaseSec() * SAMPLE_RATE);

        int releaseStartSample = Math.max(beginSample + 1, (int) Math.round(releaseTriggerSec * SAMPLE_RATE));
        int renderEndSample = Math.min(totalSamples, releaseStartSample + (int) Math.ceil(releaseSamples) + 64);
        int chokeFadeSamples = Math.max(1, (int) Math.round(0.008 * SAMPLE_RATE));
        int chokeStopSample = chokeEndSec > 0.0
            ? Math.max(beginSample + 1, Math.min(totalSamples, (int) Math.round(chokeEndSec * SAMPLE_RATE) + chokeFadeSamples))
            : Integer.MAX_VALUE;
        if (chokeStopSample < renderEndSample) {
            renderEndSample = chokeStopSample;
        }

        // Velocity scaling (MIDI concave-like curve: vel=127 -> 1.0, vel=40 -> 0.35)
        double velNorm = Math.max(0.05, note.velocity / 127.0);
        double velAmp = Math.pow(velNorm, 1.35) * trackGain * z.gain() * baseTrim;

        // Stereo pan combining track seating + SF2 zone pan (L/R stereo pairs in FluidR3 have -500/+500!)
        double combinedPan = Math.max(-1.0, Math.min(1.0, trackPan * 0.45 + z.panNorm() * 0.85));
        double angle = (combinedPan + 1.0) * 0.25 * Math.PI;
        double gainL = Math.cos(angle);
        double gainR = Math.sin(angle);
        double revSend = Math.max(trackReverbBase, z.reverbSend() * 0.75 + trackReverbBase * 0.5);

        // Pitch ratio calculation
        double semitones = (note.pitch - z.rootKey()) * (z.scaleTuning() / 100.0)
            + z.coarseTune()
            + z.fineTuneCents() / 100.0;
        double baseStep = (z.sampleRate() / (double) SAMPLE_RATE) * Math.pow(2.0, semitones / 12.0);

        // Velocity-aware gentle 1-pole lowpass warmth
        double dynCutoff = Math.min(17500.0, z.filterCutoffHz() * (0.45 + 0.65 * velNorm));
        double lpAlpha = 1.0 - Math.exp(-2.0 * Math.PI * dynCutoff / SAMPLE_RATE);
        double lpState = 0.0;

        boolean hasValidLoop = z.loopEndSample() > z.loopStartSample() + 2
            && (z.sampleModes() == 1 || z.sampleModes() == 3);
        int loopLen = z.loopEndSample() - z.loopStartSample();

        double samplePos = z.startSample();
        double envReleaseStartVal = -1.0;

        // Track CC11 & CC1 smoothly across blocks
        int ccRefreshStep = 64;
        double curCc11Factor = evalCcValue(cc11, noteStartSec, 100.0) / 100.0;
        double targetCc11Factor = curCc11Factor;
        double vibratoDepthSemis = (evalCcValue(cc1, noteStartSec, 0.0) / 127.0) * 0.16;

        for (int s = beginSample; s < renderEndSample; s++) {
            int offsetFromBegin = s - beginSample;
            if ((offsetFromBegin & (ccRefreshStep - 1)) == 0) {
                double tSec = s / (double) SAMPLE_RATE;
                targetCc11Factor = 0.28 + 0.85 * (evalCcValue(cc11, tSec, 100.0) / 127.0);
                vibratoDepthSemis = (evalCcValue(cc1, tSec, 0.0) / 127.0) * 0.15;
            }
            curCc11Factor += (targetCc11Factor - curCc11Factor) * 0.015;

            // Volume DAHDSR envelope
            double env;
            if (s < releaseStartSample) {
                if (offsetFromBegin < attackSamples) {
                    env = offsetFromBegin / attackSamples;
                } else if (offsetFromBegin < attackSamples + holdSamples) {
                    env = 1.0;
                } else {
                    double decElapsed = offsetFromBegin - (attackSamples + holdSamples);
                    env = sustainLvl + (1.0 - sustainLvl) * Math.exp(-3.5 * decElapsed / decaySamples);
                }
            } else {
                if (envReleaseStartVal < 0.0) {
                    if (offsetFromBegin < attackSamples) {
                        envReleaseStartVal = offsetFromBegin / attackSamples;
                    } else if (offsetFromBegin < attackSamples + holdSamples) {
                        envReleaseStartVal = 1.0;
                    } else {
                        double decElapsed = offsetFromBegin - (attackSamples + holdSamples);
                        envReleaseStartVal = sustainLvl + (1.0 - sustainLvl) * Math.exp(-3.5 * decElapsed / decaySamples);
                    }
                }
                double relElapsed = s - releaseStartSample;
                env = envReleaseStartVal * Math.exp(-4.6 * relElapsed / releaseSamples);
                if (env < 0.00025) break;
            }
            if (chokeStopSample < Integer.MAX_VALUE && s >= chokeStopSample - chokeFadeSamples) {
                env *= Math.max(0.0, (chokeStopSample - s) / (double) chokeFadeSamples);
            }

            // Sample playback & looping
            boolean inReleaseNoLoop = (z.sampleModes() == 3 && s >= releaseStartSample);
            if (hasValidLoop && !inReleaseNoLoop) {
                while (samplePos >= z.loopEndSample()) {
                    samplePos -= loopLen;
                }
            } else if (samplePos >= z.endSample() - 1) {
                break;
            }

            int idx0 = (int) samplePos;
            int idx1 = idx0 + 1;
            if (idx1 >= z.endSample()) {
                idx1 = hasValidLoop && !inReleaseNoLoop ? z.loopStartSample() : z.endSample() - 1;
            }
            double frac = samplePos - idx0;
            double s0 = pool[idx0] / 32768.0;
            double s1 = pool[idx1] / 32768.0;
            double rawSample = s0 + (s1 - s0) * frac;

            // Apply gentle 1-pole tonal lowpass
            lpState += lpAlpha * (rawSample - lpState);

            double out = lpState * env * velAmp * curCc11Factor;
            float l = (float) (out * gainL);
            float r = (float) (out * gainR);

            dryLeft[s] += l;
            dryRight[s] += r;
            sendMono[s] += (float) ((l + r) * 0.5 * revSend);

            // Advance phase with optional CC1 vibrato LFO (~5.2 Hz)
            double vibMod = 1.0;
            if (vibratoDepthSemis > 0.001 && offsetFromBegin > SAMPLE_RATE / 8) {
                double vibSin = Math.sin(2.0 * Math.PI * 5.2 * (offsetFromBegin / (double) SAMPLE_RATE));
                vibMod = Math.pow(2.0, (vibratoDepthSemis * vibSin) / 12.0);
            }
            samplePos += baseStep * vibMod;
        }
    }

    private void renderAdditiveFallbackNote(
            TrackNoteInfo note,
            double noteStartSec,
            double releaseTriggerSec,
            double trackGain,
            double trackPan,
            double trackReverbBase,
            List<CcPoint> cc11,
            List<CcPoint> cc1,
            float[] dryLeft,
            float[] dryRight,
            float[] sendMono,
            int totalSamples) {

        int beginSample = Math.max(0, (int) Math.round(noteStartSec * SAMPLE_RATE));
        if (beginSample >= totalSamples) return;

        double attackSec = switch (note.track) {
            case "pad" -> 0.35;
            case "strings" -> 0.14;
            case "cello" -> 0.12;
            case "bass" -> 0.04;
            default -> 0.008;
        };
        double releaseSec = switch (note.track) {
            case "pad" -> 1.1;
            case "strings" -> 0.7;
            case "cello" -> 0.55;
            default -> 0.45;
        };

        int releaseStart = Math.max(beginSample + 1, (int) Math.round(releaseTriggerSec * SAMPLE_RATE));
        int renderEnd = Math.min(totalSamples, releaseStart + (int) (releaseSec * SAMPLE_RATE));

        double freq = 440.0 * Math.pow(2.0, (note.pitch - 69) / 12.0);
        double amp = Math.pow(Math.max(0.05, note.velocity / 127.0), 1.3) * trackGain * 0.18;
        double angle = (trackPan + 1.0) * 0.25 * Math.PI;
        double gainL = Math.cos(angle);
        double gainR = Math.sin(angle);

        double phase = 0.0;
        for (int s = beginSample; s < renderEnd; s++) {
            double t = (s - beginSample) / (double) SAMPLE_RATE;
            double env = (s < releaseStart)
                ? Math.min(1.0, t / attackSec) * (note.track.equals("piano") ? Math.exp(-0.8 * t) : 1.0)
                : Math.exp(-4.5 * ((s - releaseStart) / (double) SAMPLE_RATE) / releaseSec);
            double cc11Factor = 0.28 + 0.85 * (evalCcValue(cc11, s / (double) SAMPLE_RATE, 100.0) / 127.0);
            double wave = 0.65 * Math.sin(phase) + 0.24 * Math.sin(2.0 * phase) + 0.11 * Math.sin(3.0 * phase);
            double out = wave * env * amp * cc11Factor;
            float l = (float) (out * gainL);
            float r = (float) (out * gainR);

            dryLeft[s] += l;
            dryRight[s] += r;
            sendMono[s] += (float) ((l + r) * 0.5 * trackReverbBase);

            double vib = evalCcValue(cc1, s / (double) SAMPLE_RATE, 0.0) > 10
                ? Math.pow(2.0, (0.12 * Math.sin(2.0 * Math.PI * 5.2 * t)) / 12.0)
                : 1.0;
            phase += 2.0 * Math.PI * freq * vib / SAMPLE_RATE;
        }
    }

    private static int resolveProgram(TrackNoteInfo note, String normTrack, InstrumentSpec spec, boolean perc) {
        if (perc) {
            return note.program > 0
                ? Math.min(127, note.program)
                : OrchestralInstrumentCatalog.ORCHESTRA_KIT_PROGRAM;
        }
        if (note.program > 0 || "piano".equals(normTrack) || note.bank > 0) {
            return Math.max(0, Math.min(127, note.program));
        }
        return spec.program();
    }

    private static double findExclusiveChokeTime(
            Map<Long, List<Double>> exclTimes, int channel, int exclusiveClass, double noteStartSec) {
        if (exclusiveClass <= 0) {
            return -1.0;
        }
        long gKey = (((long) channel) << 16) | (exclusiveClass & 0xFFFFL);
        List<Double> times = exclTimes.get(gKey);
        if (times == null || times.size() <= 1) {
            return -1.0;
        }
        for (double t : times) {
            if (t > noteStartSec + 0.002) {
                return t;
            }
        }
        return -1.0;
    }

    private static double trackBaseTrim(String track) {
        return OrchestralInstrumentCatalog.lookupByTrack(track).baseTrim();
    }

    private static double defaultTrackPan(String track) {
        return OrchestralInstrumentCatalog.lookupByTrack(track).defaultPan();
    }

    private static double defaultTrackReverbSend(String track) {
        return OrchestralInstrumentCatalog.lookupByTrack(track).defaultReverbSend();
    }

    private static double resolveSustainHoldEnd(List<CcPoint> cc64, double noteOffSec, double maxSec) {
        if (cc64 == null || cc64.isEmpty()) {
            return noteOffSec;
        }
        // Check pedal state active right at noteOffSec
        int valAtOff = 0;
        for (CcPoint pt : cc64) {
            if (pt.timeSec <= noteOffSec + 0.005) {
                valAtOff = pt.value;
            } else {
                break;
            }
        }
        if (valAtOff < 64) {
            return noteOffSec;
        }
        // Hold until first CC64 release (< 64) after noteOffSec (capped reasonably at +3.5s)
        double cap = Math.min(maxSec, noteOffSec + 3.5);
        for (CcPoint pt : cc64) {
            if (pt.timeSec > noteOffSec + 0.005 && pt.value < 64) {
                return Math.min(cap, pt.timeSec);
            }
        }
        return cap;
    }

    private static double evalCcValue(List<CcPoint> points, double timeSec, double defaultValue) {
        if (points == null || points.isEmpty()) {
            return defaultValue;
        }
        CcPoint prev = points.get(0);
        if (timeSec <= prev.timeSec) {
            return prev.value;
        }
        for (int i = 1; i < points.size(); i++) {
            CcPoint cur = points.get(i);
            if (timeSec <= cur.timeSec) {
                double span = Math.max(0.001, cur.timeSec - prev.timeSec);
                double frac = (timeSec - prev.timeSec) / span;
                return prev.value + (cur.value - prev.value) * frac;
            }
            prev = cur;
        }
        return prev.value;
    }

    private static void sortCcMap(Map<Integer, List<CcPoint>> map) {
        for (List<CcPoint> list : map.values()) {
            list.sort(Comparator.comparingDouble(CcPoint::timeSec));
        }
    }

    private static Map<String, TrackMixSetting> normalizeMixer(
            Map<String, TrackMixSetting> raw, List<TrackNoteInfo> notes) {
        Map<String, TrackMixSetting> out = new LinkedHashMap<>();
        Set<String> trackKeys = new LinkedHashSet<>(List.of("piano", "strings", "cello", "pad", "bass"));
        if (notes != null) {
            for (TrackNoteInfo n : notes) {
                if (n.track != null && !n.track.isBlank()) {
                    trackKeys.add(OrchestralInstrumentCatalog.normalizeTrackKey(n.track));
                }
            }
        }
        Map<String, TrackMixSetting> normRaw = new LinkedHashMap<>();
        if (raw != null) {
            for (Map.Entry<String, TrackMixSetting> e : raw.entrySet()) {
                if (e.getKey() != null && !e.getKey().isBlank() && e.getValue() != null) {
                    String k = OrchestralInstrumentCatalog.normalizeTrackKey(e.getKey());
                    trackKeys.add(k);
                    normRaw.put(k, e.getValue());
                }
            }
        }
        for (String t : trackKeys) {
            TrackMixSetting val = normRaw.containsKey(t)
                ? normRaw.get(t).sanitized()
                : TrackMixSetting.defaults(t);
            out.put(t, val);
        }
        return out;
    }

    private static byte[] floatBuffersToPcm16(float[] left, float[] right, int totalSamples) {
        byte[] pcm = new byte[totalSamples * 4];
        writePcmFrames(left, right, totalSamples, pcm, 0);
        return pcm;
    }

    /**
     * Writes canonical 44-byte RIFF/WAVE header + interleaved 16-bit PCM in a single allocation,
     * avoiding intermediate ByteArrayOutputStream copies for low peak RAM usage.
     */
    private static byte[] writeDirectWav(float[] left, float[] right, int totalSamples) {
        int dataBytes = totalSamples * 4;
        byte[] wav = new byte[44 + dataBytes];
        ByteBuffer hdr = ByteBuffer.wrap(wav, 0, 44).order(ByteOrder.LITTLE_ENDIAN);
        // RIFF header
        hdr.put((byte) 'R').put((byte) 'I').put((byte) 'F').put((byte) 'F');
        hdr.putInt(36 + dataBytes);
        hdr.put((byte) 'W').put((byte) 'A').put((byte) 'V').put((byte) 'E');
        // fmt subchunk
        hdr.put((byte) 'f').put((byte) 'm').put((byte) 't').put((byte) ' ');
        hdr.putInt(16);
        hdr.putShort((short) 1); // PCM
        hdr.putShort((short) CHANNELS);
        hdr.putInt(SAMPLE_RATE);
        hdr.putInt(SAMPLE_RATE * CHANNELS * 2);
        hdr.putShort((short) (CHANNELS * 2));
        hdr.putShort((short) 16);
        // data subchunk
        hdr.put((byte) 'd').put((byte) 'a').put((byte) 't').put((byte) 'a');
        hdr.putInt(dataBytes);

        writePcmFrames(left, right, totalSamples, wav, 44);
        return wav;
    }

    private static void writePcmFrames(float[] left, float[] right, int totalSamples, byte[] out, int baseOffset) {
        for (int i = 0; i < totalSamples; i++) {
            double lClamp = Math.max(-1.0, Math.min(1.0, left[i]));
            double rClamp = Math.max(-1.0, Math.min(1.0, right[i]));
            int l = (int) Math.round(lClamp * 32767.0);
            int r = (int) Math.round(rClamp * 32767.0);
            int idx = baseOffset + i * 4;
            out[idx] = (byte) (l & 0xFF);
            out[idx + 1] = (byte) ((l >> 8) & 0xFF);
            out[idx + 2] = (byte) (r & 0xFF);
            out[idx + 3] = (byte) ((r >> 8) & 0xFF);
        }
    }

    private static void report(RenderProgressListener listener, String stage, int percent) {
        if (listener != null) {
            listener.onProgress(stage, Math.max(0, Math.min(100, percent)));
        }
    }

    private record CcPoint(double timeSec, int value) {}
}
