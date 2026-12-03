package core.config;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/** Immutable process-wide tuning loaded from the one config/memory.properties file. */
public final class MemoryConfig {
    private static final Properties VALUES = load();
    private MemoryConfig() {}
    public static double decimal(String key, double fallback) {
        String value = VALUES.getProperty(key);
        if (value == null) return fallback;
        try {
            double parsed = Double.parseDouble(value.trim());
            if (!Double.isFinite(parsed)) throw new IllegalArgumentException("must be finite");
            return parsed;
        } catch (RuntimeException error) {
            throw new IllegalArgumentException("Invalid decimal config '" + key + "': " + value, error);
        }
    }
    public static int integer(String key, int fallback) {
        String value = VALUES.getProperty(key);
        if (value == null) return fallback;
        try { return Integer.parseInt(value.trim()); }
        catch (RuntimeException error) { throw new IllegalArgumentException("Invalid integer config '" + key + "': " + value, error); }
    }
    /** Text value; blank entries fall back so an empty property cannot erase a required label. */
    public static String text(String key, String fallback) {
        String value = VALUES.getProperty(key);
        if (value == null || value.isBlank()) return fallback;
        return value.trim();
    }
    /** Comma-separated list value; missing key yields an empty array rather than null. */
    public static String[] list(String key) {
        String value = VALUES.getProperty(key);
        if (value == null || value.isBlank()) return new String[0];
        java.util.List<String> out = new java.util.ArrayList<>();
        for (String part : value.split(",")) {
            if (!part.isBlank()) out.add(part.trim());
        }
        return out.toArray(String[]::new);
    }
    private static Properties load() {
        String configured = System.getProperty("memory.config", "config/memory.properties");
        Properties properties = new Properties();
        Path path = Path.of(configured);
        try {
            if (Files.isRegularFile(path)) {
                try (InputStream input = Files.newInputStream(path)) { properties.load(input); }
                return properties;
            }
            try (InputStream input = MemoryConfig.class.getResourceAsStream("/memory.properties")) {
                if (input != null) properties.load(input);
            }
            return properties;
        } catch (IOException error) {
            throw new ExceptionInInitializerError(error);
        }
    }
}
