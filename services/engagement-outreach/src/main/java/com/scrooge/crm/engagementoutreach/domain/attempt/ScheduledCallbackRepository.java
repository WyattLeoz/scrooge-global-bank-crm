package com.scrooge.crm.engagementoutreach.domain.attempt;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ScheduledCallbackRepository extends JpaRepository<ScheduledCallback, UUID> {

    @org.springframework.data.jpa.repository.Query("select cb from ScheduledCallback cb, ClientProfileSnapshot s where cb.callbackId = :id and s.clientId = cb.clientId and s.legalEntityId = :#{@outreachEntity.entity()} and (cb.campaignId is null or exists (select c from Campaign c where c.campaignId = cb.campaignId and c.legalEntityId = :#{@outreachEntity.entity()}))")
    Optional<ScheduledCallback> findById(UUID id);

    /** A client has at most one OPEN callback (uq_callback_one_open). */
    @org.springframework.data.jpa.repository.Query("select cb from ScheduledCallback cb, ClientProfileSnapshot s where s.clientId = cb.clientId and s.legalEntityId = :#{@outreachEntity.entity()} and (cb.campaignId is null or exists (select c from Campaign c where c.campaignId = cb.campaignId and c.legalEntityId = :#{@outreachEntity.entity()})) and cb.clientId = :clientId and cb.status = :status")
    Optional<ScheduledCallback> findByClientIdAndStatus(UUID clientId, CallbackStatus status);

    @org.springframework.data.jpa.repository.Query("select cb from ScheduledCallback cb, ClientProfileSnapshot s where s.clientId = cb.clientId and s.legalEntityId = :#{@outreachEntity.entity()} and (cb.campaignId is null or exists (select c from Campaign c where c.campaignId = cb.campaignId and c.legalEntityId = :#{@outreachEntity.entity()})) and cb.clientId in :clientIds and cb.status = :status")
    List<ScheduledCallback> findByStatusAndClientIdIn(CallbackStatus status, Collection<UUID> clientIds);
}
