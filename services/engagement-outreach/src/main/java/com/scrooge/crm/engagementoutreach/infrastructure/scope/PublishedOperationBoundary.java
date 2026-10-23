package com.scrooge.crm.engagementoutreach.infrastructure.scope;

import com.scrooge.crm.engagementoutreach.domain.scope.*;
import com.scrooge.crm.engagementoutreach.domain.access.ClientNotFoundException;
import com.scrooge.crm.engagementoutreach.domain.queue.CampaignNotFoundException;
import com.scrooge.crm.engagementoutreach.domain.time.BusinessCalendar;
import com.scrooge.crm.engagementoutreach.domain.snapshot.SnapshotFeed;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.UUID;
import org.aopalliance.intercept.MethodInterceptor;
import org.aopalliance.intercept.MethodInvocation;
import org.springframework.aop.support.StaticMethodMatcherPointcutAdvisor;
import org.springframework.core.Ordered;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;
import tools.jackson.databind.ObjectMapper;

/** Applies equally to HTTP calls and direct Spring service invocations, outside @Transactional. */
@Component
public class PublishedOperationBoundary {
    private final OutreachEntity entity;
    private final PublicationContext publication;
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final BusinessCalendar calendar;
    private final TransactionTemplate tx;
    private final jakarta.persistence.EntityManager entityManager;
    private final ThreadLocal<Boolean> active = new ThreadLocal<>();
    public PublishedOperationBoundary(OutreachEntity entity, PublicationContext publication, JdbcTemplate jdbc,
            ObjectMapper mapper, BusinessCalendar calendar, PlatformTransactionManager manager, jakarta.persistence.EntityManager entityManager) {
        this.entityManager = entityManager;
        this.entity = entity; this.publication = publication; this.jdbc = jdbc; this.mapper = mapper; this.calendar = calendar;
        tx = new TransactionTemplate(manager); tx.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        tx.setTimeout(30);
    }
    public Object invoke(MethodInvocation invocation) throws Throwable {
        if (!entity.integrated() || publication.candidate()) return invocation.proceed();
        if (Boolean.TRUE.equals(active.get())) { preflight(invocation); return invocation.proceed(); }
        try {
            return tx.execute(status -> {
                active.set(true);
                try {
                    jdbc.execute("SET LOCAL lock_timeout = '5s'");
                    jdbc.queryForObject("SELECT pg_advisory_xact_lock_shared(?)", Object.class, PublicationContext.GENERATION_LOCK);
                    preflight(invocation);
                    requireFresh();
                    TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                        @Override public void beforeCommit(boolean readOnly) { entityManager.flush(); requireFresh(); }
                    });
                    Object result;
                    try { result = invocation.proceed(); }
                    catch (RuntimeException | Error e) { throw e; }
                    catch (Throwable checked) { throw new IllegalStateException(checked); }
                    entityManager.flush();
                    requireFresh();
                    return result;
                } finally { active.remove(); }
            });
        } catch (org.springframework.dao.CannotAcquireLockException | org.springframework.dao.CannotSerializeTransactionException
                | CannotCreateTransactionException | TransactionTimedOutException unavailable) {
            throw new PublishedDataUnavailableException();
        }
    }
    public void requireFresh() {
        if (!entity.integrated() || publication.candidate()) return;
        var manifests = jdbc.queryForList("SELECT manifest::text FROM snapshot_publication WHERE legal_entity_id = ?", String.class, entity.entity());
        if (manifests.size() != 1) throw new PublishedDataUnavailableException();
        try { mapper.readValue(manifests.getFirst(), SnapshotFeed.Manifest.class).validate(entity.entity(), calendar.now()); }
        catch (RuntimeException invalid) { throw new PublishedDataUnavailableException(); }
    }
    private void preflight(MethodInvocation invocation) {
        // Inaccessible ownership/deletion precedes freshness for integrated client-level reads.
        String service = invocation.getMethod().getDeclaringClass().getSimpleName();
        if (service.equals("ClientProfileService") || service.equals("ClientHistoryService")
                || (service.equals("ClientAccessService") && invocation.getMethod().getName().equals("requireOwnedForRead"))) {
            Object[] args = invocation.getArguments();
            if (args.length >= 2 && args[0] instanceof String owner && args[1] instanceof UUID id
                    && jdbc.queryForObject("SELECT count(*) FROM client_profile_snapshot WHERE client_id=? AND legal_entity_id=? AND owning_agent_id=? AND client_lifecycle <> 'DELETED'", Integer.class,id,entity.entity(),owner) == 0)
                throw new ClientNotFoundException(id);
        }
        var params = invocation.getMethod().getParameters();
        for (int i = 0; i < params.length; i++) {
            if (!(invocation.getArguments()[i] instanceof UUID id)) continue;
            if (params[i].getName().equals("campaignId") && jdbc.queryForObject(
                    "SELECT count(*) FROM campaign WHERE campaign_id = ? AND legal_entity_id = ?", Integer.class, id, entity.entity()) == 0)
                throw new CampaignNotFoundException(id);
            if (params[i].getName().equals("clientId") && jdbc.queryForObject(
                    "SELECT count(*) FROM client_profile_snapshot WHERE client_id = ? AND legal_entity_id = ? AND source = 'SYNC'", Integer.class, id, entity.entity()) == 0)
                throw new ClientNotFoundException(id);
        }
    }
}
