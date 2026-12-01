package com.masterenglish.api.modules.content.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.masterenglish.api.modules.content.repository.ContentItemRepository;
import com.masterenglish.api.modules.content.repository.ContentRevisionRepository;
import com.masterenglish.api.modules.content.repository.MediaAssetRepository;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.ObjectProvider;

class ContentQueryServiceImplTests {

    @Test
    void requiresEveryUniqueRevisionToPassTheRecursiveGrantQuery() {
        ContentRevisionRepository revisions = Mockito.mock(ContentRevisionRepository.class);
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        when(revisions.areAllTutorProcessingAllowed(
                        argThat(ids -> java.util.Arrays.equals(ids, new UUID[] {first, second}))))
                .thenReturn(true);
        ContentQueryServiceImpl service =
                new ContentQueryServiceImpl(
                        Mockito.mock(ContentItemRepository.class),
                        revisions,
                        Mockito.mock(MediaAssetRepository.class),
                        Mockito.mock(ObjectProvider.class));

        assertThat(service.isTutorProcessingAllowed(List.of(first, second), false)).isTrue();
        verify(revisions)
                .areAllTutorProcessingAllowed(
                        argThat(ids -> java.util.Arrays.equals(ids, new UUID[] {first, second})));
        assertThat(service.isTutorProcessingAllowed(List.of(), false)).isFalse();
        assertThat(service.isTutorProcessingAllowed(List.of(first, first), false)).isFalse();
    }
}
