package com.masterenglish.api;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModules;

class ArchitectureTests {

    @Test
    void discoversBusinessModulesAndEnforcesTheirBoundaries() {
        ApplicationModules modules = ApplicationModules.of(MasterenglishApiApplication.class);
        assertThat(modules.getModuleByName("identity")).isPresent();
        assertThat(modules.getModuleByName("common")).isPresent();
        assertThat(modules.getModuleByName("content")).isPresent();
        assertThat(modules.getModuleByName("vocabulary")).isPresent();
        assertThat(modules.getModuleByName("learning")).isPresent();
        assertThat(modules.getModuleByName("grammar")).isPresent();
        assertThat(modules.getModuleByName("practice")).isPresent();
        assertThat(modules.getModuleByName("results")).isPresent();
        assertThat(modules.getModuleByName("notifications")).isPresent();
        assertThat(modules.getModuleByName("dashboard")).isPresent();
        assertThat(modules.getModuleByName("admin")).isPresent();
        assertThat(modules.getModuleByName("aitutor")).isPresent();
        assertThat(modules.getModuleByName("modules")).isEmpty();

        var learning = modules.getModuleByName("learning").orElseThrow();
        assertThat(learning.getDirectDependencies(modules).containsModuleNamed("results"))
                .as(
                        "learning must consume ResultsEvents asynchronously rather than depending directly on results")
                .isFalse();

        modules.verify();
    }
}
