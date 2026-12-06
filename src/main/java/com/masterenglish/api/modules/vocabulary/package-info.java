@org.springframework.modulith.ApplicationModule(
        id = "vocabulary",
        displayName = "Vocabulary Catalog & Flashcards",
        allowedDependencies = {
            "common::events",
            "common::api",
            "common::entity",
            "common::error",
            "common::security",
            "common::scheduling",
            "common::pagination",
            "common::validation"
        })
package com.masterenglish.api.modules.vocabulary;
