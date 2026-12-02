package com.masterenglish.api.m05;

import static org.assertj.core.api.Assertions.assertThat;

import com.masterenglish.api.common.events.PracticeEvents;
import com.masterenglish.api.common.events.PracticeEvents.SealRequest;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Guards PracticeEvents public API surface so M05 selection details stay encapsulated (T2 O4). */
class PracticeEventsSurfaceTests {

    @Test
    void exposesOnlyApprovedSealMistakeAndDashboardContracts() throws NoSuchMethodException {
        List<Method> publicMethods =
                Arrays.stream(PracticeEvents.class.getDeclaredMethods())
                        .filter(m -> Modifier.isPublic(m.getModifiers()) && !m.isSynthetic())
                        .toList();

        assertThat(publicMethods)
                .extracting(Method::getName)
                .containsExactlyInAnyOrder(
                        "prepareSeal",
                        "assessMistakeSources",
                        "prepareMistakeSeal",
                        "dashboardPracticeTargets");
        assertThat(
                        PracticeEvents.class
                                .getMethod("prepareSeal", UUID.class, SealRequest.class)
                                .getReturnType())
                .isEqualTo(PracticeEvents.SealSource.class);
        assertThat(
                        PracticeEvents.class
                                .getMethod("assessMistakeSources", List.class)
                                .getReturnType())
                .isEqualTo(java.util.Map.class);
        assertThat(
                        PracticeEvents.class
                                .getMethod(
                                        "prepareMistakeSeal", UUID.class, String.class, List.class)
                                .getReturnType())
                .isEqualTo(PracticeEvents.MistakeSealResult.class);
        assertThat(
                        PracticeEvents.class
                                .getMethod("dashboardPracticeTargets", UUID.class, List.class)
                                .getReturnType())
                .isEqualTo(PracticeEvents.DashboardPracticeTargets.class);
    }
}
