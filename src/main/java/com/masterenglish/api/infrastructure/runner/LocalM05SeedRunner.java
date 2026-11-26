package com.masterenglish.api.infrastructure.runner;

import org.flywaydb.core.Flyway;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** Explicit local fixture loading only (brief T1 §4.7). Never enabled by production startup. */
@Component
@Profile("local")
@ConditionalOnProperty(name = "app.m05.seed", havingValue = "true")
public class LocalM05SeedRunner implements ApplicationRunner {
    static final String LOCATION = "classpath:db/seed/m05";
    static final String HISTORY_TABLE = "flyway_m05_seed_history";

    private final Flyway flyway;

    public LocalM05SeedRunner(Flyway flyway) {
        this.flyway = flyway;
    }

    @Override
    public void run(ApplicationArguments arguments) {
        seedFlyway(flyway).migrate();
    }

    /** Shared with tests so local and test seeding run the same script the same way. */
    public static Flyway seedFlyway(Flyway base) {
        return Flyway.configure()
                .configuration(base.getConfiguration())
                .locations(LOCATION)
                .table(HISTORY_TABLE)
                .baselineOnMigrate(true)
                .baselineVersion("0")
                .load();
    }
}
