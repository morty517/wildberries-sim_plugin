package dev.morty.dobro;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.entity.Villager;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.*;

/** Все способы просрать изумруды: колёса, автоматы и рулетка в казино через дорогу. */
final class Casino {
    private final PvzGame g;
    private final World w;
    private final Random R = new Random();
    int profit;                                             // на сколько казино в плюсе, за всё время
    static final int[] BETS = {5, 10, 25, 50, 100};
    private final List<Wheel> wheels = new ArrayList<>();
    private final List<Slots> slots = new ArrayList<>();
    private final Map<UUID, Object> byEntity = new HashMap<>();
    private Roulette roulette;
    private TextDisplay facade;

    Casino(PvzGame g) { this.g = g; this.w = g.w; }

    void build() {
        PvzBuild b = g.b;
        // из туалета казино выселили, осталось объявление
        text(new Location(w, b.xMin - 4.0, PvzBuild.Y + 1.7, 27.93, 180, 0), Component.text("КАЗИНО ВЫСЕЛЕНО\n", NamedTextColor.RED).decorate(TextDecoration.BOLD)
                .append(Component.text("тут теперь только срут\nпросрать изумруды — через дорогу", NamedTextColor.GRAY).decoration(TextDecoration.BOLD, false)), 0.55f).setBackgroundColor(Color.fromARGB(200, 25, 8, 30));
        for (int i = 0; i < 4; i++) {
            double z = PvzBuild.MACHINE_Z[i] + 0.5;
            slots.add(new Slots(new Location(w, PvzBuild.CX0 + 1.0, PvzBuild.Y, z, -90, 0), "АВТОМАТ №" + (i + 1)));
            wheels.add(new Wheel(new Location(w, PvzBuild.CX1 - 0.07, PvzBuild.Y + 2.15, z, 90, 0)));
        }
        roulette = new Roulette();
        facade = text(new Location(w, (PvzBuild.CX0 + PvzBuild.CX1 + 1) / 2.0, PvzBuild.Y + 3.55, PvzBuild.CZ1 + 1.04, 0, 0), Component.empty(), 3.4f);
        facade.setBackgroundColor(Color.fromARGB(255, 25, 8, 30));
        updateSigns();
    }
    void tick(long now) {
        for (Wheel x : wheels) x.tick(now);
        for (Slots x : slots) x.tick(now);
        roulette.tick(now);
        if (now % 12 == 0) {
            TextColor[] c = {NamedTextColor.GOLD, NamedTextColor.LIGHT_PURPLE, NamedTextColor.YELLOW, NamedTextColor.RED};
            facade.text(Component.text("КАЗИНО «ТРИ УНИТАЗА»", c[(int) (now / 12 % c.length)]).decorate(TextDecoration.BOLD));
        }
    }
    /** Сервер гаснет: недокрученные ставки возвращаются. */
    void refund() {
        for (Wheel x : wheels) if (x.start >= 0) { x.start = -1; give(x.who, x.bet); }
        for (Slots x : slots) if (x.start >= 0) { x.start = -1; give(x.who, x.bet); }
        for (Bet x : roulette.bets) give(x.who, x.amount);
        roulette.bets.clear();
        roulette.phase = 0;
    }
    private void give(UUID u, int n) {
        Player p = Bukkit.getPlayer(u);
        if (p != null) g.credit(p, n); else g.bankAdd(u, n);
    }
    void updateSigns() { for (Wheel x : wheels) x.updateSign(); }

    // ---------------- подкрутка: следующий деп игрока заканчивается так, как заказали ----------------
    static final List<String> R_WHEEL = List.of("x0", "x1", "x2", "x3", "x5"), R_SLOTS = List.of("x0", "pair", "toilet", "parcel", "horn", "jackpot", "tnt"), R_ROUL = List.of("win", "lose", "red", "black", "zero");
    private final Map<String, String> rigs = new HashMap<>();                 // "игра:ник" -> результат
    static List<String> rigResults(String game) { return switch (game) { case "wheel" -> R_WHEEL; case "slots" -> R_SLOTS; case "roulette" -> R_ROUL; default -> List.of(); }; }
    String rig(String game, String nick, String result) {
        game = game.toLowerCase(Locale.ROOT); result = result.toLowerCase(Locale.ROOT);
        String k = game + ":" + nick.toLowerCase(Locale.ROOT);
        List<String> ok = rigResults(game);
        if (ok.isEmpty()) return "Игры: wheel, slots, roulette";
        if (result.equals("off")) return rigs.remove(k) != null ? "Подкрутка снята: " + nick + ", " + game : "Тут и не было подкручено";
        boolean num = game.equals("roulette") && result.matches("\\d{1,2}") && Integer.parseInt(result) <= 36;
        if (!ok.contains(result) && !num) return "Для " + game + ": " + String.join(", ", ok) + (game.equals("roulette") ? ", число 0-36" : "") + ", off";
        rigs.put(k, result);
        return "Тсс. Следующий деп " + nick + " (" + game + "): " + result + (Bukkit.getPlayerExact(nick) == null ? ". Такого ника сейчас нет в сети, проверь" : "");
    }
    String rigList() { return rigs.isEmpty() ? "Всё честно. Пока" : "Подкручено: " + String.join(", ", rigs.entrySet().stream().map(e -> e.getKey() + " = " + e.getValue()).toList()); }
    private String takeRig(String game, String nick) { return rigs.remove(game + ":" + nick.toLowerCase(Locale.ROOT)); }
    private int pick(java.util.function.IntPredicate p, int n) { int[] a = java.util.stream.IntStream.range(0, n).filter(p).toArray(); return a[R.nextInt(a.length)]; }

    // ---------------- вход: клики ----------------
    boolean click(Player p, Entity e) {
        Object m = byEntity.get(e.getUniqueId());
        if (m == null) return false;
        if (m == roulette) roulette.open(p); else openBets(p, m);
        return true;
    }
    /** ПКМ по столу рулетки. */
    boolean clickBlock(Player p, Block bl) {
        if (!PvzBuild.isRouletteTable(bl)) return false;
        roulette.open(p);
        return true;
    }
    static final class BetHolder implements InventoryHolder { Inventory inv; Object machine; @Override public Inventory getInventory() { return inv; } }
    void menuClick(Player p, BetHolder h, int slot) {
        if (h.machine == roulette) { roulette.menuClick(p, h, slot); return; }
        int bet = slot >= 10 && slot < 10 + BETS.length ? BETS[slot - 10] : slot == 16 ? all(p) : 0;
        if (bet <= 0) return;
        Bukkit.getScheduler().runTask(g.pl, () -> p.closeInventory());
        if (busy(h.machine) || !charge(p, bet)) return;
        if (h.machine instanceof Slots s) s.spin(p, bet); else ((Wheel) h.machine).spin(p, bet);
    }
    private boolean busy(Object m) { return m instanceof Slots s ? s.start >= 0 : ((Wheel) m).start >= 0; }
    /** «Всё», но не больше миллиона за раз, чтобы выигрыш помещался в число. */
    private int all(Player p) { return Math.min(1_000_000, g.emeraldsOn(p)); }
    private boolean charge(Player p, int bet) {
        if (g.emeraldsOn(p) < bet) {
            p.sendActionBar(Component.text("Не хватает. Кредит?", NamedTextColor.RED));
            p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 1f, 0.8f);
            return false;
        }
        g.takeEmeralds(p, bet);
        return true;
    }
    private void openBets(Player p, Object m) {
        if (busy(m)) { p.sendActionBar(Component.text("Крутится, не дыши", NamedTextColor.YELLOW)); return; }
        boolean sl = m instanceof Slots;
        BetHolder h = new BetHolder();
        h.machine = m;
        Inventory inv = Bukkit.createInventory(h, 27, Component.text(m instanceof Slots s ? s.name + " · ставка" : "Колесо фортуны · ставка"));
        h.inv = inv;
        ItemStack pane = g.item(Material.GRAY_STAINED_GLASS_PANE, Component.text(" "), List.of());
        for (int i = 0; i < 27; i++) inv.setItem(i, pane);
        for (int i = 0; i < BETS.length; i++) inv.setItem(10 + i, chip(Material.EMERALD, "Поставить " + BETS[i], BETS[i], NamedTextColor.GREEN));
        inv.setItem(16, g.item(Material.TNT, Component.text("ВСЁ НА КРАСНОЕ (" + all(p) + ")", NamedTextColor.RED).decorate(TextDecoration.BOLD), List.of(Component.text(sl ? "красного тут вообще нет" : "красное тут — это x0", NamedTextColor.DARK_GRAY))));
        inv.setItem(4, g.item(Material.PAPER, Component.text("Шансы", NamedTextColor.WHITE).decorate(TextDecoration.BOLD), sl ? List.of(
                Component.text("3 изумруда — x20 (1%)", NamedTextColor.GOLD), Component.text("3 рога козла — x7 (2%)", NamedTextColor.GREEN), Component.text("3 посылки — x4 (5%)", NamedTextColor.GREEN),
                Component.text("3 унитаза — x2 (8%)", NamedTextColor.GREEN), Component.text("две одинаковые — ставка назад (20%)", NamedTextColor.GRAY), Component.text("3 динамита — взрыв склада (1%)", NamedTextColor.RED),
                Component.text("остальное — x0 (63%)", NamedTextColor.RED), Component.text("в среднем возвращается 90%", NamedTextColor.DARK_GRAY))
                : List.of(Component.text("x0 — 55%", NamedTextColor.RED), Component.text("x1 — 20%  ·  x2 — 15%", NamedTextColor.GRAY), Component.text("x3 — 5%  ·  x5 — 5%", NamedTextColor.GREEN),
                Component.text("в среднем возвращается 90%", NamedTextColor.DARK_GRAY))));
        p.openInventory(inv);
    }
    private ItemStack chip(Material m, String name, int n, TextColor c) {
        ItemStack it = g.item(m, Component.text(name, c).decorate(TextDecoration.BOLD), List.of());
        it.setAmount(Math.max(1, Math.min(64, n)));
        return it;
    }
    /** Общий расчёт одной крутки. */
    private Player settle(UUID who, int bet, int mult) {
        profit += bet - bet * mult;
        updateSigns();
        Player p = Bukkit.getPlayer(who);
        if (mult > 0 && p != null && g.inGame(p)) g.pay(p, bet * mult, "x" + mult + "! Забирай " + bet * mult);
        else g.bankAdd(who, bet * mult);      // вышел посреди крутки — выигрыш ждёт на счёте
        return p;
    }

    // ---------------- помощники по отрисовке ----------------
    /** Точка в координатах автомата: x вправо от игрока, z от стены к игроку. */
    private static Location local(Location at, double x, double y, double z) {
        double a = Math.toRadians(at.getYaw());
        return at.clone().add(x * Math.cos(a) - z * Math.sin(a), y, x * Math.sin(a) + z * Math.cos(a));
    }
    private static final Color CLEAR = Color.fromARGB(0, 0, 0, 0);
    private TextDisplay text(Location l, Component c, float scale) {
        TextDisplay t = w.spawn(l, TextDisplay.class, d -> {
            d.setPersistent(false); d.setBillboard(Display.Billboard.FIXED); d.setRotation(l.getYaw(), l.getPitch()); d.addScoreboardTag("pvz");
            d.setBrightness(new Display.Brightness(15, 15)); d.text(c); d.setBackgroundColor(CLEAR);
            d.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(), new Vector3f(scale, scale, scale), new AxisAngle4f()));
        });
        g.statics.add(t);
        return t;
    }
    private BlockDisplay box(Location at, Material m) {
        BlockDisplay d = w.spawn(at, BlockDisplay.class, e -> {
            e.setPersistent(false); e.addScoreboardTag("pvz"); e.setBlock(m.createBlockData()); e.setBrightness(new Display.Brightness(12, 12)); e.setRotation(at.getYaw(), 0);
        });
        g.statics.add(d);
        return d;
    }
    private void hitbox(Location l, float width, float height, Object machine) {
        Interaction x = w.spawn(l, Interaction.class, i -> {
            i.setPersistent(false); i.setInteractionWidth(width); i.setInteractionHeight(height); i.setResponsive(true); i.addScoreboardTag("pvz"); i.addScoreboardTag("pvz_casino");
        });
        g.statics.add(x);
        byEntity.put(x.getUniqueId(), machine);
    }

    // ================================================================ колесо
    static final int[] WHEEL = {0, 1, 0, 2, 0, 1, 0, 3, 0, 1, 0, 2, 0, 0, 0, 1, 0, 2, 0, 5};   // 20 честных секторов, 11 из них x0
    final class Wheel {
        final Location at;
        final List<TextDisplay> sectors = new ArrayList<>();
        final TextDisplay sign;
        double angle, from, to;
        long start = -1; int bet, win; UUID who;
        static final int SPIN = 110;
        Wheel(Location at) {
            this.at = at;
            for (int i = 0; i < WHEEL.length; i++) {
                int m = WHEEL[i];
                TextDisplay t = text(at, Component.text("x" + m, m == 0 ? NamedTextColor.WHITE : NamedTextColor.BLACK).decorate(TextDecoration.BOLD), 1f);
                t.setBackgroundColor(m == 0 ? (i / 2 % 2 == 0 ? Color.fromARGB(255, 150, 25, 25) : Color.fromARGB(255, 35, 35, 40)) : m >= 5 ? Color.fromARGB(255, 255, 200, 30) : m >= 2 ? Color.fromARGB(255, 80, 210, 90) : Color.fromARGB(255, 110, 180, 255));
                sectors.add(t);
            }
            place();
            text(local(at, 0, 1.0, 0.02), Component.text("▼", NamedTextColor.YELLOW), 1.1f);
            text(local(at, 0, -0.12, 0.02), Component.text("◆", NamedTextColor.GOLD), 1.3f);
            sign = text(local(at, 0, -1.5, 0.02), Component.empty(), 0.42f);
            hitbox(local(at, 0, -1.0, -0.1), 1.7f, 2.0f, this);
        }
        void updateSign() {
            sign.text(Component.text("КОЛЕСО ФОРТУНЫ\n", NamedTextColor.GOLD).decorate(TextDecoration.BOLD)
                    .append(Component.text("ПКМ — проиграть изумруды\nказино в плюсе на " + profit, NamedTextColor.GRAY).decoration(TextDecoration.BOLD, false)));
        }
        /** Сектор i стоит под углом angle + i*18° по часовой от верхушки. */
        void place() {
            float r = 0.98f, sc = 0.66f;   // ширина жирного текста 0.375*sc меньше внутренней дуги, иначе плашки налезают друг на друга и рябят
            for (int i = 0; i < sectors.size(); i++) {
                double a = Math.toRadians(angle + i * 360.0 / WHEEL.length);
                float h = 0.125f * sc;     // якорь текста снизу по центру, а нужен центр
                TextDisplay t = sectors.get(i);
                t.setInterpolationDelay(0);
                t.setInterpolationDuration(2);
                t.setTransformation(new Transformation(new Vector3f((float) (Math.sin(a) * (r - h)), (float) (Math.cos(a) * (r - h)), i % 2 * 0.004f), new AxisAngle4f((float) -a, 0, 0, 1), new Vector3f(sc, sc, sc), new AxisAngle4f()));
            }
        }
        void spin(Player p, int bet) {
            who = p.getUniqueId(); this.bet = bet;
            win = R.nextInt(WHEEL.length);
            String rig = takeRig("wheel", p.getName());
            if (rig != null) { int m = Integer.parseInt(rig.substring(1)); win = pick(i -> WHEEL[i] == m, WHEEL.length); }
            start = g.now;
            from = angle;
            to = from + 5 * 360 + (((-win * 360.0 / WHEEL.length - from) % 360) + 360) % 360;   // этот сектор должен встать под стрелку
        }
        void tick(long now) {
            if (start < 0) return;
            double k = Math.min(1, (now - start) / (double) SPIN), was = angle, seg = 360.0 / WHEEL.length;
            angle = from + (to - from) * (1 - Math.pow(1 - k, 3));
            if (now % 2 == 0 || k >= 1) place();
            if (Math.floor(was / seg + 0.5) != Math.floor(angle / seg + 0.5)) w.playSound(at, Sound.BLOCK_NOTE_BLOCK_HAT, 0.6f, 1.5f);
            if (k < 1) return;
            start = -1;
            angle %= 360;
            int m = WHEEL[win];
            Player p = settle(who, bet, m);
            w.playSound(at, m == 0 ? Sound.ENTITY_PLAYER_BURP : m >= 3 ? Sound.UI_TOAST_CHALLENGE_COMPLETE : Sound.ENTITY_PLAYER_LEVELUP, 1f, m == 0 ? 0.6f : 1.2f);
            String n = p == null ? "Кто-то" : p.getName();
            g.broadcast(m == 0 ? Component.text("[ПВЗ] " + n + " оставил в казино " + bet + " изумрудов (x0)", NamedTextColor.GRAY)
                    : Component.text("[ПВЗ] " + n + " крутанул x" + m + " на " + bet + (m > 1 ? " и вынес " + bet * m + "!" : " и остался при своих"), m >= 3 ? NamedTextColor.GOLD : NamedTextColor.GREEN));
            g.pl.getLogger().info("ПВЗ колесо: ставка " + bet + ", сектор " + win + ", x" + m);
            g.save();
        }
    }

    // ================================================================ автомат
    static final Material[] SYM = {Material.EMERALD, Material.GOAT_HORN, Material.BROWN_SHULKER_BOX, Material.CAULDRON, Material.TNT, Material.ROTTEN_FLESH};
    final class Slots {
        final Location at; final String name;
        final ItemDisplay[] reels = new ItemDisplay[3];
        final int[] shown = {0, 2, 3}, res = new int[3], stop = new int[3];
        final BlockDisplay arm, ball;
        long start = -1; int bet, mult; UUID who;
        Slots(Location at, String name) {
            this.at = at; this.name = name;
            slab(Material.PURPLE_CONCRETE, -0.7, 0, 0.01, 0.7, 2.0, 0.35);
            slab(Material.GOLD_BLOCK, -0.76, 2.0, 0.01, 0.76, 2.1, 0.41);
            slab(Material.GOLD_BLOCK, -0.62, 1.12, 0.35, 0.62, 1.68, 0.37);
            slab(Material.BLACK_CONCRETE, -0.57, 1.17, 0.36, 0.57, 1.63, 0.385);
            slab(Material.GOLD_BLOCK, -0.4, 0.45, 0.35, 0.4, 0.55, 0.5);
            arm = slab(Material.IRON_BLOCK, 0.74, 1.0, 0.15, 0.8, 1.45, 0.21);
            ball = slab(Material.REDSTONE_BLOCK, 0.7, 1.42, 0.11, 0.84, 1.56, 0.25);
            for (int i = 0; i < 3; i++) {
                Location l = local(at, -0.38 + 0.38 * i, 1.4, 0.41);
                reels[i] = w.spawn(l, ItemDisplay.class, e -> { e.setPersistent(false); e.addScoreboardTag("pvz"); e.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.FIXED); e.setBrightness(new Display.Brightness(15, 15)); e.setRotation(at.getYaw(), 0); });
                g.statics.add(reels[i]);
                reel(i, shown[i]);
            }
            text(local(at, 0, 2.13, 0.42), Component.text(name + "\n", NamedTextColor.GOLD).decorate(TextDecoration.BOLD).append(Component.text("ПКМ — проиграть, но с огоньками", NamedTextColor.GRAY).decoration(TextDecoration.BOLD, false)), 0.42f);
            hitbox(local(at, 0, 0, -0.2), 1.5f, 2.1f, this);
        }
        BlockDisplay slab(Material m, double x0, double y0, double z0, double x1, double y1, double z1) {
            BlockDisplay d = box(at, m);
            shape(d, x0, y0, z0, x1, y1, z1);
            return d;
        }
        void shape(BlockDisplay d, double x0, double y0, double z0, double x1, double y1, double z1) {
            d.setInterpolationDelay(0);
            d.setInterpolationDuration(5);
            d.setTransformation(new Transformation(new Vector3f((float) x0, (float) y0, (float) z0), new AxisAngle4f(), new Vector3f((float) (x1 - x0), (float) (y1 - y0), (float) (z1 - z0)), new AxisAngle4f()));
        }
        void reel(int i, int sym) {
            shown[i] = sym;
            reels[i].setItemStack(new ItemStack(SYM[sym]));
            float k = SYM[sym].isBlock() && SYM[sym] != Material.CAULDRON ? 0.56f : 0.32f;      // блоки в этом режиме рисуются вдвое мельче
            reels[i].setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(), new Vector3f(k, k, 0.04f), new AxisAngle4f()));
        }
        void lever(boolean down) {
            if (down) { shape(arm, 0.74, 0.6, 0.3, 0.8, 1.0, 0.36); shape(ball, 0.7, 0.5, 0.26, 0.84, 0.64, 0.4); }
            else { shape(arm, 0.74, 1.0, 0.15, 0.8, 1.45, 0.21); shape(ball, 0.7, 1.42, 0.11, 0.84, 1.56, 0.25); }
        }
        void spin(Player p, int bet) {
            who = p.getUniqueId(); this.bet = bet;
            int r = R.nextInt(1000);
            String rig = takeRig("slots", p.getName());
            if (rig != null) r = switch (rig) { case "jackpot" -> 0; case "horn" -> 10; case "parcel" -> 30; case "toilet" -> 80; case "tnt" -> 160; case "pair" -> 170; default -> 999; };
            int three = r < 10 ? 0 : r < 30 ? 1 : r < 80 ? 2 : r < 160 ? 3 : r < 170 ? 4 : -1;
            mult = three < 0 ? (r < 370 ? 1 : 0) : new int[]{20, 7, 4, 2, 0}[three];
            List<Integer> mix = new ArrayList<>(List.of(0, 1, 2, 3, 4, 5));
            Collections.shuffle(mix, R);
            for (int i = 0; i < 3; i++) res[i] = three >= 0 ? three : mix.get(i);
            if (three < 0 && mult == 1) { int odd = R.nextInt(3); for (int i = 0; i < 3; i++) res[i] = mix.get(i == odd ? 1 : 0); }
            stop[0] = 34; stop[1] = 56; stop[2] = res[0] == res[1] ? 110 : 78;     // первые два совпали — третий мучает подольше
            start = g.now;
            lever(true);
            w.playSound(at, Sound.BLOCK_LEVER_CLICK, 1f, 0.7f);
        }
        void tick(long now) {
            if (start < 0) return;
            int t = (int) (now - start);
            if (t == 10) lever(false);
            for (int i = 0; i < 3; i++) {
                if (t == stop[i]) { reel(i, res[i]); w.playSound(at, Sound.BLOCK_NOTE_BLOCK_PLING, 0.8f, 0.8f + 0.3f * i); }
                else if (t < stop[i] && t % (stop[i] - t < 16 ? 4 : 2) == 0) reel(i, (shown[i] + 1 + R.nextInt(SYM.length - 1)) % SYM.length);
            }
            if (t < stop[2] && t % 3 == 0) w.playSound(at, Sound.BLOCK_NOTE_BLOCK_HAT, 0.4f, 1.2f + 0.2f * (t % 4));
            if (t < stop[2] + 8) return;
            start = -1;
            Player p = settle(who, bet, mult);
            String n = p == null ? "Кто-то" : p.getName();
            boolean tnt = res[0] == 4 && res[1] == 4 && res[2] == 4;
            w.playSound(at, mult >= 7 ? Sound.UI_TOAST_CHALLENGE_COMPLETE : mult > 0 ? Sound.ENTITY_PLAYER_LEVELUP : Sound.ENTITY_VILLAGER_NO, 1f, 1f);
            if (mult >= 2) w.spawnParticle(Particle.HAPPY_VILLAGER, local(at, 0, 1.5, 0.6), mult * 6, 0.5, 0.5, 0.5, 0);
            g.broadcast(tnt ? Component.text("[ПВЗ] " + n + " выбил ТРИ ДИНАМИТА. Склад, прости", NamedTextColor.RED)
                    : mult == 20 ? Component.text("[ПВЗ] ДЖЕКПОТ!!! " + n + " выносит из казино " + bet * mult + " изумрудов", NamedTextColor.GOLD).decorate(TextDecoration.BOLD)
                    : mult >= 2 ? Component.text("[ПВЗ] Автомат: " + n + " поднял x" + mult + " и вынес " + bet * mult + "!", NamedTextColor.GREEN)
                    : mult == 1 ? Component.text("[ПВЗ] Автомат вернул " + n + " ставку. Знак продолжать", NamedTextColor.GRAY)
                    : Component.text("[ПВЗ] " + n + " скормил автомату " + bet + " изумрудов", NamedTextColor.GRAY));
            g.pl.getLogger().info("ПВЗ автомат: ставка " + bet + ", " + res[0] + res[1] + res[2] + ", x" + mult);
            if (tnt) g.startBoom();
            g.save();
        }
    }

    // ================================================================ рулетка
    record Bet(UUID who, String name, int color, int amount) { }
    static final int[] NUM = {0, 32, 15, 19, 4, 21, 2, 25, 17, 34, 6, 27, 13, 36, 11, 30, 8, 23, 10, 5, 24, 16, 33, 1, 20, 14, 31, 9, 22, 18, 29, 7, 28, 12, 35, 3, 26};
    /** 0 — красное, 1 — чёрное, 2 — зелёное (зеро). */
    static int colorOf(int idx) { return idx == 0 ? 2 : idx % 2 == 1 ? 0 : 1; }
    static final String[] CN = {"красное", "чёрное", "зелёное"};
    static final int[] CM = {2, 2, 36};
    static final TextColor[] CC = {NamedTextColor.RED, NamedTextColor.GRAY, NamedTextColor.GREEN};
    final class Roulette {
        final List<Bet> bets = new ArrayList<>();
        final List<Entity> ring = new ArrayList<>();
        final ArrayDeque<Integer> history = new ArrayDeque<>();
        final Location c = new Location(w, PvzBuild.TX0 + 1.5, PvzBuild.Y + 1.0, PvzBuild.TZ0 + 1.5, 0, 0);
        final BlockDisplay ball; final TextDisplay sign;
        final Villager dealer;
        int phase; long since; int win;              // 0 ждём, 1 ставки, 2 крутится, 3 показываем
        double yaw, yawFrom, yawTo, ballFrom, ballTo;
        static final int OPEN = 260, SPIN = 170, SHOW = 80;
        Roulette() {
            for (int i = 0; i < 4; i++) flat(box(c, Material.BLACK_CONCRETE), Math.PI / 8 * i, -0.94, 0.94, -0.94, 0.94, 0.004, 0.02);
            int n = NUM.length;
            for (int i = 0; i < n; i++) {
                double a = 2 * Math.PI * i / n, half = Math.PI / n * 0.98 * 0.96;     // по внутренней дуге, чтобы соседи не налезали
                BlockDisplay d = box(c, colorOf(i) == 0 ? Material.RED_CONCRETE : colorOf(i) == 1 ? Material.BLACK_CONCRETE : Material.LIME_CONCRETE);
                flat(d, a, -half, half, 0.98, 1.36, 0.02, 0.06);
                ring.add(d);
                TextDisplay t = text(c, Component.text(String.valueOf(NUM[i]), NamedTextColor.WHITE), 1f);
                float sc = 0.5f;
                Quaternionf q = new Quaternionf().rotateY((float) a).rotateX((float) -Math.PI / 2);
                Vector3f pos = new Vector3f(0, 0.064f, 1.24f).rotateY((float) a);
                t.setTransformation(new Transformation(pos, q, new Vector3f(sc, sc, sc), new Quaternionf()));
                ring.add(t);
            }
            BlockDisplay hub = box(c, Material.DARK_OAK_PLANKS), knob = box(c, Material.GOLD_BLOCK);
            flat(hub, 0, -0.5, 0.5, -0.5, 0.5, 0.02, 0.1);
            flat(knob, 0, -0.1, 0.1, -0.1, 0.1, 0.1, 0.28);
            ring.add(hub); ring.add(knob);
            for (Entity e : ring) ((Display) e).setTeleportDuration(2);
            ball = box(c, Material.WHITE_CONCRETE);
            ball.setBrightness(new Display.Brightness(15, 15));
            ballAt(0, 0.88);
            // поле для ставок
            Material[] fm = {Material.RED_CONCRETE, Material.LIME_CONCRETE, Material.BLACK_CONCRETE};
            String[] ft = {"КРАСНОЕ\nx2", "ЗЕРО\nx36", "ЧЁРНОЕ\nx2"};
            for (int i = 0; i < 3; i++) {
                double x = 2.05 + 1.15 * i;
                flat(box(c, fm[i]), 0, x, x + 1.0, -1.1, 1.1, 0.004, 0.02);
                TextDisplay t = text(c, Component.text(ft[i], NamedTextColor.WHITE).decorate(TextDecoration.BOLD), 1f);
                t.setTransformation(new Transformation(new Vector3f((float) x + 0.5f, 0.026f, 0.25f), new Quaternionf().rotateX((float) -Math.PI / 2), new Vector3f(0.7f, 0.7f, 0.7f), new Quaternionf()));
            }
            sign = text(c.clone().add(2, 1.3, 0), Component.empty(), 0.8f);
            sign.setBillboard(Display.Billboard.VERTICAL);
            sign.setBackgroundColor(Color.fromARGB(190, 20, 10, 25));
            dealer = g.npc(new Location(w, PvzBuild.TX0 + 3.5, PvzBuild.Y, PvzBuild.TZ0 - 0.5, 0, 0), Villager.Profession.LIBRARIAN, Villager.Type.SAVANNA, "pvz_casino");
            g.statics.add(dealer);
            g.statics.add(g.label(dealer, Component.text("Крупье\n", NamedTextColor.GOLD).decorate(TextDecoration.BOLD).append(Component.text("ставки (ПКМ)", NamedTextColor.GRAY).decoration(TextDecoration.BOLD, false)), 0.7f));
            byEntity.put(dealer.getUniqueId(), this);
            updateSign();
        }
        /** Плоская плашка на столе: x и z — в координатах, повёрнутых на угол a. */
        void flat(BlockDisplay d, double a, double x0, double x1, double z0, double z1, double y0, double y1) {
            Vector3f p = new Vector3f((float) x0, (float) y0, (float) z0).rotateY((float) a);
            d.setTransformation(new Transformation(p, new Quaternionf().rotateY((float) a), new Vector3f((float) (x1 - x0), (float) (y1 - y0), (float) (z1 - z0)), new Quaternionf()));
        }
        void ballAt(double a, double r) {
            ball.setInterpolationDelay(0);
            ball.setInterpolationDuration(2);
            ball.setTransformation(new Transformation(new Vector3f((float) (Math.sin(a) * r) - 0.05f, 0.04f, (float) (Math.cos(a) * r) - 0.05f), new AxisAngle4f(), new Vector3f(0.1f, 0.1f, 0.1f), new AxisAngle4f()));
        }
        void updateSign() {
            Component t = Component.text("РУЛЕТКА\n", NamedTextColor.GOLD).decorate(TextDecoration.BOLD);
            if (phase == 1) t = t.append(Component.text("ставки ещё " + Math.max(0, (OPEN - (g.now - since)) / 20) + " сек\n", NamedTextColor.YELLOW));
            else if (phase == 2) t = t.append(Component.text("ставки сделаны, ставок больше нет\n", NamedTextColor.RED));
            else if (phase == 3) t = t.append(Component.text("выпало " + NUM[win] + ", " + CN[colorOf(win)] + "\n", CC[colorOf(win)]));
            else t = t.append(Component.text("ПКМ по столу — поставить\n", NamedTextColor.GRAY));
            int k = 0;
            if (phase == 1 || phase == 2) for (Bet x : bets) { if (++k > 6) break; t = t.append(Component.text(x.name + ": " + x.amount + " на " + CN[x.color] + "\n", CC[x.color]).decoration(TextDecoration.BOLD, false)); }
            for (int h : history) t = t.append(Component.text(NUM[h] + " ", CC[colorOf(h)]));
            sign.text(t);
        }
        void open(Player p) {
            if (phase >= 2) { p.sendActionBar(Component.text("Ставки сделаны, ставок больше нет", NamedTextColor.YELLOW)); return; }
            BetHolder h = new BetHolder();
            h.machine = this;
            Inventory inv = Bukkit.createInventory(h, 36, Component.text("Рулетка · ставки"));
            h.inv = inv;
            fill(p, inv);
            p.openInventory(inv);
        }
        void fill(Player p, Inventory inv) {
            ItemStack pane = g.item(Material.GRAY_STAINED_GLASS_PANE, Component.text(" "), List.of());
            for (int i = 0; i < 36; i++) inv.setItem(i, pane);
            List<Component> mine = new ArrayList<>();
            for (int k = 0; k < 3; k++) { int s = 0; for (Bet x : bets) if (x.color == k && x.who.equals(p.getUniqueId())) s += x.amount; if (s > 0) mine.add(Component.text("твоя ставка: " + s + " на " + CN[k], CC[k])); }
            List<Component> lore = new ArrayList<>(List.of(Component.text("красное — x2 (48.6%)", CC[0]), Component.text("чёрное — x2 (48.6%)", CC[1]), Component.text("зелёное — x36 (2.7%)", CC[2]), Component.text("в среднем возвращается 97%", NamedTextColor.DARK_GRAY)));
            lore.addAll(mine);
            inv.setItem(4, g.item(Material.PAPER, Component.text("Шансы", NamedTextColor.WHITE).decorate(TextDecoration.BOLD), lore));
            Material[] ic = {Material.RED_CONCRETE, Material.BLACK_CONCRETE, Material.LIME_CONCRETE}, ch = {Material.RED_DYE, Material.BLACK_DYE, Material.LIME_DYE};
            for (int k = 0; k < 3; k++) {
                int row = 9 * (k + 1);
                inv.setItem(row + 1, g.item(ic[k], Component.text(CN[k].toUpperCase() + " x" + CM[k], CC[k]).decorate(TextDecoration.BOLD), List.of()));
                for (int i = 0; i < BETS.length; i++) inv.setItem(row + 2 + i, chip(ch[k], BETS[i] + " на " + CN[k], BETS[i], CC[k]));
                inv.setItem(row + 7, g.item(Material.TNT, Component.text("ВСЁ на " + CN[k] + " (" + all(p) + ")", CC[k]).decorate(TextDecoration.BOLD), List.of()));
            }
        }
        void menuClick(Player p, BetHolder h, int slot) {
            int k = slot / 9 - 1, col = slot % 9 - 2;
            if (k < 0 || k > 2 || col < 0 || col > 5) return;
            if (phase >= 2) { Bukkit.getScheduler().runTask(g.pl, () -> p.closeInventory()); p.sendActionBar(Component.text("Поздно, шарик уже летит", NamedTextColor.RED)); return; }
            int bet = col < 5 ? BETS[col] : all(p);
            if (bets.stream().filter(x -> x.who.equals(p.getUniqueId())).mapToInt(Bet::amount).sum() + bet > 3_000_000) { p.sendActionBar(Component.text("Крупье бледнеет: больше 3 миллионов за раз не принимает", NamedTextColor.RED)); return; }
            if (bet <= 0 || !charge(p, bet)) return;
            boolean merged = false;
            for (int i = 0; i < bets.size() && !merged; i++) {
                Bet x = bets.get(i);
                if (x.who.equals(p.getUniqueId()) && x.color == k) { bets.set(i, new Bet(x.who, x.name, k, x.amount + bet)); merged = true; }
            }
            if (!merged) bets.add(new Bet(p.getUniqueId(), p.getName(), k, bet));
            if (phase == 0) {
                phase = 1; since = g.now;
                g.broadcast(Component.text("[ПВЗ] " + p.getName() + " открыл рулетку. Ставки принимаются " + OPEN / 20 + " секунд", NamedTextColor.GOLD));
            }
            p.playSound(p.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_HIT, 1f, 1.4f);
            fill(p, h.inv);
            updateSign();
        }
        void tick(long now) {
            if (phase == 0) return;
            long t = now - since;
            if (phase == 1) {
                if (now % 20 == 0) updateSign();
                if (t < OPEN) return;
                phase = 2; since = now;
                win = R.nextInt(NUM.length);
                for (Bet x : List.copyOf(bets)) {                              // подкрутка срабатывает на первого, для кого заказана
                    String rig = takeRig("roulette", x.name);
                    if (rig == null) continue;
                    int[] on = new int[3];
                    for (Bet y : bets) if (y.who.equals(x.who)) on[y.color] += y.amount;
                    boolean number = Character.isDigit(rig.charAt(0));
                    win = pick(i -> {
                        int c = colorOf(i), out = on[c] * CM[c];
                        return number ? NUM[i] == Integer.parseInt(rig) : switch (rig) {
                            case "red" -> c == 0; case "black" -> c == 1; case "zero" -> c == 2;
                            case "win" -> out == Math.max(on[0] * 2, Math.max(on[1] * 2, on[2] * 36));
                            default -> out == Math.min(on[0] * 2, Math.min(on[1] * 2, on[2] * 36)); };
                    }, NUM.length);
                    break;
                }
                yawFrom = yaw; yawTo = yaw + 400 + R.nextInt(360);
                // карман с углом a после поворота стоит на a − yaw; шарик летит навстречу и садится ровно туда
                double target = 2 * Math.PI * win / NUM.length - Math.toRadians(yawTo);
                ballFrom = R.nextDouble() * 2 * Math.PI;
                ballTo = ballFrom + 7 * 2 * Math.PI + (((target - ballFrom) % (2 * Math.PI)) + 2 * Math.PI) % (2 * Math.PI);
                updateSign();
                for (Player p : g.players()) if (p.getOpenInventory().getTopInventory().getHolder(false) instanceof BetHolder h && h.machine == this) p.closeInventory();
                w.playSound(c, Sound.ITEM_TRIDENT_RIPTIDE_1, 0.6f, 1.6f);
            } else if (phase == 2) {
                double k = Math.min(1, t / (double) SPIN), e = 1 - Math.pow(1 - k, 2.2);
                yaw = yawFrom + (yawTo - yawFrom) * e;
                if (now % 2 == 0 || k >= 1) {
                    for (Entity x : ring) { Location l = c.clone(); l.setYaw((float) (((yaw + 180) % 360 + 360) % 360 - 180)); x.teleport(l); }
                    double drop = Math.max(0, (k - 0.72) / 0.28);
                    ballAt(ballFrom + (ballTo - ballFrom) * e, 1.42 - 0.54 * drop * drop + (k > 0.8 && k < 1 ? 0.03 * Math.sin(t * 1.7) : 0));
                }
                if (t % (k < 0.5 ? 3 : k < 0.8 ? 5 : 9) == 0) w.playSound(c, Sound.BLOCK_NOTE_BLOCK_HAT, 0.5f, 1.8f);
                if (k >= 1) { result(); phase = 3; since = now; updateSign(); }
            } else if (t >= SHOW) { phase = 0; updateSign(); }
        }
        void result() {
            int col = colorOf(win);
            history.addFirst(win);
            while (history.size() > 8) history.removeLast();
            g.broadcast(Component.text("[ПВЗ] Рулетка: выпало ", NamedTextColor.GOLD).append(Component.text(NUM[win] + ", " + CN[col], CC[col]).decorate(TextDecoration.BOLD)));
            Map<UUID, int[]> sum = new LinkedHashMap<>();
            Map<UUID, String> names = new HashMap<>();
            for (Bet x : bets) {
                int[] s = sum.computeIfAbsent(x.who, u -> new int[2]);
                names.put(x.who, x.name);
                s[0] += x.amount;
                if (x.color == col) s[1] += x.amount * CM[col];
            }
            bets.clear();
            for (var e : sum.entrySet()) {
                int in = e.getValue()[0], out = e.getValue()[1];
                profit += in - out;
                Player p = Bukkit.getPlayer(e.getKey());
                if (out > 0 && p != null && g.inGame(p)) g.pay(p, out, "Рулетка: +" + out);
                else g.bankAdd(e.getKey(), out);
                g.broadcast(out > in ? Component.text("   " + names.get(e.getKey()) + " поставил " + in + " и забрал " + out, NamedTextColor.GREEN)
                        : out == in ? Component.text("   " + names.get(e.getKey()) + " остался при своих (" + in + ")", NamedTextColor.GRAY)
                        : Component.text("   " + names.get(e.getKey()) + " потерял " + (in - out), NamedTextColor.GRAY));
                g.pl.getLogger().info("ПВЗ рулетка: " + names.get(e.getKey()) + " поставил " + in + ", выпало " + NUM[win] + " " + CN[col] + ", получил " + out);
            }
            w.playSound(c, col == 2 ? Sound.UI_TOAST_CHALLENGE_COMPLETE : Sound.BLOCK_NOTE_BLOCK_PLING, 1f, 1.2f);
            updateSigns();
            g.save();
        }
    }
}
