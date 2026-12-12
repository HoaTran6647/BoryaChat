package com.example.mimichat.mixin;

import com.example.mimichat.BoryaTaskController;
import net.minecraft.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Explicit player commands temporarily outrank mcfriend's autonomous shelter behavior. */
@Mixin(targets = "net.donila.friend.task.Shelter", remap = false)
public abstract class BoryaShelterMixin {
    @Inject(method = "tick", at = @At("HEAD"), cancellable = true, remap = false)
    private void mimichat$prioritizeExplicitTask(@Coerce Object borya, CallbackInfo ci) {
        if (borya instanceof Entity entity
                && entity.getWorld().isRaining()
                && BoryaTaskController.hasPriorityTask(entity)) {
            ci.cancel();
        }
    }
}
