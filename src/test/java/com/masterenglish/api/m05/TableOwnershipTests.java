package com.masterenglish.api.m05;

import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Enforces single-module table ownership and event-contract communication (T7 §3.M1). */
class TableOwnershipTests {

    private static final JavaClasses MODULES =
            new ClassFileImporter()
                    .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                    .importPackages("com.masterenglish.api.modules");

    private static final Map<String, String> EXPECTED_M05_OWNERS =
            Map.ofEntries(
                    Map.entry("media_assets", "content"),
                    Map.entry("content_items", "content"),
                    Map.entry("content_revisions", "content"),
                    Map.entry("content_sources", "content"),
                    Map.entry("content_source_links", "content"),
                    Map.entry("revision_dependencies", "content"),
                    Map.entry("revision_media_refs", "content"),
                    Map.entry("audit_logs", "content"),
                    Map.entry("questions", "practice"),
                    Map.entry("question_options", "practice"),
                    Map.entry("question_topics", "practice"),
                    Map.entry("question_groups", "practice"),
                    Map.entry("group_materials", "practice"),
                    Map.entry("question_materials", "practice"),
                    Map.entry("practice_sets", "practice"),
                    Map.entry("set_items", "practice"),
                    Map.entry("question_words", "practice"),
                    Map.entry("attempts", "results"),
                    Map.entry("mistake_records", "learning"),
                    Map.entry("lesson_progress", "learning"),
                    Map.entry("user_word_progress", "learning"),
                    Map.entry("word_reviews", "learning"),
                    Map.entry("user_saved_words", "learning"),
                    Map.entry("study_sessions", "learning"));

    @Test
    void everyTableHasOneOwner() {
        Map<String, String> discoveredOwners = new LinkedHashMap<>();
        for (JavaClass type : MODULES) {
            if (!type.isAnnotatedWith(Entity.class)) {
                continue;
            }
            String module = moduleName(type.getPackageName());
            String tableName = tableName(type);
            String previous = discoveredOwners.putIfAbsent(tableName, module);
            assertThat(previous)
                    .as(
                            "Table '%s' must belong to a single module (class %s)",
                            tableName, type.getFullName())
                    .isNull();
        }
        for (var entry : EXPECTED_M05_OWNERS.entrySet()) {
            assertThat(discoveredOwners.get(entry.getKey()))
                    .as(
                            "Expected table '%s' to be owned by module '%s'",
                            entry.getKey(), entry.getValue())
                    .isEqualTo(entry.getValue());
        }
        discoveredOwners.forEach(
                (k, owner) -> {
                    if (k.startsWith("attempt_")) {
                        assertThat(owner).isEqualTo("results");
                    }
                });
    }

    @Test
    void syncCrossModuleCallsUseCommonEvents() {
        slices().matching("com.masterenglish.api.modules.(*)..")
                .should()
                .notDependOnEachOther()
                .as(
                        "Business modules must communicate via common.events, never directly across module packages")
                .check(MODULES);
    }

    private static String moduleName(String packageName) {
        String prefix = "com.masterenglish.api.modules.";
        String rest = packageName.substring(prefix.length());
        int dot = rest.indexOf('.');
        return dot >= 0 ? rest.substring(0, dot) : rest;
    }

    private static String tableName(JavaClass type) {
        if (type.isAnnotatedWith(Table.class)) {
            String explicit = type.getAnnotationOfType(Table.class).name();
            if (explicit != null && !explicit.isBlank()) {
                return explicit;
            }
        }
        return type.getSimpleName().toLowerCase();
    }
}
