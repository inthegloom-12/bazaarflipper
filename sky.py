import time
import requests
from collections import deque
from flask import Flask, jsonify

app = Flask(__name__)

# ── CONFIG ────────────────────────────────────────────────────────────────────

HYPIXEL_API_KEY = "api key here"
BAZAAR_URL      = "https://api.hypixel.net/v2/skyblock/bazaar"

# Volume
MIN_WEEKLY_INSTANT_BUY  = 350_000
MIN_WEEKLY_INSTANT_SELL = 100_000
MIN_HOURLY_FILL_RATE    = 50
MIN_BID_DEPTH           = 500

# Price
MIN_ORDER_COST = 300
MAX_ORDER_COST = 5_000_000

# Margin (after tax)
MIN_MARGIN_PERCENT = 4.0
MAX_MARGIN_PERCENT = 50.0

# Craft flip minimum margin
MIN_CRAFT_MARGIN_PERCENT = 5.0

# Scoring weights
W_VOLUME = 0.50
W_MARGIN = 0.30
W_PROFIT = 0.20

TAX_RATE = 0.9875

# Cache
_cache = {"data": None, "ts": 0}
CACHE_TTL = 60

TOP_N = 10

# Spike detection: keep last 20 snapshots per item
SPIKE_HISTORY_LEN = 20
SPIKE_THRESHOLD   = 1.5   # 50% above rolling average = spike
_margin_history: dict[str, deque] = {}

# ── NPC SELL PRICE CACHE ─────────────────────────────────────────────────────
# Populated at runtime from https://api.hypixel.net/resources/skyblock/items
# Re-fetched every NPC_CACHE_TTL seconds (items endpoint rarely changes).
# Format: ITEM_ID -> npc_sell_price (coins NPCs pay you per item)
ITEMS_URL    = "https://api.hypixel.net/resources/skyblock/items"
NPC_CACHE_TTL = 3600  # re-fetch NPC prices once per hour

_npc_cache = {"data": {}, "ts": 0}  # data: {item_id: npc_sell_price}

# ── CRAFT RECIPE TABLE ────────────────────────────────────────────────────────
# Format: ENCHANTED_ID (bazaar product ID) -> {ingredient_bazaar_id: count}
# Standard tier-1 enchanted = 160x raw ingredient.
# Standard tier-2 enchanted = 160x tier-1 enchanted.
# Exceptions noted inline (e.g. Ender Pearl stacks to 16, so only 20 needed).
# Source: Hypixel SkyBlock wiki + in-game recipe book. Update when Hypixel patches.
CRAFT_RECIPES = {
    # ── Farming ──────────────────────────────────────────────────────────────
    "ENCHANTED_WHEAT":              {"WHEAT":                   160},
    "ENCHANTED_BREAD":              {"ENCHANTED_WHEAT":         160},  # 9 wheat→bread, so 160 enc.wheat
    "ENCHANTED_HAY_BLOCK":          {"ENCHANTED_WHEAT":           9},  # 9 enc.wheat → 1 enc.hay bale
    "ENCHANTED_CARROT":             {"CARROT_ITEM":             160},
    "ENCHANTED_POTATO":             {"POTATO_ITEM":             160},
    "ENCHANTED_BAKED_POTATO":       {"ENCHANTED_POTATO":        160},
    "ENCHANTED_SEEDS":              {"SEEDS":                   160},
    "ENCHANTED_MELON":              {"MELON":                   160},
    "ENCHANTED_MELON_BLOCK":        {"ENCHANTED_MELON":         160},
    "ENCHANTED_PUMPKIN":            {"PUMPKIN":                 160},
    "ENCHANTED_CACTUS_GREEN":       {"CACTUS":                  160},
    "ENCHANTED_CACTUS":             {"ENCHANTED_CACTUS_GREEN":  160},
    "ENCHANTED_SUGAR":              {"SUGAR_CANE":              160},
    "ENCHANTED_SUGAR_CANE":         {"ENCHANTED_SUGAR":         160},
    "ENCHANTED_PAPER":              {"ENCHANTED_SUGAR_CANE":    160},  # tier-2
    "ENCHANTED_COCOA":              {"COCOA_BEANS":             160},
    "ENCHANTED_RED_MUSHROOM":       {"RED_MUSHROOM":            160},
    "ENCHANTED_BROWN_MUSHROOM":     {"BROWN_MUSHROOM":          160},
    "ENCHANTED_LILY_PAD":           {"LILY_PAD":                160},
    "ENCHANTED_NETHER_STALK":       {"NETHER_STALK":            160},

    # ── Mob drops ────────────────────────────────────────────────────────────
    "ENCHANTED_FEATHER":            {"FEATHER":                 160},
    "ENCHANTED_LEATHER":            {"LEATHER":                 160},
    "ENCHANTED_RAW_BEEF":           {"RAW_BEEF":                160},
    "ENCHANTED_PORK":               {"PORK":                    160},  # raw porkchop bazaar ID
    "ENCHANTED_CHICKEN":            {"RAW_CHICKEN":             160},
    "ENCHANTED_RABBIT":             {"RABBIT":                  160},
    "ENCHANTED_MUTTON":             {"MUTTON":                  160},
    "ENCHANTED_BONE":               {"BONE":                    160},
    "ENCHANTED_ROTTEN_FLESH":       {"ROTTEN_FLESH":            160},
    "ENCHANTED_SLIME_BALL":         {"SLIMEBALL":               160},
    "ENCHANTED_SLIME_BLOCK":        {"ENCHANTED_SLIME_BALL":    160},
    "ENCHANTED_SPIDER_EYE":         {"SPIDER_EYE":              160},
    "ENCHANTED_STRING":             {"STRING":                  160},
    "ENCHANTED_GUNPOWDER":          {"SULPHUR":                 160},  # bazaar ID for gunpowder
    "ENCHANTED_ENDER_PEARL":        {"ENDER_PEARL":              20},  # stacks to 16, needs only 20
    "ENCHANTED_BLAZE_POWDER":       {"BLAZE_ROD":               160},
    "ENCHANTED_BLAZE_ROD":          {"ENCHANTED_BLAZE_POWDER":  160},
    "ENCHANTED_GHAST_TEAR":         {"GHAST_TEAR":              160},
    "ENCHANTED_MAGMA_CREAM":        {"MAGMA_CREAM":             160},
    "ENCHANTED_INK_SACK":           {"INK_SACK":                160},

    # ── Mining ────────────────────────────────────────────────────────────────
    "ENCHANTED_COBBLESTONE":        {"COBBLESTONE":             160},
    "ENCHANTED_COAL":               {"COAL":                    160},
    "ENCHANTED_COAL_BLOCK":         {"ENCHANTED_COAL":          160},
    "ENCHANTED_IRON_INGOT":         {"IRON_INGOT":              160},
    "ENCHANTED_IRON_BLOCK":         {"ENCHANTED_IRON_INGOT":    160},
    "ENCHANTED_GOLD_INGOT":         {"GOLD_INGOT":              160},
    "ENCHANTED_GOLD_BLOCK":         {"ENCHANTED_GOLD_INGOT":    160},
    "ENCHANTED_DIAMOND":            {"DIAMOND":                 160},
    "ENCHANTED_DIAMOND_BLOCK":      {"ENCHANTED_DIAMOND":       160},
    "ENCHANTED_LAPIS_LAZULI":       {"LAPIS_LAZULI":            160},
    "ENCHANTED_LAPIS_LAZULI_BLOCK": {"ENCHANTED_LAPIS_LAZULI":  160},
    "ENCHANTED_EMERALD":            {"EMERALD":                 160},
    "ENCHANTED_EMERALD_BLOCK":      {"ENCHANTED_EMERALD":       160},
    "ENCHANTED_REDSTONE":           {"REDSTONE":                160},
    "ENCHANTED_REDSTONE_BLOCK":     {"ENCHANTED_REDSTONE":      160},
    "ENCHANTED_QUARTZ":             {"QUARTZ":                  160},
    "ENCHANTED_QUARTZ_BLOCK":       {"ENCHANTED_QUARTZ":        160},
    "ENCHANTED_OBSIDIAN":           {"OBSIDIAN":                160},
    "ENCHANTED_GLOWSTONE_DUST":     {"GLOWSTONE_DUST":          160},
    "ENCHANTED_GLOWSTONE":          {"ENCHANTED_GLOWSTONE_DUST":160},
    "ENCHANTED_GRAVEL":             {"GRAVEL":                  160},
    "ENCHANTED_FLINT":              {"FLINT":                   160},
    "ENCHANTED_SAND":               {"SAND":                    160},
    "ENCHANTED_NETHERRACK":         {"NETHERRACK":              160},
    "ENCHANTED_END_STONE":          {"END_STONE":               160},
    "ENCHANTED_MYCEL":              {"MYCEL":                   160},

    # ── Foraging ─────────────────────────────────────────────────────────────
    "ENCHANTED_OAK_LOG":            {"OAK_LOG":                 160},
    "ENCHANTED_SPRUCE_LOG":         {"SPRUCE_LOG":              160},
    "ENCHANTED_BIRCH_LOG":          {"BIRCH_LOG":               160},
    "ENCHANTED_JUNGLE_LOG":         {"JUNGLE_LOG":              160},
    "ENCHANTED_ACACIA_LOG":         {"ACACIA_LOG":              160},
    "ENCHANTED_DARK_OAK_LOG":       {"DARK_OAK_LOG":            160},

    # ── Fishing ───────────────────────────────────────────────────────────────
    "ENCHANTED_RAW_FISH":           {"RAW_FISH":                160},
    "ENCHANTED_SALMON":             {"RAW_SALMON":              160},
    "ENCHANTED_CLOWNFISH":          {"CLOWN_FISH":              160},
    "ENCHANTED_PUFFERFISH":         {"PUFFERFISH":              160},
    "ENCHANTED_PRISMARINE_SHARD":   {"PRISMARINE_SHARD":        160},
    "ENCHANTED_PRISMARINE_CRYSTALS":{"PRISMARINE_CRYSTALS":     160},
    "ENCHANTED_CLAY":               {"CLAY_BALL":               160},
    "ENCHANTED_LILY_PAD":           {"LILY_PAD":                160},
    "ENCHANTED_INK_SACK":           {"INK_SACK":                160},
    "ENCHANTED_SPONGE":             {"SPONGE":                  160},

    # ── Winter / Other ────────────────────────────────────────────────────────
    "ENCHANTED_ICE":                {"ICE":                     160},
    "ENCHANTED_PACKED_ICE":         {"ENCHANTED_ICE":           160},
    "ENCHANTED_SNOW_BLOCK":         {"SNOW_BALL":               160},
}

# ── DATA FETCH ────────────────────────────────────────────────────────────────

def fetch_bazaar_data():
    now = time.time()
    if _cache["data"] and (now - _cache["ts"]) < CACHE_TTL:
        return _cache["data"]

    try:
        response = requests.get(
            BAZAAR_URL,
            headers={"API-Key": HYPIXEL_API_KEY},
            timeout=10
        )
        if response.status_code == 200:
            data = response.json().get("products", {})
            _cache["data"] = data
            _cache["ts"]   = now
            return data
        else:
            print(f"[BazaarFlipper] API error: {response.status_code}")
            return _cache["data"]
    except Exception as e:
        print(f"[BazaarFlipper] Connection error: {e}")
        return _cache["data"]


def fetch_npc_prices() -> dict:
    """
    Fetch NPC sell prices from the Hypixel items API.
    Returns a dict of {item_id: npc_sell_price} for every item that has one.
    Cached for NPC_CACHE_TTL seconds — the items endpoint changes rarely.
    """
    now = time.time()
    if _npc_cache["data"] and (now - _npc_cache["ts"]) < NPC_CACHE_TTL:
        return _npc_cache["data"]

    try:
        response = requests.get(ITEMS_URL, timeout=15)
        if response.status_code == 200:
            items = response.json().get("items", [])
            prices = {}
            for item in items:
                npc_price = item.get("npc_sell_price")
                if npc_price is not None and npc_price > 0:
                    prices[item["id"]] = npc_price
            _npc_cache["data"] = prices
            _npc_cache["ts"]   = now
            print(f"[BazaarFlipper] Loaded NPC prices for {len(prices)} items")
            return prices
        else:
            print(f"[BazaarFlipper] Items API error: {response.status_code}")
            return _npc_cache["data"]
    except Exception as e:
        print(f"[BazaarFlipper] Items API connection error: {e}")
        return _npc_cache["data"]

# ── HELPERS ───────────────────────────────────────────────────────────────────

def get_instant_sell_price(data: dict, item_id: str) -> float | None:
    """Best price you can instant-sell INTO (top buy order)."""
    product = data.get(item_id)
    if not product:
        return None
    buy_summary = product.get("buy_summary", [])
    if not buy_summary:
        return None
    return buy_summary[0]["pricePerUnit"]

def get_buy_order_price(data: dict, item_id: str) -> float | None:
    """Best price available on sell offers (top ask — what you'd match a buy order against)."""
    product = data.get(item_id)
    if not product:
        return None
    sell_summary = product.get("sell_summary", [])
    if not sell_summary:
        return None
    return sell_summary[0]["pricePerUnit"]

def detect_spike(item_id: str, current_margin: float) -> bool:
    history = _margin_history.get(item_id)
    if history is None or len(history) < 5:
        return False
    avg = sum(history) / len(history)
    return avg > 0 and current_margin > avg * SPIKE_THRESHOLD

def record_margin(item_id: str, margin: float):
    if item_id not in _margin_history:
        _margin_history[item_id] = deque(maxlen=SPIKE_HISTORY_LEN)
    _margin_history[item_id].append(margin)

# ── MARGIN HISTORY: record every item every poll for spike detection ────────────

def record_all_margins(data: dict):
    """
    Walk every bazaar item and record its current buy-order/sell-order margin
    into the spike history deque. Called every poll before any analysis so
    detect_spike() has history for every item, not just top-N filtered results.
    """
    for raw_name, details in data.items():
        sell_summary = details.get("sell_summary", [])
        buy_summary  = details.get("buy_summary",  [])
        if not sell_summary or not buy_summary:
            continue
        buy_price  = sell_summary[0]["pricePerUnit"] - 0.1
        sell_price = buy_summary[0]["pricePerUnit"]  + 0.1
        margin     = sell_price * TAX_RATE - buy_price
        if margin > 0:
            record_margin(raw_name, margin)


# ── FLIP ANALYSIS: STANDARD ORDER ────────────────────────────────────────────

def predict_top_flips(data, top_n=TOP_N):
    if not data:
        return []

    results = []

    for raw_name, details in data.items():
        quick_status = details.get("quick_status", {})
        sell_summary = details.get("sell_summary", [])
        buy_summary  = details.get("buy_summary",  [])

        if not quick_status or len(sell_summary) < 2 or len(buy_summary) < 2:
            continue

        ib_weekly = quick_status.get("sellMovingWeek", 0)
        is_weekly = quick_status.get("buyMovingWeek",  0)

        if ib_weekly < MIN_WEEKLY_INSTANT_BUY:
            continue
        if is_weekly < MIN_WEEKLY_INSTANT_SELL:
            continue

        hourly_fill = is_weekly / (7 * 24)
        if hourly_fill < MIN_HOURLY_FILL_RATE:
            continue

        # Buy order: undercut the lowest ask by 0.1 to get to the front of the queue
        buy_price  = sell_summary[0]["pricePerUnit"] - 0.1
        # Sell order: overcut the highest bid by 0.1 to get to the front of the queue
        sell_price = buy_summary[0]["pricePerUnit"] + 0.1

        if buy_price < MIN_ORDER_COST or buy_price > MAX_ORDER_COST:
            continue

        bid_depth = sum(o.get("amount", 0) for o in sell_summary[:3])
        if bid_depth < MIN_BID_DEPTH:
            continue

        # Tax only applies on the sell side (1.25% fee)
        revenue    = sell_price * TAX_RATE
        margin     = revenue - buy_price
        if margin <= 0:
            continue

        margin_pct = (margin / buy_price) * 100
        if margin_pct < MIN_MARGIN_PERCENT or margin_pct > MAX_MARGIN_PERCENT:
            continue

        # Confirm the second-best orders also show a healthy spread
        second_sell = (buy_summary[1]["pricePerUnit"] + 0.1) * TAX_RATE
        second_margin = second_sell - (sell_summary[1]["pricePerUnit"] - 0.1)
        if second_margin < margin * 0.5:
            continue

        spiking = detect_spike(raw_name, margin)
        record_margin(raw_name, margin)

        volume_score = min(ib_weekly / 1_000_000, 1.0)
        margin_score = min(margin_pct / 50.0,     1.0)
        profit_score = min(margin    / 50_000,    1.0)

        combined_score = (
            volume_score * W_VOLUME +
            margin_score * W_MARGIN +
            profit_score * W_PROFIT
        )

        profit_velocity = margin * ib_weekly

        results.append({
            "item":           raw_name,
            "buy_price":      buy_price,
            "sell_price":     sell_price,
            "margin":         margin,
            "margin_pct":     margin_pct,
            "ib_weekly":      ib_weekly,
            "is_weekly":      is_weekly,
            "hourly_fill":    hourly_fill,
            "bid_depth":      bid_depth,
            "profit_velocity":profit_velocity,
            "score":          combined_score,
            "spiking":        spiking,
        })

    results.sort(key=lambda x: x["score"], reverse=True)

    formatted = []
    for f in results[:top_n]:
        formatted.append({
            "flip_type":                  "ORDER",
            "item":                       f["item"].replace("_", " ").title(),
            "buy_price":                  f"{f['buy_price']:,.1f}",
            "sell_price":                 f"{f['sell_price']:,.1f}",
            "margin_per_item":            f"{f['margin']:,.1f}",
            "margin_percent":             f"{f['margin_pct']:.2f}",
            "weekly_instant_buy_volume":  f"{f['ib_weekly']:,}",
            "weekly_instant_sell_volume": f"{f['is_weekly']:,}",
            "hourly_fill_rate":           f"{f['hourly_fill']:,.0f}/hr",
            "bid_depth_top3":             f"{f['bid_depth']:,}",
            "est_weekly_profit_pool":     f"{int(f['profit_velocity']):,}",
            "score":                      f"{f['score']:.3f}",
            "spiking":                    f["spiking"],
        })

    return formatted


# ── FLIP ANALYSIS: CRAFT FLIPS ────────────────────────────────────────────────

def predict_craft_flips(data, top_n=TOP_N):
    """
    Buy ingredients via buy orders, craft into enchanted form, instant-sell.
    Profit = (enchanted instant-sell price * TAX_RATE) - sum(ingredient buy-order price * count)
    """
    if not data:
        return []

    results = []

    for enchanted_id, recipe in CRAFT_RECIPES.items():
        enchanted_product = data.get(enchanted_id)
        if not enchanted_product:
            continue

        # Use sell_summary (lowest active sell offer) for the enchanted item's
        # realistic market price. buy_summary[0] is the highest buy bid and is
        # routinely manipulated by bots placing fake high orders, which produces
        # absurd fake margins. The sell_summary ask is the real tradeable price.
        sell_summary_enc = enchanted_product.get("sell_summary", [])
        if not sell_summary_enc:
            continue

        # Average the top 3 sell offers to smooth out lone outlier listings
        sample_enc = sell_summary_enc[:min(3, len(sell_summary_enc))]
        enchanted_sell_price = sum(o["pricePerUnit"] for o in sample_enc) / len(sample_enc)
        if enchanted_sell_price <= 0:
            continue

        # Calculate total input cost using live buy-order prices
        total_input_cost = 0.0
        valid = True
        ingredient_breakdown = []

        for ingredient_id, count in recipe.items():
            # Cost basis: use the median of the top-3 sell offers (asks) to avoid
            # being fooled by a single artificially-low outlier listing.
            # Falls back to the top bid if sell_summary has fewer than 3 entries.
            product = data.get(ingredient_id)
            if not product:
                valid = False
                break
            # Use buy_summary (top bids) for ingredient cost — this is what
            # buyers are willing to pay, giving a realistic market floor price.
            # sell_summary is full of bot/junk listings at near-zero prices.
            buy_offers = product.get("buy_summary", [])
            if not buy_offers:
                valid = False
                break
            sample = buy_offers[:min(3, len(buy_offers))]
            ing_price = sum(o["pricePerUnit"] for o in sample) / len(sample)
            if ing_price is None or ing_price <= 0:
                valid = False
                break
            cost = ing_price * count
            total_input_cost += cost
            ingredient_breakdown.append(f"{count}x {ingredient_id.replace('_', ' ').title()} @ {ing_price:,.1f}")

        if not valid or total_input_cost <= 0:
            continue

        # Sanity check: ingredient cost should be at least 10% of enchanted sell price.
        # If not, the sell_summary data for an ingredient is likely stale/junk.
        if total_input_cost < enchanted_sell_price * 0.1:
            continue

        revenue    = enchanted_sell_price * TAX_RATE
        margin     = revenue - total_input_cost
        if margin <= 0:
            continue

        margin_pct = (margin / total_input_cost) * 100
        if margin_pct < MIN_CRAFT_MARGIN_PERCENT:
            continue

        # Volume of the enchanted item as proxy for flip frequency
        qs = enchanted_product.get("quick_status", {})
        ib_weekly = qs.get("sellMovingWeek", 0)
        weekly_profit = margin * max(ib_weekly, 1)

        results.append({
            "enchanted_id":   enchanted_id,
            "total_input_cost": total_input_cost,
            "sell_price":     enchanted_sell_price,
            "margin":         margin,
            "margin_pct":     margin_pct,
            "ib_weekly":      ib_weekly,
            "weekly_profit":  weekly_profit,
            "ingredients":    "; ".join(ingredient_breakdown),
        })

    results.sort(key=lambda x: x["margin_pct"], reverse=True)

    formatted = []
    for f in results[:top_n]:
        formatted.append({
            "flip_type":              "CRAFT",
            "item":                   f["enchanted_id"].replace("_", " ").title(),
            "buy_price":              f"{f['total_input_cost']:,.1f}",
            "margin_per_item":        f"{f['margin']:,.1f}",
            "margin_percent":         f"{f['margin_pct']:.2f}",
            "sell_price":             f"{f['sell_price']:,.1f}",
            "ingredients":            f["ingredients"],
            "weekly_instant_buy_volume": f"{f['ib_weekly']:,}",
            "est_weekly_profit_pool": f"{int(f['weekly_profit']):,}",
            "spiking":                False,
        })

    return formatted


# ── FLIP ANALYSIS: NPC SELL FLIPS ────────────────────────────────────────────

def predict_npc_sell_flips(data, top_n=TOP_N):
    """
    Buy from bazaar (instant-buy from sell offers), sell to NPC at fixed price.
    Profit when bazaar ask < NPC sell price. Daily cap: 640 items per item.
    NPC prices fetched live from the Hypixel items API and cached for 1 hour.
    """
    if not data:
        return []

    npc_prices = fetch_npc_prices()
    if not npc_prices:
        return []

    results = []

    for item_id, npc_sell_price in npc_prices.items():
        bazaar_buy = get_buy_order_price(data, item_id)
        if bazaar_buy is None:
            continue

        margin = npc_sell_price - bazaar_buy
        if margin <= 0:
            continue

        margin_pct   = (margin / bazaar_buy) * 100
        daily_profit = margin * 640

        results.append({
            "item_id":        item_id,
            "npc_sell_price": npc_sell_price,
            "bazaar_buy":     bazaar_buy,
            "margin":         margin,
            "margin_pct":     margin_pct,
            "daily_profit":   daily_profit,
        })

    results.sort(key=lambda x: x["daily_profit"], reverse=True)

    formatted = []
    for f in results[:top_n]:
        formatted.append({
            "flip_type":          "NPC_SELL",
            "item":               f["item_id"].replace("_", " ").title(),
            "buy_price":          f"{f['bazaar_buy']:,.1f}",
            "npc_sell_price":     f"{f['npc_sell_price']:,.1f}",
            "margin_per_item":    f"{f['margin']:,.1f}",
            "margin_percent":     f"{f['margin_pct']:.2f}",
            "est_daily_profit":   f"{int(f['daily_profit']):,}",
            "spiking":            False,
        })

    return formatted



# ── SPIKE DETECTION ───────────────────────────────────────────────────────────

def get_spiking_items(data, top_n=TOP_N):
    """
    Return items whose current margin is 50%+ above their rolling average.
    Call after predict_top_flips() so the history is populated.
    """
    if not data:
        return []

    spiking = []

    for raw_name, details in data.items():
        sell_summary = details.get("sell_summary", [])
        buy_summary  = details.get("buy_summary",  [])

        if len(sell_summary) < 1 or len(buy_summary) < 1:
            continue

        # Same buy order / sell order model as predict_top_flips
        buy_price  = sell_summary[0]["pricePerUnit"] - 0.1
        sell_price = buy_summary[0]["pricePerUnit"] + 0.1
        revenue    = sell_price * TAX_RATE
        margin     = revenue - buy_price

        if margin <= 0:
            continue

        if detect_spike(raw_name, margin):
            history = _margin_history.get(raw_name, deque())
            avg     = sum(history) / len(history) if history else 0
            qs      = details.get("quick_status", {})
            spiking.append({
                "item":             raw_name.replace("_", " ").title(),
                "buy_price":        f"{buy_price:,.1f}",
                "sell_price":       f"{sell_price:,.1f}",
                "margin_per_item":  f"{margin:,.1f}",
                "avg_margin":       f"{avg:,.1f}",
                "spike_ratio":      f"{(margin / avg):.2f}x" if avg > 0 else "N/A",
                "weekly_volume":    f"{qs.get('sellMovingWeek', 0):,}",
                "flip_type":        "SPIKE",
                "spiking":          True,
            })

    spiking.sort(key=lambda x: float(x["spike_ratio"].replace("x", "")) if x["spike_ratio"] != "N/A" else 0, reverse=True)
    return spiking[:top_n]


# ── ROUTES ────────────────────────────────────────────────────────────────────

@app.route("/debug_craft")
def debug_craft():
    """
    Returns raw ingredient prices for all recipes so you can verify costs.
    Example: /debug_craft?item=ENCHANTED_WHEAT
    """
    data = fetch_bazaar_data()
    if not data:
        return jsonify({"error": "no data"}), 500

    from flask import request as freq
    target = freq.args.get("item", "").upper()

    out = {}
    for enchanted_id, recipe in CRAFT_RECIPES.items():
        if target and enchanted_id != target:
            continue
        row = {"recipe": {}, "enchanted_sell_summary_top3": []}
        enc = data.get(enchanted_id, {})
        row["enchanted_buy_summary_top1"] = enc.get("buy_summary", [{}])[0].get("pricePerUnit", "N/A")
        for ing_id, count in recipe.items():
            prod = data.get(ing_id, {})
            offers = prod.get("sell_summary", [])[:3]
            row["recipe"][ing_id] = {
                "count": count,
                "sell_summary_top3_prices": [o["pricePerUnit"] for o in offers],
                "computed_total": sum(o["pricePerUnit"] for o in offers) / max(len(offers), 1) * count
            }
        out[enchanted_id] = row

    return jsonify(out)


@app.route("/get_flip")
def get_flip():
    data = fetch_bazaar_data()
    if not data:
        return jsonify({"error": "Failed to fetch data from Hypixel API"}), 500
    return jsonify(predict_top_flips(data))


@app.route("/get_craft_flips")
def get_craft_flips():
    data = fetch_bazaar_data()
    if not data:
        return jsonify({"error": "Failed to fetch data from Hypixel API"}), 500
    return jsonify(predict_craft_flips(data))


@app.route("/get_npc_sell_flips")
def get_npc_sell_flips():
    data = fetch_bazaar_data()
    if not data:
        return jsonify({"error": "Failed to fetch data from Hypixel API"}), 500
    return jsonify(predict_npc_sell_flips(data))



@app.route("/get_spiking")
def get_spiking():
    data = fetch_bazaar_data()
    if not data:
        return jsonify({"error": "Failed to fetch data from Hypixel API"}), 500
    # Run standard flips first to populate spike history
    predict_top_flips(data)
    return jsonify(get_spiking_items(data))


@app.route("/get_all_flips")
def get_all_flips():
    """Single endpoint that returns all flip types merged and sorted by score."""
    data = fetch_bazaar_data()
    if not data:
        return jsonify({"error": "Failed to fetch data from Hypixel API"}), 500

    record_all_margins(data)  # populate spike history for every item first
    order_flips   = predict_top_flips(data, top_n=5)
    craft_flips   = predict_craft_flips(data, top_n=5)
    npc_flips     = predict_npc_sell_flips(data, top_n=3)
    spike_flips   = get_spiking_items(data, top_n=3)

    return jsonify({
        "order":       order_flips,
        "craft":       craft_flips,
        "npc_sell":    npc_flips,
        "spiking":     spike_flips,
    })


@app.route("/get_all_positive_margins")
def get_all_positive_margins():
    """
    Returns every item with a positive margin (buy order in, sell order out).
    No top-N cap — used by the full browser GUI.
    Sorted by margin_percent descending.
    """
    data = fetch_bazaar_data()
    if not data:
        return jsonify({"error": "Failed to fetch data from Hypixel API"}), 500

    results = []

    for raw_name, details in data.items():
        sell_summary = details.get("sell_summary", [])
        buy_summary  = details.get("buy_summary",  [])
        quick_status = details.get("quick_status", {})

        if len(sell_summary) < 1 or len(buy_summary) < 1:
            continue

        buy_price  = sell_summary[0]["pricePerUnit"] - 0.1
        sell_price = buy_summary[0]["pricePerUnit"]  + 0.1
        revenue    = sell_price * TAX_RATE
        margin     = revenue - buy_price

        if margin <= 0:
            continue

        margin_pct   = (margin / buy_price) * 100
        ib_weekly    = quick_status.get("sellMovingWeek", 0)
        hourly_fill  = quick_status.get("buyMovingWeek", 0) / (7 * 24)

        results.append({
            "item":            raw_name.replace("_", " ").title(),
            "buy_price":       f"{buy_price:,.1f}",
            "sell_price":      f"{sell_price:,.1f}",
            "margin_per_item": f"{margin:,.1f}",
            "margin_percent":  f"{margin_pct:.2f}",
            "weekly_volume":   f"{ib_weekly:,}",
            "hourly_fill":     f"{hourly_fill:,.0f}/hr",
            "margin_raw":      margin,
            "margin_pct_raw":  margin_pct,
        })

    results.sort(key=lambda x: x["margin_pct_raw"], reverse=True)

    # Strip internal sort keys before sending
    for r in results:
        del r["margin_raw"]
        del r["margin_pct_raw"]

    return jsonify(results)


@app.route("/status")
def status():
    age = int(time.time() - _cache["ts"]) if _cache["ts"] else None
    npc_age = int(time.time() - _npc_cache["ts"]) if _npc_cache["ts"] else None
    return jsonify({
        "cached":            _cache["data"] is not None,
        "cache_age_s":       age,
        "cache_ttl_s":       CACHE_TTL,
        "npc_prices_loaded": len(_npc_cache["data"]),
        "npc_cache_age_s":   npc_age,
        "npc_cache_ttl_s":   NPC_CACHE_TTL,
        "tracked_items_for_spikes": len(_margin_history),
    })


# ── BACKGROUND MARGIN RECORDER ───────────────────────────────────────────────

def _background_margin_recorder():
    """
    Runs every 60 s in a daemon thread. Records margins for every bazaar item
    so spike detection has history from the moment the server starts, independent
    of client polling. Spikes require 5 snapshots minimum (~5 min after startup).
    """
    import threading
    def loop():
        while True:
            try:
                data = fetch_bazaar_data()
                if data:
                    record_all_margins(data)
                    print(f"[BazaarFlipper] Recorded margins for {len(data)} items "
                          f"({sum(1 for h in _margin_history.values() if len(h) >= 5)} spike-ready)")
            except Exception as e:
                print(f"[BazaarFlipper] Background recorder error: {e}")
            time.sleep(60)
    t = threading.Thread(target=loop, daemon=True)
    t.start()


# ── MAIN ──────────────────────────────────────────────────────────────────────

if __name__ == "__main__":
    _background_margin_recorder()
    app.run(debug=True, port=5000)
