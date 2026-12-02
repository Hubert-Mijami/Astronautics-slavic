package com.encdata.astronautics.content.blocks.navigation_module;

import com.encdata.astronautics.network.NavigationControlPayload;
import com.encdata.astronautics.space.SpaceShipIntegration;
import dev.ryanhcode.sable.api.physics.handle.RigidBodyHandle;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class NavigationControl {
    private static final double DAMPING = 0.12;
    private static final double MAX_TURN_RATE = 0.8;
    private static final double HOLD_GAIN = 0.15;
    private static final long STALE_MILLIS = 1500L;

    private record State(int mode, Vec3 direction, Vec3 nose, long millis) {}

    private static final Map<UUID, State> ACTIVE = new ConcurrentHashMap<>();
    private static final Map<UUID, Long> LAST_APPLIED = new ConcurrentHashMap<>();

    private NavigationControl() {}

    public static void receive(ServerPlayer player, NavigationControlPayload payload) {
        if (!(SpaceShipIntegration.containing(player) instanceof ServerSubLevel ship)) return;
        UUID id = ship.getUniqueId();
        if (!payload.sas() || !NavigationAccess.shipHasModule(id)) {
            ACTIVE.remove(id);
            LAST_APPLIED.remove(id);
            return;
        }
        if (payload.mode() < 0 || payload.mode() > 6
                || !finite(payload.direction()) || !finite(payload.nose())) return;
        ACTIVE.put(id, new State(payload.mode(), payload.direction(), payload.nose(), System.currentTimeMillis()));
    }

    private static boolean finite(Vec3 vector) {
        return Double.isFinite(vector.x) && Double.isFinite(vector.y) && Double.isFinite(vector.z);
    }

    public static void expire(long now) {
        ACTIVE.entrySet().removeIf(entry -> now - entry.getValue().millis() > STALE_MILLIS);
        LAST_APPLIED.keySet().retainAll(ACTIVE.keySet());
    }

    public static void clear() {
        ACTIVE.clear();
        LAST_APPLIED.clear();
    }

    public static void physicsTick(ServerSubLevel ship, RigidBodyHandle handle, double timeStep) {
        UUID id = ship.getUniqueId();
        State state = ACTIVE.get(id);
        if (state == null) return;
        long now = System.currentTimeMillis();
        if (now - state.millis() > STALE_MILLIS) {
            ACTIVE.remove(id);
            return;
        }
        long nanos = System.nanoTime();
        Long previous = LAST_APPLIED.get(id);
        if (previous != null && nanos - previous < timeStep * 0.5e9) return;
        LAST_APPLIED.put(id, nanos);

        double scale = Math.min(4.0, timeStep * 20.0);
        Vector3d spin = handle.getAngularVelocity(new Vector3d());
        Vec3 w = new Vec3(spin.x, spin.y, spin.z);
        Vec3 change;
        if (state.mode() > 0 && state.direction().lengthSqr() > 0.25 && state.nose().lengthSqr() > 0.25) {
            Vec3 goal = state.direction().normalize();
            Vec3 nose = state.nose().normalize();
            Vec3 cross = nose.cross(goal);
            double sin = cross.length();
            double angle = Math.atan2(sin, nose.dot(goal));
            Vec3 axis = sin > 1.0e-4 ? cross.scale(1.0 / sin) : Vec3.ZERO;
            Vec3 target = axis.scale(Math.min(MAX_TURN_RATE, angle * 1.2));
            change = target.subtract(w).scale(Math.min(1.0, HOLD_GAIN * scale));
        } else {
            change = w.scale(-Math.min(1.0, DAMPING * scale));
        }
        if (change.lengthSqr() < 1.0e-12) return;
        handle.addLinearAndAngularVelocity(new Vector3d(), new Vector3d(change.x, change.y, change.z));
    }
}
