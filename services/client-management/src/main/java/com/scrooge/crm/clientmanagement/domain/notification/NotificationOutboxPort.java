package com.scrooge.crm.clientmanagement.domain.notification;

public interface NotificationOutboxPort {

    void append(EmailEvent event);
}
