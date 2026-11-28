package com.masterenglish.api.common.error;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Profile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

class GlobalErrorDetailsTests {

    private MockMvc mvc;

    @BeforeEach
    void setup() {
        mvc =
                MockMvcBuilders.standaloneSetup(new ProbeController())
                        .setControllerAdvice(new GlobalExceptionHandler())
                        .addFilters(new RequestIdFilter())
                        .build();
    }

    @Test
    void nullUuidSerializesAsJsonNull() throws Exception {
        mvc.perform(get("/r8-test/version-conflict"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"))
                .andExpect(jsonPath("$.currentVersion").value(2))
                .andExpect(jsonPath("$.currentSelectedOptionId").value(nullValue()))
                .andExpect(content().string(containsString("\"currentSelectedOptionId\":null")));
    }

    @Profile("base-unit-fixture")
    @RestController
    static class ProbeController {
        @GetMapping("/r8-test/version-conflict")
        String versionConflict() {
            Map<String, Object> details = new HashMap<>();
            details.put("currentVersion", 2);
            details.put("currentSelectedOptionId", null);
            throw new BusinessException(ErrorCode.VERSION_CONFLICT, "Version mismatch.", details);
        }
    }
}
