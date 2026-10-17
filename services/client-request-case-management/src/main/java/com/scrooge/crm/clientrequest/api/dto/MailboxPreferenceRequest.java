package com.scrooge.crm.clientrequest.api.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;

public record MailboxPreferenceRequest(
    @Min(1) @Max(90) int lookbackDays,
    @Size(max = 100) String label,
    boolean skipPromotionsAndSocial,
    boolean attachmentsOnly,
    @Size(max = 500) String keywords
) {
}
