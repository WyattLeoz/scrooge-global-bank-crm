package com.scrooge.crm.usermanagement.api;
import com.scrooge.crm.usermanagement.api.dto.AuditEventPage;
import com.scrooge.crm.usermanagement.api.dto.AuditEventResponse;
import com.scrooge.crm.usermanagement.domain.authorization.Actor;
import com.scrooge.crm.usermanagement.domain.audit.AuditReadService;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
@RestController @RequestMapping("/api/v1/audit-events")
public class AuditController {
 private final AuditReadService audit;
 public AuditController(AuditReadService audit) { this.audit = audit; }
 @GetMapping public AuditEventPage list(@AuthenticationPrincipal Actor actor, @RequestParam(defaultValue="0") @Min(0) int page, @RequestParam(defaultValue="20") @Min(1) @Max(100) int size) { return AuditEventPage.from(audit.list(actor,page,size)); }
 @GetMapping("/{eventId}") public AuditEventResponse get(@AuthenticationPrincipal Actor actor, @PathVariable UUID eventId) { return AuditEventResponse.from(audit.get(actor,eventId)); }
}
