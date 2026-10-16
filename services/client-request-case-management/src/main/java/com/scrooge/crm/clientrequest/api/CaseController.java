package com.scrooge.crm.clientrequest.api;

import com.scrooge.crm.clientrequest.api.dto.CaseDetailResponse;
import com.scrooge.crm.clientrequest.api.dto.CasePageResponse;
import com.scrooge.crm.clientrequest.api.dto.ChangeStatusRequest;
import com.scrooge.crm.clientrequest.api.dto.CreateCaseRequest;
import com.scrooge.crm.clientrequest.api.dto.UpdateCaseRequest;
import com.scrooge.crm.clientrequest.domain.CaseService;
import com.scrooge.crm.clientrequest.domain.CaseStatus;
import com.scrooge.crm.clientrequest.domain.CreateCaseCommand;
import com.scrooge.crm.clientrequest.domain.RequestCategory;
import com.scrooge.crm.clientrequest.domain.UpdateCaseCommand;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.net.URI;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/cases")
@Validated
public class CaseController {

    private final CaseService service;

    public CaseController(CaseService service) {
        this.service = service;
    }

    @PostMapping
    ResponseEntity<CaseDetailResponse> create(@Valid @RequestBody CreateCaseRequest request, Authentication caller) {
        CaseDetailResponse created = CaseDetailResponse.from(service.create(
            new CreateCaseCommand(request.category(), request.clientName().trim(), request.clientRef().trim(), request.details().trim()),
            caller.getName()));
        return ResponseEntity.created(URI.create("/api/v1/cases/" + created.requestCase().caseNumber())).body(created);
    }

    @GetMapping
    CasePageResponse list(
        @RequestParam(required = false) CaseStatus status,
        @RequestParam(required = false) RequestCategory category,
        @RequestParam(defaultValue = "false") boolean flagged,
        @RequestParam(defaultValue = "0") @Min(0) int page,
        @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
        Authentication caller
    ) {
        return CasePageResponse.from(service.list(caller.getName(), status, category, flagged, page, size));
    }

    @GetMapping("/{caseNumber}")
    CaseDetailResponse get(@PathVariable String caseNumber, Authentication caller) {
        return CaseDetailResponse.from(service.get(caseNumber, caller.getName()));
    }

    @PatchMapping("/{caseNumber}")
    CaseDetailResponse edit(@PathVariable String caseNumber, @Valid @RequestBody UpdateCaseRequest request, Authentication caller) {
        return CaseDetailResponse.from(service.edit(
            caseNumber,
            caller.getName(),
            new UpdateCaseCommand(request.category(), trimmed(request.clientName()), trimmed(request.clientRef()), trimmed(request.details()))));
    }

    @PostMapping("/{caseNumber}/status")
    CaseDetailResponse changeStatus(@PathVariable String caseNumber, @Valid @RequestBody ChangeStatusRequest request, Authentication caller) {
        return CaseDetailResponse.from(service.changeStatus(caseNumber, caller.getName(), request.targetStatus(), request.reason()));
    }

    @PutMapping("/{caseNumber}/flag")
    CaseDetailResponse flag(@PathVariable String caseNumber, Authentication caller) {
        return CaseDetailResponse.from(service.flag(caseNumber, caller.getName()));
    }

    @DeleteMapping("/{caseNumber}/flag")
    CaseDetailResponse unflag(@PathVariable String caseNumber, Authentication caller) {
        return CaseDetailResponse.from(service.unflag(caseNumber, caller.getName()));
    }

    private static String trimmed(String value) {
        return value == null ? null : value.trim();
    }
}