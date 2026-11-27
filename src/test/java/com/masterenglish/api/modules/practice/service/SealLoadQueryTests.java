package com.masterenglish.api.modules.practice.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.masterenglish.api.TestcontainersConfiguration;
import com.masterenglish.api.common.events.PracticeEvents;
import com.masterenglish.api.common.events.PracticeEvents.PracticeSetSeal;
import com.masterenglish.api.common.events.PracticeEvents.SealSource;
import com.masterenglish.api.infrastructure.runner.LocalM05SeedRunner;
import com.masterenglish.api.modules.practice.repository.QuestionRepository;
import jakarta.persistence.EntityManagerFactory;
import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.transaction.support.TransactionTemplate;

@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = "spring.jpa.properties.hibernate.generate_statistics=true")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class SealLoadQueryTests {

    static final UUID S01 = UUID.fromString("e5000000-0030-4000-8000-000000000001");
    static final UUID Q01 = UUID.fromString("e5000000-0010-4000-8000-000000000001");
    static final UUID G01 = UUID.fromString("e5000000-0020-4000-8000-000000000001");

    @Autowired private Flyway flyway;
    @Autowired private QuestionRepository questionRepository;
    @Autowired private PracticeEvents practiceEvents;
    @Autowired private TransactionTemplate txTemplate;
    @Autowired private EntityManagerFactory entityManagerFactory;

    @BeforeEach
    void seed() {
        LocalM05SeedRunner.seedFlyway(flyway).migrate();
    }

    @Test
    void forShareWithScalarSubqueriesRuns() {
        var rows =
                txTemplate.execute(
                        status -> questionRepository.findSealQuestions(List.of(Q01), List.of(G01)));
        assertThat(rows).hasSize(4); // Q01 + 3 questions of G01
        assertThat(rows).allSatisfy(r -> assertThat(r.getOptionsJson()).isNotBlank());
    }

    @Test
    void fullSeedSetLoadsInFiveStatements() {
        Statistics stats = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        stats.setStatisticsEnabled(true);
        stats.clear();

        SealSource source =
                txTemplate.execute(
                        status ->
                                practiceEvents.prepareSeal(
                                        UUID.randomUUID(), new PracticeSetSeal(S01)));

        long statementCount = stats.getPrepareStatementCount();
        assertThat(source).isNotNull();
        assertThat(source.questions()).hasSize(24);
        assertThat(source.groups()).hasSize(5);
        assertThat(statementCount).isLessThanOrEqualTo(5L);
    }
}
