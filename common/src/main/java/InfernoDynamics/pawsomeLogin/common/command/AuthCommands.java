package InfernoDynamics.pawsomeLogin.common.command;

import InfernoDynamics.pawsomeLogin.common.auth.AuthFlow;
import InfernoDynamics.pawsomeLogin.common.auth.CaptchaGate;
import InfernoDynamics.pawsomeLogin.common.auth.LoginAttemptTracker;
import InfernoDynamics.pawsomeLogin.common.auth.PasswordService;
import InfernoDynamics.pawsomeLogin.common.auth.PlayerStateStore;
import InfernoDynamics.pawsomeLogin.common.auth.ReminderService;
import InfernoDynamics.pawsomeLogin.common.auth.SessionManager;
import InfernoDynamics.pawsomeLogin.common.config.PluginSettings;
import InfernoDynamics.pawsomeLogin.common.message.MessageService;
import InfernoDynamics.pawsomeLogin.common.platform.AuthPlayer;
import InfernoDynamics.pawsomeLogin.common.platform.AuthSource;
import InfernoDynamics.pawsomeLogin.common.platform.Platform;
import InfernoDynamics.pawsomeLogin.common.storage.AccountStore;
import InfernoDynamics.pawsomeLogin.common.storage.DatabaseManager;
import InfernoDynamics.pawsomeLogin.common.storage.PlayerData;

import java.sql.SQLException;
import java.util.UUID;

/**
 * Команды /register, /login, /changepassword, /resetpassword.
 * Логика общая; платформа (Paper/Velocity) только регистрирует команды
 * и оборачивает своих игроков в {@link AuthPlayer}.
 */
public class AuthCommands {
    private final Platform platform;
    private final PluginSettings settings;
    private final MessageService messages;
    private final PlayerStateStore states;
    private final CaptchaGate captcha;
    private final PasswordService passwordService;
    private final AccountStore accounts;
    private final DatabaseManager databaseManager;
    private final AuthFlow authFlow;
    private final ReminderService reminders;
    private final LoginAttemptTracker loginAttempts;
    private final SessionManager sessions;

    public AuthCommands(Platform platform, PluginSettings settings, MessageService messages,
                        PlayerStateStore states, CaptchaGate captcha, PasswordService passwordService,
                        AccountStore accounts, DatabaseManager databaseManager, AuthFlow authFlow,
                        ReminderService reminders, LoginAttemptTracker loginAttempts,
                        SessionManager sessions) {
        this.platform = platform;
        this.settings = settings;
        this.messages = messages;
        this.states = states;
        this.captcha = captcha;
        this.passwordService = passwordService;
        this.accounts = accounts;
        this.databaseManager = databaseManager;
        this.authFlow = authFlow;
        this.reminders = reminders;
        this.loginAttempts = loginAttempts;
        this.sessions = sessions;
    }

    public boolean handleRegister(AuthPlayer player, String[] args) {
        UUID uuid = player.uuid();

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

    public boolean handleLogin(AuthPlayer player, String[] args) {
        UUID uuid = player.uuid();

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

        platform.runAsync(() -> {
            boolean valid = passwordService.verify(password, passwordHash);
            platform.runSync(() -> {
                loginAttempts.end(uuid);
                if (!player.isOnline()) {
                    return;
                }

                if (valid) {
                    authFlow.restorePlayer(player);
                    player.sendMessage(messages.msg("success.login"));
                    loginAttempts.clearFailures(uuid);
                    return;
                }

                int attempts = loginAttempts.fail(uuid);

                if (loginAttempts.isMaxAttemptsExceeded(attempts)) {
                    player.disconnect(messages.msg("kick.login-attempts"));
                    loginAttempts.clearFailures(uuid);
                } else {
                    player.sendMessage(messages.msg("error.wrong-password",
                            "%attempts%", String.valueOf(attempts)));
                }
            });
        });
        return true;
    }

    public boolean handleResetPassword(AuthSource sender, String[] args) {
        AuthPlayer player = sender.player();
        if (player != null && !sender.hasPermission("pawsomelogin.resetpassword")) {
            player.sendMessage(messages.msg("error.no-permission"));
            return true;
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

    public boolean handleChangePassword(AuthPlayer player, String[] args) {
        UUID uuid = player.uuid();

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

        platform.runAsync(() -> {
            if (!passwordService.verify(oldPassword, oldHash)) {
                platform.runSync(() -> {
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
                platform.logger().error("Не удалось обновить пароль для {}: {}", uuid, e.getMessage());
                platform.runSync(() -> {
                    loginAttempts.end(uuid);
                    if (player.isOnline()) {
                        player.sendMessage(messages.msg("error.change-password-error"));
                    }
                });
                return;
            }

            platform.runSync(() -> {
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

    private void registerPlayer(AuthPlayer player, String password) {
        UUID uuid = player.uuid();
        String name = player.name();
        platform.runAsync(() -> {
            String hash = passwordService.hash(password);
            try {
                databaseManager.insertPlayer(uuid, hash, null, name);
                platform.runSync(() -> {
                    accounts.put(uuid, new PlayerData(hash, null, name));
                    states.set(uuid, PlayerStateStore.REGISTERED);
                    authFlow.restorePlayer(player);
                    player.sendMessage(messages.msg("success.register"));
                });
            } catch (SQLException e) {
                platform.logger().error("Ошибка регистрации игрока {}: {}", uuid, e.getMessage());
                platform.runSync(() -> player.sendMessage(messages.msg("error.register-error")));
            }
        });
    }

    private boolean resetPassword(String username) {
        UUID uuid = accounts.findUuidByName(username);

        if (accounts.contains(uuid)) {
            try {
                databaseManager.deletePlayer(uuid);
                accounts.remove(uuid);

                states.remove(uuid);
                sessions.clear(uuid);
                loginAttempts.clearFailures(uuid);
                reminders.stop(uuid);

                AuthPlayer online = platform.player(uuid);
                if (online != null && online.isOnline()) {
                    online.disconnect(messages.msg("kick.password-reset"));
                }

                platform.logger().info("Пароль для игрока {} ({}) был сброшен.", username, uuid);
                return true;
            } catch (SQLException e) {
                platform.logger().error("Ошибка при сбросе пароля для {}: {}", uuid, e.getMessage());
                return false;
            }
        }
        return false;
    }
}
