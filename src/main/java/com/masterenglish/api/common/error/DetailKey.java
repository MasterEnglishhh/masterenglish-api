package com.masterenglish.api.common.error;

import java.util.Objects;

public record DetailKey(String name, DetailType type) {
    public DetailKey {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(type, "type");
    }

    public static DetailKey count(String name) {
        return new DetailKey(name, DetailType.COUNT);
    }

    public static DetailKey uuidOrNull(String name) {
        return new DetailKey(name, DetailType.UUID_OR_NULL);
    }

    public static DetailKey enumValue(String name) {
        return new DetailKey(name, DetailType.ENUM);
    }

    public static DetailKey uuidList(String name) {
        return new DetailKey(name, DetailType.UUID_LIST);
    }
}
