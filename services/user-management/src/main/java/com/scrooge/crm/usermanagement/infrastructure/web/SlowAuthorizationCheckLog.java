package com.scrooge.crm.usermanagement.infrastructure.web;

import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationCheckTrace;
import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.sql.SQLException;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Logs one line for each internal authorization check slower than
 * {@code crm.authorization-check.slow-log-threshold} (100 ms by default), saying where the time
 * went. Consuming services give a check 250 ms, so a line here is a check that was close to, or
 * past, being refused by its caller.
 *
 * <p>The filter runs first, so its total covers token validation, request parsing, taking a pooled
 * connection, the check, the commit and writing the response. The line carries durations, the path
 * the check took, the database pool's state and the JVM's uptime: never a subject, token or user.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class SlowAuthorizationCheckLog {

    static final String PATH = "/internal/v1/authorization-checks";

    @Bean
    FilterRegistrationBean<Filter> slowAuthorizationCheckFilter(
            @Value("${crm.authorization-check.slow-log-threshold:100ms}") Duration threshold,
            ObjectProvider<DataSource> dataSource) {
        FilterRegistrationBean<Filter> registration =
                new FilterRegistrationBean<>(new Filter(threshold, () -> pool(dataSource.getIfAvailable())));
        registration.addUrlPatterns(PATH);
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        return registration;
    }

    private static HikariPoolMXBean pool(DataSource dataSource) {
        try {
            if (dataSource != null && dataSource.isWrapperFor(HikariDataSource.class)) {
                return dataSource.unwrap(HikariDataSource.class).getHikariPoolMXBean();
            }
        } catch (SQLException ignored) {
            // No pool figures, then; the timings are still worth logging.
        }
        return null;
    }

    interface PoolSource {
        HikariPoolMXBean pool();
    }

    static final class Filter extends OncePerRequestFilter {

        private static final Logger log = LoggerFactory.getLogger(SlowAuthorizationCheckLog.class);

        private final long thresholdNanos;
        private final PoolSource pools;

        Filter(Duration threshold, PoolSource pools) {
            if (threshold.isNegative()) {
                throw new IllegalArgumentException("crm.authorization-check.slow-log-threshold must not be negative");
            }
            this.thresholdNanos = threshold.toNanos();
            this.pools = pools;
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            HikariPoolMXBean pool = pools.pool();
            int waitingAtStart = pool == null ? -1 : pool.getThreadsAwaitingConnection();
            int activeAtStart = pool == null ? -1 : pool.getActiveConnections();
            long started = System.nanoTime();
            try {
                chain.doFilter(request, response);
            } finally {
                long total = System.nanoTime() - started;
                if (total >= thresholdNanos) {
                    Object found = request.getAttribute(AuthorizationCheckTrace.REQUEST_ATTRIBUTE);
                    AuthorizationCheckTrace trace =
                            found instanceof AuthorizationCheckTrace t ? t : new AuthorizationCheckTrace();
                    log.info("Slow authorization check: totalMs={} beforeAndAfterMs={} transactionMs={} bodyMs={} "
                                    + "firstReadMs={} lockWaitMs={} establishMs={} path={} status={} "
                                    + "poolActiveAtStart={} poolWaitingAtStart={} poolActive={} poolWaiting={} "
                                    + "poolTotal={} uptimeS={}",
                            ms(total), ms(total - trace.callNanos()), ms(trace.callNanos() - trace.bodyNanos()),
                            ms(trace.bodyNanos()), ms(trace.firstReadNanos()), ms(trace.lockWaitNanos()),
                            ms(trace.establishNanos()), found == null ? "NONE" : trace.path(), response.getStatus(),
                            activeAtStart, waitingAtStart,
                            pool == null ? -1 : pool.getActiveConnections(),
                            pool == null ? -1 : pool.getThreadsAwaitingConnection(),
                            pool == null ? -1 : pool.getTotalConnections(),
                            TimeUnit.MILLISECONDS.toSeconds(ManagementFactory.getRuntimeMXBean().getUptime()));
                }
            }
        }

        private static long ms(long nanos) {
            return TimeUnit.NANOSECONDS.toMillis(nanos);
        }
    }
}
