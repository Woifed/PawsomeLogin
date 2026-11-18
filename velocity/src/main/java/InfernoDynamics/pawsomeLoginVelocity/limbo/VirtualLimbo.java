package InfernoDynamics.pawsomeLoginVelocity.limbo;

import InfernoDynamics.pawsomeLoginVelocity.PawsomeLogin;
import InfernoDynamics.pawsomeLoginVelocity.command.CommandManager;
import InfernoDynamics.pawsomeLogin.common.config.PluginSettings;
import com.velocitypowered.api.plugin.PluginContainer;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import net.elytrium.limboapi.api.Limbo;
import net.elytrium.limboapi.api.LimboFactory;
import net.elytrium.limboapi.api.chunk.Dimension;
import net.elytrium.limboapi.api.chunk.VirtualBlock;
import net.elytrium.limboapi.api.chunk.VirtualWorld;
import net.elytrium.limboapi.api.material.Block;
import net.elytrium.limboapi.api.player.GameMode;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Виртуальный лимбо-мир на прокси (LimboAPI): площадка с 8 золотыми блоками,
 * один из них красный — на него и нужно встать.
 */
public class VirtualLimbo implements LimboBridge {

    private static final int[][] CAPTCHA_OFFSETS = {
            {-3, 0}, {0, -3}, {3, 0}, {0, 3},
            {-2, -2}, {-2, 2}, {2, -2}, {2, 2}
    };

    private final PawsomeLogin plugin;
    private final PluginSettings settings;
    private final LimboFactory limboApi;
    private final boolean blocksCaptcha;
    private final List<Limbo> captchaLimbos = new ArrayList<>();
    private final List<int[]> captchaTargets = new ArrayList<>();
    private final java.util.Map<java.util.UUID, net.elytrium.limboapi.api.player.LimboPlayer> players =
            new java.util.concurrent.ConcurrentHashMap<>();

    private VirtualLimbo(PawsomeLogin plugin, PluginSettings settings, LimboFactory limboApi,
                         CommandManager commands) {
        this.plugin = plugin;
        this.settings = settings;
        this.limboApi = limboApi;
        this.blocksCaptcha = settings.isBlocksCaptcha();
        build(commands);
    }

    /**
     * @return готовый мост или null, если LimboAPI не установлен
     */
    public static VirtualLimbo create(PawsomeLogin plugin, PluginSettings settings,
                                      CommandManager commands) {
        Optional<PluginContainer> container = plugin.getServer().getPluginManager().getPlugin("limboapi");
        Object instance = container.flatMap(PluginContainer::getInstance).orElse(null);
        // Экземпляр плагина LimboAPI реализует api-интерфейс LimboFactory —
        // так компилируемся только против публичного api.
        if (!(instance instanceof LimboFactory factory)) {
            return null;
        }
        return new VirtualLimbo(plugin, settings, factory, commands);
    }

    private void build(CommandManager commands) {
        double spawnX = settings.getVirtualX();
        double spawnY = settings.getVirtualY();
        double spawnZ = settings.getVirtualZ();
        int centerX = (int) Math.floor(spawnX);
        int centerZ = (int) Math.floor(spawnZ);
        int floorY = (int) spawnY - 1;

        LimboFactory factory = limboApi;
        VirtualBlock stone = factory.createSimpleBlock(Block.STONE);
        VirtualBlock barrier = factory.createSimpleBlock(Block.BARRIER);
        VirtualBlock gold = factory.createSimpleBlock(Block.GOLD_BLOCK);
        VirtualBlock glass = factory.createSimpleBlock("minecraft:red_stained_glass");

        int radius = 5;
        int variants = blocksCaptcha ? CAPTCHA_OFFSETS.length : 1;
        for (int variant = 0; variant < variants; variant++) {
            VirtualWorld world = factory.createVirtualWorld(Dimension.OVERWORLD,
                    spawnX, spawnY, spawnZ, 180.0f, 0.0f);

            if (blocksCaptcha) {
                for (int x = centerX - radius; x <= centerX + radius; x++) {
                    for (int z = centerZ - radius; z <= centerZ + radius; z++) {
                        world.setBlock(x, floorY, z, stone);
                    }
                }
                for (int x = centerX - radius; x <= centerX + radius; x++) {
                    for (int y = floorY + 1; y <= floorY + 2; y++) {
                        world.setBlock(x, y, centerZ - radius, barrier);
                        world.setBlock(x, y, centerZ + radius, barrier);
                    }
                }
                for (int z = centerZ - radius; z <= centerZ + radius; z++) {
                    for (int y = floorY + 1; y <= floorY + 2; y++) {
                        world.setBlock(centerX - radius, y, z, barrier);
                        world.setBlock(centerX + radius, y, z, barrier);
                    }
                }

                for (int index = 0; index < CAPTCHA_OFFSETS.length; index++) {
                    int blockX = centerX + CAPTCHA_OFFSETS[index][0];
                    int blockZ = centerZ + CAPTCHA_OFFSETS[index][1];
                    world.setBlock(blockX, floorY, blockZ, gold);
                    if (index == variant) {
                        // Подсветка: красное стекло поверх золотого блока (как было на Paper).
                        world.setBlock(blockX, floorY + 1, blockZ, glass);
                    }
                }
            }
            world.fillSkyLight(15);
            world.fillBlockLight(15);

            Limbo limbo = factory.createLimbo(world)
                    .setName("pawsomelogin-captcha-" + variant)
                    .setGameMode(GameMode.ADVENTURE)
                    .setViewDistance(4)
                    .setSimulationDistance(4)
                    .setWorldTime(6000)
                    .setReadTimeout(15000);

            for (CommandManager.CommandEntry entry : commands.getCommandEntries()) {
                try {
                    limbo.registerCommand(plugin.getServer().getCommandManager()
                            .metaBuilder(entry.name())
                            .aliases(entry.aliases().toArray(new String[0]))
                            .plugin(plugin)
                            .build(), entry.command());
                } catch (Throwable t) {
                    plugin.getLogger().warn("Не удалось зарегистрировать /{} в виртуальном лимбо: {}",
                            entry.name(), t.getMessage());
                }
            }
            captchaLimbos.add(limbo);
            captchaTargets.add(new int[]{
                    centerX + CAPTCHA_OFFSETS[variant][0],
                    centerZ + CAPTCHA_OFFSETS[variant][1]
            });
        }
        plugin.getLogger().info("Виртуальное лимбо LimboAPI готово: {} вариантов капчи", captchaLimbos.size());
    }

    @Override
    public boolean spawnCaptcha(Player player) {
        if (captchaLimbos.isEmpty()) {
            return false;
        }
        int variant = blocksCaptcha
                ? ThreadLocalRandom.current().nextInt(captchaLimbos.size())
                : 0;
        Limbo limbo = captchaLimbos.get(variant);
        int[] target = captchaTargets.get(variant);

        try {
            limbo.spawnPlayer(player, new CaptchaSessionHandler(plugin, player, limboApi, this,
                    target[0], target[1], settings.getVirtualY() + 1, blocksCaptcha,
                    settings.getVirtualX(), settings.getVirtualY(), settings.getVirtualZ()));
            return true;
        } catch (Throwable t) {
            plugin.getLogger().error("Не удалось отправить {} в виртуальное лимбо: {}",
                    player.getUsername(), t.toString());
            return false;
        }
    }

    void attach(java.util.UUID uuid, net.elytrium.limboapi.api.player.LimboPlayer limboPlayer) {
        players.put(uuid, limboPlayer);
    }

    void detach(java.util.UUID uuid) {
        players.remove(uuid);
    }

    @Override
    public void release(Player player, RegisteredServer nextServer) {
        try {
            if (nextServer != null) {
                setNextServer(player, nextServer);
            }
            net.elytrium.limboapi.api.player.LimboPlayer limboPlayer =
                    players.remove(player.getUniqueId());
            if (limboPlayer != null) {
                // Правильный выход из обычного лимбо: LimboAPI сам отцепит сессию
                // и подключит игрока к nextServer / серверу по умолчанию.
                limboPlayer.disconnect();
            } else {
                limboApi.passLoginLimbo(player);
            }
        } catch (Throwable t) {
            plugin.getLogger().error("Не удалось выпустить {} из виртуального лимбо: {}",
                    player.getUsername(), t.toString());
        }
    }

    /**
     * impl-метод LimboAPI (в публичном api его нет) — задаёт сервер,
     * куда LimboAPI переведёт игрока при завершении лимбо-сессии.
     */
    private void setNextServer(Player player, RegisteredServer nextServer) {
        try {
            limboApi.getClass()
                    .getMethod("setNextServer", Player.class, RegisteredServer.class)
                    .invoke(limboApi, player, nextServer);
        } catch (ReflectiveOperationException e) {
            plugin.getLogger().warn("Не удалось задать сервер после лимбо для {}: {}",
                    player.getUsername(), e.getMessage());
        }
    }
}
