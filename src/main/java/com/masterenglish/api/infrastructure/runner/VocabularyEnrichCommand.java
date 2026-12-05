package com.masterenglish.api.infrastructure.runner;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.masterenglish.api.MasterenglishApiApplication;
import com.masterenglish.api.modules.content.service.VocabularyEnrichmentService;
import com.masterenglish.api.modules.content.service.VocabularyEnrichmentService.RunReport;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.MapPropertySource;

/**
 * Lệnh CLI một lần để kiểm tra (dry-run) và bổ sung IPA, giải thích tiếng Anh, audio cho từ vựng.
 */
public final class VocabularyEnrichCommand {
    private VocabularyEnrichCommand() {}

    public static void run(String[] args) {
        var application = new SpringApplication(MasterenglishApiApplication.class);
        application.addInitializers(
                context -> {
                    var env = context.getEnvironment();
                    // Không mở cổng HTTP API khi chạy tác vụ dòng lệnh.
                    env.getPropertySources()
                            .addFirst(
                                    new MapPropertySource(
                                            "vocabEnrichListener",
                                            Map.of(
                                                    "server.address",
                                                    "127.0.0.1",
                                                    "server.port",
                                                    "0")));
                    requireProp(env.getProperty("app.vocabulary.enrich.manifest"), "manifest");
                });

        try (var context = application.run(args)) {
            var env = context.getEnvironment();
            String mode = env.getProperty("app.vocabulary.enrich.mode", "dry-run");
            Path manifest = Path.of(env.getRequiredProperty("app.vocabulary.enrich.manifest"));
            String reportPath = env.getProperty("app.vocabulary.enrich.report-out");

            VocabularyEnrichmentService service =
                    context.getBean(VocabularyEnrichmentService.class);
            RunReport report;
            if ("dry-run".equalsIgnoreCase(mode)) {
                report = service.dryRun(manifest);
            } else if ("apply".equalsIgnoreCase(mode)) {
                String actor = env.getProperty("app.vocabulary.enrich.actor-email");
                if (actor == null || actor.isBlank()) {
                    throw new IllegalArgumentException(
                            "Apply mode requires --app.vocabulary.enrich.actor-email=<EMAIL>.");
                }
                String reviewer = env.getProperty("app.vocabulary.enrich.reviewer-email");
                report = service.apply(manifest, actor, reviewer);
            } else {
                throw new IllegalArgumentException(
                        "Unsupported enrich mode: " + mode + " (use dry-run or apply)");
            }

            if (reportPath != null && !reportPath.isBlank()) {
                Path out = Path.of(reportPath);
                if (out.getParent() != null) {
                    Files.createDirectories(out.getParent());
                }
                ObjectMapper mapper = context.getBean(ObjectMapper.class);
                Files.writeString(
                        out, mapper.writerWithDefaultPrettyPrinter().writeValueAsString(report));
            }

            System.out.printf(
                    "VOCAB_ENRICH_OK mode=%s db=%s bucket=%s namespace=%s total=%d"
                            + " action=%d complete=%d issues=%d%n",
                    report.mode(),
                    report.targetDb(),
                    report.targetBucket(),
                    report.namespace(),
                    report.totalEntries(),
                    report.actionCount(),
                    report.alreadyCompleteCount(),
                    report.issueCount());

            if (report.issueCount() > 0 && "apply".equalsIgnoreCase(mode)) {
                System.exit(2);
            }
        } catch (IOException ex) {
            throw new java.io.UncheckedIOException("Cannot process enrichment manifest.", ex);
        }
    }

    private static void requireProp(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(
                    "Missing required property: --app.vocabulary.enrich." + name);
        }
    }
}
