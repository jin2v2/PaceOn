package com.isixs.paceon.api.prescription.service;

class DuplicatePrescriptionRequestException extends RuntimeException {
    DuplicatePrescriptionRequestException(Throwable cause) {
        super(cause);
    }
}
