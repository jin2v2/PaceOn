package com.isixs.paceon.domain.running.repository;

public interface RunResultReader {

    boolean existsByRunSessionId(Long runSessionId);
}
