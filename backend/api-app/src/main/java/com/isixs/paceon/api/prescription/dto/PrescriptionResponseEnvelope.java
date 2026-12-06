package com.isixs.paceon.api.prescription.dto;

import java.util.Objects;

public record PrescriptionResponseEnvelope(PrescriptionData data) {
    public PrescriptionResponseEnvelope {
        Objects.requireNonNull(data);
    }
}
