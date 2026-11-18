package InfernoDynamics.pawsomeLoginVelocity.listeners;

import InfernoDynamics.pawsomeLoginVelocity.PawsomeLogin;
import InfernoDynamics.pawsomeLoginVelocity.auth.AuthService;
import InfernoDynamics.pawsomeLogin.common.auth.LoginAttemptTracker;
import InfernoDynamics.pawsomeLogin.common.auth.PlayerStateStore;
import InfernoDynamics.pawsomeLogin.common.auth.ReminderService;
import InfernoDynamics.pawsomeLogin.common.auth.SessionManager;
import InfernoDynamics.pawsomeLoginVelocity.captcha.CaptchaManager;
import InfernoDynamics.pawsomeLogin.common.config.PluginSettings;
import InfernoDynamics.pawsomeLoginVelocity.limbo.LimboManager;
import InfernoDynamics.pawsomeLogin.common.message.MessageService;
import InfernoDynamics.pawsomeLoginVelocity.premium.PremiumService;
import InfernoDynamics.pawsomeLogin.common.storage.AccountStore;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.connection.PostLoginEvent;
import com.velocitypowered.api.event.player.ServerConnectedEvent;
import com.velocitypowered.api.proxy.Player;

import java.net.InetSocketAddress;
import java.util.UUID;

public class AuthListener {
    private final PawsomeLogin plugin;
    private final PluginSettings settings;
    private final MessageService messages;
    private final PlayerStateStore states;
    private final LimboManager limbo;
    private final CaptchaManager captcha;
    private final SessionManager sessions;
    private final AccountStore accounts;
    private final PremiumService premium;
    private final AuthService authService;
    private final LoginAttemptTracker loginAttempts;
    private final ReminderService reminders;

    public AuthListener(PawsomeLogin plugin, PluginSettings settings, MessageService messages,
                        PlayerStateStore states, LimboManager limbo, CaptchaManager captcha,
                        SessionManager sessions, AccountStore accounts, PremiumService premium,
                        AuthService authService, LoginAttemptTracker loginAttempts,
                        ReminderService reminders) {
        this.plugin = plugin;
        this.settings = settings;
        this.messages = messages;
        this.states = states;
        this.limbo = limbo;
        this.captcha = captcha;
        this.sessions = sessions;
        this.accounts = accounts;
        this.premium = premium;
        this.authService = authService;
        this.loginAttempts = loginAttempts;
        this.reminders = reminders;
    }

    /**
     * Начальное состояние игрока: аккаунт есть/нет, премиум-роль, сохранённый сервер.
     */
    public void prepare(Player player) {
        UUID uuid = player.getUniqueId();

        plugin.getLogger().info("Игрок {} зашёл с протоколом {} ({})",
                player.getUsername(),
                player.getProtocolVersion().getProtocol(),
                player.getProtocolVersion().getMostRecentSupportedVersion());

        captcha.reset(uuid);
        limbo.loadState(uuid);

        if (accounts.contains(uuid)) {
            states.set(uuid, PlayerStateStore.REGISTERED);
            accounts.rememberUsername(player.getUniqueId(), player.getUsername());
        } else {
            states.set(uuid, PlayerStateStore.UNREGISTERED);
        }
        premium.updateRole(player);

        if (accounts.takeRecentlyLinked(uuid)) {
            player.sendMessage(messages.msg("success.premium-linked"));
        }
    }

    /**
     * Вход без пароля: недавняя сессия с того же IP или привязанный премиум-аккаунт.
     */
    public boolean tryInstantAuth(Player player) {
        UUID uuid = player.getUniqueId();

        String currentIP = addressOf(player);
        if (currentIP != null && sessions.checkAndConsume(uuid, currentIP)) {
            states.set(uuid, PlayerStateStore.AUTHENTICATED);
            player.sendMessage(messages.msg("success.recent-session"));
            return true;
        }

        if (premium.tryAutoLogin(player)) {
            states.set(uuid, PlayerStateStore.AUTHENTICATED);
            player.sendMessage(messages.msg("success.premium-login"));
            return true;
        }

        return false;
    }

    @Subscribe
    public void onPlayerJoin(PostLoginEvent event) {
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();

        if (states.get(uuid) == null) {
            prepare(player);
        }

        if (states.isAuthenticated(uuid)) {
            // Сессия/премиум из LoginLimboRegisterEvent — сервер выберет PlayerChooseInitialServerEvent.
            return;
        }

        if (tryInstantAuth(player)) {
            authService.restorePlayer(player);
            return;
        }

        if (limbo.isVirtualActive() && limbo.isInVirtualLimbo(player)) {
            return;
        }

        limbo.connectToLimbo(player);
        authService.startAuthProcess(player, uuid);
    }

    @Subscribe
    public void onServerConnected(ServerConnectedEvent event) {
        limbo.savePlayerState(event.getPlayer());
    }

    @Subscribe
    public void onPlayerQuit(DisconnectEvent event) {
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();

        boolean authenticated = states.isAuthenticated(uuid);
        if (!authenticated) {
            limbo.persistState(player);
        }

        limbo.clearTransient(player);

        String currentIP = addressOf(player);
        if (authenticated && currentIP != null) {
            sessions.store(uuid, currentIP);
        } else {
            sessions.clear(uuid);
        }

        captcha.cleanupOnQuit(uuid);
        states.cleanup(uuid);
        loginAttempts.cleanup(uuid);
        reminders.stop(uuid);
        authService.cancelTimeout(uuid);
    }

    private String addressOf(Player player) {
        InetSocketAddress address = player.getRemoteAddress();
        if (address == null || address.getAddress() == null) {
            return null;
        }
        return address.getAddress().getHostAddress();
    }
}
