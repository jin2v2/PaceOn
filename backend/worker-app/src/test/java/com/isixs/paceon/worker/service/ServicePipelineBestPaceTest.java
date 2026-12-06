package com.isixs.paceon.worker.service;

import com.fasterxml.jackson.databind.node.DoubleNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ServicePipelineBestPaceTest {
    private ObjectNode reportWithPace(double pace) {
        ObjectNode report = JsonNodeFactory.instance.objectNode();
        report.putObject("best_km_split").set("pace_sec_km", DoubleNode.valueOf(pace));
        return report;
    }

    @Test
    void roundsPositivePaceHalfUpForRankingStorage() {
        assertThat(ServicePipeline.best1KmPace(reportWithPace(299.0))).isEqualTo(299);
        assertThat(ServicePipeline.best1KmPace(reportWithPace(299.4))).isEqualTo(299);
        assertThat(ServicePipeline.best1KmPace(reportWithPace(299.5))).isEqualTo(300);
        assertThat(ServicePipeline.best1KmPace(reportWithPace(299.6))).isEqualTo(300);
    }

    @Test
    void nullOrMissingBestSplitMapsToNull() {
        ObjectNode report = JsonNodeFactory.instance.objectNode();
        report.putNull("best_km_split");
        assertThat(ServicePipeline.best1KmPace(report)).isNull();
        assertThat(ServicePipeline.best1KmPace(JsonNodeFactory.instance.objectNode())).isNull();
    }

    @Test
    void rejectsInvalidBestSplitPace() {
        assertThatThrownBy(() -> ServicePipeline.best1KmPace(reportWithPace(0)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ServicePipeline.best1KmPace(reportWithPace(-1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ServicePipeline.best1KmPace(reportWithPace(Double.NaN)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ServicePipeline.best1KmPace(reportWithPace(Double.POSITIVE_INFINITY)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
