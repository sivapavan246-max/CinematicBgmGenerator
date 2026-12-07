package com.cinematic.bgm.controller;

import com.cinematic.bgm.dto.CompositionDtos.*;
import com.cinematic.bgm.security.AuthenticatedUser;
import com.cinematic.bgm.service.CompositionService;
import com.cinematic.bgm.service.CompositionService.ExportPayload;
import com.cinematic.bgm.service.CompositionService.ExportTextPayload;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/compositions")
public class CompositionController {

    private final CompositionService compositionService;
    private final ObjectMapper objectMapper;

    public CompositionController(CompositionService compositionService, ObjectMapper objectMapper) {
        this.compositionService = compositionService;
        this.objectMapper = objectMapper;
    }

    @PostMapping("/generate")
    public ResponseEntity<GenerateResponse> generate(
            @AuthenticationPrincipal AuthenticatedUser user,
            @Valid @RequestBody GenerateRequest request) {
        GenerateResponse response = compositionService.generateAndSave(user.id(), request);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @PostMapping(value = "/generate/stream", produces = "application/x-ndjson")
    public void generateStream(
            @AuthenticationPrincipal AuthenticatedUser user,
            @Valid @RequestBody GenerateRequest request,
            HttpServletResponse response) throws IOException {
        response.setStatus(HttpServletResponse.SC_OK);
        response.setContentType("application/x-ndjson;charset=UTF-8");
        response.setHeader("Cache-Control", "no-cache, no-store, must-revalidate");
        response.setHeader("X-Accel-Buffering", "no");

        PrintWriter writer = response.getWriter();
        GenerateResponse result = compositionService.generateAndSave(user.id(), request, (current, requested, detail) -> {
            try {
                GenerationProgressEvent event = new GenerationProgressEvent(
                    "progress", current, requested, detail.id(), detail.title(), detail.stem(), null, null
                );
                writer.println(objectMapper.writeValueAsString(event));
                writer.flush();
                response.flushBuffer();
            } catch (IOException ignored) {
                // Client disconnected mid-stream
            }
        });

        GenerationProgressEvent completeEvent = new GenerationProgressEvent(
            "complete", result.created(), result.requested(), null, null, null, result, result.warning()
        );
        writer.println(objectMapper.writeValueAsString(completeEvent));
        writer.flush();
        response.flushBuffer();
    }

    @GetMapping
    public ResponseEntity<List<CompositionSummary>> history(
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestParam(name = "filter", required = false, defaultValue = "ALL") String filter) {
        return ResponseEntity.ok(compositionService.listUserHistory(user.id(), filter));
    }

    @GetMapping("/compare")
    public ResponseEntity<ComparisonReportResponse> compare(
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestParam(name = "ids") List<Long> ids) {
        return ResponseEntity.ok(compositionService.compareCompositions(user.id(), ids));
    }

    @GetMapping("/{id}")
    public ResponseEntity<CompositionDetail> getOne(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable Long id) {
        return ResponseEntity.ok(compositionService.getCompositionDetail(id, user.id()));
    }

    @PatchMapping("/{id}/favourite")
    public ResponseEntity<CompositionSummary> toggleFavourite(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable Long id,
            @RequestBody(required = false) SelectionToggleRequest request) {
        Boolean value = request != null ? request.value() : null;
        return ResponseEntity.ok(compositionService.setFavourite(id, user.id(), value));
    }

    @PatchMapping("/{id}/select")
    public ResponseEntity<CompositionSummary> selectCandidate(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable Long id,
            @RequestBody(required = false) SelectionToggleRequest request) {
        Boolean value = request != null ? request.value() : Boolean.TRUE;
        return ResponseEntity.ok(compositionService.selectComposition(id, user.id(), value));
    }

    @PostMapping("/{id}/refine")
    public ResponseEntity<GenerateResponse> refine(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable Long id,
            @Valid @RequestBody(required = false) RefineRequest request) {
        RefineRequest safeReq = request != null ? request : new RefineRequest(null, "SUBTLE_VARIATION", 0, 0, null, null, null, null, null, 1, null);
        return ResponseEntity.status(HttpStatus.CREATED).body(compositionService.refineComposition(id, user.id(), safeReq));
    }

    @GetMapping("/{id}/midi")
    public ResponseEntity<byte[]> exportMidi(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable Long id) {
        ExportPayload payload = compositionService.exportMidi(id, user.id());
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType("audio/midi"));
        headers.setContentDisposition(ContentDisposition.attachment().filename(payload.filename()).build());
        return new ResponseEntity<>(payload.bytes(), headers, HttpStatus.OK);
    }

    @GetMapping("/{id}/musicxml")
    public ResponseEntity<byte[]> exportMusicXml(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable Long id) {
        ExportTextPayload payload = compositionService.exportMusicXml(id, user.id());
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(new MediaType("application", "vnd.recordare.musicxml+xml", StandardCharsets.UTF_8));
        headers.setContentDisposition(ContentDisposition.attachment().filename(payload.filename()).build());
        return new ResponseEntity<>(payload.content().getBytes(StandardCharsets.UTF_8), headers, HttpStatus.OK);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Map<String, Object>> delete(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable Long id) {
        compositionService.deleteComposition(id, user.id());
        return ResponseEntity.ok(Map.of("deleted", true, "id", id));
    }
}
