package InfernoDynamics.pawsomeLogin.captcha;

import InfernoDynamics.pawsomeLogin.common.auth.CaptchaGate;
import InfernoDynamics.pawsomeLogin.common.auth.PlayerStateStore;
import InfernoDynamics.pawsomeLogin.common.auth.ReminderService;
import InfernoDynamics.pawsomeLogin.common.config.PluginSettings;
import InfernoDynamics.pawsomeLogin.limbo.LimboManager;
import InfernoDynamics.pawsomeLogin.common.message.MessageService;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.block.Block;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

public class CaptchaManager implements Listener, CaptchaGate {
    private final JavaPlugin plugin;
    private final PluginSettings settings;
    private final MessageService messages;
    private final PlayerStateStore states;
    private final LimboManager limbo;
    private final ReminderService reminders;

    private final Map<UUID, Block> captchaBlocks = new ConcurrentHashMap<>();
    private final Set<Block> limboCaptchaBlocks = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Boolean> captchaPassed = new ConcurrentHashMap<>();
    private final Map<UUID, Boolean> captchaCreationInProgress = new ConcurrentHashMap<>();
    private final Map<UUID, BlockDisplay> captchaDisplays = new HashMap<>();

    public CaptchaManager(JavaPlugin plugin, PluginSettings settings, MessageService messages,
                          PlayerStateStore states, LimboManager limbo, ReminderService reminders) {
        this.plugin = plugin;
        this.settings = settings;
        this.messages = messages;
        this.states = states;
        this.limbo = limbo;
        this.reminders = reminders;
    }

    public boolean isPassed(UUID uuid) {
        return captchaPassed.getOrDefault(uuid, false);
    }

    public void setPassed(UUID uuid, boolean passed) {
        captchaPassed.put(uuid, passed);
    }

    public Block getBlock(UUID uuid) {
        return captchaBlocks.get(uuid);
    }

    public void reset(UUID uuid) {
        captchaBlocks.remove(uuid);
        captchaPassed.remove(uuid);
        captchaCreationInProgress.remove(uuid);
    }

    public void scheduleCreation(Player player) {
        new BukkitRunnable() {
            @Override
            public void run() {
                if (player.isOnline()) {
                    create(player);
                }
            }
        }.runTaskLater(plugin, 5);
    }

    public void cleanupOnQuit(UUID uuid) {
        captchaBlocks.remove(uuid);
        captchaPassed.remove(uuid);
        clearBlocksIfUnused(uuid);
        captchaCreationInProgress.remove(uuid);
        removeDisplay(uuid);
    }

    public void cleanupOnRestore(UUID uuid) {
        captchaBlocks.remove(uuid);
        captchaPassed.remove(uuid);
        captchaCreationInProgress.remove(uuid);
        clearBlocksIfUnused(uuid);
        removeDisplay(uuid);
    }

    public void shutdown() {
        clearAllBlocks();
        for (BlockDisplay display : captchaDisplays.values()) {
            if (display != null && display.isValid()) {
                display.remove();
            }
        }
        captchaCreationInProgress.clear();
    }

    @EventHandler
    public void onPlayerInteract(PlayerInteractEvent event) {
        if (!settings.isCaptchaEnabled()) {
            return;
        }

        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();

        if (!player.getWorld().equals(limbo.getLimboWorld()) ||
                captchaPassed.getOrDefault(uuid, true)) {
            return;
        }

        if (event.getAction() == Action.RIGHT_CLICK_BLOCK) {
            Block clicked = event.getClickedBlock();
            Block captchaBlock = captchaBlocks.get(uuid);

            if (clicked != null && clicked.equals(captchaBlock)) {
                captchaPassed.put(uuid, true);

                if (states.isRegistered(uuid)) {
                    player.sendMessage(messages.msg("success.captcha-passed-login"));
                } else {
                    player.sendMessage(messages.msg("success.captcha-passed-register"));
                }

                removeDisplay(uuid);
                clearBlocksIfUnused(uuid);
                reminders.start(uuid);
            } else {
                reminders.stop(uuid);
                removeDisplay(uuid);
                player.kick(messages.msg("kick.captcha-failed"));
                captchaBlocks.remove(uuid);
                captchaPassed.remove(uuid);
            }
        }
    }

    private void create(Player player) {
        if (!settings.isCaptchaEnabled()) {
            captchaPassed.put(player.getUniqueId(), true);
            return;
        }

        UUID uuid = player.getUniqueId();

        if (captchaCreationInProgress.getOrDefault(uuid, false)) {
            return;
        }

        captchaCreationInProgress.put(uuid, true);

        Location loc = player.getLocation();
        if (!player.getWorld().equals(limbo.getLimboWorld())) {
            captchaCreationInProgress.put(uuid, false);
            return;
        }

        Block oldCaptchaBlock = captchaBlocks.get(uuid);
        if (oldCaptchaBlock != null && oldCaptchaBlock.getType() == Material.GOLD_BLOCK) {
            oldCaptchaBlock.setType(Material.AIR);
        }

        BlockDisplay oldDisplay = captchaDisplays.remove(uuid);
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

        spawnDisplay(player, captchaBlock);
        showParticles(player, captchaBlock);

        new BukkitRunnable() {
            @Override
            public void run() {
                captchaCreationInProgress.put(uuid, false);
            }
        }.runTaskLater(plugin, 10);
    }

    private void clearAllBlocks() {
        for (Block block : limboCaptchaBlocks) {
            if (block.getType() == Material.GOLD_BLOCK) {
                block.setType(Material.AIR);
            }
        }
        limboCaptchaBlocks.clear();
    }

    private void clearBlocksIfUnused(UUID exclude) {
        if (limboCaptchaBlocks.isEmpty()) {
            return;
        }
        for (Player online : Bukkit.getOnlinePlayers()) {
            UUID other = online.getUniqueId();
            if (other.equals(exclude)) {
                continue;
            }
            if (!states.isAuthenticated(other)
                    && online.getWorld().equals(limbo.getLimboWorld())
                    && !captchaPassed.getOrDefault(other, true)) {
                return;
            }
        }
        clearAllBlocks();
    }

    private void removeDisplay(UUID uuid) {
        BlockDisplay display = captchaDisplays.remove(uuid);
        if (display != null && display.isValid()) {
            display.remove();
        }
    }

    private void spawnDisplay(Player player, Block block) {
        UUID uuid = player.getUniqueId();
        Location displayLoc = block.getLocation();

        BlockDisplay blockDisplay = block.getWorld().spawn(displayLoc, BlockDisplay.class, display -> {
            display.setBlock(Bukkit.createBlockData(Material.RED_STAINED_GLASS));
            display.setGlowing(true);
            display.setGlowColorOverride(Color.fromRGB(255, 105, 180));
            display.setPersistent(false);
            display.setVisibleByDefault(false);
        });

        player.showEntity(plugin, blockDisplay);
        captchaDisplays.put(uuid, blockDisplay);
    }

    private void showParticles(Player player, Block block) {
        if (!settings.isCaptchaEnabled()) {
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
        }.runTaskTimer(plugin, 0, 10);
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
}
