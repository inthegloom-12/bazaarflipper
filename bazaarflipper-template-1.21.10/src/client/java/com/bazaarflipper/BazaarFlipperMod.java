package com.bazaarflipper;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.util.Identifier;
import org.lwjgl.glfw.GLFW;

public class BazaarFlipperMod implements ClientModInitializer {

    public static FlipFetcher fetcher;
    public static HudRenderer hud;

    private static boolean wasPressed = false;
    private static boolean editScheduled = false;

    private static KeyBinding editKey;

    @Override
    public void onInitializeClient() {
        fetcher = new FlipFetcher();
        hud = new HudRenderer();
        fetcher.startPolling();

        // In 1.21.10 KeyBinding.Category is a record — must use Category.create()
        KeyBinding.Category category = KeyBinding.Category.create(Identifier.of("bazaarflipper", "keys"));

        editKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.bazaarflipper.edit",
                InputUtil.Type.KEYSYM,
                GLFW.GLFW_KEY_HOME,
                category
        ));

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (hud == null || client == null || client.getWindow() == null) return;

            if (editKey.wasPressed() || editScheduled) {
                editScheduled = false;
                if (client.currentScreen == null) {
                    client.setScreen(new HudEditScreen());
                    return;
                }
            }

            if (client.currentScreen != null) {
                if (wasPressed) {
                    hud.onMouseRelease(GLFW.GLFW_MOUSE_BUTTON_LEFT);
                    wasPressed = false;
                }
                return;
            }

            long handle = client.getWindow().getHandle();
            boolean isPressed = GLFW.glfwGetMouseButton(handle, GLFW.GLFW_MOUSE_BUTTON_LEFT) == GLFW.GLFW_PRESS;

            if (isPressed && !wasPressed) {
                double mx = client.mouse.getX() / client.getWindow().getScaleFactor();
                double my = client.mouse.getY() / client.getWindow().getScaleFactor();
                hud.onMouseClick(mx, my, GLFW.GLFW_MOUSE_BUTTON_LEFT);
            } else if (!isPressed && wasPressed) {
                hud.onMouseRelease(GLFW.GLFW_MOUSE_BUTTON_LEFT);
            }

            wasPressed = isPressed;
        });

        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> {
            dispatcher.register(
                    ClientCommandManager.literal("bazaarflipper")
                            .executes(context -> {
                                hud.toggle();
                                String state = hud.isEnabled() ? "§aenabled" : "§cdisabled";
                                context.getSource().sendFeedback(
                                        net.minecraft.text.Text.literal("§6Bazaar Flipper §r" + state)
                                );
                                return 1;
                            })
                            .then(ClientCommandManager.literal("refresh")
                                    .executes(context -> {
                                        context.getSource().sendFeedback(
                                                net.minecraft.text.Text.literal("§6Bazaar Flipper §rrefreshing...")
                                        );
                                        new Thread(() -> fetcher.fetchNow()).start();
                                        return 1;
                                    })
                            )
                            .then(ClientCommandManager.literal("edit")
                                    .executes(context -> {
                                        editScheduled = true;
                                        context.getSource().sendFeedback(
                                                net.minecraft.text.Text.literal("§6Bazaar Flipper §ropening edit mode...")
                                        );
                                        return 1;
                                    })
                            )
                            .then(ClientCommandManager.literal("all")
                                    .executes(context -> {
                                        context.getSource().sendFeedback(
                                                net.minecraft.text.Text.literal("§6Bazaar Flipper §ropening all flips...")
                                        );
                                        MinecraftClient.getInstance().send(() ->
                                                MinecraftClient.getInstance().setScreen(new AllFlipsScreen())
                                        );
                                        return 1;
                                    })
                            )
            );
        });
    }
}