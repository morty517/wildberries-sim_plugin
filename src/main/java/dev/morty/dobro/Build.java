package dev.morty.dobro;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.MultipleFacing;
import org.bukkit.entity.Display;
import org.bukkit.entity.TextDisplay;
import org.bukkit.entity.Villager;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;

/** Постройки кодом: очередь, унитаз, тюрьма. Плюс NPC и таблички. */
public final class Build {
    private final DobroPlugin pl;
    private final World w;

    // ---- геометрия ----
    public static final int QY = 99;                 // пол зала очереди
    public static final double QUEUE_SPOT_X = 4.5;   // где стоит игрок
    public static final int TX = 0, TZ = 300;        // центр унитаза
    public static final int PZ = 600, PY = 63;       // тюрьма: z фасада камер, пол
    public static final int CELLS = 4;
    // ---- v2 ----
    public static final int TZ0 = 900;               // фасад камер-туалетов
    public static final int TOILET_CELLS_MAX = 40;
    public static int toiletOx(int i) { return i * 8; }
    public static final int GYM_Z0 = 962, GYM_Z1 = 979, HORSE_Z = 971, HORSE_X0 = 154, HORSE_X1 = 156;
    public static final int CRED_Z = -300, CRED_Y = 180;

    public static int cellX(int i) { return -16 + i * 10; }

    public final List<Villager> queueVillagers = new ArrayList<>();
    public Villager windowClerk;
    public final Villager[] cellClerks = new Villager[CELLS];
    public final Villager[] citizensB = new Villager[CELLS];

    public Build(DobroPlugin pl, World w) { this.pl = pl; this.w = w; }

    // ---------------- утилиты ----------------
    private void set(int x, int y, int z, Material m) { w.getBlockAt(x, y, z).setType(m, false); }
    private void set(int x, int y, int z, BlockData d) { w.getBlockAt(x, y, z).setBlockData(d, false); }
    private void set(int x, int y, int z, String data) { set(x, y, z, Bukkit.createBlockData(data)); }
    private void fill(int x1, int y1, int z1, int x2, int y2, int z2, Material m) {
        for (int x = Math.min(x1, x2); x <= Math.max(x1, x2); x++)
            for (int y = Math.min(y1, y2); y <= Math.max(y1, y2); y++)
                for (int z = Math.min(z1, z2); z <= Math.max(z1, z2); z++) set(x, y, z, m);
    }
    private static boolean inEll(double dx, double dz, double rx, double rz) {
        return (dx * dx) / (rx * rx) + (dz * dz) / (rz * rz) <= 1.0;
    }

    public void buildAll() {
        long t0 = System.currentTimeMillis();
        buildQueue();
        buildToilet();
        buildPrison();
        buildPart2();
        pl.getLogger().info("Постройки готовы за " + (System.currentTimeMillis() - t0) + " мс");
    }

    // ================= ОЧЕРЕДЬ =================
    private void buildQueue() {
        fill(-4, QY, -4, 44, QY + 6, 4, Material.WHITE_CONCRETE);
        fill(-3, QY + 1, -3, 43, QY + 5, 3, Material.AIR);
        fill(-3, QY, -3, 43, QY, 3, Material.BROWN_TERRACOTTA);              // линолеум
        for (int x = -3; x <= 43; x++) for (int y = QY + 1; y <= QY + 2; y++) {  // совковая краска
            set(x, y, -4, Material.LIGHT_BLUE_TERRACOTTA);
            set(x, y, 4, Material.LIGHT_BLUE_TERRACOTTA);
        }
        for (int z = -3; z <= 3; z++) for (int y = QY + 1; y <= QY + 2; y++) {
            set(-4, y, z, Material.LIGHT_BLUE_TERRACOTTA);
            set(44, y, z, Material.LIGHT_BLUE_TERRACOTTA);
        }
        for (int x = -1; x <= 43; x += 5) set(x, QY + 6, 0, Material.SEA_LANTERN);
        // стена с окошком
        fill(39, QY + 1, -3, 39, QY + 5, 3, Material.WHITE_CONCRETE);
        fill(39, QY + 1, -3, 39, QY + 2, 3, Material.LIGHT_BLUE_TERRACOTTA);
        set(39, QY + 2, 0, Material.AIR);                                      // окошко 1x1
        set(38, QY + 1, 0, "minecraft:spruce_slab[type=top]");                // полочка под окошком
        fill(40, QY + 1, -3, 43, QY + 5, 3, Material.AIR);
        fill(40, QY, -3, 43, QY, 3, Material.SPRUCE_PLANKS);
        set(42, QY + 1, -2, "minecraft:spruce_stairs[facing=east]");          // стул вахтёрши
        // лавочки сзади
        for (int x = -3; x <= 2; x++) {
            set(x, QY + 1, -3, "minecraft:oak_stairs[facing=north]");
            set(x, QY + 1, 3, "minecraft:oak_stairs[facing=south]");
        }
        set(-3, QY + 1, 0, Material.POTTED_FERN);
        set(37, QY + 1, -3, Material.POTTED_DEAD_BUSH);
        set(37, QY + 1, 3, Material.POTTED_DEAD_BUSH);
    }

    // ================= УНИТАЗ =================
    private double bowlRx(int y) { return 6.5 + (y - 68) * 0.6; }

    private void buildToilet() {
        final int cx = TX, cz = TZ;
        // кафельный пол ванной
        for (int x = cx - 34; x <= cx + 34; x++) for (int z = cz - 30; z <= cz + 36; z++) {
            boolean dark = (Math.floorDiv(x, 3) + Math.floorDiv(z, 3)) % 2 == 0;
            set(x, 59, z, dark ? Material.LIGHT_GRAY_CONCRETE : Material.WHITE_CONCRETE);
            for (int y = 60; y <= 112; y++) set(x, y, z, Material.AIR);
        }
        // ножка
        for (int y = 60; y <= 67; y++) {
            double rx = 5.5 - (y < 62 ? -0.8 : 0), rz = rx * 1.35;
            for (int x = cx - 8; x <= cx + 8; x++) for (int z = cz - 11; z <= cz + 11; z++)
                if (inEll(x - cx, z - cz, rx, rz)) set(x, y, z, Material.WHITE_CONCRETE);
        }
        // чаша
        for (int y = 68; y <= 80; y++) {
            double rx = bowlRx(y), rz = rx * 1.3, irx = rx - 2.2, irz = rz - 2.2;
            for (int x = cx - 15; x <= cx + 15; x++) for (int z = cz - 19; z <= cz + 19; z++) {
                double dx = x - cx, dz = z - cz;
                if (!inEll(dx, dz, rx, rz)) continue;
                boolean cav = y >= 71 && inEll(dx, dz, irx, irz);
                Material m;
                if (!cav) m = Material.WHITE_CONCRETE;
                else if (y == 71) m = Material.MUD;
                else if (y <= 77) m = Material.WATER;
                else m = Material.AIR;
                set(x, y, z, m);
            }
        }
        // сиденье (обод)
        {
            double rx = bowlRx(80) + 0.9, rz = bowlRx(80) * 1.3 + 0.9, irx = bowlRx(80) - 2.6, irz = bowlRx(80) * 1.3 - 2.6;
            for (int x = cx - 16; x <= cx + 16; x++) for (int z = cz - 20; z <= cz + 20; z++) {
                double dx = x - cx, dz = z - cz;
                if (inEll(dx, dz, rx, rz) && !inEll(dx, dz, irx, irz)) set(x, 81, z, Material.QUARTZ_BLOCK);
            }
        }
        // ну и само... произведение искусства 💩 (спиралька)
        final int px = cx, pz = cz - 4;
        double[] r = {4.3, 4.1, 3.9, 3.5, 3.9, 3.5, 3.0, 3.2, 2.6, 2.0, 2.1, 1.4, 0.8, 0.45};
        for (int i = 0; i < r.length; i++) {
            int y = 72 + i;
            for (int x = px - 5; x <= px + 5; x++) for (int z = pz - 5; z <= pz + 5; z++) {
                double dx = x - px, dz = z - pz;
                if (dx * dx + dz * dz > r[i] * r[i] + 0.3) continue;
                double a = Math.atan2(dz, dx) + y * 0.9;
                double ma = ((a % (2 * Math.PI)) + 2 * Math.PI) % (2 * Math.PI);
                Material m = ma < 1.1 ? Material.BROWN_TERRACOTTA : (ma > 4.6 && ma < 5.0 ? Material.MUD : Material.BROWN_CONCRETE);
                set(x, y, z, m);
            }
        }
        // крышка (поднята, стоит сзади)
        double backZ = cz + bowlRx(80) * 1.3 + 1.5;
        for (int x = cx - 13; x <= cx + 13; x++) for (int y = 81; y <= 110; y++) {
            if (inEll(x - cx, y - 95, 12.5, 15.5) && !inEll(x - cx, y - 95, 10, 13)) {
                set(x, y, (int) Math.round(backZ), Material.QUARTZ_BLOCK);
            } else if (inEll(x - cx, y - 95, 12.5, 15.5)) {
                set(x, y, (int) Math.round(backZ) + 1, Material.WHITE_CONCRETE);
            }
        }
        // бачок
        int tz0 = (int) Math.round(backZ) + 2;
        fill(cx - 12, 68, tz0, cx + 12, 104, tz0 + 7, Material.WHITE_CONCRETE);
        fill(cx - 13, 105, tz0 - 1, cx + 13, 105, tz0 + 8, Material.QUARTZ_BLOCK);
        fill(cx - 2, 106, tz0 + 2, cx + 2, 106, tz0 + 4, Material.LIGHT_GRAY_CONCRETE); // кнопка смыва
        fill(cx - 3, 60, tz0, cx + 3, 67, tz0 + 3, Material.LIGHT_GRAY_CONCRETE);      // труба
        // гигантский рулон бумаги
        int rx0 = cx + 24, rz0 = cz + 4;
        for (int y = 60; y <= 71; y++) for (int x = rx0 - 7; x <= rx0 + 7; x++) for (int z = rz0 - 7; z <= rz0 + 7; z++) {
            double d = Math.hypot(x - rx0, z - rz0);
            if (d <= 6.6 && d > 2.8) set(x, y, z, Material.WHITE_WOOL);
            else if (d <= 2.8 && d > 1.9) set(x, y, z, Material.BROWN_TERRACOTTA);
        }
        for (int z = rz0 + 7; z <= rz0 + 22; z++) for (int x = rx0 - 3; x <= rx0 + 3; x++)
            set(x, 60, z, Material.WHITE_CARPET);                                // размотанный хвост
        // вантуз
        int vx = cx - 24, vz = cz - 10;
        for (int y = 60; y <= 64; y++) for (int x = vx - 5; x <= vx + 5; x++) for (int z = vz - 5; z <= vz + 5; z++) {
            double d = Math.hypot(x - vx, z - vz);
            double rr = 4.6 - (y - 60) * 0.85;
            if (d <= rr) set(x, y, z, Material.RED_CONCRETE);
        }
        for (int y = 65; y <= 88; y++) set(vx, y, vz, "minecraft:dark_oak_log[axis=y]");
    }

    // ================= ТЮРЬМА =================
    private void buildPrison() {
        // монолит
        for (int x = -17; x <= 21; x++) for (int y = PY; y <= PY + 5; y++) for (int z = PZ - 7; z <= PZ + 7; z++) {
            long h = Gens.hash(x, y, z);
            int k = (int) Math.floorMod(h, 10L);
            set(x, y, z, k == 0 ? Material.CRACKED_STONE_BRICKS : k == 1 ? Material.MOSSY_STONE_BRICKS : Material.STONE_BRICKS);
        }
        fill(-16, PY + 1, PZ - 6, 20, PY + 4, PZ - 2, Material.AIR);                   // коридор
        fill(-16, PY, PZ - 6, 20, PY, PZ - 2, Material.GRAY_CONCRETE);
        for (int x = -14; x <= 20; x += 5) set(x, PY + 4, PZ - 4, "minecraft:lantern[hanging=true]");
        List<int[]> bars = new ArrayList<>();
        for (int i = 0; i < CELLS; i++) {
            int ox = cellX(i);
            fill(ox, PY + 1, PZ, ox + 6, PY + 4, PZ + 6, Material.AIR);
            fill(ox, PY, PZ, ox + 6, PY, PZ + 6, Material.POLISHED_ANDESITE);
            for (int x = ox; x <= ox + 6; x++) for (int y = PY + 1; y <= PY + 4; y++) {
                if (x == ox + 3 && y == PY + 1) { set(x, y, PZ - 1, Material.SPRUCE_PLANKS); continue; } // стойка
                if (x == ox + 3 && y == PY + 2) { set(x, y, PZ - 1, Material.AIR); continue; }           // окно
                set(x, y, PZ - 1, Material.IRON_BARS);
                bars.add(new int[]{x, y, PZ - 1});
            }
            set(ox + 3, PY + 4, PZ + 3, "minecraft:lantern[hanging=true]");
            set(ox, PY + 1, PZ + 5, "minecraft:red_bed[facing=south,part=foot]");
            set(ox, PY + 1, PZ + 6, "minecraft:red_bed[facing=south,part=head]");
            set(ox + 6, PY + 1, PZ + 6, "minecraft:water_cauldron[level=3]");
            set(ox + 4, PY + 1, PZ - 2, "minecraft:lectern[facing=south]");
        }
        // соединяем решётки как надо
        for (int[] b : bars) {
            Block bl = w.getBlockAt(b[0], b[1], b[2]);
            MultipleFacing mf = (MultipleFacing) bl.getBlockData();
            for (BlockFace f : new BlockFace[]{BlockFace.EAST, BlockFace.WEST, BlockFace.NORTH, BlockFace.SOUTH}) {
                Material n = bl.getRelative(f).getType();
                mf.setFace(f, n == Material.IRON_BARS || n.isOccluding());
            }
            bl.setBlockData(mf, false);
        }
    }


    // ================= V2: ТУАЛЕТЫ, ПОБЕГ, КОЗЁЛ, ТИТРЫ =================
    private void buildPart2() {
        int n = Math.max(1, Math.min(TOILET_CELLS_MAX, pl.cfg().getInt("toilet-cells", 20)));
        int x1 = toiletOx(n) + 1;
        // монолит блока камер
        for (int x = -1; x <= x1; x++) for (int y = PY; y <= PY + 5; y++) for (int z = TZ0 - 6; z <= TZ0 + 7; z++) {
            int k = (int) Math.floorMod(Gens.hash(x, y, z), 9L);
            set(x, y, z, k == 0 ? Material.CRACKED_STONE_BRICKS : Material.STONE_BRICKS);
        }
        fill(0, PY + 1, TZ0 - 5, x1 - 1, PY + 4, TZ0 - 1, Material.AIR);              // коридор
        fill(0, PY, TZ0 - 5, x1 - 1, PY, TZ0 - 1, Material.POLISHED_ANDESITE);
        for (int x = 2; x < x1; x += 6) set(x, PY + 4, TZ0 - 3, "minecraft:lantern[hanging=true]");
        List<int[]> bars = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            int ox = toiletOx(i);
            fill(ox + 1, PY + 1, TZ0 + 1, ox + 6, PY + 4, TZ0 + 6, Material.AIR);
            fill(ox + 1, PY, TZ0 + 1, ox + 6, PY, TZ0 + 6, i % 2 == 0 ? Material.WHITE_TERRACOTTA : Material.LIGHT_GRAY_TERRACOTTA);
            for (int x = ox + 1; x <= ox + 6; x++) for (int y = PY + 1; y <= PY + 4; y++) { set(x, y, TZ0, Material.IRON_BARS); bars.add(new int[]{x, y, TZ0}); }
            // унитаз: котёл + бачок
            set(ox + 4, PY + 1, TZ0 + 5, "minecraft:water_cauldron[level=1]");
            set(ox + 4, PY + 1, TZ0 + 6, Material.QUARTZ_BLOCK);
            set(ox + 4, PY + 2, TZ0 + 6, Material.QUARTZ_BLOCK);
            set(ox + 4, PY + 3, TZ0 + 6, "minecraft:stone_button[face=floor]");
            set(ox + 1, PY + 1, TZ0 + 6, "minecraft:white_bed[facing=south,part=head]");
            set(ox + 1, PY + 1, TZ0 + 5, "minecraft:white_bed[facing=south,part=foot]");
            set(ox + 3, PY + 4, TZ0 + 3, "minecraft:lantern[hanging=true]");
        }
        for (int[] b : bars) {
            Block bl = w.getBlockAt(b[0], b[1], b[2]);
            MultipleFacing mf = (MultipleFacing) bl.getBlockData();
            for (BlockFace f : new BlockFace[]{BlockFace.EAST, BlockFace.WEST}) {
                Material m = bl.getRelative(f).getType();
                mf.setFace(f, m == Material.IRON_BARS || m.isOccluding());
            }
            bl.setBlockData(mf, false);
        }
        // коридор побега: от последней камеры на юг
        int ex = HORSE_X0; // игрока телепортирует в начало коридора, к камерам он не привязан
        for (int x = ex - 2; x <= ex + 4; x++) for (int y = PY; y <= PY + 5; y++) for (int z = TZ0 + 7; z <= GYM_Z0; z++)
            set(x, y, z, Material.STONE_BRICKS);
        fill(ex, PY + 1, TZ0 + 8, ex + 2, PY + 3, GYM_Z0, Material.AIR);
        fill(ex, PY, TZ0 + 8, ex + 2, PY, GYM_Z0, Material.GRAY_CONCRETE);
        for (int z = TZ0 + 10; z < GYM_Z0; z += 5) set(ex + 1, PY + 4, z, "minecraft:redstone_lamp[lit=true]");
        // спортзал
        int gx0 = HORSE_X0 - 9, gx1 = HORSE_X1 + 9;
        for (int x = gx0 - 1; x <= gx1 + 1; x++) for (int y = PY; y <= PY + 8; y++) for (int z = GYM_Z0 - 1; z <= GYM_Z1 + 1; z++)
            set(x, y, z, Material.WHITE_TERRACOTTA);
        fill(gx0, PY + 1, GYM_Z0, gx1, PY + 7, GYM_Z1, Material.AIR);
        fill(gx0, PY, GYM_Z0, gx1, PY, GYM_Z1, Material.OAK_PLANKS);
        for (int x = gx0 + 2; x <= gx1 - 2; x += 5) for (int z = GYM_Z0 + 2; z <= GYM_Z1 - 2; z += 5) set(x, PY + 8, z, Material.SEA_LANTERN);
        for (int x = gx0; x <= gx1; x++) { set(x, PY + 1, GYM_Z0 - 1, Material.LIGHT_BLUE_TERRACOTTA); set(x, PY + 1, GYM_Z1 + 1, Material.LIGHT_BLUE_TERRACOTTA); } // полоска в стене
        fill(ex, PY + 1, GYM_Z0 - 1, ex + 2, PY + 3, GYM_Z0 - 1, Material.AIR);    // вход из коридора
        // козёл (гимнастический) + маты
        for (int x = HORSE_X0; x <= HORSE_X1; x++) set(x, PY + 1, HORSE_Z, Material.BROWN_WOOL);
        for (int x = HORSE_X0 - 1; x <= HORSE_X1 + 1; x++) for (int z = HORSE_Z - 3; z <= HORSE_Z + 3; z++)
            if (z != HORSE_Z) set(x, PY + 1, z, Material.BLUE_CARPET);
        // зал титров: чёрная коробка
        int cz = CRED_Z;
        for (int x = -16; x <= 16; x++) for (int y = CRED_Y - 16; y <= CRED_Y + 16; y++) for (int z = cz - 14; z <= cz + 10; z++) {
            boolean shell = x == -16 || x == 16 || y == CRED_Y - 16 || y == CRED_Y + 16 || z == cz - 14 || z == cz + 10;
            set(x, y, z, shell ? Material.BLACK_CONCRETE : Material.AIR);
        }
    }

    /** Туалет рядом со служебкой ПВЗ (строится поверх стеллажей склада). */
    public static void buildWc(World s) {
        java.util.function.BiConsumer<int[], Object> put = (c, m) -> {
            Block b = s.getBlockAt(c[0], c[1], c[2]);
            if (m instanceof Material mm) b.setType(mm, false); else b.setBlockData((BlockData) m, false);
        };
        int fy = Gens.FLOOR;
        for (int x = 9; x <= 15; x++) for (int z = 0; z <= 8; z++) for (int y = fy + 1; y < Gens.CEIL; y++) {
            boolean wall = x == 15 || z == 0 || z == 8;
            put.accept(new int[]{x, y, z}, wall ? (y == fy + 3 ? Material.BLUE_CONCRETE : Material.WHITE_CONCRETE) : Material.AIR);
        }
        for (int x = 9; x <= 14; x++) for (int z = 1; z <= 7; z++) put.accept(new int[]{x, fy, z}, ((x + z) % 2 == 0) ? Material.WHITE_CONCRETE : Material.LIGHT_BLUE_CONCRETE);
        for (int x = 9; x <= 14; x++) for (int z = 1; z <= 7; z++) put.accept(new int[]{x, Gens.CEIL, z}, Material.WHITE_CONCRETE);
        put.accept(new int[]{12, Gens.CEIL, 4}, Material.SEA_LANTERN);
        // проём из служебки (стена ПВЗ x=8)
        for (int z = 3; z <= 4; z++) for (int y = fy + 1; y <= fy + 2; y++) put.accept(new int[]{8, y, z}, Material.AIR);
        for (int z = 3; z <= 4; z++) for (int y = fy + 1; y <= fy + 3; y++) put.accept(new int[]{7, y, z}, Material.AIR); // бочки служебки у проёма
        put.accept(new int[]{13, fy + 1, 4}, Bukkit.createBlockData("minecraft:water_cauldron[level=2]"));
        put.accept(new int[]{14, fy + 1, 4}, Material.QUARTZ_BLOCK);
        put.accept(new int[]{14, fy + 2, 4}, Material.QUARTZ_BLOCK);
        put.accept(new int[]{14, fy + 3, 4}, Bukkit.createBlockData("minecraft:stone_button[face=floor]"));
    }

    // ================= NPC и таблички =================
    public void spawnNpcs() {
        // очередь
        for (int i = 0; i < 15; i++) {
            Location l = new Location(w, 8.5 + i * 2, QY + 1, 0.5, -90, 0);
            queueVillagers.add(npc(l, i % 3 == 0 ? Villager.Profession.NONE : (i % 3 == 1 ? Villager.Profession.FARMER : Villager.Profession.FISHERMAN),
                    i % 4 == 0 ? Villager.Type.SNOW : Villager.Type.PLAINS, null));
        }
        windowClerk = npc(new Location(w, 40.5, QY + 1, 0.5, 90, 0), Villager.Profession.LIBRARIAN, Villager.Type.TAIGA, null);
        text(new Location(w, 38.94, QY + 3.4, 0.5), 90, 1.0f,
                Component.text("ОКНО №1\n", NamedTextColor.WHITE).decorate(TextDecoration.BOLD)
                        .append(Component.text("ПРИЁМ ГРАЖДАН\n", NamedTextColor.WHITE))
                        .append(Component.text("Обед: 11:00 – 16:00", NamedTextColor.RED)));
        text(new Location(w, 20.5, QY + 3.2, -2.94), 0, 1.0f,
                Component.text("СОБЛЮДАЙТЕ ОЧЕРЕДЬ\n", NamedTextColor.DARK_RED).decorate(TextDecoration.BOLD)
                        .append(Component.text("Электронная очередь временно не работает (с 2009 года)", NamedTextColor.BLACK)));
        text(new Location(w, 20.5, QY + 3.2, 3.94), 180, 1.0f,
                Component.text("НЕ ШУМЕТЬ. НЕ ДЫШАТЬ ГРОМКО.\n", NamedTextColor.DARK_RED).decorate(TextDecoration.BOLD)
                        .append(Component.text("Жалобы принимаются в окне №1", NamedTextColor.BLACK)));
        // небо над унитазом
        TextDisplay sky = w.spawn(new Location(w, TX + 0.5, 128, TZ + 0.5), TextDisplay.class, t -> {
            t.setPersistent(false);
            t.text(Component.text("ДОБРО ПОЖАЛОВАТЬ ДОМОЙ", NamedTextColor.GOLD).decorate(TextDecoration.BOLD));
            t.setBillboard(Display.Billboard.CENTER);
            t.setViewRange(8f);
            t.setShadowed(true);
            t.setBackgroundColor(Color.fromARGB(0, 0, 0, 0));
            t.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(), new Vector3f(12f, 12f, 12f), new AxisAngle4f()));
            t.addScoreboardTag("dobro_npc");
        });
        int tn = Math.max(1, Math.min(TOILET_CELLS_MAX, pl.cfg().getInt("toilet-cells", 20)));
        text(new Location(w, toiletOx(tn) + 0.94, PY + 2.6, TZ0 - 2.5), 90, 1.0f,
                Component.text("КАМЕРЫ " + (tn + 1) + " — 30 000 000\n", NamedTextColor.DARK_RED).decorate(TextDecoration.BOLD)
                        .append(Component.text("(уборка по графику: вечно)", NamedTextColor.BLACK)));
        text(new Location(w, 0.06, PY + 2.6, TZ0 - 2.5), -90, 1.0f,
                Component.text("БЛОК «Ч»\n", NamedTextColor.DARK_RED).decorate(TextDecoration.BOLD)
                        .append(Component.text("чистота — залог свободы (нет)", NamedTextColor.BLACK)));
        // тюрьма
        for (int i = 0; i < CELLS; i++) {
            int ox = cellX(i);
            cellClerks[i] = npc(new Location(w, ox + 3.5, PY + 1, PZ - 1.5, 0, 0), Villager.Profession.CLERIC, Villager.Type.SWAMP,
                    Component.text("Вахтёр-судья\n", NamedTextColor.YELLOW).append(Component.text("ПРИЁМ ОПРАВДАНИЙ", NamedTextColor.GRAY)));
            citizensB[i] = npc(citizenHome(i), Villager.Profession.NONE, Villager.Type.PLAINS,
                    Component.text("Гражданин Б\n", NamedTextColor.WHITE).append(Component.text("ПОТЕРПЕВШИЙ", NamedTextColor.RED).decorate(TextDecoration.BOLD)));
            text(new Location(w, ox + 3.5, PY + 2.6, PZ + 6.94), 180, 0.55f,
                    Component.text("ПРАВИЛА КАМЕРЫ\n", NamedTextColor.WHITE).decorate(TextDecoration.BOLD)
                            .append(Component.text("1. Не дышать чужим воздухом\n2. Оправдания — в окно\n3. Окно не работает\n4. См. пункт 3", NamedTextColor.GRAY)));
        }
    }

    public Location citizenHome(int i) { return new Location(w, cellX(i) + 5.5, PY + 1, PZ + 1.5, 90, 0); }
    public Location cellSpawn(int i) { return new Location(w, cellX(i) + 3.5, PY + 1, PZ + 4.5, 180, 0); }
    public boolean inCell(int i, Location l) {
        int ox = cellX(i);
        return l.getX() >= ox && l.getX() < ox + 7 && l.getZ() >= PZ && l.getZ() < PZ + 7 && l.getY() < PY + 6;
    }
    public Location queueSpot() { return new Location(w, QUEUE_SPOT_X, QY + 1, 0.5, -90, 0); }
    public Location dropSpot() { return new Location(w, TX + 5.5, 250, TZ + 5.5, 0, 75); }
    public Location toiletLook() { return new Location(w, TX + 0.5, 76, TZ + 0.5); }

    public Villager npc(Location l, Villager.Profession prof, Villager.Type type, Component label) {
        Villager v = w.spawn(l, Villager.class, vv -> {
            vv.setAI(false);
            vv.setInvulnerable(true);
            vv.setPersistent(false);
            vv.setRemoveWhenFarAway(false);
            vv.setVillagerType(type);
            vv.setProfession(prof);
            vv.setVillagerLevel(5);
            vv.addScoreboardTag("dobro_npc");
            vv.setRotation(l.getYaw(), l.getPitch());
        });
        if (label != null) {
            TextDisplay td = l.getWorld().spawn(l, TextDisplay.class, t -> {
                t.setPersistent(false);
                t.text(label);
                t.setBillboard(Display.Billboard.CENTER);
                t.setAlignment(TextDisplay.TextAlignment.CENTER);
                t.setTransformation(new Transformation(new Vector3f(0, 0.25f, 0), new AxisAngle4f(), new Vector3f(0.8f, 0.8f, 0.8f), new AxisAngle4f()));
                t.addScoreboardTag("dobro_npc");
            });
            v.addPassenger(td);
        }
        return v;
    }

    public TextDisplay text(Location l, float yaw, float scale, Component c) {
        l.setYaw(yaw);
        return l.getWorld().spawn(l, TextDisplay.class, t -> {
            t.setPersistent(false);
            t.text(c);
            t.setBillboard(Display.Billboard.FIXED);
            t.setAlignment(TextDisplay.TextAlignment.CENTER);
            t.setLineWidth(220);
            t.setBackgroundColor(Color.fromARGB(150, 255, 255, 255));
            t.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(), new Vector3f(scale, scale, scale), new AxisAngle4f()));
            t.setRotation(yaw, 0);
            t.addScoreboardTag("dobro_npc");
        });
    }

    /** Держим чанки с постройками загруженными, чтобы NPC (не сохраняются на диск) не исчезали. */
    public void ticketChunks() {
        for (int cx = -1; cx <= 2; cx++) for (int cz = -1; cz <= 0; cz++) w.addPluginChunkTicket(cx, cz, pl);
        for (int cx = -3; cx <= 2; cx++) for (int cz = 16; cz <= 21; cz++) w.addPluginChunkTicket(cx, cz, pl);
        for (int cx = -2; cx <= 1; cx++) for (int cz = 36; cz <= 38; cz++) w.addPluginChunkTicket(cx, cz, pl);
    }
}
