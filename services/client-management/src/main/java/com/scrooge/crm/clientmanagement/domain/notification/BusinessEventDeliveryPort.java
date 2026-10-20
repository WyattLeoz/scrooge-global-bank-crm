package com.scrooge.crm.clientmanagement.domain.notification;

public interface BusinessEventDeliveryPort {
    void deliver(BusinessEventOutbox event);
}
