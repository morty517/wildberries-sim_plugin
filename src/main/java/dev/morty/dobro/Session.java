package dev.morty.dobro;

import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Lightable;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Goat;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.FallingBlock;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.entity.Villager;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.WritableBookMeta;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/** Путь одного игрока через ад. */
public final class Session {
    public enum Stage { QUEUE, FALL, FLYOVER, PRISON, VERDICT, PVZ_SEARCH, PVZ_FOUND, PVZ_UNPACK, PVZ_FIRED,
        TOILETS, RUN, GYM, REPORT, PEE, CREDITS }

    private final DobroPlugin pl;
    public final Player p;
    public Stage stage = Stage.QUEUE;
    private int epoch;
    private long t;        // тиков в текущей стадии
    private long life;     // тиков всего
    private boolean busy;
    private int loops;
    private static final Random R = new Random();

    // очередь
    private BossBar bar;
    private int queuePos, queueSteps, queueStep;
    // полёт / облёт
    private ItemDisplay cam;
    private final List<Location> frames = new ArrayList<>();
    private int frame;
    private long landedAt = -1;
    // тюрьма
    public int cell = -1;
    private int attempts;
    private long stareUntil = -1;
    // ПВЗ
    public int slot = -1;
    public Villager karen;
    private TextDisplay karenText;
    public String order;
    public Location target;
    private boolean baby;
    private int layer;
    private double rating;
    private double karenBase = 1.0, karenAmp = 0.03;
    private long yellUntil;
    private int anger;
    private String lastPhrase = "";
    // v2
    private int tCell;
    private Villager mate;
    private TextDisplay mateText;
    public final List<Entity> dirt = new ArrayList<>();
    private int vaults, lastSide;
    private double transitMaxY;
    private boolean transitOk = true;
    private Goat goat;
    public Villager boss;
    private int reportTries;
    private Villager karen2;
    private TextDisplay karen2Text;
    private boolean shocked;
    private final List<BlockDisplay> pee = new ArrayList<>();
    private final List<long[]> peeBorn = new ArrayList<>();
    private final List<TextDisplay> credits = new ArrayList<>();
    // музыка
    private Sound music;
    private long musicNext;

    public Session(DobroPlugin pl, Player p) { this.pl = pl; this.p = p; }

    private double scale() { return pl.cfg().getDouble("time-scale", 1.0); }
    private long sc(double seconds) { return Math.max(1, Math.round(seconds * 20 * scale())); }

    // ---------------------------------------------------------------- планировщик
    private void newStage(Stage s) { epoch++; stage = s; t = 0; busy = false; }
    private void later(long ticks, Runnable r) {
        final int e = epoch;
        Bukkit.getScheduler().runTaskLater(pl, () -> { if (e == epoch && p.isOnline()) r.run(); }, Math.max(1, ticks));
    }

    // ---------------------------------------------------------------- тайтлы
    private void title(Component big, Component sub, int in, int stay, int out) {
        p.showTitle(Title.title(big, sub, Title.Times.times(ticks(in), ticks(stay), ticks(out))));
    }
    private static Duration ticks(int t) { return Duration.ofMillis(t * 50L); }
    private static Component big(String s, TextColor c) { return Component.text(s, c).decorate(TextDecoration.BOLD); }

    /** СУПЕРХОТ: слова хлопают по одному. Возвращает тик, когда закончится. */
    private long words(long delay, int per, TextColor color, Sound snd, float pitch, String... ws) {
        for (int i = 0; i < ws.length; i++) {
            final String w = ws[i];
            final boolean last = i == ws.length - 1;
            later(delay + (long) i * per, () -> {
                title(big(w, color), Component.empty(), 0, last ? per + 25 : per + 1, last ? 8 : 0);
                if (snd != null) p.playSound(p.getLocation(), snd, SoundCategory.MASTER, 1f, pitch);
            });
        }
        return delay + (long) ws.length * per + 20;
    }
    private void actionbar(String s, TextColor c) { p.sendActionBar(Component.text(s, c)); }

    private void say(String who, String what, TextColor c) {
        p.sendMessage(Component.text("[" + who + "] ", NamedTextColor.GRAY).append(Component.text(what, c)));
    }

    // ---------------------------------------------------------------- общая уборка
    private void reset(GameMode gm) {
        p.setGameMode(gm);
        p.getInventory().clear();
        for (PotionEffect e : p.getActivePotionEffects()) p.removePotionEffect(e.getType());
        p.setHealth(Math.max(1, p.getAttribute(Attribute.MAX_HEALTH).getValue()));
        p.setFoodLevel(20);
        p.setFallDistance(0);
        p.setFireTicks(0);
        p.clearTitle();
    }
    private void stopMusic() {
        if (music != null) p.stopSound(music, SoundCategory.RECORDS);
        music = null;
    }
    private void startMusic(Sound s, int seconds) {
        stopMusic();
        if (!pl.cfg().getBoolean("music", true)) return;
        music = s;
        musicNext = life;
        musicLen = seconds * 20L + 10;
    }
    private long musicLen;

    private void cleanupCam() {
        if (cam != null) { cam.remove(); cam = null; }
        frames.clear();
    }
    private void cleanupPvz() {
        if (karenText != null) karenText.remove();
        if (karen != null) karen.remove();
        karen = null; karenText = null; target = null; baby = false;
        if (slot >= 0) pl.releaseSlot(slot);
        slot = -1;
    }
    private void releaseCell() {
        if (cell >= 0) {
            Villager b = pl.build().citizensB[cell];
            if (b != null && b.isValid()) b.teleport(pl.build().citizenHome(cell), io.papermc.paper.entity.TeleportFlag.EntityState.RETAIN_PASSENGERS);
            pl.releaseCell(cell);
        }
        cell = -1;
    }
    private void cleanupPart2() {
        if (mateText != null) mateText.remove();
        if (mate != null) mate.remove();
        mate = null; mateText = null;
        for (Entity e : dirt) e.remove();
        dirt.clear();
        if (goat != null) goat.remove();
        goat = null;
        if (boss != null) { for (Entity e : boss.getPassengers()) e.remove(); boss.remove(); }
        boss = null;
        if (karen2Text != null) karen2Text.remove();
        if (karen2 != null) karen2.remove();
        karen2 = null; karen2Text = null;
        for (BlockDisplay d : pee) d.remove();
        pee.clear(); peeBorn.clear();
        for (TextDisplay d : credits) d.remove();
        credits.clear();
    }
    public void destroy() {
        epoch++;
        cleanupPart2();
        if (bar != null) p.hideBossBar(bar);
        stopMusic();
        if (p.getSpectatorTarget() != null) p.setSpectatorTarget(null);
        cleanupCam();
        cleanupPvz();
        releaseCell();
    }

    public Location respawnLocation() {
        return switch (stage) {
            case QUEUE, FALL, FLYOVER -> pl.build().queueSpot();
            case PRISON, VERDICT -> cell >= 0 ? pl.build().cellSpawn(cell) : pl.build().queueSpot();
            case TOILETS -> cellStand(tCell);
            case RUN -> runStart();
            case GYM, REPORT -> gymEntry();
            case PEE -> wcSpot();
            case CREDITS -> pl.build().queueSpot();
            default -> counterSpot();
        };
    }

    // ================================================================ 1. ОЧЕРЕДЬ
    public void startQueue(boolean again) {
        destroy();
        newStage(Stage.QUEUE);
        if (again) loops++;
        reset(GameMode.ADVENTURE);
        p.teleport(pl.build().queueSpot());
        queuePos = pl.cfg().getInt(again ? "queue-start-again" : "queue-start", again ? 99 : 47);
        queueSteps = (int) Math.max(3, sc(pl.cfg().getDouble("queue-seconds", 45)) / 40);
        queueStep = 0;
        bar = BossBar.bossBar(barText(), 1f, BossBar.Color.YELLOW, BossBar.Overlay.NOTCHED_10);
        p.showBossBar(bar);
        if (again) {
            words(10, 14, NamedTextColor.WHITE, Sound.BLOCK_NOTE_BLOCK_BASEDRUM, 0.6f, "СНОВА", "В ОЧЕРЕДЬ");
        } else {
            title(big("ЭЛЕКТРОННАЯ ОЧЕРЕДЬ", NamedTextColor.WHITE),
                    Component.text("Ваш номер: " + queuePos + ". Ожидайте.", NamedTextColor.GRAY), 10, 60, 20);
        }
    }
    private Component barText() {
        return Component.text("Позиция в очереди: ", NamedTextColor.WHITE).append(Component.text(queuePos, NamedTextColor.YELLOW).decorate(TextDecoration.BOLD));
    }
    private void tickQueue() {
        if (busy) return;
        if (t % 10 == 0 && p.getLocation().getX() > Build.QUEUE_SPOT_X + 2.5) { // полез вперёд
            p.teleport(pl.build().queueSpot());
            queuePos += 5;
            bar.name(barText());
            title(Component.empty(), big("НЕ ЛЕЗЬТЕ БЕЗ ОЧЕРЕДИ! (+5)", NamedTextColor.RED), 0, 40, 10);
            for (Villager v : pl.build().queueVillagers) p.playSound(v.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.6f, 0.8f + R.nextFloat() * 0.4f);
        }
        if (t % 23 == 0) { // хмм
            Villager v = pl.build().queueVillagers.get(R.nextInt(pl.build().queueVillagers.size()));
            p.playSound(v.getLocation(), Sound.ENTITY_VILLAGER_AMBIENT, 1f, 0.7f + R.nextFloat() * 0.5f);
        }
        if (t > 0 && t % 300 == 0) {
            p.playSound(pl.build().windowClerk.getLocation(), Sound.ENTITY_VILLAGER_YES, 1f, 0.8f);
            say("Окно №1", R.nextBoolean() ? "СЛЕДУЮЩИЙ!" : "Я НА ОБЕДЕ!", NamedTextColor.YELLOW);
        }
        if (t > 0 && t % 40 == 0) {
            queueStep++;
            if (queueStep >= queueSteps) { queuePos = 0; finishQueue(); return; }
            if (R.nextDouble() < 0.18 && queueStep < queueSteps - 2) {
                int plus = 3 + R.nextInt(5);
                queuePos += plus;
                actionbar("Житель пролез без очереди (+" + plus + ") — он «только спросить»", NamedTextColor.RED);
            } else {
                int left = queueSteps - queueStep;
                int dec = Math.max(1, (int) Math.ceil(queuePos / (double) left) + R.nextInt(-1, 2));
                queuePos = Math.max(1, queuePos - dec);
            }
            bar.name(barText());
            bar.progress(Math.max(0f, Math.min(1f, queuePos / 100f)));
        }
    }
    private void finishQueue() {
        busy = true;
        bar.name(Component.text("ВАША ОЧЕРЕДЬ!", NamedTextColor.GREEN).decorate(TextDecoration.BOLD));
        bar.progress(0f);
        long d = words(0, 14, NamedTextColor.GREEN, Sound.BLOCK_NOTE_BLOCK_BELL, 1.2f, "ВАША", "ОЧЕРЕДЬ");
        later(d, () -> {
            title(Component.empty(), Component.text("Окно №1 закрыто. Перенаправляем вас ДОМОЙ...", NamedTextColor.GRAY), 5, 40, 5);
            say("Окно №1", "Мы закрыты. Идите домой.", NamedTextColor.YELLOW);
        });
        later(d + 50, this::startFall);
    }

    // ================================================================ 2. НЕБО → УНИТАЗ
    public void startFall() {
        destroy();
        newStage(Stage.FALL);
        reset(GameMode.ADVENTURE);
        p.teleport(pl.build().dropSpot());
        p.setVelocity(new Vector(0, 0, 0));
        title(Component.text("Добро пожаловать ", NamedTextColor.GOLD).append(big("ДОМОЙ", NamedTextColor.RED)),
                Component.empty(), 0, 90, 20);
        p.playSound(p.getLocation(), Sound.ITEM_ELYTRA_FLYING, SoundCategory.MASTER, 1f, 1f);
        landedAt = -1;
    }
    private void tickFall() {
        boolean low = p.getLocation().getY() < 84; // флаг onGround после телепорта врёт, поэтому ждём реального падения
        if (landedAt < 0 && t > 5 && ((low && (p.isInWater() || ((org.bukkit.entity.Entity) p).isOnGround())) || t > 240)) {
            landedAt = t;
            Location l = p.getLocation();
            p.stopSound(Sound.ITEM_ELYTRA_FLYING);
            p.playSound(l, Sound.ENTITY_PLAYER_SPLASH_HIGH_SPEED, SoundCategory.MASTER, 1f, 0.6f);
            p.playSound(l, Sound.ENTITY_GENERIC_SPLASH, SoundCategory.MASTER, 1f, 0.5f);
            l.getWorld().spawnParticle(Particle.FALLING_DUST, l.clone().add(0, 1.5, 0), 120, 1.6, 0.6, 1.6, 0.0,
                    Material.BROWN_CONCRETE_POWDER.createBlockData());
            title(big("*ПЛЮХ*", TextColor.color(0x6B4423)), Component.empty(), 0, 25, 5);
            later(35, this::startFlyover);
        }
    }

    // ================================================================ 3. КИНЕМАТОГРАФИЧНЫЙ ОБЛЁТ
    public void startFlyover() {
        destroy();
        newStage(Stage.FLYOVER);
        World w = pl.dobro();
        Location c = pl.build().toiletLook();
        int n = 52;
        for (int i = 0; i <= n; i++) {
            double k = i / (double) n;
            double ang = Math.toRadians(-90 + 330 * k);
            double r = 27 - 9 * Math.sin(Math.PI * k);
            double y = 84 + 12 * Math.sin(Math.PI * k) - 4 * k;
            Location f = new Location(w, c.getX() + Math.cos(ang) * r, y, c.getZ() + Math.sin(ang) * r);
            lookAt(f, c.clone().add(0, -2 + 3 * k, 0));
            frames.add(f);
        }
        // финальный "наезд" в упор
        Location last = frames.get(frames.size() - 1);
        for (int i = 1; i <= 8; i++) {
            Location f = last.clone().add(c.clone().subtract(last).toVector().multiply(i * 0.075));
            lookAt(f, c);
            frames.add(f);
        }
        p.setGameMode(GameMode.SPECTATOR);
        p.teleport(frames.get(0));
        cam = w.spawn(frames.get(0), ItemDisplay.class, d -> {
            d.setPersistent(false);
            d.setTeleportDuration(4);
            d.addScoreboardTag("dobro_npc");
        });
        frame = 1;
        later(3, () -> p.setSpectatorTarget(cam));
        later(10, () -> title(Component.empty(), Component.text("Экскурсия по вашему новому дому", NamedTextColor.GRAY).decorate(TextDecoration.ITALIC), 10, 60, 10));
    }
    private static void lookAt(Location from, Location to) {
        double dx = to.getX() - from.getX(), dy = to.getY() - from.getY(), dz = to.getZ() - from.getZ();
        from.setYaw((float) Math.toDegrees(Math.atan2(-dx, dz)));
        from.setPitch((float) -Math.toDegrees(Math.atan2(dy, Math.sqrt(dx * dx + dz * dz))));
    }
    private void tickFlyover() {
        if (cam == null) return;
        if (t > 3 && p.getSpectatorTarget() != cam) p.setSpectatorTarget(cam);
        if (t >= 5 && t % 4 == 0) {
            if (frame < frames.size()) {
                cam.teleport(frames.get(frame++));
            } else if (!busy) {
                busy = true;
                p.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS, 40, 0, false, false, false));
                title(Component.empty(), Component.text("А теперь...", NamedTextColor.GRAY), 0, 30, 5);
                later(25, this::startPrison);
            }
        }
    }

    // ================================================================ 4. ТЮРЬМА
    public void startPrison() {
        if (p.getSpectatorTarget() != null) p.setSpectatorTarget(null);
        destroy();
        newStage(Stage.PRISON);
        reset(GameMode.ADVENTURE);
        cell = pl.claimCell(this);
        p.teleport(pl.build().cellSpawn(cell));
        p.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS, 25, 0, false, false, false));
        startMusic(Sound.MUSIC_DISC_MALL, 197);
        attempts = 0;
        busy = true;
        long d = words(30, 13, NamedTextColor.WHITE, Sound.BLOCK_NOTE_BLOCK_BASEDRUM, 0.7f, "ВЫ", "ОБВИНЯЕТЕСЬ", "В КРАЖЕ", "ВОЗДУХА");
        later(d, () -> title(Component.empty(), Component.text("из-под носа Гражданина Б (пока тот не задохнулся)", NamedTextColor.RED), 0, 70, 10));
        d = words(d + 85, 14, NamedTextColor.WHITE, Sound.BLOCK_ANVIL_LAND, 0.6f, "НАПИШИ", "ОПРАВДАТЕЛЬНЫЙ", "ЛИСТ");
        later(d, () -> {
            giveBook(1);
            busy = false;
            say("Вахтёр-судья", "Оправдательный лист пишем в книге и сдаём мне. ПКМ по мне. Окно — вот оно.", NamedTextColor.YELLOW);
        });
    }
    private void giveBook(int attempt) {
        ItemStack b = new ItemStack(Material.WRITABLE_BOOK);
        ItemMeta m = b.getItemMeta();
        m.displayName(Component.text(attempt == 1 ? "Оправдательный лист" : "Оправдательный лист (попытка " + attempt + ")", NamedTextColor.WHITE).decoration(TextDecoration.ITALIC, false));
        List<Component> lore = new ArrayList<>();
        lore.add(Component.text("Напиши, почему ты не крал воздух.", NamedTextColor.GRAY));
        lore.add(Component.text("Сдать: ПКМ по вахтёру-судье в окне.", NamedTextColor.DARK_GRAY));
        if (attempt == 3) lore.add(Component.text("Теперь точно с правильной печатью.", NamedTextColor.DARK_GREEN));
        m.lore(lore);
        b.setItemMeta(m);
        p.getInventory().setItem(0, b);
        p.getInventory().setHeldItemSlot(0);
        p.playSound(p.getLocation(), Sound.ITEM_BOOK_PAGE_TURN, 1f, 1f);
    }
    private void tickPrison() {
        if (cell < 0) return;
        if (t % 10 == 0 && !pl.build().inCell(cell, p.getLocation())) {
            p.teleport(pl.build().cellSpawn(cell));
            title(Component.empty(), big("НЕ ПОКИДАЙТЕ КАМЕРУ", NamedTextColor.RED), 0, 30, 10);
        }
        if (!busy && t % 60 == 0 && stage == Stage.PRISON)
            actionbar("✎ Напиши оправдательный лист и сдай его вахтёру-судье (ПКМ по нему)", NamedTextColor.YELLOW);
        // Гражданин Б иногда подходит и молча смотрит
        Villager b = pl.build().citizensB[cell];
        long every = Math.max(200, sc(18));
        if (b != null && b.isValid()) {
            if (t > 0 && t % every == every / 2) {
                Location pl0 = p.getLocation();
                Vector dir = pl0.getDirection().setY(0);
                if (dir.lengthSquared() < 1e-4) dir = new Vector(0, 0, -1);
                Location front = pl0.clone().add(dir.normalize().multiply(1.3));
                front.setY(Build.PY + 1);
                if (!pl.build().inCell(cell, front)) front = pl0.clone().add(0.8, 0, 0);
                lookAt(front, p.getEyeLocation());
                front.setPitch(Math.max(-30, Math.min(30, front.getPitch())));
                b.teleport(front, io.papermc.paper.entity.TeleportFlag.EntityState.RETAIN_PASSENGERS);
                b.setRotation(front.getYaw(), front.getPitch());
                p.playSound(front, Sound.ENTITY_VILLAGER_AMBIENT, 1f, 0.55f);
                stareUntil = t + 60;
            }
            if (stareUntil > 0 && t >= stareUntil) {
                stareUntil = -1;
                b.teleport(pl.build().citizenHome(cell), io.papermc.paper.entity.TeleportFlag.EntityState.RETAIN_PASSENGERS);
            }
        }
    }
    public void onClerkClick(int clerkCell, ItemStack hand) {
        if (stage != Stage.PRISON) { say("Вахтёр-судья", "Не ваше время. Ожидайте.", NamedTextColor.YELLOW); return; }
        if (clerkCell != cell) { say("Вахтёр-судья", "Это не ваше окно, гражданин.", NamedTextColor.YELLOW); return; }
        if (busy) return;
        Villager clerk = pl.build().cellClerks[cell];
        if (hand == null || (hand.getType() != Material.WRITABLE_BOOK && hand.getType() != Material.WRITTEN_BOOK)) {
            p.playSound(clerk.getLocation(), Sound.ENTITY_VILLAGER_NO, 1f, 0.8f);
            say("Вахтёр-судья", "Где оправдательный лист?? Без листа не принимаю.", NamedTextColor.YELLOW);
            return;
        }
        boolean empty = true;
        if (hand.getItemMeta() instanceof WritableBookMeta wb) {
            for (String s : wb.getPages()) if (s != null && !s.isBlank()) { empty = false; break; }
        }
        if (empty) {
            p.playSound(clerk.getLocation(), Sound.ENTITY_VILLAGER_NO, 1f, 0.7f);
            busy = true;
            long d = words(0, 14, NamedTextColor.RED, Sound.BLOCK_NOTE_BLOCK_BASEDRUM, 0.5f, "ПУСТОЙ", "ЛИСТ");
            later(d, () -> { title(Component.empty(), Component.text("Это неуважение к суду. Пишите.", NamedTextColor.GRAY), 0, 50, 10); busy = false; });
            return;
        }
        attempts++;
        busy = true;
        hand.setAmount(0);
        p.playSound(clerk.getLocation(), Sound.ENTITY_VILLAGER_AMBIENT, 1f, 0.6f);
        p.playSound(clerk.getLocation(), Sound.ITEM_BOOK_PAGE_TURN, 1f, 0.8f);
        long d;
        switch (attempts) {
            case 1 -> {
                d = words(30, 15, NamedTextColor.RED, Sound.BLOCK_NOTE_BLOCK_BASEDRUM, 0.6f, "НЕПРАВИЛЬНО", "ПЕРЕПИШИ");
                later(d, () -> { giveBook(2); busy = false; });
            }
            case 2 -> {
                d = words(30, 13, NamedTextColor.RED, Sound.BLOCK_NOTE_BLOCK_BASEDRUM, 0.6f, "ПЕЧАТЬ", "НЕ", "ТА");
                later(d, () -> { giveBook(3); busy = false; });
            }
            default -> {
                later(30, () -> {
                    title(big("ПРИНЯТО", NamedTextColor.GREEN), Component.empty(), 0, 30, 5);
                    p.playSound(p.getLocation(), Sound.BLOCK_ANVIL_LAND, 0.6f, 1.6f);
                });
                d = words(75, 15, NamedTextColor.WHITE, Sound.BLOCK_NOTE_BLOCK_BASEDRUM, 0.8f, "ВАШЕ ЗАЯВЛЕНИЕ", "РАССМОТРЯТ", "ЧЕРЕЗ 3-5", "РАБОЧИХ ДНЕЙ");
                later(d, this::startVerdict);
            }
        }
    }

    // ================================================================ 5. ПРИГОВОР
    public void startVerdict() {
        newStage(Stage.VERDICT);
        busy = true;
        long day = Math.max(20, sc(2.2));
        String[] days = {"понедельник", "вторник", "среда", "суббота (не считается)", "воскресенье (не считается)", "четверг", "пятница"};
        int rd = 0;
        for (int i = 0; i < days.length; i++) {
            final String s = days[i];
            final int num = s.contains("не считается") ? rd : ++rd;
            later(day * i + 1, () -> {
                actionbar("⌛ Рассмотрение заявления: " + s + " · рабочий день " + num + " из 5", NamedTextColor.GOLD);
                p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_HAT, 1f, 0.6f);
            });
        }
        long start = day * days.length + 10;
        later(start, () -> {
            p.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS, 20 * 16, 0, false, false, false));
            p.addPotionEffect(new PotionEffect(PotionEffectType.DARKNESS, 20 * 16, 0, false, false, false));
            stopMusic();
        });
        long d = words(start + 15, 15, NamedTextColor.WHITE, Sound.BLOCK_NOTE_BLOCK_BASEDRUM, 0.5f, "СУД", "ВЫНЕС", "ПРИГОВОР");
        d += 20;
        String[] v = {"НЕ", "НУЖНО", "БЫЛО", "СРАТЬ В КАЛЯСКУ"};
        for (int i = 0; i < v.length; i++) {
            final String w = v[i];
            final boolean last = i == v.length - 1;
            later(d + i * 17L, () -> {
                title(big(w, last ? NamedTextColor.RED : NamedTextColor.WHITE), Component.empty(), 0, last ? 60 : 18, last ? 10 : 0);
                if (last) p.playSound(p.getLocation(), Sound.ENTITY_GHAST_SCREAM, SoundCategory.MASTER, 1f, 0.8f);
                else p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASEDRUM, SoundCategory.MASTER, 1f, 0.5f);
            });
        }
        d += 17L * v.length + 70;
        later(d - 30, () -> title(Component.empty(), Component.text("(обвиняли вообще-то в краже воздуха)", NamedTextColor.DARK_GRAY).decorate(TextDecoration.ITALIC), 0, 30, 5));
        d = words(d + 10, 15, NamedTextColor.GOLD, Sound.BLOCK_ANVIL_LAND, 0.5f, "НАКАЗАНИЕ:", "СМЕНА", "В ПВЗ");
        later(d, this::startPvz);
    }

    // ================================================================ 6. ПВЗ
    private Location counterSpot() {
        int x = slot >= 0 ? DobroPlugin.slotX(slot) : 0;
        return new Location(pl.sklad(), x + 0.5, Gens.FLOOR + 1, 0.6, 180, 0);
    }
    public void startPvz() {
        destroy();
        newStage(Stage.PVZ_SEARCH);
        reset(GameMode.ADVENTURE);
        slot = pl.claimSlot(this);
        p.teleport(counterSpot());
        order = (1000 + R.nextInt(9000)) + "-" + (10 + R.nextInt(90));
        rating = Math.round((4.1 + R.nextDouble() * 0.5) * 10) / 10.0;
        anger = 0; karenBase = 1.0; karenAmp = 0.03; layer = 0; baby = false;
        pickTarget();
        World w = pl.sklad();
        Location kl = new Location(w, DobroPlugin.slotX(slot) + 0.5, Gens.FLOOR + 1, -1.5, 0, 0);
        karen = w.spawn(kl, Villager.class, v -> {
            v.setAI(false);
            v.setInvulnerable(true);
            v.setPersistent(false);
            v.setRemoveWhenFarAway(false);
            v.setVillagerType(Villager.Type.SAVANNA);
            v.setProfession(Villager.Profession.CARTOGRAPHER);
            v.setVillagerLevel(5);
            v.setRotation(0, 0);
            v.addScoreboardTag("dobro_npc");
        });
        karenText = w.spawn(kl, TextDisplay.class, td -> {
            td.setPersistent(false);
            td.setBillboard(Display.Billboard.CENTER);
            td.setAlignment(TextDisplay.TextAlignment.CENTER);
            td.setLineWidth(160);
            td.setTransformation(new Transformation(new Vector3f(0, 0.3f, 0), new AxisAngle4f(), new Vector3f(0.9f, 0.9f, 0.9f), new AxisAngle4f()));
            td.addScoreboardTag("dobro_npc");
        });
        karen.addPassenger(karenText);
        startMusic(Sound.MUSIC_DISC_PIGSTEP, 148);
        busy = true;
        long d = words(10, 14, NamedTextColor.WHITE, Sound.BLOCK_NOTE_BLOCK_BASEDRUM, 0.7f, "СМЕНА", "НАЧАЛАСЬ");
        later(d, () -> {
            yell("Здравствуйте. Заказ " + order + ". БЫСТРЕЕ.");
            title(Component.empty(), Component.text("Найди заказ " + order + " на складе. Выход — сзади.", NamedTextColor.GRAY), 5, 70, 10);
            busy = false;
        });
        later(d + 30, this::supplyDrop);
    }
    private void pickTarget() {
        double min = pl.cfg().getDouble("parcel-min-distance", 120), max = pl.cfg().getDouble("parcel-max-distance", 350);
        for (int tries = 0; tries < 200; tries++) {
            double r = min + R.nextDouble() * (max - min), a = R.nextDouble() * Math.PI * 2;
            int x = (int) Math.round(Math.cos(a) * r), z = (int) Math.round(Math.sin(a) * r);
            int m = Math.floorMod(z, 5);
            if (m > 1) z -= (m - 1);
            if (!Gens.isShelf(x, z)) continue;
            int y = Gens.FLOOR + 1 + R.nextInt(4);
            target = new Location(pl.sklad(), x, y, z);
            return;
        }
        target = new Location(pl.sklad(), 123, Gens.FLOOR + 2, 120); // запасной
    }
    private void supplyDrop() {
        World w = pl.sklad();
        int sx = DobroPlugin.slotX(slot);
        title(big("ПОСТАВКА!", NamedTextColor.GOLD), Component.text("примите товар", NamedTextColor.GRAY), 0, 30, 5);
        for (int i = 0; i < 40; i++) {
            final int k = i;
            later(k * 2L + 1, () -> {
                Location l = new Location(w, sx + 0.5 + R.nextInt(-3, 4), Gens.CEIL - 1, R.nextInt(1, 7) + 0.5);
                FallingBlock fb = w.spawn(l, FallingBlock.class, f -> {
                    f.setBlockData(Material.BARREL.createBlockData());
                    f.setDropItem(false);
                    f.setCancelDrop(true);
                    f.setHurtEntities(false);
                    f.setPersistent(false);
                    f.addScoreboardTag("dobro_drop");
                });
                p.playSound(l, Sound.BLOCK_WOOD_PLACE, 0.6f, 0.6f + R.nextFloat() * 0.4f);
            });
        }
    }

    private static final String[] YELL_SEARCH = {
            "А БЫСТРЕЕ МОЖНО??", "У МЕНЯ ВАЩЕТА ЕСТЬ ДЕЛА ЕЩЁ", "Я НА ОБЕД ОПАЗДЫВАЮ", "ВЫ ТУТ ВООБЩЕ РАБОТАЕТЕ?",
            "ПОЗОВИТЕ СТАРШЕГО", "Я 40 МИНУТ ЖДУ", "В ПРОШЛЫЙ РАЗ БЫЛО БЫСТРЕЕ", "Я НАПИШУ В ПОДДЕРЖКУ",
            "МОЛОДОЙ ЧЕЛОВЕК!!", "ТАМ ЖЕ ПРОСТО КОРОБКА"};
    private static final String[] YELL_UNPACK = {
            "А БЫСТРЕЕ МОЖНО??", "НУ ЧТО ТАМ??", "ДАВАЙТЕ ШЕВЕЛИТЕСЬ", "Я ВАМ НЕ ВРЕМЯ ТЕРЯТЬ ПРИШЁЛ",
            "У МЕНЯ ВАЩЕТА ЕСТЬ ДЕЛА ЕЩЁ", "ПОЗОВИТЕ СТАРШЕГО"};
    private static final String[] YELL_HIT = {"А БЫСТРЕЕ МОЖНО??", "ШЕВЕЛИСЬ!", "НУ ЧТО ТЫ ТАМ КОВЫРЯЕШЬСЯ", "БЫСТРЕЕ!!!"};

    private void yell(String s) {
        lastPhrase = s;
        if (karenText != null) karenText.text(Component.text("Заказ " + order + "\n", NamedTextColor.GRAY)
                .append(Component.text(s, NamedTextColor.WHITE).decorate(TextDecoration.BOLD)));
        if (karen != null) p.playSound(karen.getLocation(), Sound.ENTITY_VILLAGER_NO, 1f, 1.35f + R.nextFloat() * 0.45f);
        yellUntil = life + 40;
    }
    private String pick(String[] a) {
        String s;
        do { s = a[R.nextInt(a.length)]; } while (a.length > 1 && s.equals(lastPhrase));
        return s;
    }

    private void tickPvz() {
        // пульсация "разговора": житель раздувается и сдувается
        if (karen != null && karen.isValid()) {
            AttributeInstance sca = karen.getAttribute(Attribute.SCALE);
            if (sca != null) {
                double amp = life < yellUntil ? karenAmp + 0.05 * Math.min(anger, 6) : 0.03;
                sca.setBaseValue(Math.max(0.2, karenBase * (1 + amp * Math.sin(life * 0.75))));
            }
        }
        if (stage == Stage.PVZ_FIRED) return;
        if (t % 20 == 0) {
            String st = stage == Stage.PVZ_SEARCH ? (baby ? "BABY MODE · /find_this_parcel" : "ищи на складе")
                    : stage == Stage.PVZ_FOUND ? "неси клиенту · ПКМ по клиенту" : "распаковка: слой " + (layer + 1);
            actionbar("▣ Заказ " + order + " · Рейтинг ПВЗ: " + fmt(rating) + " ★ · " + st + (lastPhrase.isEmpty() ? "" : " · «" + lastPhrase + "»"),
                    NamedTextColor.YELLOW);
        }
        if (!busy && t > 60 && t % 110 == 0) yell(pick(stage == Stage.PVZ_UNPACK ? YELL_UNPACK : YELL_SEARCH));
        if (t % 12 == 0 && p.getWorld().equals(pl.sklad())) flicker();
        if (stage == Stage.PVZ_SEARCH && !baby && !busy && t > sc(pl.cfg().getDouble("despair-seconds", 75))) babyMode();
        if (target != null && baby && stage == Stage.PVZ_SEARCH && t % 8 == 0)
            pl.sklad().spawnParticle(Particle.HAPPY_VILLAGER, target.clone().add(0.5, 0.5, 0.5), 6, 0.45, 0.45, 0.45, 0);
        if (stage == Stage.PVZ_UNPACK && t % 10 == 0 && p.getLocation().distance(counterSpot()) > 6) {
            p.teleport(counterSpot());
            yell("КУДА ПОШЁЛ");
            title(Component.empty(), big("КУДА ПОШЁЛ", NamedTextColor.RED), 0, 30, 5);
        }
    }
    private void flicker() {
        Location l = p.getLocation();
        int bx = l.getBlockX() + R.nextInt(-20, 21), bz = l.getBlockZ() + R.nextInt(-12, 13);
        bx = bx - Math.floorMod(bx, 10) + 5;
        bz = bz - Math.floorMod(bz, 5) + 3;
        if (!Gens.isLamp(bx, bz)) return;
        Block b = pl.sklad().getBlockAt(bx, Gens.CEIL, bz);
        if (b.getType() != Material.REDSTONE_LAMP) return;
        Lightable lt = (Lightable) b.getBlockData();
        lt.setLit(false);
        b.setBlockData(lt, false);
        int off = 2 + R.nextInt(8);
        Bukkit.getScheduler().runTaskLater(pl, () -> {
            if (b.getType() != Material.REDSTONE_LAMP) return;
            Lightable on = (Lightable) b.getBlockData();
            on.setLit(true);
            b.setBlockData(on, false);
        }, off);
    }
    private static String fmt(double d) { return String.format(Locale.ROOT, "%.1f", d); }

    private void babyMode() {
        busy = true;
        long d = words(0, 22, NamedTextColor.WHITE, Sound.BLOCK_NOTE_BLOCK_BASEDRUM, 0.5f, "ОНИ", "ЖДУТ");
        d = words(d + 25, 18, NamedTextColor.WHITE, Sound.BLOCK_NOTE_BLOCK_BASEDRUM, 0.8f, "НУЖНА", "ПОМОЩЬ?");
        later(d + 10, () -> {
            title(big("BABY MODE", TextColor.color(0xFF7EB6)), Component.empty(), 0, 18, 0);
            p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1f, 2f);
        });
        later(d + 28, () -> {
            title(big("ACTIVATED", TextColor.color(0xFF7EB6)),
                    Component.text("/find_this_parcel — признать поражение и телепортироваться к посылке", NamedTextColor.WHITE), 0, 110, 15);
            p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, 1f, 1.2f);
            p.sendMessage(Component.text("[BABY MODE] ", TextColor.color(0xFF7EB6)).decorate(TextDecoration.BOLD)
                    .append(Component.text("Нажми, чтобы признать поражение: ", NamedTextColor.WHITE).decoration(TextDecoration.BOLD, false))
                    .append(Component.text("/find_this_parcel", NamedTextColor.AQUA).decorate(TextDecoration.UNDERLINED)
                            .clickEvent(ClickEvent.runCommand("/find_this_parcel"))
                            .hoverEvent(HoverEvent.showText(Component.text("сдаться ☺")))));
            baby = true;
            busy = false;
        });
    }

    public void doFind() {
        if (stage != Stage.PVZ_SEARCH || !baby) {
            p.sendMessage(Component.text("Unknown or incomplete command. See below for error", NamedTextColor.RED));
            p.sendMessage(Component.text("find_this_parcel", NamedTextColor.RED).decorate(TextDecoration.UNDERLINED)
                    .append(Component.text("<--[HERE]", NamedTextColor.RED).decorate(TextDecoration.ITALIC)));
            return;
        }
        int x = target.getBlockX(), z = target.getBlockZ();
        boolean north = Math.floorMod(z, 5) == 0;
        Location stand = new Location(pl.sklad(), x + 0.5, Gens.FLOOR + 1, (north ? z - 1 : z + 1) + 0.5);
        // целимся в центр ПЕРЕДНЕЙ грани посылки, а не в центр блока, иначе снизу луч упирается в коробку под ней
        double faceZ = north ? z + 0.08 : z + 0.92;
        lookAt(stand, new Location(pl.sklad(), x + 0.5, target.getY() + 0.5, faceZ).add(0, -1.62, 0));
        p.teleport(stand);
        p.playSound(stand, Sound.ENTITY_ENDERMAN_TELEPORT, 1f, 0.7f);
        busy = true;
        long d = words(5, 16, NamedTextColor.DARK_RED, Sound.BLOCK_NOTE_BLOCK_BASEDRUM, 0.45f, "НАЗАД", "ПУТИ", "НЕТ");
        later(d, () -> {
            title(Component.empty(), Component.text("Открой коробку, которая искрится", NamedTextColor.GRAY), 0, 50, 10);
            busy = false;
        });
    }

    public void onShelfClick(Block b) {
        if (stage == Stage.PVZ_SEARCH && target != null && b.getX() == target.getBlockX() && b.getY() == target.getBlockY() && b.getZ() == target.getBlockZ()) {
            found();
            return;
        }
        pl.openJunk(p, b);
    }
    private void found() {
        newStage(Stage.PVZ_FOUND);
        ItemStack parcel = new ItemStack(Material.BROWN_SHULKER_BOX);
        ItemMeta m = parcel.getItemMeta();
        m.displayName(Component.text("Заказ " + order, NamedTextColor.GOLD).decoration(TextDecoration.ITALIC, false));
        m.lore(List.of(Component.text("Отдать клиенту: ПКМ по нему", NamedTextColor.GRAY)));
        parcel.setItemMeta(m);
        p.getInventory().setItem(0, parcel);
        p.getInventory().setHeldItemSlot(0);
        p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1f, 1f);
        if (!baby) {
            words(0, 15, NamedTextColor.AQUA, Sound.BLOCK_NOTE_BLOCK_BELL, 1f, "ЧТО", "КАК", "ТЫ НАШЁЛ");
            rating = Math.min(5.0, rating + 0.1);
        } else {
            title(big("НАШЁЛ", NamedTextColor.GREEN), Component.text("/unfind_this_parcel — вернуться на кассу", NamedTextColor.WHITE), 0, 70, 10);
        }
        p.sendMessage(Component.text("Вернуться на кассу: ", NamedTextColor.GRAY)
                .append(Component.text("/unfind_this_parcel", NamedTextColor.AQUA).decorate(TextDecoration.UNDERLINED)
                        .clickEvent(ClickEvent.runCommand("/unfind_this_parcel"))));
    }
    public void doUnfind() {
        if (stage == Stage.PVZ_SEARCH) {
            words(0, 14, NamedTextColor.RED, Sound.BLOCK_NOTE_BLOCK_BASEDRUM, 0.6f, "СНАЧАЛА", "НАЙДИ", "ПОСЫЛКУ");
            return;
        }
        if (stage != Stage.PVZ_FOUND) {
            p.sendMessage(Component.text("Unknown or incomplete command. See below for error", NamedTextColor.RED));
            return;
        }
        p.teleport(counterSpot());
        p.playSound(p.getLocation(), Sound.ENTITY_ENDERMAN_TELEPORT, 1f, 1.2f);
        yell("НУ НАКОНЕЦ-ТО");
    }

    // ---- матрёшка ----
    public void onKarenClick() {
        switch (stage) {
            case PVZ_SEARCH -> yell("НУ ГДЕ МОЙ ЗАКАЗ??");
            case PVZ_FOUND -> {
                int idx = -1;
                for (int i = 0; i < p.getInventory().getSize(); i++) {
                    ItemStack it = p.getInventory().getItem(i);
                    if (it != null && it.getType() == Material.BROWN_SHULKER_BOX) { idx = i; break; }
                }
                if (idx < 0) { yell("А ГДЕ ЗАКАЗ??"); return; }
                p.getInventory().setItem(idx, null);
                newStage(Stage.PVZ_UNPACK);
                layer = 0;
                busy = true;
                yell("ЭТО НЕ МОЁ. РАСПАКУЙТЕ.");
                p.playSound(karen.getLocation(), Sound.ENTITY_VILLAGER_NO, 1f, 0.9f);
                later(35, () -> { busy = false; openLayer(); });
            }
            case PVZ_UNPACK -> { if (!busy) openLayer(); }
            default -> { }
        }
    }

    public static final class LayerHolder implements InventoryHolder {
        public final Session s;
        private Inventory inv;
        LayerHolder(Session s) { this.s = s; }
        @Override public Inventory getInventory() { return inv; }
    }
    private static final Material[] LAYER_COLORS = {Material.BROWN_SHULKER_BOX, Material.ORANGE_SHULKER_BOX, Material.YELLOW_SHULKER_BOX,
            Material.LIME_SHULKER_BOX, Material.CYAN_SHULKER_BOX, Material.BLUE_SHULKER_BOX, Material.PURPLE_SHULKER_BOX,
            Material.MAGENTA_SHULKER_BOX, Material.PINK_SHULKER_BOX, Material.RED_SHULKER_BOX};

    private int layers() { return Math.max(2, pl.cfg().getInt("matryoshka-layers", 10)); }

    private void openLayer() {
        LayerHolder h = new LayerHolder(this);
        Inventory inv = Bukkit.createInventory(h, 27, Component.text("Заказ " + order + " · слой " + (layer + 1) + "/" + layers()));
        h.inv = inv;
        ItemStack filler = new ItemStack(Material.BROWN_STAINED_GLASS_PANE);
        ItemMeta fm = filler.getItemMeta();
        fm.displayName(Component.text("пупырка", NamedTextColor.DARK_GRAY).decoration(TextDecoration.ITALIC, false));
        filler.setItemMeta(fm);
        for (int i = 0; i < 27; i++) inv.setItem(i, filler);
        ItemStack core;
        if (layer < layers() - 1) {
            core = new ItemStack(LAYER_COLORS[layer % LAYER_COLORS.length]);
            ItemMeta m = core.getItemMeta();
            m.displayName(Component.text("Ещё коробка", NamedTextColor.GOLD).decoration(TextDecoration.ITALIC, false));
            m.lore(List.of(Component.text("Клик — распаковать", NamedTextColor.GRAY)));
            core.setItemMeta(m);
        } else {
            core = new ItemStack(Material.PAPER);
            ItemMeta m = core.getItemMeta();
            m.displayName(Component.text("Чек", NamedTextColor.WHITE).decoration(TextDecoration.ITALIC, false));
            m.lore(List.of(Component.text("Товара нет. Только чек.", NamedTextColor.GRAY), Component.text("Клик — вручить клиенту", NamedTextColor.DARK_GRAY)));
            core.setItemMeta(m);
        }
        inv.setItem(13, core);
        p.openInventory(inv);
        p.playSound(p.getLocation(), Sound.BLOCK_BARREL_OPEN, 1f, 1.1f);
    }

    public void onLayerClick(int rawSlot) {
        if (stage != Stage.PVZ_UNPACK || busy || rawSlot != 13) return;
        if (layer >= layers() - 1) { busy = true; Bukkit.getScheduler().runTask(pl, () -> { p.closeInventory(); fired(); }); return; }
        layer++;
        title(big("ПОЧТИ", NamedTextColor.WHITE), Component.empty(), 0, 14, 2);
        p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASEDRUM, 1f, 0.5f + layer * 0.08f);
        int every = Math.max(1, pl.cfg().getInt("hit-every", 2));
        busy = true;
        if (layer % every == 0) {
            later(1, () -> { p.closeInventory(); karenHit(); });
            later(14, () -> busy = false);
        } else {
            later(4, () -> { busy = false; openLayer(); });
        }
    }
    private void karenHit() {
        if (karen == null) return;
        anger++;
        karenAmp = 0.06 + anger * 0.04;
        rating = Math.max(1.0, rating - 0.3);
        yell(pick(YELL_HIT));
        pl.allowDamage(p.getUniqueId());
        try { p.damage(1.0, karen); } finally { pl.disallowDamage(p.getUniqueId()); }
        // ванильный отброс уносит игрока на пару блоков и складывается от удара к удару: меняем на лёгкий лещ
        Vector push = p.getLocation().toVector().subtract(karen.getLocation().toVector()).setY(0);
        if (push.lengthSquared() < 1e-4) push = new Vector(0, 0, 1);
        final Vector v = push.normalize().multiply(0.22).setY(0.28);
        p.setVelocity(v);
        Bukkit.getScheduler().runTaskLater(pl, () -> { if (p.isOnline()) p.setVelocity(v); }, 1);
        if (p.getHealth() < 8) p.setHealth(Math.min(p.getAttribute(Attribute.MAX_HEALTH).getValue(), p.getHealth() + 6));
        p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_ATTACK_STRONG, 1f, 0.9f);
        actionbar("Клиент вам врезал. ПКМ по клиенту — продолжить распаковку", NamedTextColor.RED);
    }

    // ================================================================ 7. УВОЛЕНЫ
    private void fired() {
        newStage(Stage.PVZ_FIRED);
        busy = true;
        long d = words(5, 15, NamedTextColor.WHITE, Sound.BLOCK_NOTE_BLOCK_BASEDRUM, 0.6f, "ОФОРМИТЬ", "ВОЗВРАТ");
        later(d, () -> { anger = 8; karenAmp = 0.15; yell("ВСЁ. Я ПИШУ ОТЗЫВ."); });
        // житель раздувается от злости
        for (int i = 1; i <= 40; i++) {
            final int k = i;
            later(d + k * 2L, () -> { karenBase = 1.0 + 2.0 * (k / 40.0); yellUntil = life + 10; });
        }
        double from = rating;
        double[] steps = {from, Math.max(1.0, from - 1.1), Math.max(1.0, from - 2.2), 1.0};
        for (int i = 0; i < steps.length; i++) {
            final double r = steps[i];
            later(d + 90 + i * 16L, () -> {
                rating = r;
                title(big(fmt(r) + " ★", NamedTextColor.GOLD), Component.text("рейтинг ПВЗ", NamedTextColor.GRAY), 0, 16, 0);
                p.playSound(p.getLocation(), Sound.BLOCK_ANVIL_LAND, 0.7f, 1.4f - 0.2f * (float) Math.min(3, (from - r)));
            });
        }
        long d2 = d + 90 + 16L * steps.length + 15;
        later(d2, () -> p.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS, 80, 0, false, false, false)));
        d2 = words(d2 + 5, 18, NamedTextColor.RED, Sound.BLOCK_NOTE_BLOCK_BASEDRUM, 0.4f, "ВЫ", "УВОЛЕНЫ");
        later(d2, () -> {
            title(Component.empty(), Component.text("ЗП за смену: 3 изумруда и половинка хлеба (удержано за моральный ущерб)", NamedTextColor.GRAY), 0, 50, 10);
        });
        later(d2 + 60, () -> { if (pl.cfg().getBoolean("part2", true)) startToilets(); else startQueue(true); });
    }


    // ================================================================ V2 · 8. ДРАИТЬ СРАЛЬНИКИ
    private int toiletCells() { return Math.max(1, Math.min(Build.TOILET_CELLS_MAX, pl.cfg().getInt("toilet-cells", 20))); }
    private Location cellStand(int i) { return new Location(pl.dobro(), Build.toiletOx(i) + 3.5, Build.PY + 1, Build.TZ0 + 2.5, 0, 15); }

    private static final String[] MATE_LINES = {
            "О, новенький! Чай будешь? Правда, у нас нет чая.",
            "Ты аккуратнее там, это мой любимый унитаз.",
            "Слушай, а ты за что сидишь? За воздух?? Уважаю.",
            "Ты побыстрее, у меня по графику отдых. Всегда.",
            "Ты чё так долго трёшь? У меня тут вообще-то режим.",
            "ПВЗ-шник, да? Ахах, даже посылку сам найти не смог.",
            "Я тут с 98-го. Ну как с 98-го... с прошлого вторника.",
            "Вот тут ещё пятно. Нет, левее. Нет, это была шутка.",
            "Знаешь, кем я был до тюрьмы? Вахтёром окна №1.",
            "А вот я в 98-м... (рассказывает 40 минут)",
            "Тебе здесь не рады. Но щётку можешь оставить.",
            "Это не грязь. Это история. Ну ладно, грязь.",
            "Слышь, а рейтинг у тебя в ПВЗ какой был? 1.0? ХАХАХА",
            "Я тут главный. Ну, на этом квадратном метре.",
            "По понятиям унитаз трут против часовой. А ты по. Всё, ты отмеченный.",
            "Я бы помог, но у меня лапки. Буквально, я житель.",
            "Я однажды Гражданину Б воздух вернул. С процентами.",
            "Знаешь, что самое страшное тут? Очередь в душ. Электронная.",
            "Отсюда никто не выходит. Кроме тех, кто выходит.",
            "Ну всё, малой. Беги. Пока охрана на обеде."};
    private static final String[][] MATE_QUIPS = {
            {"Ой, как чисто стало ☺", "Молодец!", "Ты хороший."},
            {"Ну такое.", "Пропустил вон там.", "Медленно как-то."},
            {"Шевелись давай.", "Я за тобой слежу.", "Это всё, что ты можешь?"},
            {"ХАХА, СМОТРИТЕ НА НЕГО", "Трёшь, как в ПВЗ работаешь", "Я в твои годы 30 млн камер за смену мыл"}};

    private String mateLine(int i) {
        int n = toiletCells();
        int idx = n <= 1 ? MATE_LINES.length - 1 : (int) Math.round(i * (MATE_LINES.length - 1) / (double) (n - 1));
        return MATE_LINES[Math.max(0, Math.min(MATE_LINES.length - 1, idx))];
    }

    public void startToilets() {
        destroy();
        newStage(Stage.TOILETS);
        reset(GameMode.ADVENTURE);
        ItemStack brush = new ItemStack(Material.BRUSH);
        ItemMeta m = brush.getItemMeta();
        m.displayName(Component.text("Казённая щётка", NamedTextColor.WHITE).decoration(TextDecoration.ITALIC, false));
        m.lore(List.of(Component.text("ПКМ по грязи — оттереть", NamedTextColor.GRAY)));
        brush.setItemMeta(m);
        p.getInventory().setItem(0, brush);
        p.getInventory().setHeldItemSlot(0);
        stopMusic();
        busy = true;
        p.teleport(cellStand(0));
        long d = words(10, 16, NamedTextColor.WHITE, Sound.BLOCK_ANVIL_LAND, 0.6f, "НАКАЗАНИЕ:", "ДРАИТЬ");
        later(d, () -> {
            title(Component.empty(), Component.text("Камер всего: 30 000 000. Тебе досталось " + toiletCells() + ". Пока что.", NamedTextColor.GRAY), 0, 60, 10);
            enterCell(0);
        });
    }

    private void enterCell(int i) {
        cleanupPart2();
        tCell = i;
        busy = false;
        World w = pl.dobro();
        int ox = Build.toiletOx(i);
        p.teleport(cellStand(i));
        p.playSound(p.getLocation(), Sound.BLOCK_IRON_DOOR_CLOSE, 1f, 0.7f);
        double sc = 0.9 + 0.75 * i / Math.max(1.0, toiletCells() - 1.0);
        Location ml = new Location(w, ox + 6.4, Build.PY + 1, Build.TZ0 + 2.5, 90, 0);
        mate = w.spawn(ml, Villager.class, v -> {
            v.setAI(false); v.setInvulnerable(true); v.setPersistent(false); v.setRemoveWhenFarAway(false);
            v.setVillagerType(i < 7 ? Villager.Type.PLAINS : i < 14 ? Villager.Type.SWAMP : Villager.Type.TAIGA);
            v.setProfession(i < 5 ? Villager.Profession.NONE : i < 12 ? Villager.Profession.MASON : Villager.Profession.BUTCHER);
            v.setVillagerLevel(5); v.setRotation(90, 0); v.addScoreboardTag("dobro_npc");
        });
        AttributeInstance a = mate.getAttribute(Attribute.SCALE);
        if (a != null) a.setBaseValue(sc);
        mateText = w.spawn(ml, TextDisplay.class, td -> {
            td.setPersistent(false); td.setBillboard(Display.Billboard.CENTER); td.setAlignment(TextDisplay.TextAlignment.CENTER);
            td.setLineWidth(170); td.addScoreboardTag("dobro_npc");
            td.setTransformation(new Transformation(new Vector3f(0, 0.3f, 0), new AxisAngle4f(), new Vector3f(0.75f, 0.75f, 0.75f), new AxisAngle4f()));
        });
        mate.addPassenger(mateText);
        mateSay(mateLine(i));
        // грязь
        java.util.Random r = new java.util.Random(i * 7919L + life);
        int count = Math.min(9, 4 + i / 4);
        BlockData[] mats = {Material.BROWN_CONCRETE.createBlockData(), Material.MUD.createBlockData(), Material.BROWN_TERRACOTTA.createBlockData(),
                Material.MOSS_BLOCK.createBlockData(), Material.PACKED_MUD.createBlockData()};
        for (int k = 0; k < count; k++) {
            double x, y, z; float sx, sy, sz;
            if (k == 0) { x = ox + 4.5; y = Build.PY + 1.95; z = Build.TZ0 + 5.5; sx = 0.35f; sy = 0.12f; sz = 0.35f; } // на ободке
            else {
                do { x = ox + 1.5 + r.nextDouble() * 5.0; z = Build.TZ0 + 1.6 + r.nextDouble() * 4.8; }
                while ((Math.abs(x - (ox + 4.5)) < 0.8 && z > Build.TZ0 + 4.5) || (x < ox + 2.2 && z > Build.TZ0 + 4.5));
                y = Build.PY + 1.01; boolean blob = r.nextInt(3) == 0;
                sx = blob ? 0.28f : 0.45f + r.nextFloat() * 0.35f; sy = blob ? 0.22f : 0.04f; sz = blob ? 0.28f : 0.45f + r.nextFloat() * 0.35f;
            }
            final float fx = sx, fy = sy, fz = sz;
            final BlockData bd = mats[r.nextInt(mats.length)];
            Location l = new Location(w, x, y, z);
            BlockDisplay disp = w.spawn(l, BlockDisplay.class, b -> {
                b.setBlock(bd); b.setPersistent(false); b.addScoreboardTag("dobro_npc");
                b.setTransformation(new Transformation(new Vector3f(-fx / 2, 0, -fz / 2), new AxisAngle4f(), new Vector3f(fx, fy, fz), new AxisAngle4f()));
            });
            Interaction hit = w.spawn(l, Interaction.class, it -> {
                it.setPersistent(false); it.setInteractionWidth(Math.max(0.45f, Math.max(fx, fz) + 0.1f)); it.setInteractionHeight(Math.max(0.3f, fy + 0.15f));
                it.addScoreboardTag("dobro_dirt");
            });
            dirt.add(disp);
            dirt.add(hit);
        }
    }
    private void mateSay(String s) {
        if (mateText != null) mateText.text(Component.text("Сокамерник #" + (tCell + 1) + "\n", NamedTextColor.GRAY).append(Component.text(s, NamedTextColor.WHITE)));
        if (mate != null) p.playSound(mate.getLocation(), Sound.ENTITY_VILLAGER_AMBIENT, 1f, 1.25f - 0.6f * tCell / Math.max(1f, toiletCells() - 1f));
        say("Сокамерник #" + (tCell + 1), s, NamedTextColor.WHITE);
    }
    private int dirtLeft() { return dirt.size() / 2; }

    public void onDirtClick(Entity hit) {
        if (stage != Stage.TOILETS || busy) return;
        int idx = dirt.indexOf(hit);
        if (idx < 0) return;
        Entity disp = dirt.get(idx - 1);
        Location l = hit.getLocation();
        disp.remove(); hit.remove();
        dirt.remove(hit); dirt.remove(disp);
        l.getWorld().spawnParticle(Particle.SPLASH, l.clone().add(0, 0.2, 0), 25, 0.25, 0.1, 0.25, 0.1);
        p.playSound(l, Sound.ITEM_BRUSH_BRUSHING_GENERIC, 1f, 0.8f);
        p.playSound(l, Sound.ENTITY_SLIME_SQUISH_SMALL, 0.7f, 0.8f);
        if (R.nextInt(3) == 0) {
            int tier = Math.min(3, tCell * 4 / Math.max(1, toiletCells()));
            mateSay(MATE_QUIPS[tier][R.nextInt(MATE_QUIPS[tier].length)]);
        }
        if (dirtLeft() > 0) return;
        busy = true;
        int left = 30_000_000 - (tCell + 1);
        title(big("ЧИСТО", NamedTextColor.AQUA), Component.text("Осталось камер: " + String.format(Locale.ROOT, "%,d", left).replace(',', ' '), NamedTextColor.GRAY), 0, 30, 8);
        p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, 1f, 1.2f);
        if (tCell + 1 < toiletCells()) {
            later(30, () -> {
                p.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS, 20, 0, false, false, false));
                enterCell(tCell + 1);
            });
        } else {
            later(30, this::startRun);
        }
    }
    private void tickToilets() {
        if (t % 20 == 0 && stage == Stage.TOILETS)
            actionbar("Камера " + (tCell + 1) + "/" + toiletCells() + " · грязи осталось: " + dirtLeft() + " · ПКМ щёткой по грязи", NamedTextColor.YELLOW);
        if (t % 10 == 0 && !busy && p.getLocation().distance(cellStand(tCell)) > 7) p.teleport(cellStand(tCell));
        if (t > 0 && t % 160 == 0 && !busy && R.nextBoolean()) {
            int tier = Math.min(3, tCell * 4 / Math.max(1, toiletCells()));
            mateSay(MATE_QUIPS[tier][R.nextInt(MATE_QUIPS[tier].length)]);
        }
    }

    // ================================================================ V2 · 9. ПОБЕГ
    private Location runStart() { return new Location(pl.dobro(), Build.HORSE_X0 + 1.5, Build.PY + 1, Build.TZ0 + 9.5, 0, 0); }
    private Location gymEntry() { return new Location(pl.dobro(), Build.HORSE_X0 + 1.5, Build.PY + 1, Build.GYM_Z0 + 1.5, 0, 0); }
    public void startRun() {
        cleanupPart2();
        newStage(Stage.RUN);
        busy = true;
        p.playSound(p.getLocation(), Sound.EVENT_RAID_HORN, SoundCategory.MASTER, 1f, 1f);
        long d = words(5, 14, NamedTextColor.RED, Sound.BLOCK_NOTE_BLOCK_BASEDRUM, 0.6f, "ОХРАНА", "НА", "ОБЕДЕ");
        later(d, () -> {
            p.teleport(runStart());
            p.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, 20 * 30, 1, false, false, false));
            title(big("БЕГИ", NamedTextColor.RED), Component.text("нафиг отсюда", NamedTextColor.GRAY), 0, 30, 5);
            busy = false;
        });
    }
    private void tickRun() {
        if (t % 50 == 0) p.playSound(p.getLocation(), Sound.EVENT_RAID_HORN, SoundCategory.MASTER, 0.5f, 1.3f);
        if (!busy && t % 20 == 0) actionbar("БЕГИ →", NamedTextColor.RED);
        if (!busy && p.getLocation().getZ() >= Build.GYM_Z0 && p.getWorld().equals(pl.dobro())) startGym();
    }

    // ================================================================ V2 · 10. КОЗЁЛ
    private int goatTarget() { return Math.max(5, pl.cfg().getInt("goat-vaults", 15)); }
    private int side() {
        double z = p.getLocation().getZ();
        return z < Build.HORSE_Z - 0.35 ? -1 : z > Build.HORSE_Z + 1.35 ? 1 : 0;
    }
    public void startGym() {
        cleanupPart2();
        newStage(Stage.GYM);
        p.removePotionEffect(PotionEffectType.SPEED);
        if (p.getLocation().getZ() < Build.GYM_Z0) p.teleport(gymEntry());
        vaults = 0; lastSide = side(); transitMaxY = 0; transitOk = true;
        World w = pl.dobro();
        Location gl = new Location(w, (Build.HORSE_X0 + Build.HORSE_X1 + 1) / 2.0, Build.PY + 2, Build.HORSE_Z + 0.5, 90, 0);
        goat = w.spawn(gl, Goat.class, g -> {
            g.setAI(false); g.setInvulnerable(true); g.setPersistent(false); g.setRemoveWhenFarAway(false);
            g.setRotation(90, 0); g.addScoreboardTag("dobro_npc");
        });
        AttributeInstance a = goat.getAttribute(Attribute.SCALE);
        if (a != null) a.setBaseValue(0.55);
        title(big("СПОРТЗАЛ", NamedTextColor.WHITE), Component.text("Прыгай через козла. Зачем? Так надо.", NamedTextColor.GRAY), 5, 50, 10);
        p.playSound(p.getLocation(), Sound.ENTITY_GOAT_AMBIENT, 1f, 1f);
    }
    private void tickGym() {
        Location l = p.getLocation();
        int sd = side();
        if (sd == 0) {
            transitMaxY = Math.max(transitMaxY, l.getY());
            if (l.getX() < Build.HORSE_X0 - 0.4 || l.getX() > Build.HORSE_X1 + 1.4) transitOk = false;
        } else {
            if (lastSide != 0 && sd != lastSide && transitOk && transitMaxY >= Build.PY + 1.85 && !busy) onVault();
            lastSide = sd; transitMaxY = 0; transitOk = true;
        }
        if (t % 10 == 0 && !busy) {
            int mus = Math.min(97, 12 + vaults * 6);
            actionbar("Подходов: " + vaults + " · Мышцы/жир: " + mus + "/" + (100 - mus) + "%", NamedTextColor.GREEN);
        }
    }
    private void onVault() {
        vaults++;
        p.playSound(p.getLocation(), Sound.ENTITY_GOAT_SCREAMING_AMBIENT, 0.7f, 1f + R.nextFloat() * 0.4f);
        int g = goatTarget();
        String[][] steps = {{"ХОРОШИЙ", "МАЛЬЧИК"}, {"НЕОСТАНОВИМАЯ", "МАШИНА"}, {"ВСЁ", "ХВАТИТ"}, {"НЕ НУ РЕАЛЬНО", "ОСТАНОВИСЬ"}, {"СИДЕТЬ", "СОБАКА"}};
        for (int i = 0; i < steps.length; i++) {
            int at = Math.max(1, Math.round(g * (i + 1) / 5f));
            if (vaults == at) {
                words(0, 16, i < 2 ? NamedTextColor.GREEN : i < 4 ? NamedTextColor.GOLD : NamedTextColor.RED, Sound.BLOCK_NOTE_BLOCK_BASEDRUM, 0.6f + i * 0.1f, steps[i]);
                if (i == steps.length - 1) { busy = true; later(40, this::goatRise); }
            }
        }
    }
    private void goatRise() {
        if (goat == null) return;
        title(Component.empty(), Component.text("козёл покидает чат", NamedTextColor.GRAY).decorate(TextDecoration.ITALIC), 0, 60, 10);
        for (int i = 1; i <= 120; i++) {
            final int k = i;
            later(i, () -> {
                if (goat == null || !goat.isValid()) return;
                Location gl = goat.getLocation();
                gl.setY(Build.PY + 2 + k * 0.08);
                gl.setYaw(90 + k * 6);
                goat.teleport(gl);
                if (k % 20 == 0) p.playSound(gl, Sound.ENTITY_GOAT_SCREAMING_AMBIENT, 1f, 0.6f + k / 200f);
            });
        }
        later(130, () -> { if (goat != null) goat.remove(); goat = null; spawnBoss(); });
    }
    private void spawnBoss() {
        newStage(Stage.REPORT);
        busy = true;
        Location pl0 = p.getLocation();
        Vector back = pl0.getDirection().setY(0);
        if (back.lengthSquared() < 1e-4) back = new Vector(0, 0, 1);
        Location bl = pl0.clone().subtract(back.normalize().multiply(2.0));
        bl.setY(Build.PY + 1);
        bl.setX(Math.max(Build.HORSE_X0 - 8, Math.min(Build.HORSE_X1 + 8, bl.getX())));
        bl.setZ(Math.max(Build.GYM_Z0 + 0.5, Math.min(Build.GYM_Z1 + 0.5, bl.getZ())));
        lookAt(bl, p.getEyeLocation().add(0, -1.6, 0));
        World w = pl.dobro();
        boss = w.spawn(bl, Villager.class, v -> {
            v.setAI(false); v.setInvulnerable(true); v.setPersistent(false); v.setRemoveWhenFarAway(false);
            v.setVillagerType(Villager.Type.SAVANNA); v.setProfession(Villager.Profession.WEAPONSMITH); v.setVillagerLevel(5);
            v.setRotation(bl.getYaw(), 0); v.addScoreboardTag("dobro_npc");
        });
        AttributeInstance a = boss.getAttribute(Attribute.SCALE);
        if (a != null) a.setBaseValue(1.3);
        TextDisplay bt = w.spawn(bl, TextDisplay.class, td -> {
            td.setPersistent(false); td.setBillboard(Display.Billboard.CENTER); td.setAlignment(TextDisplay.TextAlignment.CENTER);
            td.text(Component.text("Начальник ПВЗ", NamedTextColor.GOLD).decorate(TextDecoration.BOLD)); td.addScoreboardTag("dobro_npc");
            td.setTransformation(new Transformation(new Vector3f(0, 0.3f, 0), new AxisAngle4f(), new Vector3f(0.8f, 0.8f, 0.8f), new AxisAngle4f()));
        });
        boss.addPassenger(bt);
        p.playSound(bl, Sound.ENTITY_VILLAGER_NO, 1f, 0.5f);
        String line = pl.cfg().getString("boss-line", "Э, ТЫ ДЕ БЫЛ?!");
        title(big(line, NamedTextColor.RED), Component.text("(сзади)", NamedTextColor.GRAY), 0, 50, 10);
        say("Начальник ПВЗ", line, NamedTextColor.GOLD);
        reportTries = 0;
        long d = words(70, 16, NamedTextColor.WHITE, Sound.BLOCK_ANVIL_LAND, 0.6f, "НАПИШИ", "ДОКЛАДНУЮ");
        later(d, () -> {
            title(Component.empty(), Component.text("почему ты не вышел, когда перебегал через козла", NamedTextColor.GRAY), 0, 70, 10);
            giveReport(1);
            busy = false;
        });
    }
    private void giveReport(int n) {
        ItemStack b = new ItemStack(Material.WRITABLE_BOOK);
        ItemMeta m = b.getItemMeta();
        m.displayName(Component.text(n == 1 ? "Докладная" : "Докладная (переписанная)", NamedTextColor.WHITE).decoration(TextDecoration.ITALIC, false));
        m.lore(List.of(Component.text("Почему ты не вышел, когда перебегал через козла?", NamedTextColor.GRAY),
                Component.text("Сдать: ПКМ по начальнику ПВЗ", NamedTextColor.DARK_GRAY)));
        b.setItemMeta(m);
        p.getInventory().setItem(0, b);
        p.getInventory().setHeldItemSlot(0);
    }
    public void onBossClick(ItemStack hand) {
        if (stage != Stage.REPORT || busy) return;
        if (hand == null || (hand.getType() != Material.WRITABLE_BOOK && hand.getType() != Material.WRITTEN_BOOK)) {
            say("Начальник ПВЗ", "ДОКЛАДНУЮ МНЕ. БЫСТРО.", NamedTextColor.GOLD);
            return;
        }
        boolean empty = true;
        if (hand.getItemMeta() instanceof WritableBookMeta wb) for (String s : wb.getPages()) if (s != null && !s.isBlank()) { empty = false; break; }
        if (empty) { say("Начальник ПВЗ", "Пустая?! Ты издеваешься?", NamedTextColor.GOLD); p.playSound(boss.getLocation(), Sound.ENTITY_VILLAGER_NO, 1f, 0.5f); return; }
        hand.setAmount(0);
        reportTries++;
        busy = true;
        if (reportTries == 1) {
            long d = words(10, 15, NamedTextColor.RED, Sound.BLOCK_NOTE_BLOCK_BASEDRUM, 0.6f, "НЕ ТЕМ", "ПОЧЕРКОМ");
            later(d, () -> { giveReport(2); busy = false; });
        } else {
            later(5, () -> title(big("ПРИНЯТО", NamedTextColor.GREEN), Component.empty(), 0, 25, 5));
            long d = words(40, 15, NamedTextColor.WHITE, Sound.BLOCK_NOTE_BLOCK_BASEDRUM, 0.7f, "А ТЕПЕРЬ", "МАРШ", "К СРАЛЬНИКУ");
            later(d, this::startPee);
        }
    }

    // ================================================================ V2 · 11. СТРУЙКА
    private Location wcSpot() { return new Location(pl.sklad(), 11.5, Gens.FLOOR + 1, 4.5, -90, 10); }
    public void startPee() {
        cleanupPart2();
        newStage(Stage.PEE);
        reset(GameMode.ADVENTURE);
        if (slot < 0) slot = pl.claimSlot(this);
        p.teleport(wcSpot());
        p.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS, 25, 0, false, false, false));
        shocked = false;
        World w = pl.sklad();
        Location kl = new Location(w, DobroPlugin.slotX(slot) + 0.5, Gens.FLOOR + 1, -1.5, 0, 0);
        karen2 = w.spawn(kl, Villager.class, v -> {
            v.setAI(false); v.setInvulnerable(true); v.setPersistent(false); v.setRemoveWhenFarAway(false);
            v.setVillagerType(Villager.Type.JUNGLE); v.setProfession(Villager.Profession.LIBRARIAN); v.setVillagerLevel(5);
            v.setRotation(0, 0); v.addScoreboardTag("dobro_npc");
        });
        karen2Text = w.spawn(kl, TextDisplay.class, td -> {
            td.setPersistent(false); td.setBillboard(Display.Billboard.CENTER); td.setAlignment(TextDisplay.TextAlignment.CENTER);
            td.text(Component.text("Новый клиент\n", NamedTextColor.GRAY).append(Component.text("Здравствуйте, я за заказом ☺", NamedTextColor.WHITE)));
            td.addScoreboardTag("dobro_npc");
            td.setTransformation(new Transformation(new Vector3f(0, 0.3f, 0), new AxisAngle4f(), new Vector3f(0.8f, 0.8f, 0.8f), new AxisAngle4f()));
        });
        karen2.addPassenger(karen2Text);
        title(Component.empty(), Component.text("Ты снова стоишь перед сральником.", NamedTextColor.GRAY), 10, 60, 10);
    }
    private void tickPee() {
        if (life % 2 == 0) emitPee();
        // убираем старые капли
        for (int i = pee.size() - 1; i >= 0; i--) {
            if (life - peeBorn.get(i)[0] > 10) { pee.get(i).remove(); pee.remove(i); peeBorn.remove(i); }
        }
        if (t % 20 == 0 && !shocked) actionbar("Вернись за кассу. Да, прямо так.", NamedTextColor.YELLOW);
        if (!shocked && p.getWorld().equals(pl.sklad()) && p.getLocation().distance(counterSpot()) < 1.6) {
            shocked = true;
            if (karen2Text != null) karen2Text.text(Component.text("Новый клиент\n", NamedTextColor.GRAY).append(Component.text("...", NamedTextColor.WHITE)));
            later(25, () -> {
                if (karen2Text != null) karen2Text.text(Component.text("Новый клиент\n", NamedTextColor.GRAY).append(Component.text("ВЫ ЧТО ДЕЛАЕТЕ", NamedTextColor.RED).decorate(TextDecoration.BOLD)));
                if (karen2 != null) {
                    p.playSound(karen2.getLocation(), Sound.ENTITY_VILLAGER_HURT, 1f, 1.4f);
                    AttributeInstance a = karen2.getAttribute(Attribute.SCALE);
                    if (a != null) a.setBaseValue(0.85);
                }
            });
            later(60, () -> {
                title(big("...", NamedTextColor.WHITE), Component.text("клиент афигевает", NamedTextColor.GRAY), 0, 40, 10);
                p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 1f, 0.5f);
            });
            later(110, () -> p.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS, 40, 0, false, false, false)));
            later(125, this::startCredits);
        }
    }
    private static final BlockData PEE = Material.YELLOW_STAINED_GLASS.createBlockData();
    private void emitPee() {
        Location l = p.getLocation();
        Vector dir = l.getDirection().setY(0);
        if (dir.lengthSquared() < 1e-4) return;
        dir.normalize();
        Location start = l.clone().add(dir.clone().multiply(0.3)).add(0, 0.82, 0);
        start.setYaw(0); start.setPitch(0);
        BlockDisplay d = p.getWorld().spawn(start, BlockDisplay.class, b -> {
            b.setBlock(PEE); b.setPersistent(false); b.addScoreboardTag("dobro_npc");
            b.setBrightness(new Display.Brightness(15, 15));
            b.setTransformation(new Transformation(new Vector3f(-0.035f, 0, -0.035f), new AxisAngle4f(), new Vector3f(0.07f, 0.07f, 0.07f), new AxisAngle4f()));
        });
        pee.add(d);
        peeBorn.add(new long[]{life});
        final Vector3f end = new Vector3f((float) (dir.getX() * 0.9) - 0.035f, -0.8f, (float) (dir.getZ() * 0.9) - 0.035f);
        Bukkit.getScheduler().runTaskLater(pl, () -> {
            if (!d.isValid()) return;
            d.setInterpolationDelay(0);
            d.setInterpolationDuration(8);
            d.setTransformation(new Transformation(end, new AxisAngle4f(), new Vector3f(0.05f, 0.05f, 0.05f), new AxisAngle4f()));
        }, 1);
    }

    // ================================================================ V2 · 12. ТИТРЫ
    private static final Object[][] CREDITS = {
            {"Добро пожаловать ДОМОЙ v2", 2.6f, 0xFFAA00, 0},
            {"Сделано правой извилиной мозга ноги червя", 1.3f, 0xFFFFFF, 30},
            {"Клод — прокси шиза→плагин", 1.3f, 0xFFFFFF, 30},
            {"Морти — хост шизы, провайдер ShizaAPI", 1.3f, 0xFFFFFF, 30},
            {"snezhf — консультант по козлам и докладным", 1.3f, 0xFFFFFF, 30},
            {"Гражданин Б — потерпевший (воздух так и не вернули)", 1.1f, 0xAAAAAA, 30},
            {"Козёл — каскадёр (поднят в небо, судьба неизвестна)", 1.1f, 0xAAAAAA, 30},
            {"Житель-клиент — играл самого себя", 1.1f, 0xAAAAAA, 30},
            {"...", 1.3f, 0xFFFFFF, 40},
            {"Всё, дальше писать нечего, конец титров!", 1.3f, 0xFFFFFF, 60},
            {"ТОЧНО КОНЕЦ!", 2.0f, 0xFF5555, 90},
            {"Ну... если не конец...", 1.3f, 0xFFFFFF, 170},
            {"Ты доволен собой?", 1.5f, 0xFFFFFF, 50},
            {"Ты потратил время, чтобы увидеть это всё.", 1.3f, 0xFFFFFF, 35},
            {"Автор потратил время, чтобы это придумать, он осознанно это делал.", 1.3f, 0xFFFFFF, 35},
            {"А ты осознанно решил это пройти.", 1.3f, 0xFFFFFF, 35},
            {"И да, эти титры тоже писал человек и думал, что написать.", 1.3f, 0xFFFFFF, 35},
            {"Что там ещё пишут в титрах? А, точно!", 1.3f, 0xFFFFFF, 40},
            {"Спасибо за игру", 2.4f, 0x55FF55, 50},
            {"Психику мы вам не вернём, она была оплатой за хостинг этого сервера (автору нужны слёзы игроков, а то пить нечего)", 1.1f, 0xAAAAAA, 35},
            {"А вывод этой истории таков:", 1.6f, 0xFFFFFF, 90},
            {"...а...аээ.а...ээээээ", 1.6f, 0xFFFFFF, 45}};
    private long creditsBoom = -1;

    public void startCredits() {
        cleanupPart2();
        cleanupPvz();
        newStage(Stage.CREDITS);
        reset(GameMode.SPECTATOR);
        World w = pl.dobro();
        Location camL = new Location(w, 0.5, Build.CRED_Y, Build.CRED_Z + 6.5, 180, 0);
        p.teleport(camL);
        cam = w.spawn(camL, ItemDisplay.class, d -> { d.setPersistent(false); d.addScoreboardTag("dobro_npc"); });
        later(3, () -> p.setSpectatorTarget(cam));
        startMusic(Sound.MUSIC_DISC_WARD, 251);
        long at = 30;
        for (Object[] c : CREDITS) {
            at += (int) c[3];
            final Object[] cc = c;
            final boolean last = c == CREDITS[CREDITS.length - 1];
            later(at, () -> spawnCredit((String) cc[0], (float) cc[1], (int) cc[2]));
            if (last) creditsBoom = at + 95;
        }
    }
    private void spawnCredit(String text, float scale, int rgb) {
        Location l = new Location(pl.dobro(), 0.5, Build.CRED_Y - 10, Build.CRED_Z - 6, 0, 0);
        TextDisplay td = pl.dobro().spawn(l, TextDisplay.class, d -> {
            d.setPersistent(false); d.addScoreboardTag("dobro_npc");
            d.text(Component.text(text, TextColor.color(rgb)).decorate(scale >= 2f ? TextDecoration.BOLD : TextDecoration.ITALIC).decoration(TextDecoration.ITALIC, false));
            d.setBillboard(Display.Billboard.FIXED);
            d.setAlignment(TextDisplay.TextAlignment.CENTER);
            d.setLineWidth(260);
            d.setBrightness(new Display.Brightness(15, 15));
            d.setBackgroundColor(org.bukkit.Color.fromARGB(0, 0, 0, 0));
            d.setTeleportDuration(2);
            d.setRotation(0, 0);
            d.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(), new Vector3f(scale, scale, scale), new AxisAngle4f()));
        });
        credits.add(td);
    }
    private void tickCredits() {
        if (cam != null && t > 3 && p.getSpectatorTarget() != cam) p.setSpectatorTarget(cam);
        if (t % 2 == 0) {
            for (int i = credits.size() - 1; i >= 0; i--) {
                TextDisplay d = credits.get(i);
                Location l = d.getLocation();
                if (l.getY() > Build.CRED_Y + 11) { d.remove(); credits.remove(i); continue; }
                l.setY(l.getY() + 0.16);
                d.teleport(l);
            }
        }
        if (creditsBoom > 0 && t == creditsBoom) boom();
    }
    private void boom() {
        busy = true;
        for (TextDisplay d : credits) d.remove();
        credits.clear();
        stopMusic();
        Location c = new Location(pl.dobro(), 0.5, Build.CRED_Y, Build.CRED_Z - 2);
        pl.dobro().spawnParticle(Particle.EXPLOSION_EMITTER, c, 3, 1.5, 1.5, 0.5, 0);
        try { pl.dobro().spawnParticle(Particle.FLASH, c, 2); } catch (Throwable ignored) { }
        p.playSound(p.getLocation(), Sound.ENTITY_GENERIC_EXPLODE, SoundCategory.MASTER, 1f, 0.6f);
        p.playSound(p.getLocation(), Sound.ENTITY_DRAGON_FIREBALL_EXPLODE, SoundCategory.MASTER, 1f, 0.5f);
        long d = words(30, 13, NamedTextColor.WHITE, Sound.BLOCK_NOTE_BLOCK_BASEDRUM, 0.6f, "РЕГИСТРИРУЙСЯ", "В", "ЭЛЕКТРОННОЙ", "ОЧЕРЕДИ");
        later(d + 10, this::banish);
    }
    private void banish() {
        String reason = "Вы слишком долго залипали, назад пути нет";
        int mins = pl.cfg().getInt("credits-ban-minutes", 1);
        Component msg = Component.text("ДОБРО ПОЖАЛОВАТЬ ДОМОЙ\n\n", NamedTextColor.GOLD).decorate(TextDecoration.BOLD)
                .append(Component.text(reason, NamedTextColor.WHITE).decoration(TextDecoration.BOLD, false));
        if (mins > 0) p.ban(reason, java.time.Duration.ofMinutes(mins), "ДОБРО ПОЖАЛОВАТЬ ДОМОЙ", false);
        p.kick(msg);
    }

    // ================================================================ тик
    public void tick() {
        t++; life++;
        if (music != null && life >= musicNext) {
            p.stopSound(music, SoundCategory.RECORDS);
            p.playSound(p, music, SoundCategory.RECORDS, 0.8f, 1f);
            musicNext = life + musicLen;
        }
        switch (stage) {
            case QUEUE -> tickQueue();
            case FALL -> tickFall();
            case FLYOVER -> tickFlyover();
            case PRISON -> tickPrison();
            case VERDICT -> { }
            case PVZ_SEARCH, PVZ_FOUND, PVZ_UNPACK, PVZ_FIRED -> tickPvz();
            case TOILETS -> tickToilets();
            case RUN -> tickRun();
            case GYM -> tickGym();
            case REPORT -> { }
            case PEE -> tickPee();
            case CREDITS -> tickCredits();
        }
    }

    public String info() {
        return p.getName() + ": " + stage + " t=" + t + (target != null ? " target=" + target.getBlockX() + "," + target.getBlockY() + "," + target.getBlockZ() : "")
                + " cell=" + cell + " slot=" + slot + " layer=" + layer + " rating=" + fmt(rating) + " loops=" + loops;
    }
}
