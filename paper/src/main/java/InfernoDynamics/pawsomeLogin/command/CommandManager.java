package InfernoDynamics.pawsomeLogin.command;

import InfernoDynamics.pawsomeLogin.common.auth.PlayerStateStore;
import InfernoDynamics.pawsomeLogin.common.auth.ReminderService;
import InfernoDynamics.pawsomeLogin.common.command.AuthCommands;
import InfernoDynamics.pawsomeLogin.common.message.MessageService;
import InfernoDynamics.pawsomeLogin.platform.PaperPlatform;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.List;

public class CommandManager {
    private final JavaPlugin plugin;
    private final PaperPlatform platform;
    private final MessageService messages;
    private final PlayerStateStore states;
    private final ReminderService reminders;
    private final AuthCommands authCommands;
    private final PremiumCommands premiumCommands;

    public CommandManager(JavaPlugin plugin, PaperPlatform platform, MessageService messages,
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
        register("register", "Регистрация нового аккаунта", "/register <пароль> <подтверждение пароля>", List.of("reg"));
        register("login", "Вход в ваш аккаунт", "/login <пароль>", List.of("l"));
        register("resetpassword", "Сброс пароля игрока", "/resetpassword <игрок> <новый пароль>", List.of("unregister"));
        register("changepassword", "Смена пароля", "/changepassword <старый пароль> <новый пароль>", List.of());
        register("premium", "Привязка/отвязка премиум-аккаунта", "/premium [link|unlink] [никнейм]", List.of());
    }

    public boolean execute(CommandSender sender, Command cmd, String label, String[] args) {
        String cmdName = cmd.getName().toLowerCase();

        if (cmdName.equals("register") || cmdName.equals("reg")) {
            if (!(sender instanceof Player)) {
                sender.sendMessage(messages.msg("error.command-only-players"));
                return true;
            }
            Player player = (Player) sender;
            boolean result = authCommands.handleRegister(platform.wrap(player), args);
            stopReminderIfAuthenticated(result, player);
            return result;
        } else if (cmdName.equals("login") || cmdName.equals("l")) {
            if (!(sender instanceof Player)) {
                sender.sendMessage(messages.msg("error.command-only-players"));
                return true;
            }
            Player player = (Player) sender;
            boolean result = authCommands.handleLogin(platform.wrap(player), args);
            stopReminderIfAuthenticated(result, player);
            return result;
        } else if (cmdName.equals("changepassword")) {
            if (!(sender instanceof Player)) {
                sender.sendMessage(messages.msg("error.command-only-players"));
                return true;
            }
            return authCommands.handleChangePassword(platform.wrap((Player) sender), args);
        } else if (cmdName.equals("resetpassword") || cmdName.equals("unregister")) {
            return authCommands.handleResetPassword(platform.wrap(sender), args);
        } else if (cmdName.equals("premium")) {
            return premiumCommands.handle(sender, args);
        } else {
            return false;
        }
    }

    public List<String> tabComplete(CommandSender sender, String cmdName, String[] args) {
        String name = cmdName.toLowerCase();

        if (name.equals("premium")) {
            return premiumCommands.tabComplete(sender, args);
        }

        if ((name.equals("resetpassword") || name.equals("unregister")) && args.length <= 1) {
            String prefix = args.length == 1 ? args[0].toLowerCase() : "";
            List<String> names = new ArrayList<>();
            for (Player online : Bukkit.getOnlinePlayers()) {
                if (online.getName().toLowerCase().startsWith(prefix)) {
                    names.add(online.getName());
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

    private void register(String name, String description, String usage, List<String> aliases) {
        Command command = new Command(name) {
            @Override
            public boolean execute(CommandSender sender, String label, String[] args) {
                return CommandManager.this.execute(sender, this, label, args);
            }

            @Override
            public List<String> tabComplete(CommandSender sender, String label, String[] args) {
                return CommandManager.this.tabComplete(sender, getName(), args);
            }
        };
        command.setDescription(description);
        command.setUsage(usage);
        command.setAliases(aliases);
        Bukkit.getCommandMap().register(plugin.getName().toLowerCase(), command);
    }
}
