package InfernoDynamics.pawsomeLogin.log;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.Marker;
import org.apache.logging.log4j.core.Filter;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.message.Message;

public class Log4JFilter implements Filter {

    public Result filter(LogEvent record) {
        try {
            if (record != null && record.getMessage() != null) {
                String message = record.getMessage().getFormattedMessage().toLowerCase();
                return !message.contains("issued server command:") ?
                        Result.NEUTRAL :
                        shouldBlockCommand(message) ? Result.DENY : Result.NEUTRAL;
            } else {
                return Result.NEUTRAL;
            }
        } catch (NullPointerException e) {
            return Result.NEUTRAL;
        }
    }

    public Result filter(Logger arg0, Level arg1, Marker arg2, String message, Object... arg4) {
        try {
            if (message == null) {
                return Result.NEUTRAL;
            } else {
                String msg = message.toLowerCase();
                return !msg.contains("issued server command:") ?
                        Result.NEUTRAL :
                        shouldBlockCommand(msg) ? Result.DENY : Result.NEUTRAL;
            }
        } catch (NullPointerException e) {
            return Result.NEUTRAL;
        }
    }

    @Override
    public Result filter(Logger logger, Level level, Marker marker, String message, Object p0) {
        return null;
    }

    @Override
    public Result filter(Logger logger, Level level, Marker marker, String message, Object p0, Object p1) {
        return null;
    }

    @Override
    public Result filter(Logger logger, Level level, Marker marker, String message, Object p0, Object p1, Object p2) {
        return null;
    }

    @Override
    public Result filter(Logger logger, Level level, Marker marker, String message, Object p0, Object p1, Object p2, Object p3) {
        return null;
    }

    @Override
    public Result filter(Logger logger, Level level, Marker marker, String message, Object p0, Object p1, Object p2, Object p3, Object p4) {
        return null;
    }

    @Override
    public Result filter(Logger logger, Level level, Marker marker, String message, Object p0, Object p1, Object p2, Object p3, Object p4, Object p5) {
        return null;
    }

    @Override
    public Result filter(Logger logger, Level level, Marker marker, String message, Object p0, Object p1, Object p2, Object p3, Object p4, Object p5, Object p6) {
        return null;
    }

    @Override
    public Result filter(Logger logger, Level level, Marker marker, String message, Object p0, Object p1, Object p2, Object p3, Object p4, Object p5, Object p6, Object p7) {
        return null;
    }

    @Override
    public Result filter(Logger logger, Level level, Marker marker, String message, Object p0, Object p1, Object p2, Object p3, Object p4, Object p5, Object p6, Object p7, Object p8) {
        return null;
    }

    @Override
    public Result filter(Logger logger, Level level, Marker marker, String message, Object p0, Object p1, Object p2, Object p3, Object p4, Object p5, Object p6, Object p7, Object p8, Object p9) {
        return null;
    }

    public Result filter(Logger arg0, Level arg1, Marker arg2, Object message, Throwable arg4) {
        try {
            if (message == null) {
                return Result.NEUTRAL;
            } else {
                String msg = message.toString().toLowerCase();
                return !msg.contains("issued server command:") ?
                        Result.NEUTRAL :
                        shouldBlockCommand(msg) ? Result.DENY : Result.NEUTRAL;
            }
        } catch (NullPointerException e) {
            return Result.NEUTRAL;
        }
    }

    public Result filter(Logger arg0, Level arg1, Marker arg2, Message message, Throwable arg4) {
        try {
            if (message == null) {
                return Result.NEUTRAL;
            } else {
                String msg = message.getFormattedMessage().toLowerCase();
                return !msg.contains("issued server command:") ?
                        Result.NEUTRAL :
                        shouldBlockCommand(msg) ? Result.DENY : Result.NEUTRAL;
            }
        } catch (NullPointerException e) {
            return Result.NEUTRAL;
        }
    }

    private boolean shouldBlockCommand(String message) {
        return message.contains("/login ") ||
                message.contains("/l ") ||
                message.contains("/reg ") ||
                message.contains("/register ") ||
                message.contains("/changepassword ") ||
                message.contains("/resetpassword ");
    }

    public Result getOnMatch() {
        return Result.NEUTRAL;
    }

    public Result getOnMismatch() {
        return Result.NEUTRAL;
    }

    public State getState() {
        return State.INITIALIZED;
    }

    @Override
    public void initialize() {

    }

    @Override
    public void start() {

    }

    @Override
    public void stop() {

    }

    public boolean isStarted() {
        return true;
    }

    public boolean isStopped() {
        return false;
    }
}