package InfernoDynamics.pawsomeLoginVelocity.storage;

import InfernoDynamics.pawsomeLogin.common.config.YamlConfig;
import InfernoDynamics.pawsomeLogin.common.storage.DatabaseManager;
import InfernoDynamics.pawsomeLoginVelocity.PawsomeLogin;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Переносит базу аккаунтов старого PawsomeLogin (Paper) на прокси.
 * Схема таблицы players совпадает, поэтому достаточно скопировать файл
 * и перенести password-pepper — иначе старые Argon2-хеши не совпадут.
 */
public class LegacyMigration {

    public record Result(Path source, int accounts, boolean pepperImported) {
        public boolean somethingDone() {
            return source != null;
        }
    }

    private final PawsomeLogin plugin;
    private final Path dataDirectory;
    private final String configuredPath;

    public LegacyMigration(PawsomeLogin plugin, Path dataDirectory, String configuredPath) {
        this.plugin = plugin;
        this.dataDirectory = dataDirectory;
        this.configuredPath = configuredPath;
    }

    public Result migrateIfNeeded() {
        Path target = dataDirectory.resolve("players.db");
        if (Files.exists(target)) {
            return new Result(null, 0, false);
        }

        Path legacy = findLegacyDatabase();
        if (legacy == null) {
            return new Result(null, 0, false);
        }

        try {
            Files.createDirectories(dataDirectory);
            Files.copy(legacy, target);
        } catch (IOException e) {
            plugin.getLogger().error("Не удалось скопировать старую базу {}: {}", legacy, e.getMessage());
            return new Result(null, 0, false);
        }

        plugin.getLogger().info("Найдена база старого PawsomeLogin: {} — скопирована в {}",
                legacy, target);

        boolean pepperImported = importPepper(legacy.getParent().resolve("config.yml"));
        int accounts = countAccounts(legacy);
        return new Result(legacy, accounts, pepperImported);
    }

    private Path findLegacyDatabase() {
        List<Path> candidates = new ArrayList<>();

        if (configuredPath != null && !configuredPath.isBlank()) {
            Path configured = Path.of(configuredPath);
            candidates.add(configured);
            Path pluginsDir = dataDirectory.getParent();
            if (pluginsDir != null && !configured.isAbsolute()) {
                candidates.add(pluginsDir.resolve(configured));
            }
            candidates.add(dataDirectory.resolve(configured));
        }

        Path pluginsDir = dataDirectory.getParent();
        if (pluginsDir != null) {
            for (String folder : new String[]{"PawsomeLogin", "pawsomelogin", "PawsomeLoginPaper"}) {
                candidates.add(pluginsDir.resolve(folder).resolve("players.db"));
            }
        }

        for (Path candidate : candidates) {
            if (candidate == null) {
                continue;
            }
            Path absolute = candidate.toAbsolutePath().normalize();
            if (absolute.equals(dataDirectory.resolve("players.db").toAbsolutePath().normalize())) {
                continue;
            }
            if (Files.isRegularFile(absolute)) {
                return absolute;
            }
        }
        return null;
    }

    private boolean importPepper(Path legacyConfig) {
        if (!Files.isRegularFile(legacyConfig)) {
            return false;
        }
        String legacyPepper = YamlConfig.load(legacyConfig, null).getString("password-pepper", "");
        if (legacyPepper == null || legacyPepper.isBlank()) {
            return false;
        }

        Path configFile = dataDirectory.resolve("config.yml");
        YamlConfig config = YamlConfig.load(configFile, null);
        String current = config.getString("password-pepper", "");
        if (current != null && !current.isBlank()) {
            if (!current.equals(legacyPepper)) {
                plugin.getLogger().warn("В config.yml уже указан другой password-pepper, "
                        + "чем в старом PawsomeLogin. Старые пароли не будут работать, "
                        + "пока вы не впишете: {}", legacyPepper);
            }
            return false;
        }

        try {
            config.writePasswordPepper(legacyPepper);
            plugin.getLogger().info("Перенесён password-pepper из старого PawsomeLogin — "
                    + "старые пароли продолжат работать");
            return true;
        } catch (IOException e) {
            plugin.getLogger().error("Не удалось записать password-pepper в config.yml: {}", e.getMessage());
            return false;
        }
    }

    private int countAccounts(Path database) {
        try {
            DatabaseManager temp = new DatabaseManager(database.toString());
            try {
                return temp.loadAllPlayers().size();
            } finally {
                temp.close();
            }
        } catch (Exception e) {
            return 0;
        }
    }
}
