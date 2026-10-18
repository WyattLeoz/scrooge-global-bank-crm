package com.scrooge.crm.usermanagement.domain.bootstrap;

import java.util.List;

/** Supplies the configured root-bootstrap emails without exposing their storage mechanism to the domain. */
public interface RootBootstrapEmailPort {

    /** Every configured root email, trimmed, in order, without duplicates. Never empty. */
    List<String> rootEmails();
}
