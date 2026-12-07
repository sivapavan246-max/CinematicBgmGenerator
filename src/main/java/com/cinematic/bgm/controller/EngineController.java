package com.cinematic.bgm.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/engine")
public class EngineController {

    @GetMapping("/metadata")
    public ResponseEntity<Map<String, Object>> metadata() {
        return ResponseEntity.ok(Map.of(
            "moods", List.of("EMOTIONAL", "ROMANTIC", "SAD", "DARK", "THRILLER", "HORROR", "HOPEFUL", "EPIC"),
            "tracks", List.of(
                Map.of("id", "piano", "name", "Piano (Lead)", "program", 0, "optional", false),
                Map.of("id", "strings", "name", "Strings", "program", 48, "optional", true),
                Map.of("id", "cello", "name", "Cello", "program", 42, "optional", true),
                Map.of("id", "pad", "name", "Pad", "program", 89, "optional", true),
                Map.of("id", "bass", "name", "Bass", "program", 43, "optional", true)
            ),
            "defaults", Map.ofEntries(
                Map.entry("notes", "C D E G A B C D E G A B"),
                Map.entry("bpm", 82),
                Map.entry("mood", "EMOTIONAL"),
                Map.entry("count", 100),
                Map.entry("bars", 8),
                Map.entry("motifEnabled", true),
                Map.entry("motifLength", 4),
                Map.entry("motifVariation", 2),
                Map.entry("addStrings", true),
                Map.entry("addCello", true),
                Map.entry("addPads", true),
                Map.entry("addBass", true)
            ),
            "limits", Map.of(
                "bpmMin", 30,
                "bpmMax", 240,
                "barsMin", 4,
                "barsMax", 32,
                "countMin", 1,
                "countMax", 100,
                "motifLengthMin", 1,
                "motifLengthMax", 8,
                "exactNotesCount", 12,
                "minDistinctPitchClasses", 4
            ),
            "exports", Map.of(
                "midi", true,
                "musicXml", true,
                "musicXmlScope", "Lead Melody sheet (P1) as implemented in CinematicBGMEngine.java; MIDI contains all enabled tracks."
            )
        ));
    }
}
