@org.springframework.modulith.ApplicationModule(
        id = "learning",
        displayName = "Learning & Spaced Repetition (SRS)",
        allowedDependencies = {
            "common::events",
            "common::api",
            "common::entity",
            "common::error",
            "common::security",
            "common::pagination",
            "common::time",
            "common::storage",
            "common::validation"
        })
package com.masterenglish.api.modules.learning;
