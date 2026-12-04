package com.encdata.astronautics.mixin;

import com.encdata.astronautics.space.SpaceConstants;
import com.encdata.astronautics.space.SpaceGridAddress;
import com.encdata.astronautics.space.SpaceGridDirectory;
import com.encdata.astronautics.space.SpaceGridLevelFactory;
import com.encdata.astronautics.space.SpaceGridShipData;
import com.encdata.astronautics.space.SpaceGridShipState;
import com.encdata.astronautics.space.SpacePosition;
import com.encdata.astronautics.space.SpaceProjection;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import net.minecraft.server.level.ServerLevel;
import org.joml.Vector3dc;

import java.util.Locale;
import java.util.UUID;

final class SableSpaceCommandPositions {
    private SableSpaceCommandPositions() {}

    static SpacePosition loaded(ServerSubLevel ship) {
        return SpaceProjection.shipPosition(ship);
    }

    static SpacePosition stored(ServerLevel level, UUID shipId, Vector3dc savedPosition) {
        ServerLevel spaceLevel = SpaceGridLevelFactory.spaceLevel(level.getServer());
        if (spaceLevel == null) {
            return SpacePosition.normalize(SpaceGridAddress.ORIGIN,
                    savedPosition.x(), savedPosition.y(), savedPosition.z());
        }

        SpaceGridAddress address = SpaceGridDirectory.get(spaceLevel).shipAddress(shipId);
        if (address == null) address = SpaceGridAddress.ORIGIN;
        ServerLevel stateLevel = SpaceGridLevelFactory.getOrCreate(level.getServer(), address);
        SpaceGridShipState state = SpaceGridShipData.get(stateLevel).get(shipId);
        if (state != null) return new SpacePosition(address, state.x(), state.y(), state.z());
        return SpacePosition.normalize(address, savedPosition.x(), savedPosition.y(), savedPosition.z());
    }

    static String teleportSuggestion(SpacePosition position) {
        return String.format(Locale.ROOT, "/execute in %s run tp @s %s %s %s",
                SpaceConstants.SPACE_LEVEL.location(),
                position.globalX(), position.globalY(), position.globalZ());
    }
}
