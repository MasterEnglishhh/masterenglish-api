@org.springframework.modulith.ApplicationModule(
        id = "identity",
        displayName = "Identity and account",
        allowedDependencies = {
            "common::entity",
            "common::error",
            "common::security",
            "common::api",
            "common::events",
            "common::validation"
        })
package com.masterenglish.api.modules.identity;
