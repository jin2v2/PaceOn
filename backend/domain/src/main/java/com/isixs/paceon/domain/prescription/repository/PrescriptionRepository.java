package com.isixs.paceon.domain.prescription.repository;

import com.isixs.paceon.domain.prescription.entity.Prescription;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface PrescriptionRepository extends JpaRepository<Prescription, Long> {
    Optional<Prescription> findByIdAndUserId(Long id, Integer userId);

    Optional<Prescription> findByUserIdAndIdempotencyKeyHash(Integer userId, String idempotencyKeyHash);
}
