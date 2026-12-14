package com.tonikelope.coronaupdater;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Selects the normal CoronaPoker launch path after an update. */
final class CoronaPokerRelauncher {

    private static final String WINDOWS_LAUNCHER = "CoronaPoker.exe";

    private CoronaPokerRelauncher() {
    }

    static Process relaunch(String jarPath) throws IOException {
        return applicationProcess(Path.of(jarPath), false).start();
    }

    static ProcessBuilder applicationProcess(Path jar, boolean gdx) {
        String operatingSystem = System.getProperty("os.name", "");
        LaunchPlan plan = launchPlan(
                operatingSystem, jar,
                Path.of(System.getProperty("java.home")));
        List<String> command = new ArrayList<>(plan.command());
        // Observe the actual GDX process instead of its first-thread bootstrap JVM.
        String os = operatingSystem.toLowerCase(Locale.ROOT);
        if (gdx && (os.startsWith("mac") || os.equals("darwin"))) {
            command.add(1, "-XstartOnFirstThread");
        }
        ProcessBuilder builder = new ProcessBuilder(command);
        if (plan.workingDirectory() != null) {
            builder.directory(plan.workingDirectory().toFile());
        }
        return builder;
    }

    static LaunchPlan launchPlan(String operatingSystem, Path jar,
            Path javaHome) {
        Path normalizedJar = jar.toAbsolutePath().normalize();
        boolean windows = operatingSystem.toLowerCase(Locale.ROOT)
                .startsWith("win");

        if (windows && "CoronaPoker.jar".equalsIgnoreCase(normalizedJar.getFileName().toString())) {
            Path appDirectory = normalizedJar.getParent();
            if (appDirectory != null && appDirectory.getFileName() != null
                    && "app".equalsIgnoreCase(
                            appDirectory.getFileName().toString())) {
                Path installationDirectory = appDirectory.getParent();
                if (installationDirectory != null) {
                    Path nativeLauncher = installationDirectory
                            .resolve(WINDOWS_LAUNCHER)
                            .toAbsolutePath().normalize();
                    if (Files.isRegularFile(nativeLauncher)) {
                        return new LaunchPlan(List.of(
                                nativeLauncher.toString()),
                                installationDirectory);
                    }
                }
            }
        }

        Path javaExecutable = javaHome.toAbsolutePath().normalize()
                .resolve("bin").resolve(windows ? "java.exe" : "java");
        return new LaunchPlan(List.of(javaExecutable.toString(), "-jar",
                normalizedJar.toString()), null);
    }

    record LaunchPlan(List<String> command, Path workingDirectory) {

        LaunchPlan {
            command = List.copyOf(command);
        }
    }
}
