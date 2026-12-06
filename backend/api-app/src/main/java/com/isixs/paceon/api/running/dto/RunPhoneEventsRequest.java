package com.isixs.paceon.api.running.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;

import java.util.List;

public record RunPhoneEventsRequest(
        @NotEmpty
        List<@Valid PhoneEventRequest> events
) {
}
