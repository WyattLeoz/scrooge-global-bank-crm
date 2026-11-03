package com.scrooge.crm.engagementoutreach.infrastructure.followup;

import com.scrooge.crm.engagementoutreach.domain.followup.FollowUpSourcesPort;
import com.scrooge.crm.engagementoutreach.infrastructure.integration.DependencyFailure;
import com.scrooge.crm.engagementoutreach.infrastructure.integration.IntegrationClients;
import com.scrooge.crm.engagementoutreach.infrastructure.integration.ResiliencePolicy;
import com.scrooge.crm.engagementoutreach.infrastructure.integration.ResilientCall;
import com.scrooge.crm.engagementoutreach.infrastructure.web.CorrelationIdFilter;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * Reads the Follow-ups board's three sources at once, each on its own thread with its own timeouts, circuit breaker and
 * bulkhead: the Agent's clients and their reminders from Client Management, and their cases from Smart Case Desk. Each
 * call carries the staff member's own access token, as the browser's did, so each service decides what that Agent may
 * see and audits it as them. A source that fails, refuses or takes longer than {@link #BUDGET} is null in the answer.
 * Nothing read is kept or logged: a failure logs the source and the kind of failure only.
 */
public final class HttpFollowUpSourcesAdapter implements FollowUpSourcesPort {

    /** The longest the board waits for any one source. */
    static final Duration BUDGET = Duration.ofMillis(2500);
    static final int PAGE_SIZE = 100;
    /** As the browser did: at most 1,000 clients. */
    static final int MAX_PAGES = 10;
    static final String USER_INITIATED_HEADER = "X-CRM-User-Initiated";

    private static final ZoneId SINGAPORE = ZoneId.of("Asia/Singapore");
    private static final Logger LOG = LoggerFactory.getLogger(HttpFollowUpSourcesAdapter.class);

    private final RestClient clientManagement;
    private final RestClient caseManagement;
    private final ResilientCall clientsCall;
    private final ResilientCall remindersCall;
    private final ResilientCall casesCall;
    private final Executor executor;

    public HttpFollowUpSourcesAdapter(IntegrationClients clients) {
        this(clients, ResiliencePolicy.followUpClients(), ResiliencePolicy.followUpReminders(), ResiliencePolicy.followUpCases());
    }

    HttpFollowUpSourcesAdapter(IntegrationClients clients, ResiliencePolicy clientsPolicy, ResiliencePolicy remindersPolicy,
            ResiliencePolicy casesPolicy) {
        this.clientManagement = clients.onBehalfOfCaller(clients.properties().clientManagementBaseUrl(), clientsPolicy);
        String cases = clients.properties().caseManagementBaseUrl();
        this.caseManagement = cases == null || cases.isBlank() ? null : clients.onBehalfOfCaller(cases, casesPolicy);
        this.clientsCall = new ResilientCall(clientsPolicy);
        this.remindersCall = new ResilientCall(remindersPolicy);
        this.casesCall = new ResilientCall(casesPolicy);
        this.executor = Executors.newVirtualThreadPerTaskExecutor();
    }

    @Override
    public Sources read(LocalDate from, LocalDate to) {
        Caller caller = Caller.current();
        if (caller == null) {
            LOG.warn("Follow-ups had no caller token to read its sources with");
            return new Sources(null, null, null);
        }
        CompletableFuture<List<ClientSummary>> clients = async(Source.CLIENTS, clientsCall, () -> clients(caller));
        CompletableFuture<Reminders> reminders = async(Source.REMINDERS, remindersCall, () -> reminders(caller, from, to));
        CompletableFuture<Cases> cases = caseManagement == null
                ? CompletableFuture.completedFuture(null)
                : async(Source.CASES, casesCall, () -> cases(caller));
        return new Sources(join(Source.CLIENTS, clients), join(Source.REMINDERS, reminders), join(Source.CASES, cases));
    }

    private <T> CompletableFuture<T> async(Source source, ResilientCall guard, Supplier<T> remote) {
        return CompletableFuture.supplyAsync(() -> guard.call(remote), executor)
                .orTimeout(BUDGET.toMillis(), TimeUnit.MILLISECONDS);
    }

    private static <T> T join(Source source, CompletableFuture<T> future) {
        try {
            return future.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            String kind = cause instanceof TimeoutException ? "timeout"
                    : cause instanceof Refused refused ? "refused with " + refused.status
                    : cause.getCause() == null ? cause.getClass().getSimpleName()
                    : cause.getClass().getSimpleName() + " (" + cause.getCause().getClass().getSimpleName() + ")";
            LOG.warn("Follow-ups could not read {}: {}", source.name().toLowerCase(Locale.ROOT), kind);
            return null;
        }
    }

    private List<ClientSummary> clients(Caller caller) {
        List<ClientSummary> clients = new ArrayList<>();
        for (int page = 0; page < MAX_PAGES; page++) {
            int number = page;
            ClientPage result = get(() -> clientManagement.get()
                    .uri(uri -> uri.path("/api/v1/clients").queryParam("page", number).queryParam("size", PAGE_SIZE).build())
                    .headers(caller::apply)
                    .retrieve()
                    .body(ClientPage.class), "clients");
            for (ClientItem c : result.items() == null ? List.<ClientItem>of() : result.items()) {
                clients.add(new ClientSummary(c.clientId(), (c.firstName() + " " + c.lastName()).strip(), c.dateOfBirth(),
                        c.createdAt() == null ? null : LocalDate.ofInstant(c.createdAt(), SINGAPORE), "DELETED".equals(c.lifecycle())));
            }
            if (result.page() == null || !Boolean.TRUE.equals(result.page().hasNext())) {
                break;
            }
        }
        return List.copyOf(clients);
    }

    private Reminders reminders(Caller caller, LocalDate from, LocalDate to) {
        ReminderList result = get(() -> clientManagement.get()
                .uri(uri -> uri.path("/api/v1/clients/reminders").queryParam("from", from).queryParam("to", to).build())
                .headers(caller::apply)
                .retrieve()
                .body(ReminderList.class), "reminders");
        return new Reminders(result.notes() == null ? List.of() : result.notes(),
                result.states() == null ? List.of() : result.states());
    }

    private Cases cases(Caller caller) {
        CaseLists result = get(() -> caseManagement.get()
                .uri("/api/v1/cases/by-client")
                .headers(caller::apply)
                .retrieve()
                .body(CaseLists.class), "cases");
        return new Cases(result.open() == null ? List.of() : result.open(),
                result.completed() == null ? List.of() : result.completed().stream()
                        .map(c -> new CompletedCase(c.caseNumber(), c.clientRef(), c.clientName(), c.category(), c.completedAt(),
                                Boolean.TRUE.equals(c.handedOver())))
                        .toList());
    }

    /** A clear refusal (4xx) is not the other service failing, so the breaker does not count it. */
    private static <T> T get(Supplier<T> call, String what) {
        T body;
        try {
            body = call.get();
        } catch (HttpClientErrorException e) {
            throw new Refused(e.getStatusCode().value());
        } catch (RestClientException e) {
            throw new DependencyFailure(what + " failed", e);
        }
        if (body == null) {
            throw new DependencyFailure(what + " returned no body");
        }
        return body;
    }

    /** Taken on the request thread: the staff member's token, and the headers the browser sent that matter downstream. */
    private record Caller(String token, String userInitiated, String correlationId) {

        static Caller current() {
            Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
            if (authentication == null || !(authentication.getCredentials() instanceof Jwt jwt)) {
                return null;
            }
            String userInitiated = RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes request
                    ? request.getRequest().getHeader(USER_INITIATED_HEADER) : null;
            return new Caller(jwt.getTokenValue(), userInitiated, MDC.get(CorrelationIdFilter.MDC_KEY));
        }

        void apply(HttpHeaders headers) {
            headers.setBearerAuth(token);
            if (userInitiated != null) {
                headers.set(USER_INITIATED_HEADER, userInitiated);
            }
            if (correlationId != null) {
                headers.set(CorrelationIdFilter.HEADER, correlationId);
            }
        }
    }

    private static final class Refused extends RuntimeException {
        private final int status;

        Refused(int status) {
            super("refused with " + status, null, false, false);
            this.status = status;
        }
    }

    private record ClientPage(List<ClientItem> items, PageInfo page) {
    }

    private record PageInfo(Boolean hasNext) {
    }

    private record ClientItem(String clientId, String firstName, String lastName, LocalDate dateOfBirth, String lifecycle,
            Instant createdAt) {
    }

    private record ReminderList(List<NoteReminder> notes, List<ReminderState> states) {
    }

    private record CaseLists(List<OpenCase> open, List<CompletedWire> completed) {
    }

    /** {@code handedOver} is left out of the answer when false. */
    private record CompletedWire(String caseNumber, String clientRef, String clientName, String category, Instant completedAt,
            Boolean handedOver) {
    }
}
