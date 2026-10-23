package com.scrooge.crm.engagementoutreach.domain.event;

import org.springframework.data.jpa.repository.JpaRepository;

public interface EventDeliveryRepository extends JpaRepository<EventDelivery, EventDelivery.Id> {
}
