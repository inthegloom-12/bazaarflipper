package com.bazaarflipper;

import com.google.gson.*;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;

import java.net.URI;
import java.net.http.*;
import java.util.*;
import java.util.stream.*;

public class AllFlipsScreen extends Screen {

    // ── Layout ────────────────────────────────────────────────────────────────
    private static final int ROW_H      = 12;
    private static final int HEADER_H   = 32;
    private static final int FOOTER_H   = 24;
    private static final int COL_ITEM   = 10;
    private static final int COL_BO     = 220;
    private static final int COL_SO     = 295;
    private static final int COL_MARGIN = 365;
    private static final int COL_PCT    = 435;
    private static final int COL_FILL   = 505;

    // ── Colours ───────────────────────────────────────────────────────────────
    private static final int BG          = 0xDD101010;
    private static final int HEADER_BG   = 0xFF1A1A2E;
    private static final int ROW_ALT     = 0x22FFFFFF;
    private static final int BORDER      = 0xFF444466;
    private static final int COL_TITLE   = 0xFFFFAA00;
    private static final int COL_HEADER  = 0xFFAAAAAA;
    private static final int COL_TEXT    = 0xFFFFFFFF;
    private static final int COL_VALUE   = 0xFF55FF55;
    private static final int COL_HOT     = 0xFFFFFF55;
    private static final int COL_FIRE    = 0xFFFF5555;
    private static final int COL_STATUS  = 0xFF888888;
    private static final int SCROLLBAR   = 0xFF666688;
    private static final int SCROLLBAR_BG= 0xFF333344;

    // ── Sort ──────────────────────────────────────────────────────────────────
    private enum SortCol { ITEM, BO, SO, MARGIN, PCT, FILL }

    // ── State ─────────────────────────────────────────────────────────────────
    private List<Map<String, String>> allFlips  = new ArrayList<>();
    private List<Map<String, String>> displayed = new ArrayList<>();
    private String statusMsg = "Loading...";

    private int     scrollOffset   = 0;
    private SortCol sortCol        = SortCol.PCT;
    private boolean sortAsc        = false;

    // GLFW mouse state tracked in render()
    private boolean prevLeft       = false;
    private boolean draggingScroll = false;
    private double  prevMouseX     = 0;
    private double  prevMouseY     = 0;

    private TextFieldWidget searchBox;
    private String lastSearch = "";

    private static final String ENDPOINT =
            "http://127.0.0.1:5000/get_all_positive_margins";

    // ── Constructor ───────────────────────────────────────────────────────────

    public AllFlipsScreen() {
        super(Text.literal("All Positive Margin Flips"));
        fetchAsync();
    }

    // ── Init ──────────────────────────────────────────────────────────────────

    @Override
    protected void init() {
        int sbW = 160;
        int sbX = (this.width - sbW) / 2;
        int sbY = this.height - FOOTER_H + 4;

        searchBox = new TextFieldWidget(
                this.textRenderer, sbX, sbY, sbW, 14, Text.literal("Search"));
        searchBox.setSuggestion("Search item...");
        searchBox.setChangedListener(s -> {
            lastSearch = s.toLowerCase();
            applyFilterAndSort();
        });
        this.addDrawableChild(searchBox);
    }

    // ── Fetch ─────────────────────────────────────────────────────────────────

    private void fetchAsync() {
        new Thread(() -> {
            try {
                HttpClient client = HttpClient.newHttpClient();
                HttpRequest req   = HttpRequest.newBuilder()
                        .uri(URI.create(ENDPOINT))
                        .timeout(java.time.Duration.ofSeconds(10))
                        .GET().build();
                HttpResponse<String> resp =
                        client.send(req, HttpResponse.BodyHandlers.ofString());

                if (resp.statusCode() == 200) {
                    JsonElement parsed = JsonParser.parseString(resp.body());
                    if (!parsed.isJsonArray()) {
                        // Flask returned an error object like {"error": "..."} instead of an array
                        String errMsg = parsed.isJsonObject()
                                ? parsed.getAsJsonObject().has("error")
                                  ? parsed.getAsJsonObject().get("error").getAsString()
                                  : "Unexpected response from server"
                                : "Malformed response from server";
                        statusMsg = "API error: " + errMsg;
                        return;
                    }
                    JsonArray arr = parsed.getAsJsonArray();
                    List<Map<String, String>> rows = new ArrayList<>();
                    for (JsonElement el : arr) {
                        JsonObject obj = el.getAsJsonObject();
                        Map<String, String> row = new LinkedHashMap<>();
                        for (Map.Entry<String, JsonElement> e : obj.entrySet()) {
                            JsonElement val = e.getValue();
                            // Safely stringify any JSON value type (string, number, boolean)
                            row.put(e.getKey(), val.isJsonNull() ? "" : val.getAsString());
                        }
                        rows.add(row);
                    }
                    allFlips  = rows;
                    statusMsg = rows.size() + " items with positive margin";
                    applyFilterAndSort();
                } else {
                    // Try to extract a meaningful error message from the response body
                    String body = resp.body();
                    try {
                        JsonElement parsed = JsonParser.parseString(body);
                        if (parsed.isJsonObject() && parsed.getAsJsonObject().has("error")) {
                            body = parsed.getAsJsonObject().get("error").getAsString();
                        }
                    } catch (Exception ignored) {}
                    statusMsg = "API error " + resp.statusCode() + ": " + body;
                }
            } catch (Exception e) {
                statusMsg = "Flask offline — start sky.py!";
            }
        }).start();
    }

    // ── Filter + Sort ─────────────────────────────────────────────────────────

    private void applyFilterAndSort() {
        Stream<Map<String, String>> stream = allFlips.stream();

        if (!lastSearch.isBlank())
            stream = stream.filter(r ->
                    r.getOrDefault("item", "").toLowerCase().contains(lastSearch));

        Comparator<Map<String, String>> cmp = switch (sortCol) {
            case ITEM   -> Comparator.comparing(r -> r.getOrDefault("item", ""));
            case BO     -> Comparator.comparingDouble(r -> parseD(r, "buy_price"));
            case SO     -> Comparator.comparingDouble(r -> parseD(r, "sell_price"));
            case MARGIN -> Comparator.comparingDouble(r -> parseD(r, "margin_per_item"));
            case PCT    -> Comparator.comparingDouble(r -> parseD(r, "margin_percent"));
            case FILL   -> Comparator.comparingDouble(r -> parseFill(r));
        };

        if (!sortAsc) cmp = cmp.reversed();
        displayed    = stream.sorted(cmp).collect(Collectors.toList());
        scrollOffset = 0;
    }

    private double parseD(Map<String, String> r, String key) {
        try { return Double.parseDouble(r.getOrDefault(key, "0").replace(",", "")); }
        catch (NumberFormatException e) { return 0; }
    }

    private double parseFill(Map<String, String> r) {
        String s = r.getOrDefault("hourly_fill", "0/hr").replace("/hr", "").replace(",", "");
        try { return Double.parseDouble(s); } catch (NumberFormatException e) { return 0; }
    }

    // ── Render + Input (GLFW polling, same pattern as HudEditScreen) ──────────

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        int w = this.width, h = this.height;
        int listH   = h - HEADER_H - FOOTER_H;
        int visRows = listH / ROW_H;
        int maxScroll = Math.max(0, displayed.size() - visRows);
        scrollOffset  = Math.max(0, Math.min(scrollOffset, maxScroll));

        // ── Poll GLFW for mouse state ─────────────────────────────────────────
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc != null && mc.getWindow() != null) {
            long handle  = mc.getWindow().getHandle();
            double scaleFactor = mc.getWindow().getScaleFactor();
            double mx    = mc.mouse.getX() / scaleFactor;
            double my    = mc.mouse.getY() / scaleFactor;
            boolean left = GLFW.glfwGetMouseButton(handle, GLFW.GLFW_MOUSE_BUTTON_LEFT)
                    == GLFW.GLFW_PRESS;

            if (left && !prevLeft) onMouseDown(mx, my);
            if (!left && prevLeft) onMouseUp();
            if (left)              onMouseMove(mx, my);

            prevLeft   = left;
            prevMouseX = mx;
            prevMouseY = my;
        }

        // ── Background ────────────────────────────────────────────────────────
        ctx.fill(0, 0, w, h, BG);
        ctx.fill(0, 0, w, HEADER_H, HEADER_BG);
        ctx.fill(0, h - FOOTER_H, w, h, HEADER_BG);
        ctx.fill(0, HEADER_H - 1,    w, HEADER_H,         BORDER);
        ctx.fill(0, h - FOOTER_H,    w, h - FOOTER_H + 1, BORDER);

        // ── Title ─────────────────────────────────────────────────────────────
        ctx.drawText(textRenderer, "§lAll Positive Margin Flips", 10, 6, COL_TITLE, true);
        ctx.drawText(textRenderer, statusMsg, 10, 18, COL_STATUS, false);
        ctx.drawText(textRenderer, "§7Click columns to sort  |  Scroll to browse  |  Esc to close",
                w - textRenderer.getWidth("Click columns to sort  |  Scroll to browse  |  Esc to close") - 10,
                18, COL_STATUS, false);

        // ── Column headers ────────────────────────────────────────────────────
        drawColHeader(ctx, "ITEM",       COL_ITEM,   SortCol.ITEM);
        drawColHeader(ctx, "BUY ORDER",  COL_BO,     SortCol.BO);
        drawColHeader(ctx, "SELL ORDER", COL_SO,     SortCol.SO);
        drawColHeader(ctx, "MARGIN",     COL_MARGIN, SortCol.MARGIN);
        drawColHeader(ctx, "MARGIN %",   COL_PCT,    SortCol.PCT);
        drawColHeader(ctx, "FILL/HR",    COL_FILL,   SortCol.FILL);

        // ── Rows ──────────────────────────────────────────────────────────────
        for (int i = 0; i < visRows; i++) {
            int idx = i + scrollOffset;
            if (idx >= displayed.size()) break;

            int rowY = HEADER_H + i * ROW_H;
            if (i % 2 == 0) ctx.fill(0, rowY, w - 12, rowY + ROW_H, ROW_ALT);

            Map<String, String> row = displayed.get(idx);
            String item   = row.getOrDefault("item",            "?");
            String bo     = row.getOrDefault("buy_price",       "?");
            String so     = row.getOrDefault("sell_price",      "?");
            String margin = row.getOrDefault("margin_per_item", "?");
            String pct    = row.getOrDefault("margin_percent",  "?");
            String fill   = row.getOrDefault("hourly_fill",     "?");

            double pctVal   = parseD(row, "margin_percent");
            int marginColor = pctVal >= 25 ? COL_FIRE : pctVal >= 10 ? COL_HOT : COL_VALUE;

            int maxItemW = COL_BO - COL_ITEM - 4;
            while (item.length() > 4 && textRenderer.getWidth(item) > maxItemW)
                item = item.substring(0, item.length() - 3) + "..";

            ctx.drawText(textRenderer, item,          COL_ITEM,   rowY + 2, COL_TEXT,    false);
            ctx.drawText(textRenderer, bo,            COL_BO,     rowY + 2, COL_STATUS,  false);
            ctx.drawText(textRenderer, so,            COL_SO,     rowY + 2, COL_STATUS,  false);
            ctx.drawText(textRenderer, "+" + margin,  COL_MARGIN, rowY + 2, marginColor, false);
            ctx.drawText(textRenderer, pct + "%",     COL_PCT,    rowY + 2, marginColor, false);
            ctx.drawText(textRenderer, fill,          COL_FILL,   rowY + 2, COL_STATUS,  false);
        }

        // ── Scrollbar ─────────────────────────────────────────────────────────
        if (displayed.size() > visRows) {
            int sbX  = w - 10;
            float frac = (float) visRows / displayed.size();
            int barH = Math.max(20, (int)(listH * frac));
            int barY = HEADER_H + (maxScroll > 0
                    ? (int)((listH - barH) * (float) scrollOffset / maxScroll) : 0);
            ctx.fill(sbX, HEADER_H,    sbX + 8, HEADER_H + listH, SCROLLBAR_BG);
            ctx.fill(sbX, barY, sbX + 8, barY + barH,             SCROLLBAR);
        }

        super.render(ctx, mouseX, mouseY, delta);
    }

    private void drawColHeader(DrawContext ctx, String label, int x, SortCol col) {
        boolean active = sortCol == col;
        String arrow   = active ? (sortAsc ? " \u25b2" : " \u25bc") : "";
        int color      = active ? COL_TITLE : COL_HEADER;
        ctx.drawText(textRenderer, label + arrow, x, HEADER_H - 11, color, false);
    }

    // ── GLFW mouse handlers ───────────────────────────────────────────────────

    private void onMouseDown(double mx, double my) {
        int iy = (int) my;
        int ix = (int) mx;

        // Column header sort click
        if (iy >= HEADER_H - 12 && iy <= HEADER_H) {
            SortCol clicked = null;
            if      (ix >= COL_ITEM   && ix < COL_BO)     clicked = SortCol.ITEM;
            else if (ix >= COL_BO     && ix < COL_SO)     clicked = SortCol.BO;
            else if (ix >= COL_SO     && ix < COL_MARGIN) clicked = SortCol.SO;
            else if (ix >= COL_MARGIN && ix < COL_PCT)    clicked = SortCol.MARGIN;
            else if (ix >= COL_PCT    && ix < COL_FILL)   clicked = SortCol.PCT;
            else if (ix >= COL_FILL)                      clicked = SortCol.FILL;
            if (clicked != null) {
                if (sortCol == clicked) sortAsc = !sortAsc;
                else { sortCol = clicked; sortAsc = false; }
                applyFilterAndSort();
            }
            return;
        }

        // Scrollbar drag start
        if (ix >= this.width - 12) draggingScroll = true;
    }

    private void onMouseUp() {
        draggingScroll = false;
    }

    private void onMouseMove(double mx, double my) {
        if (!draggingScroll) return;
        int listH     = this.height - HEADER_H - FOOTER_H;
        int visRows   = listH / ROW_H;
        int maxScroll = Math.max(1, displayed.size() - visRows);
        scrollOffset  = (int) Math.max(0, Math.min(
                (my - HEADER_H) / listH * displayed.size(), maxScroll));
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY,
                                 double horizontalAmount, double verticalAmount) {
        scrollOffset = Math.max(0, scrollOffset - (int) verticalAmount * 3);
        return true;
    }

    @Override
    public boolean shouldPause() { return false; }
}