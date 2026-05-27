package com.bazaarflipper;

import com.google.gson.*;
import com.google.gson.JsonPrimitive;
import java.net.URI;
import java.net.http.*;
import java.util.*;
import java.util.concurrent.*;

public class FlipFetcher {

    private static final String ENDPOINT = "http://127.0.0.1:5000/get_all_flips";

    /** All flip sections, keyed by flip_type category. */
    public static Map<String, List<Map<String, String>>> latestFlipsByType = new LinkedHashMap<>();

    /** Flat list for the HUD — combined, capped to HUD_MAX_ROWS total. */
    public static List<Map<String, String>> latestFlips = new ArrayList<>();

    public static String statusMessage = "Loading flips...";

    /** How many rows the HUD shows per flip type section. */
    private static final int HUD_MAX_ORDER  = 5;
    private static final int HUD_MAX_CRAFT  = 3;
    private static final int HUD_MAX_NPC    = 2;
    private static final int HUD_MAX_SPIKE  = 2;

    private final ScheduledExecutorService scheduler =
            Executors.newSingleThreadScheduledExecutor();

    public void startPolling() {
        scheduler.scheduleAtFixedRate(this::fetchFlips, 0, 60, TimeUnit.SECONDS);
    }

    public void fetchNow() {
        fetchFlips();
    }

    public void fetchFlips() {
        try {
            HttpClient client  = HttpClient.newHttpClient();
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(ENDPOINT))
                    .timeout(java.time.Duration.ofSeconds(10))
                    .GET()
                    .build();

            HttpResponse<String> response =
                    client.send(request, HttpResponse.BodyHandlers.ofString());

            if (response.statusCode() == 200) {
                JsonObject root = JsonParser.parseString(response.body()).getAsJsonObject();

                Map<String, List<Map<String, String>>> byType = new LinkedHashMap<>();
                byType.put("order",    parseSection(root, "order"));
                byType.put("craft",    parseSection(root, "craft"));
                byType.put("npc_sell", parseSection(root, "npc_sell"));
                byType.put("spiking",  parseSection(root, "spiking"));

                latestFlipsByType = byType;
                latestFlips       = buildHudList(byType);
                statusMessage     = "Updated: " + new java.util.Date();
            } else {
                statusMessage = "API Error: " + response.statusCode();
            }

        } catch (Exception e) {
            statusMessage = "Flask offline — start sky.py!";
        }
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    private static List<Map<String, String>> parseSection(JsonObject root, String key) {
        List<Map<String, String>> result = new ArrayList<>();
        if (!root.has(key) || root.get(key).isJsonNull()) return result;
        JsonArray arr = root.getAsJsonArray(key);
        for (JsonElement el : arr) {
            JsonObject obj = el.getAsJsonObject();
            Map<String, String> flip = new LinkedHashMap<>();
            for (Map.Entry<String, JsonElement> entry : obj.entrySet()) {
                JsonElement val = entry.getValue();
                // Safely convert any JSON primitive (string, number, boolean) to String
                // Calling getAsString() on a boolean literal throws an exception in Gson
                String strVal;
                if (val.isJsonNull()) {
                    strVal = "";
                } else if (val.isJsonPrimitive()) {
                    JsonPrimitive prim = val.getAsJsonPrimitive();
                    if (prim.isBoolean()) {
                        strVal = Boolean.toString(prim.getAsBoolean());
                    } else {
                        strVal = prim.getAsString();
                    }
                } else {
                    strVal = val.toString();
                }
                flip.put(entry.getKey(), strVal);
            }
            result.add(flip);
        }
        return result;
    }

    /**
     * Build the flat list the HUD iterates over.
     * Each map keeps a "flip_type" key so HudRenderer can colour-code rows.
     */
    private static List<Map<String, String>> buildHudList(
            Map<String, List<Map<String, String>>> byType) {

        List<Map<String, String>> out = new ArrayList<>();

        addSection(out, byType.get("spiking"),  HUD_MAX_SPIKE);   // 🔥 spikes first
        addSection(out, byType.get("order"),    HUD_MAX_ORDER);
        addSection(out, byType.get("craft"),    HUD_MAX_CRAFT);
        addSection(out, byType.get("npc_sell"), HUD_MAX_NPC);

        return out;
    }

    private static void addSection(List<Map<String, String>> out,
                                   List<Map<String, String>> section,
                                   int limit) {
        if (section == null) return;
        int count = 0;
        for (Map<String, String> flip : section) {
            if (count++ >= limit) break;
            out.add(flip);
        }
    }
}