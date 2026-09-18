package com.scrooge.crm.usermanagement.api.dto;
import com.scrooge.crm.usermanagement.domain.audit.AuditReadRecord;
import java.util.List;
import org.springframework.data.domain.Page;
public record AuditEventPage(List<AuditEventResponse> items, int page, int size, long totalItems) {
 public static AuditEventPage from(Page<AuditReadRecord> events) { return new AuditEventPage(events.getContent().stream().map(AuditEventResponse::from).toList(), events.getNumber(), events.getSize(), events.getTotalElements()); }
}
