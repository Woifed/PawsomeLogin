package InfernoDynamics.pawsomeLoginVelocity.limbo;

import InfernoDynamics.pawsomeLoginVelocity.PawsomeLogin;
import InfernoDynamics.pawsomeLoginVelocity.listeners.RestrictionListener;
import com.velocitypowered.api.network.ProtocolVersion;
import com.velocitypowered.api.proxy.Player;
import net.elytrium.limboapi.api.Limbo;
import net.elytrium.limboapi.api.LimboFactory;
import net.elytrium.limboapi.api.LimboSessionHandler;
import net.elytrium.limboapi.api.material.Item;
import net.elytrium.limboapi.api.player.LimboPlayer;
import net.elytrium.limboapi.api.protocol.item.ItemComponentMap;

import java.awt.image.BufferedImage;
import java.util.concurrent.TimeUnit;

/**
 * Сессия игрока в виртуальном лимбо.
 * <p>
 * captcha-type: map    — в руке карта с кодом, код вводится в чат;
 * captcha-type: blocks — нужно встать на золотой блок с красным стеклом.
 */
public class CaptchaSessionHandler implements LimboSessionHandler {

    /** ID карты в руке игрока. */
    private static final int MAP_ID = 0;

    private final PawsomeLogin plugin;
    private final Player player;
    private final LimboFactory factory;
    private final VirtualLimbo owner;
    private final int targetBlockX;
    private final int targetBlockZ;
    private final double targetTopY;
    private final boolean blocksMode;
    private final double spawnX;
    private final double spawnY;
    private final double spawnZ;

    private LimboPlayer limboPlayer;
    private boolean passed;
    private BufferedImage mapImage;
    private com.velocitypowered.api.scheduler.ScheduledTask mapReminder;

    public CaptchaSessionHandler(PawsomeLogin plugin, Player player, LimboFactory factory,
                                 VirtualLimbo owner,
                                 int targetBlockX, int targetBlockZ, double targetTopY,
                                 boolean blocksMode,
                                 double spawnX, double spawnY, double spawnZ) {
        this.plugin = plugin;
        this.player = player;
        this.factory = factory;
        this.owner = owner;
        this.targetBlockX = targetBlockX;
        this.targetBlockZ = targetBlockZ;
        this.targetTopY = targetTopY;
        this.blocksMode = blocksMode;
        this.spawnX = spawnX;
        this.spawnY = spawnY;
        this.spawnZ = spawnZ;
    }

    @Override
    public void onSpawn(Limbo server, LimboPlayer limboPlayer) {
        this.limboPlayer = limboPlayer;
        if (owner != null) {
            owner.attach(player.getUniqueId(), limboPlayer);
        }

        if (!blocksMode) {
            limboPlayer.disableFalling();
            mapImage = plugin.getCaptchaManager().newMapCaptcha(player);
            sendMap(limboPlayer);
            mapReminder = plugin.getServer().getScheduler()
                    .buildTask(plugin, () -> {
                        if (passed || !player.isActive()) {
                            return;
                        }
                        sendMap(limboPlayer);
                    })
                    .delay(20, TimeUnit.SECONDS)
                    .repeat(20, TimeUnit.SECONDS)
                    .schedule();
            return;
        }

        plugin.getServer().getScheduler()
                .buildTask(plugin, () -> {
                    if (player.isActive()) {
                        player.sendMessage(plugin.getMessageService().msg("captcha.enter-block"));
                    }
                })
                .delay(1, TimeUnit.SECONDS)
                .schedule();
    }

    /**
     * Выдаёт карту с кодом: api-метод Limbo сам ставит filled map в слот
     * (с компонентом minecraft:map_id на 1.20.5+) и шлёт пакеты данных карты.
     */
    private void sendMap(LimboPlayer limboPlayer) {
        if (mapImage == null) {
            return;
        }
        try {
            limboPlayer.sendImage(MAP_ID, mapImage, true, true);
        } catch (Throwable t) {
            plugin.getLogger().error("Не удалось показать капчу-карту {}: {}",
                    player.getUsername(), t.toString());
            cancelMapReminder();
            plugin.getCaptchaManager().showCodeInChat(player);
        }
    }

    @Override
    public void onMove(double x, double y, double z) {
        handleMove(x, y, z);
    }

    @Override
    public void onMove(double x, double y, double z, float yaw, float pitch) {
        handleMove(x, y, z);
    }

    private void handleMove(double x, double y, double z) {
        if (passed) {
            return;
        }
        if (Math.abs(x - spawnX) > 4.6 || Math.abs(z - spawnZ) > 4.6) {
            teleportBack();
            return;
        }
        if (!blocksMode) {
            return;
        }
        if (Math.floor(x) != targetBlockX || Math.floor(z) != targetBlockZ) {
            return;
        }
        if (y > targetTopY - 0.3 && y < targetTopY + 0.9) {
            passed = true;
            plugin.getCaptchaManager().pass(player);
        }
    }

    @Override
    public void onChat(String message) {
        if (message != null && message.startsWith("/")) {
            handleCommand(message.substring(1));
            return;
        }

        if (blocksMode) {
            plugin.getCaptchaManager().blockedChat(player);
            return;
        }
        if (!plugin.getCaptchaManager().hasPending(player.getUniqueId())) {
            // Капча уже пройдена — подсказываем, что делать дальше.
            sendAuthHint();
            return;
        }
        boolean ok = plugin.getCaptchaManager().handleChatInput(player, message);
        if (ok) {
            passed = true;
            cancelMapReminder();
            clearMap();
            return;
        }
        if (mapImage != null && plugin.getCaptchaManager().hasPending(player.getUniqueId())) {
            sendMap(limboPlayer);
        }
    }

    /**
     * В виртуальном лимбо Velocity не получает команды сам: LimboAPI отдаёт их
     * в onChat строкой с ведущим слешем. Выполняем вручную через CommandManager.
     */
    private void handleCommand(String rawCommand) {
        String command = rawCommand.trim();
        if (command.isEmpty()) {
            return;
        }
        String name = command.split("\\s+")[0].toLowerCase(java.util.Locale.ROOT);

        boolean authenticated = plugin.getStateStore().isAuthenticated(player.getUniqueId());
        if (!authenticated && !RestrictionListener.isAllowedBeforeAuth(name)) {
            sendAuthHint();
            return;
        }

        plugin.getServer().getCommandManager()
                .executeImmediatelyAsync(player, command)
                .exceptionally(throwable -> {
                    plugin.getLogger().warn("Не удалось выполнить команду /{} игрока {}: {}",
                            name, player.getUsername(), throwable.getMessage());
                    return false;
                });
    }

    private void sendAuthHint() {
        boolean registered = plugin.getStateStore().isRegistered(player.getUniqueId());
        player.sendMessage(plugin.getMessageService().msg(
                registered ? "info.use-login-cmd" : "info.use-register-cmd"));
    }

    @Override
    public void onDisconnect() {
        cancelMapReminder();
        if (owner != null) {
            owner.detach(player.getUniqueId());
        }
        plugin.getCaptchaManager().cleanupOnQuit(player.getUniqueId());
    }

    private void cancelMapReminder() {
        if (mapReminder != null) {
            mapReminder.cancel();
            mapReminder = null;
        }
    }

    /**
     * Убирает карту с капчей из руки после прохождения.
     */
    private void clearMap() {
        if (limboPlayer == null) {
            return;
        }
        try {
            limboPlayer.writePacket(factory.getPacketFactory().createSetSlotPacket(
                    0, 36, factory.getItem(Item.AIR), 0, 0,
                    (net.kyori.adventure.nbt.CompoundBinaryTag) null));
            limboPlayer.flushPackets();
        } catch (Throwable t) {
            plugin.getLogger().warn("Не удалось убрать карту капчи у {}: {}",
                    player.getUsername(), t.toString());
        }
    }

    private void teleportBack() {
        if (limboPlayer != null) {
            limboPlayer.teleport(spawnX, spawnY, spawnZ, 180.0f, 0.0f);
        }
    }
}
