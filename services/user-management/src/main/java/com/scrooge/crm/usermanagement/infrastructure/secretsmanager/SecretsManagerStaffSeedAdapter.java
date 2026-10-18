package com.scrooge.crm.usermanagement.infrastructure.secretsmanager;

import com.scrooge.crm.usermanagement.domain.user.NewUser;
import com.scrooge.crm.usermanagement.domain.user.Role;
import com.scrooge.crm.usermanagement.domain.user.StaffSeedPort;
import com.scrooge.crm.usermanagement.domain.user.UserName;
import com.scrooge.crm.usermanagement.infrastructure.config.StaffSeedProperties;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.secretsmanager.SecretsManagerClient;
import software.amazon.awssdk.services.secretsmanager.model.GetSecretValueRequest;

/**
 * Reads the staff to seed from a plain-text secret, one account per line:
 * {@code email, ROLE} or {@code email, ROLE, First Last}. ROLE is AGENT or ADMIN. Blank lines and
 * lines starting with # are ignored; an invalid line is skipped and reported by number, never by
 * content. A missing or unset secret means nothing to seed and never fails bootstrap.
 */
@Component
public class SecretsManagerStaffSeedAdapter implements StaffSeedPort {

    private static final Logger log = LoggerFactory.getLogger(SecretsManagerStaffSeedAdapter.class);

    private final SecretsManagerClient secrets;
    private final String secretId;

    public SecretsManagerStaffSeedAdapter(SecretsManagerClient secrets, StaffSeedProperties properties) {
        this.secrets = secrets;
        this.secretId = properties.secretId();
    }

    @Override
    public List<NewUser> staff() {
        if (secretId == null || secretId.isBlank()) {
            return List.of();
        }
        String value;
        try {
            value = secrets.getSecretValue(GetSecretValueRequest.builder().secretId(secretId).build()).secretString();
        } catch (SdkException e) {
            log.warn("Staff seed secret could not be read; no staff will be seeded ({})", e.getClass().getSimpleName());
            return List.of();
        }
        return parse(value);
    }

    static List<NewUser> parse(String value) {
        if (value == null) {
            return List.of();
        }
        Map<String, NewUser> unique = new LinkedHashMap<>();
        String[] lines = value.split("\\R");
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].strip();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            try {
                NewUser entry = entry(line);
                unique.putIfAbsent(entry.email().toLowerCase(Locale.ROOT), entry);
            } catch (IllegalArgumentException e) {
                log.warn("Staff seed line {} skipped: {}", i + 1, e.getMessage());
            }
        }
        return new ArrayList<>(unique.values());
    }

    private static NewUser entry(String line) {
        String[] parts = line.split(",", 3);
        if (parts.length < 2) {
            throw new IllegalArgumentException("expected 'email, ROLE'");
        }
        String email = parts[0].strip();
        if (!email.matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+")) {
            throw new IllegalArgumentException("not an email address");
        }
        Role role;
        try {
            role = Role.valueOf(parts[1].strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("role must be AGENT or ADMIN");
        }
        if (!role.isAssignable()) {
            throw new IllegalArgumentException("role must be AGENT or ADMIN; roots come from the root list");
        }
        return new NewUser(name(email, role, parts.length == 3 ? parts[2].strip() : ""), email, role);
    }

    /** "First Last" if given; otherwise the email's name part and the role, e.g. "demo.user+agent Agent". */
    private static UserName name(String email, Role role, String given) {
        if (!given.isEmpty()) {
            int space = given.lastIndexOf(' ');
            return space > 0
                    ? new UserName(clip(given.substring(0, space).strip()), clip(given.substring(space + 1).strip()))
                    : new UserName(clip(given), role == Role.ADMIN ? "Admin" : "Agent");
        }
        return new UserName(clip(email.substring(0, email.indexOf('@'))), role == Role.ADMIN ? "Admin" : "Agent");
    }

    private static String clip(String value) {
        return value.length() > UserName.MAX_LENGTH ? value.substring(0, UserName.MAX_LENGTH) : value;
    }
}
