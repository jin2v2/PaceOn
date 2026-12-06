package com.isixs.paceon.api.report.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;
import java.util.Objects;

public record RunListData(
        List<RunListItem> items,

        @JsonProperty("next_cursor")
        String nextCursor
) {
    public RunListData {
        items = List.copyOf(Objects.requireNonNull(items));
    }
}
