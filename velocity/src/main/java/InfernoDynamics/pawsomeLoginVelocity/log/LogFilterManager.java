package InfernoDynamics.pawsomeLoginVelocity.log;

import InfernoDynamics.pawsomeLoginVelocity.PawsomeLogin;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.config.Configuration;

public class LogFilterManager {
    private Log4JFilter log4JFilter;
    private PawsomeLogin plugin;

    public void register(PawsomeLogin plugin) {
        this.plugin = plugin;
        try {
            LoggerContext ctx = (LoggerContext) LogManager.getContext(false);
            Configuration config = ctx.getConfiguration();
            log4JFilter = new Log4JFilter();
            config.addFilter(log4JFilter);
            ctx.updateLoggers(config);
            plugin.getLogger().info("Фильтр Log4J успешно зарегистрирован");
        } catch (Throwable t) {
            plugin.getLogger().warn("Не удалось зарегистрировать фильтр Log4J: {}", t.getMessage());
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
        } catch (Throwable t) {
            if (plugin != null) {
                plugin.getLogger().warn("Не удалось удалить фильтр Log4J: {}", t.getMessage());
            }
        }
        log4JFilter = null;
    }
}
