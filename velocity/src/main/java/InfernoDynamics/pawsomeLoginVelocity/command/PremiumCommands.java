package InfernoDynamics.pawsomeLoginVelocity.command;

import InfernoDynamics.pawsomeLoginVelocity.PawsomeLogin;
import InfernoDynamics.pawsomeLogin.common.auth.PlayerStateStore;
import InfernoDynamics.pawsomeLogin.common.config.PluginSettings;
import InfernoDynamics.pawsomeLogin.common.message.MessageService;
import InfernoDynamics.pawsomeLogin.common.premium.PremiumProvider;
import InfernoDynamics.pawsomeLoginVelocity.premium.PremiumService;
import InfernoDynamics.pawsomeLogin.common.storage.AccountStore;
import InfernoDynamics.pawsomeLogin.common.storage.DatabaseManager;
import InfernoDynamics.pawsomeLogin.common.storage.PlayerData;
import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.proxy.Player;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

public class PremiumCommands {
    private record PendingConfirm(String action, long timestamp) {}

    private static final long CONFIRM_TTL_MS = 60_000L;

    private final PawsomeLogin plugin;
    private final PluginSettings settings;
    private final MessageService messages;
    private final PlayerStateStore states;
    private final AccountStore accounts;
    private final DatabaseManager databaseManager;
    private final PremiumService premium;
    private final Map<UUID, PendingConfirm> pendingConfirms = new java.util.concurrent.ConcurrentHashMap<>();

    public PremiumCommands(PawsomeLogin plugin, PluginSettings settings, MessageService messages,
                           PlayerStateStore states, AccountStore accounts,
                           DatabaseManager databaseManager, PremiumService premium) {
        this.plugin = plugin;
        this.settings = settings;
        this.messages = messages;
        this.states = states;
        this.accounts = accounts;
        this.databaseManager = databaseManager;
        this.premium = premium;
    }

    public boolean handle(CommandSource sender, String[] args) {
        if (sender instanceof Player player) {
            return handlePlayer(player, args);
        }
        return handleConsole(sender, args);
    }

    private boolean handlePlayer(Player player, String[] args) {
        if (!settings.isPremiumEnabled()) {
            plugin.getLogger().info("Игрок {} ввёл /premium, но премиум-вход отключён "
                    + "(premium-auto-login=false)", player.getUsername());
            player.sendMessage(messages.msg("error.premium-not-available"));
            return true;
        }

        if (!states.isAuthenticated(player.getUniqueId())) {
            player.sendMessage(messages.msg("error.not-authenticated"));
            return true;
        }

        if (args.length < 1) {
            player.sendMessage(messages.msg("usage.premium"));
            return true;
        }

        String subCommand = args[0].toLowerCase(Locale.ROOT);

        if (subCommand.equals("confirm")) {
            if (args.length < 2
                    || !(args[1].equalsIgnoreCase("link") || args[1].equalsIgnoreCase("unlink"))) {
                player.sendMessage(messages.msg("usage.premium"));
            } else {
                confirm(player, args[1].toLowerCase(Locale.ROOT));
            }
        } else if (subCommand.equals("link")) {
            if (args.length < 2) {
                PlayerData data = accounts.get(player.getUniqueId());
                if (data != null && data.isPremium()) {
                    player.sendMessage(messages.msg("error.premium-link-already"));
                } else {
                    prompt(player, "link");
                }
            } else {
                link(player, args);
            }
        } else if (subCommand.equals("unlink")) {
            if (args.length < 2) {
                PlayerData data = accounts.get(player.getUniqueId());
                if (data == null || !data.isPremium()) {
                    player.sendMessage(messages.msg("error.premium-unlink-already"));
                } else {
                    prompt(player, "unlink");
                }
            } else if (args[1].equalsIgnoreCase(player.getUsername())) {
                unlink(player);
            } else if (InfernoDynamics.pawsomeLoginVelocity.util.Permissions.has(player,
                    "pawsomelogin.premium.unlink.other")) {
                unlinkByName(player, args[1]);
            } else {
                player.sendMessage(messages.msg("error.no-permission"));
            }
        } else {
            player.sendMessage(messages.msg("usage.premium"));
        }

        return true;
    }

    private boolean handleConsole(CommandSource sender, String[] args) {
        if (args.length < 1) {
            sender.sendMessage(messages.msg("usage.premium"));
            return true;
        }

        String subCommand = args[0].toLowerCase(Locale.ROOT);

        if (subCommand.equals("unlink")) {
            if (args.length < 2) {
                sender.sendMessage(messages.msg("usage.premium"));
                return true;
            }
            unlinkByName(sender, args[1]);
        } else if (subCommand.equals("link") || subCommand.equals("confirm")) {
            sender.sendMessage(messages.msg("error.command-only-players"));
        } else {
            sender.sendMessage(messages.msg("usage.premium"));
        }

        return true;
    }

    public List<String> tabComplete(CommandSource sender, String[] args) {
        String prefix = args.length >= 1 ? args[args.length - 1] : "";

        if (args.length <= 1) {
            return filter(List.of("link", "unlink"), prefix);
        }

        String subCommand = args[0].toLowerCase(Locale.ROOT);

        if (args.length == 2) {
            if (subCommand.equals("link")) {
                return sender instanceof Player player
                        ? filter(List.of(player.getUsername()), prefix)
                        : List.of();
            }
            if (subCommand.equals("unlink")) {
                if (sender instanceof Player player
                        && !InfernoDynamics.pawsomeLoginVelocity.util.Permissions.has(player,
                        "pawsomelogin.premium.unlink.other")) {
                    return filter(List.of(player.getUsername()), prefix);
                }
                List<String> names = new ArrayList<>();
                for (Map.Entry<UUID, PlayerData> entry : accounts.entries()) {
                    if (entry.getValue() != null && entry.getValue().isPremium()
                            && entry.getValue().username != null) {
                        names.add(entry.getValue().username);
                    }
                }
                return filter(names, prefix);
            }
        }

        return List.of();
    }

    private static List<String> filter(Collection<String> options, String prefix) {
        String lowerPrefix = prefix.toLowerCase(Locale.ROOT);
        List<String> result = new ArrayList<>();
        for (String option : options) {
            if (option.toLowerCase(Locale.ROOT).startsWith(lowerPrefix)) {
                result.add(option);
            }
        }
        Collections.sort(result);
        return result;
    }

    private void prompt(Player player, String action) {
        long now = System.currentTimeMillis();
        pendingConfirms.entrySet().removeIf(entry -> now - entry.getValue().timestamp() > CONFIRM_TTL_MS);
        pendingConfirms.put(player.getUniqueId(), new PendingConfirm(action, now));
        player.sendMessage(messages.msg(action.equals("link")
                ? "info.premium-link-confirm"
                : "info.premium-unlink-confirm"));
    }

    private void confirm(Player player, String action) {
        PendingConfirm pending = pendingConfirms.remove(player.getUniqueId());
        if (pending == null
                || !pending.action().equals(action)
                || System.currentTimeMillis() - pending.timestamp() > CONFIRM_TTL_MS) {
            player.sendMessage(messages.msg("error.premium-confirm-expired"));
            return;
        }

        if (action.equals("link")) {
            link(player, new String[]{"link", player.getUsername()});
        } else {
            unlink(player);
        }
    }

    private void link(Player player, String[] args) {
        UUID uuid = player.getUniqueId();
        String targetName = args.length >= 2 ? args[1] : player.getUsername();
        if (!targetName.equalsIgnoreCase(player.getUsername())) {
            player.sendMessage(messages.msg("error.premium-name-mismatch"));
            return;
        }

        PlayerData data = accounts.get(uuid);
        if (data == null) {
            player.sendMessage(messages.msg("error.not-registered"));
            return;
        }

        if (data.isPremium()) {
            player.sendMessage(messages.msg("error.premium-link-already"));
            return;
        }

        if (!plugin.getServer().getConfiguration().isOnlineMode() || !player.isOnlineMode()) {
            player.sendMessage(messages.msg("error.premium-link-online-mode"));
            return;
        }

        plugin.runAsync(() -> {
            PremiumProvider.PremiumUser premiumUser = premium.getProvider().getUserForName(targetName);

            plugin.runSync(() -> {
                if (!player.isActive()) return;

                if (premiumUser == null || !premiumUser.uuid().equals(uuid)) {
                    player.sendMessage(messages.msg("error.premium-not-premium"));
                    return;
                }

                if (accounts.isPremiumLinkedToOther(premiumUser.uuid(), uuid)) {
                    player.sendMessage(messages.msg("error.premium-already-linked"));
                    return;
                }

                PlayerData latest = accounts.get(uuid);
                if (latest == null) {
                    player.sendMessage(messages.msg("error.not-registered"));
                    return;
                }

                if (latest.isPremium()) {
                    player.sendMessage(messages.msg("error.premium-link-already"));
                    return;
                }

                plugin.runAsync(() -> {
                    try {
                        databaseManager.updatePremiumUUID(uuid, premiumUser.uuid());
                    } catch (SQLException e) {
                        plugin.getLogger().warn("Не удалось сохранить премиум UUID для {}: {}",
                                player.getUsername(), e.getMessage());
                        plugin.runSync(() -> player.sendMessage(messages.msg("error.change-password-error")));
                        return;
                    }
                    plugin.runSync(() -> {
                        PlayerData updated = accounts.get(uuid);
                        if (updated != null) {
                            accounts.put(uuid, new PlayerData(updated.passwordHash,
                                    premiumUser.uuid(), updated.username));
                        }
                        player.sendMessage(messages.msg("success.premium-linked"));
                        premium.updateRole(player);
                    });
                });
            });
        });
    }

    private void unlink(Player player) {
        UUID uuid = player.getUniqueId();
        PlayerData data = accounts.get(uuid);
        if (data == null || !data.isPremium()) {
            player.sendMessage(messages.msg("error.premium-unlink-already"));
            return;
        }

        plugin.runAsync(() -> {
            try {
                databaseManager.updatePremiumUUID(uuid, null);
                plugin.runSync(() -> {
                    PlayerData latest = accounts.get(uuid);
                    if (latest != null) {
                        accounts.put(uuid, new PlayerData(latest.passwordHash, null, latest.username));
                    }
                    player.sendMessage(messages.msg("success.premium-unlinked"));
                    premium.updateRole(player);
                    player.disconnect(messages.msg("kick.premium-unlink"));
                });
            } catch (SQLException e) {
                plugin.getLogger().warn("Не удалось отвязать премиум UUID для {}: {}",
                        player.getUsername(), e.getMessage());
                plugin.runSync(() -> player.sendMessage(messages.msg("error.change-password-error")));
            }
        });
    }

    private void unlinkByName(CommandSource sender, String targetName) {
        UUID uuid = accounts.findUuidByName(targetName);
        PlayerData data = accounts.get(uuid);
        if (data == null || !data.isPremium()) {
            sender.sendMessage(messages.msg("error.premium-not-linked-target", "%player%", targetName));
            return;
        }

        accounts.clearPendingPremiumLink(targetName);

        plugin.runAsync(() -> {
            try {
                databaseManager.updatePremiumUUID(uuid, null);
                plugin.runSync(() -> {
                    PlayerData latest = accounts.get(uuid);
                    if (latest != null) {
                        accounts.put(uuid, new PlayerData(latest.passwordHash, null, latest.username));
                    }
                    sender.sendMessage(messages.msg("success.premium-unlinked-target", "%player%", targetName));
                    for (Player online : plugin.getServer().getAllPlayers()) {
                        if (online.getUsername().equalsIgnoreCase(targetName)) {
                            premium.updateRole(online);
                            online.disconnect(messages.msg("kick.premium-unlink"));
                            break;
                        }
                    }
                });
            } catch (SQLException e) {
                plugin.getLogger().warn("Не удалось отвязать премиум UUID для {}: {}",
                        targetName, e.getMessage());
                plugin.runSync(() -> sender.sendMessage(messages.msg("error.change-password-error")));
            }
        });
    }
}
