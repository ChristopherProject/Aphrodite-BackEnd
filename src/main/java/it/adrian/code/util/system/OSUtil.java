package it.adrian.code.util.system;

public class OSUtil {

    public static OS getPlatform() {
        String osName = System.getProperty("os.name").toLowerCase();
        if (osName.contains("win")) {
            return OS.windows;
        } else if (osName.contains("mac") || osName.contains("darwin")) {
            return OS.macos;
        } else if (osName.contains("linux") || osName.contains("unix")) {
            return OS.linux;
        } else {
            return OS.unknown;
        }
    }

    public enum OS {
        linux, windows, macos, unknown
    }
}
