package com.isixs.paceon.api.prescription.repository;

import com.isixs.paceon.domain.prescription.entity.Prescription;
import com.isixs.paceon.domain.prescription.repository.PrescriptionRepository;
import com.isixs.paceon.domain.prescription.type.Zone;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.dao.DataIntegrityViolationException;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DataJpaTest
class PrescriptionRepositoryTest {

    private static final String KEY_HASH = "a".repeat(64);
    private static final String FINGERPRINT = "b".repeat(64);

    @Autowired PrescriptionRepository prescriptions;

    @Test
    void findsPrescriptionByUserAndHashedIdempotencyKey() {
        Prescription saved = prescriptions.saveAndFlush(prescription(7, KEY_HASH, FINGERPRINT));

        assertThat(prescriptions.findByUserIdAndIdempotencyKeyHash(7, KEY_HASH))
                .contains(saved);
    }

    @Test
    void uniqueIndexRejectsDuplicateKeyForSameUser() {
        prescriptions.saveAndFlush(prescription(7, KEY_HASH, FINGERPRINT));

        assertThatThrownBy(() -> prescriptions.saveAndFlush(
                prescription(7, KEY_HASH, FINGERPRINT)
        )).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void missingIdempotencyKeyAllowsMultiplePrescriptions() {
        prescriptions.saveAndFlush(prescription(7, null, null));
        prescriptions.saveAndFlush(prescription(7, null, null));

        assertThat(prescriptions.count()).isEqualTo(2);
    }

    private Prescription prescription(Integer userId, String keyHash, String fingerprint) {
        return Prescription.create(
                userId,
                Zone.Z2,
                Zone.Z2,
                (short) 40,
                6200,
                false,
                List.of(),
                keyHash,
                fingerprint,
                Instant.parse("2026-09-22T00:00:00Z")
        );
    }
}
