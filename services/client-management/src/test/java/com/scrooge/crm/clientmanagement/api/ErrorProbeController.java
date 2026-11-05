package com.scrooge.crm.clientmanagement.api;

import com.scrooge.crm.clientmanagement.domain.client.ClientForbiddenException;
import com.scrooge.crm.clientmanagement.domain.shared.DependencyUnavailableException;
import com.scrooge.crm.clientmanagement.domain.shared.DomainException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.context.annotation.Profile;

@RestController
@Profile("error-probe")
class ErrorProbeController {

    @GetMapping("/errors/not-found")
    void notFound() {
        throw DomainException.clientNotFound();
    }

    @GetMapping("/errors/forbidden")
    void forbidden() {
        throw new ClientForbiddenException();
    }

    @GetMapping("/errors/conflict")
    void conflict() {
        throw new DataIntegrityViolationException("synthetic constraint failure");
    }

    @GetMapping("/errors/stale")
    void stale() {
        throw DomainException.staleVersion();
    }

    @GetMapping("/errors/dependency")
    void dependency() {
        throw new DependencyUnavailableException("synthetic dependency");
    }

    @GetMapping("/errors/upload-too-large")
    void uploadTooLarge() {
        throw new org.springframework.web.multipart.MaxUploadSizeExceededException(4_500_000);
    }

    @GetMapping("/errors/unexpected")
    void unexpected() {
        throw new IllegalStateException("synthetic unexpected failure");
    }

    @PostMapping("/errors/body")
    void body(@Valid @RequestBody ProbeRequest request) {
    }

    record ProbeRequest(@NotBlank String name) {
    }
}
