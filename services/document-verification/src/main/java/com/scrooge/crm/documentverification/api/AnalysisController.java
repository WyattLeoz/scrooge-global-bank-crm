package com.scrooge.crm.documentverification.api;

import com.scrooge.crm.documentverification.application.AnalysisService;
import com.scrooge.crm.documentverification.application.Ports;
import com.scrooge.crm.documentverification.jobs.JobStore;
import java.io.IOException;
import java.net.URI;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/v1/clients/{clientId}/document-analyses")
public class AnalysisController {
    public record JobResponse(UUID analysisId, UUID clientId, String status, Instant createdAt, Map<String,Object> result) {}
    private final AnalysisService service;
    private final Ports.Access access;
    public AnalysisController(AnalysisService service, Ports.Access access) { this.service = service; this.access = access; }
    @PostMapping(consumes="multipart/form-data")
    ResponseEntity<JobResponse> submit(@PathVariable UUID clientId, @RequestHeader("Idempotency-Key") String key,
                                      @RequestPart("file") MultipartFile file, Authentication auth) throws IOException {
        var actor = access.authorize(auth, clientId, "SUBMIT_DOCUMENT_ANALYSIS");
        var job = service.submit(clientId, actor, key, file.getBytes(), file.getContentType());
        return ResponseEntity.accepted().location(URI.create("/api/v1/clients/"+clientId+"/document-analyses/"+job.id()))
            .header("Cache-Control", "no-store").body(response(job));
    }
    @GetMapping("/{analysisId}")
    ResponseEntity<JobResponse> get(@PathVariable UUID clientId, @PathVariable UUID analysisId, Authentication auth) {
        access.authorize(auth, clientId, "READ_DOCUMENT_ANALYSIS");
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(response(service.get(clientId, analysisId)));
    }
    @GetMapping(value="/{analysisId}/mask", produces="image/png")
    ResponseEntity<byte[]> mask(@PathVariable UUID clientId, @PathVariable UUID analysisId, Authentication auth) {
        access.authorize(auth, clientId, "READ_DOCUMENT_ANALYSIS");
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(service.mask(service.get(clientId, analysisId)));
    }
    private JobResponse response(JobStore.Job job) { return new JobResponse(job.id(), job.clientId(), job.status(), job.createdAt(), job.result()); }
}
