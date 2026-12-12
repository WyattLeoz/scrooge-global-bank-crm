package com.scrooge.crm.meetingcopilot.infrastructure.connector;

import com.scrooge.crm.meetingcopilot.domain.context.SourceUnavailableException;
import com.scrooge.crm.meetingcopilot.domain.context.SourceUnavailableException.Reason;
import java.util.function.Supplier;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/**
 * One place that turns a provider API's failures into {@link SourceUnavailableException}s with an
 * Agent-safe reason, so every connector degrades the same way: 401/403 mean a permission is missing, 429
 * means rate limited, a timeout is a timeout, anything else is a provider error.
 *
 * <p>A 429 or 503 is retried once, after the provider's {@code Retry-After} if that is short (at most two
 * seconds); otherwise it degrades straight away rather than holding a chat turn open. Exception messages
 * carry only the status code - never a response body, a URL or a header - because they end up in logs.
 */
public final class ProviderCalls {

    private static final long MAX_RETRY_WAIT_MILLIS = 2_000;
    private static final long DEFAULT_RETRY_WAIT_MILLIS = 500;

    private ProviderCalls() {
    }

    public static <T> T call(Supplier<T> request) {
        boolean retried = false;
        while (true) {
            try {
                return request.get();
            } catch (RestClientResponseException e) {
                int status = e.getStatusCode().value();
                long wait = retryAfterMillis(e);
                if (!retried && (status == 429 || status == 503) && wait <= MAX_RETRY_WAIT_MILLIS) {
                    retried = true;
                    pause(wait);
                    continue;
                }
                throw unavailable(e);
            } catch (ResourceAccessException e) {
                throw new SourceUnavailableException(Reason.TIMED_OUT, "provider unreachable", e);
            } catch (RestClientException e) {
                throw new SourceUnavailableException(Reason.PROVIDER_ERROR, "provider response unreadable", e);
            }
        }
    }

    public static SourceUnavailableException unavailable(RestClientResponseException e) {
        int status = e.getStatusCode().value();
        Reason reason = switch (status) {
            case 401, 403 -> Reason.PERMISSION_MISSING;
            case 429 -> Reason.RATE_LIMITED;
            case 408, 504 -> Reason.TIMED_OUT;
            default -> Reason.PROVIDER_ERROR;
        };
        return new SourceUnavailableException(reason, "provider answered " + status, e);
    }

    /** Seconds in {@code Retry-After}, as millis; a missing header means a short default, an HTTP-date means "too long". */
    private static long retryAfterMillis(RestClientResponseException e) {
        String header = e.getResponseHeaders() == null ? null : e.getResponseHeaders().getFirst("Retry-After");
        if (header == null || header.isBlank()) {
            return DEFAULT_RETRY_WAIT_MILLIS;
        }
        try {
            return Long.parseLong(header.trim()) * 1_000;
        } catch (NumberFormatException notSeconds) {
            return Long.MAX_VALUE;
        }
    }

    private static void pause(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SourceUnavailableException(Reason.TIMED_OUT, "interrupted while waiting to retry", e);
        }
    }
}
