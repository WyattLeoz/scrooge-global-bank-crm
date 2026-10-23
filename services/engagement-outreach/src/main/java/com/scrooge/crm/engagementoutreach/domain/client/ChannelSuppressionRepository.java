package com.scrooge.crm.engagementoutreach.domain.client;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ChannelSuppressionRepository extends JpaRepository<ChannelSuppression, ChannelSuppression.Id> {

    List<ChannelSuppression> findByIdClientId(UUID clientId);

    List<ChannelSuppression> findByIdClientIdIn(Collection<UUID> clientIds);
}
