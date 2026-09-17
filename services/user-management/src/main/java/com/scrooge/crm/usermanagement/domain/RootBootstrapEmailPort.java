package com.scrooge.crm.usermanagement.domain;

/** Supplies the configured root-bootstrap email without exposing its storage mechanism to the domain. */
public interface RootBootstrapEmailPort {
    String rootEmail();
}
