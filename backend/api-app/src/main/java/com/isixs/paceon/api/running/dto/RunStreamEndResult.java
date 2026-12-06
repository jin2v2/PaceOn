package com.isixs.paceon.api.running.dto;

public record RunStreamEndResult(
        RunStreamEndData data,
        boolean repeatedDeclaration
) {
}
