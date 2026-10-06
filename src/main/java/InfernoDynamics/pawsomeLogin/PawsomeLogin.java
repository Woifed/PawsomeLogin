package InfernoDynamics.pawsomeLogin;

import de.mkammerer.argon2.Argon2;
import de.mkammerer.argon2.Argon2Factory;
import de.mkammerer.argon2.Argon2Factory.Argon2Types;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.command.*;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.*;
import org.bukkit.inventory.ItemStack;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.io.BukkitObjectInputStream;
import org.bukkit.util.io.BukkitObjectOutputStream;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.SecureRandom;
import java.sql.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.config.Configuration;

import net.kyori.adventure.text.minimessage.MiniMessage;

import com.github.retrooper.packetevents.PacketEvents;

public class PawsomeLogin extends JavaPlugin implements Listener {

    private String pepper;
    private boolean pepperGenerated;
    private PremiumEncryptionManager encryptionManager;
    private PremiumPacketListener packetListener;
    private World limboWorld;
    private final Map<UUID, Location> lastLocations = new ConcurrentHashMap<>();
    private final Map<UUID, ItemStack[]> inventories = new ConcurrentHashMap<>();
    private final Map<UUID, Block> captchaBlocks = new ConcurrentHashMap<>();
    private final Set<Block> limboCaptchaBlocks = new HashSet<>();
    private final Map<UUID, Boolean> captchaPassed = new ConcurrentHashMap<>();
    private final Map<UUID, String> playerState = new ConcurrentHashMap<>();
    private Map<UUID, PlayerData> playersDataCache = new ConcurrentHashMap<>();
    private final Map<String, UUID> usernameIndex = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> failedLoginAttempts = new ConcurrentHashMap<>();
    private final Set<UUID> authInProgress = ConcurrentHashMap.newKeySet();
    private final Argon2 argon2 = Argon2Factory.create(Argon2Types.ARGON2id);
    private DatabaseManager databaseManager;
    private final Pattern passwordPattern = Pattern.compile("^(?=.*[A-Za-z])(?=.*\\d).{5,}$");
    private final Map<UUID, Long> sessionExpiry = new ConcurrentHashMap<>();
    private final Map<UUID, String> sessionIPs = new ConcurrentHashMap<>();
    private final Map<UUID, BukkitTask> activeReminders = new ConcurrentHashMap<>();
    private int cleanupTaskId = -1;

    private boolean captchaEnabled = true;
    private boolean hideInventoryEnabled = true;
    private boolean premiumEnabled = false;
    private boolean premiumVerifyIp = false;

    private Log4JFilter log4JFilter;
    private PremiumProvider premiumProvider;

    private FileConfiguration messagesConfig;
    private File messagesFile;

    private final Map<UUID, Boolean> captchaCreationInProgress = new ConcurrentHashMap<>();

    private final Map<UUID, org.bukkit.entity.BlockDisplay> captchaDisplays = new HashMap<>();

    private static class DatabaseManager {
        private Connection connection;

        public DatabaseManager(String path) throws SQLException {
            Path dbPath = Paths.get(path).getParent();
            if (dbPath != null && !Files.exists(dbPath)) {
                try {
                    Files.createDirectories(dbPath);
                } catch (IOException e) {
                    throw new SQLException("Failed to create database directory: " + e.getMessage());
                }
            }

            connection = DriverManager.getConnection("jdbc:sqlite:" + path);
            initializeDatabase();
        }

        private void initializeDatabase() throws SQLException {
            try (Statement stmt = connection.createStatement()) {
                stmt.execute("CREATE TABLE IF NOT EXISTS players (" +
                        "uuid TEXT PRIMARY KEY, " +
                        "password_hash TEXT NOT NULL)");

                try {
                    stmt.execute("ALTER TABLE players ADD COLUMN premium_uuid TEXT");
                } catch (SQLException ignored) {
                }

                try {
                    stmt.execute("ALTER TABLE players ADD COLUMN username TEXT");
                } catch (SQLException ignored) {
                }

                stmt.execute("CREATE TABLE IF NOT EXISTS limbo_state (" +
                        "uuid TEXT PRIMARY KEY, " +
                        "world TEXT, " +
                        "x REAL, y REAL, z REAL, " +
                        "yaw REAL, pitch REAL, " +
                        "inventory BLOB)");
            }
        }

        public void insertPlayer(UUID uuid, String passwordHash) throws SQLException {
            insertPlayer(uuid, passwordHash, null, null);
        }

        public void insertPlayer(UUID uuid, String passwordHash, UUID premiumUUID) throws SQLException {
            insertPlayer(uuid, passwordHash, premiumUUID, null);
        }

        public void insertPlayer(UUID uuid, String passwordHash, UUID premiumUUID, String username) throws SQLException {
            String sql = "INSERT INTO players(uuid, password_hash, premium_uuid, username) VALUES(?,?,?,?)";
            try (PreparedStatement pstmt = connection.prepareStatement(sql)) {
                pstmt.setString(1, uuid.toString());
                pstmt.setString(2, passwordHash);
                pstmt.setString(3, premiumUUID != null ? premiumUUID.toString() : null);
                pstmt.setString(4, username);
                pstmt.executeUpdate();
            }
        }

        public void updateUsername(UUID uuid, String username) throws SQLException {
            String sql = "UPDATE players SET username = ? WHERE uuid = ?";
            try (PreparedStatement pstmt = connection.prepareStatement(sql)) {
                pstmt.setString(1, username);
                pstmt.setString(2, uuid.toString());
                pstmt.executeUpdate();
            }
        }

        public void updatePremiumUUID(UUID uuid, UUID premiumUUID) throws SQLException {
            String sql = "UPDATE players SET premium_uuid = ? WHERE uuid = ?";
            try (PreparedStatement pstmt = connection.prepareStatement(sql)) {
                pstmt.setString(1, premiumUUID != null ? premiumUUID.toString() : null);
                pstmt.setString(2, uuid.toString());
                pstmt.executeUpdate();
            }
        }

        public void updatePlayerPassword(UUID uuid, String newHash) throws SQLException {
            String sql = "UPDATE players SET password_hash = ? WHERE uuid = ?";
            try (PreparedStatement pstmt = connection.prepareStatement(sql)) {
                pstmt.setString(1, newHash);
                pstmt.setString(2, uuid.toString());
                pstmt.executeUpdate();
            }
        }

        public void deletePlayer(UUID uuid) throws SQLException {
            String sql = "DELETE FROM players WHERE uuid = ?";
            try (PreparedStatement pstmt = connection.prepareStatement(sql)) {
                pstmt.setString(1, uuid.toString());
                pstmt.executeUpdate();
            }
        }

        public Map<UUID, PlayerData> loadAllPlayers() throws SQLException {
            Map<UUID, PlayerData> players = new HashMap<>();
            String sql = "SELECT uuid, password_hash, premium_uuid, username FROM players";
            try (Statement stmt = connection.createStatement();
                 ResultSet rs = stmt.executeQuery(sql)) {
                while (rs.next()) {
                    UUID uuid = UUID.fromString(rs.getString("uuid"));
                    String hash = rs.getString("password_hash");
                    String premiumUuidStr = rs.getString("premium_uuid");
                    UUID premiumUUID = premiumUuidStr != null ? UUID.fromString(premiumUuidStr) : null;
                    players.put(uuid, new PlayerData(hash, premiumUUID, rs.getString("username")));
                }
            }
            return players;
        }

        public void saveLimboState(UUID uuid, Location location, byte[] inventory) throws SQLException {
            String sql = "INSERT INTO limbo_state(uuid, world, x, y, z, yaw, pitch, inventory) VALUES(?,?,?,?,?,?,?,?) " +
                    "ON CONFLICT(uuid) DO UPDATE SET " +
                    "world = COALESCE(excluded.world, limbo_state.world), " +
                    "x = COALESCE(excluded.x, limbo_state.x), " +
                    "y = COALESCE(excluded.y, limbo_state.y), " +
                    "z = COALESCE(excluded.z, limbo_state.z), " +
                    "yaw = COALESCE(excluded.yaw, limbo_state.yaw), " +
                    "pitch = COALESCE(excluded.pitch, limbo_state.pitch), " +
                    "inventory = COALESCE(excluded.inventory, limbo_state.inventory)";
            try (PreparedStatement pstmt = connection.prepareStatement(sql)) {
                pstmt.setString(1, uuid.toString());
                if (location != null && location.getWorld() != null) {
                    pstmt.setString(2, location.getWorld().getName());
                    pstmt.setDouble(3, location.getX());
                    pstmt.setDouble(4, location.getY());
                    pstmt.setDouble(5, location.getZ());
                    pstmt.setFloat(6, location.getYaw());
                    pstmt.setFloat(7, location.getPitch());
                } else {
                    pstmt.setNull(2, Types.VARCHAR);
                    pstmt.setNull(3, Types.REAL);
                    pstmt.setNull(4, Types.REAL);
                    pstmt.setNull(5, Types.REAL);
                    pstmt.setNull(6, Types.REAL);
                    pstmt.setNull(7, Types.REAL);
                }
                if (inventory != null) {
                    pstmt.setBytes(8, inventory);
                } else {
                    pstmt.setNull(8, Types.BLOB);
                }
                pstmt.executeUpdate();
            }
        }

        public LimboState loadLimboState(UUID uuid) throws SQLException {
            String sql = "SELECT world, x, y, z, yaw, pitch, inventory FROM limbo_state WHERE uuid = ?";
            try (PreparedStatement pstmt = connection.prepareStatement(sql)) {
                pstmt.setString(1, uuid.toString());
                try (ResultSet rs = pstmt.executeQuery()) {
                    if (!rs.next()) {
                        return null;
                    }
                    return new LimboState(rs.getString("world"), rs.getDouble("x"), rs.getDouble("y"),
                            rs.getDouble("z"), rs.getFloat("yaw"), rs.getFloat("pitch"), rs.getBytes("inventory"));
                }
            }
        }

        public void deleteLimboState(UUID uuid) throws SQLException {
            try (PreparedStatement pstmt = connection.prepareStatement("DELETE FROM limbo_state WHERE uuid = ?")) {
                pstmt.setString(1, uuid.toString());
                pstmt.executeUpdate();
            }
        }

        public void close() throws SQLException {
            if (connection != null && !connection.isClosed()) {
                connection.close();
            }
        }
    }

    @Override
    public void onEnable() {
        saveDefaultConfig();
        reloadConfig();
        captchaEnabled = getConfig().getBoolean("captcha-enabled", true);
        hideInventoryEnabled = getConfig().getBoolean("hide-inventory", true);
        premiumEnabled = getConfig().getBoolean("premium-auto-login",
                getConfig().getBoolean("online-mode-premium", false));

        premiumProvider = new PremiumProvider(getLogger());

        loadMessages();

        pepper = loadPepper();
        setupLimboWorld();

        java.util.logging.Filter filter = record -> {
            String message = record.getMessage();
            if (message != null) {
                String lowerMessage = message.toLowerCase();
                if (lowerMessage.contains("/login") ||
                        lowerMessage.contains("/l") ||
                        lowerMessage.contains("/register") ||
                        lowerMessage.contains("/reg") ||
                        lowerMessage.contains("/changepassword") ||
                        lowerMessage.contains("/resetpassword")) {
                    return false;
                }
            }
            return true;
        };

        Logger rootLogger = Logger.getLogger("");
        rootLogger.setFilter(filter);
        Bukkit.getLogger().setFilter(filter);
        getLogger().setFilter(filter);

        try {
            LoggerContext ctx = (LoggerContext) LogManager.getContext(false);
            Configuration config = ctx.getConfiguration();
            log4JFilter = new Log4JFilter();
            config.addFilter(log4JFilter);
            ctx.updateLoggers(config);
            getLogger().info("Log4J filter registered successfully");
        } catch (Exception e) {
            getLogger().warning("Failed to register Log4J filter: " + e.getMessage());
        }

        try {
            String dbPath = getDataFolder().getAbsolutePath() + "/players.db";
            databaseManager = new DatabaseManager(dbPath);
            playersDataCache = databaseManager.loadAllPlayers();
            rebuildUsernameIndex();
        } catch (SQLException e) {
            getLogger().severe("Database initialization failed: " + e.getMessage());
            Bukkit.getPluginManager().disablePlugin(this);
            return;
        }

        if (pepperGenerated && !playersDataCache.isEmpty()) {
            getLogger().warning("A new password pepper was generated, but "
                    + playersDataCache.size() + " existing accounts were found — "
                    + "their passwords will no longer match. Set password-pepper in config.yml "
                    + "to the previous value to keep them working.");
        }

        initPremium();

        getServer().getPluginManager().registerEvents(this, this);
        registerPluginCommand("register", "Register a new account", "/register <password> <confirmPassword>", List.of("reg"));
        registerPluginCommand("login", "Login to your account", "/login <password>", List.of("l"));
        registerPluginCommand("resetpassword", "Reset your password", "/resetpassword <player> <newPassword>", List.of("unregister"));
        registerPluginCommand("changepassword", "Change your password", "/changepassword <oldPassword> <newPassword>", List.of());
        registerPluginCommand("premium", "Link/Unlink premium account", "/premium [link|unlink] [nickname]", List.of());

        cleanupTaskId = Bukkit.getScheduler().scheduleSyncRepeatingTask(
                this,
                this::cleanupExpiredSessions,
                6000,
                6000
        );
    }

    private void initPremium() {
        if (!premiumEnabled) {
            return;
        }

        if (getServer().getOnlineMode()) {
            getLogger().warning("premium-auto-login requires online-mode=false in server.properties, "
                    + "premium verification disabled");
            premiumEnabled = false;
            return;
        }

        premiumVerifyIp = getConfig().getBoolean("premium-verify-ip", false);

        try {
            if (PacketEvents.getAPI() == null) {
                getLogger().warning("PacketEvents API not found. Install the PacketEvents plugin "
                        + "to enable premium verification. Premium verification disabled.");
                premiumEnabled = false;
                return;
            }

            encryptionManager = new PremiumEncryptionManager(getLogger());
            packetListener = new PremiumPacketListener(encryptionManager, getLogger(), premiumVerifyIp);
            packetListener.setPremiumCheck(this::isPremiumAccount);
            packetListener.setPremiumVerifier(this::verifyPremiumAccount);
            PacketEvents.getAPI().getEventManager().registerListener(packetListener);

            getLogger().info("Premium verification enabled");
        } catch (NoClassDefFoundError e) {
            if (e.getMessage() != null && e.getMessage().contains("packetevents")) {
                getLogger().warning("PacketEvents plugin is not installed, premium verification disabled. "
                        + "Install PacketEvents and set premium-auto-login: true to enable it.");
            } else {
                getLogger().severe("Failed to enable premium verification: " + e);
            }
            premiumEnabled = false;
            encryptionManager = null;
            packetListener = null;
        } catch (Throwable t) {
            getLogger().severe("Failed to enable premium verification: " + t);
            premiumEnabled = false;
            encryptionManager = null;
            packetListener = null;
        }
    }

    private void rebuildUsernameIndex() {
        usernameIndex.clear();
        for (Map.Entry<UUID, PlayerData> entry : playersDataCache.entrySet()) {
            String name = entry.getValue().username;
            if (name != null && !name.isEmpty()) {
                usernameIndex.put(name.toLowerCase(Locale.ROOT), entry.getKey());
            }
        }
    }

    private static UUID offlineUuid(String username) {
        return UUID.nameUUIDFromBytes(("OfflinePlayer:" + username)
                .getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    private PlayerData findAccountByName(String username) {
        UUID rowUuid = usernameIndex.get(username.toLowerCase(Locale.ROOT));
        if (rowUuid != null) {
            PlayerData data = playersDataCache.get(rowUuid);
            if (data != null) {
                return data;
            }
        }
        return playersDataCache.get(offlineUuid(username));
    }

    private boolean isPremiumAccount(String username) {
        PlayerData data = findAccountByName(username);
        return data != null && data.isPremium();
    }

    private boolean verifyPremiumAccount(String username, UUID mojangUuid) {
        PlayerData data = findAccountByName(username);
        return data != null && data.isPremium() && mojangUuid.equals(data.premiumUUID);
    }

    private void rememberUsername(Player player) {
        UUID uuid = player.getUniqueId();
        String name = player.getName();
        PlayerData data = playersDataCache.get(uuid);
        if (data == null) {
            return;
        }
        if (data.username != null && data.username.equalsIgnoreCase(name)) {
            return;
        }

        playersDataCache.put(uuid, new PlayerData(data.passwordHash, data.premiumUUID, name));
        usernameIndex.put(name.toLowerCase(Locale.ROOT), uuid);

        Bukkit.getScheduler().runTaskAsynchronously(this, () -> {
            try {
                databaseManager.updateUsername(uuid, name);
            } catch (SQLException e) {
                getLogger().warning("Failed to store username for " + uuid + ": " + e.getMessage());
            }
        });
    }

    private void registerPluginCommand(String name, String description, String usage, List<String> aliases) {
        Command command = new Command(name) {
            @Override
            public boolean execute(CommandSender sender, String label, String[] args) {
                return onCommand(sender, this, label, args);
            }
        };
        command.setDescription(description);
        command.setUsage(usage);
        command.setAliases(aliases);
        Bukkit.getCommandMap().register(getName().toLowerCase(), command);
    }

    @Override
    public void onDisable() {
        if (packetListener != null) {
            try {
                PacketEvents.getAPI().getEventManager().unregisterListener(packetListener);
            } catch (Throwable ignored) {
            }
            packetListener.close();
            packetListener = null;
        }

        Bukkit.getScheduler().cancelTasks(this);

        if (log4JFilter != null) {
            try {
                LoggerContext ctx = (LoggerContext) LogManager.getContext(false);
                Configuration config = ctx.getConfiguration();
                config.removeFilter(log4JFilter);
                ctx.updateLoggers(config);
            } catch (Exception e) {
                getLogger().warning("Failed to remove Log4J filter: " + e.getMessage());
            }
        }

        for (Player online : Bukkit.getOnlinePlayers()) {
            UUID uuid = online.getUniqueId();
            if ("AUTHENTICATED".equals(playerState.get(uuid))) {
                continue;
            }
            persistLimboState(online);
            if (hideInventoryEnabled) {
                ItemStack[] items = inventories.get(uuid);
                if (items != null) {
                    online.getInventory().setContents(items);
                }
            }
        }

        if (databaseManager != null) {
            try {
                databaseManager.close();
            } catch (SQLException e) {
                getLogger().severe("Failed to close database: " + e.getMessage());
            }
        }

        if (cleanupTaskId != -1) {
            Bukkit.getScheduler().cancelTask(cleanupTaskId);
        }

        clearAllCaptchaBlocks();

        for (org.bukkit.entity.BlockDisplay display : captchaDisplays.values()) {
            if (display != null && display.isValid()) {
                display.remove();
            }
        }

        lastLocations.clear();
        sessionExpiry.clear();
        sessionIPs.clear();
        captchaCreationInProgress.clear();
        inventories.clear();
        captchaDisplays.clear();
        activeReminders.clear();
    }

    private void setupLimboWorld() {
        limboWorld = Bukkit.getWorld("limbo");
        if (limboWorld == null) {
            WorldCreator wc = new WorldCreator("limbo");
            wc.type(WorldType.FLAT);
            wc.generateStructures(false);
            wc.generatorSettings("{\"layers\": [{\"block\": \"air\", \"height\": 1}], \"biome\":\"plains\"}");
            limboWorld = Bukkit.createWorld(wc);
            limboWorld.setGameRule(GameRule.DO_MOB_SPAWNING, false);
            limboWorld.setGameRule(GameRule.DO_DAYLIGHT_CYCLE, false);
            limboWorld.setGameRule(GameRule.DO_WEATHER_CYCLE, false);
            limboWorld.getBlockAt(0, 63, 0).setType(Material.BARRIER);
            limboWorld.getBlockAt(0, 60, 0).setType(Material.BARRIER);
            limboWorld.getBlockAt(1, 60, 0).setType(Material.BARRIER);
            limboWorld.getBlockAt(0, 60, 1).setType(Material.BARRIER);
            limboWorld.getBlockAt(1, 60, 1).setType(Material.BARRIER);
            limboWorld.getBlockAt(-1, 60, 0).setType(Material.BARRIER);
            limboWorld.getBlockAt(0, 60, -1).setType(Material.BARRIER);
            limboWorld.getBlockAt(-1, 60, -1).setType(Material.BARRIER);
            limboWorld.getBlockAt(1, 60, -1).setType(Material.BARRIER);
            limboWorld.getBlockAt(-1, 60, 1).setType(Material.BARRIER);
        }
    }

    private net.kyori.adventure.text.Component msg(String key, String... args) {
        String path = key;
        String template = messagesConfig.getString(path, "<red>" + key + "</red>");
        if (template == null) template = "<red>" + key + "</red>";
        for (int i = 0; i < args.length; i += 2) {
            if (i + 1 < args.length) {
                template = template.replace(args[i], args[i + 1]);
            }
        }
        return MiniMessage.miniMessage().deserialize(template);
    }

    private void loadMessages() {
        messagesFile = new File(getDataFolder(), "messages.yml");
        if (!messagesFile.exists()) {
            saveResource("messages.yml", false);
        }
        messagesConfig = YamlConfiguration.loadConfiguration(messagesFile);
    }

    private void stopReminder(UUID uuid) {
        BukkitTask task = activeReminders.remove(uuid);
        if (task != null) {
            task.cancel();
        }
    }

    @EventHandler
    public void onPlayerLogin(PlayerLoginEvent event) {
        Player existing = Bukkit.getPlayer(event.getPlayer().getName());
        if (existing != null && existing.isOnline()) {
            event.disallow(PlayerLoginEvent.Result.KICK_OTHER,
                    net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer.legacySection().serialize(msg("error.already-online")));
        }
    }

    @EventHandler
    public void onPlayerMove(PlayerMoveEvent event) {
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();

        String state = playerState.get(uuid);

        if (!player.getWorld().equals(limboWorld)) {
            if (state != null && !"AUTHENTICATED".equals(state)) {
                savePlayerState(player);
                teleportToLimbo(player);
                startAuthProcess(player, uuid);
                event.setCancelled(true);
                return;
            }
            return;
        }

        if ("AUTHENTICATED".equals(state)) {
            teleportToSavedLocation(player);
            player.sendMessage(msg("success.restored-from-limbo"));
            event.setCancelled(true);
            return;
        }

        boolean shouldRestrictMovement = (captchaEnabled && !captchaPassed.getOrDefault(uuid, false))
                || !"AUTHENTICATED".equals(state);

        if (shouldRestrictMovement) {
            Location from = event.getFrom();
            Location to = event.getTo();

            if (to != null && (from.getX() != to.getX()
                    || from.getY() != to.getY()
                    || from.getZ() != to.getZ())) {
                Location loc = new Location(limboWorld, 0.5, 64, 0.5);
                player.teleport(loc);
                event.setCancelled(true);
            }
        }
    }

    @EventHandler
    public void onPlayerRespawn(PlayerRespawnEvent event) {
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();

        String state = playerState.get(uuid);
        if (state == null || !"AUTHENTICATED".equals(state)) {
            event.setRespawnLocation(new Location(limboWorld, 0.5, 64, 0.5));
            Bukkit.getScheduler().runTaskLater(this, () -> {
                if (player.isOnline() && !"AUTHENTICATED".equals(playerState.get(uuid))) {
                    teleportToLimbo(player);
                    startAuthProcess(player, uuid);
                }
            }, 5);
        }
    }

    private void checkAndTeleportFromLimbo(Player player) {
        UUID uuid = player.getUniqueId();

        if ("AUTHENTICATED".equals(playerState.get(uuid)) &&
                player.getWorld().equals(limboWorld)) {
            if (player.isOnline()) {
                teleportToSavedLocation(player);
                player.sendMessage(msg("success.restored-from-limbo"));
            }
        }
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();

        if (player.isInsideVehicle()) {
            player.leaveVehicle();
        }
        captchaBlocks.remove(uuid);
        captchaPassed.remove(uuid);
        captchaCreationInProgress.remove(uuid);
        loadLimboState(uuid);

        if (playersDataCache.containsKey(uuid)) {
            playerState.put(uuid, "REGISTERED");
            rememberUsername(player);
        } else {
            playerState.put(uuid, "UNREGISTERED");
        }

        if (!player.getWorld().equals(limboWorld)) {
            savePlayerState(player);
        }

        if (sessionExpiry.containsKey(uuid) && sessionExpiry.get(uuid) > System.currentTimeMillis()
                && sessionIPs.containsKey(uuid)) {
            String currentIP = player.getAddress().getAddress().getHostAddress();
            String sessionIP = sessionIPs.get(uuid);

            if (currentIP.equals(sessionIP)) {
                sessionExpiry.remove(uuid);
                sessionIPs.remove(uuid);
                restorePlayer(player);
                new BukkitRunnable() {
                    @Override
                    public void run() {
                        if (player.isOnline()) {
                            player.sendMessage(msg("success.recent-session"));
                        }
                    }
                }.runTaskLater(this, 20);
                return;
            } else {
                sessionExpiry.remove(uuid);
                sessionIPs.remove(uuid);
            }
        }

        if (premiumEnabled && packetListener != null) {
            PremiumPacketListener.VerifiedLogin verified = packetListener.takeVerified(
                    PremiumPacketListener.addressKey(player.getAddress()), player.getName());
            PlayerData premiumData = playersDataCache.get(uuid);
            if (verified != null && premiumData != null
                    && premiumData.isPremium()
                    && verified.mojangUuid().equals(premiumData.premiumUUID)) {
                getLogger().info("Premium auto-login for " + player.getName()
                        + " (" + verified.mojangUuid() + ")");
                restorePlayer(player);
                player.sendMessage(msg("success.premium-login"));
                return;
            }
        }

        teleportToLimbo(player);
        startAuthProcess(player, uuid);
    }

    private void startAuthProcess(Player player, UUID uuid) {
        if (!captchaEnabled) {
            captchaPassed.put(uuid, true);

            stopReminder(uuid);

            BukkitTask task = new BukkitRunnable() {
                @Override
                public void run() {
                    if (!player.isOnline() || "AUTHENTICATED".equals(playerState.get(uuid))) {
                        activeReminders.remove(uuid);
                        this.cancel();
                        return;
                    }
                    String state = playerState.get(uuid);
                    if ("REGISTERED".equals(state)) {
                        player.sendMessage(msg("reminder.login"));
                    } else {
                        player.sendMessage(msg("reminder.register"));
                    }
                }
            }.runTaskTimer(this, 100, 100);

            activeReminders.put(uuid, task);
        } else {
            new BukkitRunnable() {
                @Override
                public void run() {
                    if (player.isOnline()) {
                        createCaptcha(player);
                    }
                }
            }.runTaskLater(this, 5);
        }
    }

    private void savePlayerState(Player player) {
        UUID uuid = player.getUniqueId();
        lastLocations.put(uuid, player.getLocation());

        if (hideInventoryEnabled && !inventories.containsKey(uuid)) {
            inventories.put(uuid, player.getInventory().getContents());
        }
    }

    private void persistLimboState(Player player) {
        UUID uuid = player.getUniqueId();
        Location location = lastLocations.get(uuid);
        ItemStack[] items = hideInventoryEnabled ? inventories.get(uuid) : null;
        byte[] inventoryBytes = items != null ? serializeInventory(items) : null;

        if (location == null && inventoryBytes == null) {
            return;
        }

        try {
            databaseManager.saveLimboState(uuid, location, inventoryBytes);
        } catch (SQLException e) {
            getLogger().warning("Failed to save limbo state for " + player.getName() + ": " + e.getMessage());
        }
    }

    private void loadLimboState(UUID uuid) {
        if (lastLocations.containsKey(uuid)) {
            return;
        }

        LimboState state;
        try {
            state = databaseManager.loadLimboState(uuid);
        } catch (SQLException e) {
            getLogger().warning("Failed to load limbo state for " + uuid + ": " + e.getMessage());
            return;
        }
        if (state == null) {
            return;
        }

        Location location = state.toLocation();
        if (location != null) {
            lastLocations.put(uuid, location);
        }

        if (hideInventoryEnabled && state.inventory() != null && !inventories.containsKey(uuid)) {
            ItemStack[] items = deserializeInventory(state.inventory());
            if (items != null) {
                inventories.put(uuid, items);
            }
        }
    }

    private void deleteLimboState(UUID uuid) {
        try {
            databaseManager.deleteLimboState(uuid);
        } catch (SQLException e) {
            getLogger().warning("Failed to delete limbo state for " + uuid + ": " + e.getMessage());
        }
    }

    private byte[] serializeInventory(ItemStack[] items) {
        try (ByteArrayOutputStream bytes = new ByteArrayOutputStream();
             BukkitObjectOutputStream out = new BukkitObjectOutputStream(bytes)) {
            out.writeObject(items);
            return bytes.toByteArray();
        } catch (IOException e) {
            getLogger().warning("Failed to serialize inventory: " + e.getMessage());
            return null;
        }
    }

    private ItemStack[] deserializeInventory(byte[] data) {
        try (BukkitObjectInputStream in = new BukkitObjectInputStream(new ByteArrayInputStream(data))) {
            return (ItemStack[]) in.readObject();
        } catch (IOException | ClassNotFoundException e) {
            getLogger().warning("Failed to deserialize inventory: " + e.getMessage());
            return null;
        }
    }

    private void teleportToLimbo(Player player) {
        if (player.isInsideVehicle()) {
            player.leaveVehicle();
        }
        if (!player.getWorld().equals(limboWorld)) {
            savePlayerState(player);
        }
        persistLimboState(player);

        Location loc = new Location(limboWorld, 0.5, 64, 0.5);

        loc.setYaw(180);
        loc.setPitch(0);

        player.teleport(loc);

        if (hideInventoryEnabled) {
            player.getInventory().clear();
        }

        for (Player onlinePlayer : Bukkit.getOnlinePlayers()) {
            if (onlinePlayer == player) continue;
            onlinePlayer.hidePlayer(this, player);
            player.hidePlayer(this, onlinePlayer);
        }

        if (captchaEnabled) {
            new BukkitRunnable() {
                @Override
                public void run() {
                    if (player.isOnline()) {
                        player.sendMessage(msg("captcha.please-pass"));
                    }
                }
            }.runTaskLater(this, 40);
        }
    }

    private void createCaptcha(Player player) {
        if (!captchaEnabled) {
            captchaPassed.put(player.getUniqueId(), true);
            return;
        }

        UUID uuid = player.getUniqueId();

        if (captchaCreationInProgress.getOrDefault(uuid, false)) {
            return;
        }

        captchaCreationInProgress.put(uuid, true);

        Location loc = player.getLocation();
        if (!player.getWorld().equals(limboWorld)) {
            captchaCreationInProgress.put(uuid, false);
            return;
        }

        Block oldCaptchaBlock = captchaBlocks.get(uuid);
        if (oldCaptchaBlock != null && oldCaptchaBlock.getType() == Material.GOLD_BLOCK) {
            oldCaptchaBlock.setType(Material.AIR);
        }

        org.bukkit.entity.BlockDisplay oldDisplay = captchaDisplays.remove(uuid);
        if (oldDisplay != null && oldDisplay.isValid()) {
            oldDisplay.remove();
        }

        List<Block> blocks = new ArrayList<>();

        blocks.add(loc.clone().add(3, 1, 0).getBlock());
        blocks.add(loc.clone().add(-3, 1, 0).getBlock());
        blocks.add(loc.clone().add(0, 1, 3).getBlock());
        blocks.add(loc.clone().add(0, 1, -3).getBlock());
        blocks.add(loc.clone().add(2, 1, 2).getBlock());
        blocks.add(loc.clone().add(2, 1, -2).getBlock());
        blocks.add(loc.clone().add(-2, 1, 2).getBlock());
        blocks.add(loc.clone().add(-2, 1, -2).getBlock());

        for (Block block : blocks) {
            block.setType(Material.GOLD_BLOCK);
        }

        Block captchaBlock = blocks.get(ThreadLocalRandom.current().nextInt(blocks.size()));
        captchaBlocks.put(uuid, captchaBlock);
        limboCaptchaBlocks.addAll(blocks);
        captchaPassed.put(uuid, false);

        spawnCaptchaDisplay(player, captchaBlock);
        showParticles(player, captchaBlock);

        new BukkitRunnable() {
            @Override
            public void run() {
                captchaCreationInProgress.put(uuid, false);
            }
        }.runTaskLater(this, 10);
    }

    private void clearAllCaptchaBlocks() {
        for (Block block : limboCaptchaBlocks) {
            if (block.getType() == Material.GOLD_BLOCK) {
                block.setType(Material.AIR);
            }
        }
        limboCaptchaBlocks.clear();
    }

    private void clearCaptchaBlocksIfUnused(UUID exclude) {
        if (limboCaptchaBlocks.isEmpty()) {
            return;
        }
        for (Player online : Bukkit.getOnlinePlayers()) {
            UUID other = online.getUniqueId();
            if (other.equals(exclude)) {
                continue;
            }
            if (!"AUTHENTICATED".equals(playerState.get(other))
                    && online.getWorld().equals(limboWorld)
                    && !captchaPassed.getOrDefault(other, true)) {
                return;
            }
        }
        clearAllCaptchaBlocks();
    }

    private void spawnCaptchaDisplay(Player player, Block block) {
        UUID uuid = player.getUniqueId();
        Location displayLoc = block.getLocation();

        org.bukkit.entity.BlockDisplay blockDisplay = block.getWorld().spawn(displayLoc, org.bukkit.entity.BlockDisplay.class, display -> {
            display.setBlock(Bukkit.createBlockData(Material.RED_STAINED_GLASS));
            display.setGlowing(true);
            display.setGlowColorOverride(Color.fromRGB(255, 105, 180));
            display.setPersistent(false);
            display.setVisibleByDefault(false);
        });

        player.showEntity(this, blockDisplay);
        captchaDisplays.put(uuid, blockDisplay);
    }

    private void showParticles(Player player, Block block) {
        if (!captchaEnabled) {
            return;
        }

        new BukkitRunnable() {
            @Override
            public void run() {
                if (!player.isOnline() || captchaPassed.getOrDefault(player.getUniqueId(), true)) {
                    cancel();
                    return;
                }

                double minX = block.getX();
                double minY = block.getY();
                double minZ = block.getZ();
                double maxX = minX + 1;
                double maxY = minY + 1;
                double maxZ = minZ + 1;

                for (double ratio = 0; ratio <= 1; ratio += 0.1) {
                    spawnParticleForPlayer(player, minX + ratio * (maxX - minX), minY, minZ);
                    spawnParticleForPlayer(player, minX + ratio * (maxX - minX), minY, maxZ);
                    spawnParticleForPlayer(player, minX + ratio * (maxX - minX), maxY, minZ);
                    spawnParticleForPlayer(player, minX + ratio * (maxX - minX), maxY, maxZ);

                    spawnParticleForPlayer(player, minX, minY + ratio * (maxY - minY), minZ);
                    spawnParticleForPlayer(player, minX, minY + ratio * (maxY - minY), maxZ);
                    spawnParticleForPlayer(player, maxX, minY + ratio * (maxY - minY), minZ);
                    spawnParticleForPlayer(player, maxX, minY + ratio * (maxY - minY), maxZ);

                    spawnParticleForPlayer(player, minX, minY, minZ + ratio * (maxZ - minZ));
                    spawnParticleForPlayer(player, minX, maxY, minZ + ratio * (maxZ - minZ));
                    spawnParticleForPlayer(player, maxX, minY, minZ + ratio * (maxZ - minZ));
                    spawnParticleForPlayer(player, maxX, maxY, minZ + ratio * (maxZ - minZ));
                }
            }
        }.runTaskTimer(this, 0, 10);
    }

    private void spawnParticleForPlayer(Player player, double x, double y, double z) {
        player.spawnParticle(
                Particle.DUST,
                new Location(player.getWorld(), x, y, z),
                1,
                0, 0, 0,
                1,
                new Particle.DustOptions(Color.RED, 1.0f),
                true
        );
    }

    @EventHandler
    public void onPlayerInteract(PlayerInteractEvent event) {
        if (!captchaEnabled) {
            return;
        }

        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();

        if (!player.getWorld().equals(limboWorld) ||
                captchaPassed.getOrDefault(uuid, true)) {
            return;
        }

        if (event.getAction() == Action.RIGHT_CLICK_BLOCK) {
            Block clicked = event.getClickedBlock();
            Block captchaBlock = captchaBlocks.get(uuid);

            if (clicked != null && clicked.equals(captchaBlock)) {
                captchaPassed.put(uuid, true);
                String state = playerState.get(uuid);

                if ("REGISTERED".equals(state)) {
                    player.sendMessage(msg("success.captcha-passed-login"));
                } else {
                    player.sendMessage(msg("success.captcha-passed-register"));
                }

                stopReminder(uuid);

                org.bukkit.entity.BlockDisplay display = captchaDisplays.remove(uuid);
                if (display != null && display.isValid()) {
                    display.remove();
                }
                clearCaptchaBlocksIfUnused(uuid);

                BukkitTask task = new BukkitRunnable() {
                    @Override
                    public void run() {
                        if (!player.isOnline() || "AUTHENTICATED".equals(playerState.get(uuid))) {
                            activeReminders.remove(uuid);
                            this.cancel();
                            return;
                        }
                        String currentState = playerState.get(uuid);
                        if ("REGISTERED".equals(currentState)) {
                            player.sendMessage(msg("reminder.login"));
                        } else {
                            player.sendMessage(msg("reminder.register"));
                        }
                    }
                }.runTaskTimer(this, 100, 100);

                activeReminders.put(uuid, task);

            } else {
                stopReminder(uuid);

                org.bukkit.entity.BlockDisplay display = captchaDisplays.remove(uuid);
                if (display != null && display.isValid()) {
                    display.remove();
                }

                player.kick(msg("kick.captcha-failed"));
                captchaBlocks.remove(uuid);
                captchaPassed.remove(uuid);
            }
        }
    }

    @EventHandler
    public void onPlayerDropItem(PlayerDropItemEvent event) {
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();

        if (player.getWorld().equals(limboWorld) || !"AUTHENTICATED".equals(playerState.get(uuid))) {
            event.setCancelled(true);
            player.sendMessage(msg("error.cannot-drop-items"));
        }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        String cmdName = cmd.getName().toLowerCase();

        if (cmdName.equals("register") || cmdName.equals("reg")) {
            if (!(sender instanceof Player)) {
                sender.sendMessage(msg("error.command-only-players"));
                return true;
            }
            Player player = (Player) sender;
            boolean result = handleRegister(player, args);

            if (result && "AUTHENTICATED".equals(playerState.get(player.getUniqueId()))) {
                stopReminder(player.getUniqueId());
            }
            return result;
        } else if (cmdName.equals("login") || cmdName.equals("l")) {
            if (!(sender instanceof Player)) {
                sender.sendMessage(msg("error.command-only-players"));
                return true;
            }
            Player player = (Player) sender;
            boolean result = handleLogin(player, args);

            if (result && "AUTHENTICATED".equals(playerState.get(player.getUniqueId()))) {
                stopReminder(player.getUniqueId());
            }
            return result;
        } else if (cmdName.equals("changepassword")) {
            if (!(sender instanceof Player)) {
                sender.sendMessage(msg("error.command-only-players"));
                return true;
            }
            return handleChangePassword((Player) sender, args);
        } else if (cmdName.equals("resetpassword") || cmdName.equals("unregister")) {
            return handleResetPassword(sender, args);
        } else if (cmdName.equals("premium")) {
            if (!(sender instanceof Player)) {
                sender.sendMessage(msg("error.command-only-players"));
                return true;
            }
            return handlePremiumCommand((Player) sender, args);
        } else {
            return false;
        }
    }

    private boolean handleRegister(Player player, String[] args) {
        UUID uuid = player.getUniqueId();

        if (captchaEnabled && !captchaPassed.getOrDefault(uuid, false)) {
            player.sendMessage(msg("captcha.first-pass"));
            return true;
        }

        if (args.length < 2) {
            player.sendMessage(msg("usage.register"));
            return true;
        }

        if (!args[0].equals(args[1])) {
            player.sendMessage(msg("error.passwords-not-match"));
            return true;
        }

        if (args[0].length() < 8) {
            player.sendMessage(msg("error.password-too-short"));
            return true;
        }

        if (!passwordPattern.matcher(args[0]).matches()) {
            player.sendMessage(msg("error.password-requirements"));
            return true;
        }

        if (playersDataCache.containsKey(uuid)) {
            player.sendMessage(msg("error.already-registered"));
            return true;
        }

        registerPlayer(player, args[0]);
        return true;
    }

    private boolean handleLogin(Player player, String[] args) {
        UUID uuid = player.getUniqueId();

        if (captchaEnabled && !captchaPassed.getOrDefault(uuid, false)) {
            player.sendMessage(msg("captcha.first-pass"));
            return true;
        }

        if (args.length < 1) {
            player.sendMessage(msg("usage.login"));
            return true;
        }

        PlayerData data = playersDataCache.get(uuid);
        if (data == null) {
            player.sendMessage(msg("error.not-registered"));
            return true;
        }

        if (!authInProgress.add(uuid)) {
            player.sendMessage(msg("error.auth-in-progress"));
            return true;
        }

        String password = args[0];
        String passwordHash = data.passwordHash;

        Bukkit.getScheduler().runTaskAsynchronously(this, () -> {
            boolean valid = verifyPassword(password, passwordHash);
            Bukkit.getScheduler().runTask(this, () -> {
                authInProgress.remove(uuid);
                if (!player.isOnline()) {
                    return;
                }

                if (valid) {
                    restorePlayer(player);
                    player.sendMessage(msg("success.login"));
                    failedLoginAttempts.remove(uuid);
                    return;
                }

                int attempts = failedLoginAttempts.getOrDefault(uuid, 0) + 1;
                failedLoginAttempts.put(uuid, attempts);

                if (attempts >= 3) {
                    player.kick(msg("kick.login-attempts"));
                    failedLoginAttempts.remove(uuid);
                } else {
                    player.sendMessage(msg("error.wrong-password", "%attempts%", String.valueOf(attempts)));
                }
            });
        });
        return true;
    }

    private boolean handleResetPassword(CommandSender sender, String[] args) {
        if (sender instanceof Player) {
            Player player = (Player) sender;
            if (!player.hasPermission("pawsomelogin.resetpassword")) {
                player.sendMessage(msg("error.no-permission"));
                return true;
            }
        }

        if (args.length < 1) {
            sender.sendMessage(msg("usage.resetpassword"));
            return true;
        }

        String username = args[0];
        boolean result = resetPassword(username);

        if (result) {
            sender.sendMessage(msg("success.reset-password", "%player%", username));
        } else {
            sender.sendMessage(msg("error.reset-password-failed", "%player%", username));
        }
        return true;
    }

    private boolean resetPassword(String username) {
        OfflinePlayer offlinePlayer = Bukkit.getOfflinePlayer(username);
        UUID uuid = offlinePlayer.getUniqueId();

        if (playersDataCache.containsKey(uuid)) {
            try {
                databaseManager.deletePlayer(uuid);
                PlayerData removed = playersDataCache.remove(uuid);
                if (removed != null && removed.username != null) {
                    usernameIndex.remove(removed.username.toLowerCase(Locale.ROOT), uuid);
                }

                playerState.remove(uuid);
                sessionExpiry.remove(uuid);
                sessionIPs.remove(uuid);
                failedLoginAttempts.remove(uuid);
                stopReminder(uuid);

                Player online = Bukkit.getPlayer(uuid);
                if (online != null && online.isOnline()) {
                    online.kick(msg("kick.password-reset"));
                }

                getLogger().info("Пароль для игрока " + username + " (" + uuid + ") был сброшен.");
                return true;
            } catch (SQLException e) {
                getLogger().severe("Ошибка при сбросе пароля для " + uuid + ": " + e.getMessage());
                return false;
            }
        }
        return false;
    }

    private boolean handleChangePassword(Player player, String[] args) {
        UUID uuid = player.getUniqueId();

        if (!"AUTHENTICATED".equals(playerState.get(uuid))) {
            player.sendMessage(msg("error.not-authenticated"));
            return true;
        }

        if (args.length < 3) {
            player.sendMessage(msg("usage.changepassword"));
            return true;
        }

        PlayerData data = playersDataCache.get(uuid);
        if (data == null) {
            player.sendMessage(msg("error.not-registered"));
            return true;
        }

        if (!args[1].equals(args[2])) {
            player.sendMessage(msg("error.new-passwords-not-match"));
            return true;
        }

        if (args[1].length() < 8) {
            player.sendMessage(msg("error.new-password-too-short"));
            return true;
        }

        if (!passwordPattern.matcher(args[1]).matches()) {
            player.sendMessage(msg("error.new-password-requirements"));
            return true;
        }

        if (!authInProgress.add(uuid)) {
            player.sendMessage(msg("error.auth-in-progress"));
            return true;
        }

        String oldPassword = args[0];
        String newPassword = args[1];
        String oldHash = data.passwordHash;

        Bukkit.getScheduler().runTaskAsynchronously(this, () -> {
            if (!verifyPassword(oldPassword, oldHash)) {
                Bukkit.getScheduler().runTask(this, () -> {
                    authInProgress.remove(uuid);
                    if (player.isOnline()) {
                        player.sendMessage(msg("error.old-password-wrong"));
                    }
                });
                return;
            }

            String newHash = hashPassword(newPassword);
            try {
                databaseManager.updatePlayerPassword(uuid, newHash);
            } catch (SQLException e) {
                getLogger().severe("Password update failed for " + uuid + ": " + e.getMessage());
                Bukkit.getScheduler().runTask(this, () -> {
                    authInProgress.remove(uuid);
                    if (player.isOnline()) {
                        player.sendMessage(msg("error.change-password-error"));
                    }
                });
                return;
            }

            Bukkit.getScheduler().runTask(this, () -> {
                authInProgress.remove(uuid);
                PlayerData latest = playersDataCache.get(uuid);
                if (latest != null) {
                    playersDataCache.put(uuid, new PlayerData(newHash, latest.premiumUUID, latest.username));
                }
                if (player.isOnline()) {
                    player.sendMessage(msg("success.change-password"));
                }
            });
        });
        return true;
    }

    private void registerPlayer(Player player, String password) {
        UUID uuid = player.getUniqueId();
        String name = player.getName();
        Bukkit.getScheduler().runTaskAsynchronously(this, () -> {
            String hash = hashPassword(password);
            try {
                databaseManager.insertPlayer(uuid, hash, null, name);
                Bukkit.getScheduler().runTask(this, () -> {
                    playersDataCache.put(uuid, new PlayerData(hash, null, name));
                    usernameIndex.put(name.toLowerCase(Locale.ROOT), uuid);
                    playerState.put(uuid, "REGISTERED");
                    restorePlayer(player);
                    player.sendMessage(msg("success.register"));
                });
            } catch (SQLException e) {
                getLogger().severe("Player registration failed for " + uuid + ": " + e.getMessage());
                Bukkit.getScheduler().runTask(this, () ->
                        player.sendMessage(msg("error.register-error")));
            }
        });
    }

    private void restorePlayer(Player player) {
        UUID uuid = player.getUniqueId();

        if (hideInventoryEnabled) {
            ItemStack[] inv = inventories.get(uuid);
            if (inv != null) {
                player.getInventory().setContents(inv);
            }
        }

        for (Player onlinePlayer : Bukkit.getOnlinePlayers()) {
            if (onlinePlayer == player) continue;
            onlinePlayer.showPlayer(this, player);
            player.showPlayer(this, onlinePlayer);
        }

        teleportToSavedLocation(player);
        playerState.put(uuid, "AUTHENTICATED");

        lastLocations.remove(uuid);
        inventories.remove(uuid);
        captchaBlocks.remove(uuid);
        captchaPassed.remove(uuid);
        captchaCreationInProgress.remove(uuid);
        clearCaptchaBlocksIfUnused(uuid);
        deleteLimboState(uuid);

        org.bukkit.entity.BlockDisplay display = captchaDisplays.remove(uuid);
        if (display != null && display.isValid()) {
            display.remove();
        }

        stopReminder(uuid);
    }

    private void teleportToSavedLocation(Player player) {
        UUID uuid = player.getUniqueId();
        Location loc = lastLocations.get(uuid);
        World targetWorld = null;
        Location targetLocation = null;

        if (loc != null && loc.getWorld() != null) {
            targetWorld = Bukkit.getWorld(loc.getWorld().getName());
            if (targetWorld != null && !targetWorld.equals(limboWorld)) {
                targetLocation = loc;
            }
        }

        if (targetLocation == null) {
            for (World world : Bukkit.getWorlds()) {
                if (!world.equals(limboWorld)) {
                    targetWorld = world;
                    targetLocation = targetWorld.getSpawnLocation();
                    break;
                }
            }
        }

        if (targetWorld != null && targetLocation != null) {
            player.teleport(targetLocation);
        } else {
            getLogger().warning("Не удалось найти мир для телепортации!");
        }
    }

    private String hashPassword(String password) {
        try {
            String data = password + pepper;
            return argon2.hash(4, 65536, 1, data.toCharArray());
        } catch (Exception e) {
            throw new RuntimeException("Argon2 hashing error", e);
        }
    }

    private boolean verifyPassword(String password, String hash) {
        try {
            String data = password + pepper;
            return argon2.verify(hash, data.toCharArray());
        } catch (Exception e) {
            getLogger().warning("Password verification failed: " + e.getMessage());
            return false;
        }
    }

    @EventHandler
    public void onPlayerCommand(PlayerCommandPreprocessEvent event) {
        Player player = event.getPlayer();
        if (!player.getWorld().equals(limboWorld)) return;

        String cmd = event.getMessage().split(" ")[0].substring(1).toLowerCase();
        if (cmd.equals("register") || cmd.equals("reg") ||
                cmd.equals("login") || cmd.equals("l") ||
                cmd.equals("resetpassword") ||
                cmd.equals("changepassword")) {
            return;
        }

        event.setCancelled(true);
        String state = playerState.get(player.getUniqueId());

        if ("REGISTERED".equals(state)) {
            player.sendMessage(msg("info.use-login-cmd"));
        } else {
            player.sendMessage(msg("info.use-register-cmd"));
        }
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        if (player.isInsideVehicle()) {
            player.leaveVehicle();
        }
        UUID uuid = player.getUniqueId();

        boolean authenticated = "AUTHENTICATED".equals(playerState.get(uuid));
        if (!authenticated) {
            persistLimboState(player);
        }

        if (premiumEnabled && packetListener != null) {
            packetListener.removeVerified(PremiumPacketListener.addressKey(player.getAddress()));
        }

        if (!player.getWorld().equals(limboWorld)) {
            lastLocations.remove(uuid);
            if (hideInventoryEnabled) {
                inventories.remove(uuid);
            }
        }

        if (authenticated) {
            sessionExpiry.put(uuid, System.currentTimeMillis() + 10 * 60 * 1000);
            String ip = player.getAddress().getAddress().getHostAddress();
            sessionIPs.put(uuid, ip);
        } else {
            sessionExpiry.remove(uuid);
            sessionIPs.remove(uuid);
        }

        captchaBlocks.remove(uuid);
        captchaPassed.remove(uuid);
        clearCaptchaBlocksIfUnused(uuid);
        playerState.remove(uuid);
        failedLoginAttempts.remove(uuid);
        authInProgress.remove(uuid);
        captchaCreationInProgress.remove(uuid);

        stopReminder(uuid);

        org.bukkit.entity.BlockDisplay display = captchaDisplays.remove(uuid);
        if (display != null && display.isValid()) {
            display.remove();
        }
    }

    static class PlayerData {
        final String passwordHash;
        final UUID premiumUUID;
        final String username;

        PlayerData(String passwordHash) {
            this(passwordHash, null, null);
        }

        PlayerData(String passwordHash, UUID premiumUUID) {
            this(passwordHash, premiumUUID, null);
        }

        PlayerData(String passwordHash, UUID premiumUUID, String username) {
            this.passwordHash = passwordHash;
            this.premiumUUID = premiumUUID;
            this.username = username;
        }

        boolean isPremium() {
            return premiumUUID != null;
        }
    }

    record LimboState(String world, double x, double y, double z, float yaw, float pitch, byte[] inventory) {
        Location toLocation() {
            if (world == null) {
                return null;
            }
            World target = Bukkit.getWorld(world);
            if (target == null) {
                return null;
            }
            return new Location(target, x, y, z, yaw, pitch);
        }
    }

    private String loadPepper() {
        String configured = getConfig().getString("password-pepper", "");
        if (configured != null && !configured.isEmpty()) {
            return configured;
        }

        byte[] raw = new byte[32];
        new SecureRandom().nextBytes(raw);
        String generated = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        pepperGenerated = true;

        File configFile = new File(getDataFolder(), "config.yml");
        try {
            String text = configFile.exists()
                    ? new String(Files.readAllBytes(configFile.toPath()), StandardCharsets.UTF_8)
                    : "";
            String line = "password-pepper: \"" + generated + "\"";
            Matcher matcher = Pattern.compile("(?m)^password-pepper:.*$").matcher(text);
            if (matcher.find()) {
                text = matcher.replaceFirst(Matcher.quoteReplacement(line));
            } else {
                if (!text.isEmpty() && !text.endsWith("\n")) {
                    text += "\n";
                }
                text += line + "\n";
            }
            Files.write(configFile.toPath(), text.getBytes(StandardCharsets.UTF_8));
            reloadConfig();
            getLogger().info("Generated a new password pepper and stored it in config.yml");
        } catch (IOException e) {
            getLogger().severe("Failed to store password pepper in config.yml: " + e.getMessage());
        }
        return generated;
    }

    private boolean handlePremiumCommand(Player player, String[] args) {
        if (!premiumEnabled) {
            player.sendMessage(msg("error.premium-not-available"));
            return true;
        }

        if (!"AUTHENTICATED".equals(playerState.get(player.getUniqueId()))) {
            player.sendMessage(msg("error.not-authenticated"));
            return true;
        }

        if (args.length < 1) {
            player.sendMessage(msg("usage.premium"));
            return true;
        }

        String subCommand = args[0].toLowerCase();
        UUID uuid = player.getUniqueId();

        if (subCommand.equals("link")) {
            String targetName = args.length >= 2 ? args[1] : player.getName();
            if (!targetName.equalsIgnoreCase(player.getName())) {
                player.sendMessage(msg("error.premium-name-mismatch"));
                return true;
            }

            PlayerData data = playersDataCache.get(uuid);

            if (data != null && data.isPremium()) {
                player.sendMessage(msg("success.premium-linked"));
                return true;
            }

            Bukkit.getScheduler().runTaskAsynchronously(this, () -> {
                PremiumProvider.PremiumUser premiumUser = premiumProvider.getUserForName(targetName);

                Bukkit.getScheduler().runTask(this, () -> {
                    if (!player.isOnline()) return;

                    if (premiumUser == null) {
                        player.sendMessage(msg("error.premium-not-premium"));
                        return;
                    }

                    for (Map.Entry<UUID, PlayerData> entry : playersDataCache.entrySet()) {
                        if (entry.getValue() != null && entry.getValue().isPremium()
                                && entry.getValue().premiumUUID.equals(premiumUser.uuid())
                                && !entry.getKey().equals(uuid)) {
                            player.sendMessage(msg("error.premium-already-linked"));
                            return;
                        }
                    }

                    PlayerData currentData = playersDataCache.get(uuid);
                    if (currentData == null) {
                        player.sendMessage(msg("error.premium-not-premium"));
                        return;
                    }
                    UUID premiumUuid = premiumUser.uuid();

                    Bukkit.getScheduler().runTaskAsynchronously(this, () -> {
                        try {
                            databaseManager.updatePremiumUUID(uuid, premiumUuid);
                            Bukkit.getScheduler().runTask(this, () -> {
                                PlayerData latest = playersDataCache.get(uuid);
                                if (latest == null) {
                                    return;
                                }
                                playersDataCache.put(uuid,
                                        new PlayerData(latest.passwordHash, premiumUuid, latest.username));
                                player.sendMessage(msg("success.premium-linked"));
                            });
                        } catch (SQLException e) {
                            getLogger().warning("Failed to link premium UUID for " + player.getName() + ": " + e.getMessage());
                            Bukkit.getScheduler().runTask(this, () ->
                                    player.sendMessage(msg("error.change-password-error")));
                        }
                    });
                });
            });
        } else if (subCommand.equals("unlink")) {
            PlayerData data = playersDataCache.get(uuid);
            if (data == null || !data.isPremium()) {
                player.sendMessage(msg("error.premium-not-linked"));
                return true;
            }

            Bukkit.getScheduler().runTaskAsynchronously(this, () -> {
                try {
                    databaseManager.updatePremiumUUID(uuid, null);
                    Bukkit.getScheduler().runTask(this, () -> {
                        PlayerData latest = playersDataCache.get(uuid);
                        if (latest != null) {
                            playersDataCache.put(uuid, new PlayerData(latest.passwordHash, null, latest.username));
                        }
                        player.sendMessage(msg("success.premium-unlinked"));
                    });
                } catch (SQLException e) {
                    getLogger().warning("Failed to unlink premium UUID for " + player.getName() + ": " + e.getMessage());
                    Bukkit.getScheduler().runTask(this, () ->
                            player.sendMessage(msg("error.change-password-error")));
                }
            });
        } else {
            player.sendMessage(msg("usage.premium"));
        }

        return true;
    }

    private void cleanupExpiredSessions() {
        long currentTime = System.currentTimeMillis();
        Iterator<Map.Entry<UUID, Long>> iterator = sessionExpiry.entrySet().iterator();

        while (iterator.hasNext()) {
            Map.Entry<UUID, Long> entry = iterator.next();
            if (entry.getValue() < currentTime) {
                UUID uuid = entry.getKey();
                iterator.remove();
                sessionIPs.remove(uuid);
            }
        }
    }
}
