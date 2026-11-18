package InfernoDynamics.pawsomeLoginVelocity.command;

import InfernoDynamics.pawsomeLoginVelocity.PawsomeLogin;
import InfernoDynamics.pawsomeLogin.common.auth.PlayerStateStore;
import InfernoDynamics.pawsomeLogin.common.auth.ReminderService;
import InfernoDynamics.pawsomeLogin.common.command.AuthCommands;
import InfernoDynamics.pawsomeLogin.common.message.MessageService;
import InfernoDynamics.pawsomeLoginVelocity.platform.VelocityPlatform;
import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.proxy.Player;

import java.util.ArrayList;
import java.util.List;

public class CommandManager {
    public record CommandEntry(String name, List<String> aliases, SimpleCommand command) {}

    private final PawsomeLogin plugin;
    private final VelocityPlatform platform;
    private final MessageService messages;
    private final PlayerStateStore states;
    private final ReminderService reminders;
    private final AuthCommands authCommands;
    private final PremiumCommands premiumCommands;
    private final java.util.Map<String, CommandEntry> entries = new java.util.LinkedHashMap<>();

    public CommandManager(PawsomeLogin plugin, VelocityPlatform platform, MessageService messages,
                          PlayerStateStore states, ReminderService reminders,
                          AuthCommands authCommands, PremiumCommands premiumCommands) {
        this.plugin = plugin;
        this.platform = platform;
        this.messages = messages;
        this.states = states;
        this.reminders = reminders;
        this.authCommands = authCommands;
        this.premiumCommands = premiumCommands;
    }

    public void registerAll() {
        register("register", "Регистрация нового аккаунта", List.of("reg"));
        register("login", "Вход в ваш аккаунт", List.of("l"));
        register("resetpassword", "Сброс пароля игрока", List.of("unregister"));
        register("changepassword", "Смена пароля", List.of());
        register("premium", "Привязка/отвязка премиум-аккаунта", List.of());
    }

    public boolean execute(CommandSource sender, String cmdName, String[] args) {
        String name = cmdName.toLowerCase();

        if (name.equals("register") || name.equals("reg")) {
            if (!(sender instanceof Player player)) {
                sender.sendMessage(messages.msg("error.command-only-players"));
                return true;
            }
            boolean result = authCommands.handleRegister(platform.wrap(player), args);
            stopReminderIfAuthenticated(result, player);
            return result;
        } else if (name.equals("login") || name.equals("l")) {
            if (!(sender instanceof Player player)) {
                sender.sendMessage(messages.msg("error.command-only-players"));
                return true;
            }
            boolean result = authCommands.handleLogin(platform.wrap(player), args);
            stopReminderIfAuthenticated(result, player);
            return result;
        } else if (name.equals("changepassword")) {
            if (!(sender instanceof Player player)) {
                sender.sendMessage(messages.msg("error.command-only-players"));
                return true;
            }
            return authCommands.handleChangePassword(platform.wrap(player), args);
        } else if (name.equals("resetpassword") || name.equals("unregister")) {
            return authCommands.handleResetPassword(platform.wrap(sender), args);
        } else if (name.equals("premium")) {
            return premiumCommands.handle(sender, args);
        } else {
            return false;
        }
    }

    public List<String> tabComplete(CommandSource sender, String cmdName, String[] args) {
        String name = cmdName.toLowerCase();

        if (name.equals("premium")) {
            return premiumCommands.tabComplete(sender, args);
        }

        if ((name.equals("resetpassword") || name.equals("unregister")) && args.length <= 1) {
            String prefix = args.length == 1 ? args[0].toLowerCase() : "";
            List<String> names = new ArrayList<>();
            for (Player online : plugin.getServer().getAllPlayers()) {
                if (online.getUsername().toLowerCase().startsWith(prefix)) {
                    names.add(online.getUsername());
                }
            }
            return names;
        }

        return List.of();
    }

    private void stopReminderIfAuthenticated(boolean result, Player player) {
        if (result && states.isAuthenticated(player.getUniqueId())) {
            reminders.stop(player.getUniqueId());
        }
    }

    private void register(String name, String description, List<String> aliases) {
        com.velocitypowered.api.command.CommandManager commandManager =
                plugin.getServer().getCommandManager();

        SimpleCommand command = new SimpleCommand() {
            @Override
            public void execute(Invocation invocation) {
                CommandManager.this.execute(invocation.source(), name, invocation.arguments());
            }

            @Override
            public List<String> suggest(Invocation invocation) {
                return CommandManager.this.tabComplete(invocation.source(), name, invocation.arguments());
            }
        };

        commandManager.register(
                commandManager.metaBuilder(name)
                        .aliases(aliases.toArray(new String[0]))
                        .plugin(plugin)
                        .build(),
                command);

        entries.put(name, new CommandEntry(name, aliases, command));
    }

    /**
     * Определения команд — нужны, чтобы зарегистрировать их внутри виртуального лимбо.
     */
    public java.util.Collection<CommandEntry> getCommandEntries() {
        return entries.values();
    }
}
