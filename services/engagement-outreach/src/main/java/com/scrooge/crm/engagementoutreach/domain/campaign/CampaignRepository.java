package com.scrooge.crm.engagementoutreach.domain.campaign;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CampaignRepository extends JpaRepository<Campaign, UUID> {

    @org.springframework.data.jpa.repository.Query("select c from Campaign c where c.campaignId = :id and c.legalEntityId = :#{@outreachEntity.entity()}")
    java.util.Optional<Campaign> findById(UUID id);
    @org.springframework.data.jpa.repository.Query("select c from Campaign c where c.legalEntityId = :#{@outreachEntity.entity()}")
    List<Campaign> findAll();
    @org.springframework.data.jpa.repository.Query("select c from Campaign c where c.status = :status and c.legalEntityId = :#{@outreachEntity.entity()}")
    List<Campaign> findByStatus(CampaignStatus status);
}
