package com.masterenglish.api.modules.results.service.impl;

import java.time.Duration;

final class ResultsLimits {

    // shortcut: hằng trong code, chuyển sang system_settings khi M09 có màn hình cấu hình
    static final int MAX_OPEN_ATTEMPTS = 5;
    static final Duration ABANDON_AFTER = Duration.ofDays(7);

    private ResultsLimits() {}
}
