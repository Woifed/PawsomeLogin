package InfernoDynamics.pawsomeLoginVelocity.util;

import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.proxy.ConsoleCommandSource;
import com.velocitypowered.api.proxy.Player;
import org.slf4j.Logger;

import java.lang.reflect.Method;

/**
 * Права и премиум-роль. LuckPerms API подключается через {@link LuckPermsHook}
 * только при его наличии, поэтому плагин работает и без LuckPerms.
 */
public final class Permissions {

    private static final String HOOK_CLASS = "InfernoDynamics.pawsomeLoginVelocity.util.LuckPermsHook";

    private static final Method HAS;
    private static final Method UPDATE_ROLE;

    static {
        Method has = null;
        Method updateRole = null;
        if (luckPermsPresent()) {
            try {
                Class<?> hook = Class.forName(HOOK_CLASS);
                has = hook.getMethod("has", Player.class, String.class);
                updateRole = hook.getMethod("updateRole", Player.class, boolean.class, Logger.class);
            } catch (Throwable ignored) {
                has = null;
                updateRole = null;
            }
        }
        HAS = has;
        UPDATE_ROLE = updateRole;
    }

    private Permissions() {
    }

    public static boolean luckPermsAvailable() {
        return HAS != null;
    }

    private static boolean luckPermsPresent() {
        try {
            Class.forName("net.luckperms.api.LuckPerms", false, Permissions.class.getClassLoader());
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean has(CommandSource source, String node) {
        if (source instanceof ConsoleCommandSource) {
            return true;
        }
        if (!(source instanceof Player player)) {
            return false;
        }
        if (HAS != null) {
            try {
                return (Boolean) HAS.invoke(null, player, node);
            } catch (Throwable ignored) {
                // падаем обратно на права прокси
            }
        }
        return player.hasPermission(node);
    }

    public static void updatePremiumRole(Player player, boolean premium, Logger logger) {
        if (UPDATE_ROLE == null) {
            return;
        }
        try {
            UPDATE_ROLE.invoke(null, player, premium, logger);
        } catch (Throwable t) {
            logger.warn("Не удалось обновить право pawsomelogin.premium для {}: {}",
                    player.getUsername(), t.getMessage());
        }
    }
}
