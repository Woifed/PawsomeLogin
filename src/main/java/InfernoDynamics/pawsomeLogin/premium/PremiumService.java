package InfernoDynamics.pawsomeLogin.premium;

import InfernoDynamics.pawsomeLogin.config.PluginSettings;
import InfernoDynamics.pawsomeLogin.storage.AccountStore;
import InfernoDynamics.pawsomeLogin.storage.PlayerData;
import com.github.retrooper.packetevents.PacketEvents;
import net.luckperms.api.LuckPerms;
import net.luckperms.api.LuckPermsProvider;
import net.luckperms.api.node.Node;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.net.SocketAddress;
import java.util.logging.Logger;

public class PremiumService {
    private static final String PREMIUM_NODE = "pawsomelogin.premium";

    private final JavaPlugin plugin;
    private final PluginSettings settings;
    private final AccountStore accounts;
    private final PremiumProvider premiumProvider;

    private PremiumEncryptionManager encryptionManager;
    private PremiumPacketListener packetListener;
    private boolean luckPermsEnabled;

    public PremiumService(JavaPlugin plugin, PluginSettings settings, AccountStore accounts) {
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

    public void init() {
        if (!settings.isPremiumEnabled()) {
            return;
        }

        if (plugin.getServer().getOnlineMode()) {
            plugin.getLogger().warning("premium-auto-login требует online-mode=false в server.properties, "
                    + "проверка премиум-аккаунтов отключена");
            settings.setPremiumEnabled(false);
            return;
        }

        settings.setPremiumVerifyIp(plugin.getConfig().getBoolean("premium-verify-ip", false));

        try {
            if (PacketEvents.getAPI() == null) {
                plugin.getLogger().warning("API PacketEvents не найден. Установите плагин PacketEvents, "
                        + "чтобы включить проверку премиум-аккаунтов. Проверка отключена.");
                settings.setPremiumEnabled(false);
                return;
            }

            encryptionManager = new PremiumEncryptionManager(plugin.getLogger());
            packetListener = new PremiumPacketListener(encryptionManager, plugin.getLogger(),
                    settings.isPremiumVerifyIp());
            packetListener.setPremiumCheck(name ->
                    accounts.isPremiumAccount(name) || accounts.hasPendingPremiumLink(name));
            packetListener.setPremiumVerifier(accounts::verifyPremium);
            packetListener.setLinkCompleter(accounts::completePendingPremiumLink);
            PacketEvents.getAPI().getEventManager().registerListener(packetListener);

            plugin.getLogger().info("Проверка премиум-аккаунтов включена");
        } catch (NoClassDefFoundError e) {
            if (e.getMessage() != null && e.getMessage().contains("packetevents")) {
                plugin.getLogger().warning("Плагин PacketEvents не установлен, проверка премиум-аккаунтов отключена. "
                        + "Установите PacketEvents и установите premium-auto-login: true, чтобы включить её.");
            } else {
                plugin.getLogger().severe("Не удалось включить проверку премиум-аккаунтов: " + e);
            }
            disable();
        } catch (Throwable t) {
            plugin.getLogger().severe("Не удалось включить проверку премиум-аккаунтов: " + t);
            disable();
        }
    }

    public void initLuckPerms() {
        if (plugin.getServer().getPluginManager().getPlugin("LuckPerms") == null) {
            return;
        }
        try {
            LuckPermsProvider.get();
            luckPermsEnabled = true;
            plugin.getLogger().info("LuckPerms подключён: премиум-игрокам выдаётся право "
                    + PREMIUM_NODE);
        } catch (Throwable t) {
            plugin.getLogger().warning("API LuckPerms недоступно, право " + PREMIUM_NODE
                    + " не будет выдаваться: " + t);
        }
    }

    public void updateRole(Player player) {
        if (!luckPermsEnabled) {
            return;
        }
        PlayerData data = accounts.get(player.getUniqueId());
        boolean premium = data != null && data.isPremium();
        try {
            LuckPerms api = LuckPermsProvider.get();
            api.getUserManager().loadUser(player.getUniqueId()).thenAccept(user -> {
                Node node = Node.builder(PREMIUM_NODE).build();
                if (premium) {
                    user.data().add(node);
                } else {
                    user.data().remove(node);
                }
                api.getUserManager().saveUser(user);
            }).exceptionally(e -> {
                plugin.getLogger().warning("Не удалось обновить право " + PREMIUM_NODE + " для "
                        + player.getName() + ": " + e.getMessage());
                return null;
            });
        } catch (Throwable t) {
            plugin.getLogger().warning("Не удалось обновить право " + PREMIUM_NODE + " для "
                    + player.getName() + ": " + t.getMessage());
        }
    }

    public boolean tryAutoLogin(Player player) {
        if (!settings.isPremiumEnabled() || packetListener == null) {
            return false;
        }

        PremiumPacketListener.VerifiedLogin verified = packetListener.takeVerified(
                PremiumPacketListener.addressKey(player.getAddress()), player.getName());
        PlayerData data = accounts.get(player.getUniqueId());
        if (verified == null || data == null
                || !data.isPremium()
                || !verified.mojangUuid().equals(data.premiumUUID)) {
            return false;
        }

        Logger logger = plugin.getLogger();
        logger.info("Автовход премиум-игрока " + player.getName()
                + " (" + verified.mojangUuid() + ")");
        return true;
    }

    public void removeVerified(SocketAddress address) {
        if (!settings.isPremiumEnabled() || packetListener == null) {
            return;
        }
        packetListener.removeVerified(PremiumPacketListener.addressKey(address));
    }

    public void shutdown() {
        if (packetListener != null) {
            try {
                PacketEvents.getAPI().getEventManager().unregisterListener(packetListener);
            } catch (Throwable ignored) {
            }
            packetListener.close();
            packetListener = null;
        }
    }

    private void disable() {
        settings.setPremiumEnabled(false);
        encryptionManager = null;
        packetListener = null;
    }
}
