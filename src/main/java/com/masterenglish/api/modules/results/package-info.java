@org.springframework.modulith.ApplicationModule(
        id = "results",
        displayName = "Results (attempts, snapshots, grading)",
        allowedDependencies = {
            "common::events",
            "common::error",
            "common::security",
            "common::api",
            "common::pagination"
        })
package com.masterenglish.api.modules.results;
