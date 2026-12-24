package InfernoDynamics.pawsomeLogin;

import InfernoDynamics.pawsomeLogin.auth.AuthService;
import InfernoDynamics.pawsomeLogin.captcha.CaptchaManager;
import InfernoDynamics.pawsomeLogin.command.CommandManager;
import InfernoDynamics.pawsomeLogin.command.PremiumCommands;
import InfernoDynamics.pawsomeLogin.common.auth.LoginAttemptTracker;
import InfernoDynamics.pawsomeLogin.common.auth.PasswordService;
import InfernoDynamics.pawsomeLogin.common.auth.PlayerStateStore;
import InfernoDynamics.pawsomeLogin.common.auth.ReminderService;
import InfernoDynamics.pawsomeLogin.common.auth.SessionManager;
import InfernoDynamics.pawsomeLogin.common.command.AuthCommands;
import InfernoDynamics.pawsomeLogin.common.config.PluginSettings;
import InfernoDynamics.pawsomeLogin.common.config.YamlConfig;
import InfernoDynamics.pawsomeLogin.common.message.MessageService;
import InfernoDynamics.pawsomeLogin.common.platform.Task;
import InfernoDynamics.pawsomeLogin.common.storage.AccountStore;
import InfernoDynamics.pawsomeLogin.common.storage.DatabaseManager;
import InfernoDynamics.pawsomeLogin.limbo.LimboManager;
import InfernoDynamics.pawsomeLogin.listeners.AuthListener;
import InfernoDynamics.pawsomeLogin.listeners.RestrictionListener;
import InfernoDynamics.pawsomeLogin.log.LogFilterManager;
import InfernoDynamics.pawsomeLogin.platform.PaperPlatform;
import InfernoDynamics.pawsomeLogin.premium.PremiumService;
import org.bstats.bukkit.Metrics;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.sql.SQLException;
import java.util.List;
import java.util.concurrent.TimeUnit;

public class PawsomeLogin extends JavaPlugin implements TabExecutor {

    private PaperPlatform platform;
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

    private Task cleanupTask;

    @Override
    public void onEnable() {
        platform = new PaperPlatform(this);
        platform.ensureResource("config.yml");

        YamlConfig config = YamlConfig.load(
                platform.dataFolder().resolve("config.yml"),
                platform.resource("config.yml"));

        settings = new PluginSettings();
        settings.load(config);
        messageService = new MessageService(platform);
        passwordService = new PasswordService(platform);
        stateStore = new PlayerStateStore();
        sessionManager = new SessionManager();
        loginAttempts = new LoginAttemptTracker();

        messageService.load();
        passwordService.init();

        try {
            databaseManager = new DatabaseManager(
                    platform.dataFolder().resolve("players.db").toString());
            accountStore = new AccountStore(platform, databaseManager);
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

        reminderService = new ReminderService(platform, messageService, stateStore);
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

        AuthCommands authCommands = new AuthCommands(platform, settings, messageService, stateStore,
                captchaManager, passwordService, accountStore, databaseManager, authService,
                reminderService, loginAttempts, sessionManager);
        PremiumCommands premiumCommands = new PremiumCommands(this, settings, messageService,
                stateStore, accountStore, databaseManager, premiumService);
        commandManager = new CommandManager(this, platform, messageService, stateStore,
                reminderService, authCommands, premiumCommands);
        commandManager.registerAll();

        cleanupTask = platform.scheduleRepeating(sessionManager::cleanupExpired,
                5, 5, TimeUnit.MINUTES);

        int pluginId = 36259;
        Metrics metrics = new Metrics(this, pluginId);
    }

    @Override
    public void onDisable() {
        if (premiumService != null) {
            premiumService.shutdown();
        }

        Bukkit.getScheduler().cancelTasks(this);

        if (cleanupTask != null) {
            cleanupTask.cancel();
        }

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

    public PaperPlatform getPlatform() {
        return platform;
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
