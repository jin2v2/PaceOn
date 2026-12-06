package com.isixs.paceon.api.ranking.controller;

import com.isixs.paceon.api.common.response.ApiResponse;
import com.isixs.paceon.api.ranking.dto.RankingMetric;
import com.isixs.paceon.api.ranking.dto.WeeklyRankingResponse;
import com.isixs.paceon.api.ranking.service.WeeklyRankingService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/rankings")
public class RankingController {
    private final WeeklyRankingService rankings;

    public RankingController(WeeklyRankingService rankings) {
        this.rankings = rankings;
    }

    @GetMapping("/weekly/current")
    public ApiResponse<WeeklyRankingResponse> current(
            @RequestParam(name = "metric", defaultValue = "DISTANCE") RankingMetric metric,
            @RequestParam(name = "tier", required = false) Integer tier) {
        return new ApiResponse<>(rankings.getCurrent(metric, tier));
    }
}
