package InfernoDynamics.pawsomeLoginVelocity.log;

import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.filter.AbstractFilter;

/**
 * Скрывает из консоли прокси строки с введёнными паролями (/login, /register и т.п.).
 */
public class Log4JFilter extends AbstractFilter {

    private static final long serialVersionUID = 1L;

    public Log4JFilter() {
        super(Result.NEUTRAL, Result.NEUTRAL);
    }

    @Override
    public Result filter(LogEvent event) {
        if (event == null || event.getMessage() == null) {
            return Result.NEUTRAL;
        }
        try {
            String message = event.getMessage().getFormattedMessage();
            if (message == null) {
                return Result.NEUTRAL;
            }
            String lower = message.toLowerCase();
            if (!lower.contains("issued server command:") && !lower.contains("chat")) {
                return Result.NEUTRAL;
            }
            return shouldBlockCommand(lower) ? Result.DENY : Result.NEUTRAL;
        } catch (RuntimeException e) {
            return Result.NEUTRAL;
        }
    }

    private boolean shouldBlockCommand(String message) {
        for (String command : new String[]{"login", "l", "reg", "register", "changepassword", "resetpassword"}) {
            if (message.contains("/" + command + " ") || message.contains("/" + command + ">")) {
                return true;
            }
        }
        return false;
    }
}
