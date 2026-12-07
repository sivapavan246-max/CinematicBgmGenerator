package com.cinematic.bgm.director;

import com.cinematic.bgm.director.DirectorModels.*;
import com.cinematic.bgm.engine.CinematicEngineCore;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Optional local-LLM Creative Director adapter (for Phase 2+ experimentation with Ollama).
 * Inactive unless app.ai.director-provider=ollama is explicitly configured.
 * Always validates outputs against CinematicEngineCore bounds and falls back
 * transparently to the offline RuleBasedCreativeDirector if unreachable or invalid.
 */
@Service
@ConditionalOnProperty(name = "app.ai.director-provider", havingValue = "ollama")
public class OllamaCreativeDirectorAdapter implements CreativeDirectorPort {

    private final RuleBasedCreativeDirector fallbackDirector;
    private final ObjectMapper objectMapper;
    private final RestClient restClient;
    private final String modelName;

    public OllamaCreativeDirectorAdapter(
            ObjectMapper objectMapper,
            @Value("${app.ai.ollama.base-url:http://localhost:11434}") String baseUrl,
            @Value("${app.ai.ollama.model:qwen2.5:7b-instruct}") String modelName) {
        this.fallbackDirector = new RuleBasedCreativeDirector();
        this.objectMapper = objectMapper;
        this.modelName = modelName;

        SimpleClientHttpRequestFactory rf = new SimpleClientHttpRequestFactory();
        rf.setConnectTimeout(Duration.ofSeconds(3));
        rf.setReadTimeout(Duration.ofSeconds(20));
        this.restClient = RestClient.builder()
            .baseUrl(baseUrl)
            .requestFactory(rf)
            .build();
    }

    @Override
    public DirectorProviderInfo providerInfo() {
        return new DirectorProviderInfo(
            "ollama",
            "Local Ollama Creative Director (" + modelName + ")",
            true,
            true,
            "CONFIGURED_WITH_RULE_FALLBACK"
        );
    }

    @Override
    public DirectorResponse planScene(SceneBriefRequest request) {
        DirectorResponse baseline = fallbackDirector.planScene(request);
        try {
            String systemPrompt = """
                You are a film score Creative Director. Return ONLY valid JSON with key "interpretations"
                containing an array of objects with fields:
                interpretationTitle, narrativeSummary, emotionalArc, mood (EMOTIONAL|ROMANTIC|SAD|DARK|THRILLER|HORROR|HOPEFUL|EPIC),
                bpm (40-180), motifLength (1-8), motifVariation (0-2), strings (bool), cello (bool), pads (bool), bass (bool).
                """;
            String userPrompt = "Scene: " + request.sceneDescription()
                + "\nGenerate " + baseline.interpretations().size() + " distinct cinematic interpretations.";

            Map<String, Object> body = Map.of(
                "model", modelName,
                "stream", false,
                "format", "json",
                "messages", List.of(
                    Map.of("role", "system", "content", systemPrompt),
                    Map.of("role", "user", "content", userPrompt)
                )
            );

            String raw = restClient.post()
                .uri("/api/chat")
                .body(body)
                .retrieve()
                .body(String.class);

            JsonNode root = objectMapper.readTree(raw);
            String content = root.path("message").path("content").asText("");
            JsonNode aiJson = objectMapper.readTree(content);
            JsonNode arr = aiJson.path("interpretations");
            if (!arr.isArray() || arr.isEmpty()) {
                return baseline;
            }

            List<DirectorPlan> merged = new ArrayList<>();
            for (int i = 0; i < baseline.interpretations().size(); i++) {
                DirectorPlan base = baseline.interpretations().get(i);
                if (i < arr.size()) {
                    merged.add(mergeSafely(base, arr.get(i)));
                } else {
                    merged.add(base);
                }
            }
            return new DirectorResponse(baseline.sceneDescription(), providerInfo(), merged);
        } catch (Exception ex) {
            DirectorProviderInfo degraded = new DirectorProviderInfo(
                "rule-fallback",
                "Offline Rule-Based Fallback (Ollama unavailable)",
                true,
                false,
                "FALLBACK_ACTIVE"
            );
            return new DirectorResponse(baseline.sceneDescription(), degraded, baseline.interpretations());
        }
    }

    private DirectorPlan mergeSafely(DirectorPlan base, JsonNode aiNode) {
        String mood = aiNode.path("mood").asText(base.mood()).trim().toUpperCase(Locale.ROOT);
        if (!CinematicEngineCore.SUPPORTED_MOODS.contains(mood)) {
            mood = base.mood();
        }
        int bpm = clamp(aiNode.path("bpm").asInt(base.bpm()), 30, 240);
        int motifLen = clamp(aiNode.path("motifLength").asInt(base.motifLength()), 1, 8);
        int motifVar = clamp(aiNode.path("motifVariation").asInt(base.motifVariation()), 0, 2);

        InstrumentationDirective instr = new InstrumentationDirective(
            true,
            aiNode.has("strings") ? aiNode.get("strings").asBoolean(base.instrumentation().strings()) : base.instrumentation().strings(),
            aiNode.has("cello") ? aiNode.get("cello").asBoolean(base.instrumentation().cello()) : base.instrumentation().cello(),
            aiNode.has("pads") ? aiNode.get("pads").asBoolean(base.instrumentation().pads()) : base.instrumentation().pads(),
            aiNode.has("bass") ? aiNode.get("bass").asBoolean(base.instrumentation().bass()) : base.instrumentation().bass(),
            base.instrumentation().arrangementNotes()
        );

        String title = nonBlankOrDefault(aiNode.path("interpretationTitle").asText(""), base.interpretationTitle());
        String narrative = nonBlankOrDefault(aiNode.path("narrativeSummary").asText(""), base.narrativeSummary());
        String arc = nonBlankOrDefault(aiNode.path("emotionalArc").asText(""), base.emotionalArc());
        String archetype = validEnumOrDefault(
            aiNode.path("suggestedArchetype").asText(""),
            CinematicEngineCore.ArrangementArchetype.class,
            base.suggestedArchetype()
        );

        CompositionDirective baseDir = base.directive();
        CompositionDirective mergedDir = new CompositionDirective(
            validEnumOrDefault(aiNode.path("rhythmProfileHint").asText(""), CinematicEngineCore.RhythmProfile.class,
                baseDir != null ? baseDir.rhythmProfileHint() : null),
            validEnumOrDefault(aiNode.path("contourProfileHint").asText(""), CinematicEngineCore.ContourProfile.class,
                baseDir != null ? baseDir.contourProfileHint() : null),
            validEnumOrDefault(aiNode.path("harmonicStrategy").asText(""), CinematicEngineCore.HarmonicStrategy.class,
                baseDir != null ? baseDir.harmonicStrategy() : null),
            aiNode.has("climaxApexLift") && aiNode.get("climaxApexLift").isBoolean()
                ? aiNode.get("climaxApexLift").asBoolean()
                : (baseDir != null ? baseDir.climaxApexLift() : null),
            validEnumOrDefault(aiNode.path("endingStyle").asText(""), CinematicEngineCore.EndingStyle.class,
                baseDir != null ? baseDir.endingStyle() : null),
            baseDir != null ? baseDir.semanticSummary() : null
        );

        return new DirectorPlan(
            base.interpretationId(),
            title,
            narrative,
            arc,
            mood,
            bpm,
            base.bars(),
            base.notes(),
            base.motifEnabled(),
            motifLen,
            motifVar,
            base.harmony(),
            instr,
            base.dynamicsSummary(),
            base.sections(),
            base.matchedThemes(),
            archetype,
            mergedDir
        );
    }

    private static <E extends Enum<E>> String validEnumOrDefault(String raw, Class<E> enumType, String fallback) {
        if (raw == null || raw.isBlank()) return fallback;
        try {
            return Enum.valueOf(enumType, raw.trim().toUpperCase(Locale.ROOT)).name();
        } catch (IllegalArgumentException ex) {
            return fallback;
        }
    }

    private static String nonBlankOrDefault(String candidate, String fallback) {
        return candidate != null && !candidate.isBlank() ? candidate.trim() : fallback;
    }

    private static int clamp(int val, int min, int max) {
        return Math.max(min, Math.min(max, val));
    }
}
