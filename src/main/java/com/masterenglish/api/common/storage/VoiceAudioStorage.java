package com.masterenglish.api.common.storage;

import java.io.InputStream;
import java.nio.file.Path;

/** Storage port for learner vocabulary voice recordings (R2 or local dev fallback). */
public interface VoiceAudioStorage {

    boolean isAvailable();

    void put(String key, Path file, String contentType);

    InputStream openStream(String key);

    boolean delete(String key);

    boolean exists(String key);
}
