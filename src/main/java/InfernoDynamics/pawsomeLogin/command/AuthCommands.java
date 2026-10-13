package InfernoDynamics.pawsomeLogin.command;

import InfernoDynamics.pawsomeLogin.auth.*;
import InfernoDynamics.pawsomeLogin.captcha.CaptchaManager;
import InfernoDynamics.pawsomeLogin.config.PluginSettings;
import InfernoDynamics.pawsomeLogin.message.MessageService;
import InfernoDynamics.pawsomeLogin.storage.AccountStore;
import InfernoDynamics.pawsomeLogin.storage.DatabaseManager;
import InfernoDynamics.pawsomeLogin.storage.PlayerData;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.sql.SQLException;
import java.util.UUID;

public class AuthCommands {
    private final JavaPlugin plugin;
    private final PluginSettings settings;
    private final MessageService messages;
    private final PlayerStateStore states;
    private final CaptchaManager captcha;
    private final PasswordService passwordService;
    private final AccountStore accounts;
    private final DatabaseManager databaseManager;
    private final AuthService authService;
    private final ReminderService reminders;
    private final LoginAttemptTracker loginAttempts;
    private final SessionManager sessions;

    public AuthCommands(JavaPlugin plugin, PluginSettings settings, MessageService messages,
                        PlayerStateStore states, CaptchaManager captcha, PasswordService passwordService,
                        AccountStore accounts, DatabaseManager databaseManager, AuthService authService,
                        ReminderService reminders, LoginAttemptTracker loginAttempts,
                        SessionManager sessions) {
        this.plugin = plugin;
        this.settings = settings;
        this.messages = messages;
        this.states = states;
        this.captcha = captcha;
        this.passwordService = passwordService;
        this.accounts = accounts;
        this.databaseManager = databaseManager;
        this.authService = authService;
        this.reminders = reminders;
        this.loginAttempts = loginAttempts;
        this.sessions = sessions;
    }

    public boolean handleRegister(Player player, String[] args) {
        UUID uuid = player.getUniqueId();

        if (settings.isCaptchaEnabled() && !captcha.isPassed(uuid)) {
            player.sendMessage(messages.msg("captcha.first-pass"));
            return true;
        }

        if (args.length < 2) {
            player.sendMessage(messages.msg("usage.register"));
            return true;
        }

        if (!args[0].equals(args[1])) {
            player.sendMessage(messages.msg("error.passwords-not-match"));
            return true;
        }

        if (args[0].length() < 8) {
            player.sendMessage(messages.msg("error.password-too-short"));
            return true;
        }

        if (!passwordService.matchesPattern(args[0])) {
            player.sendMessage(messages.msg("error.password-requirements"));
            return true;
        }

        if (accounts.contains(uuid)) {
            player.sendMessage(messages.msg("error.already-registered"));
            return true;
        }

        registerPlayer(player, args[0]);
        return true;
    }

    public boolean handleLogin(Player player, String[] args) {
        UUID uuid = player.getUniqueId();

        if (settings.isCaptchaEnabled() && !captcha.isPassed(uuid)) {
            player.sendMessage(messages.msg("captcha.first-pass"));
            return true;
        }

        if (args.length < 1) {
            player.sendMessage(messages.msg("usage.login"));
            return true;
        }

        PlayerData data = accounts.get(uuid);
        if (data == null) {
            player.sendMessage(messages.msg("error.not-registered"));
            return true;
        }

        if (!loginAttempts.begin(uuid)) {
            player.sendMessage(messages.msg("error.auth-in-progress"));
            return true;
        }

        String password = args[0];
        String passwordHash = data.passwordHash;

        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            boolean valid = passwordService.verify(password, passwordHash);
            Bukkit.getScheduler().runTask(plugin, () -> {
                loginAttempts.end(uuid);
                if (!player.isOnline()) {
                    return;
                }

                if (valid) {
                    authService.restorePlayer(player);
                    player.sendMessage(messages.msg("success.login"));
                    loginAttempts.clearFailures(uuid);
                    return;
                }

                int attempts = loginAttempts.fail(uuid);

                if (loginAttempts.isMaxAttemptsExceeded(attempts)) {
                    player.kick(messages.msg("kick.login-attempts"));
                    loginAttempts.clearFailures(uuid);
                } else {
                    player.sendMessage(messages.msg("error.wrong-password",
                            "%attempts%", String.valueOf(attempts)));
                }
            });
        });
        return true;
    }

    public boolean handleResetPassword(CommandSender sender, String[] args) {
        if (sender instanceof Player) {
            Player player = (Player) sender;
            if (!player.hasPermission("pawsomelogin.resetpassword")) {
                player.sendMessage(messages.msg("error.no-permission"));
                return true;
            }
        }

        if (args.length < 1) {
            sender.sendMessage(messages.msg("usage.resetpassword"));
            return true;
        }

        String username = args[0];
        boolean result = resetPassword(username);

        if (result) {
            sender.sendMessage(messages.msg("success.reset-password", "%player%", username));
        } else {
            sender.sendMessage(messages.msg("error.reset-password-failed", "%player%", username));
        }
        return true;
    }

    public boolean handleChangePassword(Player player, String[] args) {
        UUID uuid = player.getUniqueId();

        if (!states.isAuthenticated(uuid)) {
            player.sendMessage(messages.msg("error.not-authenticated"));
            return true;
        }

        if (args.length < 3) {
            player.sendMessage(messages.msg("usage.changepassword"));
            return true;
        }

        PlayerData data = accounts.get(uuid);
        if (data == null) {
            player.sendMessage(messages.msg("error.not-registered"));
            return true;
        }

        if (!args[1].equals(args[2])) {
            player.sendMessage(messages.msg("error.new-passwords-not-match"));
            return true;
        }

        if (args[1].length() < 8) {
            player.sendMessage(messages.msg("error.new-password-too-short"));
            return true;
        }

        if (!passwordService.matchesPattern(args[1])) {
            player.sendMessage(messages.msg("error.new-password-requirements"));
            return true;
        }

        if (!loginAttempts.begin(uuid)) {
            player.sendMessage(messages.msg("error.auth-in-progress"));
            return true;
        }

        String oldPassword = args[0];
        String newPassword = args[1];
        String oldHash = data.passwordHash;

        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            if (!passwordService.verify(oldPassword, oldHash)) {
                Bukkit.getScheduler().runTask(plugin, () -> {
                    loginAttempts.end(uuid);
                    if (player.isOnline()) {
                        player.sendMessage(messages.msg("error.old-password-wrong"));
                    }
                });
                return;
            }

            String newHash = passwordService.hash(newPassword);
            try {
                databaseManager.updatePlayerPassword(uuid, newHash);
            } catch (SQLException e) {
                plugin.getLogger().severe("Не удалось обновить пароль для " + uuid + ": " + e.getMessage());
                Bukkit.getScheduler().runTask(plugin, () -> {
                    loginAttempts.end(uuid);
                    if (player.isOnline()) {
                        player.sendMessage(messages.msg("error.change-password-error"));
                    }
                });
                return;
            }

            Bukkit.getScheduler().runTask(plugin, () -> {
                loginAttempts.end(uuid);
                PlayerData latest = accounts.get(uuid);
                if (latest != null) {
                    accounts.put(uuid, new PlayerData(newHash, latest.premiumUUID, latest.username));
                }
                if (player.isOnline()) {
                    player.sendMessage(messages.msg("success.change-password"));
                }
            });
        });
        return true;
    }

    private void registerPlayer(Player player, String password) {
        UUID uuid = player.getUniqueId();
        String name = player.getName();
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            String hash = passwordService.hash(password);
            try {
                databaseManager.insertPlayer(uuid, hash, null, name);
                Bukkit.getScheduler().runTask(plugin, () -> {
                    accounts.put(uuid, new PlayerData(hash, null, name));
                    states.set(uuid, PlayerStateStore.REGISTERED);
                    authService.restorePlayer(player);
                    player.sendMessage(messages.msg("success.register"));
                });
            } catch (SQLException e) {
                plugin.getLogger().severe("Ошибка регистрации игрока " + uuid + ": " + e.getMessage());
                Bukkit.getScheduler().runTask(plugin, () ->
                        player.sendMessage(messages.msg("error.register-error")));
            }
        });
    }

    private boolean resetPassword(String username) {
        OfflinePlayer offlinePlayer = Bukkit.getOfflinePlayer(username);
        UUID uuid = offlinePlayer.getUniqueId();

        if (accounts.contains(uuid)) {
            try {
                databaseManager.deletePlayer(uuid);
                accounts.remove(uuid);

                states.remove(uuid);
                sessions.clear(uuid);
                loginAttempts.clearFailures(uuid);
                reminders.stop(uuid);

                Player online = Bukkit.getPlayer(uuid);
                if (online != null && online.isOnline()) {
                    online.kick(messages.msg("kick.password-reset"));
                }

                plugin.getLogger().info("Пароль для игрока " + username + " (" + uuid + ") был сброшен.");
                return true;
            } catch (SQLException e) {
                plugin.getLogger().severe("Ошибка при сбросе пароля для " + uuid + ": " + e.getMessage());
                return false;
            }
        }
        return false;
    }
}
