package dev.morty.dobro;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.entity.Villager;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.time.Duration;
import java.util.*;

/** Алкомаркет рядом с казино: всякая параша в бутылках и последствия. */
final class Booze {
    record Drink(String id, String name, int price, double promille, Color color, String... lore) { }
    static final List<Drink> DRINKS = List.of(
            new Drink("beer", "Пиво «Возврату не подлежит»", 3, 0.6, Color.fromRGB(235, 165, 40), "тошнота 15 сек", "вкус: картон, послевкусие: картон"),
            new Drink("port", "Портвейн «Три козла»", 6, 1.2, Color.fromRGB(130, 20, 45), "тошнота 25 сек, прыгучесть", "в комплекте козёл в голове"),
            new Drink("vodka", "Водка «Слеза курьера»", 10, 1.8, Color.fromRGB(225, 240, 250), "тошнота 20 сек, скорость 45 сек", "ноги несут, куда — не говорят"),
            new Drink("absinthe", "Абсент «Зелёный завхоз»", 15, 2.2, Color.fromRGB(70, 210, 70), "глюки 45 сек", "половины того, что увидишь, нет"),
            new Drink("energy", "Энергетик «Вторая смена»", 5, 0, Color.fromRGB(60, 120, 255), "скорость 60 сек, потом отходняк 15 сек", "без градуса, но всё равно зря"),
            new Drink("brine", "Рассол от завхоза", 4, 0, Color.fromRGB(150, 175, 90), "снимает всё", "лучший товар в этом магазине"));
    private final PvzGame g;
    private final NamespacedKey key;
    private final Random R = new Random();
    private final Map<UUID, Double> promille = new HashMap<>();
    private final Map<UUID, Long> trip = new HashMap<>(), crash = new HashMap<>();
    private Villager seller;

    Booze(PvzGame g) { this.g = g; key = new NamespacedKey(g.pl, "pvz_drink"); }

    void build() {
        seller = g.npc(new Location(g.w, PvzBuild.MX0 + 5.0, PvzBuild.Y, PvzBuild.MZ0 + 2.5, 0, 0), Villager.Profession.BUTCHER, Villager.Type.SNOW, "pvz_booze");
        g.statics.add(seller);
        g.statics.add(g.label(seller, Component.text("Продавщица\n", NamedTextColor.GOLD).decorate(TextDecoration.BOLD).append(Component.text("паспорт не спросит (ПКМ)", NamedTextColor.GRAY).decoration(TextDecoration.BOLD, false)), 0.7f));
        for (int row = 0; row < 2; row++) for (int i = 0; i < 8; i++) {      // бутылки на полках за спиной
            Drink d = DRINKS.get((i + row * 3) % DRINKS.size());
            Location l = new Location(g.w, PvzBuild.MX0 + 1.5 + i, PvzBuild.Y + 1.32 + row * 1.2, PvzBuild.MZ0 + 1.35, 0, 0);
            g.statics.add(g.w.spawn(l, ItemDisplay.class, e -> {
                e.setPersistent(false); e.addScoreboardTag("pvz"); e.setItemStack(bottle(d)); e.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.FIXED); e.setBrightness(new Display.Brightness(14, 14));
                e.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(), new Vector3f(0.6f, 0.6f, 0.6f), new AxisAngle4f()));
            }));
        }
        g.statics.add(g.w.spawn(new Location(g.w, PvzBuild.MX0 + 5.0, PvzBuild.Y + 2.65, PvzBuild.CZ1 + 1.04, 0, 0), TextDisplay.class, t -> {
            t.setPersistent(false); t.setBillboard(Display.Billboard.FIXED); t.addScoreboardTag("pvz"); t.setBrightness(new Display.Brightness(15, 15)); t.setBackgroundColor(Color.fromARGB(230, 150, 20, 20)); t.setLineWidth(400);
            t.text(Component.text("АЛКОМАРКЕТ «ПОСЛЕ СМЕНЫ»\n", NamedTextColor.WHITE).decorate(TextDecoration.BOLD).append(Component.text("24 часа · вход трезвый, выход как пойдёт", NamedTextColor.YELLOW).decoration(TextDecoration.BOLD, false)));
            t.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(), new Vector3f(1.3f, 1.3f, 1.3f), new AxisAngle4f()));
        }));
    }
    ItemStack bottle(Drink d) {
        ItemStack it = new ItemStack(Material.POTION);
        it.editMeta(PotionMeta.class, m -> {
            m.setColor(d.color);
            m.displayName(Component.text(d.name, NamedTextColor.GOLD).decoration(TextDecoration.ITALIC, false));
            List<Component> lore = new ArrayList<>();
            for (String s : d.lore) lore.add(Component.text(s, NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false));
            if (d.promille > 0) lore.add(Component.text("+" + d.promille + "‰", NamedTextColor.RED).decoration(TextDecoration.ITALIC, false));
            m.lore(lore);
            m.addItemFlags(ItemFlag.HIDE_ADDITIONAL_TOOLTIP);
            m.setMaxStackSize(16);
            m.getPersistentDataContainer().set(key, PersistentDataType.STRING, d.id);
        });
        return it;
    }
    double level(Player p) { return promille.getOrDefault(p.getUniqueId(), 0.0); }

    // ---------------- магазин ----------------
    static final class ShopHolder implements InventoryHolder { Inventory inv; @Override public Inventory getInventory() { return inv; } }
    boolean click(Player p, Entity e) {
        if (!e.equals(seller)) return false;
        ShopHolder h = new ShopHolder();
        Inventory inv = Bukkit.createInventory(h, 27, Component.text("Алкомаркет «После смены»"));
        h.inv = inv;
        ItemStack pane = g.item(Material.GRAY_STAINED_GLASS_PANE, Component.text(" "), List.of());
        for (int i = 0; i < 27; i++) inv.setItem(i, pane);
        for (int i = 0; i < DRINKS.size(); i++) {
            Drink d = DRINKS.get(i);
            ItemStack it = bottle(d);
            it.editMeta(m -> { List<Component> l = new ArrayList<>(m.lore()); l.add(Component.text(d.price + " изумрудов", NamedTextColor.GREEN).decoration(TextDecoration.ITALIC, false)); m.lore(l); });
            inv.setItem(slot(i), it);
        }
        inv.setItem(4, g.item(Material.PAPER, Component.text("В тебе " + fmt(level(p)) + "‰", NamedTextColor.WHITE).decorate(TextDecoration.BOLD), List.of(
                Component.text("4‰ и больше — вырубит, проснёшься в туалете", NamedTextColor.RED), Component.text("охрана труда штрафует за 0.5‰", NamedTextColor.GRAY))));
        p.openInventory(inv);
        p.playSound(p.getLocation(), Sound.BLOCK_BELL_USE, 0.6f, 1.6f);
        return true;
    }
    private static int slot(int i) { return i < 3 ? 10 + i : 11 + i; }
    void shopClick(Player p, int raw) {
        for (int i = 0; i < DRINKS.size(); i++) if (slot(i) == raw) {
            Drink d = DRINKS.get(i);
            if (g.emeraldsOn(p) < d.price) { p.sendActionBar(Component.text("«В долг не даю. Это тебе через дорогу»", NamedTextColor.RED)); p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 1f, 0.7f); return; }
            if (p.getInventory().firstEmpty() < 0) { p.sendActionBar(Component.text("Некуда класть", NamedTextColor.RED)); return; }
            g.takeEmeralds(p, d.price);
            p.getInventory().addItem(bottle(d));
            p.playSound(p.getLocation(), Sound.BLOCK_GLASS_HIT, 1f, 1.3f);
            g.pl.getLogger().info("ПВЗ алкомаркет: " + p.getName() + " купил " + d.id);
        }
    }

    // ---------------- пить ----------------
    boolean drink(Player p, ItemStack it) {
        if (it == null || !it.hasItemMeta()) return false;
        String id = it.getItemMeta().getPersistentDataContainer().get(key, PersistentDataType.STRING);
        if (id == null) return false;
        Drink d = DRINKS.stream().filter(x -> x.id.equals(id)).findFirst().orElse(null);
        if (d == null) return true;
        UUID u = p.getUniqueId();
        switch (id) {
            case "beer" -> fx(p, PotionEffectType.NAUSEA, 15, 0);
            case "port" -> {
                fx(p, PotionEffectType.NAUSEA, 25, 0); fx(p, PotionEffectType.JUMP_BOOST, 25, 1);
                for (int i = 0; i < 4; i++) g.later(60 + i * 110, () -> { if (g.inGame(p)) p.playSound(p.getLocation(), Sound.ENTITY_GOAT_SCREAMING_AMBIENT, 1f, 0.8f); });
            }
            case "vodka" -> { fx(p, PotionEffectType.NAUSEA, 20, 0); fx(p, PotionEffectType.SPEED, 45, 1); }
            case "absinthe" -> { fx(p, PotionEffectType.NAUSEA, 10, 0); fx(p, PotionEffectType.NIGHT_VISION, 50, 0); trip.put(u, g.now + 900); }
            case "energy" -> { fx(p, PotionEffectType.SPEED, 60, 1); crash.put(u, g.now + 1200); }
            case "brine" -> sober(p);
            default -> { }
        }
        promille.merge(u, d.promille, Double::sum);
        double v = level(p);
        p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_BURP, 1f, 0.6f);
        p.sendActionBar(Component.text(id.equals("brine") ? "Отпустило. Мир снова серый" : d.promille == 0 ? "Сердце стучит в ритме сканера" : "В тебе " + fmt(v) + "‰", NamedTextColor.GOLD));
        g.pl.getLogger().info("ПВЗ алкомаркет: " + p.getName() + " выпил " + id + ", " + fmt(v) + "‰");
        if (v >= 4) knockOut(p);
        return true;
    }
    private static void fx(Player p, PotionEffectType t, int sec, int amp) { p.addPotionEffect(new PotionEffect(t, sec * 20, amp, false, false, true)); }
    void sober(Player p) {
        UUID u = p.getUniqueId();
        promille.remove(u); trip.remove(u); crash.remove(u);
        for (PotionEffectType t : List.of(PotionEffectType.NAUSEA, PotionEffectType.SPEED, PotionEffectType.JUMP_BOOST, PotionEffectType.NIGHT_VISION, PotionEffectType.SLOWNESS, PotionEffectType.BLINDNESS)) p.removePotionEffect(t);
    }
    private void knockOut(Player p) {
        sober(p);
        promille.put(p.getUniqueId(), 0.4);
        fx(p, PotionEffectType.BLINDNESS, 7, 0);
        p.showTitle(Title.title(Component.text("ТЕБЯ ВЫРУБИЛО", NamedTextColor.DARK_GREEN).decorate(TextDecoration.BOLD), Component.text("...", NamedTextColor.GRAY), Title.Times.times(Duration.ofMillis(200), Duration.ofMillis(2500), Duration.ofMillis(500))));
        g.broadcast(Component.text("[ПВЗ] " + p.getName() + " не рассчитал и лёг. Проснётся в туалете", NamedTextColor.DARK_GREEN));
        g.later(50, () -> {
            if (!g.inGame(p)) return;
            p.teleport(new Location(g.w, g.b.xMin - 3.5, PvzBuild.Y, 25.5, 90, 40));
            fx(p, PotionEffectType.SLOWNESS, 30, 1);
            p.playSound(p.getLocation(), Sound.AMBIENT_UNDERWATER_EXIT, 1f, 0.7f);
            p.sendMessage(Component.text("[ПВЗ] Голова гудит, во рту картон. Рассол продают там же, где ты начал", NamedTextColor.GRAY));
        });
    }
    private static final String[] TRIP = {
            "[ПВЗ] ДЖЕКПОТ!!! %s выносит из казино 1000000 изумрудов", "[ПВЗ] Посылка 0000-00 просит, чтобы её не выдавали", "[ПВЗ] Козёл профсоюза добавил вас в друзья",
            "[ПВЗ] Кредитный менеджер стоит у вас за спиной. Не оборачивайтесь", "[ПВЗ] Начальник доволен вашей работой", "[ПВЗ] Охрана труда: нарушений нет. Вас тоже нет",
            "[ПВЗ] Едет машина с завозом! Внутри вы", "[ПВЗ] Унитаз №3 вышел на смену", "[ПВЗ] По кредиту накапало 9999. Теперь должны соседи"};
    void tick(long now) {
        if (now % 20 == 11) for (var it = promille.entrySet().iterator(); it.hasNext(); ) {       // выветривается: 1‰ за 50 секунд
            var e = it.next();
            e.setValue(e.getValue() - 0.02);
            if (e.getValue() <= 0) it.remove();
        }
        if (now % 10 != 4) return;
        for (Player p : g.players()) {
            UUID u = p.getUniqueId();
            if (level(p) >= 1 && R.nextInt(5) == 0 && p.getVelocity().getY() < 0.1)       // шатает
                p.setVelocity(p.getVelocity().add(new Vector((R.nextDouble() - 0.5) * 0.5, 0, (R.nextDouble() - 0.5) * 0.5)));
            Long c = crash.get(u);
            if (c != null && now >= c) { crash.remove(u); fx(p, PotionEffectType.SLOWNESS, 15, 1); p.sendActionBar(Component.text("Энергетик кончился. Ты тоже", NamedTextColor.GRAY)); }
            Long t = trip.get(u);
            if (t == null) continue;
            if (now >= t) { trip.remove(u); p.sendActionBar(Component.text("Вроде отпустило. Вроде", NamedTextColor.GREEN)); continue; }
            if (R.nextInt(9) == 0) p.sendMessage(Component.text(TRIP[R.nextInt(TRIP.length)].formatted(p.getName()), NamedTextColor.LIGHT_PURPLE));
            if (R.nextInt(7) == 0) {
                Sound[] s = {Sound.ENTITY_CREEPER_PRIMED, Sound.ENTITY_TNT_PRIMED, Sound.ENTITY_GOAT_SCREAMING_AMBIENT, Sound.BLOCK_IRON_DOOR_OPEN, Sound.ENTITY_VILLAGER_NO, Sound.AMBIENT_CAVE};
                p.playSound(p.getLocation().add((R.nextDouble() - 0.5) * 6, 0, (R.nextDouble() - 0.5) * 6), s[R.nextInt(s.length)], 0.9f, 0.7f + R.nextFloat() * 0.6f);
            }
        }
    }
    static String fmt(double v) { return String.format(Locale.ROOT, "%.1f", v); }
}
