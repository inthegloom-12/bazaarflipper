package com.bazaarflipper;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;

public class HudEditScreen extends Screen {

    private boolean wasPressed = false;

    public HudEditScreen() {
        super(Text.literal("Bazaar Flipper Edit"));
    }

    @Override
    protected void init() {}

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        // Dim overlay
        context.fill(0, 0, this.width, this.height, 0x55000000);

        // Hint text
        String hint = "Drag the HUD — press Esc to exit";
        int textW = this.textRenderer.getWidth(hint);
        context.drawText(this.textRenderer, hint,
                (this.width - textW) / 2, this.height - 20, 0xFFFFFF55, true);

        // Handle drag directly here every frame using GLFW — bypasses broken Screen mouse methods
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc != null && mc.getWindow() != null && BazaarFlipperMod.hud != null) {
            long handle = mc.getWindow().getHandle();
            boolean isPressed = GLFW.glfwGetMouseButton(handle, GLFW.GLFW_MOUSE_BUTTON_LEFT) == GLFW.GLFW_PRESS;

            double mx = mc.mouse.getX() / mc.getWindow().getScaleFactor();
            double my = mc.mouse.getY() / mc.getWindow().getScaleFactor();

            if (isPressed && !wasPressed) {
                BazaarFlipperMod.hud.onMouseClick(mx, my, 0);
            } else if (!isPressed && wasPressed) {
                BazaarFlipperMod.hud.onMouseRelease(0);
            }

            if (isPressed) {
                BazaarFlipperMod.hud.onMouseDrag(mx, my);
            }

            wasPressed = isPressed;
        }

        // Draw HUD on top
        if (BazaarFlipperMod.hud != null) {
            BazaarFlipperMod.hud.render(context, null);
        }

        super.render(context, mouseX, mouseY, delta);
    }

    @Override
    public boolean shouldPause() {
        return false;
    }
}