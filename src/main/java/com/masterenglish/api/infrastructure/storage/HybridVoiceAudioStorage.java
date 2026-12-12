package com.masterenglish.api.infrastructure.storage;

import com.masterenglish.api.common.storage.MediaStorage;
import com.masterenglish.api.common.storage.StorageDisabledException;
import com.masterenglish.api.common.storage.StorageException;
import com.masterenglish.api.common.storage.StorageObjectNotFoundException;
import com.masterenglish.api.common.storage.VoiceAudioStorage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Objects;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Delegates learner voice storage to {@link MediaStorage} (R2) when enabled, and falls back to a
 * local directory only when explicitly enabled for local/dev environments.
 */
@Component
public class HybridVoiceAudioStorage implements VoiceAudioStorage {

    private final MediaStorage mediaStorage;
    private final boolean localFallbackEnabled;
    private final Path localRootDir;

    @Autowired
    public HybridVoiceAudioStorage(
            MediaStorage mediaStorage,
            @Value("${app.storage.voice.local-fallback-enabled:false}")
                    boolean localFallbackEnabled,
            @Value("${app.storage.voice.local-dir:./.local-data/voice-submissions}")
                    Path localDir) {
        this.mediaStorage = Objects.requireNonNull(mediaStorage, "mediaStorage must not be null");
        this.localFallbackEnabled = localFallbackEnabled;
        this.localRootDir =
                Objects.requireNonNull(localDir, "localDir must not be null")
                        .toAbsolutePath()
                        .normalize();
    }

    @Override
    public boolean isAvailable() {
        return mediaStorage.isAvailable() || localFallbackEnabled;
    }

    @Override
    public void put(String key, Path file, String contentType) {
        if (mediaStorage.isAvailable()) {
            mediaStorage.put(key, file, contentType);
            return;
        }
        if (!localFallbackEnabled) {
            throw new StorageDisabledException("Voice audio storage is disabled.");
        }
        if (file == null || !Files.isRegularFile(file)) {
            throw new IllegalArgumentException("Voice file must be an existing regular file.");
        }
        Path target = resolveLocalPath(key);
        try {
            Path parent = target.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Path temp = Files.createTempFile(parent, "voice-put-", ".tmp");
            try {
                Files.copy(file, temp, StandardCopyOption.REPLACE_EXISTING);
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
            } finally {
                Files.deleteIfExists(temp);
            }
        } catch (IOException e) {
            throw new StorageException("Failed to store voice audio locally.", e);
        }
    }

    @Override
    public InputStream openStream(String key) {
        if (mediaStorage.isAvailable()) {
            return mediaStorage.openStream(key);
        }
        if (!localFallbackEnabled) {
            throw new StorageDisabledException("Voice audio storage is disabled.");
        }
        Path target = resolveLocalPath(key);
        if (!Files.isRegularFile(target)) {
            throw new StorageObjectNotFoundException("Voice audio object not found.");
        }
        try {
            return Files.newInputStream(target);
        } catch (IOException e) {
            throw new StorageException("Failed to open local voice audio stream.", e);
        }
    }

    @Override
    public boolean delete(String key) {
        if (mediaStorage.isAvailable()) {
            return mediaStorage.delete(key);
        }
        if (!localFallbackEnabled) {
            throw new StorageDisabledException("Voice audio storage is disabled.");
        }
        Path target = resolveLocalPath(key);
        try {
            return Files.deleteIfExists(target);
        } catch (IOException e) {
            throw new StorageException("Failed to delete local voice audio.", e);
        }
    }

    @Override
    public boolean exists(String key) {
        if (mediaStorage.isAvailable()) {
            return mediaStorage.exists(key);
        }
        if (!localFallbackEnabled) {
            throw new StorageDisabledException("Voice audio storage is disabled.");
        }
        return Files.isRegularFile(resolveLocalPath(key));
    }

    private Path resolveLocalPath(String key) {
        if (key == null || key.isBlank() || key.startsWith("/") || key.contains("\\")) {
            throw new IllegalArgumentException("Invalid voice storage key.");
        }
        Path resolved = localRootDir.resolve(key).normalize();
        if (!resolved.startsWith(localRootDir) || resolved.equals(localRootDir)) {
            throw new IllegalArgumentException("Voice storage key escapes root directory.");
        }
        return resolved;
    }
}
