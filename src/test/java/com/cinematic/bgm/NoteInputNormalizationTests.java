package com.cinematic.bgm;

import com.cinematic.bgm.engine.CinematicEngineCore;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class NoteInputNormalizationTests {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    private String registerAndLogin(String tag) throws Exception {
        String uid = UUID.randomUUID().toString().substring(0, 8);
        String username = "norm_" + tag + "_" + uid;
        String payload = String.format("""
            {"username":"%s","email":"%s@example.com","password":"Password123!"}
            """, username, username);
        MvcResult res = mockMvc.perform(post("/api/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(payload))
            .andExpect(status().isCreated())
            .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString()).get("token").asText();
    }

    @Test
    void unicodeAndAsciiFlatsSharpsAndNaturalBNormalizeAccurately() {
        assertEquals(0, CinematicEngineCore.noteToPc("C"));
        assertEquals(0, CinematicEngineCore.noteToPc("B#"));
        assertEquals(1, CinematicEngineCore.noteToPc("C#"));
        assertEquals(1, CinematicEngineCore.noteToPc("C\u266F"));
        assertEquals(1, CinematicEngineCore.noteToPc("Db"));
        assertEquals(1, CinematicEngineCore.noteToPc("db"));
        assertEquals(1, CinematicEngineCore.noteToPc("D\u266D"));
        assertEquals(1, CinematicEngineCore.noteToPc("D\u266D4"));
        assertEquals(3, CinematicEngineCore.noteToPc("Eb"));
        assertEquals(3, CinematicEngineCore.noteToPc("E\u266D"));
        assertEquals(4, CinematicEngineCore.noteToPc("Fb"));
        assertEquals(4, CinematicEngineCore.noteToPc("F\u266D"));
        assertEquals(5, CinematicEngineCore.noteToPc("E#"));
        assertEquals(6, CinematicEngineCore.noteToPc("F#"));
        assertEquals(6, CinematicEngineCore.noteToPc("Gb"));
        assertEquals(6, CinematicEngineCore.noteToPc("G\u266D"));
        assertEquals(8, CinematicEngineCore.noteToPc("Ab"));
        assertEquals(8, CinematicEngineCore.noteToPc("A\u266D"));
        assertEquals(10, CinematicEngineCore.noteToPc("Bb"));
        assertEquals(10, CinematicEngineCore.noteToPc("bb"));
        assertEquals(10, CinematicEngineCore.noteToPc("BB"));
        assertEquals(10, CinematicEngineCore.noteToPc("B\u266D"));
        assertEquals(11, CinematicEngineCore.noteToPc("b"));
        assertEquals(11, CinematicEngineCore.noteToPc("B"));
        assertEquals(11, CinematicEngineCore.noteToPc("Cb"));
        assertEquals(11, CinematicEngineCore.noteToPc("C\u266D"));

        // Enharmonic equivalences
        assertEquals(CinematicEngineCore.noteToPc("Cb"), CinematicEngineCore.noteToPc("B"));
        assertEquals(CinematicEngineCore.noteToPc("D\u266D"), CinematicEngineCore.noteToPc("C#"));
        assertEquals(CinematicEngineCore.noteToPc("E\u266D"), CinematicEngineCore.noteToPc("D#"));
        assertEquals(CinematicEngineCore.noteToPc("F\u266D"), CinematicEngineCore.noteToPc("E"));
        assertEquals(CinematicEngineCore.noteToPc("G\u266D"), CinematicEngineCore.noteToPc("F#"));
        assertEquals(CinematicEngineCore.noteToPc("A\u266D"), CinematicEngineCore.noteToPc("G#"));
        assertEquals(CinematicEngineCore.noteToPc("B\u266D"), CinematicEngineCore.noteToPc("A#"));

        assertEquals("Db", CinematicEngineCore.normalizeNoteDisplay("D\u266D"));
        assertEquals("B", CinematicEngineCore.normalizeNoteDisplay("b"));
        assertEquals("Bb", CinematicEngineCore.normalizeNoteDisplay("bb"));
        assertEquals("Cb4", CinematicEngineCore.normalizeNoteDisplay("c\u266D4"));
        assertEquals("F#", CinematicEngineCore.normalizeNoteDisplay("f\u266F"));

        for (String invalid : List.of("", "  ", "H", "C##", "Dbb", "Cb#", "X#", "12", "DBB")) {
            assertThrows(IllegalArgumentException.class, () -> CinematicEngineCore.noteToPc(invalid),
                "Should reject invalid note token: " + invalid);
        }
    }

    @Test
    void generateApiAcceptsRequiredFlatAndSharpKeysAndRejectsInvalidTokens() throws Exception {
        String token = registerAndLogin("keys");

        List<String> validPools = List.of(
            "C\u266D D\u266D E\u266D F\u266D G\u266D A\u266D B\u266D C\u266D D\u266D E\u266D F\u266D G\u266D", // Cb Major
            "D\u266D E\u266D F G\u266D A\u266D B\u266D C D\u266D E\u266D F G\u266D A\u266D",                   // Db Major
            "Eb F G Ab Bb C D Eb F G Ab Bb",                                                                      // Eb Major
            "Gb Ab Bb Cb Db Eb F Gb Ab Bb Cb Db",                                                                  // Gb Major
            "A\u266D B\u266D C D\u266D E\u266D F G A\u266D B\u266D C D\u266D E\u266D",                           // Ab Major
            "Bb C D Eb F G A Bb C D Eb F",                                                                        // Bb Major
            "F G A\u266D B\u266D C D\u266D E\u266D F G A\u266D B\u266D C",                                       // F Minor
            "F# G# A# B C# D# F F# G# A# B C#",                                                                   // F# Major
            "C# D E F# G# A B C# D E F# G#",                                                                      // C# Phrygian
            "c d eb f g ab b c d eb f bb"                                                                         // lowercase b vs bb
        );

        for (String pool : validPools) {
            String body = objectMapper.writeValueAsString(new java.util.LinkedHashMap<String, Object>() {{
                put("title", "Key Test");
                put("notes", pool);
                put("bpm", 84);
                put("mood", "EMOTIONAL");
                put("bars", 8);
                put("count", 1);
                put("motifEnabled", true);
                put("motifLength", 4);
                put("motifVariation", 1);
                put("addStrings", true);
                put("addCello", true);
                put("addPads", true);
                put("addBass", true);
            }});

            MvcResult res = mockMvc.perform(post("/api/compositions/generate")
                    .header("Authorization", "Bearer " + token)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(body))
                .andExpect(status().isCreated())
                .andReturn();

            JsonNode json = objectMapper.readTree(res.getResponse().getContentAsString());
            assertEquals(1, json.get("created").asInt());
            assertTrue(json.get("compositions").get(0).get("totalNotes").asInt() > 20,
                "Generated composition should contain notes for pool: " + pool);
        }

        for (String invalidPool : List.of(
            "C D E H G A B C D E F G",
            "C## D E F G A B C D E F G",
            "C Dbb E F G A B C D E F G"
        )) {
            String badBody = objectMapper.writeValueAsString(new java.util.LinkedHashMap<String, Object>() {{
                put("title", "Bad Pool");
                put("notes", invalidPool);
                put("bpm", 84);
                put("mood", "DARK");
                put("bars", 8);
                put("count", 1);
            }});

            mockMvc.perform(post("/api/compositions/generate")
                    .header("Authorization", "Bearer " + token)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(badBody))
                .andExpect(status().isBadRequest());
        }
    }

    @Test
    void brandingAndLogoAssetsArePubliclyAccessible() throws Exception {
        mockMvc.perform(get("/index.html"))
            .andExpect(status().isOk())
            .andExpect(content().string(org.hamcrest.Matchers.containsString("Darkwood Orchestral Engine")))
            .andExpect(content().string(org.hamcrest.Matchers.containsString("/images/darkwood-logo.jpg")));

        mockMvc.perform(get("/images/darkwood-logo.jpg"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith(MediaType.IMAGE_JPEG));
    }
}
