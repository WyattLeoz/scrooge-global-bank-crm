package com.scrooge.crm.clientmanagement.api.dto;

import com.scrooge.crm.clientmanagement.domain.client.Client;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

@Schema(description = "Client profile details")
public record ClientResponse(
    @Schema(description = "Unique client identifier", example = "f47ac10b-58cc-4372-a567-0e02b2c3d479")
    UUID clientId,

    @Schema(description = "Hosting legal entity identifier", example = "SG-TEST-ENTITY")
    String legalEntityId,

    @Schema(description = "Owning agent user identifier", example = "8d6648bb-8a15-4b44-9a82-ca5f8d34beb1")
    String owningAgentId,

    @Schema(description = "Client first name", example = "Jane")
    String firstName,

    @Schema(description = "Client last name", example = "Tan")
    String lastName,

    @Schema(description = "Client date of birth", example = "1990-01-15")
    LocalDate dateOfBirth,

    @Schema(description = "Client gender", example = "Female")
    String gender,

    @Schema(description = "Client normalized email address", example = "jane.tan@example.com")
    String email,

    @Schema(description = "Client canonical phone number", example = "+6581234567")
    String phoneNumber,

    @Schema(description = "Residential street address", example = "10 Marina Boulevard, Tower 2")
    String address,

    @Schema(description = "City of residence", example = "Singapore")
    String city,

    @Schema(description = "State of residence", example = "Singapore")
    String state,

    @Schema(description = "Country of residence", example = "Singapore")
    String country,

    @Schema(description = "Postal code", example = "018983")
    String postalCode,

    @Schema(description = "The client's NRIC/FIN masked to its last three digits and check letter; null when none "
        + "is recorded. The full value is never returned.", example = "*****567D", nullable = true)
    String nricMasked,

    @Schema(description = "Lifecycle state (INACTIVE, ACTIVE, DELETED)", example = "INACTIVE")
    String lifecycle,

    @Schema(description = "Verification status (UNVERIFIED, APPROVED)", example = "UNVERIFIED")
    String verificationStatus,

    @Schema(description = "Optimistic locking record version", example = "0")
    long recordVersion,

    @Schema(description = "Profile version covered by current approval; absent for unverified clients")
    Long verifiedProfileVersion,

    @Schema(description = "Record creation timestamp in UTC", example = "2026-09-18T10:00:00Z")
    Instant createdAt,

    @Schema(description = "Record last update timestamp in UTC", example = "2026-09-18T10:00:00Z")
    Instant updatedAt
) {

    public static ClientResponse from(Client client) {
        return new ClientResponse(
            client.clientId().value(),
            client.legalEntityId(),
            client.owningAgentId(),
            client.firstName(),
            client.lastName(),
            client.dateOfBirth(),
            client.gender().externalValue(),
            client.emailNormalized(),
            client.phoneCanonical(),
            client.address(),
            client.city(),
            client.state(),
            client.country(),
            client.postalCode(),
            client.nricMasked(),
            client.lifecycle().name(),
            client.verificationStatus().name(),
            client.recordVersion(),
            client.verifiedProfileVersion(),
            client.createdAt(),
            client.updatedAt()
        );
    }
}
