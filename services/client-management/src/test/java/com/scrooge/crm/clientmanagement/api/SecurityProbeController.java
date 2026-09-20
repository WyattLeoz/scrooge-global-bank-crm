package com.scrooge.crm.clientmanagement.api;

import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.context.annotation.Profile;

@RestController
@Profile("security-probe")
class SecurityProbeController {

    @GetMapping("/api/v1/security-probe")
    Map<String, String> read() {
        return Map.of("result", "ok");
    }

    @PostMapping("/api/v1/security-probe")
    Map<String, String> write() {
        return Map.of("result", "ok");
    }

    @GetMapping("/internal/v1/security-probe")
    Map<String, String> internal() {
        return Map.of("result", "ok");
    }

    @GetMapping("/unclassified/security-probe")
    Map<String, String> unclassified() {
        return Map.of("result", "must-not-be-reachable");
    }
}
