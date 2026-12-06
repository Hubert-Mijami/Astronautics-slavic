package com.encdata.astronautics.api.ship;

@FunctionalInterface
public interface ShipPhysicsSystem {
    void physicsTick(ShipPhysicsContext context);
}
