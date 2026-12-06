package com.isixs.paceon.domain.running.repository;

import java.util.Optional;

public interface PrescriptionReader {

    Optional<Integer> findOwnerUserId(Long prescriptionId);
}
