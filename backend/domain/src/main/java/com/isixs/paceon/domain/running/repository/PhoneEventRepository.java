package com.isixs.paceon.domain.running.repository;

import com.isixs.paceon.domain.running.entity.PhoneEvent;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface PhoneEventRepository extends JpaRepository<PhoneEvent, Long> {

    List<PhoneEvent> findAllByRunSessionId(Long runSessionId);
}
