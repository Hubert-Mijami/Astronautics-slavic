package com.encdata.astronautics.api.ship;

import com.encdata.astronautics.space.AstronauticsDimensionTransfer;
import com.encdata.astronautics.space.SpacePosition;
import com.encdata.astronautics.space.SpaceShipIntegration;
import com.encdata.astronautics.space.SpaceVec3;
import dev.ryanhcode.sable.api.physics.handle.RigidBodyHandle;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import net.minecraft.core.Registry;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NewRegistryEvent;
import net.neoforged.neoforge.registries.RegistryBuilder;

import java.util.Objects;

public final class AstronauticsShipApi {
    public static final ResourceKey<Registry<ShipPhysicsSystem>> PHYSICS_SYSTEM_REGISTRY_KEY =
            ResourceKey.createRegistryKey(ResourceLocation.fromNamespaceAndPath("astronautics", "ship_physics_system"));
    public static final Registry<ShipPhysicsSystem> PHYSICS_SYSTEM_REGISTRY =
            new RegistryBuilder<>(PHYSICS_SYSTEM_REGISTRY_KEY).create();

    private AstronauticsShipApi() {}

    public static DeferredRegister<ShipPhysicsSystem> createPhysicsSystems(String modId) {
        return DeferredRegister.create(PHYSICS_SYSTEM_REGISTRY, Objects.requireNonNull(modId, "modId"));
    }

    public static void registerRegistry(NewRegistryEvent event) {
        Objects.requireNonNull(event, "event").register(PHYSICS_SYSTEM_REGISTRY);
    }

    public static void attachPhysicsSystems(IEventBus modEventBus,
                                           DeferredRegister<ShipPhysicsSystem> physicsSystems) {
        Objects.requireNonNull(physicsSystems, "physicsSystems").register(
                Objects.requireNonNull(modEventBus, "modEventBus"));
    }

    public static void physicsTick(ServerSubLevel ship, RigidBodyHandle handle, double timeStep) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(handle, "handle");
        if (!Double.isFinite(timeStep) || timeStep < 0.0) {
            throw new IllegalArgumentException("timeStep must be finite and nonnegative");
        }
        ShipPhysicsContext context = new ShipPhysicsContext(ship, handle, timeStep);
        PHYSICS_SYSTEM_REGISTRY.forEach(system -> system.physicsTick(context));
    }

    public static ServerSubLevel findShip(Entity entity, double maxDistance) {
        Objects.requireNonNull(entity, "entity");
        if (!Double.isFinite(maxDistance) || maxDistance < 0.0) {
            throw new IllegalArgumentException("maxDistance must be finite and nonnegative");
        }
        return SpaceShipIntegration.findLiveShip(entity, maxDistance);
    }

    public static boolean transferShip(ServerPlayer player, ServerLevel destination,
                                       SpaceVec3 destinationRoot) {
        return AstronauticsDimensionTransfer.transferShip(Objects.requireNonNull(player, "player"),
                Objects.requireNonNull(destination, "destination"),
                Objects.requireNonNull(destinationRoot, "destinationRoot"));
    }

    public static boolean transferShip(ServerPlayer player, ServerLevel destination,
                                       SpaceVec3 destinationRoot, ServerSubLevel ship) {
        return AstronauticsDimensionTransfer.transferShip(Objects.requireNonNull(player, "player"),
                Objects.requireNonNull(destination, "destination"),
                Objects.requireNonNull(destinationRoot, "destinationRoot"), Objects.requireNonNull(ship, "ship"));
    }

    public static boolean transferShip(ServerPlayer player, ServerLevel destination,
                                       SpaceVec3 destinationRoot, ServerSubLevel ship,
                                       SpacePosition logicalDestinationRoot) {
        return AstronauticsDimensionTransfer.transferShip(
                Objects.requireNonNull(player, "player"), Objects.requireNonNull(destination, "destination"),
                Objects.requireNonNull(destinationRoot, "destinationRoot"), Objects.requireNonNull(ship, "ship"),
                Objects.requireNonNull(logicalDestinationRoot, "logicalDestinationRoot"));
    }
}
