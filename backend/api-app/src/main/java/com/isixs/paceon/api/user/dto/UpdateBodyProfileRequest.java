package com.isixs.paceon.api.user.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.HashSet;
import java.util.Set;

public final class UpdateBodyProfileRequest {
    private JsonNode birthYear;
    private JsonNode heightCm;
    private JsonNode weightKg;
    private final Set<String> unknownProperties = new HashSet<>();

    public UpdateBodyProfileRequest() {
    }

    public UpdateBodyProfileRequest(JsonNode birthYear, JsonNode heightCm, JsonNode weightKg) {
        this.birthYear = birthYear;
        this.heightCm = heightCm;
        this.weightKg = weightKg;
    }

    @JsonProperty("birth_year")
    public void setBirthYear(JsonNode birthYear) {
        this.birthYear = birthYear;
    }

    @JsonProperty("height_cm")
    public void setHeightCm(JsonNode heightCm) {
        this.heightCm = heightCm;
    }

    @JsonProperty("weight_kg")
    public void setWeightKg(JsonNode weightKg) {
        this.weightKg = weightKg;
    }

    @JsonAnySetter
    public void captureUnknownProperty(String name, JsonNode value) {
        unknownProperties.add(name);
    }

    public JsonNode birthYear() {
        return birthYear;
    }

    public JsonNode heightCm() {
        return heightCm;
    }

    public JsonNode weightKg() {
        return weightKg;
    }

    public boolean hasUnknownProperties() {
        return !unknownProperties.isEmpty();
    }
}
