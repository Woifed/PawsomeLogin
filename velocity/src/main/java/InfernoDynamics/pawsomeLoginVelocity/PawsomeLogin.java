package InfernoDynamics.pawsomeLoginVelocity;

import InfernoDynamics.pawsomeLogin.common.auth.LoginAttemptTracker;
import InfernoDynamics.pawsomeLogin.common.auth.PasswordService;
import InfernoDynamics.pawsomeLogin.common.auth.PlayerStateStore;
import InfernoDynamics.pawsomeLogin.common.auth.ReminderService;
import InfernoDynamics.pawsomeLoginVelocity.auth.AuthService;
import InfernoDynamics.pawsomeLogin.common.auth.SessionManager;
import InfernoDynamics.pawsomeLoginVelocity.captcha.CaptchaManager;
import InfernoDynamics.pawsomeLogin.common.command.AuthCommands;
import InfernoDynamics.pawsomeLoginVelocity.command.CommandManager;
import InfernoDynamics.pawsomeLoginVelocity.command.PremiumCommands;
import InfernoDynamics.pawsomeLogin.common.config.PluginSettings;
import InfernoDynamics.pawsomeLogin.common.config.YamlConfig;
import InfernoDynamics.pawsomeLoginVelocity.limbo.LimboManager;
import InfernoDynamics.pawsomeLoginVelocity.listeners.AuthListener;
import InfernoDynamics.pawsomeLoginVelocity.listeners.RestrictionListener;
import InfernoDynamics.pawsomeLoginVelocity.listeners.VirtualLimboListener;
import InfernoDynamics.pawsomeLoginVelocity.log.LogFilterManager;
import InfernoDynamics.pawsomeLoginVelocity.platform.VelocityPlatform;
import InfernoDynamics.pawsomeLogin.common.message.MessageService;
import InfernoDynamics.pawsomeLoginVelocity.premium.PremiumService;
import InfernoDynamics.pawsomeLogin.common.storage.AccountStore;
import InfernoDynamics.pawsomeLogin.common.storage.DatabaseManager;
import InfernoDynamics.pawsomeLoginVelocity.storage.LegacyMigration;
import com.google.inject.Inject;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.proxy.ProxyInitializeEvent;
import com.velocitypowered.api.event.proxy.ProxyShutdownEvent;
import com.velocitypowered.api.plugin.Plugin;
import com.velocitypowered.api.plugin.Dependency;
import com.velocitypowered.api.plugin.annotation.DataDirectory;
import com.velocitypowered.api.proxy.ProxyServer;
import org.bstats.velocity.Metrics;
import org.slf4j.Logger;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

@Plugin(
        id = "pawsomelogin-velocity",
        name = "PawsomeLogin-Velocity",
        version = "2.0.1",
        description = "Password and premium authentication on the Velocity proxy",
        authors = {"InfernoDynamics"},
        dependencies = {
                @Dependency(id = "luckperms", optional = true),
                @Dependency(id = "limboapi", optional = true)
        }
)
public class PawsomeLogin {

    private final ProxyServer server;
    private final Logger logger;
    private final Path dataDirectory;
    private final Metrics.Factory metricsFactory;
    private Metrics metrics;

    private final ExecutorService authExecutor = Executors.newFixedThreadPool(2, runnable -> {
        Thread thread = new Thread(runnable, "PawsomeLogin-Auth");
        thread.setDaemon(true);
        return thread;
    });

    private VelocityPlatform platform;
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

    @Inject
    public PawsomeLogin(ProxyServer server,
                        Logger logger,
                        @DataDirectory Path dataDirectory,
                        Metrics.Factory metricsFactory) {
        this.server = server;
        this.logger = logger;
        this.dataDirectory = dataDirectory;
        this.metricsFactory = metricsFactory;
    }

    @Subscribe
    public void onProxyInitialization(ProxyInitializeEvent event) {
        if (!Files.exists(dataDirectory)) {
            try {
                Files.createDirectories(dataDirectory);
            } catch (IOException e) {
                logger.error("Не удалось создать папку плагина: {}", e.getMessage());
            }
        }
        saveResourceIfMissing("config.yml");
        saveResourceIfMissing("messages.yml");

        YamlConfig config = YamlConfig.load(dataDirectory.resolve("config.yml"),
                getResource("config.yml"));

        LegacyMigration migration = new LegacyMigration(this, dataDirectory,
                config.getString("legacy-database", ""));
        LegacyMigration.Result migrationResult = migration.migrateIfNeeded();

        settings = new PluginSettings();
        settings.load(config);
        platform = new VelocityPlatform(this);
        messageService = new MessageService(platform);
        passwordService = new PasswordService(platform);
        stateStore = new PlayerStateStore();
        sessionManager = new SessionManager();
        loginAttempts = new LoginAttemptTracker();

        messageService.load();
        passwordService.init();

        try {
            databaseManager = new DatabaseManager(dataDirectory.resolve("players.db").toString());
            accountStore = new AccountStore(platform, databaseManager);
            accountStore.load();
        } catch (SQLException e) {
            logger.error("Ошибка инициализации базы данных: {}", e.getMessage());
            return;
        }

        logger.info("Загружено аккаунтов: {}", accountStore.size());
        if (migrationResult.somethingDone()) {
            logger.info("База перенесена из старого PawsomeLogin: {} аккаунтов, pepper: {}",
                    migrationResult.accounts(), migrationResult.pepperImported() ? "перенесён" : "не требовался");
        }

        if (passwordService.isPepperGenerated() && !accountStore.isEmpty()) {
            logger.warn("Сгенерирован новый перец для паролей, но найдено существующих аккаунтов: {} — "
                    + "их пароли больше не будут совпадать. Укажите предыдущее значение password-pepper "
                    + "в config.yml, чтобы они снова работали.", accountStore.size());
        }

        limboManager = new LimboManager(this, settings, databaseManager, messageService);
        limboManager.setupWorld();

        logFilterManager = new LogFilterManager();
        logFilterManager.register(this);

        reminderService = new ReminderService(platform, messageService, stateStore);
        captchaManager = new CaptchaManager(this, settings, messageService, stateStore,
                limboManager, reminderService);
        server.getChannelRegistrar().register(CaptchaManager.CHANNEL);
        server.getEventManager().register(this, captchaManager);
        authService = new AuthService(this, settings, limboManager, captchaManager,
                reminderService, stateStore, messageService, sessionManager);

        premiumService = new PremiumService(this, settings, accountStore);
        premiumService.init();
        premiumService.initLuckPerms();

        AuthListener authListener = new AuthListener(this, settings, messageService,
                stateStore, limboManager, captchaManager, sessionManager, accountStore,
                premiumService, authService, loginAttempts, reminderService);
        server.getEventManager().register(this, authListener);
        server.getEventManager().register(this, new RestrictionListener(messageService,
                stateStore, limboManager, captchaManager, settings));

        AuthCommands authCommands = new AuthCommands(platform, settings, messageService, stateStore,
                captchaManager, passwordService, accountStore, databaseManager, authService,
                reminderService, loginAttempts, sessionManager);
        PremiumCommands premiumCommands = new PremiumCommands(this, settings, messageService,
                stateStore, accountStore, databaseManager, premiumService);
        commandManager = new CommandManager(this, platform, messageService, stateStore,
                reminderService, authCommands, premiumCommands);
        commandManager.registerAll();

        limboManager.initVirtual(commandManager);

        if (settings.isVirtualLimbo()) {
            try {
                server.getEventManager().register(this, new VirtualLimboListener(this, authListener));
            } catch (Throwable t) {
                logger.error("Не удалось включить виртуальное лимбо LimboAPI: {}", t.toString());
            }
        }

        server.getScheduler().buildTask(this, sessionManager::cleanupExpired)
                .delay(5, TimeUnit.MINUTES)
                .repeat(5, TimeUnit.MINUTES)
                .schedule();

        int pluginId = 36259;
        metrics = metricsFactory.make(this, pluginId);

        logger.info("PawsomeLogin включён (Velocity, Minecraft 1.21.11)");
    }

    @Subscribe
    public void onProxyShutdown(ProxyShutdownEvent event) {
        if (premiumService != null) {
            premiumService.shutdown();
        }

        if (logFilterManager != null) {
            logFilterManager.unregister();
        }

        if (limboManager != null) {
            for (var online : server.getAllPlayers()) {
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
                logger.error("Не удалось закрыть базу данных: {}", e.getMessage());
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

        authExecutor.shutdownNow();
    }

    /**
     * Выполняет тяжёлую работу (Argon2, запросы к Mojang) в отдельном потоке.
     */
    public void runAsync(Runnable task) {
        authExecutor.execute(() -> {
            try {
                task.run();
            } catch (Throwable t) {
                logger.error("Ошибка в фоновой задаче PawsomeLogin", t);
            }
        });
    }

    /**
     * Возвращает выполнение в основной поток прокси.
     */
    public void runSync(Runnable task) {
        server.getScheduler().buildTask(this, task).schedule();
    }

    public InputStream getResource(String name) {
        return getClass().getClassLoader().getResourceAsStream(name);
    }

    public void saveResourceIfMissing(String name) {
        Path target = dataDirectory.resolve(name);
        if (Files.exists(target)) {
            return;
        }
        try (InputStream input = getResource(name)) {
            if (input == null) {
                logger.warn("Встроенный ресурс {} не найден", name);
                return;
            }
            Files.createDirectories(dataDirectory);
            Files.copy(input, target);
        } catch (IOException e) {
            logger.error("Не удалось сохранить {}: {}", name, e.getMessage());
        }
    }

    public ProxyServer getServer() {
        return server;
    }

    public VelocityPlatform getPlatform() {
        return platform;
    }

    public Logger getLogger() {
        return logger;
    }

    public Path getDataFolder() {
        return dataDirectory;
    }

    public PluginSettings getSettings() {
        return settings;
    }

    public MessageService getMessageService() {
        return messageService;
    }

    public PasswordService getPasswordService() {
        return passwordService;
    }

    public AccountStore getAccountStore() {
        return accountStore;
    }

    public PlayerStateStore getStateStore() {
        return stateStore;
    }

    public SessionManager getSessionManager() {
        return sessionManager;
    }

    public LimboManager getLimboManager() {
        return limboManager;
    }

    public CaptchaManager getCaptchaManager() {
        return captchaManager;
    }

    public AuthService getAuthService() {
        return authService;
    }

    public PremiumService getPremiumService() {
        return premiumService;
    }

    public LoginAttemptTracker getLoginAttempts() {
        return loginAttempts;
    }

    public ReminderService getReminderService() {
        return reminderService;
    }
}