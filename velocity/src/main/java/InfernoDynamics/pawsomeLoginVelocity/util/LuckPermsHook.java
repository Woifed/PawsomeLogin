package InfernoDynamics.pawsomeLoginVelocity.util;

import com.velocitypowered.api.proxy.Player;
import net.luckperms.api.LuckPerms;
import net.luckperms.api.LuckPermsProvider;
import net.luckperms.api.model.user.User;
import net.luckperms.api.node.Node;
import org.slf4j.Logger;

/**
 * Весь код, зависящий от LuckPerms, собран здесь. Класс загружается только если
 * LuckPerms установлен на прокси (через {@link Permissions}), иначе JVM не будет
 * искать его классы впустую.
 */
public final class LuckPermsHook {

    private static final String PREMIUM_NODE = "pawsomelogin.premium";

    private LuckPermsHook() {
    }

    public static boolean has(Player player, String node) {
        LuckPerms api = LuckPermsProvider.get();
        User user = api.getUserManager().getUser(player.getUniqueId());
        if (user == null) {
            return player.hasPermission(node);
        }
        return user.getCachedData().getPermissionData().checkPermission(node).asBoolean();
    }

    public static void updateRole(Player player, boolean premium, Logger logger) {
        LuckPerms api = LuckPermsProvider.get();
        api.getUserManager().loadUser(player.getUniqueId()).thenAccept(user -> {
            Node node = Node.builder(PREMIUM_NODE).build();
            if (premium) {
                user.data().add(node);
            } else {
                user.data().remove(node);
            }
            api.getUserManager().saveUser(user);
        }).exceptionally(e -> {
            logger.warn("Не удалось обновить право {} для {}: {}",
                    PREMIUM_NODE, player.getUsername(), e.getMessage());
            return null;
        });
    }
}
