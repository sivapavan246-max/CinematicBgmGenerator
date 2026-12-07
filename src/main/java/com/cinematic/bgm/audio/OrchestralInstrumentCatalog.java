package com.cinematic.bgm.audio;

import java.util.*;

/**
 * Single source of truth for Darkwood Orchestral Engine's curated FluidR3 GM instrument palette.
 * Maps track identifiers, GM banks/programs, default MIDI channels, stereo seating,
 * base gain trims, reverb sends, and mixer defaults while preserving full compatibility with
 * legacy 5-track ("piano", "strings", "cello", "pad", "bass") arrangements.
 */
public final class OrchestralInstrumentCatalog {

    public static final int PERCUSSION_CHANNEL = 9; // Zero-based MIDI Channel 10
    public static final int PERCUSSION_BANK = 128;
    public static final int ORCHESTRA_KIT_PROGRAM = 48;

    public record InstrumentSpec(
            String trackId,
            String displayName,
            String family,
            int bank,
            int program,
            int defaultChannel,
            boolean percussion,
            double baseTrim,
            double defaultPan,
            double defaultReverbSend,
            double defaultVolumeDb
    ) {
        public String presetSummary() {
            return String.format("%03d:%03d %s", bank, program, displayName);
        }
    }

    private static final List<InstrumentSpec> CANONICAL_SPECS = List.of(
        // Core 5 tracks (calibrated identically to preserve legacy mix balance)
        new InstrumentSpec("piano", "Yamaha Grand Piano", "keyboard", 0, 0, 0, false, 0.56, -0.04, 0.30, -2.0),
        new InstrumentSpec("strings", "Strings", "strings", 0, 48, 1, false, 0.44, -0.18, 0.48, -7.0),
        new InstrumentSpec("cello", "Cello", "strings", 0, 42, 2, false, 0.48, 0.24, 0.40, -5.5),
        new InstrumentSpec("pad", "Warm Pad", "pad", 0, 89, 3, false, 0.40, 0.00, 0.55, -11.0),
        new InstrumentSpec("bass", "Contrabass", "strings", 0, 43, 4, false, 0.55, 0.00, 0.15, -4.5),

        // Expanded Hollywood String Section
        new InstrumentSpec("violin", "Violin", "strings", 0, 40, 5, false, 0.46, -0.38, 0.44, -5.0),
        new InstrumentSpec("viola", "Viola", "strings", 0, 41, 6, false, 0.46, -0.12, 0.42, -5.5),
        new InstrumentSpec("tremolo_strings", "Tremolo", "strings", 0, 44, 7, false, 0.42, -0.22, 0.50, -6.5),
        new InstrumentSpec("pizzicato_strings", "Pizzicato Section", "strings", 0, 45, 8, false, 0.50, 0.15, 0.34, -5.0),
        new InstrumentSpec("slow_strings", "Slow Strings", "strings", 0, 49, 10, false, 0.42, 0.18, 0.54, -7.0),

        // Hollywood Brass Section
        new InstrumentSpec("trumpet", "Trumpet", "brass", 0, 56, 11, false, 0.48, 0.20, 0.42, -5.5),
        new InstrumentSpec("trombone", "Trombone", "brass", 0, 57, 12, false, 0.48, 0.32, 0.42, -5.5),
        new InstrumentSpec("tuba", "Tuba", "brass", 0, 58, 13, false, 0.52, 0.28, 0.25, -4.5),
        new InstrumentSpec("muted_trumpet", "Muted Trumpet", "brass", 0, 59, 14, false, 0.46, 0.14, 0.40, -6.0),
        new InstrumentSpec("horn", "French Horns", "brass", 0, 60, 15, false, 0.48, -0.28, 0.48, -4.5),
        new InstrumentSpec("brass_section", "Brass Section", "brass", 0, 61, 11, false, 0.46, 0.16, 0.46, -5.5),

        // Orchestral Percussion
        new InstrumentSpec("timpani", "Timpani", "percussion", 0, 47, 8, false, 0.58, -0.12, 0.45, -4.0),
        new InstrumentSpec("percussion", "Orchestra Kit", "percussion", 128, 48, 9, true, 0.60, 0.00, 0.42, -3.5)
    );

    private static final InstrumentSpec DEFAULT_FALLBACK =
        new InstrumentSpec("orchestra", "Orchestral Track", "other", 0, 48, 1, false, 0.45, 0.0, 0.35, -4.0);

    private static final Map<String, InstrumentSpec> BY_TRACK_KEY = buildTrackMap();
    private static final Map<Long, InstrumentSpec> BY_PRESET = buildPresetMap();

    private OrchestralInstrumentCatalog() {}

    private static Map<String, InstrumentSpec> buildTrackMap() {
        Map<String, InstrumentSpec> m = new LinkedHashMap<>();
        for (InstrumentSpec spec : CANONICAL_SPECS) {
            m.put(spec.trackId(), spec);
        }
        // Common orchestral aliases
        m.put("violins", m.get("violin"));
        m.put("violin1", m.get("violin"));
        m.put("violin2", m.get("violin"));
        m.put("violas", m.get("viola"));
        m.put("cellos", m.get("cello"));
        m.put("contrabass", m.get("bass"));
        m.put("double_bass", m.get("bass"));
        m.put("supporting_bass", m.get("bass"));
        m.put("tremolo", m.get("tremolo_strings"));
        m.put("pizzicato", m.get("pizzicato_strings"));
        m.put("string_ensemble", m.get("strings"));
        m.put("string_ensemble_1", m.get("strings"));
        m.put("string_ensemble_2", m.get("slow_strings"));
        m.put("french_horn", m.get("horn"));
        m.put("french_horns", m.get("horn"));
        m.put("horns", m.get("horn"));
        m.put("brass", m.get("brass_section"));
        m.put("orchestra_kit", m.get("percussion"));
        m.put("drums", m.get("percussion"));
        m.put("perc", m.get("percussion"));
        m.put("grand_piano", m.get("piano"));
        m.put("warm_pad", m.get("pad"));
        return Collections.unmodifiableMap(m);
    }

    private static Map<Long, InstrumentSpec> buildPresetMap() {
        Map<Long, InstrumentSpec> m = new LinkedHashMap<>();
        for (InstrumentSpec spec : CANONICAL_SPECS) {
            m.put(presetKey(spec.bank(), spec.program()), spec);
        }
        return Collections.unmodifiableMap(m);
    }

    public static InstrumentSpec lookupByTrack(String track) {
        String key = normalizeTrackKey(track);
        return BY_TRACK_KEY.getOrDefault(key, DEFAULT_FALLBACK);
    }

    public static Optional<InstrumentSpec> lookupByPreset(int bank, int program) {
        return Optional.ofNullable(BY_PRESET.get(presetKey(bank, program)));
    }

    public static String normalizeTrackKey(String track) {
        if (track == null || track.isBlank()) {
            return "";
        }
        return track.trim()
                .toLowerCase(Locale.ROOT)
                .replace('-', '_')
                .replace(' ', '_');
    }

    public static List<InstrumentSpec> allCuratedPresets() {
        return CANONICAL_SPECS;
    }

    public static List<String> curatedPresetSummaries() {
        return CANONICAL_SPECS.stream()
                .sorted(Comparator.comparingInt(InstrumentSpec::bank).thenComparingInt(InstrumentSpec::program))
                .map(InstrumentSpec::presetSummary)
                .toList();
    }

    public static boolean isPercussion(int channel, int bank, String track) {
        if (channel == PERCUSSION_CHANNEL || bank == PERCUSSION_BANK) {
            return true;
        }
        InstrumentSpec spec = BY_TRACK_KEY.get(normalizeTrackKey(track));
        return spec != null && spec.percussion();
    }

    private static long presetKey(int bank, int program) {
        return (((long) bank) << 16) | (program & 0xFFFFL);
    }
}
