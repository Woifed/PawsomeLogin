package InfernoDynamics.pawsomeLogin.common.auth;

import InfernoDynamics.pawsomeLogin.common.message.MessageService;
import InfernoDynamics.pawsomeLogin.common.platform.AuthPlayer;
import InfernoDynamics.pawsomeLogin.common.platform.Platform;
import InfernoDynamics.pawsomeLogin.common.platform.Task;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * Периодические напоминания «войдите / зарегистрируйтесь».
 */
public class ReminderService {
    private static final long PERIOD_SECONDS = 5;

    private final Platform platform;
    private final MessageService messages;
    private final PlayerStateStore states;
    private final Map<UUID, Task> activeReminders = new ConcurrentHashMap<>();

    public ReminderService(Platform platform, MessageService messages, PlayerStateStore states) {
        this.platform = platform;
        this.messages = messages;
        this.states = states;
    }

    public void start(UUID uuid) {
        stop(uuid);

        Task task = platform.scheduleRepeating(() -> {
            AuthPlayer player = platform.player(uuid);
            if (player == null || !player.isOnline() || states.isAuthenticated(uuid)) {
                stop(uuid);
                return;
            }
            if (states.isRegistered(uuid)) {
                player.sendMessage(messages.msg("reminder.login"));
            } else {
                player.sendMessage(messages.msg("reminder.register"));
            }
        }, PERIOD_SECONDS, PERIOD_SECONDS, TimeUnit.SECONDS);

        activeReminders.put(uuid, task);
    }

    public void stop(UUID uuid) {
        Task task = activeReminders.remove(uuid);
        if (task != null) {
            task.cancel();
        }
    }

    public void clear() {
        activeReminders.values().forEach(Task::cancel);
        activeReminders.clear();
    }
}
