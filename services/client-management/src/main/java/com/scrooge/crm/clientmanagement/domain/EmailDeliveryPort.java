package com.scrooge.crm.clientmanagement.domain;

import java.util.UUID;

public interface EmailDeliveryPort {

    void sendNotification(String recipientEmail, EmailEventType eventType, UUID eventId, String correlationId);
}
