package InfernoDynamics.pawsomeLoginVelocity.premium;

import InfernoDynamics.pawsomeLogin.common.premium.PremiumProvider;

import InfernoDynamics.pawsomeLoginVelocity.PawsomeLogin;
import InfernoDynamics.pawsomeLogin.common.config.PluginSettings;
import InfernoDynamics.pawsomeLogin.common.storage.AccountStore;
import InfernoDynamics.pawsomeLogin.common.storage.PlayerData;
import InfernoDynamics.pawsomeLoginVelocity.util.Permissions;
import com.velocitypowered.api.proxy.Player;

public class PremiumService {
    private static final String PREMIUM_NODE = "pawsomelogin.premium";

    private final PawsomeLogin plugin;
    private final PluginSettings settings;
    private final AccountStore accounts;
    private final PremiumProvider premiumProvider;

    public PremiumService(PawsomeLogin plugin, PluginSettings settings, AccountStore accounts) {
        this.plugin = plugin;
        this.settings = settings;
        this.accounts = accounts;
        this.premiumProvider = new PremiumProvider(plugin.getLogger());
    }

    public boolean isEnabled() {
        return settings.isPremiumEnabled();
    }

    public PremiumProvider getProvider() {
        return premiumProvider;
    }

    /**
     * На Velocity проверку лицензии выполняет сам прокси при online-mode=true:
     * Mojang подтверждает сессию ещё до входа, а UUID игрока становится настоящим Mojang UUID.
     */
    public void init() {
        if (!settings.isPremiumEnabled()) {
            return;
        }

        if (!plugin.getServer().getConfiguration().isOnlineMode()) {
            plugin.getLogger().warn("premium-auto-login требует online-mode=true в velocity.toml, "
                    + "проверка премиум-аккаунтов отключена");
            settings.setPremiumEnabled(false);
            return;
        }

        plugin.getLogger().info("Премиум-вход включён: лицензия проверяется прокси (online-mode=true)");
    }

    public void initLuckPerms() {
        if (!Permissions.luckPermsAvailable()) {
            plugin.getLogger().info("LuckPerms не найден, право {} выдаваться не будет", PREMIUM_NODE);
            return;
        }
        plugin.getLogger().info("LuckPerms подключён: премиум-игрокам выдаётся право {}", PREMIUM_NODE);
    }

    public void updateRole(Player player) {
        if (!Permissions.luckPermsAvailable()) {
            return;
        }
        PlayerData data = accounts.get(player.getUniqueId());
        boolean premium = data != null && data.isPremium();
        Permissions.updatePremiumRole(player, premium, plugin.getLogger());
    }

    public boolean tryAutoLogin(Player player) {
        if (!settings.isPremiumEnabled()) {
            return false;
        }

        PlayerData data = accounts.get(player.getUniqueId());
        if (data == null || !data.isPremium() || !data.premiumUUID.equals(player.getUniqueId())) {
            return false;
        }

        plugin.getLogger().info("Автовход премиум-игрока {} ({})",
                player.getUsername(), data.premiumUUID);
        return true;
    }

    public void shutdown() {
        // подписки на LuckPerms здесь не держим
    }
}
