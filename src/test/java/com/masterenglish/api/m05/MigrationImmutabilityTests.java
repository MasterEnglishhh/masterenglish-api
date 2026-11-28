package com.masterenglish.api.m05;

import static org.assertj.core.api.Assertions.assertThat;

import com.masterenglish.api.TestcontainersConfiguration;
import java.util.LinkedHashMap;
import java.util.Map;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/** Locks Flyway checksums of all 16 origin/main merged migrations (V1..V13, V16, V17). */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class MigrationImmutabilityTests {

    private static final Map<String, Integer> EXPECTED_ORIGIN_MAIN_CHECKSUMS =
            Map.ofEntries(
                    Map.entry("1", 984502526),
                    Map.entry("2", -1798516304),
                    Map.entry("3", 1011714676),
                    Map.entry("4", -544588280),
                    Map.entry("5", 1738293674),
                    Map.entry("6", 2146216278),
                    Map.entry("7", 14964820),
                    Map.entry("8", 51971993),
                    Map.entry("8.1", -1297678922),
                    Map.entry("9", 1759541553),
                    Map.entry("10", -1608114649),
                    Map.entry("11", 264509334),
                    Map.entry("12", -490787706),
                    Map.entry("13", 322550281),
                    Map.entry("16", -1129999567),
                    Map.entry("17", -682321844));

    @Autowired private Flyway flyway;

    @Test
    void mergedMigrationsKeepTheirChecksums() {
        Map<String, Integer> actual = new LinkedHashMap<>();
        for (MigrationInfo info : flyway.info().all()) {
            if (info.getVersion() != null) {
                actual.put(info.getVersion().getVersion(), info.getChecksum());
            }
        }
        assertThat(actual.keySet()).containsAll(EXPECTED_ORIGIN_MAIN_CHECKSUMS.keySet());
        for (var entry : EXPECTED_ORIGIN_MAIN_CHECKSUMS.entrySet()) {
            String ver = entry.getKey();
            assertThat(actual.get(ver))
                    .as(
                            "Migration %s checksum mismatch (actual=%s, all=%s)",
                            ver, actual.get(ver), actual)
                    .isEqualTo(entry.getValue());
        }
    }
}
