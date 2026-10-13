package InfernoDynamics.pawsomeLogin;

import InfernoDynamics.pawsomeLogin.auth.*;
import InfernoDynamics.pawsomeLogin.captcha.CaptchaManager;
import InfernoDynamics.pawsomeLogin.command.AuthCommands;
import InfernoDynamics.pawsomeLogin.command.CommandManager;
import InfernoDynamics.pawsomeLogin.command.PremiumCommands;
import InfernoDynamics.pawsomeLogin.config.PluginSettings;
import InfernoDynamics.pawsomeLogin.limbo.LimboManager;
import InfernoDynamics.pawsomeLogin.listeners.AuthListener;
import InfernoDynamics.pawsomeLogin.listeners.RestrictionListener;
import InfernoDynamics.pawsomeLogin.log.LogFilterManager;
import InfernoDynamics.pawsomeLogin.message.MessageService;
import InfernoDynamics.pawsomeLogin.premium.PremiumService;
import InfernoDynamics.pawsomeLogin.storage.AccountStore;
import InfernoDynamics.pawsomeLogin.storage.DatabaseManager;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.sql.SQLException;
import java.util.List;

public class PawsomeLogin extends JavaPlugin implements TabExecutor {

    private PluginSettings settings;
    private MessageService messageService;
    private PasswordService passwordService;
    private DatabaseManager databaseManager;
    private AccountStore accountStore;
    private PlayerStateStore stateStore;
    private SessionManager sessionManager;
    private LoginAttemptTracker loginAttempts;
    private ReminderService reminderService;
    private LimboManager limboManager;
    private CaptchaManager captchaManager;
    private AuthService authService;
    private PremiumService premiumService;
    private LogFilterManager logFilterManager;
    private CommandManager commandManager;

    private int cleanupTaskId = -1;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        reloadConfig();

        settings = new PluginSettings();
        settings.load(getConfig());
        messageService = new MessageService(this);
        passwordService = new PasswordService(this);
        stateStore = new PlayerStateStore();
        sessionManager = new SessionManager();
        loginAttempts = new LoginAttemptTracker();

        messageService.load();
        passwordService.init();

        try {
            String dbPath = getDataFolder().getAbsolutePath() + "/players.db";
            databaseManager = new DatabaseManager(dbPath);
            accountStore = new AccountStore(this, databaseManager);
            accountStore.load();
        } catch (SQLException e) {
            getLogger().severe("Ошибка инициализации базы данных: " + e.getMessage());
            Bukkit.getPluginManager().disablePlugin(this);
            return;
        }

        if (passwordService.isPepperGenerated() && !accountStore.isEmpty()) {
            getLogger().warning("Сгенерирован новый перец для паролей, но "
                    + "найдено существующих аккаунтов: " + accountStore.size() + " — "
                    + "их пароли больше не будут совпадать. Укажите предыдущее значение password-pepper "
                    + "в config.yml, чтобы они снова работали.");
        }

        limboManager = new LimboManager(this, settings, databaseManager, messageService);
        limboManager.setupWorld();

        logFilterManager = new LogFilterManager();
        logFilterManager.register(this);

        reminderService = new ReminderService(this, messageService, stateStore);
        captchaManager = new CaptchaManager(this, settings, messageService, stateStore,
                limboManager, reminderService);
        authService = new AuthService(this, settings, limboManager, captchaManager,
                reminderService, stateStore);

        premiumService = new PremiumService(this, settings, accountStore);
        premiumService.init();
        premiumService.initLuckPerms();

        AuthListener authListener = new AuthListener(this, settings, messageService, stateStore,
                limboManager, captchaManager, sessionManager, accountStore, premiumService,
                authService, loginAttempts, reminderService);
        RestrictionListener restrictionListener = new RestrictionListener(messageService,
                stateStore, limboManager, captchaManager);

        getServer().getPluginManager().registerEvents(authListener, this);
        getServer().getPluginManager().registerEvents(restrictionListener, this);
        getServer().getPluginManager().registerEvents(captchaManager, this);

        AuthCommands authCommands = new AuthCommands(this, settings, messageService, stateStore,
                captchaManager, passwordService, accountStore, databaseManager, authService,
                reminderService, loginAttempts, sessionManager);
        PremiumCommands premiumCommands = new PremiumCommands(this, settings, messageService,
                stateStore, accountStore, databaseManager, premiumService);
        commandManager = new CommandManager(this, messageService, stateStore, reminderService,
                authCommands, premiumCommands);
        commandManager.registerAll();

        cleanupTaskId = Bukkit.getScheduler().scheduleSyncRepeatingTask(
                this,
                sessionManager::cleanupExpired,
                6000,
                6000
        );
    }

    @Override
    public void onDisable() {
        if (premiumService != null) {
            premiumService.shutdown();
        }

        Bukkit.getScheduler().cancelTasks(this);

        if (logFilterManager != null) {
            logFilterManager.unregister();
        }

        if (limboManager != null) {
            for (Player online : Bukkit.getOnlinePlayers()) {
                if (stateStore.isAuthenticated(online.getUniqueId())) {
                    continue;
                }
                limboManager.handleShutdown(online);
            }
        }

        if (databaseManager != null) {
            try {
                databaseManager.close();
            } catch (SQLException e) {
                getLogger().severe("Не удалось закрыть базу данных: " + e.getMessage());
            }
        }

        if (cleanupTaskId != -1) {
            Bukkit.getScheduler().cancelTask(cleanupTaskId);
        }

        if (captchaManager != null) {
            captchaManager.shutdown();
        }
        if (limboManager != null) {
            limboManager.clearAll();
        }
        if (sessionManager != null) {
            sessionManager.clearAll();
        }
        if (reminderService != null) {
            reminderService.clear();
        }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        return commandManager.execute(sender, cmd, label, args);
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command cmd, String label, String[] args) {
        if (commandManager == null) {
            return List.of();
        }
        return commandManager.tabComplete(sender, cmd.getName(), args);
    }
}
