package com.isixs.paceon.api.badge.service;

public class BadgeAwardNotReadyException extends RuntimeException {

    public BadgeAwardNotReadyException(String message) {
        super(message);
    }
}
