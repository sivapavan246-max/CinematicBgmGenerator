package com.cinematic.bgm.director;

import com.cinematic.bgm.director.DirectorModels.*;

/**
 * Modular SPI for translating natural-language cinematic scene descriptions
 * into structured, engine-compatible musical direction plans.
 * Implementations can be offline rule-based engines, local LLMs (e.g. Ollama),
 * or future external AI Creative Director providers.
 */
public interface CreativeDirectorPort {

    DirectorResponse planScene(SceneBriefRequest request);

    DirectorProviderInfo providerInfo();
}
