package InfernoDynamics.pawsomeLogin.auth;

import InfernoDynamics.pawsomeLogin.captcha.CaptchaManager;
import InfernoDynamics.pawsomeLogin.common.auth.AuthFlow;
import InfernoDynamics.pawsomeLogin.common.auth.PlayerStateStore;
import InfernoDynamics.pawsomeLogin.common.auth.ReminderService;
import InfernoDynamics.pawsomeLogin.common.config.PluginSettings;
import InfernoDynamics.pawsomeLogin.common.platform.AuthPlayer;
import InfernoDynamics.pawsomeLogin.limbo.LimboManager;
import InfernoDynamics.pawsomeLogin.platform.PaperPlatform;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.UUID;

public class AuthService implements AuthFlow {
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
            reminders.start(uuid);
        } else {
            captcha.scheduleCreation(player);
        }
    }

    public void restorePlayer(Player player) {
        UUID uuid = player.getUniqueId();

        limbo.restoreInventory(player);

        for (Player onlinePlayer : org.bukkit.Bukkit.getOnlinePlayers()) {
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

    /** Вызывается общим ядром после успешного /login или /register. */
    @Override
    public void restorePlayer(AuthPlayer player) {
        Player handle = PaperPlatform.unwrap(player);
        if (handle != null) {
            restorePlayer(handle);
        }
    }
}
