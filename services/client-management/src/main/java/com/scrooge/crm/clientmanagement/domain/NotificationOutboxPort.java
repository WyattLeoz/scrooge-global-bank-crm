package com.scrooge.crm.clientmanagement.domain;

public interface NotificationOutboxPort {

    void append(EmailEvent event);
}
