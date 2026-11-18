package InfernoDynamics.pawsomeLoginVelocity.platform;

import InfernoDynamics.pawsomeLogin.common.platform.AuthPlayer;
import InfernoDynamics.pawsomeLogin.common.platform.AuthSource;
import InfernoDynamics.pawsomeLogin.common.platform.Platform;
import InfernoDynamics.pawsomeLogin.common.platform.Task;
import InfernoDynamics.pawsomeLoginVelocity.PawsomeLogin;
import InfernoDynamics.pawsomeLoginVelocity.util.Permissions;
import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.proxy.Player;
import net.kyori.adventure.text.Component;

import java.io.InputStream;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * Реализация общего ядра поверх Velocity: планировщик прокси, логгер,
 * каталог данных и оборачивание игроков.
 */
public class VelocityPlatform implements Platform {
    private final PawsomeLogin plugin;

    public VelocityPlatform(PawsomeLogin plugin) {
        this.plugin = plugin;
    }

    @Override
    public Path dataFolder() {
        return plugin.getDataFolder();
    }

    @Override
    public org.slf4j.Logger logger() {
        return plugin.getLogger();
    }

    @Override
    public InputStream resource(String name) {
        return plugin.getResource(name);
    }

    @Override
    public void ensureResource(String name) {
        plugin.saveResourceIfMissing(name);
    }

    @Override
    public void runAsync(Runnable task) {
        plugin.runAsync(task);
    }

    @Override
    public void runSync(Runnable task) {
        plugin.runSync(task);
    }

    @Override
    public Task scheduleRepeating(Runnable task, long initialDelay, long period, TimeUnit unit) {
        com.velocitypowered.api.scheduler.ScheduledTask handle = plugin.getServer().getScheduler()
                .buildTask(plugin, task)
                .delay(initialDelay, unit)
                .repeat(period, unit)
                .schedule();
        return handle::cancel;
    }

    @Override
    public AuthPlayer player(UUID uuid) {
        return plugin.getServer().getPlayer(uuid).map(this::wrap).orElse(null);
    }

    /** Оборачивает игрока Velocity для общего ядра. */
    public AuthPlayer wrap(Player player) {
        return new VelocityAuthPlayer(player);
    }

    /** Оборачивает отправителя команды (игрока или консоль). */
    public AuthSource wrap(CommandSource source) {
        if (source instanceof Player player) {
            return wrap(player);
        }
        return new VelocityAuthSource(source);
    }

    /** Возвращает «родного» игрока Velocity из обёртки общего ядра. */
    public static Player unwrap(AuthPlayer player) {
        return player instanceof VelocityAuthPlayer velocity ? velocity.handle : null;
    }

    private static final class VelocityAuthPlayer implements AuthPlayer {
        private final Player handle;

        private VelocityAuthPlayer(Player handle) {
            this.handle = handle;
        }

        @Override
        public UUID uuid() {
            return handle.getUniqueId();
        }

        @Override
        public String name() {
            return handle.getUsername();
        }

        @Override
        public boolean isOnline() {
            return handle.isActive();
        }

        @Override
        public void sendMessage(Component message) {
            handle.sendMessage(message);
        }

        @Override
        public void disconnect(Component reason) {
            handle.disconnect(reason);
        }

        @Override
        public boolean hasPermission(String node) {
            return Permissions.has(handle, node);
        }

        @Override
        public AuthPlayer player() {
            return this;
        }
    }

    private static final class VelocityAuthSource implements AuthSource {
        private final CommandSource handle;

        private VelocityAuthSource(CommandSource handle) {
            this.handle = handle;
        }

        @Override
        public void sendMessage(Component message) {
            handle.sendMessage(message);
        }

        @Override
        public boolean hasPermission(String node) {
            return Permissions.has(handle, node);
        }

        @Override
        public AuthPlayer player() {
            return null;
        }
    }
}
