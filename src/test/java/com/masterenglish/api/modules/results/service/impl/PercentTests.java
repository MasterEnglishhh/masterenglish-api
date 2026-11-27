package com.masterenglish.api.modules.results.service.impl;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class PercentTests {

    @Test
    void halfUpLikeV13() {
        assertThat(AttemptGradingEngine.percent(2, 3)).isEqualTo(67);
        assertThat(AttemptGradingEngine.percent(1, 8)).isEqualTo(13);
        assertThat(AttemptGradingEngine.percent(17, 24)).isEqualTo(71);
        assertThat(AttemptGradingEngine.percent(0, 0)).isEqualTo(0);
    }
}
