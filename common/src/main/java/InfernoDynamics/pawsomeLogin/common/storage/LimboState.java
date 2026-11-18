package InfernoDynamics.pawsomeLogin.common.storage;

/**
 * Сохранённое состояние игрока в лимбо.
 *
 * Paper хранит координаты точки возврата (world/x/y/z/yaw/pitch),
 * Velocity — имя backend-сервера, с которого игрок пришёл.
 * Обе схемы живут в одной таблице limbo_state.
 */
public record LimboState(String world, double x, double y, double z,
                         float yaw, float pitch, String server, byte[] inventory) {

    public static LimboState ofLocation(String world, double x, double y, double z,
                                        float yaw, float pitch, byte[] inventory) {
        return new LimboState(world, x, y, z, yaw, pitch, null, inventory);
    }

    public static LimboState ofServer(String server, byte[] inventory) {
        return new LimboState(null, 0, 0, 0, 0, 0, server, inventory);
    }

    public boolean hasLocation() {
        return world != null;
    }
}
