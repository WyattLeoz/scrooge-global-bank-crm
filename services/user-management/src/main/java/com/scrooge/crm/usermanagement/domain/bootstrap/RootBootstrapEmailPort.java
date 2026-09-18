package com.scrooge.crm.usermanagement.domain.bootstrap;

import com.scrooge.crm.usermanagement.domain.*;
import com.scrooge.crm.usermanagement.domain.user.*;

/** Supplies the configured root-bootstrap email without exposing its storage mechanism to the domain. */
public interface RootBootstrapEmailPort {
    String rootEmail();
}
