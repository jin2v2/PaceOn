package com.isixs.paceon.domain.running.type;

public enum RunType {
    TEST_EASY20,
    TEST_6MIN,
    TEST_12MIN,
    DAILY,
    RETEST_12MIN;

    public boolean isTestRun() {
        return this != DAILY;
    }
}
