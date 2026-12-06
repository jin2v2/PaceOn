package com.isixs.paceon.api.prescription.controller;

import com.isixs.paceon.api.common.auth.CurrentUserProvider;
import com.isixs.paceon.api.prescription.dto.PrescriptionCreateRequest;
import com.isixs.paceon.api.prescription.dto.PrescriptionData;
import com.isixs.paceon.api.prescription.dto.PrescriptionResponseEnvelope;
import com.isixs.paceon.api.prescription.service.PrescriptionCreationService;
import com.isixs.paceon.api.prescription.service.PrescriptionQueryService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/prescriptions")
public class PrescriptionController {

    private final PrescriptionCreationService creationService;
    private final PrescriptionQueryService queryService;
    private final CurrentUserProvider currentUserProvider;

    public PrescriptionController(
            PrescriptionCreationService creationService,
            PrescriptionQueryService queryService,
            CurrentUserProvider currentUserProvider
    ) {
        this.creationService = creationService;
        this.queryService = queryService;
        this.currentUserProvider = currentUserProvider;
    }

    @PostMapping
    public ResponseEntity<PrescriptionResponseEnvelope> create(
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody PrescriptionCreateRequest request
    ) {
        Integer userId = currentUserProvider.currentUserId();
        PrescriptionData data = creationService.create(userId, idempotencyKey, request);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(new PrescriptionResponseEnvelope(data));
    }

    @GetMapping("/{prescription_id}")
    public ResponseEntity<PrescriptionResponseEnvelope> get(
            @PathVariable("prescription_id") Long prescriptionId
    ) {
        Integer userId = currentUserProvider.currentUserId();
        PrescriptionData data = queryService.get(userId, prescriptionId);
        return ResponseEntity.ok(new PrescriptionResponseEnvelope(data));
    }
}
