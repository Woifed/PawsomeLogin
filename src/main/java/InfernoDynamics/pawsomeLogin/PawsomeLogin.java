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
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.logging.Logger;
import java.util.regex.Pattern;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.config.Configuration;

public class PawsomeLogin extends JavaPlugin implements Listener {

    private String pepper;
    private World limboWorld;
    private final Map<UUID, Location> lastLocations = new ConcurrentHashMap<>();
    private final Map<UUID, ItemStack[]> inventories = new ConcurrentHashMap<>();
    private final Map<UUID, Block> captchaBlocks = new ConcurrentHashMap<>();
    private final Map<UUID, Boolean> captchaPassed = new ConcurrentHashMap<>();
    private final Map<UUID, String> playerState = new ConcurrentHashMap<>();
    private Map<UUID, PlayerData> playersDataCache = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> failedLoginAttempts = new ConcurrentHashMap<>();
    private final Argon2 argon2 = Argon2Factory.create(Argon2Types.ARGON2id);
    private DatabaseManager databaseManager;
    private final Pattern passwordPattern = Pattern.compile("^(?=.*[A-Za-z])(?=.*\\d).{5,}$");
    private final Map<UUID, Long> sessionExpiry = new ConcurrentHashMap<>();
    private final Map<UUID, String> sessionIPs = new ConcurrentHashMap<>();
    private int cleanupTaskId = -1;

    private boolean captchaEnabled = true;
    private boolean hideInventoryEnabled = true;

    private Log4JFilter log4JFilter;

    private final Map<UUID, Boolean> captchaCreationInProgress = new ConcurrentHashMap<>();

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
            }
        }

        public void insertPlayer(UUID uuid, String passwordHash) throws SQLException {
            String sql = "INSERT INTO players(uuid, password_hash) VALUES(?,?)";
            try (PreparedStatement pstmt = connection.prepareStatement(sql)) {
                pstmt.setString(1, uuid.toString());
                pstmt.setString(2, passwordHash);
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
            String sql = "SELECT uuid, password_hash FROM players";
            try (Statement stmt = connection.createStatement();
                 ResultSet rs = stmt.executeQuery(sql)) {
                while (rs.next()) {
                    UUID uuid = UUID.fromString(rs.getString("uuid"));
                    String hash = rs.getString("password_hash");
                    players.put(uuid, new PlayerData(hash));
                }
            }
            return players;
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

        pepper = generateHWID();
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
        } catch (SQLException e) {
            getLogger().severe("Database initialization failed: " + e.getMessage());
            Bukkit.getPluginManager().disablePlugin(this);
            return;
        }

        getServer().getPluginManager().registerEvents(this, this);
        Objects.requireNonNull(getCommand("register")).setExecutor(this);
        Objects.requireNonNull(getCommand("login")).setExecutor(this);
        Objects.requireNonNull(getCommand("resetpassword")).setExecutor(this);
        Objects.requireNonNull(getCommand("changepassword")).setExecutor(this);

        cleanupTaskId = Bukkit.getScheduler().scheduleSyncRepeatingTask(
                this,
                this::cleanupExpiredSessions,
                6000,
                6000
        );
    }

    @Override
    public void onDisable() {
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

        lastLocations.clear();
        sessionExpiry.clear();
        sessionIPs.clear();
        sessionExpiry.clear();
        captchaCreationInProgress.clear();
        inventories.clear();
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

    @EventHandler
    public void onPlayerLogin(PlayerLoginEvent event) {
        Player existing = Bukkit.getPlayer(event.getPlayer().getName());
        if (existing != null && existing.isOnline()) {
            event.disallow(PlayerLoginEvent.Result.KICK_OTHER,
                    ChatColor.RED + "Игрок с таким ником уже играет на сервере!");
        }
    }

    @EventHandler
    public void onPlayerMove(PlayerMoveEvent event) {
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();

        if (player.getWorld().equals(limboWorld)) {
            String state = playerState.get(uuid);

            if ("AUTHENTICATED".equals(state)) {
                teleportToSavedLocation(player);
                player.sendMessage(ChatColor.YELLOW + "Вы были возвращены из лимбо, так как уже авторизованы.");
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
    }

    private void checkAndTeleportFromLimbo(Player player) {
        UUID uuid = player.getUniqueId();

        if ("AUTHENTICATED".equals(playerState.get(uuid)) &&
                player.getWorld().equals(limboWorld)) {
            if (player.isOnline()) {
                teleportToSavedLocation(player);
                player.sendMessage(ChatColor.YELLOW +
                        "Вы были возвращены из лимбо, так как уже авторизованы.");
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

        if (playersDataCache.containsKey(uuid)) {
            playerState.put(uuid, "REGISTERED");
        } else {
            playerState.put(uuid, "UNREGISTERED");
        }

        if ("AUTHENTICATED".equals(playerState.get(uuid))) {
            return;
        }

        if (!player.getWorld().equals(limboWorld)) {
            savePlayerState(player);
        }

        if (sessionExpiry.containsKey(uuid) && sessionExpiry.get(uuid) > System.currentTimeMillis()) {
            String currentIP = player.getAddress().getAddress().getHostAddress();
            String sessionIP = sessionIPs.get(uuid);

            if (currentIP.equals(sessionIP)) {
                playerState.put(uuid, "AUTHENTICATED");
                teleportToSavedLocation(player);
                new BukkitRunnable() {
                    @Override
                    public void run() {
                        if (player.isOnline()) {
                            player.sendMessage(ChatColor.GREEN + "Вы недавно играли!");
                        }
                    }
                }.runTaskLater(this, 20);
            } else {
                sessionExpiry.remove(uuid);
                sessionIPs.remove(uuid);
                teleportToLimbo(player);

                if (!captchaEnabled) {
                    captchaPassed.put(uuid, true);
                    String state = playerState.get(uuid);
                    if ("REGISTERED".equals(state)) {
                        player.sendMessage(ChatColor.YELLOW + "Используйте /login для входа");
                    } else {
                        player.sendMessage(ChatColor.YELLOW + "Используйте /register для регистрации");
                    }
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
        } else {
            teleportToLimbo(player);

            if (!captchaEnabled) {
                captchaPassed.put(uuid, true);
                String state = playerState.get(uuid);
                if ("REGISTERED".equals(state)) {
                    player.sendMessage(ChatColor.YELLOW + "Используйте /login для входа");
                } else {
                    player.sendMessage(ChatColor.YELLOW + "Используйте /register для регистрации");
                }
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
    }

    private void savePlayerState(Player player) {
        lastLocations.put(player.getUniqueId(), player.getLocation());

        if (hideInventoryEnabled) {
            inventories.put(player.getUniqueId(), player.getInventory().getContents());
        }
    }

    private void teleportToLimbo(Player player) {
        if (player.isInsideVehicle()) {
            player.leaveVehicle();
        }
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
                        player.sendMessage(ChatColor.YELLOW + "Пожалуйста, пройдите капчу!");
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
        captchaPassed.put(uuid, false);

        showParticles(player, captchaBlock);

        new BukkitRunnable() {
            @Override
            public void run() {
                captchaCreationInProgress.put(uuid, false);
            }
        }.runTaskLater(this, 10);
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

                World world = block.getWorld();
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
                    player.sendMessage(ChatColor.GREEN + "Капча пройдена! Используйте /login для входа");
                } else {
                    player.sendMessage(ChatColor.GREEN + "Капча пройдена! Используйте /register для регистрации");
                }
            } else {
                player.kickPlayer(ChatColor.RED + "Слишком много неудачных попыток прохождения капчи!");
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
            player.sendMessage(ChatColor.RED + "Вы не можете выбрасывать предметы до авторизации!");
        }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        String cmdName = cmd.getName().toLowerCase();

        if (cmdName.equals("register") || cmdName.equals("reg")) {
            if (!(sender instanceof Player)) {
                sender.sendMessage(ChatColor.RED + "Эта команда доступна только игрокам!");
                return true;
            }
            return handleRegister((Player) sender, args);
        } else if (cmdName.equals("login") || cmdName.equals("l")) {
            if (!(sender instanceof Player)) {
                sender.sendMessage(ChatColor.RED + "Эта команда доступна только игрокам!");
                return true;
            }
            return handleLogin((Player) sender, args);
        } else if (cmdName.equals("changepassword")) {
            if (!(sender instanceof Player)) {
                sender.sendMessage(ChatColor.RED + "Эта команда доступна только игрокам!");
                return true;
            }
            return handleChangePassword((Player) sender, args);
        } else if (cmdName.equals("resetpassword") || cmdName.equals("unregister")) {
            return handleResetPassword(sender, args);
        } else {
            return false;
        }
    }

    private boolean handleRegister(Player player, String[] args) {
        UUID uuid = player.getUniqueId();

        if (captchaEnabled && !captchaPassed.getOrDefault(uuid, false)) {
            player.sendMessage(ChatColor.RED + "Сначала пройдите капчу!");
            return true;
        }

        if (args.length < 2) {
            player.sendMessage(ChatColor.RED + "Использование: /register <пароль> <подтверждение>");
            return true;
        }

        if (!args[0].equals(args[1])) {
            player.sendMessage(ChatColor.RED + "Пароли не совпадают!");
            return true;
        }

        if (args[0].length() < 8) {
            player.sendMessage(ChatColor.RED + "Пароль должен быть не менее 8 символов!");
            return true;
        }

        if (!passwordPattern.matcher(args[0]).matches()) {
            player.sendMessage(ChatColor.RED + "Пароль должен содержать буквы и цифры!");
            return true;
        }

        if (playersDataCache.containsKey(uuid)) {
            player.sendMessage(ChatColor.RED + "Вы уже зарегистрированы!");
            return true;
        }

        registerPlayer(player, args[0]);
        return true;
    }

    private boolean handleLogin(Player player, String[] args) {
        UUID uuid = player.getUniqueId();

        if (captchaEnabled && !captchaPassed.getOrDefault(uuid, false)) {
            player.sendMessage(ChatColor.RED + "Сначала пройдите капчу!");
            return true;
        }

        if (args.length < 1) {
            player.sendMessage(ChatColor.RED + "Использование: /login <пароль>");
            return true;
        }

        PlayerData data = playersDataCache.get(uuid);
        if (data == null) {
            player.sendMessage(ChatColor.RED + "Сначала зарегистрируйтесь!");
            return true;
        }

        if (verifyPassword(args[0], data.passwordHash)) {
            restorePlayer(player);
            player.sendMessage(ChatColor.GREEN + "Вход выполнен успешно!");
            failedLoginAttempts.remove(uuid);
            return true;
        }

        int attempts = failedLoginAttempts.getOrDefault(uuid, 0) + 1;
        failedLoginAttempts.put(uuid, attempts);

        if (attempts >= 3) {
            player.kickPlayer(ChatColor.RED + "Слишком много неудачных попыток входа!");
            failedLoginAttempts.remove(uuid);
        } else {
            player.sendMessage(ChatColor.RED + "Неверный пароль! Попыток: " + attempts + "/3");
        }
        return true;
    }

    private boolean handleResetPassword(CommandSender sender, String[] args) {
        if (sender instanceof Player) {
            Player player = (Player) sender;
            if (!player.hasPermission("pawsomelogin.resetpassword")) {
                player.sendMessage(ChatColor.RED + "У вас нет прав на использование этой команды!");
                return true;
            }
        }

        if (args.length < 1) {
            sender.sendMessage(ChatColor.RED + "Использование: /resetpassword <никнейм>");
            return true;
        }

        String username = args[0];
        boolean result = resetPassword(username);

        if (result) {
            sender.sendMessage(ChatColor.GREEN + "Пароль для игрока " + username + " был успешно сброшен!");
        } else {
            sender.sendMessage(ChatColor.RED + "Не удалось сбросить пароль. Игрок " + username + " не найден или не зарегистрирован.");
        }
        return true;
    }

    private boolean resetPassword(String username) {
        OfflinePlayer offlinePlayer = Bukkit.getOfflinePlayer(username);
        UUID uuid = offlinePlayer.getUniqueId();

        if (playersDataCache.containsKey(uuid)) {
            try {
                databaseManager.deletePlayer(uuid);
                playersDataCache.remove(uuid);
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
            player.sendMessage(ChatColor.RED + "Вы должны быть авторизованы!");
            return true;
        }

        if (args.length < 3) {
            player.sendMessage(ChatColor.RED + "Использование: /changepassword <старый_пароль> <новый_пароль> <подтверждение>");
            return true;
        }

        PlayerData data = playersDataCache.get(uuid);
        if (data == null) {
            player.sendMessage(ChatColor.RED + "Вы не зарегистрированы!");
            return true;
        }

        if (!verifyPassword(args[0], data.passwordHash)) {
            player.sendMessage(ChatColor.RED + "Неверный старый пароль!");
            return true;
        }

        if (!args[1].equals(args[2])) {
            player.sendMessage(ChatColor.RED + "Новые пароли не совпадают!");
            return true;
        }

        if (args[1].length() < 5) {
            player.sendMessage(ChatColor.RED + "Новый пароль слишком короткий!");
            return true;
        }

        if (!passwordPattern.matcher(args[1]).matches()) {
            player.sendMessage(ChatColor.RED + "Новый пароль должен содержать буквы и цифры!");
            return true;
        }

        String newHash = hashPassword(args[1]);
        playersDataCache.put(uuid, new PlayerData(newHash));
        try {
            databaseManager.updatePlayerPassword(uuid, newHash);
        } catch (SQLException e) {
            player.sendMessage(ChatColor.RED + "Ошибка изменения пароля!");
            getLogger().severe("Password update failed for " + uuid + ": " + e.getMessage());
            return true;
        }

        player.sendMessage(ChatColor.GREEN + "Пароль успешно изменен!");
        return true;
    }

    private void registerPlayer(Player player, String password) {
        UUID uuid = player.getUniqueId();
        Bukkit.getScheduler().runTaskAsynchronously(this, () -> {
            String hash = hashPassword(password);
            try {
                databaseManager.insertPlayer(uuid, hash);
                Bukkit.getScheduler().runTask(this, () -> {
                    playersDataCache.put(uuid, new PlayerData(hash));
                    playerState.put(uuid, "REGISTERED");
                    restorePlayer(player);
                    player.sendMessage(ChatColor.GREEN + "Регистрация успешна! Добро пожаловать!");
                });
            } catch (SQLException e) {
                getLogger().severe("Player registration failed for " + uuid + ": " + e.getMessage());
                Bukkit.getScheduler().runTask(this, () ->
                        player.sendMessage(ChatColor.RED + "Ошибка регистрации!"));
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
            player.sendMessage(ChatColor.RED + "Пожалуйста, войдите с помощью /login <пароль>");
        } else {
            player.sendMessage(ChatColor.RED + "Пожалуйста, зарегистрируйтесь с помощью /register <пароль> <подтверждение>");
        }
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        if (player.isInsideVehicle()) {
            player.leaveVehicle();
        }
        UUID uuid = player.getUniqueId();

        if (!player.getWorld().equals(limboWorld)) {
            lastLocations.remove(uuid);
            if (hideInventoryEnabled) {
                inventories.remove(uuid);
            }
        }

        if ("AUTHENTICATED".equals(playerState.get(uuid))) {
            sessionExpiry.put(uuid, System.currentTimeMillis() + 10 * 60 * 1000);
            String ip = player.getAddress().getAddress().getHostAddress();
            sessionIPs.put(uuid, ip);
        }

        captchaBlocks.remove(uuid);
        captchaPassed.remove(uuid);
        playerState.remove(uuid);
        failedLoginAttempts.remove(uuid);
        captchaCreationInProgress.remove(uuid);
    }

    private static class PlayerData {
        final String passwordHash;

        PlayerData(String passwordHash) {
            this.passwordHash = passwordHash;
        }
    }

    private String generateHWID() {
        return "egwgtj24iyt2812fmm;lpqt";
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