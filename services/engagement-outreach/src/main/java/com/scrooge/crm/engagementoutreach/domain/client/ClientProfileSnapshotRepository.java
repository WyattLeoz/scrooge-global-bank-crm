package com.scrooge.crm.engagementoutreach.domain.client;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ClientProfileSnapshotRepository extends JpaRepository<ClientProfileSnapshot, UUID> {

    @org.springframework.data.jpa.repository.Query("select s from ClientProfileSnapshot s where s.clientId = :id and s.legalEntityId = :#{@outreachEntity.entity()}")
    java.util.Optional<ClientProfileSnapshot> findById(UUID id);
    @org.springframework.data.jpa.repository.Query("select s from ClientProfileSnapshot s where s.legalEntityId = :#{@outreachEntity.entity()}")
    List<ClientProfileSnapshot> findAll();
    @org.springframework.data.jpa.repository.Query("select s from ClientProfileSnapshot s where s.legalEntityId = :#{@outreachEntity.entity()}")
    List<ClientProfileSnapshot> findAll(org.springframework.data.domain.Sort sort);
    @org.springframework.data.jpa.repository.Query("select s from ClientProfileSnapshot s where s.clientId in :ids and s.legalEntityId = :#{@outreachEntity.entity()}")
    List<ClientProfileSnapshot> findAllById(Iterable<UUID> ids);
    @org.springframework.data.jpa.repository.Query("select s from ClientProfileSnapshot s where s.owningAgentId = :owningAgentId and s.legalEntityId = :#{@outreachEntity.entity()}")
    List<ClientProfileSnapshot> findByOwningAgentId(String owningAgentId);
}
