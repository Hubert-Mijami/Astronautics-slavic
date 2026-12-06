package com.encdata.astronautics.mixin;

import foundry.veil.api.client.render.framebuffer.FramebufferStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.util.List;

@Mixin(value = FramebufferStack.class, remap = false)
public abstract class VeilFramebufferStackMixin {
    @Redirect(
            method = "pop",
            at = @At(value = "INVOKE", target = "Ljava/util/List;removeFirst()Ljava/lang/Object;")
    )
    private static Object astronautics$popNewestFramebufferState(List<?> states) {
        return states.removeLast();
    }
}
