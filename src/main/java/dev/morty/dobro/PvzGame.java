package dev.morty.dobro;

import io.papermc.paper.entity.TeleportFlag;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.block.Container;
import org.bukkit.block.data.BlockData;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Goat;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.Item;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.entity.Villager;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.io.File;
import java.time.Duration;
import java.util.*;

/** Мини-игра "ПВЗ": нормальная, без унижений. Ну почти. */
public final class PvzGame implements Listener {
    public static final String WORLD = "dobro_pvz";
    final DobroPlugin pl;
    public final World w;
    public final PvzBuild b;
    private final NamespacedKey KEY, RKEY, SKEY;
    private final Random R = new Random();
    private final File file;

    // ---- прогресс (сохраняется) ----
    public double rating = 4.0;
    public int served, returns, cancelled, returnsPending, debt, day;
    private final Map<String, Integer> lvl = new HashMap<>();
    private final Set<UUID> members = new HashSet<>();

    // ---- состояние смены ----
    long now, nextCustomerAt = 200, nextTruckAt = 200;
    private final Map<String, Order> orders = new LinkedHashMap<>();
    private final List<Customer> customers = new ArrayList<>();
    private final List<Helper> helpers = new ArrayList<>();
    private Villager upgrader;
    private TextDisplay board;
    final List<Entity> statics = new ArrayList<>();
    private final Map<UUID, Long> peeUntil = new HashMap<>();
    private final Set<UUID> peeHit = new HashSet<>();
    private final List<BlockDisplay> pee = new ArrayList<>();
    private final List<Long> peeBorn = new ArrayList<>();
    private final Truck truck = new Truck();
    private int helperRR;

    public PvzGame(DobroPlugin pl, World w, PvzBuild b) {
        this.pl = pl; this.w = w; this.b = b;
        this.KEY = new NamespacedKey(pl, "pvz_order");
        this.RKEY = new NamespacedKey(pl, "pvz_return");
        this.SKEY = new NamespacedKey(pl, "pvz_settings");
        this.file = new File(pl.getDataFolder(), "pvz.yml");
        PAYKEY = new NamespacedKey(pl, "pvz_payout");
        this.casino = new Casino(this);
        this.booze = new Booze(this);
        this.bankHouse = new BankHouse(this);
        load();
    }
    final Casino casino;
    final Booze booze;
    // ================================================================ касса: общая бочка под стойкой
    private static final String ANNEX = "a1";
    private String annex = "";
    private static final String BANKV = "b1";
    private String bankBuilt = "";
    final BankHouse bankHouse;
    private int cashSaved;
    private TextDisplay cashSign;
    /** Казино, алкомаркет и улица достраиваются один раз, склад и посылки при этом не трогаем. */
    public void ensureAnnex(boolean rebuilt) {
        if (rebuilt || !BANKV.equals(bankBuilt)) {
            b.buildBank();
            bankBuilt = BANKV;
            pl.getLogger().info("ПВЗ: построил банк у казино");
        }
        if (!rebuilt && ANNEX.equals(annex)) return;
        b.buildAnnex();
        annex = ANNEX;
        pl.getLogger().info("ПВЗ: построил казино и алкомаркет через дорогу");
    }
    private Inventory cashInv() { return b.cash().getType() == Material.BARREL && b.cash().getState(false) instanceof Container c ? c.getInventory() : null; }
    private int cashCount() {
        Inventory inv = cashInv();
        if (inv == null) return cashSaved;
        int n = 0;
        for (ItemStack it : inv.getContents()) if (it != null && it.getType() == Material.EMERALD) n += it.getAmount();
        return n;
    }
    private int cashTake(int n) {
        Inventory inv = cashInv();
        if (inv == null || n <= 0) return 0;
        int left = 0;
        for (ItemStack it : inv.removeItem(new ItemStack(Material.EMERALD, n)).values()) left += it.getAmount();
        updateCash();
        return n - left;
    }
    private void cashAdd(int n) {
        Inventory inv = cashInv();
        for (int left = inv == null ? 0 : n; left > 0; left -= 64)
            for (ItemStack it : inv.addItem(new ItemStack(Material.EMERALD, Math.min(64, left))).values()) w.dropItem(b.cash().getLocation().add(0.5, 1.2, 1.2), it).setUnlimitedLifetime(true);
        updateCash();
    }
    /** Табличка автора постройки: снаружи на боковой стене, справа от входа, если смотреть с улицы. Ставится заново, если её нет (например, после перестройки). */
    private void placeAuthorSign() {
        Block bl = w.getBlockAt(6, PvzBuild.Y + 3, 21);
        if (bl.getType() != Material.PALE_OAK_WALL_SIGN) bl.setBlockData(Bukkit.createBlockData("minecraft:pale_oak_wall_sign[facing=west]"), false);
        if (!(bl.getState() instanceof org.bukkit.block.Sign sign)) return;
        String[] t = {"==--==^^==--==", "Pick-up Point", "by ItsLittleRen", "--- (Snezhf) ---"};
        var side = sign.getSide(org.bukkit.block.sign.Side.FRONT);
        for (int i = 0; i < 4; i++) side.line(i, Component.text(t[i]));
        side.setColor(org.bukkit.DyeColor.PURPLE);
        side.setGlowingText(true);
        sign.setWaxed(true);
        sign.update(true, false);
    }
    private void placeCash() {
        if (cashInv() == null) {
            b.cash().setBlockData(Bukkit.createBlockData("minecraft:barrel[facing=south]"), false);
            cashAdd(cashSaved);
        }
        cashSign = w.spawn(new Location(w, PvzBuild.CASH[0] + 0.5, PvzBuild.Y + 0.12, PvzBuild.CASH[2] + 1.02, 0, 0), TextDisplay.class, t -> {
            t.setPersistent(false); t.setBillboard(Display.Billboard.FIXED); t.addScoreboardTag("pvz"); t.setBrightness(new Display.Brightness(15, 15)); t.setBackgroundColor(Color.fromARGB(200, 20, 60, 30));
            t.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(), new Vector3f(0.4f, 0.4f, 0.4f), new AxisAngle4f()));
        });
        statics.add(cashSign);
        updateCash();
    }
    private void updateCash() {
        if (cashSign != null) cashSign.text(Component.text("КАССА\n", NamedTextColor.GOLD).decorate(TextDecoration.BOLD).append(Component.text(cashCount() + " изумрудов", NamedTextColor.GREEN).decoration(TextDecoration.BOLD, false)));
    }
    // ---- клиент-вор ----
    public String forceThief() {
        String no = paused(); if (no != null) return no;
        if (cashCount() < 5) return "В кассе меньше 5 изумрудов, красть нечего";
        for (Customer c : customers) if (c.st == CS.UNPACKING && !c.angry2) { c.v.setInvisible(false); if (c.label != null) c.label.setViewRange(1f); steal(c); return "Клиент полез в кассу"; }
        return "Сейчас никто не распаковывает заказ. Выдай кому-нибудь посылку и повтори";
    }
    private void steal(Customer c) {
        c.st = CS.STEAL; c.table = -1; c.slot = -1;
        say(c, "Я только спросить...");
        c.walk.go(PvzBuild.CASH_SPOT[0], PvzBuild.CASH_SPOT[1], () -> {
            face(c.v, 180);
            later(16, () -> {
                if (!customers.contains(c) || c.st != CS.STEAL) return;
                int all = cashCount(), pct = 10 + R.nextInt(71);
                c.stolen = cashTake(Math.max(1, Math.round(all * pct / 100f)));
                if (c.stolen == 0) { say(c, "Пусто. Нищеброды"); leave(c); return; }
                c.hp = 3;
                w.playSound(b.cash().getLocation(), Sound.BLOCK_BARREL_OPEN, 1f, 0.7f);
                say(c, "Я НИЧЕГО НЕ БРАЛ\n(" + c.stolen + " изумрудов)");
                c.v.getEquipment().setItemInMainHand(new ItemStack(Material.EMERALD));
                c.v.setGlowing(true);
                shout("ВОР", "вынес из кассы " + c.stolen + " (" + pct + "%). бей ЛКМ, пока не ушёл", NamedTextColor.RED, Sound.BLOCK_BELL_USE, 0.6f);
                broadcast(Component.text("[ПВЗ] Клиент стащил из кассы " + c.stolen + " изумрудов и уходит. Дай ему в морду (ЛКМ, 3 раза)", NamedTextColor.RED));
                pl.getLogger().info("ПВЗ вор: взял " + c.stolen + " из " + all);
                c.walk.speed = 0.045;
                c.walk.go(PvzBuild.STREET[0], PvzBuild.STREET[1], () -> {
                    broadcast(Component.text("[ПВЗ] Вор ушёл и унёс " + c.stolen + " изумрудов. В казино пошёл, наверное", NamedTextColor.DARK_RED));
                    c.stolen = 0;
                    removeCustomer(c, true);
                    save();
                });
                save();
            });
        });
    }
    @EventHandler
    public void onHitThief(io.papermc.paper.event.player.PrePlayerAttackEntityEvent e) {
        if (!e.getAttacked().getScoreboardTags().contains("pvz_customer")) return;
        Customer c = customerOf(e.getAttacked());
        if (c == null || c.stolen <= 0) return;
        e.setCancelled(true);
        Location l = c.v.getLocation();
        c.v.playHurtAnimation(0);
        w.playSound(l, Sound.ENTITY_VILLAGER_HURT, 1f, 1f);
        if (--c.hp > 0) { say(c, c.hp == 2 ? "АЙ! Это мои!" : "Я КЛИЕНТ, Я ВСЕГДА ПРАВ"); return; }
        int n = c.stolen;
        c.stolen = 0;
        for (int left = n; left > 0; left -= 64) w.dropItem(l.clone().add(0, 0.6, 0), new ItemStack(Material.EMERALD, Math.min(64, left)));
        c.v.getEquipment().setItemInMainHand(null);
        c.v.setGlowing(false);
        say(c, "ДА ЗАБИРАЙТЕ");
        broadcast(Component.text("[ПВЗ] " + e.getPlayer().getName() + " выбил из вора " + n + " изумрудов. Подбери с пола", NamedTextColor.GREEN));
        c.walk.speed = 0.2;
        leave(c);
        save();
    }
    @EventHandler
    public void onDrink(org.bukkit.event.player.PlayerItemConsumeEvent e) {
        if (!e.getPlayer().getWorld().equals(w) || !booze.drink(e.getPlayer(), e.getItem())) return;
        e.setCancelled(true);   // бутылку забираем сами
        ItemStack it = e.getPlayer().getInventory().getItem(e.getHand());
        it.setAmount(it.getAmount() - 1);
        e.getPlayer().getInventory().setItem(e.getHand(), it);
    }
    @EventHandler
    public void onTable(org.bukkit.event.player.PlayerInteractEvent e) {
        if (e.getClickedBlock() == null || !e.getAction().isRightClick() || e.getHand() != org.bukkit.inventory.EquipmentSlot.HAND || !e.getClickedBlock().getWorld().equals(w)) return;
        if (casino.clickBlock(e.getPlayer(), e.getClickedBlock())) e.setCancelled(true);
    }

    // ================================================================ сохранение
    private void load() {
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        rating = y.getDouble("rating", 4.0);
        served = y.getInt("served"); returns = y.getInt("returns"); cancelled = y.getInt("cancelled"); debt = y.getInt("debt"); day = y.getInt("day"); refusals = y.getInt("wage-refusals"); loan = y.getInt("loan"); loanVisit = y.getInt("loan-visit"); casino.profit = y.getInt("casino"); cashSaved = y.getInt("cash"); annex = y.getString("annex", ""); bankBuilt = y.getString("bank-built", ""); bankHouse.load(y);
        if (y.isConfigurationSection("bank")) for (String k : y.getConfigurationSection("bank").getKeys(false)) try { bank.put(UUID.fromString(k), y.getInt("bank." + k)); } catch (Exception ignored) { }
        dropMode = y.getString("drop-mode", "casino");
        if (y.isConfigurationSection("airborne")) for (String k : y.getConfigurationSection("airborne").getKeys(false)) try { bankAdd(UUID.fromString(k), y.getInt("airborne." + k)); pl.getLogger().info("ПВЗ: вернул на счёт " + y.getInt("airborne." + k) + " с прошлой выплаты"); } catch (Exception ignored) { }
        if (y.isConfigurationSection("max-tasks")) for (String k : y.getConfigurationSection("max-tasks").getKeys(false)) try { maxTasks.put(UUID.fromString(k), y.getInt("max-tasks." + k)); } catch (Exception ignored) { }
        if (y.isConfigurationSection("levels")) for (String k : y.getConfigurationSection("levels").getKeys(false)) lvl.put(k, y.getInt("levels." + k));
        for (String s : y.getStringList("members")) try { members.add(UUID.fromString(s)); } catch (Exception ignored) { }
    }
    public void save() {
        YamlConfiguration y = new YamlConfiguration();
        y.set("rating", rating); y.set("served", served); y.set("returns", returns); y.set("cancelled", cancelled); y.set("debt", debt); y.set("day", day); y.set("wage-refusals", refusals); y.set("loan", loan); y.set("loan-visit", loanVisit); y.set("casino", casino.profit); y.set("cash", cashCount() + customers.stream().mapToInt(c -> c.stolen).sum()); y.set("annex", annex); y.set("bank-built", bankBuilt); bankHouse.save(y);
        y.set("dirty", !broken.isEmpty() || !flooded.isEmpty());   // упали посреди бедствия — при старте ПВЗ перестроится
        y.set("drop-mode", dropMode);
        for (var e : airborne.entrySet()) y.set("airborne." + e.getKey(), e.getValue());
        for (var e : bank.entrySet()) y.set("bank." + e.getKey(), e.getValue());
        for (var e : maxTasks.entrySet()) y.set("max-tasks." + e.getKey(), e.getValue());
        for (var e : lvl.entrySet()) y.set("levels." + e.getKey(), e.getValue());
        y.set("members", members.stream().map(UUID::toString).toList());
        y.set("built-version", builtVersion());
        try { y.save(file); } catch (Exception ex) { pl.getLogger().warning("pvz.yml: " + ex); }
    }
    public String builtVersion() { return "v2-" + b.rows + "x" + (b.sMax - b.sMin + 1); }
    public boolean needsBuild() { return YamlConfiguration.loadConfiguration(file).getBoolean("dirty") || !builtVersion().equals(YamlConfiguration.loadConfiguration(file).getString("built-version")); }

    // ================================================================ прокачка
    record Up(String id, String name, Material icon, int[] costs, String desc) { }
    private static int[] adsCosts() { int[] c = new int[20]; for (int i = 0; i < 20; i++) c[i] = 10 + 5 * i; return c; }
    private static final List<Up> UPS = List.of(
            new Up("slots", "Одновременные заказы", Material.SMOOTH_QUARTZ_STAIRS, new int[]{10, 25, 60, 90, 140, 170, 200, 230, 260}, "+1 место у кассы (до 10)"),
            new Up("pockets", "Глубина карманов", Material.BUNDLE, new int[]{20, 35, 35, 40, 40, 40, 40, 40, 40, 45}, "+3 заказа в инвентаре (и при разгрузке)"),
            new Up("ads", "Реклама", Material.BELL, adsCosts(), "клиенты приходят на 5 сек чаще"),
            new Up("scanner", "Сканер", Material.SPYGLASS, new int[]{30}, "путь из частиц к нужной посылке и к ячейке"),
            new Up("helpers", "Помощник обслуживания", Material.VILLAGER_SPAWN_EGG, new int[]{90, 90}, "выдаёт заказы или раскладывает склад (ПКМ по нему)"),
            new Up("hspeed", "Помощник: скорость ходьбы", Material.SUGAR, new int[]{25, 25, 25, 25, 25, 25, 25, 25}, "помощники ходят быстрее"),
            new Up("hpockets", "Помощник: карманы", Material.LEATHER, new int[]{50, 50, 50}, "+1 заказ за ходку у помощника"),
            new Up("coffee", "Кофемашина", Material.COCOA_BEANS, new int[]{40}, "Скорость I всей смене"),
            new Up("cooler", "Кулер с водой", Material.WATER_BUCKET, new int[]{30, 50, 80}, "+15 сек терпения клиентам"),
            new Up("board", "Табло заказов", Material.OAK_SIGN, new int[]{20}, "сбоку экрана: кто на кассе и в какой ячейке"));
    private static final int[] UP_SLOTS = {10, 11, 12, 13, 14, 15, 16, 19, 20, 21};
    /** Цена уровня: из конфига (pvz.prices.<id>), а если там пусто — встроенная. */
    private int cost(Up u, int level) {
        List<Integer> l = pl.cfg().getIntegerList("pvz.prices." + u.id);
        return level < l.size() ? Math.max(0, l.get(level)) : u.costs[level];
    }
    public int lv(String id) { return lvl.getOrDefault(id, 0); }
    private int slotsActive() { return 1 + lv("slots"); }
    private int pocketCap() { return 1 + 3 * lv("pockets"); }
    private long customerInterval() { return Math.max(20, 120 - 5 * lv("ads")) * 20L; }
    private double patience() { return pl.cfg().getDouble("pvz.patience-seconds", 90) + 15 * lv("cooler"); }

    public static final class UpHolder implements InventoryHolder {
        Inventory inv;
        @Override public Inventory getInventory() { return inv; }
    }
    private void openUpgrades(Player p) {
        UpHolder h = new UpHolder();
        Inventory inv = Bukkit.createInventory(h, 27, Component.text("Завхоз · прокачка ПВЗ"));
        h.inv = inv;
        ItemStack pane = item(Material.GRAY_STAINED_GLASS_PANE, Component.text(" "), List.of());
        for (int i = 0; i < 27; i++) inv.setItem(i, pane);
        int[] slots = UP_SLOTS;
        for (int i = 0; i < UPS.size(); i++) {
            Up u = UPS.get(i);
            int l = lv(u.id), max = u.costs.length;
            List<Component> lore = new ArrayList<>();
            lore.add(Component.text(u.desc, NamedTextColor.GRAY));
            lore.add(Component.text("Уровень: " + l + "/" + max, NamedTextColor.WHITE));
            if (u.id.equals("hspeed") || u.id.equals("hpockets")) if (lv("helpers") == 0) lore.add(Component.text("Сначала купи помощника", NamedTextColor.RED));
            lore.add(l >= max ? Component.text("МАКСИМУМ", NamedTextColor.GOLD) : Component.text("Цена: " + cost(u, l) + " изумрудов", NamedTextColor.GREEN));
            inv.setItem(slots[i], item(u.icon, Component.text(u.name, NamedTextColor.YELLOW).decorate(TextDecoration.BOLD), lore));
        }
        inv.setItem(22, item(Material.EMERALD, Component.text("ПВЗ: " + fmt(rating) + " ★", NamedTextColor.GOLD).decorate(TextDecoration.BOLD), List.of(
                Component.text("Выдано: " + served + " · возвратов всего: " + returns + " · отмен: " + cancelled, NamedTextColor.GRAY),
                Component.text("Клиенты каждые " + customerInterval() / 20 + " сек, мест у кассы: " + slotsActive(), NamedTextColor.GRAY),
                Component.text("Карманы: " + pocketCap() + " · терпение: " + (int) patience() + " сек", NamedTextColor.GRAY))));
        if (loan > 0) inv.setItem(23, repayItem(p));
        p.openInventory(inv);
        p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_BURP, 1f, 0.8f);
    }
    private void buy(Player p, int rawSlot) {
        if (rawSlot == 23 && loan > 0) { repay(p); Bukkit.getScheduler().runTask(pl, () -> openUpgrades(p)); return; }
        int[] slots = UP_SLOTS;
        int idx = -1;
        for (int i = 0; i < slots.length; i++) if (slots[i] == rawSlot) idx = i;
        if (idx < 0 || idx >= UPS.size()) return;
        Up u = UPS.get(idx);
        int l = lv(u.id);
        if (l >= u.costs.length) { p.sendActionBar(Component.text("Уже максимум", NamedTextColor.GOLD)); return; }
        if ((u.id.equals("hspeed") || u.id.equals("hpockets")) && lv("helpers") == 0) { p.sendActionBar(Component.text("Сначала купи помощника", NamedTextColor.RED)); return; }
        if (debt > 0) {   // сначала долги
            int t = takeEmeralds(p, debt);
            t += cashTake(debt - t);
            debt -= t;
            save();
            if (debt > 0) { p.sendActionBar(Component.text("За ПВЗ долг по штрафам: ещё " + debt + " изумрудов. Сначала он, потом прокачка", NamedTextColor.RED)); p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 1f, 0.6f); return; }
            broadcast(Component.text("[ПВЗ] Долг по штрафам закрыт", NamedTextColor.GREEN));
        }
        int cost = cost(u, l);
        if (emeraldsOn(p) + cashCount() < cost) {
            p.sendActionBar(Component.text("Не хватает изумрудов даже с кассой: нужно " + cost, NamedTextColor.RED));
            p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 1f, 0.6f);
            return;
        }
        int own = takeEmeralds(p, cost), fromCash = cashTake(cost - own);
        lvl.put(u.id, l + 1);
        save();
        p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1f, 1.4f);
        p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_BURP, 1f, 1.2f);
        broadcast(Component.text("[ПВЗ] ", NamedTextColor.GOLD).append(Component.text(p.getName() + " прокачал «" + u.name + "» до " + (l + 1) + (fromCash > 0 ? " (из кассы " + fromCash + ")" : ""), NamedTextColor.WHITE)));
        if (u.id.equals("helpers")) { spawnHelpers(); if (strike) p.sendMessage(Component.text("[ПВЗ] Нового помощника отговорили остальные. Выйдет после закрытия", NamedTextColor.GRAY)); }
        Bukkit.getScheduler().runTask(pl, () -> openUpgrades(p));
    }

    // ================================================================ посылки
    final class Order {
        final String code;
        final Block cell;
        Object where;          // "TRUCK" | Block | UUID(игрок) | Helper | Item | null
        boolean done, fragile, broken;
        Customer reserved;
        Order(String code, Block cell) { this.code = code; this.cell = cell; }
    }
    private ItemStack parcelItem(Order o) {
        ItemStack it = new ItemStack(o.broken ? Material.YELLOW_SHULKER_BOX : o.fragile ? Material.LIGHT_BLUE_SHULKER_BOX : Material.BROWN_SHULKER_BOX);
        ItemMeta m = it.getItemMeta();
        m.displayName(Component.text((o.broken ? "СЛОМАННЫЙ заказ " : o.fragile ? "Хрупкий заказ " : "Заказ ") + o.code, o.broken ? NamedTextColor.RED : o.fragile ? NamedTextColor.AQUA : NamedTextColor.GOLD).decoration(TextDecoration.ITALIC, false));
        List<Component> lore = new ArrayList<>();
        lore.add(Component.text("Ячейка: " + b.address(o.cell), NamedTextColor.WHITE).decoration(TextDecoration.ITALIC, false));
        if (o.broken) lore.add(Component.text("Внутри что-то звенит. Клиенту не понравится", NamedTextColor.RED).decoration(TextDecoration.ITALIC, false));
        else if (o.fragile) lore.add(Component.text("ХРУПКОЕ: не бегать, не прыгать, не кидать!", NamedTextColor.AQUA).decoration(TextDecoration.ITALIC, false));
        lore.add(Component.text("ПКМ по клиенту — выдать", NamedTextColor.DARK_GRAY));
        m.lore(lore);
        m.getPersistentDataContainer().set(KEY, PersistentDataType.STRING, o.code);
        it.setItemMeta(m);
        return it;
    }
    // кто сейчас в прыжке
    private final Set<UUID> jumping = new HashSet<>();
    @EventHandler
    public void onJump(com.destroystokyo.paper.event.player.PlayerJumpEvent e) { if (e.getPlayer().getWorld().equals(w)) jumping.add(e.getPlayer().getUniqueId()); }
    private boolean hasFragile(Player p) {
        for (ItemStack it : p.getInventory().getContents()) if (it != null && it.getType() == Material.LIGHT_BLUE_SHULKER_BOX && isParcel(it)) return true;
        return false;
    }
    /** Каждый тик бега или прыжка — шанс, что одна из хрупких посылок не выживет. */
    private void fragileTick() {
        double chance = pl.cfg().getDouble("pvz.fragile-break-chance", 0.05);
        for (Player p : players()) {
            boolean air = jumping.contains(p.getUniqueId());
            if (!p.isSprinting() && !air) continue;
            if (hasFragile(p) && R.nextDouble() < chance) {
                List<Integer> slots = new ArrayList<>();
                for (int i = 0; i < p.getInventory().getSize(); i++) { ItemStack it = p.getInventory().getItem(i); if (it != null && it.getType() == Material.LIGHT_BLUE_SHULKER_BOX && isParcel(it)) slots.add(i); }
                int slot = slots.get(R.nextInt(slots.size()));
                Order o = orders.get(codeOf(p.getInventory().getItem(slot)));
                if (o != null) { breakParcel(p, o); p.getInventory().setItem(slot, parcelItem(o)); }
            }
            if (air && ((Entity) p).isOnGround()) jumping.remove(p.getUniqueId());
        }
    }
    private void breakParcel(Player p, Order o) {
        o.broken = true;
        p.playSound(p.getLocation(), Sound.BLOCK_GLASS_BREAK, 1f, 0.8f);
        p.sendMessage(Component.text("[ПВЗ] *дзынь* Хрупкий заказ " + o.code + " разбился", NamedTextColor.RED));
    }
    /** Клиент получил осколки: злится, кидает обратно, оставляет отзыв. */
    private void serveBroken(Customer c, UUID by) {
        rating = clamp(rating - 0.3);
        c.order.done = true;
        c.order.where = null;
        orders.remove(c.order.code);
        c.assigned = null;
        if (c.claimedBy != null) { c.claimedBy.jobs.remove(c); c.claimedBy = null; }
        w.playSound(c.v.getLocation(), Sound.ENTITY_GOAT_SCREAMING_AMBIENT, 1.2f, 0.8f);
        broadcast(Component.text("[ПВЗ] Клиенту выдали сломанный заказ " + c.order.code + ". Рейтинг −0.3", NamedTextColor.RED));
        throwReturn(c, by == null ? null : Bukkit.getPlayer(by));
        say(c, "ЭТО ЧТО ЗА ОСКОЛКИ?! ЗАБИРАЙТЕ!!");
        leave(c);
        save();
    }
    private void throwReturn(Customer c, Player to) {
        returns++;
        ItemStack ret = returnItem(c.order.code);
        if (to != null && inGame(to) && parcelsOn(to) < pocketCap() && to.getInventory().addItem(ret).isEmpty()) {
            to.playSound(to.getLocation(), Sound.ENTITY_ITEM_PICKUP, 1f, 0.6f);
            to.sendActionBar(Component.text("Клиент швырнул в тебя возврат. Сундук у входа на склад → потом в машину", NamedTextColor.RED));
        } else dropAtStaff(ret);
        broadcast(Component.text("[ПВЗ] Возврат " + c.order.code + ": отнеси в сундук у входа на склад, потом в машину (+1)", NamedTextColor.GRAY));
    }
    public String codeOf(ItemStack it) {
        if (it == null || !it.hasItemMeta()) return null;
        return it.getItemMeta().getPersistentDataContainer().get(KEY, PersistentDataType.STRING);
    }
    public boolean isParcel(ItemStack it) { return codeOf(it) != null; }
    public boolean isReturn(ItemStack it) { return it != null && it.hasItemMeta() && it.getItemMeta().getPersistentDataContainer().has(RKEY); }
    private ItemStack returnItem(String code) {
        ItemStack it = new ItemStack(Material.RED_SHULKER_BOX);
        ItemMeta m = it.getItemMeta();
        m.displayName(Component.text("Возврат " + code, NamedTextColor.RED).decoration(TextDecoration.ITALIC, false));
        m.lore(List.of(Component.text("Положи в сундук у входа на склад,", NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false),
                Component.text("а когда приедет машина — в прицеп (+1 изумруд)", NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false)));
        m.getPersistentDataContainer().set(RKEY, PersistentDataType.STRING, code);
        it.setItemMeta(m);
        return it;
    }
    private int parcelsOn(Player p) {
        int n = 0;
        for (ItemStack it : p.getInventory().getContents()) if (isParcel(it) || isReturn(it)) n++;
        if (isParcel(p.getItemOnCursor()) || isReturn(p.getItemOnCursor())) n++;
        return n;
    }
    /** Возвраты в прицепе: забираем, платим +1. */
    private void consumeReturns(Inventory inv, Player payTo) {
        int n = 0;
        for (int i = 0; i < inv.getSize(); i++) if (isReturn(inv.getItem(i))) { n += inv.getItem(i).getAmount(); inv.setItem(i, null); }
        if (n == 0) return;
        truck.returnsTaken += n;
        pay(payTo, n, "Возвраты сданы в машину: +" + n + " изумруд(ов)");
    }
    void pay(Player to, int n, String msg) {
        if (to == null || !inGame(to)) { List<Player> ps = players(); if (ps.isEmpty()) return; to = ps.get(helperRR++ % ps.size()); }
        int toDebt = Math.min(debt, n);
        debt -= toDebt; n -= toDebt;
        payOut(to, n);
        to.playSound(to.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1f, 1.2f);
        to.sendActionBar(Component.text(msg + (toDebt > 0 ? " (−" + toDebt + " в счёт штрафов)" : ""), NamedTextColor.GREEN));
    }
    int dayNow() { return day; }
    double ratingNow() { return rating; }
    boolean hasCard(Player p) { return bankHouse.cards.contains(p.getUniqueId()); }
    // ---- личный счёт: сюда падает всё, что не влезло в карманы. Тратится сам, когда карманы пустые ----
    final Map<UUID, Integer> bank = new HashMap<>();
    int bankOf(Player p) { return bank.getOrDefault(p.getUniqueId(), 0); }
    void bankAdd(UUID u, int n) { if (n > 0) bank.put(u, (int) Math.min(1_000_000_000L, (long) bank.getOrDefault(u, 0) + n)); }
    int bankTake(Player p, int n) {
        int got = Math.max(0, Math.min(n, bankOf(p))), rest = bankOf(p) - got;
        if (rest > 0) bank.put(p.getUniqueId(), rest); else bank.remove(p.getUniqueId());
        return got;
    }
    static int pocketRoom(Player p) {
        int room = 0;
        for (ItemStack it : p.getInventory().getStorageContents()) room += it == null || it.getType().isAir() ? 64 : it.isSimilar(new ItemStack(Material.EMERALD)) ? Math.max(0, 64 - it.getAmount()) : 0;
        return room;
    }
    /** Выдать изумруды: в карманы, а остаток на счёт — на пол больше ничего не падает и не пропадает. */
    void credit(Player p, int n) {
        int hand = Math.min(n, pocketRoom(p));
        for (int left = hand; left > 0; left -= 64) p.getInventory().addItem(new ItemStack(Material.EMERALD, Math.min(64, left)));
        if (n <= hand) return;
        bankAdd(p.getUniqueId(), n - hand);
        p.sendMessage(Component.text("[БАНК] В карманы не влезло " + (n - hand) + (hasCard(p) ? ", упало на карту. Там " + bankOf(p) : ", лежит у нас замороженным. Всего " + bankOf(p) + ". Откройте карту: банк слева от казино"), NamedTextColor.GOLD));
        save();
    }
    // ---- куда падает выигрыш, который не влез в карманы ----
    static final List<String> DROP_MODES = List.of("casino", "drop-one", "drop-all", "drop-nuke");
    private String dropMode = "casino";
    private static final class Payout { UUID owner; Location at; int left; boolean nuke; }
    private final ArrayDeque<Payout> payouts = new ArrayDeque<>();
    /** Сколько чьих денег сейчас в воздухе и на полу. Лежит в pvz.yml: если сервер не пережил выплату, при запуске вернётся на счёт. */
    private final Map<UUID, Integer> airborne = new HashMap<>();
    private final NamespacedKey PAYKEY;
    String setDropMode(String m) {
        if (!DROP_MODES.contains(m)) return "Сейчас: " + dropMode + ". Бывает: " + String.join(", ", DROP_MODES);
        dropMode = m;
        save();
        return "Не влезло в карманы → " + switch (m) { case "casino" -> "на счёт, тихо и культурно"; case "drop-one" -> "на пол одной штукой"; case "drop-all" -> "на пол по стаку. Удачи"; default -> "ЯДЕРНЫЙ ВЗРЫВ. Было приятно познакомиться"; };
    }
    private void payOut(Player p, int n) {
        int over = n - Math.min(n, pocketRoom(p));
        if (over == 0 || dropMode.equals("casino")) { credit(p, n); return; }
        if (n > over) credit(p, n - over);
        airborne.merge(p.getUniqueId(), over, Integer::sum);
        save();
        if (dropMode.equals("drop-one")) {
            payItem(p.getUniqueId(), p.getLocation(), over, new Vector(0, 0.1, 0));
            p.sendMessage(Component.text("[ПВЗ] Не влезло " + over + ". Лежит под ногами одной штукой", NamedTextColor.GOLD));
            return;
        }
        Payout x = new Payout();
        x.owner = p.getUniqueId(); x.at = p.getLocation(); x.left = over; x.nuke = dropMode.equals("drop-nuke");
        payouts.add(x);
        shout(x.nuke ? "ВЫПЛАТА НАЛИЧНЫМИ" : "КАССИР ВЫСЫПАЕТ", (over + 63) / 64 + " стаков. прощай, FPS", NamedTextColor.GREEN, x.nuke ? Sound.ENTITY_GENERIC_EXPLODE : Sound.BLOCK_BARREL_OPEN, 0.6f);
        if (x.nuke) w.spawnParticle(Particle.EXPLOSION_EMITTER, x.at, 5, 1.5, 1, 1.5, 0);
    }
    private void payItem(UUID owner, Location at, int amount, Vector v) {
        ItemStack it = new ItemStack(Material.EMERALD);
        it.setAmount(amount);
        w.dropItem(at, it, d -> {
            d.setPersistent(false);        // в файл мира не попадает, иначе он больше не загрузится
            d.setPickupDelay(20);
            d.setVelocity(v);
            d.getPersistentDataContainer().set(PAYKEY, PersistentDataType.STRING, owner.toString());
        });
    }
    private void payoutTick() {
        Payout x = payouts.peek();
        if (x != null) {
            for (int i = pl.cfg().getInt("pvz.payout-stacks-per-tick", 400); i > 0 && x.left > 0; i--) {
                int k = Math.min(64, x.left);
                x.left -= k;
                double a = R.nextDouble() * 2 * Math.PI, sp = x.nuke ? 0.2 + R.nextDouble() * 1.3 : R.nextDouble() * 0.12;
                payItem(x.owner, x.at.clone().add(0, 1, 0), k, new Vector(Math.cos(a) * sp, x.nuke ? 0.3 + R.nextDouble() * 0.9 : 0.2, Math.sin(a) * sp));
            }
            if (x.left <= 0) payouts.poll();
        }
        if (now % 100 == 7 && !airborne.isEmpty()) save();
    }
    private static UUID payOwner(PersistentDataContainer c, NamespacedKey k) { String s = c.get(k, PersistentDataType.STRING); return s == null ? null : UUID.fromString(s); }
    private void landed(UUID u, int n) { airborne.computeIfPresent(u, (k, v) -> v > n ? v - n : null); }
    @EventHandler(priority = org.bukkit.event.EventPriority.MONITOR, ignoreCancelled = true)
    public void onPayPickup(org.bukkit.event.entity.EntityPickupItemEvent e) {
        UUID u = payOwner(e.getItem().getPersistentDataContainer(), PAYKEY);
        if (u != null) landed(u, e.getItem().getItemStack().getAmount() - e.getRemaining());
    }
    @EventHandler
    public void onPayMerge(org.bukkit.event.entity.ItemMergeEvent e) {
        if (e.getEntity().getPersistentDataContainer().has(PAYKEY) || e.getTarget().getPersistentDataContainer().has(PAYKEY)) e.setCancelled(true);
    }
    /** Пролежало 5 минут, улетело в пустоту или сгорело — возвращается хозяину на счёт. */
    @EventHandler
    public void onPayGone(org.bukkit.event.entity.EntityRemoveEvent e) {
        if (!(e.getEntity() instanceof Item it) || !it.getPersistentDataContainer().has(PAYKEY)) return;
        switch (e.getCause()) { case DESPAWN, OUT_OF_WORLD, DEATH, UNLOAD, EXPLODE -> { } default -> { return; } }
        UUID u = payOwner(it.getPersistentDataContainer(), PAYKEY);
        landed(u, it.getItemStack().getAmount());
        bankAdd(u, it.getItemStack().getAmount());
    }
    /** Пылесос: все изумруды с пола. Выплаты — хозяевам, остальные — тому, кто пылесосил (из консоли — поровну всем, кто на смене). */
    String vacuum(Player who, boolean payoutsOnly) {
        long sum = 0; int n = 0, loose = 0;
        for (Payout x : payouts) { bankAdd(x.owner, x.left); landed(x.owner, x.left); sum += x.left; }
        payouts.clear();
        for (Item it : w.getEntitiesByClass(Item.class)) {
            if (it.getItemStack().getType() != Material.EMERALD) continue;
            UUID u = payOwner(it.getPersistentDataContainer(), PAYKEY);
            int k = it.getItemStack().getAmount();
            if (u != null) { bankAdd(u, k); landed(u, k); }
            else if (payoutsOnly) continue;
            else loose += k;
            sum += k; n++;
            it.remove();
        }
        if (loose > 0) {       // из консоли — поровну на счета тех, кто на смене; если никого, то первому из работников
            List<UUID> to = who != null ? List.of(who.getUniqueId()) : !players().isEmpty() ? players().stream().map(Player::getUniqueId).toList() : members.stream().limit(1).toList();
            if (to.isEmpty()) cashAdd(loose);
            for (int i = 0; i < to.size(); i++) bankAdd(to.get(i), loose / to.size() + (i < loose % to.size() ? 1 : 0));
        }
        save();
        return "Пылесос собрал " + sum + " изумрудов, убрал куч: " + n;
    }
    int takeEmeralds(Player p, int n) {
        if (n <= 0) return 0;
        int got = pocketTake(p, n);
        return got + (hasCard(p) ? bankTake(p, n - got) : 0);   // без карты счёт заморожен
    }
    int pocketTake(Player p, int n) {
        int left = 0;
        if (n > 0) for (ItemStack it : p.getInventory().removeItem(new ItemStack(Material.EMERALD, n)).values()) left += it.getAmount();
        return n - left;
    }
    /** Штраф: с одного (who) или поровну со всех. Чего не хватило — в долг, он гасится с будущих доходов. */
    private void fine(Player who, int n, String reason) {
        List<Player> ps = who != null ? List.of(who) : players();
        int taken = 0;
        boolean any = true;
        while (taken < n && any && !ps.isEmpty()) {
            any = false;
            for (Player p : ps) if (taken < n && takeEmeralds(p, 1) == 1) { taken++; any = true; }
        }
        int rest = n - taken;
        debt += rest;
        totalFines += n;
        broadcast(Component.text("[ПВЗ] " + reason + ". Штраф " + n + " изумрудов" + (rest > 0 ? " (не хватило " + rest + " — записал в долг, всего долг " + debt + ")" : ""), NamedTextColor.RED));
        for (Player p : ps) p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 1f, 0.5f);
        save();
    }
    private int totalFines;
    private String newCode() {
        String c;
        do { c = (1000 + R.nextInt(9000)) + "-" + (10 + R.nextInt(90)); } while (orders.containsKey(c));
        return c;
    }
    /** Где посылка физически. Если не знаем — ищем. */
    private Object locate(Order o) {
        if (o.where instanceof Block blk) {
            if (blk.getState(false) instanceof Container c) for (ItemStack it : c.getInventory().getContents()) if (o.code.equals(codeOf(it))) return blk;
            o.where = null;
        }
        if (o.where instanceof Item it && it.isValid()) return it;
        if (o.where instanceof Helper || "TRUCK".equals(o.where)) return o.where;
        for (Container ch : returnChests()) for (ItemStack it : ch.getInventory().getContents()) if (o.code.equals(codeOf(it))) { o.where = ch.getBlock(); return o.where; }
        for (Player p : w.getPlayers()) {
            for (ItemStack it : p.getInventory().getContents()) if (o.code.equals(codeOf(it))) { o.where = p.getUniqueId(); return o.where; }
            if (o.code.equals(codeOf(p.getItemOnCursor()))) { o.where = p.getUniqueId(); return o.where; }
        }
        for (Item it : w.getEntitiesByClass(Item.class)) if (o.code.equals(codeOf(it.getItemStack()))) { o.where = it; return it; }
        o.where = null;
        return null;
    }
    private void rescan(Inventory inv, Object key) {
        Set<String> present = new HashSet<>();
        for (ItemStack it : inv.getContents()) { String c = codeOf(it); if (c != null) present.add(c); }
        for (Order o : orders.values()) {
            if (o.done) continue;
            boolean here = present.contains(o.code);
            if (here) o.where = key;
            else if (Objects.equals(o.where, key)) o.where = null;
        }
    }
    private List<Container> returnChests() {
        List<Container> out = new ArrayList<>();
        int[] rc = PvzBuild.RETURN_CHEST;
        for (int dy = 0; dy <= 1; dy++) if (w.getBlockAt(rc[0], rc[1] + dy, rc[2]).getState(false) instanceof Container c) out.add(c);
        return out;
    }
    private int returnsInChests() {
        int n = 0;
        for (Container c : returnChests()) for (ItemStack it : c.getInventory().getContents()) if (isReturn(it)) n += it.getAmount();
        return n;
    }
    /** Все возвраты, которые ещё не уехали: сундуки, карманы, пол, руки помощников. */
    private int countReturns() {
        int n = returnsInChests();
        for (Player p : players()) for (ItemStack it : p.getInventory().getContents()) if (isReturn(it)) n += it.getAmount();
        for (Item it : w.getEntitiesByClass(Item.class)) if (isReturn(it.getItemStack())) n++;
        for (Helper h : helpers) n += h.returnsHeld;
        return n;
    }
    private int[] standAt(Block bl) { return b.isCell(bl) ? b.standCell(bl.getX(), bl.getZ()) : new int[]{PvzBuild.RETURN_CHEST[0] + 1, PvzBuild.RETURN_CHEST[2]}; }
    private String addr(Block bl) { return b.isCell(bl) ? b.address(bl) : "сундук возвратов"; }
    private void removeParcelEverywhere(Order o) {
        Object loc = locate(o);
        if (loc instanceof Block blk && blk.getState(false) instanceof Container c) strip(c.getInventory(), o.code);
        else if (loc instanceof UUID u && Bukkit.getPlayer(u) != null) {
            Player p = Bukkit.getPlayer(u);
            strip(p.getInventory(), o.code);
            if (o.code.equals(codeOf(p.getItemOnCursor()))) p.setItemOnCursor(null);
        } else if (loc instanceof Item it) it.remove();
        else if ("TRUCK".equals(loc)) { strip(truck.inv, o.code); truck.backlog.remove(o); }
        else if (loc instanceof Helper h) h.carrying.remove(o);
        o.where = null;
    }
    private void strip(Inventory inv, String code) {
        for (int i = 0; i < inv.getSize(); i++) if (code.equals(codeOf(inv.getItem(i)))) inv.setItem(i, null);
    }

    // ================================================================ движение NPC
    final class Walker {
        final Entity e;
        final Deque<Location> pts = new ArrayDeque<>();
        double speed;
        Runnable done;
        Walker(Entity e, double speed) { this.e = e; this.speed = speed; }
        void go(double tx, double tz, Runnable then) {
            pts.clear();
            Location l = e.getLocation();
            pts.addAll(b.path(l.getX(), l.getZ(), tx, tz));
            done = then;
        }
        void goInto(double fx, double fz, double tx, double tz, Runnable then) {
            go(fx, fz, then);
            pts.add(new Location(w, tx, PvzBuild.Y, tz));
        }
        boolean moving() { return !pts.isEmpty(); }
        void tick() {
            if (pts.isEmpty() || !e.isValid()) return;
            Location cur = e.getLocation();
            Location tgt = pts.peekFirst();
            double dx = tgt.getX() - cur.getX(), dz = tgt.getZ() - cur.getZ();
            double d = Math.sqrt(dx * dx + dz * dz);
            Location next;
            if (d <= speed) { next = tgt.clone(); pts.pollFirst(); }
            else next = cur.clone().add(dx / d * speed, 0, dz / d * speed);
            next.setY(PvzBuild.Y);
            if (d > 1e-3) { next.setYaw((float) Math.toDegrees(Math.atan2(-dx, dz))); next.setPitch(0); }
            else { next.setYaw(cur.getYaw()); }
            e.teleport(next, TeleportFlag.EntityState.RETAIN_PASSENGERS);
            if (pts.isEmpty() && done != null) { Runnable r = done; done = null; r.run(); }
        }
    }
    private void face(Entity e, float yaw) {
        Location l = e.getLocation(); l.setYaw(yaw); l.setPitch(0);
        e.teleport(l, TeleportFlag.EntityState.RETAIN_PASSENGERS);
    }
    Villager npc(Location l, Villager.Profession prof, Villager.Type type, String tag) {
        return w.spawn(l, Villager.class, v -> {
            v.setAI(false); v.setInvulnerable(true); v.setPersistent(false); v.setRemoveWhenFarAway(false);
            v.setProfession(prof); v.setVillagerType(type); v.setVillagerLevel(5);
            v.setRotation(l.getYaw(), 0);
            v.addScoreboardTag("pvz"); v.addScoreboardTag(tag);
        });
    }
    TextDisplay label(Entity rider, Component text, float scale) {
        TextDisplay t = w.spawn(rider.getLocation(), TextDisplay.class, d -> {
            d.setPersistent(false); d.setBillboard(Display.Billboard.CENTER); d.setAlignment(TextDisplay.TextAlignment.CENTER);
            d.text(text); d.setLineWidth(150); d.addScoreboardTag("pvz");
            d.setTransformation(new Transformation(new Vector3f(0, 0.25f, 0), new AxisAngle4f(), new Vector3f(scale, scale, scale), new AxisAngle4f()));
        });
        rider.addPassenger(t);
        return t;
    }

    // ================================================================ клиенты
    enum CS { WALK_IN, QUEUE, TO_SLOT, AT_COUNTER, TO_TABLE, UNPACKING, STUCK, RAGE, STEAL, LEAVING }
    final class Customer {
        Villager v; TextDisplay label; Walker walk;
        Order order; CS st = CS.WALK_IN;
        int slot = -1, queueSpot = -1, table = -1;
        long counterSince, until;
        UUID servedBy; double servedFrac; boolean angry;
        Helper claimedBy;
        UUID assigned; long assignedAt;   // чей это заказ среди игроков
        Location shrinkAt;
        boolean angry2;          // злой клиент-козёл
        double patienceOverride;
        long stuckSince;
        final long born = now;   // с какого момента ждёт
        int stolen, hp;          // клиент-вор
        String fakeCode = "0000-00", fakeCell = "?";
    }
    private static final double[][] QUEUE = PvzBuild.QUEUE;
    private void spawnCustomer(Order o) {
        Location l = new Location(w, 4.5 + R.nextInt(11), PvzBuild.Y, 5.5 + R.nextInt(6), 0, 0);   // по всей улице, а не из одной точки
        Villager.Profession[] profs = {Villager.Profession.NONE, Villager.Profession.FARMER, Villager.Profession.LIBRARIAN, Villager.Profession.CLERIC,
                Villager.Profession.FISHERMAN, Villager.Profession.SHEPHERD, Villager.Profession.MASON, Villager.Profession.CARTOGRAPHER};
        Villager.Type[] types = {Villager.Type.PLAINS, Villager.Type.DESERT, Villager.Type.SAVANNA, Villager.Type.SNOW, Villager.Type.SWAMP, Villager.Type.TAIGA, Villager.Type.JUNGLE};
        Customer c = new Customer();
        c.v = npc(l, profs[R.nextInt(profs.length)], types[R.nextInt(types.length)], "pvz_customer");
        c.label = label(c.v, Component.text("Заказ " + o.code, NamedTextColor.WHITE), 0.7f);
        c.walk = new Walker(c.v, now < ponosUntil ? 0.2 + R.nextDouble() * 0.06 : 0.12 + R.nextDouble() * 0.04);
        c.order = o;
        o.reserved = c;
        customers.add(c);
        for (Player p : players()) p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, 0.5f, 1.6f); // дзынь, клиент
    }
    private int freeSlot() {
        for (int i = 0; i < slotsActive(); i++) {
            final int si = i;
            if (customers.stream().noneMatch(c -> c.slot == si)) return i;
        }
        return -1;
    }
    private long nextTired;
    private long tiredAfter() { return (long) (pl.cfg().getDouble("pvz.queue-tired-minutes", 4) * 1200); }
    private double tiredPenalty() { return pl.cfg().getDouble("pvz.queue-tired-penalty", 0.1); }
    private boolean tired(Customer c) { return (c.st == CS.QUEUE || c.st == CS.WALK_IN) && now - c.born > tiredAfter(); }
    private void customersLogic() {
        // очередь → места у кассы
        List<Customer> waiting = customers.stream().filter(c -> c.st == CS.QUEUE || c.st == CS.WALK_IN).toList();
        for (Customer c : waiting) {
            int s = freeSlot();
            if (s < 0) break;
            c.slot = s; c.queueSpot = -1; c.st = CS.TO_SLOT;
            double[] sl = PvzBuild.SLOTS[s];
            c.walk.go(sl[0], sl[1], () -> { c.st = CS.AT_COUNTER; c.counterSince = now; face(c.v, (float) sl[2]); });
        }
        int qi = 0;
        for (Customer c : customers) {
            if (c.st != CS.QUEUE && c.st != CS.WALK_IN) continue;
            if (hacked()) continue;
            int spot = qi++;
            if (spot != c.queueSpot) {
                c.queueSpot = spot;
                boolean crush = spot >= QUEUE.length;   // места кончились — толкучка у входа
                double[] q = QUEUE[crush ? 5 + (spot - QUEUE.length) % (QUEUE.length - 5) : spot];
                double jx = crush ? (R.nextDouble() - 0.5) * 0.7 : 0, jz = crush ? (R.nextDouble() - 0.5) * 0.7 : 0;
                c.walk.go(q[0] + jx, q[1] + jz, () -> { c.st = CS.QUEUE; face(c.v, 0); });
            }
        }
        // усталость: кто-то стоит в очереди дольше 4 минут — рейтинг капает вниз, один раз на всю очередь
        long worst = customers.stream().filter(this::tired).count();
        if (worst == 0) nextTired = 0;
        else if (nextTired == 0) {
            nextTired = now + 600;
            broadcast(Component.text("[ПВЗ] Очередь устала ждать: стоят дольше " + mmss(tiredAfter()) + ". Рейтинг падает на " + fmt(tiredPenalty()) + " каждые 30 секунд, пока не обслужишь", NamedTextColor.RED));
        } else if (now >= nextTired) {
            nextTired = now + 600;
            rating = clamp(rating - tiredPenalty());
            for (Player p : players()) p.sendActionBar(Component.text("Очередь устала (" + worst + " чел.): рейтинг −" + fmt(tiredPenalty()), NamedTextColor.RED));
        }
        for (Customer c : new ArrayList<>(customers)) {
            if (c.st == CS.AT_COUNTER) {
                double left = pat(c) - (now - c.counterSince) / 20.0;
                if (c.angry2 && left < 0) { startRage(c); continue; }
                if (left < -60 && !c.angry) {   // ушёл злой
                    c.angry = true;
                    rating = clamp(rating - 0.4);
                    say(c, "ВСЁ, Я УХОЖУ. ОТЗЫВ 1★");
                    broadcast(Component.text("[ПВЗ] Клиент с заказом " + c.order.code + " ушёл, не дождавшись. Рейтинг −0.4", NamedTextColor.RED));
                    c.order.reserved = null;
                    leave(c);
                }
            } else if (c.st == CS.UNPACKING && now >= c.until) decide(c);
            else if (c.st == CS.STUCK && now - c.stuckSince > 1200) {   // минуту никто не помог
                rating = clamp(rating - 0.1);
                say(c, "Сам справился. Спасибо за помощь, ага.");
                c.st = CS.UNPACKING; c.until = now + 40;
            }
            if (c.angry2 && c.st != CS.LEAVING && now % 60 == 0) w.playSound(c.v.getLocation(), Sound.ENTITY_GOAT_SCREAMING_AMBIENT, 1.2f, 0.8f + R.nextFloat() * 0.3f);
            updateLabel(c);
        }
    }
    private void updateLabel(Customer c) {
        if (c.label == null) return;
        Component t;
        switch (c.st) {
            case AT_COUNTER -> {
                if (netDown()) { t = Component.text(code(c), NamedTextColor.WHITE); break; }
                double left = pat(c) - (now - c.counterSince) / 20.0;
                NamedTextColor col = left > pat(c) * 0.5 ? NamedTextColor.GREEN : left > 0 ? NamedTextColor.YELLOW : NamedTextColor.RED;
                t = (c.angry2 ? Component.text("ЗЛОЙ КЛИЕНТ\n", NamedTextColor.DARK_RED).decorate(TextDecoration.BOLD) : Component.empty())
                        .append(Component.text("Заказ " + code(c) + "\n", NamedTextColor.WHITE).decoration(TextDecoration.BOLD, false))
                        .append(Component.text("⌛ " + (int) Math.ceil(left) + " с", col).decorate(TextDecoration.BOLD));
            }
            case STUCK -> t = Component.text("Помогите распаковать!\n", NamedTextColor.RED).decorate(TextDecoration.BOLD)
                    .append(Component.text("(ПКМ)", NamedTextColor.GRAY).decoration(TextDecoration.BOLD, false));
            case RAGE -> t = Component.text("ВСЁ. Я ВАМ ТУТ ВСЁ РАЗНЕСУ", NamedTextColor.DARK_RED).decorate(TextDecoration.BOLD);
            case QUEUE, WALK_IN, TO_SLOT -> t = Component.text("Заказ " + code(c) + "\n", NamedTextColor.WHITE).append(tired(c) ? Component.text("УСТАЛ, стою " + mmss(now - c.born), NamedTextColor.RED) : Component.text("в очереди", NamedTextColor.GRAY));
            case TO_TABLE, UNPACKING -> t = Component.text(c.table >= 10 ? "примеряет..." : "проверяет заказ...", NamedTextColor.GRAY);
            default -> t = c.label.text();
        }
        c.label.text(t);
    }
    private void say(Customer c, String s) {
        if (c.label != null) c.label.text(Component.text(s, NamedTextColor.WHITE).decorate(TextDecoration.BOLD));
        w.playSound(c.v.getLocation(), Sound.ENTITY_VILLAGER_NO, 1f, 1.2f + R.nextFloat() * 0.3f);
    }
    private double pat(Customer c) { return c.patienceOverride > 0 ? c.patienceOverride : patience(); }
    private void serve(Customer c, UUID by) {
        if (c.order.broken) { serveBroken(c, by); return; }
        c.assigned = null;
        double left = pat(c) - (now - c.counterSince) / 20.0;
        double frac = left / pat(c);
        double delta = left >= 0 ? 0.15 * frac : -Math.min(0.6, 0.1 + 0.01 * (-left));
        rating = clamp(rating + delta);
        c.servedFrac = frac;
        c.servedBy = by;
        c.order.done = true;
        c.order.where = null;
        orders.remove(c.order.code);
        served++;
        c.slot = -1;
        c.claimedBy = null;
        w.playSound(c.v.getLocation(), Sound.ENTITY_VILLAGER_YES, 1f, 1.1f);
        c.v.getEquipment().setItemInMainHand(new ItemStack(Material.BROWN_SHULKER_BOX));
        // кабинка примерки (3 места между дверьми) или стол "можешь проверить здесь"
        c.st = CS.TO_TABLE;
        int cabin = -1, table = -1;
        if (now >= cabinsBrokenUntil) for (int i = 0; i < PvzBuild.CABINS.length; i++) { final int fi = 10 + i; if (customers.stream().noneMatch(o -> o.table == fi)) { cabin = i; break; } }
        if (now >= tableBrokenUntil) for (int i = 0; i < PvzBuild.UNPACK.length; i++) { final int fi = i; if (customers.stream().noneMatch(o -> o.table == fi)) { table = i; break; } }
        if (cabin < 0 && table < 0) {   // всё сломано или занято — проверяет прямо у стойки
            c.table = -1; c.st = CS.UNPACKING; c.until = now + 80;
            save();
            return;
        }
        boolean toCabin = cabin >= 0 && (table < 0 || R.nextDouble() < 0.5);
        if (toCabin) {
            c.table = 10 + cabin;
            double[] f = PvzBuild.CABIN_FRONT[cabin], in = PvzBuild.CABINS[cabin];
            c.walk.goInto(f[0], f[1], in[0], in[1], () -> {
                c.st = CS.UNPACKING;
                c.until = now + 120 + R.nextInt(80);
                c.v.setInvisible(true);   // задёрнул шторку
                if (c.label != null) c.label.setViewRange(0f);
            });
        } else {
            c.table = Math.max(0, table);
            double[] spot = PvzBuild.UNPACK[c.table];
            c.walk.go(spot[0], spot[1], () -> {
                face(c.v, -90);
                if (R.nextDouble() < 0.25) { c.st = CS.STUCK; c.stuckSince = now; w.playSound(c.v.getLocation(), Sound.ENTITY_VILLAGER_HURT, 1f, 1.3f); }
                else { c.st = CS.UNPACKING; c.until = now + 120 + R.nextInt(80); }
            });
        }
        save();
    }
    private void decide(Customer c) {
        c.v.setInvisible(false);
        if (c.label != null) c.label.setViewRange(1f);
        c.v.getEquipment().setItemInMainHand(null);
        if (R.nextDouble() < 0.7) {
            int money = 2 + R.nextInt(3) + (c.servedFrac > 0.5 ? 2 : c.servedFrac > 0 ? 1 : 0) + (c.angry2 ? 3 : 0);
            pay(c.servedBy != null ? Bukkit.getPlayer(c.servedBy) : null, money, "Клиент забрал заказ: +" + money + " изумрудов");
            say(c, c.angry2 ? "...ладно. Пойдёт." : "Спасибо ☺");
        } else {
            say(c, "Не подошло. Держи обратно!");
            throwReturn(c, c.servedBy != null ? Bukkit.getPlayer(c.servedBy) : null);
        }
        if (!c.angry2 && cashCount() >= 5 && R.nextDouble() < pl.cfg().getDouble("pvz.thief-chance", 0.01)) { steal(c); return; }
        leave(c);
    }
    private void leave(Customer c) {
        c.st = CS.LEAVING;
        c.slot = -1; c.table = -1;
        c.walk.go(PvzBuild.STREET[0], PvzBuild.STREET[1], () -> removeCustomer(c, true));
    }
    private void removeCustomer(Customer c, boolean portal) {
        if (portal) {
            w.spawnParticle(Particle.POOF, c.v.getLocation().add(0, 0.5, 0), 8, 0.2, 0.3, 0.2, 0.01);
        }
        if (c.label != null) c.label.remove();
        c.v.remove();
        customers.remove(c);
        if (c.order != null && c.order.reserved == c) c.order.reserved = null;
    }
    private Customer customerOf(Entity e) {
        for (Customer c : customers) if (c.v.equals(e)) return c;
        return null;
    }
    /** Посылку реально можно выдать: лежит в ячейке/на полу/у кого-то на смене. */
    private boolean reachable(Order o) {
        Object l = locate(o);
        if (l instanceof Block || l instanceof Item || l instanceof Helper) return true;
        if (l instanceof UUID u) { Player p = Bukkit.getPlayer(u); return p != null && inGame(p); }
        return false;
    }
    /** Всё служебное из карманов уходящего: посылки в свои ячейки, возвраты в сундук. */
    public void stashParcels(Player p) {
        removeSettings(p);
        jumping.remove(p.getUniqueId());
        int n = 0;
        ItemStack cur = p.getItemOnCursor();
        if (isParcel(cur) || isReturn(cur)) { p.setItemOnCursor(null); if (stashOne(cur)) n++; }
        for (int i = 0; i < p.getInventory().getSize(); i++) {
            ItemStack it = p.getInventory().getItem(i);
            if (!isParcel(it) && !isReturn(it)) continue;
            p.getInventory().setItem(i, null);
            if (stashOne(it)) n++;
        }
        if (n > 0) pl.getLogger().info("ПВЗ: " + p.getName() + " ушёл, " + n + " посылок и возвратов вернулись на места");
    }
    private boolean stashOne(ItemStack it) {
        if (isReturn(it)) {
            for (Container c : returnChests()) if (c.getInventory().addItem(it).isEmpty()) return true;
            dropAtStaff(it);
            return true;
        }
        Order o = orders.get(codeOf(it));
        if (o == null || o.done) return false;
        putToCell(o);
        return true;
    }
    private void dropAtStaff(ItemStack it) {
        double[] st = PvzBuild.STAFF[0];
        w.dropItem(new Location(w, st[0], PvzBuild.Y + 0.5, st[1]), it).setUnlimitedLifetime(true);
    }
    /** Раз в минуту: посылка пропала совсем (деспавн, баг) — кладём новую в её ячейку, чтобы заказ не завис. */
    private void cleanupLost() {
        int n = 0;
        for (Order o : new ArrayList<>(orders.values())) if (!o.done && locate(o) == null) { putToCell(o); n++; }
        if (n > 0) pl.getLogger().info("ПВЗ: восстановил пропавших посылок: " + n);
    }
    // с какого момента посылка лежит в чьих-то карманах
    private final Map<String, Long> heldSince = new HashMap<>();
    /** Раз в секунду: призраки (посылки без заказа), таймеры карманов, вещи из пустоты. */
    private void auditItems() {
        Set<String> held = new HashSet<>();
        for (Player p : players()) for (int i = 0; i < p.getInventory().getSize(); i++) {
            String c = codeOf(p.getInventory().getItem(i));
            if (c == null) continue;
            if (!orders.containsKey(c)) { p.getInventory().setItem(i, null); continue; }
            held.add(c);
            heldSince.putIfAbsent(c, now);
        }
        heldSince.keySet().retainAll(held);
        for (Item it : w.getEntitiesByClass(Item.class)) {
            String c = codeOf(it.getItemStack());
            if (c != null && !orders.containsKey(c)) { it.remove(); continue; }
            if ((c != null || isReturn(it.getItemStack())) && it.getLocation().getY() < PvzBuild.OY - 3) {
                it.setVelocity(new Vector(0, 0, 0));
                it.teleport(b.dockInside().add(0, 0.5, 0));   // пустота выплюнула
            }
        }
        returnsPending = countReturns();
    }
    /** Подстраховка: каким бы путём ни набрал лишнего — лишнее падает на пол. */
    private void enforceCap(Player p) {
        int over = parcelsOn(p) - pocketCap();
        if (over <= 0) return;
        int dropped = 0;
        for (int i = p.getInventory().getSize() - 1; i >= 0 && dropped < over; i--) {
            ItemStack it = p.getInventory().getItem(i);
            if (!isParcel(it) && !isReturn(it)) continue;
            p.getInventory().setItem(i, null);
            Item d = w.dropItem(p.getLocation().add(0, 0.5, 0), it);
            d.setPickupDelay(30); d.setUnlimitedLifetime(true);
            Order o = orders.get(codeOf(it));
            if (o != null) { o.where = d; if (o.fragile && !o.broken) { breakParcel(p, o); d.setItemStack(parcelItem(o)); } }
            dropped++;
        }
        if (dropped > 0) {
            p.sendActionBar(Component.text("Карманы треснули: " + dropped + " лишних посылок на полу (влезает " + pocketCap() + ")", NamedTextColor.RED));
            p.playSound(p.getLocation(), Sound.ENTITY_ITEM_BREAK, 1f, 0.7f);
        }
    }
    /** Админ: разложить всё из прицепа по ячейкам. */
    public int stockAll() {
        int n = 0;
        while (!truck.backlog.isEmpty()) { putToCell(truck.backlog.poll()); n++; }
        for (int i = 0; i < truck.inv.getSize(); i++) {
            String c = codeOf(truck.inv.getItem(i));
            Order o = c == null ? null : orders.get(c);
            if (o == null) continue;
            if (o.cell.getState(false) instanceof Container cont && cont.getInventory().addItem(truck.inv.getItem(i)).isEmpty()) {
                truck.inv.setItem(i, null); o.where = o.cell; n++;
            }
        }
        return n;
    }
    /** Обычная волна: 5–6 человек, рейтинг двигает на 1–2 в обе стороны. */
    private int waveSize() {
        int base = pl.cfg().getInt("pvz.wave-size", 5) + R.nextInt(2);
        int bonus = rating >= 4.7 ? 2 : rating >= 4.2 ? 1 : rating < 2 ? -2 : rating < 3 ? -1 : 0;
        return Math.max(1, base + bonus);
    }
    private List<Order> freeParcels() {
        List<Order> out = new ArrayList<>();
        for (Order o : orders.values()) if (!o.done && o.reserved == null && reachable(o)) out.add(o);
        return out;
    }
    private int spawnCustomers(int n, int maxAlive) {
        List<Order> avail = freeParcels();
        Collections.shuffle(avail, R);
        int made = 0;
        for (Order o : avail) {
            if (made >= n || customers.size() >= maxAlive) break;
            spawnCustomer(o);
            made++;
            Customer c = customers.get(customers.size() - 1);
            if (customers.stream().noneMatch(x -> x.angry2) && R.nextDouble() < 0.03) {
                c.angry2 = true; c.patienceOverride = 45;
                c.v.setProfession(Villager.Profession.NITWIT);
                for (Player p : players()) {
                    p.playSound(p.getLocation(), Sound.ENTITY_GOAT_SCREAMING_PREPARE_RAM, 1f, 0.7f);
                    p.sendMessage(Component.text("[ПВЗ] ", NamedTextColor.GOLD).append(Component.text("Пришёл ЗЛОЙ КЛИЕНТ. 45 секунд у кассы, иначе он тут всё разнесёт", NamedTextColor.RED)));
                }
            }
        }
        return made;
    }

    // ================================================================ грузовик
    public static final class TrailerHolder implements InventoryHolder {
        Inventory inv;
        @Override public Inventory getInventory() { return inv; }
    }
    enum TS { AWAY, ARRIVING, DOCKED, LEAVING }
    final class Truck {
        TS st = TS.AWAY;
        final List<BlockDisplay> parts = new ArrayList<>();
        final List<double[]> offs = new ArrayList<>();
        Interaction door;
        TextDisplay sign;
        double shift;            // насколько грузовик отъехал от рампы
        int returnsTaken;
        long dockedAt, emptySince, limit, nextFineAt;
        final Deque<Order> backlog = new ArrayDeque<>();   // то, что не влезло в 54 слота: докладывается по мере разгрузки
        final TrailerHolder holder = new TrailerHolder();
        final Inventory inv;
        Truck() { inv = Bukkit.createInventory(holder, 54, Component.text("Прицеп · разгрузка")); holder.inv = inv; }
    }
    private void addPart(Material m, double x, double y, double z, float sx, float sy, float sz) {
        BlockData bd = m.createBlockData();
        Location l = new Location(w, x + truck.shift, y, z);
        BlockDisplay d = w.spawn(l, BlockDisplay.class, e -> {
            e.setPersistent(false); e.setBlock(bd); e.addScoreboardTag("pvz");
            e.setTeleportDuration(2);
            e.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(), new Vector3f(sx, sy, sz), new AxisAngle4f()));
        });
        truck.parts.add(d);
        truck.offs.add(new double[]{x, y, z});
    }
    private void buildTruck() {
        for (BlockDisplay d : truck.parts) d.remove();
        truck.parts.clear(); truck.offs.clear();
        double x0 = b.dockWallX() + 1.05, z0 = b.dockZ - 1.3, y0 = PvzBuild.Y + 0.45;   // над асфальтом, а не в нём
        addPart(Material.WHITE_CONCRETE, x0, y0, z0, 9f, 3.3f, 3.6f);                    // прицеп
        addPart(Material.LIGHT_GRAY_CONCRETE, x0 + 9.05, y0, z0 + 0.2, 0.6f, 1.2f, 3.2f);  // сцепка
        addPart(Material.BLUE_CONCRETE, x0 + 9.6, y0, z0 + 0.1, 2.8f, 3.0f, 3.4f);        // кабина
        addPart(Material.LIGHT_BLUE_STAINED_GLASS, x0 + 12.35, y0 + 1.6, z0 + 0.35, 0.1f, 1.1f, 2.9f); // лобовое
        addPart(Material.BLUE_STAINED_GLASS, x0 + 10.4, y0 + 1.7, z0 - 0.02, 1.4f, 0.9f, 3.64f);      // боковые окна
        for (double wx : new double[]{x0 + 1.2, x0 + 2.6, x0 + 6.8, x0 + 10.6})
            for (double wz : new double[]{z0 - 0.15, z0 + 3.35}) addPart(Material.BLACK_CONCRETE, wx, PvzBuild.Y + 0.01, wz, 1.0f, 0.95f, 0.4f);
        addPart(Material.YELLOW_CONCRETE, x0 + 12.4, y0 + 0.5, z0 + 0.3, 0.1f, 0.4f, 0.5f); // фары
        addPart(Material.YELLOW_CONCRETE, x0 + 12.4, y0 + 0.5, z0 + 2.8, 0.1f, 0.4f, 0.5f);
        addPart(Material.BLACK_CONCRETE, x0 - 0.02, y0 + 0.05, z0 + 0.05, 0.05f, 3.2f, 3.5f); // двери прицепа (закрыты)
    }
    private void moveTruck(double shift) {
        truck.shift = shift;
        for (int i = 0; i < truck.parts.size(); i++) {
            BlockDisplay d = truck.parts.get(i);
            if (!d.isValid()) continue;
            double[] o = truck.offs.get(i);
            d.teleport(new Location(w, o[0] + shift, o[1], o[2]));
        }
        if (truck.sign != null && truck.sign.isValid()) truck.sign.teleport(new Location(w, b.dockWallX() + 5.6 + shift, PvzBuild.OY + 2.6, b.dockZ + 2.32, 0, 0));
    }
    private void truckArrive() {
        truck.st = TS.ARRIVING;
        if (!isOpen()) deliveryOwed = false;
        truck.shift = 45;
        buildTruck();
        if (truck.sign != null) truck.sign.remove();
        truck.sign = w.spawn(new Location(w, b.dockWallX() + 5.6 + 45, PvzBuild.OY + 2.6, b.dockZ + 2.32, 0, 0), TextDisplay.class, t -> {
            t.setPersistent(false); t.setBillboard(Display.Billboard.FIXED); t.setTeleportDuration(2);
            t.text(Component.text("ГРУЗ-ГРУЗ\n", NamedTextColor.BLUE).decorate(TextDecoration.BOLD).append(Component.text("логистика без логики", NamedTextColor.DARK_GRAY)));
            t.setBackgroundColor(Color.fromARGB(0, 0, 0, 0)); t.addScoreboardTag("pvz");
            t.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(), new Vector3f(1.3f, 1.3f, 1.3f), new AxisAngle4f()));
        });
        broadcast(Component.text("[ПВЗ] ", NamedTextColor.GOLD).append(Component.text("Едет машина с завозом! Встречай на рампе", NamedTextColor.WHITE)));
        for (Player p : players()) p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 1f, 1.5f);
    }
    private void truckTick() {
        switch (truck.st) {
            case AWAY -> { if (now >= nextTruckAt) truckArrive(); }
            case ARRIVING -> {
                if (now % 2 == 0) moveTruck(Math.max(0, truck.shift - 0.9));
                if (now % 10 == 0) w.playSound(b.trailerDoor(), Sound.BLOCK_NOTE_BLOCK_PLING, 1.2f, 2.0f); // бип-бип задним ходом
                if (truck.shift <= 0) dock();
            }
            case DOCKED -> {
                if (now % 5 != 0) return;
                for (int i = 0; i < truck.inv.getSize() && !truck.backlog.isEmpty(); i++) {
                    ItemStack it = truck.inv.getItem(i);
                    if (it == null || it.getType().isAir()) truck.inv.setItem(i, parcelItem(truck.backlog.poll()));
                }
                int left = truckLeft();
                if (left > 0) {
                    truck.emptySince = 0;
                    if (now >= truck.nextFineAt) {
                        truck.nextFineAt = now + 1200;
                        fine(null, pl.cfg().getInt("pvz.truck-idle-fine", 10), "Простой машины: стоит уже " + mmss(now - truck.dockedAt) + ", внутри ещё " + left + " посылок");
                    }
                    return;
                }
                if (truck.emptySince == 0) {
                    truck.emptySince = now;
                    if (returnsPending > 0) broadcast(Component.text("[ПВЗ] Машина пустая. Ждёт возвраты ещё 45 секунд (" + returnsPending + " шт.)", NamedTextColor.GRAY));
                }
                boolean waited = now - truck.emptySince > 900;
                if (returnsPending > 0 && !waited || now - truck.dockedAt < 100) return;
                if (!truck.inv.getViewers().isEmpty()) { if (waited) for (var v : new ArrayList<>(truck.inv.getViewers())) v.closeInventory(); return; }
                depart();
            }
            case LEAVING -> {
                if (now % 2 == 0) moveTruck(truck.shift + 1.0);
                if (truck.shift > 50) {
                    for (BlockDisplay d : truck.parts) d.remove();
                    truck.parts.clear(); truck.offs.clear();
                    if (truck.sign != null) truck.sign.remove();
                    truck.sign = null;
                    truck.st = TS.AWAY;
                    if (deliveryOwed) nextTruckAt = now + 100;      // простояла с прошлого раза — ночной завоз ещё должен быть
                    else { nextTruckAt = Long.MAX_VALUE; truckDone = true; }
                }
            }
        }
    }
    private int truckLeft() {
        int n = truck.backlog.size();
        for (ItemStack it : truck.inv.getContents()) if (isParcel(it)) n++;
        return n;
    }
    /** Сколько везти: на день вперёд с запасом, минус то, что уже лежит, но не больше, чем реально разгрузить. */
    private int deliverySize() {
        double waves = dayTicks() / (double) customerInterval();
        int demand = (int) Math.ceil(waves * 6 * 1.25), handle = 30 + 5 * pocketCap();
        int stored = 0;
        for (Order o : orders.values()) if (!o.done && o.reserved == null) stored++;
        return Math.max(12, Math.min(Math.min(demand, handle), 200) - stored);
    }
    private void dock() {
        truck.st = TS.DOCKED;
        truck.dockedAt = now;
        // открываем двери: убираем чёрную панель
        if (!truck.parts.isEmpty()) { truck.parts.get(truck.parts.size() - 1).remove(); }
        w.playSound(b.trailerDoor(), Sound.BLOCK_IRON_DOOR_OPEN, 1f, 0.6f);
        // новые заказы
        Set<Block> used = new HashSet<>();
        for (Order o : orders.values()) used.add(o.cell);
        List<Block> cells = b.allCells();
        Collections.shuffle(cells, R);
        int n = deliverySize();
        int made = 0, fragile = 0;
        truck.inv.clear();
        truck.backlog.clear();
        for (Block cell : cells) {
            if (made >= n) break;
            if (used.contains(cell)) continue;
            Order o = new Order(newCode(), cell);
            o.fragile = R.nextDouble() < pl.cfg().getDouble("pvz.fragile-chance", 0.12);
            if (o.fragile) fragile++;
            o.where = "TRUCK";
            orders.put(o.code, o);
            if (made < truck.inv.getSize()) truck.inv.setItem(made, parcelItem(o)); else truck.backlog.add(o);
            made++;
        }
        Location dl = b.trailerDoor();
        truck.door = w.spawn(dl, Interaction.class, i -> {
            i.setPersistent(false); i.setInteractionWidth(3.2f); i.setInteractionHeight(3.2f); i.setResponsive(true);
            i.addScoreboardTag("pvz"); i.addScoreboardTag("pvz_trailer");
        });
        broadcast(Component.text("[ПВЗ] ", NamedTextColor.GOLD).append(Component.text("Завоз у рампы: " + made + " посылок. Разложи по ячейкам (адрес в описании посылки)", NamedTextColor.WHITE)));
        if (fragile > 0) broadcast(Component.text("[ПВЗ] Среди них хрупких: " + fragile + " (голубые). Не бегать, не прыгать, не кидать!", NamedTextColor.AQUA));
        // 2 минуты + надбавка за ходки: большую ночную партию по одной коробке за 2 минуты не вынести
        double trips = Math.ceil(made / (double) pocketCap()) / Math.max(1, players().size());
        truck.limit = (long) (20 * (pl.cfg().getDouble("pvz.truck-idle-seconds", 120) + pl.cfg().getDouble("pvz.truck-seconds-per-trip", 12) * trips));
        truck.nextFineAt = now + truck.limit;
        truck.emptySince = 0;
        broadcast(Component.text("[ПВЗ] На разгрузку " + mmss(truck.limit) + ", дальше штраф за простой каждую минуту", NamedTextColor.GRAY));
        truck.returnsTaken = 0;
        if (returnsPending > 0) broadcast(Component.text("[ПВЗ] Возвратов ждут машину: " + returnsPending + ". Неси их из сундука в прицеп (+1 за штуку)", NamedTextColor.GRAY));
    }
    private void depart() {
        truck.st = TS.LEAVING;
        if (truck.returnsTaken > 0) broadcast(Component.text("[ПВЗ] Машина уехала и увезла возвратов: " + truck.returnsTaken, NamedTextColor.GRAY));
        if (truck.door != null) truck.door.remove();
        truck.door = null;
        w.playSound(b.trailerDoor(), Sound.BLOCK_IRON_DOOR_CLOSE, 1f, 0.6f);
    }

    // ================================================================ помощники
    enum HS { IDLE, FETCH, DELIVER, BACK, SORT, DEMAND }
    final class Helper {
        final int id;
        boolean sorter() { return lv("role" + id) == 1; }
        Villager v; TextDisplay label; Walker walk;
        HS st = HS.IDLE;
        final List<Customer> jobs = new ArrayList<>();
        final List<Order> carrying = new ArrayList<>();
        int returnsHeld;
        long freeSince;
        Helper(int id) { this.id = id; }
    }
    private void spawnHelpers() {
        if (strike) return;
        while (helpers.size() < lv("helpers")) {
            int id = helpers.size();
            double[] p = PvzBuild.HELPER_IDLE[id % PvzBuild.HELPER_IDLE.length];
            Helper h = new Helper(id);
            h.v = npc(new Location(w, p[0], PvzBuild.Y, p[1], 180, 0), Villager.Profession.LIBRARIAN, Villager.Type.SNOW, "pvz_helper");
            h.label = label(h.v, helperName(h), 0.7f);
            h.walk = new Walker(h.v, 0.11);
            helpers.add(h);
        }
    }
    private Component helperName(Helper h) {
        return Component.text("Помощник №" + (h.id + 1) + "\n", NamedTextColor.AQUA)
                .append(Component.text(h.sorter() ? "раскладка по складу" : "выдача заказов", NamedTextColor.GRAY));
    }
    private void helpersLogic() {
        for (Helper h : helpers) {
            h.walk.speed = 0.15 + 0.025 * lv("hspeed");
            if (demanding() && h.st != HS.DEMAND) { dropWork(h); h.st = HS.DEMAND; h.label.text(Component.text("Я С НИМИ", NamedTextColor.RED)); }   // наняли прямо во время забастовки
            if (h.st != HS.IDLE || h.walk.moving()) continue;
            if (h.sorter()) { sorterLogic(h); continue; }
            if (!h.jobs.isEmpty()) { h.st = HS.FETCH; nextFetch(h); }
        }
    }
    // ================================================================ распределение заказов
    private static final long STALE = 900;   // 45 секунд не взял посылку — заказ уходит свободному
    private final Map<UUID, Long> freeSince = new HashMap<>();
    private final Map<UUID, Integer> maxTasks = new HashMap<>();   // настройка игрока: сколько заказов вешать за раз
    private int limitOf(Player p) { return Math.min(maxTasks.getOrDefault(p.getUniqueId(), 1), pocketCap()); }
    private List<Customer> tasksOf(Player p) {
        List<Customer> out = new ArrayList<>();
        for (Customer c : customers) if (p.getUniqueId().equals(c.assigned) && c.st == CS.AT_COUNTER) out.add(c);
        out.sort(Comparator.comparingDouble(this::left));
        return out;
    }
    private double left(Customer c) { return pat(c) - (now - c.counterSince) / 20.0; }
    private boolean inPockets(Player p, Order o) { return p.getUniqueId().equals(locate(o)); }
    private boolean canServe(Helper h) { return !h.sorter() && h.st == HS.IDLE && !h.walk.moving() && h.jobs.isEmpty(); }
    private void giveTo(Customer c, Player p) {
        c.assigned = p.getUniqueId();
        c.assignedAt = now;
        p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.7f, 1.7f);
        p.sendActionBar(taskText(p));
    }
    private void giveTo(Customer c, Helper h) { c.assigned = null; c.claimedBy = h; h.jobs.add(c); }
    private String who(Customer c) { Player p = c.assigned == null ? null : Bukkit.getPlayer(c.assigned); return p == null ? "" : p.getName(); }
    private Component taskText(Player p) {
        List<Customer> ts = tasksOf(p);
        Component t = Component.text(ts.size() == 1 ? "Твой заказ: " : "Твои заказы: ", NamedTextColor.AQUA);
        for (int i = 0; i < ts.size(); i++) {
            Customer c = ts.get(i);
            boolean have = inPockets(p, c.order);
            if (i > 0) t = t.append(Component.text("  |  ", NamedTextColor.DARK_GRAY));
            // один заказ пишем целиком, а когда их много — только ячейки, чтобы влезло
            String s = have ? code(c) + " ✔" : netDown() ? code(c) : ts.size() <= 2 ? code(c) + " → " + cellText(c) : cellText(c);
            t = t.append(Component.text(s, have ? NamedTextColor.GREEN : NamedTextColor.WHITE));
        }
        return t;
    }
    /** Каждый клиент у кассы — ровно одному работнику. Следующий достаётся тому, у кого заказов меньше, а при равенстве — кто дольше свободен. */
    private void assignTasks() {
        List<Player> ps = players();
        // снимаем то, что больше не актуально
        for (Customer c : customers) {
            if (c.assigned == null) continue;
            Player p = Bukkit.getPlayer(c.assigned);
            boolean other = locate(c.order) instanceof UUID u && !u.equals(c.assigned) && ps.stream().anyMatch(x -> x.getUniqueId().equals(u));   // посылку уже взял кто-то другой
            if (c.st != CS.AT_COUNTER || c.claimedBy != null || p == null || !ps.contains(p) || other) c.assigned = null;
        }
        for (Player p : ps) {
            UUID u = p.getUniqueId();
            List<Customer> ts = tasksOf(p);
            for (int i = ts.size() - 1, over = ts.size() - limitOf(p); i >= 0 && over > 0; i--) if (!inPockets(p, ts.get(i).order)) { ts.get(i).assigned = null; over--; }  // уменьшил лимит
            ts = tasksOf(p);
            if (ts.isEmpty()) freeSince.putIfAbsent(u, now); else freeSince.remove(u);
            // движется ли дело: набор несобранных посылок меняется — значит, работает
            String sig = "";
            for (Customer c : ts) if (!inPockets(p, c.order)) sig += c.order.code + ";";
            if (!sig.equals(progressSig.put(u, sig))) progressAt.put(u, now);
        }
        freeSince.keySet().removeIf(u -> ps.stream().noneMatch(p -> p.getUniqueId().equals(u)));
        List<Object> workers = new ArrayList<>(ps);
        for (Helper h : helpers) if (canServe(h)) workers.add(h);
        // заказы зависших (45 секунд ничего не взял) — первому, кто посвободнее
        for (Customer c : new ArrayList<>(customers)) {
            if (c.assigned == null || c.st != CS.AT_COUNTER || !(locate(c.order) instanceof Block)) continue;
            UUID old = c.assigned;
            if (now - Math.max(c.assignedAt, progressAt.getOrDefault(old, now)) < STALE) continue;
            sortWorkers(workers);
            Object x = workers.stream().filter(f -> room(f) && !(f instanceof Player p && p.getUniqueId().equals(old))).findFirst().orElse(null);
            if (x == null) break;
            Player op = Bukkit.getPlayer(old);
            if (op != null) op.sendMessage(Component.text("[ПВЗ] Заказ " + c.order.code + " передан: " + (x instanceof Player p ? p.getName() : "помощнику"), NamedTextColor.GRAY));
            if (x instanceof Helper h) giveTo(c, h); else giveTo(c, (Player) x);
        }
        List<Customer> waiting = new ArrayList<>();
        for (Customer c : customers) if (c.st == CS.AT_COUNTER && c.claimedBy == null && c.assigned == null && !c.order.done) waiting.add(c);
        waiting.sort(Comparator.comparingDouble(this::left));   // у кого меньше терпения — раньше
        boolean gave = true;
        while (gave && !waiting.isEmpty()) {
            gave = false;
            sortWorkers(workers);
            for (Object x : workers) {
                if (!room(x)) continue;
                Customer c = pickFor(x, waiting);
                if (c == null) continue;
                waiting.remove(c);
                if (x instanceof Helper h) giveTo(c, h); else giveTo(c, (Player) x);
                gave = true;
                break;   // после каждой выдачи пересчитываем, у кого меньше
            }
        }
    }
    private final Map<UUID, String> progressSig = new HashMap<>();
    private final Map<UUID, Long> progressAt = new HashMap<>();
    private int load(Object x) { return x instanceof Helper h ? h.jobs.size() : tasksOf((Player) x).size(); }
    private boolean room(Object x) { return load(x) < (x instanceof Helper ? 1 + lv("hpockets") : limitOf((Player) x)); }
    private void sortWorkers(List<Object> l) {
        l.sort(Comparator.<Object>comparingInt(this::load).thenComparingLong(x -> x instanceof Helper h ? h.freeSince : freeSince.getOrDefault(((Player) x).getUniqueId(), now)));
    }
    private Customer pickFor(Object worker, List<Customer> waiting) {
        Customer any = null;
        for (Customer c : waiting) {
            Object l = locate(c.order);
            if (worker instanceof Player p && p.getUniqueId().equals(l)) return c;   // посылка уже у него в кармане
            if (any == null && (l instanceof Block || l instanceof Item && worker instanceof Player)) any = c;
        }
        return any;
    }
    private void nextFetch(Helper h) {
        for (Customer c : h.jobs) {
            if (h.carrying.contains(c.order)) continue;
            Object loc = locate(c.order);
            if (!(loc instanceof Block blk)) continue;
            int[] st = standAt(blk);
            h.v.getEquipment().setItemInMainHand(h.carrying.isEmpty() ? null : new ItemStack(Material.BROWN_SHULKER_BOX));
            h.walk.go(st[0] + 0.5, st[1] + 0.5, () -> {
                Object again = locate(c.order);
                if (again instanceof Block bb && bb.getState(false) instanceof Container cont) {
                    strip(cont.getInventory(), c.order.code);
                    c.order.where = h;
                    h.carrying.add(c.order);
                    w.playSound(bb.getLocation(), Sound.BLOCK_BARREL_OPEN, 0.8f, 1.1f);
                }
                nextFetch(h);
            });
            return;
        }
        // всё что мог — собрал, несём
        h.jobs.removeIf(c -> { boolean drop = !h.carrying.contains(c.order); if (drop) c.claimedBy = null; return drop; });
        if (h.jobs.isEmpty()) { goIdle(h); return; }
        h.st = HS.DELIVER;
        h.v.getEquipment().setItemInMainHand(new ItemStack(Material.BROWN_SHULKER_BOX));
        nextDeliver(h);
    }
    private void nextDeliver(Helper h) {
        if (h.jobs.isEmpty()) {
            // клиент ушёл, не дождавшись: заказ остаётся, кладём обратно в его ячейку
            for (Order o : h.carrying) putToCell(o);
            h.carrying.clear();
            goIdle(h);
            return;
        }
        Customer c = h.jobs.get(0);
        if (c.st != CS.AT_COUNTER || c.slot < 0) { h.jobs.remove(0); nextDeliver(h); return; }
        double[] sp = PvzBuild.STAFF[c.slot];
        h.walk.go(sp[0], sp[1], () -> {
            h.jobs.remove(c);
            if (c.st == CS.AT_COUNTER && h.carrying.remove(c.order)) {
                Location hl = h.v.getLocation(), cl = c.v.getLocation();
                face(h.v, (float) Math.toDegrees(Math.atan2(-(cl.getX() - hl.getX()), cl.getZ() - hl.getZ())));
                serve(c, null);
                w.playSound(h.v.getLocation(), Sound.ENTITY_VILLAGER_YES, 1f, 1.3f);
            }
            nextDeliver(h);
        });
    }
    private void putToCell(Order o) {
        if (o.cell.getState(false) instanceof Container cont && cont.getInventory().addItem(parcelItem(o)).isEmpty()) o.where = o.cell;
        else { w.dropItem(o.cell.getLocation().add(0.5, 1, 0.5), parcelItem(o)); o.where = null; }
    }
    /** Раскладчик: разгружает машину по ячейкам, носит возвраты в машину, поправляет кривые посылки. */
    private void sorterLogic(Helper h) {
        int cap = 1 + lv("hpockets");
        if (truck.st == TS.DOCKED) {
            boolean parcels = false;
            for (ItemStack it : truck.inv.getContents()) if (isParcel(it)) { parcels = true; break; }
            if (parcels) {
                h.st = HS.SORT;
                Location d = b.dockInside();
                h.walk.go(d.getX(), d.getZ(), () -> {
                    for (int i = 0; i < truck.inv.getSize() && h.carrying.size() < cap; i++) {
                        String c = codeOf(truck.inv.getItem(i));
                        Order o = c == null ? null : orders.get(c);
                        if (o == null) continue;
                        truck.inv.setItem(i, null);
                        o.where = h;
                        h.carrying.add(o);
                    }
                    putAway(h);
                });
                return;
            }
            if (returnsInChests() > 0) {
                h.st = HS.SORT;
                int[] rc = PvzBuild.RETURN_CHEST;
                h.walk.go(rc[0] + 1.5, rc[2] + 0.5, () -> {
                    for (Container ch : returnChests()) {
                        Inventory inv = ch.getInventory();
                        for (int i = 0; i < inv.getSize() && h.returnsHeld < cap; i++) if (isReturn(inv.getItem(i))) { h.returnsHeld += inv.getItem(i).getAmount(); inv.setItem(i, null); }
                    }
                    h.v.getEquipment().setItemInMainHand(h.returnsHeld > 0 ? new ItemStack(Material.RED_SHULKER_BOX) : null);
                    Location d = b.dockInside();
                    h.walk.go(d.getX(), d.getZ(), () -> {
                        int n = h.returnsHeld;
                        h.returnsHeld = 0;
                        if (n > 0 && truck.st == TS.DOCKED) { truck.returnsTaken += n; pay(null, n, "Помощник сдал возвраты: +" + n); }
                        else for (int i = 0; i < n; i++) stashOne(returnItem("????-??"));
                        goIdle(h);
                    });
                });
                return;
            }
        }
        // кривые посылки — на свои места
        List<Order> wrong = new ArrayList<>();
        for (Order o : orders.values()) {
            if (wrong.size() >= cap) break;
            if (o.done || o.reserved != null && o.reserved.claimedBy != null) continue;
            Object at = locate(o);
            if (at instanceof Block blk && !blk.equals(o.cell) || at instanceof Item && o.cell.getType() == Material.BARREL) wrong.add(o);
        }
        if (wrong.isEmpty()) return;
        h.st = HS.SORT;
        fetchWrong(h, wrong);
    }
    private void fetchWrong(Helper h, List<Order> wrong) {
        if (wrong.isEmpty()) { putAway(h); return; }
        Order o = wrong.remove(0);
        if (locate(o) instanceof Item fl) {
            h.walk.go(fl.getLocation().getX(), fl.getLocation().getZ(), () -> {
                if (locate(o) instanceof Item f2) { f2.remove(); o.where = h; h.carrying.add(o); h.v.getEquipment().setItemInMainHand(new ItemStack(Material.BROWN_SHULKER_BOX)); }
                fetchWrong(h, wrong);
            });
            return;
        }
        if (!(locate(o) instanceof Block blk)) { fetchWrong(h, wrong); return; }
        int[] st = standAt(blk);
        h.walk.go(st[0] + 0.5, st[1] + 0.5, () -> {
            if (locate(o) instanceof Block bb && bb.getState(false) instanceof Container cont) {
                strip(cont.getInventory(), o.code);
                o.where = h;
                h.carrying.add(o);
                h.v.getEquipment().setItemInMainHand(new ItemStack(Material.BROWN_SHULKER_BOX));
            }
            fetchWrong(h, wrong);
        });
    }
    private void putAway(Helper h) {
        if (h.carrying.isEmpty()) { goIdle(h); return; }
        h.v.getEquipment().setItemInMainHand(new ItemStack(Material.BROWN_SHULKER_BOX));
        Order o = h.carrying.get(0);
        int[] st = b.standCell(o.cell.getX(), o.cell.getZ());
        h.walk.go(st[0] + 0.5, st[1] + 0.5, () -> {
            h.carrying.remove(o);
            if (!o.done) { putToCell(o); w.playSound(o.cell.getLocation(), Sound.BLOCK_BARREL_CLOSE, 0.7f, 1.1f); }
            putAway(h);
        });
    }
    /** Смена роли: всё, что нёс, — по ячейкам; заявки отпускаем. */
    private void setRole(Helper h, boolean sorter) {
        lvl.put("role" + h.id, sorter ? 1 : 0);
        save();
        for (Customer c : h.jobs) if (c.claimedBy == h) c.claimedBy = null;
        h.jobs.clear();
        for (Order o : h.carrying) putToCell(o);
        h.carrying.clear();
        for (; h.returnsHeld > 0; h.returnsHeld--) stashOne(returnItem("????-??"));
        h.walk.pts.clear();
        if (h.label != null) h.label.text(helperName(h));
        goIdle(h);
    }
    public static final class RoleHolder implements InventoryHolder {
        final int id; Inventory inv;
        RoleHolder(int id) { this.id = id; }
        @Override public Inventory getInventory() { return inv; }
    }
    private void openRole(Player p, Helper h) {
        RoleHolder rh = new RoleHolder(h.id);
        Inventory inv = Bukkit.createInventory(rh, 27, Component.text("Помощник №" + (h.id + 1) + ": чем заняться?"));
        rh.inv = inv;
        ItemStack pane = item(Material.GRAY_STAINED_GLASS_PANE, Component.text(" "), List.of());
        for (int i = 0; i < 27; i++) inv.setItem(i, pane);
        ItemStack a = item(Material.SMOOTH_QUARTZ_STAIRS, Component.text("Выдача заказов", NamedTextColor.YELLOW).decorate(TextDecoration.BOLD),
                List.of(Component.text("носит посылки клиентам у стойки", NamedTextColor.GRAY)));
        ItemStack bb = item(Material.BARREL, Component.text("Раскладка по складу", NamedTextColor.YELLOW).decorate(TextDecoration.BOLD),
                List.of(Component.text("разгружает машину по ячейкам,", NamedTextColor.GRAY), Component.text("сдаёт возвраты, поправляет кривые посылки", NamedTextColor.GRAY)));
        ItemMeta m = (h.sorter() ? bb : a).getItemMeta(); m.setEnchantmentGlintOverride(true); (h.sorter() ? bb : a).setItemMeta(m);
        inv.setItem(11, a); inv.setItem(15, bb);
        p.openInventory(inv);
        p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_AMBIENT, 1f, 1.2f);
    }
    private void goIdle(Helper h) {
        h.st = HS.BACK;
        h.v.getEquipment().setItemInMainHand(null);
        double[] p = PvzBuild.HELPER_IDLE[h.id % PvzBuild.HELPER_IDLE.length];
        h.walk.go(p[0], p[1], () -> { h.st = HS.IDLE; h.freeSince = now; face(h.v, 180); });
    }

    // ================================================================ сканер
    /** Обводка нужной бочки: у каждого игрока своя. */
    record Mark(Block block, boolean put) { }
    private final Map<UUID, Mark> marks = new HashMap<>();
    private void scanner(Player p) {
        marks.remove(p.getUniqueId());
        if (netDown()) return;
        if (hacked()) { crazyScanner(p); return; }
        Order held = orders.get(codeOf(p.getInventory().getItemInMainHand()));
        List<Customer> tasks = tasksOf(p);
        boolean heldForClient = held != null && held.reserved != null && held.reserved.st == CS.AT_COUNTER;
        double tx, tz;
        Location spark = null, me = p.getLocation();
        Color col = Color.YELLOW;
        Customer to = heldForClient ? held.reserved : null, fetch = null;
        if (held == null || heldForClient) {
            double best = 1e9;
            boolean urgent = false;
            for (Customer c : tasks) {
                Object l = locate(c.order);
                if (p.getUniqueId().equals(l)) { if (to == null) to = c; if (left(c) < 12) { urgent = true; to = c; } continue; }
                Location ll = l instanceof Block bk ? bk.getLocation() : l instanceof Item it ? it.getLocation() : null;
                if (ll != null && ll.distanceSquared(me) < best) { best = ll.distanceSquared(me); fetch = c; }
            }
            // сначала собрать все свои заказы, потом нести разом; но если кто-то вот-вот взорвётся — к нему
            if (urgent || parcelsOn(p) >= pocketCap()) fetch = null;
            if (fetch != null) to = null;
        }
        if (to != null) {                                   // неси клиенту
            double[] st = PvzBuild.STAFF[Math.max(0, to.slot)];
            tx = st[0]; tz = st[1]; col = Color.AQUA;
            spark = to.v.getLocation().add(0, 2.1, 0);
        } else if (fetch != null) {                         // забрать свой заказ (ближайший)
            Object loc = locate(fetch.order);
            if (loc instanceof Block blk) { int[] st = standAt(blk); tx = st[0] + 0.5; tz = st[1] + 0.5; marks.put(p.getUniqueId(), new Mark(blk, false)); }
            else if (loc instanceof Item it) { tx = it.getLocation().getX(); tz = it.getLocation().getZ(); spark = it.getLocation().add(0, 0.3, 0); }
            else return;
        } else if (held != null && !heldForClient) {        // раскладка: в ячейку
            int[] st = b.standCell(held.cell.getX(), held.cell.getZ());
            tx = st[0] + 0.5; tz = st[1] + 0.5; col = Color.LIME;
            marks.put(p.getUniqueId(), new Mark(held.cell, true));
        } else return;
        drawPath(p, tx, tz, col, spark);
    }
    /** Во время взлома: каждую секунду случайная бочка и случайный цвет. */
    private void crazyScanner(Player p) {
        List<Order> all = new ArrayList<>(orders.values());
        if (all.isEmpty()) return;
        Block bl = all.get(R.nextInt(all.size())).cell;
        marks.put(p.getUniqueId(), new Mark(bl, R.nextBoolean()));
        int[] st = b.standCell(bl.getX(), bl.getZ());
        Color[] cs = {Color.YELLOW, Color.LIME, Color.AQUA, Color.RED, Color.FUCHSIA};
        drawPath(p, st[0] + 0.5, st[1] + 0.5, cs[R.nextInt(cs.length)], null);
    }
    private void drawPath(Player p, double tx, double tz, Color col, Location spark) {
        Location from = p.getLocation();
        List<Location> pts = new ArrayList<>();
        pts.add(from.clone());
        pts.addAll(b.path(from.getX(), from.getZ(), tx, tz));
        Particle.DustOptions dust = new Particle.DustOptions(col, 1.1f);
        int budget = 140;
        for (int i = 1; i < pts.size() && budget > 0; i++) {
            Location a = pts.get(i - 1), c = pts.get(i);
            double d = Math.hypot(c.getX() - a.getX(), c.getZ() - a.getZ());
            for (double s = 0; s < d && budget > 0; s += 0.6, budget--) {
                double k = s / d;
                p.spawnParticle(Particle.DUST, a.getX() + (c.getX() - a.getX()) * k, PvzBuild.Y + 0.15, a.getZ() + (c.getZ() - a.getZ()) * k, 1, 0, 0, 0, 0, dust);
            }
        }
        if (spark != null) p.spawnParticle(Particle.HAPPY_VILLAGER, spark, 8, 0.3, 0.2, 0.3, 0);
    }
    /** Линии по 12 рёбрам блока цветом пути. Жёлтые — бери отсюда, зелёные — клади сюда. */
    private void drawMarks() {
        for (Player p : players()) {
            Mark m = marks.get(p.getUniqueId());
            if (m == null) continue;
            Particle.DustOptions dust = new Particle.DustOptions(m.put ? Color.LIME : Color.YELLOW, 0.6f);
            double x0 = m.block.getX() - 0.04, y0 = m.block.getY() - 0.04, z0 = m.block.getZ() - 0.04, L = 1.08;
            for (int axis = 0; axis < 3; axis++) for (int e = 0; e < 4; e++) for (int i = 0; i <= 8; i++) {
                double t = i / 8.0 * L, u = (e & 1) * L, v = (e >> 1) * L;
                double x = x0 + (axis == 0 ? t : u), y = y0 + (axis == 1 ? t : axis == 0 ? u : v), z = z0 + (axis == 2 ? t : v);
                p.spawnParticle(Particle.DUST, x, y, z, 1, 0, 0, 0, 0, dust, true);
            }
        }
    }

    // ================================================================ МОЧА ОТМЕНЫ
    public void onButton(Player p) {
        peeUntil.put(p.getUniqueId(), now + 240);
        peeHit.remove(p.getUniqueId());
        p.showTitle(Title.title(Component.text("МОЧА ОТМЕНЫ", NamedTextColor.YELLOW).decorate(TextDecoration.BOLD),
                Component.text("12 секунд, один клиент. Подойди к зависшему и смотри на него.", NamedTextColor.GRAY),
                Title.Times.times(Duration.ZERO, Duration.ofMillis(1500), Duration.ofMillis(400))));
        p.playSound(p.getLocation(), Sound.BLOCK_WATER_AMBIENT, 1f, 1.4f);
    }
    private void peeTick() {
        for (var e : new ArrayList<>(peeUntil.entrySet())) {
            Player p = Bukkit.getPlayer(e.getKey());
            if (p == null || !inGame(p) || now > e.getValue()) { peeUntil.remove(e.getKey()); peeHit.remove(e.getKey()); continue; }
            if (now % 2 == 0) emitPee(p);
            if (now % 4 == 0) {
                Vector dir = p.getLocation().getDirection().setY(0);
                if (dir.lengthSquared() < 1e-4) continue;
                dir.normalize();
                if (peeHit.contains(p.getUniqueId())) continue;   // одно нажатие = одна отмена
                Customer best = null;
                double bestD = 99;
                for (Customer c : customers) {
                    if (c.st == CS.LEAVING || c.st == CS.STEAL || c.shrinkAt != null) continue;
                    Vector to = c.v.getLocation().toVector().subtract(p.getLocation().toVector()).setY(0);
                    double dist = to.length();
                    if (dist < 3.2 && dist > 0.01 && to.normalize().dot(dir) > 0.8 && dist < bestD) { best = c; bestD = dist; }
                }
                if (best != null) {
                    cancelCustomer(best, p);
                    peeHit.add(p.getUniqueId());
                    e.setValue(Math.min(e.getValue(), now + 40));
                }
            }
        }
        for (int i = pee.size() - 1; i >= 0; i--) if (now - peeBorn.get(i) > 10) { pee.get(i).remove(); pee.remove(i); peeBorn.remove(i); }
    }
    private static final BlockData PEE = Material.YELLOW_STAINED_GLASS.createBlockData();
    private void emitPee(Player p) {
        Location l = p.getLocation();
        Vector dir = l.getDirection().setY(0);
        if (dir.lengthSquared() < 1e-4) return;
        dir.normalize();
        Location start = l.clone().add(dir.clone().multiply(0.3)).add(0, 0.82, 0);
        start.setYaw(0); start.setPitch(0);
        BlockDisplay d = w.spawn(start, BlockDisplay.class, bd -> {
            bd.setBlock(PEE); bd.setPersistent(false); bd.addScoreboardTag("pvz");
            bd.setBrightness(new Display.Brightness(15, 15));
            bd.setTransformation(new Transformation(new Vector3f(-0.035f, 0, -0.035f), new AxisAngle4f(), new Vector3f(0.07f, 0.07f, 0.07f), new AxisAngle4f()));
        });
        pee.add(d); peeBorn.add(now);
        final Vector3f end = new Vector3f((float) (dir.getX() * 1.6) - 0.035f, -0.75f, (float) (dir.getZ() * 1.6) - 0.035f);
        Bukkit.getScheduler().runTaskLater(pl, () -> {
            if (!d.isValid()) return;
            d.setInterpolationDelay(0); d.setInterpolationDuration(8);
            d.setTransformation(new Transformation(end, new AxisAngle4f(), new Vector3f(0.05f, 0.05f, 0.05f), new AxisAngle4f()));
        }, 1);
    }
    private void cancelCustomer(Customer c, Player p) {
        c.shrinkAt = c.v.getLocation();
        if (c.order != null && !c.order.done) {
            removeParcelEverywhere(c.order);
            c.order.done = true;
            orders.remove(c.order.code);
            cancelled++;
        }
        if (c.claimedBy != null) { c.claimedBy.jobs.remove(c); c.claimedBy = null; }
        c.slot = -1;
        c.st = CS.LEAVING;
        c.walk.pts.clear();
        if (c.label != null) c.label.text(Component.text("*в шоке*", NamedTextColor.YELLOW));
        w.playSound(c.v.getLocation(), Sound.ENTITY_VILLAGER_HURT, 1f, 1.4f);
        broadcast(Component.text("[ПВЗ] Заказ " + (c.order != null ? c.order.code : "?") + " отменён по техническим причинам. Рейтинг не пострадал (магия)", NamedTextColor.YELLOW));
        for (int i = 1; i <= 20; i++) {
            final int k = i;
            Bukkit.getScheduler().runTaskLater(pl, () -> {
                if (!c.v.isValid()) return;
                AttributeInstance a = c.v.getAttribute(Attribute.SCALE);
                if (a != null) a.setBaseValue(Math.max(0.06, 1.0 - k * 0.047));
                if (k == 20) { w.spawnParticle(Particle.POOF, c.v.getLocation().add(0, 0.3, 0), 15, 0.2, 0.2, 0.2, 0.02); removeCustomer(c, false); }
            }, i);
        }
        save();
    }

    // ================================================================ игроки
    public boolean isMember(UUID u) { return members.contains(u); }
    public boolean inGame(Player p) { return p.isOnline() && p.getWorld().equals(w) && members.contains(p.getUniqueId()); }
    public List<Player> players() {
        List<Player> out = new ArrayList<>();
        for (Player p : w.getPlayers()) if (members.contains(p.getUniqueId()) && !DobroPlugin.exempt(p)) out.add(p);
        return out;
    }
    public void join(Player p) {
        members.add(p.getUniqueId());
        save();
        p.setGameMode(GameMode.ADVENTURE);
        p.teleport(new Location(w, PvzBuild.SPAWN[0], PvzBuild.Y, PvzBuild.SPAWN[1], 180, 0));
        // старые посылки из прошлых смен
        for (int i = 0; i < p.getInventory().getSize(); i++) {
            String c = codeOf(p.getInventory().getItem(i));
            if (c != null && !orders.containsKey(c)) p.getInventory().setItem(i, null);
        }
        p.showTitle(Title.title(Component.text("СМЕНА В ПВЗ", NamedTextColor.GOLD).decorate(TextDecoration.BOLD),
                Component.text("днём клиенты · ночью завоз · завхоз в туалете", NamedTextColor.GRAY),
                Title.Times.times(Duration.ofMillis(300), Duration.ofMillis(3500), Duration.ofMillis(800))));
        p.sendMessage(Component.text("[ПВЗ] ", NamedTextColor.GOLD).append(Component.text(
                "Посылки бери из прицепа на рампе и раскладывай по ячейкам (адрес — в описании). Клиент у кассы называет заказ — неси и ПКМ по нему. "
                        + "Днём (9:00–21:00) приходят клиенты, ночью — машина с посылками на весь следующий день. Изумруды тратишь у завхоза в туалете. "
                        + "Клиент завис — кнопка в туалете. /pvz leave — уйти со смены.", NamedTextColor.WHITE)));
    }
    public void leave(Player p) {
        members.remove(p.getUniqueId());
        stashParcels(p);
        p.setScoreboard(Bukkit.getScoreboardManager().getMainScoreboard());
        if (bar != null) p.hideBossBar(bar);
        save();
        p.teleport(Bukkit.getWorlds().get(0).getSpawnLocation());
    }
    @EventHandler
    public void onWorldChange(org.bukkit.event.player.PlayerChangedWorldEvent e) {
        if (!e.getFrom().equals(w)) return;   // унёс посылки в другой мир — не унёс
        stashParcels(e.getPlayer());
        e.getPlayer().setScoreboard(Bukkit.getScoreboardManager().getMainScoreboard());
        if (bar != null) e.getPlayer().hideBossBar(bar);
    }
    void broadcast(Component c) { for (Player p : players()) p.sendMessage(c); }
    private static double clamp(double r) { return Math.max(1.0, Math.min(5.0, r)); }
    private static String fmt(double d) { return String.format(Locale.ROOT, "%.1f", d); }
    static ItemStack item(Material m, Component name, List<Component> lore) {
        ItemStack it = new ItemStack(m);
        ItemMeta meta = it.getItemMeta();
        meta.displayName(name.decoration(TextDecoration.ITALIC, false));
        meta.lore(lore.stream().map(c -> c.decoration(TextDecoration.ITALIC, false)).toList());
        it.setItemMeta(meta);
        return it;
    }

    // ================================================================ доска
    private void updateBoard() {
        if (board == null || !board.isValid()) return;
        if (now < blackoutUntil) { board.text(Component.text("компьютер не работает:\nв розетке ничего нет", NamedTextColor.DARK_GRAY)); return; }
        Component t = Component.text(clockText() + " · " + (isOpen() ? "ОТКРЫТО" : "ЗАКРЫТО") + " · " + fmt(rating) + " ★\n", NamedTextColor.GOLD).decorate(TextDecoration.BOLD);
        List<Customer> atc = counterList();
        t = t.append(Component.text("На кассе (" + atc.size() + "/" + slotsActive() + "):\n", NamedTextColor.WHITE).decoration(TextDecoration.BOLD, false));
        int shown = 0;
        for (Customer c : atc) {
            if (shown++ >= 10) break;
            double left = pat(c) - (now - c.counterSince) / 20.0;
            NamedTextColor col = left > pat(c) * 0.5 ? NamedTextColor.GREEN : left > 0 ? NamedTextColor.YELLOW : NamedTextColor.RED;
            if (netDown()) { t = t.append(Component.text(" " + code(c) + "  нет сети\n", NamedTextColor.GRAY).decoration(TextDecoration.BOLD, false)); continue; }
            t = t.append(Component.text(" " + code(c) + " → " + cellText(c) + "  ", NamedTextColor.WHITE).decoration(TextDecoration.BOLD, false))
                    .append(Component.text((int) Math.ceil(left) + "с" + (c.claimedBy != null ? " (помощник)" : who(c).isEmpty() ? "" : " (" + who(c) + ")") + "\n", col).decoration(TextDecoration.BOLD, false));
        }
        long q = customers.stream().filter(c -> c.st == CS.QUEUE || c.st == CS.WALK_IN).count();
        long inTruck = orders.values().stream().filter(o -> "TRUCK".equals(o.where)).count();
        long stored = orders.values().size() - inTruck;
        String truckLine = switch (truck.st) {
            case DOCKED -> truckLeft() == 0 ? "машина пустая, ждёт возвраты" : now < truck.nextFineAt && now - truck.dockedAt < truck.limit ? "разгрузить за " + mmss(truck.nextFineAt - now) : "ПРОСТОЙ! штраф через " + mmss(Math.max(0, truck.nextFineAt - now));
            case ARRIVING -> "машина подъезжает...";
            case LEAVING -> "машина уезжает";
            default -> nextTruckAt == Long.MAX_VALUE ? "завоз ночью, после 21:00" : "завоз через " + mmss(Math.max(0, nextTruckAt - now));
        };
        t = t.append(Component.text("Очередь: " + q + " · клиенты каждые " + customerInterval() / 20 + " с\n", NamedTextColor.GRAY).decoration(TextDecoration.BOLD, false))
                .append(Component.text("Склад: " + stored + " · в машине: " + inTruck + " · возвратов ждут: " + returnsPending + "\n", NamedTextColor.GRAY).decoration(TextDecoration.BOLD, false))
                .append(Component.text(truckLine + "\n", NamedTextColor.AQUA).decoration(TextDecoration.BOLD, false))
                .append(Component.text((isOpen() ? "след. волна через " + mmss(Math.max(0, nextCustomerAt - now)) : "клиенты с 9:00") + (debt > 0 ? " · ДОЛГ " + debt : "") + (loan > 0 ? " · КРЕДИТ " + loan : ""), debt > 0 ? NamedTextColor.RED : NamedTextColor.DARK_GRAY).decoration(TextDecoration.BOLD, false));
        board.text(t);
    }
    private static String mmss(long ticks) { long s = ticks / 20; return (s / 60) + ":" + String.format(Locale.ROOT, "%02d", s % 60); }

    // ================================================================ старт / тик
    private boolean lights = true;
    public void start() {
        b.ticketChunks(pl);
        try { b.prepareLights(pl); } catch (Exception ex) { pl.getLogger().warning("свет ПВЗ: " + ex); }
        b.setLights(true); b.forceLights(false); lights = false;
        b.computeGrid();
        int wiped = b.wipeParcels(this::isParcel);
        if (wiped > 0) pl.getLogger().info("ПВЗ: убрал " + wiped + " старых посылок");
        statics.addAll(b.spawnLabels());
        double[] up = b.upgrader();
        upgrader = npc(new Location(w, up[0], PvzBuild.Y, up[1], -90, 0), Villager.Profession.WEAPONSMITH, Villager.Type.SWAMP, "pvz_upgrader");
        statics.add(w.spawn(new Location(w, b.xMin - 4.96, PvzBuild.Y + 2.6, 26.5, -90, 0), TextDisplay.class, t -> {
            t.setPersistent(false); t.setBillboard(Display.Billboard.FIXED); t.setRotation(-90, 0); t.addScoreboardTag("pvz");
            t.text(Component.text("Обоссы клиента —\nотмени заказ!", NamedTextColor.BLACK));
            t.setBackgroundColor(Color.fromARGB(230, 230, 220, 200));
            t.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(), new Vector3f(0.5f, 0.5f, 0.5f), new AxisAngle4f()));
        }));
        statics.add(w.spawn(new Location(w, b.xMin - 0.06 + 0.0 + 0.1, PvzBuild.Y + 2.4, 25.0, -90, 0), TextDisplay.class, t -> {
            t.setPersistent(false); t.setBillboard(Display.Billboard.FIXED); t.setRotation(-90, 0); t.addScoreboardTag("pvz");
            t.text(Component.text("ТУАЛЕТ", NamedTextColor.WHITE).decorate(TextDecoration.BOLD).append(Component.text("\nзавхоз и кнопка", NamedTextColor.GRAY).decoration(TextDecoration.BOLD, false)));
            t.setBackgroundColor(Color.fromARGB(200, 90, 30, 140)); t.setBrightness(new Display.Brightness(15, 15));
        }));
        statics.add(w.spawn(new Location(w, 9.5, PvzBuild.Y + 3.7, 14.94, 180, 0), TextDisplay.class, t -> {
            t.setPersistent(false); t.setBillboard(Display.Billboard.FIXED); t.setRotation(180, 0); t.addScoreboardTag("pvz");
            t.text(Component.text("ПУНКТ ВЫДАЧИ", NamedTextColor.WHITE).decorate(TextDecoration.BOLD));
            t.setBackgroundColor(Color.fromARGB(230, 110, 30, 160)); t.setBrightness(new Display.Brightness(15, 15));
            t.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(), new Vector3f(1.4f, 1.4f, 1.4f), new AxisAngle4f()));
        }));
        statics.add(label(upgrader, Component.text("Завхоз\n", NamedTextColor.GOLD).decorate(TextDecoration.BOLD).append(Component.text("прокачка (ПКМ)", NamedTextColor.GRAY).decoration(TextDecoration.BOLD, false)), 0.75f));
        statics.add(upgrader);
        board = w.spawn(new Location(w, PvzBuild.BOARD[0], PvzBuild.Y + 1.95, PvzBuild.BOARD[1], 0, 0), TextDisplay.class, t -> {
            t.setPersistent(false); t.setBillboard(Display.Billboard.VERTICAL); t.setLineWidth(230);
            t.setAlignment(TextDisplay.TextAlignment.LEFT);
            t.setBackgroundColor(Color.fromARGB(220, 15, 20, 45)); t.setBrightness(new Display.Brightness(15, 15));
            t.addScoreboardTag("pvz");
            t.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(), new Vector3f(0.55f, 0.55f, 0.55f), new AxisAngle4f()));
        });
        statics.add(board);
        placeCash();
        placeAuthorSign();
        casino.build();
        booze.build();
        bankHouse.build();
        spawnHelpers();
        b.placeReturnChests();
        b.powerCut(false, R); b.forceLights(false);
        clock = CLOSE;           // начинаем с ночи: склад пустой, сначала завоз
        nextTruckAt = now + 100;
        nextEvent = Long.MAX_VALUE;
        nextInspection = now + inspectionInterval();
        nextCustomerAt = Long.MAX_VALUE;
    }
    public void stop() {
        save();
        if (blackoutUntil > 0) b.powerCut(false, R);
        if (bar != null) for (Player p : w.getPlayers()) p.hideBossBar(bar);
        for (Vandal v : vandals) { v.label.remove(); v.v.remove(); }
        vandals.clear();
        if (osha != null) { for (Entity e : osha.getPassengers()) e.remove(); osha.remove(); osha = null; }
        for (var st : broken.values()) st.update(true, false);
        broken.clear();
        drain(0);
        casino.refund();
        vacuum(null, true);
        for (Customer c : customers) { int n = c.stolen; c.stolen = 0; cashAdd(n); }   // вор не успел
        if (school != null) { for (Player p : w.getPlayers()) for (Sound x : playing) p.stopSound(x, org.bukkit.SoundCategory.RECORDS); school.remove(); school = null; }
        if (banker != null) { banker.remove(); banker = null; }
        for (Collector c : collectors) c.g.remove();
        collectors.clear();
        save();
        if (boss != null) { for (Entity e : boss.getPassengers()) e.remove(); boss.remove(); }
        for (Player p : players()) p.setScoreboard(Bukkit.getScoreboardManager().getMainScoreboard());
        for (Customer c : new ArrayList<>(customers)) removeCustomer(c, false);
        for (Helper h : helpers) { if (h.label != null) h.label.remove(); h.v.remove(); }
        helpers.clear();
        for (Helper h : quitting) { h.label.remove(); h.v.remove(); }
        quitting.clear();
        if (goat != null) { for (Entity e : goat.getPassengers()) e.remove(); goat.remove(); goat = null; }
        for (Player p : w.getPlayers()) removeSettings(p);
        for (Entity e : statics) e.remove();
        statics.clear();
        for (BlockDisplay d : truck.parts) d.remove();
        if (truck.door != null) truck.door.remove();
        if (truck.sign != null) truck.sign.remove();
        for (BlockDisplay d : pee) d.remove();
    }
    public void tick() {
        boolean active = !players().isEmpty();
        if (active != lights) { lights = active; b.setLights(active); if (active && now < blackoutUntil) b.powerCut(true, R); }   // свет горит, пока кто-то на смене
        if (now % 4 == 0 || !active) autoDoors();
        if (!active) return;  // никого нет — время стоит
        now++;
        for (Customer c : new ArrayList<>(customers)) c.walk.tick();
        for (Helper h : helpers) h.walk.tick();
        for (Helper h : new ArrayList<>(quitting)) h.walk.tick();
        truckTick();
        peeTick();
        if (now % 10 == 0) { customersLogic(); assignTasks(); helpersLogic(); }
        clockTick();
        eventsTick();
        if (isOpen() && now >= nextCustomerAt) {
            spawnCustomers(waveSize(), 26);
            nextCustomerAt = now + (now < ponosUntil ? Math.min(300, customerInterval() / 2) : customerInterval());
        }
        if (now % 10 == 5) for (Player p : players()) enforceCap(p);
        if (now % 5 == 0) drawMarks();
        fragileTick();
        for (Player p : players()) if (now % 20 == 7) ensureSettings(p);
        if (hacked() && now % 10 == 0) updateSidebar();
        if (now % 20 == 0) {
            auditItems();
            updateBoard();
            if (lv("scanner") > 0) for (Player p : players()) scanner(p); else marks.clear();
            for (Player p : players()) {
                int n = parcelsOn(p);
                boolean task = !tasksOf(p).isEmpty();
                Component pocket = Component.text((task ? "  ·  карманы " : "Посылок в карманах: ") + n + "/" + pocketCap(), n >= pocketCap() ? NamedTextColor.GOLD : NamedTextColor.YELLOW);
                if (n > 0 && hasFragile(p)) pocket = pocket.append(Component.text("  ·  ХРУПКОЕ, шагом!", NamedTextColor.AQUA));
                if (task) p.sendActionBar(n > 0 ? taskText(p).append(pocket) : taskText(p));
                else if (n > 0) p.sendActionBar(pocket);
            }
        }
        if (now % 100 == 0 && lv("coffee") > 0)
            for (Player p : players()) p.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, 140, 0, false, false, true));
        if (now % 1200 == 0) { save(); cleanupLost(); }
        if (now >= nextInspection && boss == null) startInspection();
        if (boss != null) bossWalk.tick();
        restoreTick();
        if (now % 20 == 0) {
            updateSidebar();
            for (Player p : players()) if (p.getLocation().getY() < PvzBuild.OY - 15) {   // упал в пустоту — обратно на смену
                p.teleport(new Location(w, PvzBuild.SPAWN[0], PvzBuild.Y, PvzBuild.SPAWN[1], 180, 0));
                p.setFallDistance(0);
                p.sendActionBar(Component.text("Пустота вернула тебя на смену. Работай.", NamedTextColor.GRAY));
            }
        }
    }

    private final Map<String, Boolean> doorState = new HashMap<>();
    private void autoDoors() {
        for (int[] d : new int[][]{PvzBuild.DOOR_STREET, PvzBuild.DOOR_WAREHOUSE}) {
            double cx = d[0] + 0.5, cz = d[2] + 0.5;
            boolean near = false;
            for (Player p : w.getPlayers()) if (Math.hypot(p.getLocation().getX() - cx, p.getLocation().getZ() - cz) < 1.9 && Math.abs(p.getLocation().getY() - d[1]) < 2) { near = true; break; }
            if (!near) for (Customer c : customers) if (Math.hypot(c.v.getLocation().getX() - cx, c.v.getLocation().getZ() - cz) < 1.7) { near = true; break; }
            if (!near) for (Helper h : helpers) if (Math.hypot(h.v.getLocation().getX() - cx, h.v.getLocation().getZ() - cz) < 1.7) { near = true; break; }
            if (!near) for (Helper h : quitting) if (Math.hypot(h.v.getLocation().getX() - cx, h.v.getLocation().getZ() - cz) < 1.7) { near = true; break; }
            if (!near) for (Vandal v : vandals) if (Math.hypot(v.v.getLocation().getX() - cx, v.v.getLocation().getZ() - cz) < 2) { near = true; break; }
            if (!near) for (Collector c : collectors) if (Math.hypot(c.g.v.getLocation().getX() - cx, c.g.v.getLocation().getZ() - cz) < 1.9) { near = true; break; }
            if (!near) for (Entity x : new Entity[]{boss, osha, goat, school == null ? null : school.v, banker == null ? null : banker.v}) if (x != null && Math.hypot(x.getLocation().getX() - cx, x.getLocation().getZ() - cz) < 1.9) near = true;
            String k = d[0] + "," + d[2];
            if (!Objects.equals(doorState.get(k), near)) { doorState.put(k, near); b.setDoor(d, near); }
        }
    }

    // ================================================================ табло заказов (скорборд)
    private org.bukkit.scoreboard.Scoreboard sb;
    private org.bukkit.scoreboard.Objective sbObj;
    private void updateSidebar() {
        if (lv("board") == 0 && loan == 0 && players().stream().noneMatch(p -> bankOf(p) > 0)) { if (sb != null) for (Player p : players()) if (p.getScoreboard() == sb) p.setScoreboard(Bukkit.getScoreboardManager().getMainScoreboard()); return; }
        boolean full = lv("board") > 0;
        if (sb == null) {
            sb = Bukkit.getScoreboardManager().getNewScoreboard();
            sbObj = sb.registerNewObjective("pvz", org.bukkit.scoreboard.Criteria.DUMMY, Component.text("ЗАКАЗЫ НА КАССЕ", NamedTextColor.GOLD).decorate(TextDecoration.BOLD));
            sbObj.setDisplaySlot(org.bukkit.scoreboard.DisplaySlot.SIDEBAR);
            sbObj.numberFormat(io.papermc.paper.scoreboard.numbers.NumberFormat.blank());
        }
        for (Player p : players()) if (p.getScoreboard() != sb) p.setScoreboard(sb);
        List<Component> lines = new ArrayList<>();
        List<Customer> atc = full ? counterList() : List.of();
        sbObj.displayName(Component.text(full ? "ЗАКАЗЫ НА КАССЕ" : "ПВЗ", NamedTextColor.GOLD).decorate(TextDecoration.BOLD));
        for (Customer c : atc) {
            if (lines.size() >= 10) break;
            if (netDown()) { lines.add(Component.text(code(c), NamedTextColor.WHITE).append(Component.text("  нет сети", NamedTextColor.DARK_GRAY))); continue; }
            double left = pat(c) - (now - c.counterSince) / 20.0;
            NamedTextColor col = left > pat(c) * 0.5 ? NamedTextColor.GREEN : left > 0 ? NamedTextColor.YELLOW : NamedTextColor.RED;
            lines.add(Component.text(code(c) + " ", NamedTextColor.WHITE).append(Component.text(cellText(c) + " ", NamedTextColor.AQUA))
                    .append(Component.text((int) Math.ceil(left) + "с", col)).append(Component.text(c.angry2 ? " ЗЛОЙ" : "", NamedTextColor.DARK_RED)).append(Component.text(c.claimedBy != null ? " ☺" : who(c).isEmpty() ? "" : " " + who(c), NamedTextColor.GRAY)));
        }
        if (full && atc.isEmpty()) lines.add(Component.text("никого ☺", NamedTextColor.GRAY));
        long stuck = customers.stream().filter(c -> c.st == CS.STUCK).count();
        if (stuck > 0) lines.add(Component.text("Помочь распаковать: " + stuck, NamedTextColor.RED));
        lines.add(Component.text("Очередь: " + customers.stream().filter(c -> c.st == CS.QUEUE || c.st == CS.WALK_IN).count() + " · ★ " + fmt(rating), NamedTextColor.GRAY));
        if (debt > 0) lines.add(Component.text("Штрафы: " + debt, NamedTextColor.RED));
        for (Player p : players()) if (bankOf(p) > 0) lines.add(Component.text((hasCard(p) ? "Карта " : "Заморожено ") + p.getName() + ": " + bankOf(p), hasCard(p) ? NamedTextColor.GREEN : NamedTextColor.AQUA));
        if (nextTired > 0) lines.add(Component.text("ОЧЕРЕДЬ УСТАЛА: ★ вниз", NamedTextColor.RED));
        if (loan > 0) lines.add(Component.text("КРЕДИТ: " + loan + (loan > collectorsAt() ? " ☠" : ""), loan > collectorsAt() ? NamedTextColor.DARK_RED : NamedTextColor.GOLD).decorate(TextDecoration.BOLD));
        for (int i = 0; i < 15; i++) {
            String key = "l" + i;
            if (i < lines.size()) { var sc = sbObj.getScore(key); sc.setScore(15 - i); sc.customName(lines.get(i)); }
            else sb.resetScores(key);
        }
    }

    // ================================================================ БЕДСТВИЯ ПО РАСПИСАНИЮ
    /** Что сегодня случится и во сколько (по игровым часам). */
    record Plan(double at, Runnable what) { }
    private final List<Plan> plans = new ArrayList<>();
    private double randomTime(double from, double to) { return OPEN + (CLOSE - OPEN) * (from + R.nextDouble() * (to - from)); }
    private void planDay() {
        plans.clear();
        // кредит: проценты и визиты идут независимо от остальных событий
        if (loan > 0) {
            int was = loan;
            loan = (int) Math.ceil(loan * (1 + pl.cfg().getDouble("pvz.loan-interest", 0.10)));
            broadcast(Component.text("[ПВЗ] По кредиту накапало " + (loan - was) + ". Теперь должны " + loan, NamedTextColor.RED));
            if (day - loanVisit >= 2) plans.add(new Plan(randomTime(0.1, 0.6), this::startBanker));
            if (loan > collectorsAt()) plans.add(new Plan(randomTime(0.15, 0.7), this::startCollectors));
        }
        if (!pl.cfg().getBoolean("pvz.events", true)) return;
        if (loan == 0 && R.nextDouble() < pl.cfg().getDouble("pvz.credit-offer-chance", 0.35)) plans.add(new Plan(randomTime(0.1, 0.7), this::startBanker));
        if (R.nextDouble() < pl.cfg().getDouble("pvz.flood-chance", 0.30)) plans.add(new Plan(randomTime(0.05, 0.75), this::startFlood));
        double r = R.nextDouble(), twice = pl.cfg().getDouble("pvz.boom-twice-chance", 0.10);
        int booms = r < twice ? 2 : r < twice + pl.cfg().getDouble("pvz.boom-chance", 0.25) ? 1 : 0;
        for (int i = 0; i < booms; i++) plans.add(new Plan(randomTime(0.05 + 0.45 * i, 0.45 + 0.45 * i), this::startBoom));
    }
    private void disastersTick() {
        if (isOpen() && now % 20 == 3) for (Plan p : new ArrayList<>(plans)) if (clock >= p.at) { plans.remove(p); p.what.run(); }
        floodTick();
        schoolTick();
        bankerTick();
        collectorsTick();
        casino.tick(now);
        payoutTick();
        booze.tick(now);
        bankHouse.tick(now);
        if (now % 20 == 9) updateCash();
    }

    // ---- потоп ----
    private final Map<Block, BlockData> flooded = new HashMap<>();
    private long floodStart = -1;
    private static final int RISE = 1200, HOLD = 600, LAYERS = 5;
    public String startFlood() {
        String no = paused(); if (no != null) return no;
        if (floodStart >= 0) return "Уже топит";
        floodStart = now;
        bankHouse.news(bankHouse.wb, -0.05, "ПВЗ ушёл под воду");
        shout("ПОТОП", "сверху кто-то забыл закрыть кран", NamedTextColor.BLUE, Sound.AMBIENT_UNDERWATER_ENTER, 0.7f);
        broadcast(Component.text("[ПВЗ] Нас топят! За минуту зальёт до потолка. Работаем вплавь", NamedTextColor.BLUE));
        return "Потоп пошёл";
    }
    private void floodTick() {
        if (floodStart < 0) return;
        long t = now - floodStart;
        if (t < RISE + HOLD && now % 3 == 0) for (Player p : players()) {     // капает с потолка
            Location l = p.getLocation();
            for (int i = 0; i < 10; i++) {
                double x = l.getX() + (R.nextDouble() - 0.5) * 16, z = l.getZ() + (R.nextDouble() - 0.5) * 16;
                double top = (z < PvzBuild.WALL_Z + 1 ? PvzBuild.OY + 5 : PvzBuild.CEIL) - 0.1;
                if (z > 16 && b.walkable((int) Math.floor(x), (int) Math.floor(z))) p.spawnParticle(Particle.FALLING_WATER, x, top, z, 1, 0, 0, 0, 0);
            }
            if (now % 60 == 0) p.playSound(l, Sound.WEATHER_RAIN, 0.5f, 0.9f);
        }
        int stepLen = RISE / (LAYERS * 8);                                     // каждый слой поднимается восемью ступеньками
        if (t < RISE && t % stepLen == 0) {
            int step = (int) (t / stepLen), layer = step / 8, level = 7 - step % 8;
            org.bukkit.block.data.Levelled wd = (org.bukkit.block.data.Levelled) Material.WATER.createBlockData();
            wd.setLevel(level);
            for (Block bl : b.floodLayer(PvzBuild.Y + layer)) {
                Material m = bl.getType();
                if (m.isAir() || m == Material.LIGHT) { flooded.putIfAbsent(bl, bl.getBlockData()); bl.setBlockData(wd, false); }
                else if (m == Material.WATER && flooded.containsKey(bl)) bl.setBlockData(wd, false);
            }
            if (step == 0) save();
        }
        if (t >= RISE + HOLD && (t - RISE - HOLD) % 30 == 0) {
            int layer = LAYERS - 1 - (int) ((t - RISE - HOLD) / 30);
            if (layer == LAYERS - 1) { broadcast(Component.text("[ПВЗ] Кран нашли. Вода уходит", NamedTextColor.GREEN)); for (Player p : players()) p.playSound(p.getLocation(), Sound.BLOCK_BUBBLE_COLUMN_WHIRLPOOL_INSIDE, 1f, 0.7f); }
            drain(PvzBuild.Y + Math.max(0, layer));
            if (layer <= 0) { drain(PvzBuild.Y); floodStart = -1; b.forceLights(blackoutUntil == 0); if (blackoutUntil > 0) b.powerCut(true, R); save(); }
        }
    }
    /** Убираем воду на этом слое и выше; если на её месте уже что-то построилось — не трогаем. */
    private void drain(int fromY) {
        for (var it = flooded.entrySet().iterator(); it.hasNext(); ) {
            var e = it.next();
            if (e.getKey().getY() < fromY) continue;
            if (e.getKey().getType() == Material.WATER) e.getKey().setBlockData(e.getValue(), false);
            it.remove();
        }
    }
    @EventHandler
    public void onFlow(org.bukkit.event.block.BlockFromToEvent e) { if (e.getBlock().getWorld().equals(w)) e.setCancelled(true); }

    @EventHandler
    public void onFluid(org.bukkit.event.block.FluidLevelChangeEvent e) { if (e.getBlock().getWorld().equals(w)) e.setCancelled(true); }

    // ---- взрыв на складе ----
    public String startBoom() {
        String no = paused(); if (no != null) return no;
        Location c = b.boomCenter(R);
        w.playSound(c, Sound.ENTITY_TNT_PRIMED, 3f, 0.8f);
        for (Player p : players()) { p.playSound(p.getLocation(), Sound.ENTITY_TNT_PRIMED, 0.7f, 0.8f); p.sendActionBar(Component.text("В какой-то посылке что-то тикает...", NamedTextColor.RED)); }
        later(50, () -> boom(c));
        return "Тикает у " + c.getBlockX() + " " + c.getBlockZ();
    }
    private void boom(Location c) {
        double rad = 4.6;
        int barrels = 0, parcels = 0, flying = 0;
        List<Block> hit = new ArrayList<>();
        int R0 = 5;
        for (int x = -R0; x <= R0; x++) for (int y = -2; y <= R0; y++) for (int z = -R0; z <= R0; z++) {
            Block bl = w.getBlockAt(c.getBlockX() + x, c.getBlockY() + y, c.getBlockZ() + z);
            if (bl.getY() <= PvzBuild.OY || bl.getY() > PvzBuild.CEIL || bl.getX() < b.xMin || bl.getZ() <= PvzBuild.WALL_Z) continue;   // пол, туалет и ПВЗ целы
            if (bl.getType().isAir() || bl.getType() == Material.WATER) continue;
            if (Math.sqrt(x * x + y * y + z * z) > rad - R.nextDouble() * 1.2) continue;
            hit.add(bl);
        }
        for (Block bl : hit) {
            BlockData bd = bl.getBlockData();
            if (bl.getState(false) instanceof Container ct) {
                barrels++;
                for (var v : new ArrayList<>(ct.getInventory().getViewers())) v.closeInventory();
                for (ItemStack it : ct.getInventory().getContents()) {
                    if (it == null) continue;
                    Order o = orders.get(codeOf(it));
                    if (o != null && o.fragile) o.broken = true;       // хрупкое не пережило
                    Item d = w.dropItem(bl.getLocation().add(0.5, 0.5, 0.5), o != null ? parcelItem(o) : it);
                    d.setUnlimitedLifetime(true);
                    d.setVelocity(away(c, bl).multiply(0.35).setY(0.35));
                    if (o != null) { o.where = d; parcels++; }
                }
                ct.getInventory().clear();
            }
            broken.putIfAbsent(bl, bl.getState());
            bl.setType(Material.AIR, false);
            if (bd.getMaterial() == Material.BARREL ? flying < 45 : flying < 60 && R.nextInt(3) == 0) {
                flying++;
                Vector v = away(c, bl).multiply(0.45 + R.nextDouble() * 0.5).setY(0.3 + R.nextDouble() * 0.6);
                w.spawn(bl.getLocation().add(0.5, 0, 0.5), org.bukkit.entity.FallingBlock.class, f -> {
                    f.setBlockData(bd); f.setDropItem(false); f.setCancelDrop(true); f.setHurtEntities(false); f.setPersistent(false);
                    f.addScoreboardTag("dobro_drop"); f.setVelocity(v);
                });
            }
        }
        restoreAt = Math.max(restoreAt == Long.MAX_VALUE ? 0 : restoreAt, now + 1200);
        w.spawnParticle(Particle.EXPLOSION_EMITTER, c, 4, 1.5, 1, 1.5, 0);
        w.spawnParticle(Particle.LARGE_SMOKE, c, 120, 3, 2, 3, 0.05);
        for (Player p : players()) {
            double d = p.getLocation().distance(c);
            p.playSound(p.getLocation(), Sound.ENTITY_GENERIC_EXPLODE, (float) Math.max(0.35, 1.3 - d / 30), 0.7f);
            if (d < 9) {
                hurt(p, 6 * (1 - d / 9), null);
                p.setVelocity(p.getLocation().toVector().subtract(c.toVector()).setY(0).normalize().multiply(1.4 * (1 - d / 10)).setY(0.6));
            }
        }
        bankHouse.news(bankHouse.wb, -0.08, "у ПВЗ взорвался склад");
        shout("БАБАХ", "минус " + barrels + " бочек", NamedTextColor.RED, Sound.ENTITY_GENERIC_EXPLODE, 0.6f);
        broadcast(Component.text("[ПВЗ] Кусок склада взорвался к хренам собачьим. Бочек: " + barrels + ", посылок раскидало: " + parcels + ". Через минуту само отстроится", NamedTextColor.RED));
        pl.getLogger().info("ПВЗ взрыв: блоков " + hit.size() + ", бочек " + barrels + ", посылок " + parcels);
        save();
    }
    private Vector away(Location c, Block bl) {
        Vector v = bl.getLocation().add(0.5, 0.5, 0.5).toVector().subtract(c.toVector()).setY(0);
        return v.lengthSquared() < 0.05 ? new Vector(R.nextDouble() - 0.5, 0, R.nextDouble() - 0.5).normalize() : v.normalize();
    }
    /** Больно, но не насмерть: минимум одно сердце остаётся. */
    private void hurt(Player p, double dmg, Entity by) {
        dmg = Math.min(dmg, p.getHealth() - 2);
        if (dmg <= 0) return;
        pl.allowDamage(p.getUniqueId());
        try { p.setNoDamageTicks(0); if (by != null) p.damage(dmg, by); else p.damage(dmg); } finally { pl.disallowDamage(p.getUniqueId()); }
    }

    // ---- гость: простой NPC, который приходит, стоит и уходит ----
    final class Guest {
        final Villager v; final TextDisplay label; final Walker walk;
        boolean here, out; long until; int clicks;
        Guest(Villager.Profession prof, Villager.Type type, String tag, Component name, double speed) {
            v = npc(new Location(w, PvzBuild.STREET[0], PvzBuild.Y, PvzBuild.STREET[1], 0, 0), prof, type, tag);
            label = label(v, name, 0.75f);
            walk = new Walker(v, speed);
        }
        void remove() { label.remove(); v.remove(); }
        void goAway(Runnable gone) { if (out) return; out = true; here = false; walk.go(PvzBuild.STREET[0], PvzBuild.STREET[1], () -> { remove(); gone.run(); }); }
    }

    // ---- школьник с колонкой ----
    private Guest school;
    private List<Sound> playing = new ArrayList<>();
    private static final String[] SCHOOL_SAY = {"О ДА КАЧАЕТ!", "СИКС СЕВЕН!", "СЛЕЙ!", "ВАЙБ!!!", "ЭТО БАЗА", "СИГМА ТРЕК"};
    public String startSchool() {
        String no = paused(); if (no != null) return no;
        if (school != null) return "Один школьник уже тут, второго сервак не переживёт";
        school = new Guest(Villager.Profession.NONE, Villager.Type.PLAINS, "pvz_school", Component.text("Школьник с колонкой", NamedTextColor.LIGHT_PURPLE), 0.16);
        school.v.setBaby();
        school.v.getEquipment().setItemInMainHand(new ItemStack(Material.JUKEBOX));
        school.walk.go(QUEUE[1][0], QUEUE[1][1], () -> {
            school.here = true;
            school.until = now + 700;
            face(school.v, 0);
            playing = new ArrayList<>(org.bukkit.Registry.SOUNDS.stream().filter(x -> { var k = org.bukkit.Registry.SOUNDS.getKey(x); return k != null && k.getKey().startsWith("music_disc."); }).toList());
            Collections.shuffle(playing, R);
            for (Player p : players()) for (Sound x : playing) p.playSound(school.v, x, org.bukkit.SoundCategory.RECORDS, 1f, 1f);
            broadcast(Component.text("[ПВЗ] Школьник врубил все пластинки разом (" + playing.size() + " шт.). ПКМ по нему три раза, чтобы отжать колонку", NamedTextColor.LIGHT_PURPLE));
        });
        return "Школьник идёт";
    }
    private void schoolTick() {
        if (school == null) return;
        school.walk.tick();
        if (school == null || !school.here) return;
        if (now % 25 == 0) {
            school.label.text(Component.text(SCHOOL_SAY[R.nextInt(SCHOOL_SAY.length)], TextColor.color(java.awt.Color.HSBtoRGB(R.nextFloat(), 0.6f, 1f) & 0xFFFFFF)).decorate(TextDecoration.BOLD));
            w.spawnParticle(Particle.NOTE, school.v.getLocation().add(0, 1.4, 0), 6, 0.5, 0.3, 0.5, 1);
        }
        AttributeInstance a = school.v.getAttribute(Attribute.SCALE);
        if (a != null) a.setBaseValue(1.1 + 0.15 * Math.sin(now * 0.9));       // качает
        if (now >= school.until) schoolOut("ладно, у меня физра");
    }
    private void schoolOut(String s) {
        for (Player p : w.getPlayers()) for (Sound x : playing) p.stopSound(x, org.bukkit.SoundCategory.RECORDS);
        playing.clear();
        school.label.text(Component.text(s, NamedTextColor.GRAY));
        school.goAway(() -> school = null);
    }

    // ---- кредит ----
    private int loan, loanVisit;
    private Guest banker;
    private static final int[] LOANS = {10, 20, 40, 80, 200};
    private int collectorsAt() { return pl.cfg().getInt("pvz.loan-collectors", 500); }
    public String setLoan(int n) { loan = Math.max(0, n); save(); return "Кредит теперь " + loan; }
    public String startBanker() {
        String no = paused(); if (no != null) return no;
        if (banker != null) return "Кредитный менеджер уже тут";
        loanVisit = day;
        banker = new Guest(Villager.Profession.CARTOGRAPHER, Villager.Type.SNOW, "pvz_banker", Component.text("Кредитный менеджер\n", NamedTextColor.GREEN).decorate(TextDecoration.BOLD)
                .append(Component.text(loan > 0 ? "за вами " + loan : "изумруды без справок!", NamedTextColor.WHITE).decoration(TextDecoration.BOLD, false)), 0.12);
        banker.v.getEquipment().setItemInMainHand(new ItemStack(Material.EMERALD));
        broadcast(Component.text(loan > 0 ? "[ПВЗ] Пришёл кредитный менеджер, за вами " + loan + ". ПКМ — заплатить. Через 40 секунд полезет в карманы сам"
                : "[ПВЗ] Пришёл кредитный менеджер: изумруды под " + (int) Math.round(pl.cfg().getDouble("pvz.loan-interest", 0.10) * 100) + "% в день. ПКМ по нему, если совсем прижало", NamedTextColor.GREEN));
        banker.walk.go(QUEUE[2][0], QUEUE[2][1], () -> { banker.here = true; banker.until = now + 800; face(banker.v, 0); });
        return "Менеджер идёт";
    }
    private void bankerTick() {
        if (banker == null) return;
        banker.walk.tick();
        if (banker == null || !banker.here || now < banker.until) return;
        if (loan > 0) {     // никто не заплатил — берёт сам, треть от того, что на руках
            int got = 0;
            for (Player p : players()) got += takeEmeralds(p, Math.min(loan - got, (int) Math.ceil(emeraldsOn(p) / 3.0)));
            loan -= got;
            broadcast(Component.text(got > 0 ? "[ПВЗ] Менеджер вытащил из карманов " + got + ". Осталось " + loan : "[ПВЗ] Менеджер посмотрел в пустые карманы и вздохнул. Долг " + loan, NamedTextColor.RED));
            save();
        }
        bankerOut("ещё увидимся");
    }
    private void bankerOut(String s) { banker.label.text(Component.text(s, NamedTextColor.GRAY)); banker.goAway(() -> banker = null); }
    int emeraldsOn(Player p) { return pocketOf(p) + (hasCard(p) ? bankOf(p) : 0); }
    int pocketOf(Player p) { int n = 0; for (ItemStack it : p.getInventory().getContents()) if (it != null && it.getType() == Material.EMERALD) n += it.getAmount(); return n; }
    public static final class LoanHolder implements InventoryHolder { Inventory inv; boolean office; @Override public Inventory getInventory() { return inv; } }
    void openLoan(Player p, boolean office) {
        LoanHolder lh = new LoanHolder();
        lh.office = office;
        Inventory inv = Bukkit.createInventory(lh, 27, Component.text("Кредит" + (loan > 0 ? " · должны " + loan : " · без справок")));
        lh.inv = inv;
        ItemStack pane = item(Material.GRAY_STAINED_GLASS_PANE, Component.text(" "), List.of());
        for (int i = 0; i < 27; i++) inv.setItem(i, pane);
        int pct = (int) Math.round(pl.cfg().getDouble("pvz.loan-interest", 0.10) * 100);
        for (int i = 0; i < LOANS.length; i++) {
            ItemStack it = item(Material.EMERALD, Component.text("Взять " + LOANS[i], NamedTextColor.GREEN).decorate(TextDecoration.BOLD), List.of(
                    Component.text(loan >= collectorsAt() ? "вам больше не дают" : "+" + pct + "% каждое утро на весь долг", NamedTextColor.GRAY)));
            it.setAmount(Math.min(64, LOANS[i]));
            inv.setItem(11 + i, it);
        }
        inv.setItem(4, item(Material.PAPER, Component.text("Договор", NamedTextColor.WHITE).decorate(TextDecoration.BOLD), List.of(
                Component.text("Проценты капают на проценты.", NamedTextColor.GRAY), Component.text("Менеджер заходит каждые 2 дня.", NamedTextColor.GRAY),
                Component.text("Долг больше " + collectorsAt() + " — придут коллекторы.", NamedTextColor.RED))));
        if (loan > 0) inv.setItem(22, repayItem(p));
        p.openInventory(inv);
        p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_TRADE, 1f, 1.2f);
    }
    private ItemStack repayItem(Player p) {
        return item(Material.GOLD_INGOT, Component.text("Погасить кредит (" + loan + ")", NamedTextColor.GOLD).decorate(TextDecoration.BOLD), List.of(Component.text("спишет " + Math.min(loan, emeraldsOn(p)) + " из твоих изумрудов", NamedTextColor.GRAY)));
    }
    private void repay(Player p) {
        int got = takeEmeralds(p, loan);
        if (got == 0) { p.sendActionBar(Component.text("Платить нечем", NamedTextColor.RED)); p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 1f, 0.7f); return; }
        loan -= got;
        broadcast(Component.text("[ПВЗ] " + p.getName() + " внёс по кредиту " + got + (loan > 0 ? ". Осталось " + loan : ". Кредит закрыт, свобода!"), NamedTextColor.GREEN));
        p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.8f, 1.5f);
        save();
    }
    private void loanClick(Player p, int slot, boolean office) {
        if (slot == 22 && loan > 0) {
            repay(p);
            Bukkit.getScheduler().runTask(pl, () -> p.closeInventory());
            if (!office && banker != null && !banker.out) bankerOut("приятно иметь дело");
            return;
        }
        if (slot < 11 || slot >= 11 + LOANS.length) return;
        if (!office && (banker == null || banker.out)) { Bukkit.getScheduler().runTask(pl, () -> p.closeInventory()); return; }
        if (loan >= collectorsAt()) { p.sendActionBar(Component.text("С вашей кредитной историей только к коллекторам", NamedTextColor.RED)); return; }
        int n = LOANS[slot - 11];
        loan += n;
        credit(p, n);
        p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1f, 0.8f);
        broadcast(Component.text("[ПВЗ] " + p.getName() + " взял кредит " + n + " на всех. Общий долг " + loan, NamedTextColor.GOLD));
        save();
        Bukkit.getScheduler().runTask(pl, () -> p.closeInventory());
        if (!office) bankerOut("поздравляю, вы в рабстве");
        else if (loanVisit == 0 || loan == n) loanVisit = day;
    }

    // ---- коллекторы ----
    final class Collector { Guest g; int hp = 5; long stun, nextHit; }
    private final List<Collector> collectors = new ArrayList<>();
    private long collectorsUntil;
    private int collected;
    private static final String[] COLLECTOR_SAY = {"ДОЛГ", "ГДЕ ИЗЮМЫ", "МЫ ПО-ХОРОШЕМУ", "ПРОЦЕНТЫ КАПАЮТ", "А ЕСЛИ НАЙДУ"};
    public String startCollectors() {
        String no = paused(); if (no != null) return no;
        if (!collectors.isEmpty()) return "Они уже тут";
        if (loan <= 0) return "Долга нет, выбивать нечего";
        int n = 2 + Math.min(3, loan / 500);
        collected = 0;
        collectorsUntil = now + 900;
        for (int i = 0; i < n; i++) {
            Collector c = new Collector();
            c.g = new Guest(Villager.Profession.BUTCHER, Villager.Type.TAIGA, "pvz_collector", Component.text(COLLECTOR_SAY[i % COLLECTOR_SAY.length], NamedTextColor.DARK_RED).decorate(TextDecoration.BOLD), 0.21);
            c.stun = now + i * 12;
            AttributeInstance a = c.g.v.getAttribute(Attribute.SCALE);
            if (a != null) a.setBaseValue(1.25);
            c.g.v.getEquipment().setItemInMainHand(new ItemStack(Material.IRON_AXE));
            collectors.add(c);
        }
        shout("КОЛЛЕКТОРЫ", "за вами " + loan + ". отбивайся ЛКМ или беги", NamedTextColor.DARK_RED, Sound.ENTITY_RAVAGER_ROAR, 0.8f);
        return "Коллекторов: " + n;
    }
    private void collectorsTick() {
        for (Collector c : new ArrayList<>(collectors)) {
            c.g.walk.tick();
            if (c.g.out || now < c.stun) continue;
            if (now > collectorsUntil || loan <= 0) { collectorLeave(c, "завтра зайдём"); continue; }
            Player near = null;
            double best = 1e9;
            for (Player p : players()) { double d = p.getLocation().distanceSquared(c.g.v.getLocation()); if (d < best) { best = d; near = p; } }
            if (near == null) continue;
            if (best < 2.9) {
                c.g.walk.pts.clear();
                if (now < c.nextHit) continue;
                c.nextHit = now + 22;
                hurt(near, 3, c.g.v);
                int got = takeEmeralds(near, Math.min(loan, 4));
                loan -= got; collected += got;
                w.playSound(near.getLocation(), Sound.ENTITY_PLAYER_ATTACK_STRONG, 1f, 0.8f);
                near.sendActionBar(Component.text(got > 0 ? "Коллектор выбил " + got + " изумрудов" : "Коллектор: «А если найду?»", NamedTextColor.RED));
                c.g.label.text(Component.text(COLLECTOR_SAY[R.nextInt(COLLECTOR_SAY.length)], NamedTextColor.DARK_RED).decorate(TextDecoration.BOLD));
            } else if (now % 10 == 0 || !c.g.walk.moving()) c.g.walk.go(near.getLocation().getX(), near.getLocation().getZ(), null);
        }
    }
    private void collectorLeave(Collector c, String s) {
        c.g.label.text(Component.text(s, NamedTextColor.GRAY));
        c.g.goAway(() -> {
            collectors.remove(c);
            if (!collectors.isEmpty()) return;
            broadcast(Component.text("[ПВЗ] Коллекторы ушли. Выбили " + collected + ", осталось должны " + loan, loan > 0 ? NamedTextColor.RED : NamedTextColor.GREEN));
            save();
        });
    }
    @EventHandler
    public void onHitCollector(io.papermc.paper.event.player.PrePlayerAttackEntityEvent e) {
        if (!e.getAttacked().getScoreboardTags().contains("pvz_collector")) return;
        e.setCancelled(true);
        for (Collector c : collectors) {
            if (!c.g.v.equals(e.getAttacked()) || c.g.out || now < c.stun - 4) continue;
            Location l = c.g.v.getLocation();
            c.g.v.playHurtAnimation(0);
            w.playSound(l, Sound.ENTITY_VILLAGER_HURT, 1f, 0.7f);
            Vector push = l.toVector().subtract(e.getPlayer().getLocation().toVector()).setY(0);
            if (push.lengthSquared() > 1e-4) {
                Location to = l.clone().add(push.normalize().multiply(1.3));
                if (b.walkable(to.getBlockX(), to.getBlockZ())) c.g.v.teleport(to, TeleportFlag.EntityState.RETAIN_PASSENGERS);
            }
            c.g.walk.pts.clear();
            c.stun = now + 14;
            if (--c.hp <= 0) collectorLeave(c, "мы ещё вернёмся");
            return;
        }
    }

    // ================================================================ «Помогите распаковать!»
    public static final class UnpackHolder implements InventoryHolder {
        final Customer c; Inventory inv;
        UnpackHolder(Customer c) { this.c = c; }
        @Override public Inventory getInventory() { return inv; }
    }
    private void openUnpack(Player p, Customer c) {
        UnpackHolder uh = new UnpackHolder(c);
        Inventory inv = Bukkit.createInventory(uh, 27, Component.text("Распаковка " + c.order.code + ": оторви скотч"));
        uh.inv = inv;
        ItemStack box = item(Material.BROWN_STAINED_GLASS_PANE, Component.text("коробка", NamedTextColor.GRAY), List.of());
        for (int i = 0; i < 27; i++) inv.setItem(i, box);
        Set<Integer> used = new HashSet<>();
        while (used.size() < 4) used.add(R.nextInt(27));
        for (int i : used) inv.setItem(i, item(Material.STRING, Component.text("Скотч", NamedTextColor.WHITE).decorate(TextDecoration.BOLD), List.of(Component.text("клик — оторвать", NamedTextColor.GRAY))));
        p.openInventory(inv);
        p.playSound(p.getLocation(), Sound.BLOCK_WOOL_BREAK, 1f, 1f);
    }
    private void unpackClick(Player p, UnpackHolder uh, int slot) {
        ItemStack it = uh.inv.getItem(slot);
        if (it == null || it.getType() != Material.STRING) return;
        uh.inv.setItem(slot, item(Material.BROWN_STAINED_GLASS_PANE, Component.text("коробка", NamedTextColor.GRAY), List.of()));
        p.playSound(p.getLocation(), Sound.ENTITY_SHEEP_SHEAR, 1f, 1.2f + R.nextFloat() * 0.3f);
        if (uh.inv.contains(Material.STRING)) return;
        Customer c = uh.c;
        Bukkit.getScheduler().runTask(pl, () -> p.closeInventory());
        if (c.st != CS.STUCK) return;
        c.st = CS.UNPACKING; c.until = now + 60;
        say(c, "О, спасибо!");
        pay(p, 1, "Помог распаковать: +1 изумруд");
    }

    // ================================================================ злой клиент
    private final Map<Block, org.bukkit.block.BlockState> broken = new LinkedHashMap<>();
    private long tableBrokenUntil, cabinsBrokenUntil, restoreAt = Long.MAX_VALUE;
    private void startRage(Customer c) {
        c.st = CS.RAGE;
        c.slot = -1;
        c.assigned = null;
        if (c.claimedBy != null) { c.claimedBy.jobs.remove(c); c.claimedBy = null; }
        c.order.reserved = null;
        rating = clamp(rating - 0.5);
        broadcast(Component.text("[ПВЗ] ЗЛОЙ КЛИЕНТ НЕ ДОЖДАЛСЯ И ГРОМИТ ПВЗ! Рейтинг −0.5. Стол и кабинки сломаны на 45 сек", NamedTextColor.DARK_RED));
        rampage(c.walk, s -> { c.st = CS.LEAVING; say(c, s); }, () -> removeCustomer(c, true));
    }
    /** Стойка → стол → кабинки → стена → улица. */
    private void rampage(Walker wk, java.util.function.Consumer<String> say, Runnable gone) {
        for (Player p : players()) p.playSound(p.getLocation(), Sound.ENTITY_GOAT_SCREAMING_RAM_IMPACT, 1.2f, 0.7f);
        List<int[]> counter = new ArrayList<>(Arrays.asList(PvzBuild.COUNTER_L));
        Collections.shuffle(counter, R);
        long t = 0;
        for (int i = 0; i < 3; i++) { final int[] l = counter.get(i); later(t += 14, () -> smash(b.local(l))); }
        restoreAt = now + 2400;   // если громилу по дороге обезвредят, всё равно починится
        later(t + 10, () -> {
            double[] sp = PvzBuild.UNPACK[0];
            wk.go(sp[0], sp[1], () -> {
                long tt = 0;
                for (int[] l : PvzBuild.TABLE_L) { final int[] ll = l; later(tt += 10, () -> smash(b.local(ll))); }
                tableBrokenUntil = now + 900;
                later(tt + 10, () -> {
                    double[] cf = PvzBuild.CABIN_FRONT[1];
                    wk.go(cf[0], cf[1], () -> {
                        long t2 = 0;
                        for (int[] l : PvzBuild.CABIN_L) { final int[] ll = l; later(t2 += 6, () -> smash(b.local(ll))); }
                        cabinsBrokenUntil = now + 900;
                        restoreAt = now + 900;
                        save();
                        later(t2 += 20, () -> say.accept("А ВЫЙДУ Я ТУТ"));
                        for (Block bl : b.wallHole()) later(t2 += 5, () -> smash(bl));
                        later(t2 + 12, () -> {
                            for (Player p : players()) p.playSound(new Location(w, 16, 66, 16), Sound.ENTITY_GENERIC_EXPLODE, 0.8f, 1.2f);
                            wk.pts.clear();
                            wk.pts.add(new Location(w, PvzBuild.WALL_IN[0], PvzBuild.Y, PvzBuild.WALL_IN[1]));
                            wk.pts.add(new Location(w, PvzBuild.WALL_OUT[0], PvzBuild.Y, PvzBuild.WALL_OUT[1]));
                            wk.done = () -> wk.go(PvzBuild.STREET[0], PvzBuild.STREET[1], gone);
                        });
                    });
                });
            });
        });
    }
    void later(long ticks, Runnable r) { Bukkit.getScheduler().runTaskLater(pl, r, Math.max(1, ticks)); }
    private void smash(Block bl) {
        if (bl.getType().isAir() || bl.getType() == Material.WATER || b.isCash(bl)) return;   // касса несгораемая
        broken.putIfAbsent(bl, bl.getState());
        Block up = bl.getRelative(0, 1, 0);
        if (up.getType().name().endsWith("_CARPET")) smash(up);     // ковёр без стола не висит
        for (org.bukkit.block.BlockFace f : new org.bukkit.block.BlockFace[]{org.bukkit.block.BlockFace.NORTH, org.bukkit.block.BlockFace.SOUTH, org.bukkit.block.BlockFace.EAST, org.bukkit.block.BlockFace.WEST}) {
            Block nb = bl.getRelative(f);                           // флаги и таблички, которые висели на этом блоке
            if ((nb.getType().name().endsWith("_WALL_BANNER") || nb.getType().name().endsWith("_WALL_SIGN"))
                    && nb.getBlockData() instanceof org.bukkit.block.data.Directional d && d.getFacing() == f) smash(nb);
        }
        w.spawnParticle(Particle.BLOCK, bl.getLocation().add(0.5, 0.5, 0.5), 25, 0.3, 0.3, 0.3, 0, bl.getBlockData());
        w.playSound(bl.getLocation(), Sound.ENTITY_GOAT_RAM_IMPACT, 1f, 0.9f);
        w.playSound(bl.getLocation(), bl.getBlockData().getSoundGroup().getBreakSound(), 1f, 0.9f);
        bl.setType(Material.AIR, false);
    }
    private void restoreTick() {
        if (broken.isEmpty() || now < restoreAt || now % 6 != 0) return;
        var it = broken.entrySet().iterator();
        for (int n = Math.max(1, broken.size() / 40); n > 0 && it.hasNext(); n--) {
            var e = it.next();
            it.remove();
            e.getValue().update(true, false);
            w.spawnParticle(Particle.HAPPY_VILLAGER, e.getKey().getLocation().add(0.5, 0.5, 0.5), 6, 0.3, 0.3, 0.3, 0);
            w.playSound(e.getKey().getLocation(), e.getValue().getBlockData().getSoundGroup().getPlaceSound(), 0.8f, 1.1f);
        }
        if (!broken.isEmpty()) return;
        restoreAt = Long.MAX_VALUE;
        if (blackoutUntil == 0) b.powerCut(false, R);   // лампы могли сломаться выключенными
        save();
        broadcast(Component.text("[ПВЗ] ПВЗ восстановился. Как будто ничего и не было", NamedTextColor.GREEN));
    }

    // ================================================================ начальник проверяет склад
    private Villager boss;
    private Walker bossWalk;
    private long nextInspection = Long.MAX_VALUE;
    private long inspectionInterval() {
        double m = pl.cfg().getDouble("pvz.inspection-minutes", 6);
        return (long) (m * 1200 * (0.7 + R.nextDouble() * 0.6));
    }
    public void startInspection() {
        Location d = new Location(w, PvzBuild.DOOR_WAREHOUSE[0] + 0.5, PvzBuild.Y, PvzBuild.DOOR_WAREHOUSE[2] + 1.5, 0, 0);
        boss = npc(d, Villager.Profession.CARTOGRAPHER, Villager.Type.TAIGA, "pvz_boss");
        AttributeInstance a = boss.getAttribute(Attribute.SCALE);
        if (a != null) a.setBaseValue(1.2);
        label(boss, Component.text("Начальник\n", NamedTextColor.GOLD).decorate(TextDecoration.BOLD).append(Component.text("проверка склада", NamedTextColor.GRAY).decoration(TextDecoration.BOLD, false)), 0.75f);
        bossWalk = new Walker(boss, 0.16);
        for (Player p : players()) {
            p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BELL, 1f, 0.6f);
            p.showTitle(Title.title(Component.empty(), Component.text("Начальник пришёл проверять склад", NamedTextColor.GOLD),
                    Title.Times.times(Duration.ofMillis(200), Duration.ofMillis(2500), Duration.ofMillis(500))));
        }
        double midX = (b.xMin + b.xMax) / 2.0, backZ = b.zMax - 1.5, frontZ = PvzBuild.WALL_Z + 1.5;
        int cross = 1 + 9 * b.sMin + 7;   // первый поперечный проход
        bossWalk.go(cross + 0.5, frontZ, () -> bossWalk.go(cross + 0.5, backZ, () -> bossWalk.go(midX, backZ, () ->
                bossWalk.go(b.xMax - 0.5, backZ, () -> bossWalk.go(b.xMax - 0.5, frontZ, () -> bossWalk.go(d.getX(), d.getZ(), this::finishInspection))))));
    }
    private void finishInspection() {
        int wrongFar = 0, wrongNear = 0, spotted = 0, chest = 0, floor = 0;
        List<String> examples = new ArrayList<>();
        for (Order o : orders.values()) {
            if (o.done || "TRUCK".equals(o.where)) continue;
            Object l = locate(o);
            if (l instanceof Block blk) {
                if (blk.equals(o.cell)) continue;
                if (!b.isCell(blk)) { chest++; spotted++; continue; }
                boolean near = blk.getZ() == o.cell.getZ() && Math.abs(b.column(blk.getX()) - b.column(o.cell.getX())) <= 1;
                if (near) wrongNear++; else wrongFar++;
                if (!near || R.nextDouble() < 0.10) { spotted++; if (examples.size() < 4) examples.add(o.code + ": " + b.address(o.cell) + " → лежит в " + b.address(blk)); }
            } else if (l instanceof Item) { floor++; spotted++; }
        }
        // карманы: дольше 90 секунд — это уже не "несу", а "прячу"
        long stale = (long) (pl.cfg().getDouble("pvz.pocket-seconds", 90) * 20);
        int pockets = 0;
        for (Player p : players()) {
            int n = 0;
            for (ItemStack it : p.getInventory().getContents()) { String c = codeOf(it); if (c != null && now - heldSince.getOrDefault(c, now) > stale) n++; }
            if (n > 0) { pockets += n; examples.add(0, "у " + p.getName() + " в карманах " + n + " неразложенных"); }
        }
        spotted += pockets;
        if (chest > 0) examples.add(0, "в сундуке возвратов " + chest + " обычных посылок");
        if (floor > 0) examples.add("на полу " + floor);
        if (spotted >= 3) {
            fine(null, 2 * spotted, "Начальник нашёл " + spotted + " посылок не на своих местах");
            for (String ex : examples) broadcast(Component.text("   " + ex, NamedTextColor.GRAY));
        } else if (spotted > 0) {
            broadcast(Component.text("[ПВЗ] Начальник заметил кривых посылок: " + spotted + ", но махнул рукой. Пока что.", NamedTextColor.YELLOW));
        } else {
            broadcast(Component.text("[ПВЗ] Начальник доволен: на складе порядок" + (wrongNear > 0 ? " (ну почти)" : ""), NamedTextColor.GREEN));
        }
        pl.getLogger().info("ПВЗ проверка: далеко " + wrongFar + ", рядом " + wrongNear + ", сундук " + chest + ", карманы " + pockets + ", пол " + floor + ", спалил " + spotted);
        for (Entity e : boss.getPassengers()) e.remove();
        boss.remove();
        boss = null;
        nextInspection = now + inspectionInterval();
    }

    // ================================================================ СМЕНЫ: внутриигровые часы
    private static final double OPEN = 9 * 60, CLOSE = 21 * 60;
    private double clock = CLOSE;          // минуты с полуночи
    private boolean truckDone, skipping, deliveryOwed = true;
    private int servedAtOpen;
    private net.kyori.adventure.bossbar.BossBar bar;
    public boolean isOpen() { return clock >= OPEN && clock < CLOSE; }
    private double dayTicks() { return Math.max(1, pl.cfg().getDouble("pvz.day-minutes", 10)) * 1200; }
    private double nightTicks() { return Math.max(0.5, pl.cfg().getDouble("pvz.night-minutes", 5)) * 1200; }
    private String clockText() { return String.format(Locale.ROOT, "%02d:%02d", (int) (clock / 60), (int) (clock % 60)); }
    private void clockTick() {
        boolean was = isOpen();
        if (now % 20 == 0) {
            // делать нечего — время мотается быстрее: ночью после разгрузки, днём если склад пустой
            boolean s = customers.isEmpty() && truck.st == TS.AWAY && ponosLeft == 0 && vandals.isEmpty() && floodStart < 0 && banker == null && collectors.isEmpty() && (was ? freeParcels().isEmpty() : truckDone);
            if (s && !skipping) broadcast(Component.text(was ? "[ПВЗ] Посылки кончились, до закрытия мотаем время быстрее" : "[ПВЗ] Машина разгружена, до открытия мотаем время быстрее", NamedTextColor.GRAY));
            skipping = s;
        }
        clock += 720.0 / (was ? dayTicks() : nightTicks()) * (skipping ? 4 : 1);
        if (clock >= 1440) clock -= 1440;
        if (was != isOpen()) { if (isOpen()) onOpen(); else onClose(); }
        if (now % 20 != 0) return;
        w.setTime((long) (((clock / 60) + 18) % 24 * 1000));
        double from = isOpen() ? OPEN : CLOSE, prog = ((clock - from + 1440) % 1440) / 720;
        Component name = Component.text(clockText() + "  ", NamedTextColor.WHITE).decorate(TextDecoration.BOLD)
                .append(Component.text(isOpen() ? "ПВЗ открыт до 21:00" : "ПВЗ закрыт до 09:00" + (truckDone ? "" : " · завоз"), isOpen() ? NamedTextColor.GREEN : NamedTextColor.AQUA));
        if (strike) name = name.append(Component.text("  · без помощников", NamedTextColor.RED));
        if (hacked()) name = name.append(Component.text("  · ВЗЛОМ", NamedTextColor.GREEN));
        if (netDown()) name = name.append(Component.text("  · НЕТ ИНТЕРНЕТА", NamedTextColor.RED));
        if (bar == null) bar = net.kyori.adventure.bossbar.BossBar.bossBar(name, 0f, net.kyori.adventure.bossbar.BossBar.Color.PURPLE, net.kyori.adventure.bossbar.BossBar.Overlay.NOTCHED_12);
        bar.name(name);
        bar.progress((float) Math.max(0, Math.min(1, prog)));
        bar.color(isOpen() ? net.kyori.adventure.bossbar.BossBar.Color.PURPLE : net.kyori.adventure.bossbar.BossBar.Color.BLUE);
        for (Player p : players()) p.showBossBar(bar);
    }
    private void onOpen() {
        skipping = false;
        day++;
        servedAtOpen = served;
        nextCustomerAt = now + 100;
        nextEvent = now + eventInterval();
        planDay();
        if (!helpers.isEmpty() && !strike && pl.cfg().getBoolean("pvz.events", true)) {
            double r = R.nextDouble(), gone = pl.cfg().getDouble("pvz.no-show-chance", 0.12), pay = pl.cfg().getDouble("pvz.wage-strike-chance", 0.18);
            if (r < gone) later(70, () -> { if (isOpen()) startStrike(); });
            else if (r < gone + pay) later(70, () -> { if (isOpen()) startWages(); });
        }
        shout("ПВЗ ОТКРЫТ", "день " + day + " · посылок на складе: " + freeParcels().size(), NamedTextColor.GREEN, Sound.BLOCK_BELL_USE, 1.2f);
        save();
    }
    private void onClose() {
        skipping = false;
        truckDone = false;
        if (demanding()) endWages();
        endStrike();
        deliveryOwed = true;
        ponosLeft = 0;
        for (Customer c : new ArrayList<>(customers)) if (c.st == CS.WALK_IN || c.st == CS.QUEUE || c.st == CS.TO_SLOT) {
            c.order.reserved = null;
            say(c, "Закрыто?! Ну завтра приду.");
            leave(c);
        }
        if (truck.st == TS.AWAY) nextTruckAt = now + 100;
        shout("ПВЗ ЗАКРЫТ", "за день выдано: " + (served - servedAtOpen) + " · сейчас приедет машина", NamedTextColor.AQUA, Sound.BLOCK_BELL_USE, 0.7f);
        save();
    }
    /** Админ: промотать время до открытия/закрытия. */
    public String skipTo(boolean open) {
        String no = paused(); if (no != null) return no;
        if (open == isOpen()) return open ? "ПВЗ и так открыт (" + clockText() + ")" : "ПВЗ и так закрыт (" + clockText() + ")";
        clock = open ? OPEN : CLOSE;
        if (open) onOpen(); else onClose();
        return open ? "ПВЗ открыт" : "ПВЗ закрыт, едет завоз";
    }
    private void shout(String big, String small, TextColor col, Sound snd, float pitch) {
        for (Player p : players()) {
            p.showTitle(Title.title(Component.text(big, col).decorate(TextDecoration.BOLD), Component.text(small, NamedTextColor.GRAY),
                    Title.Times.times(Duration.ofMillis(100), Duration.ofMillis(2200), Duration.ofMillis(500))));
            p.playSound(p.getLocation(), snd, 1f, pitch);
        }
    }

    // ================================================================ ИВЕНТЫ
    private long nextEvent = Long.MAX_VALUE, ponosUntil, blackoutUntil, netUntil;
    private int ponosLeft;
    private long eventInterval() { return (long) (pl.cfg().getDouble("pvz.event-minutes", 2.5) * 1200 * (0.7 + R.nextDouble() * 0.6)); }
    private boolean netDown() { return now < netUntil; }
    /** Время идёт только пока кто-то на смене — честно говорим об этом админу. */
    private String paused() { return players().isEmpty() ? "На смене никого, ПВЗ на паузе (креатив и спектатор не считаются — нужен кто-то в /pvz)" : null; }
    private void eventsTick() {
        if (ponosLeft > 0 && now % 6 == 0) { if (spawnCustomers(1, 48) == 0) ponosLeft = 0; else ponosLeft--; }
        if (blackoutUntil > 0) {
            if (now >= blackoutUntil) {
                blackoutUntil = 0;
                b.powerCut(false, R);
                broadcast(Component.text("[ПВЗ] Свет дали", NamedTextColor.GREEN));
                for (Player p : players()) p.playSound(p.getLocation(), Sound.BLOCK_BEACON_ACTIVATE, 1f, 1.4f);
            } else if (now % 3 == 0) b.flicker(R);
        }
        if (netUntil > 0 && now >= netUntil) { netUntil = 0; broadcast(Component.text("[ПВЗ] Интернет вернулся", NamedTextColor.GREEN)); }
        for (Vandal v : new ArrayList<>(vandals)) vandalTick(v);
        hackTick();
        wagesTick();
        disastersTick();
        if (goatWalk != null) goatWalk.tick();
        if (osha != null) oshaWalk.tick();
        if (now < nextEvent) return;
        nextEvent = now + eventInterval();
        if (!isOpen() || !pl.cfg().getBoolean("pvz.events", true)) return;
        switch (R.nextInt(7)) {
            case 6 -> startSchool();
            case 5 -> startHack();
            case 0 -> startPonos();
            case 1 -> startVandals();
            case 2 -> startBlackout();
            case 3 -> startNoInternet();
            default -> startOsha();
        }
    }

    // ---- обычные команды клиентов ----
    private String stockReport() {
        int inTruck = 0, busy = 0;
        for (Order o : orders.values()) { if ("TRUCK".equals(o.where)) inTruck++; else if (o.reserved != null) busy++; }
        return "свободных посылок на складе " + freeParcels().size() + ", в машине " + inTruck + ", уже ждут клиенты " + busy;
    }
    public String cmdWave() {
        String no = paused(); if (no != null) return no;
        int n = spawnCustomers(waveSize(), 60);
        return n > 0 ? "Пришло клиентов: " + n : "Некому приходить: " + stockReport();
    }
    public String cmdSpawn(int n) {
        String no = paused(); if (no != null) return no;
        if (n < 1) return "Сколько клиентов? /pvz customer spawn <количество>";
        int free = freeParcels().size(), room = Math.max(0, 60 - customers.size());
        if (n > free) return "Не хватает посылок на " + n + ": " + stockReport();
        if (n > room) return "Столько в ПВЗ не влезет, сейчас место есть для " + room;
        return "Пришло клиентов: " + spawnCustomers(n, 60);
    }

    // ---- клиентовый понос ----
    public String startPonos() {
        String no = paused(); if (no != null) return no;
        int free = freeParcels().size();
        if (free == 0) return "Некому приходить: " + stockReport();
        int wave = waveSize(), n = Math.min(free, wave * 2 + R.nextInt(wave + 1));
        ponosLeft = n;
        ponosUntil = now + 900;
        nextCustomerAt = now + 300;
        shout("КЛИЕНТОВЫЙ ПОНОС", "их " + n + ", и они все сразу", TextColor.color(0x8B5A2B), Sound.ENTITY_PLAYER_BURP, 0.5f);
        broadcast(Component.text("[ПВЗ] Клиентовый понос: бежит " + n + " человек, и ещё 45 секунд будут идти вдвое чаще", NamedTextColor.GOLD));
        return "Понос начался: " + n;
    }

    // ---- помощники не вышли на смену ----
    private boolean strike;
    private final List<Helper> quitting = new ArrayList<>();
    private static final String[] EXCUSES = {"я на больничном, у меня лапки", "у меня сегодня очередь в другой очереди", "я ухожу в Вайлдберриз", "меня укусил зомби, потом расскажу",
            "а мне за это платят вообще?", "у меня козёл рожает", "проспал. и завтра просплю", "интернета нет, не смог дойти"};
    public String startStrike() {
        String no = paused(); if (no != null) return no;
        if (strike) return "Они и так ушли, вернутся после закрытия";
        if (helpers.isEmpty()) return "Помощников нет, бастовать некому";
        walkOut("Помощники ушли нафег. Вернутся после закрытия:");
        return "Помощники ушли до закрытия";
    }
    private void walkOut(String msg) {
        strike = true;
        wageUntil = 0;
        List<String> ex = new ArrayList<>(List.of(EXCUSES));
        Collections.shuffle(ex, R);
        broadcast(Component.text("[ПВЗ] " + msg, NamedTextColor.RED));
        bankHouse.news(bankHouse.wb, -0.04, "помощники ПВЗ не вышли на смену");
        for (Helper h : new ArrayList<>(helpers)) {
            dropWork(h);
            helpers.remove(h);
            quitting.add(h);
            String why = ex.get(h.id % ex.size());
            broadcast(Component.text("   Помощник №" + (h.id + 1) + ": «" + why + "»", NamedTextColor.GRAY));
            h.label.text(Component.text(why, NamedTextColor.RED));
            h.v.getEquipment().setItemInMainHand(null);
            h.walk.speed = 0.2;
            h.walk.go(PvzBuild.STREET[0], PvzBuild.STREET[1], () -> { h.label.remove(); h.v.remove(); quitting.remove(h); });
        }
        shout("ПОМОЩНИКИ УШЛИ", "сегодня всё сами", NamedTextColor.RED, Sound.ENTITY_VILLAGER_NO, 0.6f);
    }
    private void endStrike() {
        if (!strike) return;
        strike = false;
        spawnHelpers();
        broadcast(Component.text("[ПВЗ] Помощники вернулись и делают вид, что ничего не было", NamedTextColor.GREEN));
    }
    /** Всё из рук — по местам, заявки — обратно в общую очередь. */
    private void dropWork(Helper h) {
        for (Customer c : customers) if (c.claimedBy == h) c.claimedBy = null;
        h.jobs.clear();
        for (Order o : h.carrying) if (!o.done) putToCell(o);
        h.carrying.clear();
        for (; h.returnsHeld > 0; h.returnsHeld--) stashOne(returnItem("????-??"));
        h.walk.pts.clear();
        h.walk.done = null;
    }

    // ---- взлом: боты положили электронную очередь ----
    private long hackUntil;
    private boolean hacked() { return now < hackUntil; }
    private String code(Customer c) { return hacked() ? c.fakeCode : c.order.code; }
    private String cellText(Customer c) { return hacked() ? c.fakeCell : b.address(c.order.cell); }
    private List<Customer> counterList() {
        List<Customer> l = new ArrayList<>();
        for (Customer c : customers) if (c.st == CS.AT_COUNTER) l.add(c);
        if (hacked()) Collections.shuffle(l, R); else l.sort(Comparator.comparingLong(c -> c.counterSince));
        return l;
    }
    public String startHack() {
        String no = paused(); if (no != null) return no;
        hackUntil = now + 500 + R.nextInt(201);
        shout("ВЗЛОМ ЖОПЫ", "боты положили электронную очередь", NamedTextColor.GREEN, Sound.ENTITY_ELDER_GUARDIAN_CURSE, 1.4f);
        broadcast(Component.text("[ПВЗ] Серваки взломаны! Номера и ячейки врут, кто первый — неизвестно. Правда написана только на самих посылках", NamedTextColor.GREEN));
        return "Взлом на " + (hackUntil - now) / 20 + " сек";
    }
    private void hackTick() {
        if (hackUntil == 0) return;
        if (!hacked()) {
            hackUntil = 0;
            for (Customer c : customers) c.queueSpot = -1;   // разобрались, кто за кем
            for (Customer c : customers) if (c.st == CS.AT_COUNTER) goSlot(c);
            broadcast(Component.text("[ПВЗ] Серваки отбили, очередь снова настоящая", NamedTextColor.GREEN));
            return;
        }
        if (now % 10 == 0) {
            List<Order> all = new ArrayList<>(orders.values());
            if (!all.isEmpty()) for (Customer c : customers) {
                c.fakeCode = all.get(R.nextInt(all.size())).code;
                c.fakeCell = b.address(all.get(R.nextInt(all.size())).cell);
            }
        }
        if (now % 50 != 0) return;
        Collections.shuffle(customers, R);
        List<Customer> at = new ArrayList<>(), q = new ArrayList<>();
        for (Customer c : customers) { if (c.st == CS.AT_COUNTER) at.add(c); else if (c.st == CS.QUEUE || c.st == CS.WALK_IN) q.add(c); }
        // «я первый» — «нет, я»: один от стойки уходит в толпу, один из толпы лезет к стойке
        at.stream().filter(c -> c.claimedBy == null && !c.angry2 && !(locate(c.order) instanceof UUID)).findFirst().ifPresent(a -> {
            if (q.isEmpty()) return;
            Customer z = q.remove(0);
            z.slot = a.slot; z.queueSpot = -1; z.st = CS.TO_SLOT;
            double[] sl = PvzBuild.SLOTS[z.slot];
            z.walk.go(sl[0], sl[1], () -> { z.st = CS.AT_COUNTER; z.counterSince = now; face(z.v, (float) sl[2]); });
            a.slot = -1; a.st = CS.QUEUE; a.assigned = null;
            at.remove(a); q.add(a);
        });
        List<Integer> slots = new ArrayList<>();
        for (Customer c : at) slots.add(c.slot);
        Collections.shuffle(slots, R);
        for (int i = 0; i < at.size(); i++) { at.get(i).slot = slots.get(i); goSlot(at.get(i)); }
        for (Customer c : q) {
            double[] s = QUEUE[R.nextInt(QUEUE.length)];
            c.walk.go(s[0] + (R.nextDouble() - 0.5) * 0.8, s[1] + (R.nextDouble() - 0.5) * 0.8, () -> { if (c.st == CS.WALK_IN) c.st = CS.QUEUE; face(c.v, R.nextInt(360)); });
            if (R.nextInt(3) == 0) w.playSound(c.v.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.7f, 0.8f + R.nextFloat() * 0.6f);
        }
    }
    private void goSlot(Customer c) {
        double[] sl = PvzBuild.SLOTS[c.slot];
        c.walk.go(sl[0], sl[1], () -> face(c.v, (float) sl[2]));
    }

    // ---- забастовка: помощники требуют зарплату ----
    private long wageUntil;
    private int wage, refusals;
    private boolean demanding() { return wageUntil > 0; }
    public String startWages() {
        String no = paused(); if (no != null) return no;
        if (strike) return "Они и так ушли, вернутся после закрытия";
        if (demanding()) return "Они уже требуют";
        if (helpers.isEmpty()) return "Помощников нет, бастовать некому";
        wage = Math.min(150, pl.cfg().getInt("pvz.wage", 20) * helpers.size() + 10 * refusals);
        wageUntil = now + 1200;
        String[] signs = {"ТРЕБУЕМ ЗАРПЛАТУ", "И ОБЕД С 11 ДО 16"};
        for (Helper h : helpers) {
            dropWork(h);
            h.st = HS.DEMAND;
            h.v.getEquipment().setItemInMainHand(new ItemStack(Material.OAK_SIGN));
            h.label.text(Component.text(signs[h.id % 2] + "\n", NamedTextColor.RED).decorate(TextDecoration.BOLD).append(Component.text("ПКМ — переговоры", NamedTextColor.GRAY).decoration(TextDecoration.BOLD, false)));
            double[] st = PvzBuild.STAFF[h.id == 0 ? 0 : 1];
            h.walk.go(st[0], st[1], () -> face(h.v, 0));
        }
        shout("ЗАБАСТОВКА", "помощники требуют " + wage + " изумрудов", NamedTextColor.RED, Sound.ENTITY_VILLAGER_NO, 0.7f);
        broadcast(Component.text("[ПВЗ] Помощники требуют зарплату: " + wage + " изумрудов. ПКМ по помощнику — заплатить или послать. Минута на решение"
                + (refusals >= 2 ? ". Отказ третий подряд, и они что-то говорили про козла" : ""), NamedTextColor.RED));
        return "Требуют " + wage;
    }
    private void wagesTick() {
        if (!demanding()) return;
        if (helpers.isEmpty()) { wageUntil = 0; return; }
        if (now >= wageUntil) refuseWages(null);
        else if (now % 60 == 0) { Helper h = helpers.get(R.nextInt(helpers.size())); w.playSound(h.v.getLocation(), Sound.ENTITY_VILLAGER_NO, 1f, 0.9f); }
    }
    public static final class WageHolder implements InventoryHolder { Inventory inv; @Override public Inventory getInventory() { return inv; } }
    private void openWages(Player p) {
        WageHolder wh = new WageHolder();
        Inventory inv = Bukkit.createInventory(wh, 27, Component.text("Переговоры с профсоюзом"));
        wh.inv = inv;
        ItemStack pane = item(Material.GRAY_STAINED_GLASS_PANE, Component.text(" "), List.of());
        for (int i = 0; i < 27; i++) inv.setItem(i, pane);
        inv.setItem(11, item(Material.EMERALD, Component.text("Заплатить " + wage, NamedTextColor.GREEN).decorate(TextDecoration.BOLD), List.of(Component.text("и они сразу вернутся к работе", NamedTextColor.GRAY))));
        inv.setItem(15, item(Material.BARRIER, Component.text("Послать", NamedTextColor.RED).decorate(TextDecoration.BOLD), List.of(Component.text("уйдут до закрытия", NamedTextColor.GRAY),
                Component.text("отказов подряд: " + refusals + (refusals >= 2 ? " (козёл уже выехал)" : ""), NamedTextColor.GRAY))));
        p.openInventory(inv);
        p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_TRADE, 1f, 0.8f);
    }
    private void wageClick(Player p, int slot) {
        if (slot != 11 && slot != 15) return;
        Bukkit.getScheduler().runTask(pl, () -> p.closeInventory());
        if (!demanding()) return;
        if (slot == 15) { refuseWages(p); return; }
        if (emeraldsOn(p) < wage) {
            p.sendActionBar(Component.text("У тебя нет " + wage + " изумрудов. Помощники смотрят с презрением", NamedTextColor.RED));
            p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 1f, 0.6f);
            return;
        }
        takeEmeralds(p, wage);
        refusals = 0;
        broadcast(Component.text("[ПВЗ] " + p.getName() + " выплатил зарплату (" + wage + "). Помощники снова любят свою работу", NamedTextColor.GREEN));
        for (Helper h : helpers) w.playSound(h.v.getLocation(), Sound.ENTITY_VILLAGER_CELEBRATE, 1f, 1.1f);
        endWages();
        save();
    }
    private void endWages() {
        wageUntil = 0;
        for (Helper h : helpers) { h.label.text(helperName(h)); goIdle(h); }
    }
    private void refuseWages(Player p) {
        wageUntil = 0;
        refusals++;
        broadcast(Component.text("[ПВЗ] " + (p == null ? "Помощникам никто не ответил" : p.getName() + " послал профсоюз") + ". Отказов подряд: " + refusals, NamedTextColor.RED));
        boolean goat = refusals >= 3;
        walkOut("Помощники бросили работу. Вернутся после закрытия:");
        if (goat) { refusals = 0; later(160, this::startGoat); }
        save();
    }
    private Goat goat;
    private Walker goatWalk;
    /** Третий отказ подряд: профсоюз привёл козла. */
    public String startGoat() {
        String no = paused(); if (no != null) return no;
        if (goat != null) return "Козёл уже тут";
        goat = w.spawn(new Location(w, PvzBuild.STREET[0], PvzBuild.Y, PvzBuild.STREET[1]), Goat.class, g -> {
            g.setAI(false); g.setInvulnerable(true); g.setPersistent(false); g.setRemoveWhenFarAway(false); g.setScreaming(true);
            g.addScoreboardTag("pvz"); g.addScoreboardTag("pvz_goat");
        });
        AttributeInstance a = goat.getAttribute(Attribute.SCALE);
        if (a != null) a.setBaseValue(1.6);
        TextDisplay gl = label(goat, Component.text("КОЗЁЛ ПРОФСОЮЗА", NamedTextColor.DARK_RED).decorate(TextDecoration.BOLD), 0.8f);
        goatWalk = new Walker(goat, 0.2);
        bankHouse.news(bankHouse.koz, 0.25, "козла видели живым, он громит ПВЗ");
        bankHouse.news(bankHouse.wb, -0.06, "ПВЗ громит козёл");
        shout("ОНИ ПРИВЕЛИ КОЗЛА", "надо было платить", NamedTextColor.DARK_RED, Sound.ENTITY_GOAT_SCREAMING_PREPARE_RAM, 0.6f);
        goatWalk.go(QUEUE[0][0], QUEUE[0][1], () -> rampage(goatWalk, s -> gl.text(Component.text("БЕЕЕ", NamedTextColor.DARK_RED).decorate(TextDecoration.BOLD)), () -> { gl.remove(); goat.remove(); goat = null; goatWalk = null; }));
        return "Козёл пошёл";
    }

    // ================================================================ настройки игрока (последний слот хотбара)
    private static final int SETTINGS_SLOT = 8;
    private boolean isSettings(ItemStack it) { return it != null && it.hasItemMeta() && it.getItemMeta().getPersistentDataContainer().has(SKEY); }
    private ItemStack settingsItem(Player p) {
        int n = maxTasks.getOrDefault(p.getUniqueId(), 1);
        ItemStack it = item(Material.COMPARATOR, Component.text("Настройки смены", NamedTextColor.LIGHT_PURPLE).decorate(TextDecoration.BOLD),
                List.of(Component.text("Заказов за раз: " + n, NamedTextColor.WHITE), Component.text("ПКМ — открыть", NamedTextColor.GRAY)));
        ItemMeta m = it.getItemMeta();
        m.getPersistentDataContainer().set(SKEY, PersistentDataType.INTEGER, n);
        it.setItemMeta(m);
        return it;
    }
    private void ensureSettings(Player p) {
        var inv = p.getInventory();
        for (int i = 0; i < inv.getSize(); i++) if (i != SETTINGS_SLOT && isSettings(inv.getItem(i))) inv.setItem(i, null);
        ItemStack cur = inv.getItem(SETTINGS_SLOT);
        if (isSettings(cur)) return;
        inv.setItem(SETTINGS_SLOT, settingsItem(p));
        if (cur == null || cur.getType().isAir()) return;
        for (ItemStack left : inv.addItem(cur).values()) {   // место было занято — переложили, а если некуда, вернули на склад
            if (isParcel(left) || isReturn(left)) stashOne(left); else w.dropItem(p.getLocation(), left);
        }
    }
    private void removeSettings(Player p) {
        for (int i = 0; i < p.getInventory().getSize(); i++) if (isSettings(p.getInventory().getItem(i))) p.getInventory().setItem(i, null);
        if (isSettings(p.getItemOnCursor())) p.setItemOnCursor(null);
    }
    public static final class SettingsHolder implements InventoryHolder { Inventory inv; @Override public Inventory getInventory() { return inv; } }
    private void openSettings(Player p) {
        SettingsHolder sh = new SettingsHolder();
        Inventory inv = Bukkit.createInventory(sh, 27, Component.text("Настройки смены"));
        sh.inv = inv;
        fillSettings(p, inv);
        p.openInventory(inv);
        p.playSound(p.getLocation(), Sound.UI_BUTTON_CLICK, 0.5f, 1.3f);
    }
    private void fillSettings(Player p, Inventory inv) {
        int cur = maxTasks.getOrDefault(p.getUniqueId(), 1);
        ItemStack pane = item(Material.GRAY_STAINED_GLASS_PANE, Component.text(" "), List.of());
        for (int i = 0; i < 27; i++) inv.setItem(i, pane);
        inv.setItem(4, item(Material.COMPARATOR, Component.text("Сколько заказов вешать на тебя за раз", NamedTextColor.LIGHT_PURPLE).decorate(TextDecoration.BOLD), List.of(
                Component.text("Сканер проведёт по всем бочкам, а потом к клиентам", NamedTextColor.GRAY),
                Component.text("Больше, чем влезает в карманы (" + pocketCap() + "), не дадут", NamedTextColor.GRAY))));
        for (int n = 0; n <= 6; n++) {
            ItemStack it = item(n == 0 ? Material.BARRIER : Material.PAPER, Component.text(n == 0 ? "0 — меня не трогать" : String.valueOf(n), n == cur ? NamedTextColor.GREEN : NamedTextColor.WHITE).decorate(TextDecoration.BOLD),
                    n == cur ? List.of(Component.text("выбрано", NamedTextColor.GREEN)) : List.of());
            it.setAmount(Math.max(1, n));
            if (n == cur) { ItemMeta m = it.getItemMeta(); m.setEnchantmentGlintOverride(true); it.setItemMeta(m); }
            inv.setItem(10 + n, it);
        }
        inv.setItem(22, item(hasCard(p) ? Material.NAME_TAG : Material.BARRIER, Component.text(hasCard(p) ? "Карта «Козёл Голд»: " + bankOf(p) : "Карты нет" + (bankOf(p) > 0 ? ", в банке заморожено " + bankOf(p) : ""), NamedTextColor.GOLD).decorate(TextDecoration.BOLD), List.of(
                Component.text(hasCard(p) ? "ставки и покупки берут отсюда сами" : "открыть можно в банке, слева от казино", NamedTextColor.GRAY), Component.text("снять и положить: банкомат у входа в банк", NamedTextColor.GRAY), Component.text("воры до карты не дотянутся. коллекторы — да", NamedTextColor.DARK_GRAY))));
    }
    private void settingsClick(Player p, Inventory inv, int slot) {
        if (slot < 10 || slot > 16) return;
        maxTasks.put(p.getUniqueId(), slot - 10);
        save();
        fillSettings(p, inv);
        p.getInventory().setItem(SETTINGS_SLOT, settingsItem(p));
        p.playSound(p.getLocation(), Sound.UI_BUTTON_CLICK, 0.5f, 1.6f);
    }
    @EventHandler
    public void onUse(org.bukkit.event.player.PlayerInteractEvent e) {
        if (!e.getPlayer().getWorld().equals(w) || !isSettings(e.getItem()) || !e.getAction().isRightClick()) return;
        Block bl = e.getClickedBlock();
        if (bl != null && (bl.getState(false) instanceof Container || bl.getType() == Material.STONE_BUTTON || PvzBuild.isRouletteTable(bl))) { e.setUseItemInHand(org.bukkit.event.Event.Result.DENY); return; }   // бочки и кнопка важнее
        e.setCancelled(true);
        if (e.getHand() == org.bukkit.inventory.EquipmentSlot.HAND) openSettings(e.getPlayer());
    }

    // ---- отключение света ----
    public String startBlackout() {
        String no = paused(); if (no != null) return no;
        blackoutUntil = now + 400 + R.nextInt(201);
        b.powerCut(true, R);
        shout("СВЕТ ВЫРУБИЛИ", "ищи на ощупь", NamedTextColor.DARK_GRAY, Sound.BLOCK_BEACON_DEACTIVATE, 0.6f);
        return "Свет вырублен на " + (blackoutUntil - now) / 20 + " сек";
    }

    // ---- отключение интернета ----
    public String startNoInternet() {
        String no = paused(); if (no != null) return no;
        netUntil = now + 200 + R.nextInt(101);
        shout("ИНТЕРНЕТ УПАЛ", "видно только номера заказов", NamedTextColor.RED, Sound.BLOCK_NOTE_BLOCK_DIDGERIDOO, 0.5f);
        return "Интернета нет " + (netUntil - now) / 20 + " сек";
    }

    // ---- вандалы на складе ----
    final class Vandal {
        Villager v; TextDisplay label; Walker walk;
        int hp = 3; boolean out; long stun; boolean act = true;
    }
    private final List<Vandal> vandals = new ArrayList<>();
    private final Set<String> vandalDamage = new HashSet<>();
    private long vandalUntil;
    private int vandalTotal, vandalBeaten;
    private static final String[] VANDAL_SAY = {"ГДЕ МОЙ ЗАКАЗ", "Я САМ НАЙДУ", "А ЭТО ЧТО", "УРААА", "ТУТ ВСЁ ПЕРЕПУТАНО", "САМОВЫВОЗ!!"};
    public String startVandals() { return vandals.isEmpty() ? startVandals(4 + R.nextInt(3)) : "Они уже там"; }
    public String startVandals(int n) {
        String no = paused(); if (no != null) return no;
        if (n < 1) return "Сколько вандалов? /pvz vandalism <количество>";
        n = Math.min(n, 200);   // не лимит, а чтоб сервак остался жив
        if (vandals.isEmpty()) { vandalDamage.clear(); vandalTotal = 0; vandalBeaten = 0; }
        vandalTotal += n;
        vandalUntil = now + 900;
        for (int i = 0; i < n; i++) {
            Vandal x = new Vandal();
            x.v = npc(new Location(w, 3.5 + R.nextDouble() * 13, PvzBuild.Y, 4.5 + R.nextDouble() * 7, 0, 0), Villager.Profession.NITWIT, Villager.Type.SAVANNA, "pvz_vandal");
            x.label = label(x.v, Component.text(VANDAL_SAY[R.nextInt(VANDAL_SAY.length)], NamedTextColor.RED).decorate(TextDecoration.BOLD), 0.7f);
            x.walk = new Walker(x.v, 0.23 + R.nextDouble() * 0.08);
            x.stun = now + R.nextInt(20 + n);   // не всем скопом в одну дверь
            vandals.add(x);
        }
        shout("ОНИ БЕГУТ НА СКЛАД", n > 10 ? "их " + n + ". удачи" : "отбивай ЛКМ, пока всё не перепутали", NamedTextColor.RED, Sound.EVENT_RAID_HORN, 1f);
        return "На склад побежало: " + n;
    }
    private void vandalTick(Vandal x) {
        if (now < x.stun) return;
        if (x.act) { x.act = false; vandalNext(x); }
        x.walk.tick();
    }
    private void vandalNext(Vandal x) {
        if (x.out) return;
        if (now > vandalUntil) { vandalFlee(x, "ладно, мне пора"); return; }
        if (R.nextDouble() < 0.45) {
            List<Order> can = new ArrayList<>();
            for (Order o : orders.values()) if (!o.done && !vandalDamage.contains(o.code) && o.cell.equals(o.where)) can.add(o);
            if (!can.isEmpty()) {
                Order o = can.get(R.nextInt(can.size()));
                int[] st = b.standCell(o.cell.getX(), o.cell.getZ());
                x.walk.go(st[0] + 0.5, st[1] + 0.5, () -> { shiftParcel(o); x.stun = now + 8; x.act = true; });
                return;
            }
        }
        for (int i = 0; i < 40; i++) {   // просто носиться
            int tx = b.xMin + R.nextInt(b.xMax - b.xMin + 1), tz = PvzBuild.WALL_Z + 1 + R.nextInt(b.zMax - PvzBuild.WALL_Z);
            if (!b.walkable(tx, tz)) continue;
            x.walk.go(tx + 0.5, tz + 0.5, () -> x.act = true);
            x.label.text(Component.text(VANDAL_SAY[R.nextInt(VANDAL_SAY.length)], NamedTextColor.RED).decorate(TextDecoration.BOLD));
            return;
        }
        x.act = true;
        x.stun = now + 10;
    }
    /** Переложить посылку на одну бочку в сторону от её места. */
    private void shiftParcel(Order o) {
        if (o.done || !o.cell.equals(locate(o))) return;
        int d = R.nextBoolean() ? 1 : -1;
        Block to = o.cell.getRelative(d, 0, 0);
        if (!b.isCell(to)) to = o.cell.getRelative(-d, 0, 0);
        if (!b.isCell(to) || !(to.getState(false) instanceof Container dst) || !(o.cell.getState(false) instanceof Container src)) return;
        if (!dst.getInventory().addItem(parcelItem(o)).isEmpty()) return;
        strip(src.getInventory(), o.code);
        o.where = to;
        vandalDamage.add(o.code);
        w.spawnParticle(Particle.CLOUD, to.getLocation().add(0.5, 0.5, 0.5), 10, 0.4, 0.4, 0.4, 0.02);
        w.playSound(to.getLocation(), Sound.BLOCK_BARREL_OPEN, 1f, 1.5f);
    }
    private void vandalFlee(Vandal x, String s) {
        x.out = true; x.act = false;
        x.label.text(Component.text(s, NamedTextColor.GRAY));
        x.walk.go(PvzBuild.STREET[0], PvzBuild.STREET[1], () -> {
            x.label.remove(); x.v.remove();
            vandals.remove(x);
            if (!vandals.isEmpty()) return;
            broadcast(Component.text("[ПВЗ] Набег закончился. Отбито " + vandalBeaten + " из " + vandalTotal + ", пострадало посылок: " + vandalDamage.size()
                    + (vandalDamage.isEmpty() ? "" : " (лежат в соседней бочке)"), vandalDamage.isEmpty() ? NamedTextColor.GREEN : NamedTextColor.RED));
        });
    }
    @EventHandler
    public void onHit(io.papermc.paper.event.player.PrePlayerAttackEntityEvent e) {
        if (!e.getAttacked().getScoreboardTags().contains("pvz_vandal")) return;
        e.setCancelled(true);
        for (Vandal x : vandals) {
            if (!x.v.equals(e.getAttacked()) || x.out || now < x.stun - 6) continue;
            Location l = x.v.getLocation();
            x.v.playHurtAnimation(0);
            w.playSound(l, Sound.ENTITY_VILLAGER_HURT, 1f, 1.2f);
            w.playSound(l, Sound.ENTITY_PLAYER_ATTACK_KNOCKBACK, 1f, 1f);
            Vector push = l.toVector().subtract(e.getPlayer().getLocation().toVector()).setY(0);
            if (push.lengthSquared() > 1e-4) {
                Location to = l.clone().add(push.normalize().multiply(1.1));
                if (b.walkable(to.getBlockX(), to.getBlockZ())) x.v.teleport(to, TeleportFlag.EntityState.RETAIN_PASSENGERS);
            }
            if (--x.hp <= 0) { vandalBeaten++; vandalFlee(x, "АЙ ВСЁ ВСЁ УХОЖУ"); x.stun = now + 6; }
            else { x.walk.pts.clear(); x.walk.done = null; x.stun = now + 16; x.act = true; }
            return;
        }
    }

    // ---- проверка охраны труда ----
    private Villager osha;
    private Walker oshaWalk;
    private TextDisplay oshaLabel;
    public String startOsha() {
        String no = paused(); if (no != null) return no;
        if (osha != null) return "Проверяющий уже тут";
        int norm = pl.cfg().getInt("pvz.osha-norm", 10);
        osha = npc(new Location(w, PvzBuild.STREET[0], PvzBuild.Y, PvzBuild.STREET[1], 0, 0), Villager.Profession.ARMORER, Villager.Type.DESERT, "pvz_osha");
        oshaLabel = label(osha, Component.text("Охрана труда\n", NamedTextColor.YELLOW).decorate(TextDecoration.BOLD).append(Component.text("норма: " + norm + " посылок на человека", NamedTextColor.GRAY).decoration(TextDecoration.BOLD, false)), 0.75f);
        oshaWalk = new Walker(osha, 0.1);
        shout("ОХРАНА ТРУДА", "норма: не больше " + norm + " посылок в руках", NamedTextColor.YELLOW, Sound.BLOCK_NOTE_BLOCK_BELL, 0.8f);
        oshaWalk.go(QUEUE[0][0], QUEUE[0][1], () -> {
            face(osha, 0);
            later(40, () -> { if (osha != null) oshaCheck(norm); });
            later(120, () -> { if (osha != null) oshaWalk.go(PvzBuild.STREET[0], PvzBuild.STREET[1], () -> { oshaLabel.remove(); osha.remove(); osha = null; }); });
        });
        return "Проверка охраны труда выехала";
    }
    private void oshaCheck(int norm) {
        boolean ok = true;
        for (Player p : players()) {
            int n = parcelsOn(p);
            if (n <= norm) continue;
            ok = false;
            oshaLabel.text(Component.text("Вы какого фига тут несёте\nвыше нормы?!", NamedTextColor.RED).decorate(TextDecoration.BOLD));
            fine(p, pl.cfg().getInt("pvz.osha-fine", 30), "Охрана труда: «Вы какого фига тут несёте выше нормы?!» " + p.getName() + " тащит " + n + " при норме " + norm);
        }
        // посторонние вещи на складе и в сундуках возвратов
        int stacks = 0, emeralds = 0;
        Set<String> where = new LinkedHashSet<>();
        List<Block> blocks = b.allCells();
        for (Container c : returnChests()) blocks.add(c.getBlock());
        for (Block bl : blocks) {
            if (!(bl.getState(false) instanceof Container c)) continue;
            Inventory inv = c.getInventory();
            for (int i = 0; i < inv.getSize(); i++) {
                ItemStack it = inv.getItem(i);
                if (it == null || it.getType().isAir() || isParcel(it) || isReturn(it)) continue;
                stacks++;
                where.add(addr(bl));
                if (it.getType() == Material.EMERALD) emeralds += it.getAmount(); else dropAtStaff(it);
                inv.setItem(i, null);
            }
        }
        if (stacks > 0) {
            ok = false;
            fine(null, Math.min(30, 5 * stacks), "Охрана труда: посторонние вещи среди посылок (" + String.join(", ", where.stream().limit(4).toList()) + ")");
            if (emeralds > 0) broadcast(Component.text("   заначка изъята в фонд охраны труда: " + emeralds + " изумрудов", NamedTextColor.GRAY));
        }
        for (Player p : players()) if (booze.level(p) >= 0.5) { ok = false; fine(p, 10, "Охрана труда: " + p.getName() + " на смене под " + Booze.fmt(booze.level(p)) + "‰"); }
        if (ok) {
            oshaLabel.text(Component.text("Нарушений нет.\nПодозрительно.", NamedTextColor.GREEN));
            broadcast(Component.text("[ПВЗ] Охрана труда: нарушений нет", NamedTextColor.GREEN));
        }
        pl.getLogger().info("ПВЗ охрана труда: чужих стопок " + stacks + ", изумрудов " + emeralds + ", всё ок " + ok);
    }

    // ================================================================ события
    public boolean onEntityClick(Player p, Entity e) {
        if (!e.getScoreboardTags().contains("pvz")) return false;
        if (e.getScoreboardTags().contains("pvz_trailer")) {
            if (truck.st == TS.DOCKED) { p.openInventory(truck.inv); p.playSound(p.getLocation(), Sound.BLOCK_BARREL_OPEN, 1f, 0.7f); }
            return true;
        }
        if (e.equals(upgrader)) { openUpgrades(p); return true; }
        for (Helper h : helpers) if (h.v.equals(e)) { if (demanding()) openWages(p); else openRole(p, h); return true; }
        if (goat != null && goat.equals(e)) { p.sendActionBar(Component.text("Козёл не ведёт переговоров", NamedTextColor.RED)); return true; }
        if (casino.click(p, e) || booze.click(p, e) || bankHouse.click(p, e)) return true;
        if (e.getScoreboardTags().contains("pvz_collector")) { p.sendActionBar(Component.text("Коллектор не разговаривает. Бей (ЛКМ) или беги", NamedTextColor.RED)); return true; }
        if (banker != null && banker.v.equals(e)) { if (!banker.out) openLoan(p, false); return true; }
        if (school != null && school.v.equals(e)) {
            if (!school.here) return true;
            if (++school.clicks >= 3) { schoolOut("кринж, ты убил вайб"); broadcast(Component.text("[ПВЗ] " + p.getName() + " отжал колонку. Тишина...", NamedTextColor.GREEN)); }
            else p.sendActionBar(Component.text("Не отдаёт! (" + school.clicks + "/3)", NamedTextColor.LIGHT_PURPLE));
            return true;
        }
        if (e.getScoreboardTags().contains("pvz_vandal")) { p.sendActionBar(Component.text("Не уговаривай, бей (ЛКМ)", NamedTextColor.RED)); return true; }
        if (osha != null && osha.equals(e)) { p.sendActionBar(Component.text("Охрана труда: «Руки покажите»", NamedTextColor.YELLOW)); return true; }
        if (boss != null && boss.equals(e)) { p.sendActionBar(Component.text("Начальник: «Не отвлекай, я считаю»", NamedTextColor.GOLD)); return true; }
        Customer c = customerOf(e);
        if (c != null && c.st == CS.STUCK) { openUnpack(p, c); return true; }
        if (c != null) {
            ItemStack hand = p.getInventory().getItemInMainHand();
            String code = codeOf(hand);
            if (c.st != CS.AT_COUNTER) { p.sendActionBar(Component.text("Этот клиент ещё не у кассы", NamedTextColor.GRAY)); return true; }
            if (code == null) { say(c, netDown() ? code(c) + ". Больше ничего не грузится" : "Заказ " + code(c) + ", ячейка " + cellText(c)); return true; }
            if (!code.equals(c.order.code)) { if (hacked()) say(c, "Это не мой! Или мой?.. Я уже не знаю"); else { say(c, "Это не мой заказ!"); rating = clamp(rating - 0.05); } return true; }
            hand.setAmount(0);
            serve(c, p.getUniqueId());
            p.sendActionBar(Component.text("Выдано! Клиент пошёл распаковывать...", NamedTextColor.GREEN));
            return true;
        }
        return true;
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onClick(InventoryClickEvent e) {
        if (!(e.getWhoClicked() instanceof Player p) || !p.getWorld().equals(w)) return;
        Inventory top = e.getView().getTopInventory();
        InventoryHolder h = top.getHolder(false);
        if (isSettings(e.getCurrentItem()) || isSettings(e.getCursor()) || e.getClick() == ClickType.NUMBER_KEY && e.getHotbarButton() == SETTINGS_SLOT) {
            e.setCancelled(true);   // предмет прибит к слоту
            if (isSettings(e.getCurrentItem()) && top.getLocation() == null && !(h instanceof SettingsHolder)) Bukkit.getScheduler().runTask(pl, () -> openSettings(p));
            return;
        }
        if (h instanceof SettingsHolder) { e.setCancelled(true); if (e.getClickedInventory() == top) settingsClick(p, top, e.getRawSlot()); return; }
        if (h instanceof BankHouse.BankHolder bk) { e.setCancelled(true); if (e.getClickedInventory() == top) bankHouse.menuClick(p, bk, e.getRawSlot()); return; }
        if (h instanceof LoanHolder lo) { e.setCancelled(true); if (e.getClickedInventory() == top) loanClick(p, e.getRawSlot(), lo.office); return; }
        if (h instanceof Casino.BetHolder bh) { e.setCancelled(true); if (e.getClickedInventory() == top) casino.menuClick(p, bh, e.getRawSlot()); return; }
        if (h instanceof Booze.ShopHolder) { e.setCancelled(true); if (e.getClickedInventory() == top) booze.shopClick(p, e.getRawSlot()); return; }
        if (h instanceof WageHolder) { e.setCancelled(true); if (e.getClickedInventory() == top) wageClick(p, e.getRawSlot()); return; }
        if (h instanceof UpHolder) { e.setCancelled(true); if (e.getClickedInventory() == top) buy(p, e.getRawSlot()); return; }
        if (h instanceof RoleHolder rh) {
            e.setCancelled(true);
            if (e.getClickedInventory() != top || (e.getRawSlot() != 11 && e.getRawSlot() != 15) || rh.id >= helpers.size()) return;
            Helper hh = helpers.get(rh.id);
            setRole(hh, e.getRawSlot() == 15);
            p.sendActionBar(Component.text("Помощник №" + (rh.id + 1) + ": " + (hh.sorter() ? "раскладка по складу" : "выдача заказов"), NamedTextColor.AQUA));
            Bukkit.getScheduler().runTask(pl, () -> p.closeInventory());
            return;
        }
        if (h instanceof UnpackHolder uh) { e.setCancelled(true); if (e.getClickedInventory() == top) unpackClick(p, uh, e.getRawSlot()); return; }
        boolean trailer = h instanceof TrailerHolder;
        if (!trailer && top.getLocation() == null) return;   // свой инвентарь
        if (e.getClick() == ClickType.DOUBLE_CLICK) { e.setCancelled(true); return; }
        boolean fromTop = e.getClickedInventory() == top;
        ItemStack cur = e.getCurrentItem();
        // лимит карманов — на любой сундук, бочку и прицеп, и на посылки, и на возвраты
        if (fromTop && (isParcel(cur) || isReturn(cur)) && e.getAction() != InventoryAction.NOTHING && parcelsOn(p) >= pocketCap()) {
            e.setCancelled(true);
            p.sendActionBar(Component.text("Карманы полные (" + pocketCap() + "). Прокачай у завхоза", NamedTextColor.RED));
            p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.7f, 1f);
            return;
        }
        boolean cash = top.getLocation() != null && b.isCash(top.getLocation().getBlock());
        if (trailer || cash) {   // в прицеп — только возвраты, в кассу — только изумруды
            ItemStack in = null;
            if (!fromTop) { if (e.isShiftClick()) in = cur; }
            else if (e.getClick() == ClickType.NUMBER_KEY) in = p.getInventory().getItem(e.getHotbarButton());
            else if (e.getClick() == ClickType.SWAP_OFFHAND) in = p.getInventory().getItemInOffHand();
            else in = e.getCursor();
            if (in != null && !in.getType().isAir() && (cash ? in.getType() != Material.EMERALD : !isReturn(in))) {
                e.setCancelled(true);
                p.sendActionBar(Component.text(cash ? "В кассу кладём только изумруды" : "В машину грузим только возвраты. Посылки — по ячейкам", NamedTextColor.RED));
                return;
            }
        }
        Bukkit.getScheduler().runTask(pl, () -> syncTop(top, p));
    }
    /** После любого движения в контейнере обновляем, где какая посылка. */
    private void syncTop(Inventory top, Player p) {
        if (top.getHolder(false) instanceof TrailerHolder) { rescan(top, "TRUCK"); for (Order o : truck.backlog) o.where = "TRUCK"; consumeReturns(top, p); return; }
        if (top.getLocation() == null) return;
        Block bl = top.getLocation().getBlock();
        if (b.isCash(bl)) updateCash();
        if (b.isCell(bl) || b.isReturnChest(bl)) rescan(top, bl);
    }
    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (!(e.getWhoClicked() instanceof Player p) || !p.getWorld().equals(w)) return;
        Inventory top = e.getView().getTopInventory();
        if (top.getHolder(false) instanceof BankHouse.BankHolder || top.getHolder(false) instanceof LoanHolder || top.getHolder(false) instanceof Casino.BetHolder || top.getHolder(false) instanceof Booze.ShopHolder || top.getHolder(false) instanceof SettingsHolder || top.getHolder(false) instanceof WageHolder || top.getHolder(false) instanceof UpHolder || top.getHolder(false) instanceof RoleHolder || top.getHolder(false) instanceof UnpackHolder) { e.setCancelled(true); return; }
        if (top.getLocation() != null && b.isCash(top.getLocation().getBlock()) && e.getOldCursor().getType() != Material.EMERALD && e.getRawSlots().stream().anyMatch(i -> i < top.getSize())) { e.setCancelled(true); return; }
        if (top.getHolder(false) instanceof TrailerHolder && !isReturn(e.getOldCursor()) && e.getRawSlots().stream().anyMatch(i -> i < top.getSize())) { e.setCancelled(true); return; }
        Bukkit.getScheduler().runTask(pl, () -> syncTop(top, p));
    }
    @EventHandler
    public void onClose(InventoryCloseEvent e) {
        if (!(e.getPlayer() instanceof Player p) || !p.getWorld().equals(w)) return;
        syncTop(e.getView().getTopInventory(), p);
    }
    @EventHandler
    public void onPickup(EntityPickupItemEvent e) {
        if (!(e.getEntity() instanceof Player p) || !p.getWorld().equals(w)) return;
        if (isReturn(e.getItem().getItemStack()) && parcelsOn(p) >= pocketCap()) { e.setCancelled(true); return; }
        String c = codeOf(e.getItem().getItemStack());
        if (c == null) return;
        if (parcelsOn(p) >= pocketCap()) { e.setCancelled(true); return; }
        Order o = orders.get(c);
        if (o != null) o.where = p.getUniqueId();
    }
    /** Вызывается из общего onDrop плагина для игроков в мире ПВЗ. */
    public void onDrop(PlayerDropItemEvent e) {
        if (isSettings(e.getItemDrop().getItemStack())) { e.setCancelled(true); return; }
        if (e.getPlayer().getWorld().equals(w) && e.getItemDrop().getItemStack().getType() == Material.EMERALD) e.getItemDrop().setUnlimitedLifetime(true);   // деньги с пола сами не пропадают
        String c = codeOf(e.getItemDrop().getItemStack());
        if (c == null) return;
        Order o = orders.get(c);
        if (o != null) o.where = e.getItemDrop();
        if (o != null && o.fragile && !o.broken) { breakParcel(e.getPlayer(), o); e.getItemDrop().setItemStack(parcelItem(o)); }
        e.getItemDrop().setUnlimitedLifetime(true);
        Location l = e.getPlayer().getLocation();
        boolean seen = false;
        for (Customer cu : customers) if (cu.v.getLocation().distance(l) < 8 && cu.st != CS.LEAVING) { seen = true; say(cu, "ВЫ ЧТО КИДАЕТЕ ЗАКАЗЫ?!"); }
        if (seen) {
            rating = clamp(rating - 0.15);
            e.getPlayer().sendActionBar(Component.text("Клиенты видели, как ты кинул посылку. Рейтинг −0.15", NamedTextColor.RED));
        }
    }

    // ================================================================ админка
    public String info() {
        Map<String, Integer> st = new TreeMap<>();
        for (Customer c : customers) st.merge(c.st + (c.table >= 10 ? "(кабинка)" : c.table >= 0 ? "(стол)" : ""), 1, Integer::sum);
        return "ПВЗ: игроков " + players().size() + ", клиентов " + customers.size() + " " + st + ", выдано " + served + ", заказов " + orders.size() + ", грузовик " + truck.st + " (осталось " + truckLeft() + ")"
                + ", время " + clockText() + (isOpen() ? " открыто" : " закрыто") + ", свободно " + freeParcels().size() + ", возвратов " + returnsPending + ", долг " + debt
                + ", ламп " + b.lampsLit() + (netDown() ? ", НЕТ СЕТИ" : "") + ", вандалов " + vandals.size() + (hacked() ? ", ВЗЛОМ" : "") + (demanding() ? ", требуют " + wage : "") + ", уставших " + customers.stream().filter(this::tired).count() + ", касса " + cashCount() + ", казино " + casino.profit + ", кредит " + loan + ", затоплено " + flooded.size() + ", планов " + plans.size() + ", коллекторов " + collectors.size() + ", отказов " + refusals + ", сломано блоков " + broken.size() + ", помощников " + helpers.size() + (strike ? " (забастовка)" : "") + ", штрафов всего " + totalFines
                + ", задачи " + customers.stream().filter(c -> c.st == CS.AT_COUNTER).map(c -> c.order.code + "=" + (c.claimedBy != null ? "помощник" + (c.claimedBy.id + 1) : who(c).isEmpty() ? "-" : who(c))).toList()
                + ", рейтинг " + fmt(rating) + ", уровни " + lvl;
    }
    public String forceTruck() {
        String no = paused(); if (no != null) return no;
        if (truck.st != TS.AWAY) return "Машина уже тут";
        nextTruckAt = now;
        return "Машина выехала";
    }
    public String forceInspection() {
        String no = paused(); if (no != null) return no;
        if (boss != null) return "Начальник уже тут";
        nextInspection = now;
        return "Начальник выехал";
    }
    public void forceAngry() {
        for (Customer c : customers) if (c.st == CS.AT_COUNTER || c.st == CS.QUEUE || c.st == CS.WALK_IN) { c.angry2 = true; c.patienceOverride = 15; c.counterSince = now; return; }
    }
    public void resetProgress() { lvl.clear(); rating = 4.0; served = returns = cancelled = debt = day = 0; strike = false; wageUntil = 0; refusals = 0; loan = 0; bank.clear(); bankHouse.reset(); casino.profit = 0; casino.updateSigns(); for (Helper h : helpers) { for (Order o : h.carrying) putToCell(o); h.label.remove(); h.v.remove(); } for (Customer c : customers) c.claimedBy = null; helpers.clear(); save(); }
    /** Для тестов: где лежит посылка заказа клиента у кассы. */
    public String debugOrders() {
        StringBuilder sb = new StringBuilder();
        for (Order o : orders.values()) {
            Object l = locate(o);
            String where = l instanceof Block bb ? "cell " + bb.getX() + "," + bb.getY() + "," + bb.getZ() : String.valueOf(l);
            sb.append(o.code).append(" -> ").append(b.address(o.cell)).append(" [").append(o.cell.getX()).append(',').append(o.cell.getY()).append(',').append(o.cell.getZ())
                    .append("] now ").append(where).append(o.reserved != null ? " (клиент)" : "").append('\n');
        }
        return sb.toString();
    }
}
