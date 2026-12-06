package com.isixs.paceon.api.badge.service;

record BadgeEvaluation(long currentValue, long targetValue) {

    boolean earned() {
        return currentValue >= targetValue;
    }
}
