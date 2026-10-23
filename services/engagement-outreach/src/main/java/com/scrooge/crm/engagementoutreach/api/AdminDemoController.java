package com.scrooge.crm.engagementoutreach.api;

import com.scrooge.crm.engagementoutreach.domain.demo.DemoResetPort;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/** Resets the demo data. ADMIN only, demo mode only (404 otherwise). */
@RestController
class AdminDemoController {

    private final DemoResetPort demo;

    AdminDemoController(DemoResetPort demo) {
        this.demo = demo;
    }

    @PostMapping("/api/v1/outreach/admin/demo/reset")
    ResponseEntity<Map<String, Integer>> reset(CallingUser caller) {
        caller.requireAdmin();
        return demo.reset().map(ResponseEntity::ok).orElseGet(() -> ResponseEntity.notFound().build());
    }
}
