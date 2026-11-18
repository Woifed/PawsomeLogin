package InfernoDynamics.pawsomeLogin.common.auth;

import InfernoDynamics.pawsomeLogin.common.config.YamlConfig;
import InfernoDynamics.pawsomeLogin.common.platform.Platform;
import de.mkammerer.argon2.Argon2;
import de.mkammerer.argon2.Argon2Factory;
import de.mkammerer.argon2.Argon2Factory.Argon2Types;

import java.io.IOException;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * Хеширование и проверка паролей (Argon2id) с общей «перечной» солью (pepper).
 */
public class PasswordService {
    private static final java.util.regex.Pattern PASSWORD_PATTERN =
            java.util.regex.Pattern.compile("^(?=.*[A-Za-z])(?=.*\\d).{5,}$");

    private final Platform platform;
    private final Argon2 argon2 = Argon2Factory.create(Argon2Types.ARGON2id);

    private String pepper;
    private boolean pepperGenerated;

    public PasswordService(Platform platform) {
        this.platform = platform;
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
            platform.logger().warn("Ошибка проверки пароля: {}", e.getMessage());
            return false;
        }
    }

    private String loadPepper() {
        platform.ensureResource("config.yml");
        YamlConfig config = YamlConfig.load(
                platform.dataFolder().resolve("config.yml"),
                platform.resource("config.yml"));
        String configured = config.getString("password-pepper", "");
        if (configured != null && !configured.isEmpty()) {
            return configured;
        }

        byte[] raw = new byte[32];
        new SecureRandom().nextBytes(raw);
        String generated = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        pepperGenerated = true;

        try {
            config.writePasswordPepper(generated);
            platform.logger().info("Сгенерирована новая «перечная» соль (pepper) для паролей и сохранена в config.yml");
        } catch (IOException e) {
            platform.logger().error("Не удалось сохранить pepper для паролей в config.yml: {}", e.getMessage());
        }
        return generated;
    }
}
