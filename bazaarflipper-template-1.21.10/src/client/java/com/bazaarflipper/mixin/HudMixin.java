package com.bazaarflipper.mixin;

import com.bazaarflipper.BazaarFlipperMod;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.render.RenderTickCounter;
import net.minecraft.client.gui.hud.InGameHud;
import net.minecraft.client.Mouse;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(InGameHud.class)
public class HudMixin {

	@Inject(method = "render", at = @At("TAIL"))
	private void onHudRender(DrawContext context, RenderTickCounter tickCounter, CallbackInfo ci) {
		if (BazaarFlipperMod.hud != null) {
			BazaarFlipperMod.hud.render(context, tickCounter);
		}
	}
}