package com.bazaarflipper;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.render.RenderTickCounter;

import java.util.List;
import java.util.Map;

public class HudRenderer {

    // ── Layout ────────────────────────────────────────────────────────────────
    private static final int LINE_H    = 11;
    private static final int PADDING   = 6;
    private static final int HUD_WIDTH = 240;

    // ── Colours ───────────────────────────────────────────────────────────────
    private static final int COLOR_TITLE    = 0xFFFFAA00; // gold    — header
    private static final int COLOR_ITEM     = 0xFFFFFFFF; // white   — item name
    private static final int COLOR_VALUE    = 0xFF55FF55; // green   — margin / buy
    private static final int COLOR_STATUS   = 0xFFAAAAAA; // grey    — secondary info
    private static final int COLOR_BG       = 0xAA000000; // semi-transparent black
    private static final int COLOR_BORDER   = 0xFF444444; // dark grey border

    // Flip-type badge colours
    private static final int COLOR_ORDER    = 0xFF55FFFF; // aqua    — ORDER
    private static final int COLOR_CRAFT    = 0xFFAA00FF; // purple  — CRAFT
    private static final int COLOR_NPC_SELL = 0xFF00AAAA; // teal    — NPC_SELL
    private static final int COLOR_SPIKE    = 0xFFFF5555; // red     — SPIKE 🔥

    // ── State ─────────────────────────────────────────────────────────────────
    private boolean enabled = true;

    private int x = -1;
    private int y = 10;

    private boolean dragging  = false;
    private int dragOffsetX   = 0;
    private int dragOffsetY   = 0;

    // ── Render ────────────────────────────────────────────────────────────────

    public void render(DrawContext context, RenderTickCounter tickCounter) {
        if (!enabled) return;

        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc == null || mc.getWindow() == null) return;

        if (x == -1) {
            x = mc.getWindow().getScaledWidth() - HUD_WIDTH - 10;
        }

        List<Map<String, String>> flips  = FlipFetcher.latestFlips;
        String status                    = FlipFetcher.statusMessage;

        int rows = flips == null ? 0 : flips.size();

        // 3 lines per flip (name+badge, margin line, pool/daily line) + 6px gap after each
        int flipBlockH = LINE_H * 3 + 6;
        int hudHeight = PADDING           // top padding
                + LINE_H                  // title
                + LINE_H                  // status
                + 4                       // divider gap
                + (rows > 0 ? rows * flipBlockH - 6 : LINE_H) // flip rows (no trailing gap on last)
                + PADDING;                // bottom padding

        // ── Background & border ───────────────────────────────────────────────
        context.fill(x, y, x + HUD_WIDTH, y + hudHeight, COLOR_BG);
        context.fill(x,                 y,             x + HUD_WIDTH, y + 1,             COLOR_BORDER);
        context.fill(x,                 y + hudHeight, x + HUD_WIDTH, y + hudHeight + 1, COLOR_BORDER);
        context.fill(x,                 y,             x + 1,         y + hudHeight,     COLOR_BORDER);
        context.fill(x + HUD_WIDTH - 1, y,             x + HUD_WIDTH, y + hudHeight,     COLOR_BORDER);

        int curY = y + PADDING;

        // ── Title ─────────────────────────────────────────────────────────────
        context.drawText(mc.textRenderer, "§lBazaar Flipper", x + PADDING, curY, COLOR_TITLE, true);
        curY += LINE_H;

        // ── Status ────────────────────────────────────────────────────────────
        context.drawText(mc.textRenderer, status, x + PADDING, curY, COLOR_STATUS, true);
        curY += LINE_H + 4;

        if (rows == 0) {
            context.drawText(mc.textRenderer, "No flips loaded", x + PADDING, curY, COLOR_STATUS, true);
            return;
        }

        // Divider
        context.fill(x + PADDING, curY - 2, x + HUD_WIDTH - PADDING, curY - 1, COLOR_BORDER);

        // ── Flip rows ─────────────────────────────────────────────────────────
        for (Map<String, String> flip : flips) {
            String flipType  = flip.getOrDefault("flip_type", "ORDER");
            String item      = flip.getOrDefault("item", "?");
            String buy       = flip.getOrDefault("buy_price", "?");
            String margin    = flip.getOrDefault("margin_per_item", "?");
            String marginPct = flip.getOrDefault("margin_percent", "?");
            boolean spiking  = Boolean.parseBoolean(flip.getOrDefault("spiking", "false"));

            int badgeColor = badgeColor(flipType);
            String badge   = "[" + flipType + "]";
            if (spiking) badge = "🔥" + badge;

            // Row 1: item name + type badge
            String itemLabel = item.length() > 22 ? item.substring(0, 20) + ".." : item;
            context.drawText(mc.textRenderer, itemLabel, x + PADDING, curY, COLOR_ITEM, true);
            int badgeW = mc.textRenderer.getWidth(badge);
            context.drawText(mc.textRenderer, badge, x + HUD_WIDTH - PADDING - badgeW, curY, badgeColor, true);
            curY += LINE_H;

            // Row 2: buy + margin
            String line2 = buildLine2(flipType, flip, buy, margin, marginPct);
            context.drawText(mc.textRenderer, line2, x + PADDING, curY, COLOR_VALUE, true);
            curY += LINE_H;

            // Row 3: pool / daily profit / spike info
            String line3 = buildLine3(flipType, flip);
            context.drawText(mc.textRenderer, line3, x + PADDING, curY, COLOR_STATUS, true);
            curY += LINE_H + 6;
        }
    }

    // ── Line builders ─────────────────────────────────────────────────────────

    private String buildLine2(String type, Map<String, String> flip,
                              String buy, String margin, String marginPct) {
        return switch (type) {
            case "NPC_SELL" -> "Buy: " + buy + "  NPC: " + flip.getOrDefault("npc_sell_price", "?")
                    + "  +" + margin + " (" + marginPct + "%)";
            case "CRAFT"    -> "Cost: " + buy + "  Sell: " + flip.getOrDefault("sell_price", "?")
                    + "  +" + margin + " (" + marginPct + "%)";
            case "SPIKE"    -> "BO: " + buy + "  SO: " + flip.getOrDefault("sell_price", "?") + "  +" + margin + " (" + flip.getOrDefault("spike_ratio", "?") + ")";
            default         -> "BO: " + buy + "  SO: " + flip.getOrDefault("sell_price", "?") + "  +" + margin + " (" + marginPct + "%)";
        };
    }

    private String buildLine3(String type, Map<String, String> flip) {
        return switch (type) {
            case "NPC_SELL" ->
                    "Est. daily profit: " + flip.getOrDefault("est_daily_profit", "?");
            case "CRAFT" ->
                    "Est. weekly pool: " + flip.getOrDefault("est_weekly_profit_pool", "?");
            case "SPIKE" ->
                    "Vol: " + flip.getOrDefault("weekly_volume", "?") + "/wk";
            default ->
                    "Est. weekly pool: " + flip.getOrDefault("est_weekly_profit_pool", "?")
                            + "  Fill: " + flip.getOrDefault("hourly_fill_rate", "?");
        };
    }

    private int badgeColor(String type) {
        return switch (type) {
            case "CRAFT"    -> COLOR_CRAFT;
            case "NPC_SELL" -> COLOR_NPC_SELL;
            case "SPIKE"    -> COLOR_SPIKE;
            default         -> COLOR_ORDER;
        };
    }

    // ── Controls ──────────────────────────────────────────────────────────────

    public void toggle()            { enabled = !enabled; }
    public boolean isEnabled()      { return enabled; }

    public boolean onMouseClick(double mouseX, double mouseY, int button) {
        if (!enabled || button != 0) return false;
        int mx = (int) mouseX, my = (int) mouseY;
        if (mx >= x && mx <= x + HUD_WIDTH && my >= y && my <= y + 400) {
            dragging    = true;
            dragOffsetX = mx - x;
            dragOffsetY = my - y;
            return true;
        }
        return false;
    }

    public void onMouseRelease(int button) {
        if (button == 0) dragging = false;
    }

    public void onMouseDrag(double mouseX, double mouseY) {
        if (!dragging) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc == null || mc.getWindow() == null) return;
        int sw = mc.getWindow().getScaledWidth();
        int sh = mc.getWindow().getScaledHeight();
        x = (int) Math.max(0, Math.min(mouseX - dragOffsetX, sw - HUD_WIDTH));
        y = (int) Math.max(0, Math.min(mouseY - dragOffsetY, sh - 100));
    }
}