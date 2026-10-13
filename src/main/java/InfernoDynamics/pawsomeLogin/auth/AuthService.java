package InfernoDynamics.pawsomeLogin.auth;

import InfernoDynamics.pawsomeLogin.captcha.CaptchaManager;
import InfernoDynamics.pawsomeLogin.config.PluginSettings;
import InfernoDynamics.pawsomeLogin.limbo.LimboManager;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.UUID;

public class AuthService {
    private final JavaPlugin plugin;
    private final PluginSettings settings;
    private final LimboManager limbo;
    private final CaptchaManager captcha;
    private final ReminderService reminders;
    private final PlayerStateStore states;

    public AuthService(JavaPlugin plugin, PluginSettings settings,
                       LimboManager limbo, CaptchaManager captcha,
                       ReminderService reminders, PlayerStateStore states) {
        this.plugin = plugin;
        this.settings = settings;
        this.limbo = limbo;
        this.captcha = captcha;
        this.reminders = reminders;
        this.states = states;
    }

    public void startAuthProcess(Player player, UUID uuid) {
        if (!settings.isCaptchaEnabled()) {
            captcha.setPassed(uuid, true);
            reminders.start(player);
        } else {
            captcha.scheduleCreation(player);
        }
    }

    public void restorePlayer(Player player) {
        UUID uuid = player.getUniqueId();

        limbo.restoreInventory(player);

        for (Player onlinePlayer : Bukkit.getOnlinePlayers()) {
            if (onlinePlayer == player) continue;
            onlinePlayer.showPlayer(plugin, player);
            player.showPlayer(plugin, onlinePlayer);
        }

        limbo.teleportToSavedLocation(player);
        states.set(uuid, PlayerStateStore.AUTHENTICATED);

        limbo.clearPlayer(uuid);
        captcha.cleanupOnRestore(uuid);
        limbo.deleteState(uuid);

        reminders.stop(uuid);
    }
}
