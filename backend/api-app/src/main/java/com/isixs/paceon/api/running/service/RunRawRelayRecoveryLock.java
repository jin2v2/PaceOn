package com.isixs.paceon.api.running.service;

@FunctionalInterface
public interface RunRawRelayRecoveryLock {

    boolean executeWithLock(Runnable action);
}
