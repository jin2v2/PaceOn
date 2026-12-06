package com.isixs.paceon.domain.runnerstate.repository;

import com.isixs.paceon.domain.runnerstate.entity.RunnerStateCurrent;
import org.springframework.data.jpa.repository.JpaRepository;

public interface RunnerStateCurrentRepository extends JpaRepository<RunnerStateCurrent, Integer> {
}
