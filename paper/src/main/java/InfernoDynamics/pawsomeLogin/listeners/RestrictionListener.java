package InfernoDynamics.pawsomeLogin.listeners;

import InfernoDynamics.pawsomeLogin.common.auth.PlayerStateStore;
import InfernoDynamics.pawsomeLogin.captcha.CaptchaManager;
import InfernoDynamics.pawsomeLogin.limbo.LimboManager;
import InfernoDynamics.pawsomeLogin.common.message.MessageService;
import io.papermc.paper.event.player.AsyncChatEvent;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;

import java.util.Set;
import java.util.UUID;

public class RestrictionListener implements Listener {
    private static final Set<String> ALLOWED_COMMANDS = Set.of(
            "register", "reg", "login", "l", "resetpassword", "changepassword");

    private final MessageService messages;
    private final PlayerStateStore states;
    private final LimboManager limbo;
    private final CaptchaManager captcha;

    public RestrictionListener(MessageService messages,
                               PlayerStateStore states, LimboManager limbo, CaptchaManager captcha) {
        this.messages = messages;
        this.states = states;
        this.limbo = limbo;
        this.captcha = captcha;
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onPlayerInteractRestrict(PlayerInteractEvent event) {
        Action action = event.getAction();
        if (action != Action.RIGHT_CLICK_AIR && action != Action.RIGHT_CLICK_BLOCK) {
            return;
        }

        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();

        if (states.isAuthenticated(uuid)) {
            return;
        }

        if (action == Action.RIGHT_CLICK_BLOCK) {
            Block clicked = event.getClickedBlock();
            if (clicked != null && clicked.equals(captcha.getBlock(uuid))) {
                return;
            }
        }

        event.setCancelled(true);
        notifyActionBlocked(player, uuid);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onPlayerInteractEntityRestrict(PlayerInteractEntityEvent event) {
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();

        if (states.isAuthenticated(uuid)) {
            return;
        }

        event.setCancelled(true);
        notifyActionBlocked(player, uuid);
    }

    @EventHandler
    public void onPlayerDropItem(PlayerDropItemEvent event) {
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();

        if (player.getWorld().equals(limbo.getLimboWorld()) || !states.isAuthenticated(uuid)) {
            event.setCancelled(true);
            player.sendMessage(messages.msg("error.cannot-drop-items"));
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onPlayerChat(AsyncChatEvent event) {
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();

        if (player.getWorld().equals(limbo.getLimboWorld()) || !states.isAuthenticated(uuid)) {
            event.setCancelled(true);
            return;
        }

        event.viewers().removeIf(viewer ->
                viewer instanceof Player target
                        && (target.getWorld().equals(limbo.getLimboWorld())
                        || !states.isAuthenticated(target.getUniqueId())));
    }

    @EventHandler
    public void onPlayerCommand(PlayerCommandPreprocessEvent event) {
        Player player = event.getPlayer();
        if (states.isAuthenticated(player.getUniqueId())) return;
        if (!player.getWorld().equals(limbo.getLimboWorld())) return;

        String cmd = event.getMessage().split(" ")[0].substring(1).toLowerCase();
        if (ALLOWED_COMMANDS.contains(cmd)) {
            return;
        }

        event.setCancelled(true);
        if (states.isRegistered(player.getUniqueId())) {
            player.sendMessage(messages.msg("info.use-login-cmd"));
        } else {
            player.sendMessage(messages.msg("info.use-register-cmd"));
        }
    }

    private void notifyActionBlocked(Player player, UUID uuid) {
        if (states.shouldNotifyActionBlocked(uuid)) {
            player.sendMessage(messages.msg("error.cannot-use-items"));
        }
    }
}
