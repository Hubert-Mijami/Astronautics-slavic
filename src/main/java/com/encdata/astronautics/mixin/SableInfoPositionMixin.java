package com.encdata.astronautics.mixin;

import com.encdata.astronautics.space.SpaceConstants;
import com.encdata.astronautics.space.SpacePosition;
import dev.ryanhcode.sable.command.SableCommand;
import dev.ryanhcode.sable.companion.math.Pose3dc;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = SableCommand.class, remap = false)
public abstract class SableInfoPositionMixin {
    @Unique
    private static final ThreadLocal<SpacePosition> astronautics$infoPosition = new ThreadLocal<>();

    @Inject(
            method = "lambda$register$7(Ldev/ryanhcode/sable/companion/math/Pose3dc;Ldev/ryanhcode/sable/sublevel/ServerSubLevel;)Lnet/minecraft/network/chat/Component;",
            at = @At("HEAD"),
            cancellable = true,
            remap = false
    )
    private static void astronautics$showLogicalPosition(Pose3dc pose,
                                                          ServerSubLevel ship,
                                                          CallbackInfoReturnable<Component> cir) {
        astronautics$infoPosition.remove();
        if (!SpaceConstants.isSpace(ship.getLevel())) return;

        SpacePosition position = SableSpaceCommandPositions.loaded(ship);
        astronautics$infoPosition.set(position);
        String name = ship.getName() != null ? ship.getName() : ship.getUniqueId().toString();
        MutableComponent component = Component.translatable("commands.sable.info.name", Component.literal(name));
        var pointer = ship.getLastSerializationPointer();
        Component fileId = Component.translatable("commands.sable.info.name.tooltip",
                pointer != null ? pointer.toString() : "None yet");
        component.setStyle(Style.EMPTY
                .withClickEvent(new ClickEvent(ClickEvent.Action.SUGGEST_COMMAND,
                        SableSpaceCommandPositions.teleportSuggestion(position)))
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, fileId))
                .withColor(ChatFormatting.GRAY));
        cir.setReturnValue(component);
    }

    @Inject(
            method = "lambda$register$8(Ldev/ryanhcode/sable/companion/math/Pose3dc;)Lnet/minecraft/network/chat/Component;",
            at = @At("HEAD"),
            cancellable = true,
            remap = false
    )
    private static void astronautics$showLogicalCoordinates(Pose3dc pose,
                                                             CallbackInfoReturnable<Component> cir) {
        SpacePosition position = astronautics$infoPosition.get();
        astronautics$infoPosition.remove();
        if (position != null) {
            cir.setReturnValue(Component.translatable("commands.sable.info.position",
                    position.globalX(), position.globalY(), position.globalZ()));
        }
    }
}
