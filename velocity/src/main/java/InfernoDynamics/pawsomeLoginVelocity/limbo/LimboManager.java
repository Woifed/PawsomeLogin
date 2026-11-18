package InfernoDynamics.pawsomeLoginVelocity.limbo;

import InfernoDynamics.pawsomeLoginVelocity.PawsomeLogin;
import InfernoDynamics.pawsomeLoginVelocity.command.CommandManager;
import InfernoDynamics.pawsomeLogin.common.config.PluginSettings;
import InfernoDynamics.pawsomeLogin.common.message.MessageService;
import InfernoDynamics.pawsomeLogin.common.storage.DatabaseManager;
import InfernoDynamics.pawsomeLogin.common.storage.LimboState;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ServerConnection;
import com.velocitypowered.api.proxy.server.RegisteredServer;

import java.sql.SQLException;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Лимбо двумя способами:
 *  - server  — отдельный backend-сервер (limbo-server), капчу ставит PawsomeLoginLimbo;
 *  - virtual — виртуальный мир на самом прокси через LimboAPI, капча на блоках.
 */
public class LimboManager {
    private final PawsomeLogin plugin;
    private final PluginSettings settings;
    private final DatabaseManager databaseManager;
    private final MessageService messages;

    private final Map<UUID, String> lastServers = new ConcurrentHashMap<>();
    private final Set<UUID> virtualPlayers = ConcurrentHashMap.newKeySet();

    private LimboBridge virtual;
    private boolean virtualTried;

    public LimboManager(PawsomeLogin plugin, PluginSettings settings,
                        DatabaseManager databaseManager, MessageService messages) {
        this.plugin = plugin;
        this.settings = settings;
        this.databaseManager = databaseManager;
        this.messages = messages;
    }

    public void setupWorld() {
        if (settings.isVirtualLimbo()) {
            plugin.getLogger().info("Лимбо в режиме virtual: мир создастся при запуске (LimboAPI)");
            return;
        }
        if (getLimboServer().isEmpty()) {
            plugin.getLogger().warn("Сервер лимбо '{}' не найден в velocity.toml. "
                    + "Игроки не смогут авторизоваться, пока он не будет добавлен.", settings.getLimboServer());
        }
    }

    /**
     * Готовит виртуальные миры LimboAPI. Вызывается после регистрации команд:
     * на каждом лимбо команды /login и /register регистрируются отдельно.
     */
    public void initVirtual(CommandManager commandManager) {
        if (!settings.isVirtualLimbo() || virtualTried) {
            return;
        }
        virtualTried = true;
        try {
            virtual = VirtualLimbo.create(plugin, settings, commandManager);
        } catch (Throwable t) {
            plugin.getLogger().error("Не удалось включить виртуальное лимбо LimboAPI: {}", t.toString());
            virtual = null;
        }
        if (virtual == null) {
            plugin.getLogger().error("limbo-mode: virtual, но LimboAPI недоступен — "
                    + "использую обычный лимбо-сервер");
        }
    }

    // ------------------------------------------------------------------ virtual

    public boolean isVirtualActive() {
        return settings.isVirtualLimbo() && virtual != null;
    }

    public boolean isInVirtualLimbo(Player player) {
        return virtualPlayers.contains(player.getUniqueId());
    }

    public boolean spawnCaptcha(Player player) {
        if (!isVirtualActive()) {
            return false;
        }
        if (!virtual.spawnCaptcha(player)) {
            return false;
        }
        virtualPlayers.add(player.getUniqueId());
        return true;
    }

    public void releaseVirtual(Player player) {
        virtualPlayers.remove(player.getUniqueId());
        if (virtual == null) {
            return;
        }
        RegisteredServer target = resolveTarget(player);
        virtual.release(player, target);

        if (target != null) {
            // Только диагностика: принудительно подключать нельзя — это ломает сессию лимбо
            // («invalid ping packet»). Подключением занимается LimboAPI.
            plugin.getServer().getScheduler()
                    .buildTask(plugin, () -> {
                        if (player.isActive() && player.getCurrentServer().isEmpty()
                                && !isInVirtualLimbo(player)) {
                            plugin.getLogger().warn("Игрок {} не подключился к {} после лимбо",
                                    player.getUsername(), target.getServerInfo().getName());
                        }
                    })
                    .delay(8, java.util.concurrent.TimeUnit.SECONDS)
                    .schedule();
        }
    }

    /**
     * Куда отправить игрока после входа: post-auth-server из конфига,
     * иначе последний сервер, иначе первый из try.
     */
    private RegisteredServer resolveTarget(Player player) {
        String configured = settings.getPostAuthServer();
        if (configured != null && !configured.isBlank()) {
            RegisteredServer server = plugin.getServer().getServer(configured).orElse(null);
            if (server != null) {
                return server;
            }
            plugin.getLogger().warn("post-auth-server '{}' не найден в velocity.toml", configured);
        }
        return getSavedServer(player).orElse(defaultServer());
    }

    // ------------------------------------------------------------------- server

    public String getLimboServerName() {
        return settings.getLimboServer();
    }

    public Optional<RegisteredServer> getLimboServer() {
        return plugin.getServer().getServer(settings.getLimboServer());
    }

    public boolean isLimboServer(RegisteredServer server) {
        return server != null
                && server.getServerInfo().getName().equalsIgnoreCase(settings.getLimboServer());
    }

    public boolean isInLimbo(Player player) {
        if (isInVirtualLimbo(player)) {
            return true;
        }
        if (isVirtualActive()) {
            return false;
        }
        return player.getCurrentServer()
                .map(ServerConnection::getServerInfo)
                .map(info -> info.getName().equalsIgnoreCase(settings.getLimboServer()))
                .orElse(false);
    }

    public void savePlayerState(Player player) {
        player.getCurrentServer()
                .map(ServerConnection::getServerInfo)
                .map(info -> info.getName())
                .filter(name -> !isServerLimboName(name))
                .ifPresent(name -> lastServers.put(player.getUniqueId(), name));
    }

    /**
     * В виртуальном лимбо limbo-server — обычный игровой сервер, а не лимбо.
     */
    private boolean isServerLimboName(String name) {
        return !isVirtualActive() && name.equalsIgnoreCase(settings.getLimboServer());
    }

    public void persistState(Player player) {
        UUID uuid = player.getUniqueId();
        String server = lastServers.get(uuid);
        if (server == null) {
            return;
        }
        try {
            databaseManager.saveLimboState(uuid, LimboState.ofServer(server, null));
        } catch (SQLException e) {
            plugin.getLogger().warn("Не удалось сохранить состояние лимбо для {}: {}",
                    player.getUsername(), e.getMessage());
        }
    }

    public void loadState(UUID uuid) {
        if (lastServers.containsKey(uuid)) {
            return;
        }
        try {
            LimboState state = databaseManager.loadLimboState(uuid);
            if (state != null && state.server() != null) {
                lastServers.put(uuid, state.server());
            }
        } catch (SQLException e) {
            plugin.getLogger().warn("Не удалось загрузить состояние лимбо для {}: {}", uuid, e.getMessage());
        }
    }

    public void deleteState(UUID uuid) {
        try {
            databaseManager.deleteLimboState(uuid);
        } catch (SQLException e) {
            plugin.getLogger().warn("Не удалось удалить состояние лимбо для {}: {}", uuid, e.getMessage());
        }
    }

    public void clearPlayer(UUID uuid) {
        lastServers.remove(uuid);
        virtualPlayers.remove(uuid);
    }

    public Optional<RegisteredServer> getSavedServer(Player player) {
        String name = lastServers.get(player.getUniqueId());
        if (name == null || isServerLimboName(name)) {
            return Optional.empty();
        }
        return plugin.getServer().getServer(name);
    }

    public void clearTransient(Player player) {
        if (isInLimbo(player)) {
            return;
        }
        lastServers.remove(player.getUniqueId());
    }

    public void connectToLimbo(Player player) {
        if (isVirtualActive()) {
            if (!spawnCaptcha(player)) {
                plugin.getLogger().warn("Не удалось отправить {} в виртуальное лимбо", player.getUsername());
                player.disconnect(messages.msg("error.limbo-unavailable"));
            }
            return;
        }
        RegisteredServer limbo = getLimboServer().orElse(null);
        if (limbo == null) {
            plugin.getLogger().warn("Сервер лимбо '{}' не найден, игрок {} отключён",
                    settings.getLimboServer(), player.getUsername());
            player.disconnect(messages.msg("error.limbo-unavailable"));
            return;
        }
        connect(player, limbo, true);
    }

    public void connectToSavedLocation(Player player) {
        RegisteredServer target = resolveTarget(player);
        if (target == null) {
            plugin.getLogger().warn("Не найден сервер для возврата игрока {}", player.getUsername());
            return;
        }
        connect(player, target, false);
    }

    /**
     * Прокси не хранит инвентарь игроков — метод сохранён для совместимости структуры плагина.
     */
    public void restoreInventory(Player player) {
        // инвентарь остаётся на backend-сервере
    }

    public void handleShutdown(Player player) {
        persistState(player);
    }

    public void clearAll() {
        lastServers.clear();
        virtualPlayers.clear();
        virtual = null;
    }

    private RegisteredServer defaultServer() {
        for (String name : plugin.getServer().getConfiguration().getAttemptConnectionOrder()) {
            if (isServerLimboName(name)) {
                continue;
            }
            RegisteredServer server = plugin.getServer().getServer(name).orElse(null);
            if (server != null) {
                return server;
            }
        }
        for (RegisteredServer server : plugin.getServer().getAllServers()) {
            if (isVirtualActive() || !isLimboServer(server)) {
                return server;
            }
        }
        return null;
    }

    private void connect(Player player, RegisteredServer server, boolean disconnectOnFailure) {
        player.createConnectionRequest(server).connect().thenAccept(result -> {
            if (!disconnectOnFailure || isConnected(result.getStatus())) {
                return;
            }
            plugin.getLogger().warn("Не удалось подключить игрока {} к серверу {}: {}",
                    player.getUsername(), server.getServerInfo().getName(), result.getStatus());
            plugin.runSync(() -> player.disconnect(messages.msg("error.limbo-unavailable")));
        });
    }

    private boolean isConnected(com.velocitypowered.api.proxy.ConnectionRequestBuilder.Status status) {
        return status == com.velocitypowered.api.proxy.ConnectionRequestBuilder.Status.SUCCESS
                || status == com.velocitypowered.api.proxy.ConnectionRequestBuilder.Status.ALREADY_CONNECTED
                || status == com.velocitypowered.api.proxy.ConnectionRequestBuilder.Status.CONNECTION_IN_PROGRESS;
    }
}
