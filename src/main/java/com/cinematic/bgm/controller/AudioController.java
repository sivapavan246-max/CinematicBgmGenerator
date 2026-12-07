package com.cinematic.bgm.controller;

import com.cinematic.bgm.audio.AudioModels.*;
import com.cinematic.bgm.audio.OrchestralInstrumentCatalog;
import com.cinematic.bgm.security.AuthenticatedUser;
import com.cinematic.bgm.service.AudioRenderJobService;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * REST endpoints for on-demand WAV / MP3 rendering and audio engine status.
 */
@RestController
public class AudioController {

    private final AudioRenderJobService audioRenderJobService;

    public AudioController(AudioRenderJobService audioRenderJobService) {
        this.audioRenderJobService = audioRenderJobService;
    }

    @GetMapping("/api/audio/status")
    public ResponseEntity<AudioRendererInfo> status() {
        return ResponseEntity.ok(audioRenderJobService.getStatus());
    }

    @GetMapping("/api/audio/limits")
    public ResponseEntity<AudioResourceLimitsDto> limits() {
        return ResponseEntity.ok(audioRenderJobService.getLimitsSnapshot());
    }

    @GetMapping("/api/audio/catalog")
    public ResponseEntity<Map<String, Object>> catalog() {
        long sfBytes = 43_910_412L;
        try {
            ClassPathResource sf = new ClassPathResource("soundfonts/darkwood-orchestral.sf2");
            if (sf.exists()) {
                sfBytes = sf.contentLength();
            }
        } catch (Exception ignored) {}

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("soundFontUrl", "/soundfonts/darkwood-orchestral.sf2");
        body.put("soundFontBytes", sfBytes);
        body.put("browserWorkletUrl", "/js/vendor/spessasynth/spessasynth_processor.min.js");
        body.put("browserBundleUrl", "/js/vendor/spessasynth/spessasynth.min.js");
        body.put("percussionChannel", OrchestralInstrumentCatalog.PERCUSSION_CHANNEL);
        body.put("percussionBank", OrchestralInstrumentCatalog.PERCUSSION_BANK);
        body.put("orchestraKitProgram", OrchestralInstrumentCatalog.ORCHESTRA_KIT_PROGRAM);
        body.put("instruments", OrchestralInstrumentCatalog.allCuratedPresets());
        return ResponseEntity.ok()
                .cacheControl(CacheControl.maxAge(1, TimeUnit.HOURS).cachePublic())
                .body(body);
    }

    @PostMapping("/api/compositions/{id}/audio/jobs")
    public ResponseEntity<AudioJobStatusDto> startRenderJob(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable Long id,
            @RequestBody(required = false) AudioExportRequestDto request) {
        AudioJobStatusDto job = audioRenderJobService.startJob(user.id(), id, request);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(job);
    }

    @GetMapping("/api/audio/jobs/{jobId}")
    public ResponseEntity<AudioJobStatusDto> pollJob(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable String jobId) {
        return ResponseEntity.ok(audioRenderJobService.getJobStatus(user.id(), jobId));
    }

    @GetMapping("/api/audio/jobs/{jobId}/download")
    public ResponseEntity<byte[]> downloadJob(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable String jobId) {
        AudioRenderResult res = audioRenderJobService.getJobDownload(user.id(), jobId);
        return buildFileResponse(res);
    }

    @PostMapping("/api/compositions/{id}/audio/export")
    public ResponseEntity<byte[]> exportAudioDirect(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable Long id,
            @RequestBody(required = false) AudioExportRequestDto request) {
        AudioRenderResult res = audioRenderJobService.renderSynchronously(user.id(), id, request);
        return buildFileResponse(res);
    }

    private ResponseEntity<byte[]> buildFileResponse(AudioRenderResult res) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType(res.contentType()));
        headers.setContentDisposition(ContentDisposition.attachment().filename(res.filename()).build());
        headers.setContentLength(res.bytes().length);
        return new ResponseEntity<>(res.bytes(), headers, HttpStatus.OK);
    }
}
