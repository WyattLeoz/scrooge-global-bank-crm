package com.scrooge.crm.clientmanagement.api.dto;

import com.scrooge.crm.clientmanagement.domain.client.UpdateClientCommand;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.UUID;

@Schema(description = "Client profile update payload")
public record UpdateClientRequest(
    @Schema(description = "Optimistic locking record version", example = "0")
    Long recordVersion,

    @Schema(description = "Alias for recordVersion", example = "0")
    Long expectedVersion,

    @Schema(description = "Alias for recordVersion", example = "0")
    Long profileVersion,

    @Schema(description = "Client first name", example = "Jane")
    @NotBlank(message = "firstName is required")
    @Size(min = 2, max = 50, message = "firstName must contain between 2 and 50 characters")
    String firstName,

    @Schema(description = "Client last name", example = "Tan")
    @NotBlank(message = "lastName is required")
    @Size(min = 2, max = 50, message = "lastName must contain between 2 and 50 characters")
    String lastName,

    @Schema(description = "Client date of birth (age 18 to 100)", example = "1990-01-15")
    @NotNull(message = "dateOfBirth is required")
    LocalDate dateOfBirth,

    @Schema(description = "Client gender (Male, Female, Non-binary, prefer not to say)", example = "Female")
    @NotBlank(message = "gender is required")
    String gender,

    @Schema(description = "Client email address", example = "jane.tan@example.com")
    @NotBlank(message = "email is required")
    String email,

    @Schema(description = "Client phone number: + and 10 to 15 digits, no spaces or separators", example = "+6581234567", pattern = "^\\+\\d{10,15}$")
    @NotBlank(message = "phoneNumber is required")
    String phoneNumber,

    @Schema(description = "Residential street address", example = "10 Marina Boulevard, Tower 2")
    @NotBlank(message = "address is required")
    @Size(min = 5, max = 100, message = "address must contain between 5 and 100 characters")
    String address,

    @Schema(description = "City of residence", example = "Singapore")
    @NotBlank(message = "city is required")
    @Size(min = 2, max = 50, message = "city must contain between 2 and 50 characters")
    String city,

    @Schema(description = "State of residence", example = "Singapore")
    @NotBlank(message = "state is required")
    @Size(min = 2, max = 50, message = "state must contain between 2 and 50 characters")
    String state,

    @Schema(description = "Country of residence", example = "Singapore")
    @NotBlank(message = "country is required")
    @Size(min = 2, max = 50, message = "country must contain between 2 and 50 characters")
    String country,

    @Schema(description = "Postal code", example = "018983")
    @NotBlank(message = "postalCode is required")
    @Size(min = 4, max = 10, message = "postalCode must contain between 4 and 10 characters")
    String postalCode,

    @Schema(description = "A new Singapore NRIC or FIN with a valid check letter; absent or null leaves the "
        + "recorded one unchanged. Never returned: responses carry nricMasked only.", example = "S1234567D")
    @Size(max = 20, message = "nric must be a valid NRIC or FIN")
    String nric
) {

    @Override
    public String toString() {
        return "UpdateClientRequest[<redacted>]";
    }

    public Long resolvedVersion() {
        if (recordVersion != null) {
            return recordVersion;
        }
        if (expectedVersion != null) {
            return expectedVersion;
        }
        return profileVersion;
    }

    public UpdateClientCommand toCommand(UUID clientId) {
        return new UpdateClientCommand(
            clientId,
            resolvedVersion(),
            firstName,
            lastName,
            dateOfBirth,
            gender,
            email,
            phoneNumber,
            address,
            city,
            state,
            country,
            postalCode,
            nric
        );
    }
}
