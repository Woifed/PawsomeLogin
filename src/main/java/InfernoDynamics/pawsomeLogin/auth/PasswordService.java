package InfernoDynamics.pawsomeLogin.auth;

import de.mkammerer.argon2.Argon2;
import de.mkammerer.argon2.Argon2Factory;
import de.mkammerer.argon2.Argon2Factory.Argon2Types;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class PasswordService {
    private static final Pattern PASSWORD_PATTERN = Pattern.compile("^(?=.*[A-Za-z])(?=.*\\d).{5,}$");

    private final JavaPlugin plugin;
    private final Argon2 argon2 = Argon2Factory.create(Argon2Types.ARGON2id);

    private String pepper;
    private boolean pepperGenerated;

    public PasswordService(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    public void init() {
        pepper = loadPepper();
    }

    public boolean isPepperGenerated() {
        return pepperGenerated;
    }

    public boolean matchesPattern(String password) {
        return PASSWORD_PATTERN.matcher(password).matches();
    }

    public String hash(String password) {
        try {
            String data = password + pepper;
            return argon2.hash(4, 65536, 1, data.toCharArray());
        } catch (Exception e) {
            throw new RuntimeException("Ошибка хеширования Argon2", e);
        }
    }

    public boolean verify(String password, String hash) {
        try {
            String data = password + pepper;
            return argon2.verify(hash, data.toCharArray());
        } catch (Exception e) {
            plugin.getLogger().warning("Ошибка проверки пароля: " + e.getMessage());
            return false;
        }
    }

    private String loadPepper() {
        String configured = plugin.getConfig().getString("password-pepper", "");
        if (configured != null && !configured.isEmpty()) {
            return configured;
        }

        byte[] raw = new byte[32];
        new SecureRandom().nextBytes(raw);
        String generated = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        pepperGenerated = true;

        File configFile = new File(plugin.getDataFolder(), "config.yml");
        try {
            String text = configFile.exists()
                    ? new String(Files.readAllBytes(configFile.toPath()), StandardCharsets.UTF_8)
                    : "";
            String line = "password-pepper: \"" + generated + "\"";
            Matcher matcher = Pattern.compile("(?m)^password-pepper:.*$").matcher(text);
            if (matcher.find()) {
                text = matcher.replaceFirst(Matcher.quoteReplacement(line));
            } else {
                if (!text.isEmpty() && !text.endsWith("\n")) {
                    text += "\n";
                }
                text += line + "\n";
            }
            Files.write(configFile.toPath(), text.getBytes(StandardCharsets.UTF_8));
            plugin.reloadConfig();
            plugin.getLogger().info("Сгенерирована новая «перечная» соль (pepper) для паролей и сохранена в config.yml");
        } catch (IOException e) {
            plugin.getLogger().severe("Не удалось сохранить pepper для паролей в config.yml: " + e.getMessage());
        }
        return generated;
    }
}
