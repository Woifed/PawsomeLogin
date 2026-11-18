package InfernoDynamics.pawsomeLogin.limbo;

import InfernoDynamics.pawsomeLogin.common.config.PluginSettings;
import InfernoDynamics.pawsomeLogin.common.message.MessageService;
import InfernoDynamics.pawsomeLogin.common.storage.DatabaseManager;
import InfernoDynamics.pawsomeLogin.common.storage.LimboState;
import org.bukkit.Bukkit;
import org.bukkit.GameRule;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.WorldType;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.io.BukkitObjectInputStream;
import org.bukkit.util.io.BukkitObjectOutputStream;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.sql.SQLException;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class LimboManager {
    private final JavaPlugin plugin;
    private final PluginSettings settings;
    private final DatabaseManager databaseManager;
    private final MessageService messages;

    private World limboWorld;
    private final Map<UUID, Location> lastLocations = new ConcurrentHashMap<>();
    private final Map<UUID, ItemStack[]> inventories = new ConcurrentHashMap<>();

    public LimboManager(JavaPlugin plugin, PluginSettings settings,
                        DatabaseManager databaseManager, MessageService messages) {
        this.plugin = plugin;
        this.settings = settings;
        this.databaseManager = databaseManager;
        this.messages = messages;
    }

    public World getLimboWorld() {
        return limboWorld;
    }

    public Location getLimboSpawn() {
        return new Location(limboWorld, 0.5, 64, 0.5);
    }

    public void setupWorld() {
        World existing = Bukkit.getWorld("limbo");
        if (existing != null && !Bukkit.unloadWorld(existing, false)) {
            plugin.getLogger().warning("Could not unload limbo world, skipping recreation");
            limboWorld = existing;
            return;
        }
        deleteRecursively(new File(Bukkit.getWorldContainer(), "limbo"));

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

    public void savePlayerState(Player player) {
        UUID uuid = player.getUniqueId();
        boolean inLimbo = player.getWorld().equals(limboWorld);

        if (!inLimbo) {
            lastLocations.put(uuid, player.getLocation());
        }

        if (settings.isHideInventoryEnabled() && !inventories.containsKey(uuid)) {
            ItemStack[] contents = player.getInventory().getContents();
            if (!inLimbo || hasItems(contents)) {
                inventories.put(uuid, contents);
            }
        }
    }

    public void persistState(Player player) {
        UUID uuid = player.getUniqueId();
        Location location = lastLocations.get(uuid);
        ItemStack[] items = settings.isHideInventoryEnabled() ? inventories.get(uuid) : null;
        byte[] inventoryBytes = items != null ? serializeInventory(items) : null;

        if (location == null && inventoryBytes == null) {
            return;
        }

        try {
            String world = location != null && location.getWorld() != null
                    ? location.getWorld().getName() : null;
            LimboState state = LimboState.ofLocation(world,
                    location != null ? location.getX() : 0,
                    location != null ? location.getY() : 0,
                    location != null ? location.getZ() : 0,
                    location != null ? location.getYaw() : 0,
                    location != null ? location.getPitch() : 0,
                    inventoryBytes);
            databaseManager.saveLimboState(uuid, state);
        } catch (SQLException e) {
            plugin.getLogger().warning("Не удалось сохранить состояние лимбо для " + player.getName() + ": " + e.getMessage());
        }
    }

    public void loadState(UUID uuid) {
        boolean needLocation = !lastLocations.containsKey(uuid);
        boolean needInventory = settings.isHideInventoryEnabled() && !inventories.containsKey(uuid);
        if (!needLocation && !needInventory) {
            return;
        }

        LimboState state;
        try {
            state = databaseManager.loadLimboState(uuid);
        } catch (SQLException e) {
            plugin.getLogger().warning("Не удалось загрузить состояние лимбо для " + uuid + ": " + e.getMessage());
            return;
        }
        if (state == null) {
            return;
        }

        Location location = toLocation(state);
        if (location != null && needLocation) {
            lastLocations.put(uuid, location);
        }

        if (needInventory && state.inventory() != null) {
            ItemStack[] items = deserializeInventory(state.inventory());
            if (items != null) {
                inventories.put(uuid, items);
            }
        }
    }

    private Location toLocation(LimboState state) {
        if (state == null || state.world() == null) {
            return null;
        }
        World target = Bukkit.getWorld(state.world());
        if (target == null) {
            return null;
        }
        return new Location(target, state.x(), state.y(), state.z(), state.yaw(), state.pitch());
    }

    public void deleteState(UUID uuid) {
        try {
            databaseManager.deleteLimboState(uuid);
        } catch (SQLException e) {
            plugin.getLogger().warning("Не удалось удалить состояние лимбо для " + uuid + ": " + e.getMessage());
        }
    }

    public ItemStack[] getInventory(UUID uuid) {
        return inventories.get(uuid);
    }

    public void clearPlayer(UUID uuid) {
        lastLocations.remove(uuid);
        inventories.remove(uuid);
    }

    public void clearTransient(Player player) {
        if (player.getWorld().equals(limboWorld)) {
            return;
        }
        UUID uuid = player.getUniqueId();
        lastLocations.remove(uuid);
        if (settings.isHideInventoryEnabled()) {
            inventories.remove(uuid);
        }
    }

    public void teleportToLimbo(Player player) {
        if (player.isInsideVehicle()) {
            player.leaveVehicle();
        }
        savePlayerState(player);
        persistState(player);

        Location loc = getLimboSpawn();
        loc.setYaw(180);
        loc.setPitch(0);
        player.teleport(loc);

        if (settings.isHideInventoryEnabled()) {
            player.getInventory().clear();
        }

        for (Player onlinePlayer : Bukkit.getOnlinePlayers()) {
            if (onlinePlayer == player) continue;
            onlinePlayer.hidePlayer(plugin, player);
            player.hidePlayer(plugin, onlinePlayer);
        }

        if (settings.isCaptchaEnabled()) {
            new BukkitRunnable() {
                @Override
                public void run() {
                    if (player.isOnline()) {
                        player.sendMessage(messages.msg("captcha.please-pass"));
                    }
                }
            }.runTaskLater(plugin, 40);
        }
    }

    public void teleportToSavedLocation(Player player) {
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
            plugin.getLogger().warning("Не удалось найти мир для телепортации!");
        }
    }

    public void restoreInventory(Player player) {
        if (!settings.isHideInventoryEnabled()) {
            return;
        }
        UUID uuid = player.getUniqueId();
        ItemStack[] inv = inventories.get(uuid);
        if (inv == null) {
            loadState(uuid);
            inv = inventories.get(uuid);
        }
        if (inv != null) {
            player.getInventory().setContents(inv);
        }
    }

    public void handleShutdown(Player player) {
        UUID uuid = player.getUniqueId();
        persistState(player);
        if (settings.isHideInventoryEnabled()) {
            ItemStack[] items = inventories.get(uuid);
            if (items != null) {
                player.getInventory().setContents(items);
            }
        }
    }

    public void clearAll() {
        lastLocations.clear();
        inventories.clear();
    }

    private byte[] serializeInventory(ItemStack[] items) {
        try (ByteArrayOutputStream bytes = new ByteArrayOutputStream();
             BukkitObjectOutputStream out = new BukkitObjectOutputStream(bytes)) {
            out.writeObject(items);
            return bytes.toByteArray();
        } catch (IOException e) {
            plugin.getLogger().warning("Не удалось сериализовать инвентарь: " + e.getMessage());
            return null;
        }
    }

    private ItemStack[] deserializeInventory(byte[] data) {
        try (BukkitObjectInputStream in = new BukkitObjectInputStream(new ByteArrayInputStream(data))) {
            return (ItemStack[]) in.readObject();
        } catch (IOException | ClassNotFoundException e) {
            plugin.getLogger().warning("Не удалось десериализовать инвентарь: " + e.getMessage());
            return null;
        }
    }

    private boolean hasItems(ItemStack[] contents) {
        for (ItemStack item : contents) {
            if (item != null) {
                return true;
            }
        }
        return false;
    }

    private void deleteRecursively(File file) {
        File[] children = file.listFiles();
        if (children != null) {
            for (File child : children) {
                deleteRecursively(child);
            }
        }
        file.delete();
    }
}
