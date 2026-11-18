package InfernoDynamics.pawsomeLoginVelocity.auth;

import InfernoDynamics.pawsomeLogin.common.auth.AuthFlow;
import InfernoDynamics.pawsomeLogin.common.auth.PlayerStateStore;
import InfernoDynamics.pawsomeLogin.common.auth.ReminderService;
import InfernoDynamics.pawsomeLogin.common.auth.SessionManager;
import InfernoDynamics.pawsomeLogin.common.platform.AuthPlayer;
import InfernoDynamics.pawsomeLoginVelocity.PawsomeLogin;
import InfernoDynamics.pawsomeLoginVelocity.captcha.CaptchaManager;
import InfernoDynamics.pawsomeLogin.common.config.PluginSettings;
import InfernoDynamics.pawsomeLoginVelocity.limbo.LimboManager;
import InfernoDynamics.pawsomeLogin.common.message.MessageService;
import InfernoDynamics.pawsomeLoginVelocity.platform.VelocityPlatform;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.scheduler.ScheduledTask;

import java.net.InetSocketAddress;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

public class AuthService implements AuthFlow {
    private final PawsomeLogin plugin;
    private final PluginSettings settings;
    private final LimboManager limbo;
    private final CaptchaManager captcha;
    private final ReminderService reminders;
    private final PlayerStateStore states;
    private final MessageService messages;
    private final SessionManager sessions;
    private final Map<UUID, ScheduledTask> timeouts = new ConcurrentHashMap<>();

    public AuthService(PawsomeLogin plugin, PluginSettings settings,
                       LimboManager limbo, CaptchaManager captcha,
                       ReminderService reminders, PlayerStateStore states,
                       MessageService messages, SessionManager sessions) {
        this.plugin = plugin;
        this.settings = settings;
        this.limbo = limbo;
        this.captcha = captcha;
        this.reminders = reminders;
        this.states = states;
        this.messages = messages;
        this.sessions = sessions;
    }

    public void startAuthProcess(Player player, UUID uuid) {
        captcha.startCaptcha(player);
        scheduleTimeout(player, uuid);
    }

    public void restorePlayer(Player player) {
        UUID uuid = player.getUniqueId();

        // Прокси не управляет инвентарём игрока — предметы остаются на backend-серверах.
        limbo.restoreInventory(player);

        states.set(uuid, PlayerStateStore.AUTHENTICATED);

        if (limbo.isInVirtualLimbo(player)) {
            if (settings.isPostAuthReconnect()) {
                // LimboAPI на 1.21.11 ломает передачу игрока из лимбо на бэкенд,
                // поэтому выпускаем так же, как LimboFilter: сохраняем сессию и просим перезайти.
                String ip = addressOf(player);
                if (ip != null) {
                    sessions.store(uuid, ip);
                }
                limbo.clearPlayer(uuid);
                captcha.cleanupOnRestore(uuid);
                reminders.stop(uuid);
                cancelTimeout(uuid);
                player.disconnect(messages.msg("kick.auth-success"));
                return;
            }
            limbo.releaseVirtual(player);
        } else {
            boolean hasServer = player.getCurrentServer().isPresent();
            if (hasServer) {
                // Игрок уже в лимбо — снимаем капчу и возвращаем на прежний сервер.
                captcha.releaseBackend(player);
                limbo.connectToSavedLocation(player);
                limbo.clearPlayer(uuid);
            }
            // Если сервера ещё нет, начальное подключение выберет RestrictionListener
            // (PlayerChooseInitialServerEvent) с учётом сохранённого сервера.
        }

        captcha.cleanupOnRestore(uuid);
        limbo.deleteState(uuid);

        reminders.stop(uuid);
        cancelTimeout(uuid);
    }

    public void scheduleTimeout(Player player, UUID uuid) {
        cancelTimeout(uuid);
        int seconds = settings.getAuthTimeoutSeconds();
        if (seconds <= 0) {
            return;
        }
        ScheduledTask task = plugin.getServer().getScheduler()
                .buildTask(plugin, () -> {
                    timeouts.remove(uuid);
                    if (!player.isActive() || states.isAuthenticated(uuid)) {
                        return;
                    }
                    player.disconnect(messages.msg("kick.auth-timeout"));
                })
                .delay(seconds, TimeUnit.SECONDS)
                .schedule();
        timeouts.put(uuid, task);
    }

    public void cancelTimeout(UUID uuid) {
        ScheduledTask task = timeouts.remove(uuid);
        if (task != null) {
            task.cancel();
        }
    }

    /** Вызывается общим ядром после успешного /login или /register. */
    @Override
    public void restorePlayer(AuthPlayer player) {
        Player handle = VelocityPlatform.unwrap(player);
        if (handle != null) {
            restorePlayer(handle);
        }
    }

    public void clearTimeouts() {
        timeouts.values().forEach(ScheduledTask::cancel);
        timeouts.clear();
    }

    private String addressOf(Player player) {
        InetSocketAddress address = player.getRemoteAddress();
        if (address == null || address.getAddress() == null) {
            return null;
        }
        return address.getAddress().getHostAddress();
    }
}
