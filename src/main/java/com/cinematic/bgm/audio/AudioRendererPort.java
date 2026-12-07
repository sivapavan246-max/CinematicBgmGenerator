package com.cinematic.bgm.audio;

import com.cinematic.bgm.audio.AudioModels.*;

/**
 * Pluggable offline/hardware audio rendering port.
 * Phase 4 provides a pure-Java SoundFont + DSP implementation with WAV & MP3 export,
 * leaving future hardware/neural backends cleanly swappable behind this port.
 */
public interface AudioRendererPort {

    AudioRendererInfo rendererInfo();

    AudioRenderResult render(AudioRenderRequest request, RenderProgressListener progressListener);

    default AudioRenderResult render(AudioRenderRequest request) {
        return render(request, null);
    }
}
