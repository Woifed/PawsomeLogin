package InfernoDynamics.pawsomeLogin.auth;

import InfernoDynamics.pawsomeLogin.message.MessageService;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class ReminderService {
    private final JavaPlugin plugin;
    private final MessageService messages;
    private final PlayerStateStore states;
    private final Map<UUID, BukkitTask> activeReminders = new ConcurrentHashMap<>();

    public ReminderService(JavaPlugin plugin, MessageService messages, PlayerStateStore states) {
        this.plugin = plugin;
        this.messages = messages;
        this.states = states;
    }

    public void start(Player player) {
        UUID uuid = player.getUniqueId();
        stop(uuid);

        BukkitTask task = new BukkitRunnable() {
            @Override
            public void run() {
                if (!player.isOnline() || states.isAuthenticated(uuid)) {
                    activeReminders.remove(uuid);
                    this.cancel();
                    return;
                }
                if (states.isRegistered(uuid)) {
                    player.sendMessage(messages.msg("reminder.login"));
                } else {
                    player.sendMessage(messages.msg("reminder.register"));
                }
            }
        }.runTaskTimer(plugin, 100, 100);

        activeReminders.put(uuid, task);
    }

    public void stop(UUID uuid) {
        BukkitTask task = activeReminders.remove(uuid);
        if (task != null) {
            task.cancel();
        }
    }

    public void clear() {
        activeReminders.values().forEach(BukkitTask::cancel);
        activeReminders.clear();
    }
}
