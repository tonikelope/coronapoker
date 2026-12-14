/* Copyright (C) 2026 tonikelope; GPLv3 or later. */
package com.tonikelope.coronapoker.gdx;

import java.util.HashMap;
import java.util.Map;

/** Render-thread cooldown for missing or incomplete participant portraits. */
final class GdxAvatarRetry {
    static final long RETRY_NANOS = 2_000_000_000L;
    private final Map<String, Long> failures = new HashMap<>();

    boolean ready(String path, long now) {
        Long failedAt = failures.get(path);
        if (failedAt == null) return true;
        if (now - failedAt < RETRY_NANOS) return false;
        failures.remove(path);
        return true;
    }

    void failed(String path, long now) {
        failures.put(path, now);
    }

    void clear() {
        failures.clear();
    }
}
