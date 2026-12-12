/* Copyright (C) 2026 tonikelope; GPLv3 or later. */
package com.tonikelope.coronapoker.gdx;

import java.nio.file.Path;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

@Tag("certification")
class GdxRetiredTableShutdownGpuTest {
    @Test
    void shutdownReleasesATableStillWaitingForAudioHandoff(@TempDir Path directory) {
        GdxTableOpeningRecoveryGpuTest.runRetirementScenario(directory);
    }
}
