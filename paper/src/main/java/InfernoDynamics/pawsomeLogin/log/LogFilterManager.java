package InfernoDynamics.pawsomeLogin.log;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.config.Configuration;
import org.bukkit.Bukkit;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.logging.Logger;

public class LogFilterManager {
    private Log4JFilter log4JFilter;
    private JavaPlugin plugin;

    public void register(JavaPlugin plugin) {
        this.plugin = plugin;
        java.util.logging.Filter filter = record -> {
            String message = record.getMessage();
            if (message != null) {
                String lowerMessage = message.toLowerCase();
                if (lowerMessage.contains("/login") ||
                        lowerMessage.contains("/l") ||
                        lowerMessage.contains("/register") ||
                        lowerMessage.contains("/reg") ||
                        lowerMessage.contains("/changepassword") ||
                        lowerMessage.contains("/resetpassword")) {
                    return false;
                }
            }
            return true;
        };

        Logger rootLogger = Logger.getLogger("");
        rootLogger.setFilter(filter);
        Bukkit.getLogger().setFilter(filter);
        plugin.getLogger().setFilter(filter);

        try {
            LoggerContext ctx = (LoggerContext) LogManager.getContext(false);
            Configuration config = ctx.getConfiguration();
            log4JFilter = new Log4JFilter();
            config.addFilter(log4JFilter);
            ctx.updateLoggers(config);
            plugin.getLogger().info("Фильтр Log4J успешно зарегистрирован");
        } catch (Exception e) {
            plugin.getLogger().warning("Не удалось зарегистрировать фильтр Log4J: " + e.getMessage());
        }
    }

    public void unregister() {
        if (log4JFilter == null) {
            return;
        }
        try {
            LoggerContext ctx = (LoggerContext) LogManager.getContext(false);
            Configuration config = ctx.getConfiguration();
            config.removeFilter(log4JFilter);
            ctx.updateLoggers(config);
        } catch (Exception e) {
            plugin.getLogger().warning("Не удалось удалить фильтр Log4J: " + e.getMessage());
        }
        log4JFilter = null;
    }
}
