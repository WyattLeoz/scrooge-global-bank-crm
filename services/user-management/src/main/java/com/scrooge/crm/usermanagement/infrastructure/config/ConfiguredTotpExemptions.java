package com.scrooge.crm.usermanagement.infrastructure.config;

import com.scrooge.crm.usermanagement.domain.onboarding.TotpExemptions;
import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/** {@link TotpExemptions} read from {@link TotpExemptionProperties}. */
@Component
public class ConfiguredTotpExemptions implements TotpExemptions {

    private final Set<String> emails;

    public ConfiguredTotpExemptions(TotpExemptionProperties properties) {
        String configured = properties.emails() == null ? "" : properties.emails();
        this.emails = Arrays.stream(configured.split("[,;\\s]+"))
                .map(email -> email.trim().toLowerCase(Locale.ROOT))
                .filter(email -> !email.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
    }

    @Override
    public boolean exempt(String email) {
        return email != null && emails.contains(email.trim().toLowerCase(Locale.ROOT));
    }
}
