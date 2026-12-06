package com.encdata.astronautics.mixin;

import com.encdata.astronautics.space.SpaceConstants;
import com.encdata.astronautics.space.SpacePosition;
import dev.ryanhcode.sable.command.SableStorageCommands;
import dev.ryanhcode.sable.sublevel.storage.holding.GlobalSavedSubLevelPointer;
import dev.ryanhcode.sable.sublevel.storage.holding.SavedSubLevelPointer;
import dev.ryanhcode.sable.sublevel.storage.serialization.SubLevelData;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = SableStorageCommands.class, remap = false)
public abstract class SableStoragePositionMixin {
    @Inject(
            method = "logFoundSubLevel(Ldev/ryanhcode/sable/sublevel/storage/holding/SavedSubLevelPointer;Ldev/ryanhcode/sable/sublevel/storage/serialization/SubLevelData;Lnet/minecraft/world/level/ChunkPos;Lnet/minecraft/commands/CommandSourceStack;Lnet/minecraft/server/level/ServerLevel;)V",
            at = @At("HEAD"),
            cancellable = true,
            remap = false
    )
    private static void astronautics$showLogicalSpacePosition(SavedSubLevelPointer pointer,
                                                                SubLevelData data,
                                                                ChunkPos chunkPos,
                                                                CommandSourceStack source,
                                                                ServerLevel level,
                                                                CallbackInfo ci) {
        if (!SpaceConstants.isSpace(level) || data == null) return;

        SpacePosition position = SableSpaceCommandPositions.stored(
                level, data.uuid(), data.pose().position());
        String name = data.fullTag().contains("display_name")
                ? data.fullTag().getString("display_name") : data.uuid().toString();
        GlobalSavedSubLevelPointer globalPointer = new GlobalSavedSubLevelPointer(
                chunkPos, pointer.storageIndex(), pointer.subLevelIndex());

        MutableComponent component = Component.translatable("commands.sable.info.name", Component.literal(name));
        Component fileId = Component.translatable("commands.sable.info.name.tooltip", globalPointer.toString());
        component.setStyle(Style.EMPTY
                .withClickEvent(new ClickEvent(ClickEvent.Action.SUGGEST_COMMAND,
                        SableSpaceCommandPositions.teleportSuggestion(position)))
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, fileId))
                .withColor(ChatFormatting.GRAY));
        source.sendSuccess(() -> component, false);
        source.sendSuccess(() -> Component.translatable("commands.sable.info.position",
                position.globalX(), position.globalY(), position.globalZ()), false);

        var size = data.bounds().size();
        source.sendSuccess(() -> Component.translatable("commands.sable.info.world_bounds",
                size.x, size.y, size.z), false);
        ci.cancel();
    }
}
