package com.tonikelope.coronaupdater;

import java.io.IOException;
import java.nio.file.Path;

/** Keep diagnostics in logs and expose only a translatable reason and any recovery path. */
final class UpdateProblem extends IOException {
    final String key;
    final Path path;

    UpdateProblem(String key, String detail) {
        this(key, detail, null, null);
    }

    UpdateProblem(String key, String detail, Path path, Throwable cause) {
        super(detail, cause);
        this.key = key;
        this.path = path;
    }
}
