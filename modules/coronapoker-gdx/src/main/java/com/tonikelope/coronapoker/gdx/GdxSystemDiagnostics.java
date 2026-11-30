/* Copyright (C) 2026 tonikelope; GPLv3 or later. */
package com.tonikelope.coronapoker.gdx;

import com.sun.jna.Memory;
import com.sun.jna.Platform;
import com.sun.jna.platform.mac.SystemB;
import com.sun.jna.platform.win32.Advapi32Util;
import com.sun.jna.platform.win32.WinReg;
import com.sun.jna.platform.unix.LibCAPI.size_t;
import com.sun.management.OperatingSystemMXBean;
import com.tonikelope.coronapoker.DebugLog;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

final class GdxSystemDiagnostics {

    private static final String WINDOWS_VERSION = "SOFTWARE\\Microsoft\\Windows NT\\CurrentVersion";
    private static final String WINDOWS_CPU = "HARDWARE\\DESCRIPTION\\System\\CentralProcessor\\0";

    private GdxSystemDiagnostics() {
    }

    static void record() {
        DebugLog.setSessionInformation(String.join("\n",
                "Operating system: " + operatingSystem(),
                "Java: " + System.getProperty("java.runtime.version") + " ("
                        + System.getProperty("java.vendor") + ", "
                        + System.getProperty("os.arch") + ")",
                "GPU (OpenGL renderer): " + available(GdxGraphicsInfo.renderer()),
                "CPU: " + available(cpuModel()) + " ("
                        + Runtime.getRuntime().availableProcessors() + " logical processors available)",
                "System RAM: " + physicalMemory()));
    }

    private static String operatingSystem() {
        String system = System.getProperty("os.name") + " " + System.getProperty("os.version");
        if (!Platform.isWindows()) return system;
        String release = registryString(WINDOWS_VERSION, "DisplayVersion");
        String build = registryString(WINDOWS_VERSION, "CurrentBuildNumber");
        String revision = "";
        try {
            revision = "." + Advapi32Util.registryGetIntValue(
                    WinReg.HKEY_LOCAL_MACHINE, WINDOWS_VERSION, "UBR");
        } catch (RuntimeException | LinkageError unavailable) {
            // Windows versions without UBR still have the base build number.
        }
        return system + (release.isBlank() ? "" : " " + release)
                + (build.isBlank() ? "" : " (build " + build + revision + ")");
    }

    private static String cpuModel() {
        if (Platform.isWindows()) {
            return registryString(WINDOWS_CPU, "ProcessorNameString");
        }
        if (Platform.isLinux()) {
            try (var lines = Files.lines(Path.of("/proc/cpuinfo"))) {
                return lines.filter(line -> line.startsWith("model name")
                        || line.startsWith("Hardware"))
                        .map(line -> line.substring(line.indexOf(':') + 1).strip())
                        .filter(value -> !value.isBlank())
                        .findFirst().orElse("");
            } catch (IOException | RuntimeException unavailable) {
                return "";
            }
        }
        if (Platform.isMac()) {
            try (Memory buffer = new Memory(256)) {
                var length = new size_t.ByReference(buffer.size());
                if (SystemB.INSTANCE.sysctlbyname("machdep.cpu.brand_string",
                        buffer, length, null, size_t.ZERO) == 0) {
                    return buffer.getString(0).strip();
                }
            } catch (RuntimeException | LinkageError unavailable) {
                return "";
            }
        }
        return "";
    }

    private static String physicalMemory() {
        if (ManagementFactory.getOperatingSystemMXBean() instanceof OperatingSystemMXBean os) {
            long bytes = os.getTotalMemorySize();
            if (bytes > 0) return String.format(Locale.ROOT, "%.2f GiB", bytes / 0x1.0p30);
        }
        return "Unavailable";
    }

    private static String registryString(String key, String name) {
        try {
            return Advapi32Util.registryGetStringValue(WinReg.HKEY_LOCAL_MACHINE, key, name).strip();
        } catch (RuntimeException | LinkageError unavailable) {
            return "";
        }
    }

    private static String available(String value) {
        return value.isBlank() ? "Unavailable" : value;
    }
}
