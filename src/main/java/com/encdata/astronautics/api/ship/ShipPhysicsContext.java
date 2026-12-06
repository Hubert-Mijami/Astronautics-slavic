package com.encdata.astronautics.api.ship;

import com.encdata.astronautics.registry.AstronauticsForceGroups;
import dev.ryanhcode.sable.api.physics.force.QueuedForceGroup;
import dev.ryanhcode.sable.api.physics.handle.RigidBodyHandle;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import org.joml.Vector3d;
import org.joml.Vector3dc;

import java.util.Objects;

public record ShipPhysicsContext(ServerSubLevel ship, RigidBodyHandle handle, double timeStep) {
    public ShipPhysicsContext {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(handle, "handle");
        if (!Double.isFinite(timeStep) || timeStep < 0.0) {
            throw new IllegalArgumentException("timeStep must be finite and nonnegative");
        }
    }

    // position is ship local and impulse is measured in newton seconds
    public void applyThrustImpulse(Vector3dc localPosition, Vector3dc localImpulse) {
        requireFinite(localPosition, "localPosition");
        requireFinite(localImpulse, "localImpulse");
        QueuedForceGroup thrust = ship.getOrCreateQueuedForceGroup(AstronauticsForceGroups.THRUST.get());
        if (ship.isTrackingIndividualQueuedForces()) {
            thrust.applyAndRecordPointForce(new Vector3d(localPosition), new Vector3d(localImpulse));
        } else {
            thrust.applyAndRecordPointForce(localPosition, localImpulse);
        }
    }

    // force is multiplied by the physics step before it is applied
    public void applyThrust(Vector3dc localPosition, Vector3dc localForce) {
        requireFinite(localPosition, "localPosition");
        requireFinite(localForce, "localForce");
        Vector3d impulse = localForce.mul(timeStep, new Vector3d());
        requireFinite(impulse, "localForce impulse");
        applyThrustImpulse(localPosition, impulse);
    }

    private static void requireFinite(Vector3dc vector, String name) {
        Objects.requireNonNull(vector, name);
        if (!Double.isFinite(vector.x()) || !Double.isFinite(vector.y()) || !Double.isFinite(vector.z())) {
            throw new IllegalArgumentException(name + " must be finite");
        }
    }
}
