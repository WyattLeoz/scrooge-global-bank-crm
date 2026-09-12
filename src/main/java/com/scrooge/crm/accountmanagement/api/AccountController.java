package com.scrooge.crm.accountmanagement.api;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Max;
import com.scrooge.crm.accountmanagement.api.dto.*;
import com.scrooge.crm.accountmanagement.domain.*;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
@Validated
public class AccountController {
  private final AccountService service;
  private final RequestActorFactory actors;

  public AccountController(AccountService s, RequestActorFactory a) {
    service = s;
    actors = a;
  }

  @PostMapping("/accounts")
  @PreAuthorize("hasAuthority('SCOPE_accounts.write')")
  public ResponseEntity<AccountResponse> create(@Valid @RequestBody CreateAccountRequest r,
      @AuthenticationPrincipal Jwt jwt, @RequestHeader("Authorization") String auth,
      @RequestHeader(value = "X-Correlation-ID", required = false) String correlation,
      @RequestHeader("Idempotency-Key") @jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Size(max = 128) String operation) {
    var a = service.create(new AccountService.CreateCommand(r.clientId(), r.accountType(), r.accountStatus(),
        r.openingDate(), r.initialDeposit(), r.currency(), r.branchId()), actors.from(jwt, auth), id(correlation),
        operation);
    return ResponseEntity.created(URI.create("/api/v1/accounts/" + a.accountId())).body(AccountResponse.from(a));
  }

  @GetMapping("/clients/{clientId}/accounts")
  @PreAuthorize("hasAuthority('SCOPE_accounts.read')")
  public AccountPageResponse list(@PathVariable UUID clientId, @RequestParam(defaultValue = "0") @Min(0) int page,
      @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size, @AuthenticationPrincipal Jwt jwt,
      @RequestHeader("Authorization") String auth,
      @RequestHeader(value = "X-Correlation-ID", required = false) String correlation) {
    var result = service.list(clientId, PageRequest.of(page, size), actors.from(jwt, auth), id(correlation));
    return new AccountPageResponse(result.map(AccountResponse::from).getContent(), page, size,
        result.getTotalElements(), result.getTotalPages());
  }

  @GetMapping("/accounts/{accountId}")
  @PreAuthorize("hasAuthority('SCOPE_accounts.read')")
  public AccountResponse get(@PathVariable UUID accountId, @AuthenticationPrincipal Jwt jwt,
      @RequestHeader("Authorization") String auth,
      @RequestHeader(value = "X-Correlation-ID", required = false) String correlation) {
    return AccountResponse.from(service.get(accountId, actors.from(jwt, auth), id(correlation)));
  }

  @DeleteMapping("/accounts/{accountId}")
  @PreAuthorize("hasAuthority('SCOPE_accounts.write')")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void delete(@PathVariable UUID accountId, @AuthenticationPrincipal Jwt jwt,
      @RequestHeader("Authorization") String auth,
      @RequestHeader(value = "X-Correlation-ID", required = false) String correlation,
      @RequestHeader("Idempotency-Key") @jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Size(max = 128) String operation) {
    service.delete(accountId, actors.from(jwt, auth), id(correlation), operation);
  }

  private String id(String supplied) {
    return supplied == null || supplied.isBlank() ? UUID.randomUUID().toString() : supplied;
  }
}
