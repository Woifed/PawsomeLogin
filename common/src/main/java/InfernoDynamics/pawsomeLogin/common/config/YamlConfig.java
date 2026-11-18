package InfernoDynamics.pawsomeLogin.common.config;

import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Простое чтение YAML-конфигов плагина без Bukkit/Paper API.
 */
public class YamlConfig {

    private final Path file;
    private final Map<String, Object> values;
    private final Map<String, Object> defaults;

    private YamlConfig(Path file, Map<String, Object> values, Map<String, Object> defaults) {
        this.file = file;
        this.values = values;
        this.defaults = defaults;
    }

    public static YamlConfig load(Path file, InputStream defaultStream) {
        Map<String, Object> defaults = readStream(defaultStream);
        Map<String, Object> values = readFile(file);
        return new YamlConfig(file, values, defaults);
    }

    /**
     * Читает текст файла как есть (нужно для правки config.yml без потери комментариев).
     */
    public String readText() {
        try {
            return Files.exists(file) ? Files.readString(file, StandardCharsets.UTF_8) : "";
        } catch (IOException e) {
            return "";
        }
    }

    public void writeText(String text) throws IOException {
        Files.writeString(file, text, StandardCharsets.UTF_8);
    }

    /**
     * Вписывает password-pepper в config.yml, сохраняя комментарии и остальные строки.
     */
    public void writePasswordPepper(String pepper) throws IOException {
        String text = readText();
        String line = "password-pepper: \"" + pepper + "\"";
        Matcher matcher = Pattern.compile("(?m)^password-pepper:.*$").matcher(text);
        if (matcher.find()) {
            text = matcher.replaceFirst(Matcher.quoteReplacement(line));
        } else {
            if (!text.isEmpty() && !text.endsWith("\n")) {
                text += "\n";
            }
            text += line + "\n";
        }
        writeText(text);
    }

    public Path getFile() {
        return file;
    }

    public String getString(String key, String fallback) {
        Object value = get(key);
        return value == null ? fallback : String.valueOf(value);
    }

    public boolean getBoolean(String key, boolean fallback) {
        Object value = get(key);
        if (value instanceof Boolean bool) {
            return bool;
        }
        if (value instanceof String text) {
            return Boolean.parseBoolean(text.trim());
        }
        return fallback;
    }

    public int getInt(String key, int fallback) {
        Object value = get(key);
        if (value instanceof Number number) {
            return number.intValue();
        }
        if (value instanceof String text) {
            try {
                return Integer.parseInt(text.trim());
            } catch (NumberFormatException ignored) {
                return fallback;
            }
        }
        return fallback;
    }

    public boolean isSet(String key) {
        return get(key) != null;
    }

    @SuppressWarnings("unchecked")
    public Object get(String key) {
        Object value = walk(values, key);
        if (value == null) {
            value = walk(defaults, key);
        }
        return value;
    }

    @SuppressWarnings("unchecked")
    private static Object walk(Map<String, Object> root, String key) {
        if (root == null || root.isEmpty()) {
            return null;
        }
        if (root.containsKey(key)) {
            return root.get(key);
        }
        String[] parts = key.split("\\.");
        Map<String, Object> current = root;
        for (int i = 0; i < parts.length; i++) {
            Object next = current.get(parts[i]);
            if (next == null) {
                return null;
            }
            if (i == parts.length - 1) {
                return next;
            }
            if (!(next instanceof Map)) {
                return null;
            }
            current = (Map<String, Object>) next;
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> readFile(Path file) {
        if (file == null || !Files.exists(file)) {
            return Collections.emptyMap();
        }
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            Object loaded = new Yaml().load(reader);
            return loaded instanceof Map ? (Map<String, Object>) loaded : Collections.emptyMap();
        } catch (IOException | RuntimeException e) {
            return Collections.emptyMap();
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> readStream(InputStream stream) {
        if (stream == null) {
            return Collections.emptyMap();
        }
        try (Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
            Object loaded = new Yaml().load(reader);
            return loaded instanceof Map ? (Map<String, Object>) loaded : Collections.emptyMap();
        } catch (IOException | RuntimeException e) {
            return Collections.emptyMap();
        }
    }

    public static List<String> asStringList(Object value) {
        if (value instanceof List<?> list) {
            return list.stream().map(String::valueOf).toList();
        }
        return Collections.emptyList();
    }
}
