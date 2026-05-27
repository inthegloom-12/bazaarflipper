package com.bazaarflipper.mixin;

import com.bazaarflipper.BazaarFlipperMod;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.Mouse;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Mouse.class)
public class MouseMixin {

    /**
     * Tracks cursor movement for dragging the HUD widget.
     * onCursorPos signature is unchanged in 1.21.10 so this is safe.
     */
    @Inject(method = "onCursorPos", at = @At("HEAD"))
    private void onCursorPos(long window, double x, double y, CallbackInfo ci) {
        if (BazaarFlipperMod.hud == null) return;

        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc == null || mc.getWindow() == null) return;

        double mx = x / mc.getWindow().getScaleFactor();
        double my = y / mc.getWindow().getScaleFactor();

        BazaarFlipperMod.hud.onMouseDrag(mx, my);
    }
}