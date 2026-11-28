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
    void onlyPrepareSeal() {
        List<Method> publicMethods =
                Arrays.stream(PracticeEvents.class.getDeclaredMethods())
                        .filter(m -> Modifier.isPublic(m.getModifiers()) && !m.isSynthetic())
                        .toList();

        assertThat(publicMethods).hasSize(1);
        Method only = publicMethods.get(0);
        assertThat(only.getName()).isEqualTo("prepareSeal");
        assertThat(only.getParameterTypes()).containsExactly(UUID.class, SealRequest.class);
    }
}
