package com.cinematic.bgm.controller;

import com.cinematic.bgm.director.CreativeDirectorPort;
import com.cinematic.bgm.director.DirectorModels.*;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/director")
public class DirectorController {

    private final CreativeDirectorPort creativeDirector;

    public DirectorController(CreativeDirectorPort creativeDirector) {
        this.creativeDirector = creativeDirector;
    }

    @GetMapping("/status")
    public ResponseEntity<DirectorProviderInfo> status() {
        return ResponseEntity.ok(creativeDirector.providerInfo());
    }

    @PostMapping("/plan")
    public ResponseEntity<DirectorResponse> planScene(@Valid @RequestBody SceneBriefRequest request) {
        return ResponseEntity.ok(creativeDirector.planScene(request));
    }
}
