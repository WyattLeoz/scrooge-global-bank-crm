package com.scrooge.crm.clientmanagement.infrastructure.localconsole;

import java.util.Set;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * Fails fast when the {@code local-console} profile is combined with a profile it must never run
 * alongside. The local profile installs scenario authentication, so it must not be active in a
 * production, importer or migration context.
 */
@Component
@Profile("local-console")
public class LocalConsoleProfileGuard implements InitializingBean {

    private static final Set<String> INCOMPATIBLE = Set.of("prod", "importer", "account-migration");

    private final Environment environment;

    public LocalConsoleProfileGuard(Environment environment) {
        this.environment = environment;
    }

    @Override
    public void afterPropertiesSet() {
        for (String profile : environment.getActiveProfiles()) {
            if (INCOMPATIBLE.contains(profile)) {
                throw new IllegalStateException(
                    "The local-console profile cannot be combined with the '" + profile + "' profile");
            }
        }
    }
}
