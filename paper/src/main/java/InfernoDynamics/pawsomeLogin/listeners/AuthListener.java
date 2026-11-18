package InfernoDynamics.pawsomeLogin.listeners;

import InfernoDynamics.pawsomeLogin.auth.AuthService;
import InfernoDynamics.pawsomeLogin.common.auth.LoginAttemptTracker;
import InfernoDynamics.pawsomeLogin.common.auth.PlayerStateStore;
import InfernoDynamics.pawsomeLogin.common.auth.ReminderService;
import InfernoDynamics.pawsomeLogin.common.auth.SessionManager;
import InfernoDynamics.pawsomeLogin.captcha.CaptchaManager;
import InfernoDynamics.pawsomeLogin.common.config.PluginSettings;
import InfernoDynamics.pawsomeLogin.limbo.LimboManager;
import InfernoDynamics.pawsomeLogin.common.message.MessageService;
import InfernoDynamics.pawsomeLogin.premium.PremiumService;
import InfernoDynamics.pawsomeLogin.common.storage.AccountStore;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerLoginEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.UUID;

public class AuthListener implements Listener {
    private final JavaPlugin plugin;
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

    public AuthListener(JavaPlugin plugin, PluginSettings settings, MessageService messages,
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

    @EventHandler
    public void onPlayerLogin(PlayerLoginEvent event) {
        Player existing = Bukkit.getPlayer(event.getPlayer().getName());
        if (existing != null && existing.isOnline()) {
            event.disallow(PlayerLoginEvent.Result.KICK_OTHER,
                    LegacyComponentSerializer.legacySection().serialize(messages.msg("error.already-online")));
        }
    }

    @EventHandler
    public void onPlayerMove(PlayerMoveEvent event) {
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();
        String state = states.get(uuid);

        if (!player.getWorld().equals(limbo.getLimboWorld())) {
            if (state != null && !PlayerStateStore.AUTHENTICATED.equals(state)) {
                limbo.savePlayerState(player);
                limbo.teleportToLimbo(player);
                authService.startAuthProcess(player, uuid);
                event.setCancelled(true);
                return;
            }
            return;
        }

        if (PlayerStateStore.AUTHENTICATED.equals(state)) {
            limbo.teleportToSavedLocation(player);
            player.sendMessage(messages.msg("success.restored-from-limbo"));
            event.setCancelled(true);
            return;
        }

        boolean shouldRestrictMovement = (settings.isCaptchaEnabled() && !captcha.isPassed(uuid))
                || !PlayerStateStore.AUTHENTICATED.equals(state);

        if (shouldRestrictMovement) {
            Location from = event.getFrom();
            Location to = event.getTo();

            if (to != null && (from.getX() != to.getX()
                    || from.getY() != to.getY()
                    || from.getZ() != to.getZ())) {
                player.teleport(limbo.getLimboSpawn());
                event.setCancelled(true);
            }
        }
    }

    @EventHandler
    public void onPlayerRespawn(PlayerRespawnEvent event) {
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();

        String state = states.get(uuid);
        if (state == null || !PlayerStateStore.AUTHENTICATED.equals(state)) {
            event.setRespawnLocation(limbo.getLimboSpawn());
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (player.isOnline() && !states.isAuthenticated(uuid)) {
                    limbo.teleportToLimbo(player);
                    authService.startAuthProcess(player, uuid);
                }
            }, 5);
        }
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();

        if (player.isInsideVehicle()) {
            player.leaveVehicle();
        }
        captcha.reset(uuid);
        limbo.loadState(uuid);

        if (accounts.contains(uuid)) {
            states.set(uuid, PlayerStateStore.REGISTERED);
            accounts.rememberUsername(player.getUniqueId(), player.getName());
        } else {
            states.set(uuid, PlayerStateStore.UNREGISTERED);
        }
        premium.updateRole(player);

        if (accounts.takeRecentlyLinked(uuid)) {
            player.sendMessage(messages.msg("success.premium-linked"));
        }

        limbo.savePlayerState(player);

        String currentIP = player.getAddress().getAddress().getHostAddress();
        if (sessions.checkAndConsume(uuid, currentIP)) {
            authService.restorePlayer(player);
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (player.isOnline()) {
                    player.sendMessage(messages.msg("success.recent-session"));
                }
            }, 20);
            return;
        }

        if (premium.tryAutoLogin(player)) {
            authService.restorePlayer(player);
            player.sendMessage(messages.msg("success.premium-login"));
            return;
        }

        limbo.teleportToLimbo(player);
        authService.startAuthProcess(player, uuid);
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        if (player.isInsideVehicle()) {
            player.leaveVehicle();
        }
        UUID uuid = player.getUniqueId();

        boolean authenticated = states.isAuthenticated(uuid);
        if (!authenticated) {
            limbo.persistState(player);
        }

        premium.removeVerified(player.getAddress());

        limbo.clearTransient(player);

        if (authenticated) {
            sessions.store(uuid, player.getAddress().getAddress().getHostAddress());
        } else {
            sessions.clear(uuid);
        }

        captcha.cleanupOnQuit(uuid);
        states.cleanup(uuid);
        loginAttempts.cleanup(uuid);
        reminders.stop(uuid);
    }
}
