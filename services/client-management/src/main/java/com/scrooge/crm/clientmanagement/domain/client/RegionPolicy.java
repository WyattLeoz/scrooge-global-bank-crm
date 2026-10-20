package com.scrooge.crm.clientmanagement.domain.client;

public interface RegionPolicy {

    PostalAddress validate(PostalAddress address);
}

