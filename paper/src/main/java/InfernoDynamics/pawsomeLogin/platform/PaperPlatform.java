package InfernoDynamics.pawsomeLogin.platform;

import InfernoDynamics.pawsomeLogin.common.platform.AuthPlayer;
import InfernoDynamics.pawsomeLogin.common.platform.AuthSource;
import InfernoDynamics.pawsomeLogin.common.platform.Platform;
import InfernoDynamics.pawsomeLogin.common.platform.Task;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * Реализация общего ядра поверх Paper/Bukkit: планировщик, логгер,
 * каталог данных и оборачивание игроков.
 */
public class PaperPlatform implements Platform {
    private final JavaPlugin plugin;
    private final Path dataFolder;

    public PaperPlatform(JavaPlugin plugin) {
        this.plugin = plugin;
        this.dataFolder = plugin.getDataFolder().toPath();
    }

    @Override
    public Path dataFolder() {
        return dataFolder;
    }

    @Override
    public org.slf4j.Logger logger() {
        return plugin.getSLF4JLogger();
    }

    @Override
    public InputStream resource(String name) {
        return plugin.getResource(name);
    }

    @Override
    public void ensureResource(String name) {
        Path target = dataFolder.resolve(name);
        if (Files.exists(target)) {
            return;
        }
        try (InputStream input = plugin.getResource(name)) {
            if (input == null) {
                logger().warn("Встроенный ресурс {} не найден", name);
                return;
            }
            Files.createDirectories(dataFolder);
            Files.copy(input, target);
        } catch (IOException e) {
            logger().error("Не удалось сохранить {}: {}", name, e.getMessage());
        }
    }

    @Override
    public void runAsync(Runnable task) {
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                task.run();
            } catch (Throwable t) {
                logger().error("Ошибка в фоновой задаче PawsomeLogin", t);
            }
        });
    }

    @Override
    public void runSync(Runnable task) {
        Bukkit.getScheduler().runTask(plugin, task);
    }

    @Override
    public Task scheduleRepeating(Runnable task, long initialDelay, long period, TimeUnit unit) {
        long delayTicks = toTicks(initialDelay, unit);
        long periodTicks = toTicks(period, unit);
        return Bukkit.getScheduler().runTaskTimer(plugin, task, delayTicks, periodTicks)::cancel;
    }

    @Override
    public AuthPlayer player(UUID uuid) {
        Player player = Bukkit.getPlayer(uuid);
        return player == null ? null : wrap(player);
    }

    /** Оборачивает Bukkit-игрока для общего ядра. */
    public AuthPlayer wrap(Player player) {
        return new PaperAuthPlayer(player);
    }

    /** Оборачивает отправителя команды (игрока или консоль). */
    public AuthSource wrap(CommandSender sender) {
        if (sender instanceof Player player) {
            return wrap(player);
        }
        return new PaperAuthSource(sender);
    }

    /** Возвращает «родного» Bukkit-игрока из обёртки общего ядра. */
    public static Player unwrap(AuthPlayer player) {
        return player instanceof PaperAuthPlayer paper ? paper.handle : null;
    }

    private static long toTicks(long value, TimeUnit unit) {
        return Math.max(1L, unit.toMillis(value) / 50L);
    }

    private static final class PaperAuthPlayer implements AuthPlayer {
        private final Player handle;

        private PaperAuthPlayer(Player handle) {
            this.handle = handle;
        }

        @Override
        public UUID uuid() {
            return handle.getUniqueId();
        }

        @Override
        public String name() {
            return handle.getName();
        }

        @Override
        public boolean isOnline() {
            return handle.isOnline();
        }

        @Override
        public void sendMessage(Component message) {
            handle.sendMessage(message);
        }

        @Override
        public void disconnect(Component reason) {
            handle.kick(reason);
        }

        @Override
        public boolean hasPermission(String node) {
            return handle.hasPermission(node);
        }

        @Override
        public AuthPlayer player() {
            return this;
        }
    }

    private static final class PaperAuthSource implements AuthSource {
        private final CommandSender handle;

        private PaperAuthSource(CommandSender handle) {
            this.handle = handle;
        }

        @Override
        public void sendMessage(Component message) {
            handle.sendMessage(message);
        }

        @Override
        public boolean hasPermission(String node) {
            return handle.hasPermission(node);
        }

        @Override
        public AuthPlayer player() {
            return null;
        }
    }
}
