package com.cinematic.bgm.audio;

import com.cinematic.bgm.engine.CinematicEngineCore.ArrangementData;

import java.util.List;
import java.util.Map;

/**
 * Domain models and DTOs for Phase 4 offline audio rendering and mastering.
 */
public final class AudioModels {

    private AudioModels() {}

    public enum AudioFormatType {
        WAV("wav", "audio/wav"),
        MP3("mp3", "audio/mpeg");

        private final String extension;
        private final String mimeType;

        AudioFormatType(String extension, String mimeType) {
            this.extension = extension;
            this.mimeType = mimeType;
        }

        public String extension() {
            return extension;
        }

        public String mimeType() {
            return mimeType;
        }

        public static AudioFormatType fromString(String raw) {
            if (raw == null || raw.isBlank()) {
                return WAV;
            }
            String norm = raw.trim().toUpperCase();
            return switch (norm) {
                case "WAV", "WAVE" -> WAV;
                case "MP3", "MPEG" -> MP3;
                default -> throw new IllegalArgumentException("Unsupported audio format: " + raw + ". Supported formats: WAV, MP3.");
            };
        }
    }

    public record TrackMixSetting(boolean muted, boolean solo, double volumeDb) {
        public static TrackMixSetting defaults(String track) {
            double defaultDb = switch (track == null ? "" : track) {
                case "piano" -> -2.0;
                case "strings" -> -7.0;
                case "cello" -> -5.5;
                case "pad" -> -11.0;
                case "bass" -> -4.5;
                default -> -4.0;
            };
            return new TrackMixSetting(false, false, defaultDb);
        }

        public TrackMixSetting sanitized() {
            double clamped = Double.isFinite(volumeDb) ? Math.max(-48.0, Math.min(12.0, volumeDb)) : -4.0;
            return new TrackMixSetting(muted, solo, clamped);
        }
    }

    public record AudioEffectsSettings(
            double reverbWet,
            double roomSize,
            double stereoWidth,
            double masterGainDb,
            int mp3BitrateKbps) {

        public static AudioEffectsSettings defaults() {
            return new AudioEffectsSettings(0.32, 0.76, 1.08, 0.0, 192);
        }

        public AudioEffectsSettings sanitized() {
            double wet = Double.isFinite(reverbWet) ? Math.max(0.0, Math.min(0.85, reverbWet)) : 0.32;
            double room = Double.isFinite(roomSize) ? Math.max(0.2, Math.min(0.96, roomSize)) : 0.76;
            double width = Double.isFinite(stereoWidth) ? Math.max(0.0, Math.min(1.5, stereoWidth)) : 1.08;
            double gain = Double.isFinite(masterGainDb) ? Math.max(-18.0, Math.min(9.0, masterGainDb)) : 0.0;
            int bitrate = (mp3BitrateKbps >= 96 && mp3BitrateKbps <= 320) ? mp3BitrateKbps : 192;
            return new AudioEffectsSettings(wet, room, width, gain, bitrate);
        }
    }

    public record AudioRenderRequest(
            Long compositionId,
            String stem,
            ArrangementData arrangement,
            int bpm,
            Map<String, TrackMixSetting> mixer,
            AudioEffectsSettings effects,
            AudioFormatType format) {}

    public record AudioRenderResult(
            AudioFormatType format,
            String filename,
            String contentType,
            byte[] bytes,
            double durationSeconds,
            int sampleRate,
            int channels,
            long renderTimeMs,
            boolean usedSoundFont,
            String rendererName,
            double peakAmplitude) {}

    public record AudioRendererInfo(
            boolean enabled,
            String rendererId,
            String rendererName,
            String soundFontName,
            String soundFontLicense,
            boolean soundFontLoaded,
            List<String> loadedInstruments,
            List<String> supportedFormats,
            String mp3EncoderLicense,
            String notes) {}

    public record AudioExportRequestDto(
            String format,
            Map<String, TrackMixSetting> mixer,
            AudioEffectsSettings effects) {}

    public record AudioJobStatusDto(
            String jobId,
            Long compositionId,
            String format,
            String status,
            String stage,
            int percent,
            String error,
            String filename,
            Long fileSizeBytes,
            Long renderTimeMs,
            Double durationSeconds,
            Boolean usedSoundFont) {}

    public record AudioResourceLimitsDto(
            int workers,
            int queueCapacity,
            int activeRenders,
            int queuedRenders,
            int retainedJobs,
            long retainedBytes,
            long maxRetainedBytes,
            int maxRetainedJobs,
            long jobTtlSeconds,
            int maxRenderBars,
            double maxRenderDurationSeconds,
            int maxRenderSamples) {}

    @FunctionalInterface
    public interface RenderProgressListener {
        void onProgress(String stage, int percent);
    }
}
