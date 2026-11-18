package InfernoDynamics.pawsomeLoginVelocity.listeners;

import InfernoDynamics.pawsomeLoginVelocity.PawsomeLogin;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.proxy.Player;
import net.elytrium.limboapi.api.event.LoginLimboRegisterEvent;

import java.util.UUID;

/**
 * Перехватывает вход и, если игрок не авторизован, держит его в виртуальном лимбо LimboAPI.
 * Регистрируется только при limbo-mode: virtual.
 */
public class VirtualLimboListener {

    private final PawsomeLogin plugin;
    private final AuthListener auth;

    public VirtualLimboListener(PawsomeLogin plugin, AuthListener auth) {
        this.plugin = plugin;
        this.auth = auth;
    }

    @Subscribe
    public void onLoginLimbo(LoginLimboRegisterEvent event) {
        Player player = event.getPlayer();

        auth.prepare(player);

        if (auth.tryInstantAuth(player)) {
            // Недавняя сессия или премиум-аккаунт — держать в лимбо не нужно.
            return;
        }

        event.addOnJoinCallback(() -> {
            if (!player.isActive()) {
                return;
            }
            UUID uuid = player.getUniqueId();
            if (plugin.getStateStore().isAuthenticated(uuid)) {
                return;
            }
            plugin.getCaptchaManager().startCaptcha(player);
            plugin.getAuthService().scheduleTimeout(player, uuid);
        });
    }
}
