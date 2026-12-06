package com.isixs.paceon.api.prescription.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.isixs.paceon.domain.prescription.type.Zone;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

public record PrescriptionCreateRequest(
        @NotNull
        @JsonProperty("requested_zone")
        Zone requestedZone,

        @NotNull
        @Min(1)
        @Max(240)
        @JsonProperty("available_min")
        Integer availableMin
) {
}
