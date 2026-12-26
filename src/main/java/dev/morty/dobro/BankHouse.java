package dev.morty.dobro;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.entity.Villager;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.util.*;

/** Банк «Козёл и сыновья» между жизнью и казино: карты, банкомат, кредиты и биржа. */
final class BankHouse {
    private final PvzGame g;
    private final World w;
    private final Random R = new Random();
    final Set<UUID> cards = new HashSet<>();
    private final Map<UUID, int[]> today = new HashMap<>();          // {день, снято, положено}
    final Asset koz = new Asset("koz", "Козлокоин", Material.GOAT_HORN, 100, 5e6), wb = new Asset("wb", "Акция Вайлдбериз", Material.PURPLE_SHULKER_BOX, 250, 5e7);
    private final Asset[] all = {koz, wb};
    private final Map<UUID, Object> byEntity = new HashMap<>();
    private long nextStep;
    static final int STEP = 200, BARS = 30;

    static final class Asset {
        final String id, name; final Material icon; final double liquidity;
        double price;
        final ArrayDeque<Double> history = new ArrayDeque<>();
        final Map<UUID, Integer> held = new HashMap<>();
        final Map<UUID, Long> spent = new HashMap<>();
        final List<BlockDisplay> bars = new ArrayList<>();
        TextDisplay title; double chartX, news;
        Asset(String id, String name, Material icon, double price, double liquidity) { this.id = id; this.name = name; this.icon = icon; this.price = price; this.liquidity = liquidity; }
        /** Своя же сделка двигает цену: крупная заявка исполняется по уже сдвинутой, поэтому разогнать и продать самому себе не выйдет. */
        double impact(double value) { return Math.min(0.3, value / liquidity); }
        long cost(long q) { return (long) Math.ceil(q * price * (1 + impact(q * price)) * 1.01); }
        long proceeds(long q) { return (long) Math.floor(q * price * (1 - impact(q * price)) * 0.99); }
        int affordable(long money) {
            int lo = 0, hi = (int) Math.min(1_000_000_000L, (long) (money / price) + 1);
            while (lo < hi) { int m = (int) (((long) lo + hi + 1) / 2); if (cost(m) <= money) lo = m; else hi = m - 1; }
            return lo;
        }
        double change() { return history.size() < 2 ? 0 : (price / history.peekFirst() - 1) * 100; }
    }

    BankHouse(PvzGame g) { this.g = g; this.w = g.w; }

    // ---------------- сохранение ----------------
    void load(YamlConfiguration y) {
        for (String s : y.getStringList("cards")) try { cards.add(UUID.fromString(s)); } catch (Exception ignored) { }
        if (y.isConfigurationSection("atm")) for (String k : y.getConfigurationSection("atm").getKeys(false)) try {
            List<Integer> l = y.getIntegerList("atm." + k);
            today.put(UUID.fromString(k), new int[]{l.get(0), l.get(1), l.get(2)});
        } catch (Exception ignored) { }
        for (Asset a : all) {
            String p = "market." + a.id + ".";
            a.price = y.getDouble(p + "price", a.price);
            for (double d : y.getDoubleList(p + "history")) a.history.add(d);
            if (a.history.isEmpty()) a.history.add(a.price);
            if (y.isConfigurationSection(p + "held")) for (String k : y.getConfigurationSection(p + "held").getKeys(false)) try {
                a.held.put(UUID.fromString(k), y.getInt(p + "held." + k));
                a.spent.put(UUID.fromString(k), y.getLong(p + "spent." + k));
            } catch (Exception ignored) { }
        }
    }
    void save(YamlConfiguration y) {
        y.set("cards", cards.stream().map(UUID::toString).toList());
        for (var e : today.entrySet()) y.set("atm." + e.getKey(), Arrays.stream(e.getValue()).boxed().toList());
        for (Asset a : all) {
            String p = "market." + a.id + ".";
            y.set(p + "price", a.price);
            y.set(p + "history", new ArrayList<>(a.history));
            for (var e : a.held.entrySet()) if (e.getValue() > 0) { y.set(p + "held." + e.getKey(), e.getValue()); y.set(p + "spent." + e.getKey(), a.spent.getOrDefault(e.getKey(), 0L)); }
        }
    }
    void reset() {
        cards.clear(); today.clear();
        koz.price = 100; wb.price = 250;
        for (Asset a : all) { a.held.clear(); a.spent.clear(); a.history.clear(); a.history.add(a.price); draw(a); }
    }

    // ---------------- обстановка ----------------
    void build() {
        sign(new Location(w, (PvzBuild.BX0 + PvzBuild.BX1) / 2.0 + 0.2, PvzBuild.Y + 3.7, PvzBuild.CZ1 + 1.04, 0, 0),
                Component.text("БАНК «КОЗЁЛ И СЫНОВЬЯ»\n", NamedTextColor.GOLD).decorate(TextDecoration.BOLD).append(Component.text("ваши деньги нам нужнее", NamedTextColor.WHITE).decoration(TextDecoration.BOLD, false)), 1.7f)
                .setBackgroundColor(Color.fromARGB(255, 20, 60, 35));
        // банкомат на фасаде, у входа
        Location at = new Location(w, PvzBuild.BX1 - 2.5, PvzBuild.Y, PvzBuild.CZ1 + 1.0, 0, 0);
        box(at, Material.IRON_BLOCK, -0.5, 0, 0.0, 0.5, 1.9, 0.28);
        box(at, Material.GREEN_CONCRETE, -0.5, 1.9, 0.0, 0.5, 2.15, 0.34);
        box(at, Material.BLACK_CONCRETE, -0.4, 1.15, 0.28, 0.4, 1.75, 0.3);
        box(at, Material.GRAY_CONCRETE, -0.4, 0.9, 0.28, 0.4, 1.05, 0.45);
        box(at, Material.BLACK_CONCRETE, -0.3, 0.55, 0.28, 0.3, 0.62, 0.3);
        sign(at.clone().add(0, 1.93, 0.35), Component.text("БАНКОМАТ", NamedTextColor.WHITE).decorate(TextDecoration.BOLD), 0.65f);
        sign(at.clone().add(0, 1.27, 0.31), Component.text("ПКМ: снять\nили положить", NamedTextColor.GREEN), 0.48f);
        Interaction hit = w.spawn(at.clone().add(0, 0, -0.2), Interaction.class, i -> { i.setPersistent(false); i.setInteractionWidth(1.2f); i.setInteractionHeight(2.2f); i.setResponsive(true); i.addScoreboardTag("pvz"); });
        g.statics.add(hit);
        byEntity.put(hit.getUniqueId(), "atm");
        clerk(PvzBuild.BX0 + 2.5, Villager.Profession.LIBRARIAN, Villager.Type.SNOW, "Карты", "открыть за " + cardPrice() + " (ПКМ)", "card");
        clerk(PvzBuild.BX0 + 5.5, Villager.Profession.CARTOGRAPHER, Villager.Type.SAVANNA, "Кредиты", "казино слева от выхода (ПКМ)", "loan");
        clerk(PvzBuild.BX0 + 8.5, Villager.Profession.WEAPONSMITH, Villager.Type.TAIGA, "Брокер", "козлокоин и акции (ПКМ)", "trade");
        // биржевые табло на задней стене
        for (int k = 0; k < 2; k++) {
            Asset a = all[k];
            a.chartX = PvzBuild.BX0 + 1.3 + 4.4 * k;
            box(chartAt(a), Material.BLACK_CONCRETE, -0.08, -0.08, 0, 0.13 * BARS + 0.08, 1.72, 0.03);
            a.bars.clear();
            for (int i = 0; i < BARS; i++) a.bars.add(box(chartAt(a), Material.LIME_CONCRETE, 0.13 * i, 0, 0.03, 0.13 * i + 0.11, 0.05, 0.06));
            a.title = sign(chartAt(a).add(0.13 * BARS / 2, 1.38, 0.07), Component.empty(), 0.9f);
            draw(a);
        }
    }
    private Location chartAt(Asset a) { return new Location(w, a.chartX, PvzBuild.Y + 3.05, PvzBuild.BZ0 + 1.01, 0, 0); }
    private void clerk(double x, Villager.Profession prof, Villager.Type type, String name, String sub, String role) {
        Villager v = g.npc(new Location(w, x, PvzBuild.Y, PvzBuild.BZ0 + 2.5, 0, 0), prof, type, "pvz_bank");
        g.statics.add(v);
        g.statics.add(g.label(v, Component.text(name + "\n", NamedTextColor.GOLD).decorate(TextDecoration.BOLD).append(Component.text(sub, NamedTextColor.GRAY).decoration(TextDecoration.BOLD, false)), 0.55f));
        byEntity.put(v.getUniqueId(), role);
    }
    private TextDisplay sign(Location l, Component c, float s) {
        TextDisplay t = w.spawn(l, TextDisplay.class, d -> {
            d.setPersistent(false); d.setBillboard(Display.Billboard.FIXED); d.addScoreboardTag("pvz"); d.setBrightness(new Display.Brightness(15, 15)); d.text(c); d.setLineWidth(400); d.setBackgroundColor(Color.fromARGB(0, 0, 0, 0));
            d.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(), new Vector3f(s, s, s), new AxisAngle4f()));
        });
        g.statics.add(t);
        return t;
    }
    private BlockDisplay box(Location at, Material m, double x0, double y0, double z0, double x1, double y1, double z1) {
        BlockDisplay d = w.spawn(at, BlockDisplay.class, e -> { e.setPersistent(false); e.addScoreboardTag("pvz"); e.setBlock(m.createBlockData()); e.setBrightness(new Display.Brightness(14, 14)); });
        shape(d, x0, y0, z0, x1, y1, z1);
        g.statics.add(d);
        return d;
    }
    private static void shape(BlockDisplay d, double x0, double y0, double z0, double x1, double y1, double z1) {
        d.setInterpolationDelay(0);
        d.setInterpolationDuration(8);
        d.setTransformation(new Transformation(new Vector3f((float) x0, (float) y0, (float) z0), new AxisAngle4f(), new Vector3f((float) (x1 - x0), (float) (y1 - y0), (float) (z1 - z0)), new AxisAngle4f()));
    }
    private void draw(Asset a) {
        if (a.title == null) return;
        List<Double> h = new ArrayList<>(a.history);
        double lo = Collections.min(h), hi = Collections.max(h);
        for (int i = 0; i < BARS; i++) {
            int j = i - (BARS - h.size());
            boolean on = j >= 0;
            double v = on ? h.get(j) : lo, y = on ? 0.06 + 1.2 * (hi - lo < 1e-9 ? 0.5 : (v - lo) / (hi - lo)) : 0.01;
            BlockDisplay d = a.bars.get(i);
            d.setBlock((on && j > 0 && v < h.get(j - 1) ? Material.RED_CONCRETE : Material.LIME_CONCRETE).createBlockData());
            shape(d, 0.13 * i, 0, 0.03, 0.13 * i + 0.11, y, 0.06);
        }
        double c = a.change();
        a.title.text(Component.text((a == koz ? "КОЗЛОКОИН " : "ВАЙЛДБЕРИЗ ") + fmt(a.price) + " ", NamedTextColor.WHITE).decorate(TextDecoration.BOLD)
                .append(Component.text((c >= 0 ? "▲ +" : "▼ ") + fmt(c) + "%", c >= 0 ? NamedTextColor.GREEN : NamedTextColor.RED)));
    }
    static String fmt(double v) { return String.format(Locale.ROOT, "%.1f", v); }

    // ---------------- биржа живёт ----------------
    void tick(long now) {
        if (now < nextStep) return;
        nextStep = now + STEP;
        // козлокоин: чистая шиза, иногда рывок
        double jump = 0;
        if (R.nextDouble() < 0.02) {
            boolean up = R.nextBoolean();
            jump = up ? 0.2 + R.nextDouble() * 0.4 : -0.2 - R.nextDouble() * 0.3;
            String[] why = up ? new String[]{"козёл чихнул в сторону севера", "козёл завёл телеграм-канал", "кто-то купил на всю пенсию"} : new String[]{"козёл съел приватный ключ", "основатель улетел отдыхать навсегда", "козёл посмотрел на график и ушёл"};
            g.broadcast(Component.text("[БИРЖА] Козлокоин " + (up ? "+" : "") + Math.round(jump * 100) + "%: " + why[R.nextInt(why.length)], up ? NamedTextColor.GREEN : NamedTextColor.RED));
        }
        move(koz, 0.05 * R.nextGaussian() + 0.01 * Math.log(100 / koz.price) + Math.log(1 + jump));
        // акция тянется к рейтингу ПВЗ: 5.0 звёзд — около 300, 1.0 — около 60
        move(wb, 0.012 * R.nextGaussian() + 0.03 * Math.log(60 * g.ratingNow() / wb.price));
    }
    private void move(Asset a, double logret) {
        a.price = Math.max(1, Math.min(100_000, a.price * Math.exp(logret + a.news)));
        a.news = 0;
        a.history.add(a.price);
        while (a.history.size() > BARS) a.history.removeFirst();
        draw(a);
    }
    /** Новость из игры: ударит по цене на ближайшем шаге. */
    void news(Asset a, double pct, String why) {
        a.news += Math.log(1 + pct);
        g.broadcast(Component.text("[БИРЖА] " + a.name + " " + (pct > 0 ? "+" : "") + Math.round(pct * 100) + "%: " + why, pct > 0 ? NamedTextColor.GREEN : NamedTextColor.RED));
    }

    // ---------------- меню ----------------
    static final class BankHolder implements InventoryHolder { Inventory inv; String kind; @Override public Inventory getInventory() { return inv; } }
    private int cardPrice() { return g.pl.cfg().getInt("pvz.card-price", 25); }
    private int outMax() { return g.pl.cfg().getInt("pvz.atm-withdraw-per-day", 64); }
    private int inMax() { return g.pl.cfg().getInt("pvz.atm-deposit-per-day", 128); }
    private int[] used(Player p) { int[] t = today.computeIfAbsent(p.getUniqueId(), u -> new int[]{g.dayNow(), 0, 0}); if (t[0] != g.dayNow()) { t[0] = g.dayNow(); t[1] = t[2] = 0; } return t; }
    boolean click(Player p, Entity e) {
        Object role = byEntity.get(e.getUniqueId());
        if (role == null) return false;
        if (role.equals("loan")) { g.openLoan(p, true); return true; }
        boolean card = cards.contains(p.getUniqueId());
        if (!card && !role.equals("card")) {
            p.sendActionBar(Component.text(role.equals("atm") ? "«Вставьте карту». Карты открывают внутри, " + cardPrice() + " изумрудов" : "«Без карты не торгую». Карты в соседнем окне", NamedTextColor.RED));
            p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 1f, 0.8f);
            return true;
        }
        BankHolder h = new BankHolder();
        h.kind = role.equals("trade") ? "trade" : card ? "atm" : "card";
        h.inv = Bukkit.createInventory(h, h.kind.equals("trade") ? 54 : 27, Component.text(h.kind.equals("trade") ? "Биржа" : h.kind.equals("atm") ? "Банкомат" : "Открыть карту"));
        fill(p, h);
        p.openInventory(h.inv);
        p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BIT, 0.6f, 1.6f);
        return true;
    }
    private void put(Inventory inv, int slot, Material m, int n, String name, TextColor c, String... lore) {
        ItemStack it = g.item(m, Component.text(name, c).decorate(TextDecoration.BOLD), Arrays.stream(lore).<Component>map(s -> Component.text(s, NamedTextColor.GRAY)).toList());
        it.setAmount(Math.max(1, Math.min(64, n)));
        inv.setItem(slot, it);
    }
    private static final int[] QTY = {1, 10, 100, 1000};
    private void fill(Player p, BankHolder h) {
        Inventory inv = h.inv;
        ItemStack pane = g.item(Material.GRAY_STAINED_GLASS_PANE, Component.text(" "), List.of());
        for (int i = 0; i < inv.getSize(); i++) inv.setItem(i, pane);
        if (h.kind.equals("card")) {
            int frozen = g.bankOf(p);
            put(inv, 13, Material.NAME_TAG, 1, "Открыть карту за " + cardPrice(), NamedTextColor.GOLD, "платить картой в казино, у завхоза и в алкомаркете", "выигрыши падают на неё сами", frozen > 0 ? "в банке уже лежат ваши " + frozen + ", заморожены" : "внутри пусто, как у всех", frozen >= cardPrice() ? "плату спишем с них же" : "оплата изумрудами из карманов");
            return;
        }
        put(inv, 4, Material.GOLD_BLOCK, 1, "На карте: " + g.bankOf(p), NamedTextColor.GOLD, "ставки и покупки берут отсюда сами, без лимита");
        if (h.kind.equals("atm")) {
            int[] t = used(p);
            int out = Math.max(0, outMax() - t[1]), in = Math.max(0, inMax() - t[2]);
            put(inv, 10, Material.CHEST, 16, "Снять 16", NamedTextColor.GREEN, "сегодня можно ещё " + out + " из " + outMax());
            put(inv, 11, Material.CHEST, 64, "Снять, сколько дают (" + Math.min(out, g.bankOf(p)) + ")", NamedTextColor.GREEN, "сегодня можно ещё " + out + " из " + outMax());
            put(inv, 15, Material.HOPPER, 16, "Положить 16", NamedTextColor.YELLOW, "сегодня можно ещё " + in + " из " + inMax());
            put(inv, 16, Material.HOPPER, 64, "Положить, сколько берут (" + Math.min(in, g.pocketOf(p)) + ")", NamedTextColor.YELLOW, "сегодня можно ещё " + in + " из " + inMax());
            put(inv, 22, Material.PAPER, 1, "Мелкий шрифт", NamedTextColor.GRAY, "лимиты обновляются с новым днём", "выигрыши из казино в лимит не идут");
            return;
        }
        for (int k = 0; k < 2; k++) {
            Asset a = all[k];
            int row = 9 + 18 * k, have = a.held.getOrDefault(p.getUniqueId(), 0);
            long worth = a.proceeds(have), profit = worth - a.spent.getOrDefault(p.getUniqueId(), 0L);
            put(inv, row + 1, a.icon, 1, a.name + ": " + fmt(a.price), NamedTextColor.LIGHT_PURPLE, "у тебя " + have + (have > 0 ? ", если продать сейчас: " + worth : ""), have > 0 ? (profit >= 0 ? "в плюсе на " + profit : "в минусе на " + -profit) : "за последние 5 минут " + (a.change() >= 0 ? "+" : "") + fmt(a.change()) + "%",
                    a == koz ? "обеспечен козлом" : "растёт с рейтингом ПВЗ, падает от взрывов и потопов");
            int max = a.affordable(g.bankOf(p));
            for (int i = 0; i < 4; i++) {
                put(inv, row + 2 + i, Material.LIME_DYE, Math.min(64, QTY[i]), "Купить " + QTY[i], NamedTextColor.GREEN, "спишут " + a.cost(QTY[i]));
                put(inv, row + 11 + i, Material.RED_DYE, Math.min(64, QTY[i]), "Продать " + QTY[i], NamedTextColor.RED, "дадут " + a.proceeds(QTY[i]));
            }
            put(inv, row + 6, Material.TNT, 1, "Купить НА ВСЁ (" + max + ")", NamedTextColor.GREEN, "спишут " + a.cost(max));
            put(inv, row + 15, Material.TNT, 1, "Продать ВСЁ (" + have + ")", NamedTextColor.RED, "дадут " + worth);
        }
        put(inv, 49, Material.PAPER, 1, "Мелкий шрифт", NamedTextColor.GRAY, "комиссия 1%", "крупная сделка сама двигает цену против тебя", "цена меняется каждые 10 секунд");
    }
    private void no(Player p, String s) { p.sendActionBar(Component.text(s, NamedTextColor.RED)); p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 1f, 0.8f); }
    void menuClick(Player p, BankHolder h, int slot) {
        UUID u = p.getUniqueId();
        switch (h.kind) {
            case "card" -> {
                if (slot != 13 || cards.contains(u)) return;
                int price = cardPrice();
                if (g.bankOf(p) >= price) g.bankTake(p, price);
                else if (g.pocketOf(p) >= price) g.pocketTake(p, price);
                else { no(p, "Нужно " + price + " изумрудов. Кредиты в соседнем окне"); return; }
                cards.add(u);
                g.broadcast(Component.text("[БАНК] " + p.getName() + " открыл карту «Козёл Голд». Теперь можно проигрывать безналичными", NamedTextColor.GOLD));
                p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1f, 1.3f);
                g.save();
                Bukkit.getScheduler().runTask(g.pl, () -> p.closeInventory());
            }
            case "atm" -> {
                int[] t = used(p);
                int n;
                if (slot == 10 || slot == 11) {
                    n = Math.min(Math.min(slot == 10 ? 16 : 64_000, outMax() - t[1]), Math.min(g.bankOf(p), PvzGame.pocketRoom(p)));
                    if (n <= 0) { no(p, t[1] >= outMax() ? "Лимит на сегодня. Приходите завтра, а лучше никогда" : g.bankOf(p) == 0 ? "На карте пусто" : "Карманы полные"); return; }
                    g.credit(p, g.bankTake(p, n));
                    t[1] += n;
                } else if (slot == 15 || slot == 16) {
                    n = Math.min(Math.min(slot == 15 ? 16 : 64_000, inMax() - t[2]), g.pocketOf(p));
                    if (n <= 0) { no(p, t[2] >= inMax() ? "Лимит на сегодня. Банкомат сыт" : "Класть нечего"); return; }
                    g.bankAdd(u, g.pocketTake(p, n));
                    t[2] += n;
                } else return;
                p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.7f, slot < 13 ? 1.3f : 0.8f);
                g.save();
                fill(p, h);
            }
            case "trade" -> trade(p, h, slot);
            default -> { }
        }
    }
    private void trade(Player p, BankHolder h, int slot) {
        int k = slot < 27 ? 0 : 1, r = slot - 9 - 18 * k;
        if (slot < 9 || slot >= 45) return;
        boolean buy = r >= 2 && r <= 6, sell = r >= 11 && r <= 15;
        if (!buy && !sell) return;
        Asset a = all[k];
        UUID u = p.getUniqueId();
        int i = buy ? r - 2 : r - 11, have = a.held.getOrDefault(u, 0), q = i < 4 ? QTY[i] : buy ? a.affordable(g.bankOf(p)) : have;
        if (q <= 0) { no(p, buy ? "На карте не хватает даже на одну" : "Продавать нечего"); return; }
        if (buy) {
            long c = a.cost(q);
            if (c > g.bankOf(p)) { no(p, "На карте не хватает: нужно " + c); return; }
            if ((long) have + q > 1_000_000_000L) { no(p, "Столько козлов в природе нет"); return; }
            g.bankTake(p, (int) c);
            a.price *= 1 + a.impact(q * a.price);
            a.held.put(u, have + q);
            a.spent.merge(u, c, Long::sum);
            log(p, "купил", q, a, c);
        } else {
            if (q > have) { no(p, "У тебя только " + have); return; }
            long c = a.proceeds(q);
            if (g.bankOf(p) + c > 1_000_000_000L) { no(p, "Больше миллиарда на карту не влезет. Продай поменьше"); return; }
            a.price = Math.max(1, a.price * (1 - a.impact(q * a.price)));
            a.spent.put(u, Math.round(a.spent.getOrDefault(u, 0L) * (1 - (double) q / have)));
            if (have == q) { a.held.remove(u); a.spent.remove(u); } else a.held.put(u, have - q);
            g.bankAdd(u, (int) c);
            log(p, "продал", q, a, c);
        }
        p.playSound(p.getLocation(), buy ? Sound.BLOCK_AMETHYST_BLOCK_HIT : Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1f, 1.2f);
        g.save();
        fill(p, h);
    }
    private void log(Player p, String what, int q, Asset a, long c) {
        p.sendActionBar(Component.text((what.equals("купил") ? "Куплено " : "Продано ") + q + " за " + c, NamedTextColor.GREEN));
        g.pl.getLogger().info("ПВЗ биржа: " + p.getName() + " " + what + " " + q + " " + a.id + " за " + c + ", цена " + fmt(a.price));
        if (c >= 1_000_000) g.broadcast(Component.text("[БИРЖА] Кит " + p.getName() + " " + what + " " + q + " × " + a.name + " за " + c + ". Рынок вздрогнул", NamedTextColor.LIGHT_PURPLE));
    }
}
