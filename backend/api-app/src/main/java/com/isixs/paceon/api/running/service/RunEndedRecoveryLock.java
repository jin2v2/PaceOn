package com.isixs.paceon.api.running.service;

@FunctionalInterface
public interface RunEndedRecoveryLock {

    boolean executeWithLock(Runnable action);
}
