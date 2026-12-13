package com.masterenglish.api.infrastructure.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.masterenglish.api.common.storage.MediaStorage;
import com.masterenglish.api.common.storage.StorageDisabledException;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class HybridVoiceAudioStorageTests {

    @TempDir Path tempDir;

    @Test
    void delegatesToMediaStorageWhenR2IsAvailable() throws Exception {
        MediaStorage mediaStorage = mock(MediaStorage.class);
        when(mediaStorage.isAvailable()).thenReturn(true);
        when(mediaStorage.openStream("voice-submissions/u1/a.webm"))
                .thenReturn(new ByteArrayInputStream("ok".getBytes(StandardCharsets.UTF_8)));

        HybridVoiceAudioStorage storage = new HybridVoiceAudioStorage(mediaStorage, true, tempDir);
        Path sample = Files.writeString(tempDir.resolve("sample.webm"), "payload");

        assertThat(storage.isAvailable()).isTrue();
        storage.put("voice-submissions/u1/a.webm", sample, "audio/webm");
        verify(mediaStorage).put("voice-submissions/u1/a.webm", sample, "audio/webm");

        try (var in = storage.openStream("voice-submissions/u1/a.webm")) {
            assertThat(new String(in.readAllBytes(), StandardCharsets.UTF_8)).isEqualTo("ok");
        }
    }

    @Test
    void storesReadsAndDeletesLocallyWhenR2DisabledAndFallbackEnabled() throws Exception {
        MediaStorage mediaStorage = mock(MediaStorage.class);
        when(mediaStorage.isAvailable()).thenReturn(false);

        Path root = tempDir.resolve("local-store");
        HybridVoiceAudioStorage storage = new HybridVoiceAudioStorage(mediaStorage, true, root);
        Path source =
                Files.write(
                        tempDir.resolve("clip.webm"),
                        new byte[] {0x1A, 0x45, (byte) 0xDF, (byte) 0xA3});

        String key = "voice-submissions/user-1/clip.webm";
        storage.put(key, source, "audio/webm");

        assertThat(storage.exists(key)).isTrue();
        try (var in = storage.openStream(key)) {
            assertThat(in.readAllBytes())
                    .containsExactly((byte) 0x1A, (byte) 0x45, (byte) 0xDF, (byte) 0xA3);
        }
        assertThat(storage.delete(key)).isTrue();
        assertThat(storage.exists(key)).isFalse();
        verify(mediaStorage, org.mockito.Mockito.atLeastOnce()).isAvailable();
    }

    @Test
    void rejectsPathTraversalInLocalFallbackMode() throws Exception {
        MediaStorage mediaStorage = mock(MediaStorage.class);
        when(mediaStorage.isAvailable()).thenReturn(false);

        HybridVoiceAudioStorage storage =
                new HybridVoiceAudioStorage(mediaStorage, true, tempDir.resolve("root"));
        Path source = Files.writeString(tempDir.resolve("clip.webm"), "data");

        assertThatThrownBy(() -> storage.put("../escape.webm", source, "audio/webm"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void throwsStorageDisabledWhenBothR2AndFallbackAreDisabled() {
        MediaStorage mediaStorage = mock(MediaStorage.class);
        when(mediaStorage.isAvailable()).thenReturn(false);

        HybridVoiceAudioStorage storage = new HybridVoiceAudioStorage(mediaStorage, false, tempDir);

        assertThat(storage.isAvailable()).isFalse();
        assertThatThrownBy(() -> storage.openStream("voice-submissions/u1/a.webm"))
                .isInstanceOf(StorageDisabledException.class);
        verify(mediaStorage, org.mockito.Mockito.atLeastOnce()).isAvailable();
        verify(mediaStorage, org.mockito.Mockito.never())
                .openStream(org.mockito.ArgumentMatchers.anyString());
    }
}
