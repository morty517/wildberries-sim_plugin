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
import org.bukkit.block.Container;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Directional;
import org.bukkit.block.structure.Mirror;
import org.bukkit.block.structure.StructureRotation;
import org.bukkit.entity.Display;
import org.bukkit.entity.TextDisplay;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.structure.Structure;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Геометрия и постройка мини-игры ПВЗ.
 * Структура Морти (pvz.nbt) ставится углом в (0, 64, 0); пол на y=64, стоят на y=65, потолок y=70.
 * Склад за стеной z=23 генерится кодом, ограниченного размера.
 */
public final class PvzBuild {
    public static final int OY = 64;            // пол
    public static final int Y = OY + 1;         // где стоят
    public static final int CEIL = OY + 6;
    public static final int WALL_Z = 23;        // стена служебка/склад, дверь x=8..9
    public static final int ROW_Z0 = 26;        // первая линия стеллажей
    public static final int LEVELS = 5;
    public static final String LETTERS = "АБВГДЕЖЗИКЛМНОПРСТУФХЦЧШЩЭЮЯ";

    public final int rows, sMin, sMax;          // двойных рядов; секции по 6 колонок
    public final int xMin, xMax, zMax;          // внутренность склада
    public final int dockZ;                     // центр рампы на восточной стене

    // ---- новый ПВЗ (pickup_point от друга Морти) ----
    // Структура ставится повёрнутой на 180°: локальный блок (bx,bz) -> мир (PX - bx, PZ - bz).
    // Дверь под баннерами (локально 9,8) смотрит на склад (мир 9,23), вход с улицы (локально 9,16) -> мир (9,15).
    public static final int PX = 18, PZ = 31;
    public static double wx(double lx) { return PX + 1 - lx; }   // для непрерывных координат
    public static double wz(double lz) { return PZ + 1 - lz; }
    public static final int[] DOOR_STREET = {9, OY + 1, 15}, DOOR_WAREHOUSE = {9, OY + 1, 23};
    public static final double[] STREET = {9.5, 8.5};
    // места у Г-образной стойки: {x, z, yaw} (порядок открытия прокачкой)
    public static final double[][] SLOTS = {
            {wx(7.5), wz(13.3), 0}, {wx(8.5), wz(13.3), 0}, {wx(6.5), wz(13.3), 0},
            {wx(9.5), wz(13.3), 0}, {wx(5.5), wz(13.3), 0}, {wx(3.7), wz(10.5), 90},
            {15.3, 22.5, 90}, {15.3, 20.5, 90}, {14.5, 19.3, 45}, {8.5, 18.9, -30}};
    // откуда помощник отдаёт заказ на каждое место
    public static final double[][] STAFF = {
            {wx(7.5), wz(10.5)}, {wx(8.5), wz(10.5)}, {wx(7.5), wz(10.5)},
            {wx(9.5), wz(10.5)}, {wx(7.5), wz(10.5)}, {wx(6.5), wz(9.5)},
            {wx(6.5), wz(9.5)}, {wx(6.5), wz(9.5)}, {wx(7.5), wz(10.5)}, {9.5, 21.5}};
    public static final double[][] UNPACK = {{wx(2.5), wz(10.5)}, {wx(2.5), wz(11.5)}};    // стол "можешь проверить здесь"
    public static final double[][] CABINS = {{wx(1.6), wz(14.5)}, {wx(2.6), wz(14.5)}, {wx(3.6), wz(14.5)}}; // между дверьми
    public static final double[][] CABIN_FRONT = {{wx(1.5), wz(13.5)}, {wx(2.5), wz(13.5)}, {wx(3.5), wz(13.5)}};
    public static final double[][] QUEUE = {
            {wx(9.5), wz(14.5)}, {wx(8.5), wz(14.5)}, {wx(7.5), wz(14.5)}, {wx(6.5), wz(14.5)}, {wx(5.5), wz(14.5)},
            {wx(9.5), wz(15.5)}, {wx(8.5), wz(15.5)}, {wx(10.5), wz(15.5)},
            {9.5, 13.5}, {9.5, 12.5}, {10.5, 12.5}, {8.5, 12.5}, {9.5, 11.5}, {10.5, 11.5}, {8.5, 11.5}, {9.5, 10.5}};
    public static final double[] SPAWN = {wx(8.5), wz(9.5)};
    public static final double[][] HELPER_IDLE = {{wx(9.5), wz(9.5)}, {wx(8.5), wz(10.5)}};
    public static final double[] BOARD = {wx(9.0), wz(11.5)};
    public static final int[] RETURN_CHEST = {PX - 10, OY + 1, PZ - 9};   // угол перед входом на склад
    // что ломает злой клиент (локальные блоки структуры)
    public static final int[][] COUNTER_L = {{5, 1, 9}, {5, 1, 10}, {5, 1, 11}, {6, 1, 11}, {7, 1, 11}, {8, 1, 11}, {9, 1, 11}};
    public static final int[][] TABLE_L = {{1, 1, 9}, {1, 1, 10}, {1, 1, 11}, {1, 1, 12}};
    public static final int[][] CABIN_L = {{1, 1, 14}, {2, 1, 14}, {3, 1, 14}, {4, 1, 14}, {1, 2, 14}, {2, 2, 14}, {3, 2, 14}, {4, 2, 14},
            {1, 2, 13}, {2, 2, 13}, {3, 2, 13}};
    // ---- через дорогу: казино и алкомаркет ----
    public static final int CX0 = 0, CX1 = 16, CZ0 = -14, CZ1 = 1;           // наружные стены казино
    public static final int MX0 = 16, MX1 = 25, MZ0 = -7;                    // алкомаркет, западная стена общая с казино
    public static final int BX0 = -10, BX1 = 0, BZ0 = -7;                    // банк, восточная стена общая с казино
    public static final int[] MACHINE_Z = {-2, -5, -8, -11};
    public static final int TX0 = 5, TX1 = 11, TZ0 = -9, TZ1 = -7;           // стол рулетки
    public static final int[] CASH = {10, OY + 1, 20};                       // касса под стойкой, крышкой к персоналу
    public static final double[] CASH_SPOT = {10.5, 21.5};
    public Block cash() { return w.getBlockAt(CASH[0], CASH[1], CASH[2]); }
    public boolean isCash(Block bl) { return bl.getWorld().equals(w) && bl.getX() == CASH[0] && bl.getY() == CASH[1] && bl.getZ() == CASH[2]; }
    public static boolean isRouletteTable(Block bl) { return bl.getY() == Y && bl.getX() >= TX0 && bl.getX() <= TX1 && bl.getZ() >= TZ0 && bl.getZ() <= TZ1; }
    /** Банк к западу от казино и кусок улицы перед ним. Соседей не трогает. */
    public void buildBank() {
        fill(BX0 - 1, OY - 1, BZ0 - 1, BX1 - 1, CEIL + 4, 2, Material.AIR);
        for (int x = BX0 - 1; x <= -2; x++) {
            for (int z = 3; z <= 12; z++) if (w.getBlockAt(x, OY, z).getType().isAir()) set(x, OY, z, z == 8 && Math.floorMod(x, 3) == 0 ? Material.WHITE_CONCRETE : Material.GRAY_CONCRETE);
            for (int z = 13; z <= 14; z++) if (w.getBlockAt(x, OY, z).getType().isAir()) set(x, OY, z, Material.SMOOTH_STONE);
        }
        for (int x = BX0 - 1; x <= -1; x++) set(x, OY, 2, Material.SMOOTH_STONE);
        fill(BX0, OY, BZ0, BX1 - 1, CEIL, CZ1, Material.SMOOTH_QUARTZ);
        fill(BX0 + 1, Y, BZ0 + 1, BX1 - 1, CEIL - 1, CZ1 - 1, Material.AIR);
        for (int x = BX0 + 1; x < BX1; x++) for (int z = BZ0 + 1; z < CZ1; z++) {
            set(x, OY, z, ((x + z) & 1) == 0 ? Material.GREEN_CONCRETE : Material.SMOOTH_STONE);
            if (Math.floorMod(x, 4) == 2 && Math.floorMod(z, 3) == 1) set(x, CEIL, z, Material.SEA_LANTERN);
        }
        for (int x : new int[]{BX0, -7, -4, -1}) fill(x, OY, CZ1, x, CEIL, CZ1, Material.QUARTZ_PILLAR);
        fill(-6, Y, CZ1, -5, Y + 2, CZ1, Material.AIR);
        fill(-9, Y + 1, CZ1, -8, Y + 2, CZ1, Material.GREEN_STAINED_GLASS);
        fill(BX0 + 1, Y, BZ0 + 4, BX1 - 1, Y, BZ0 + 4, Material.CHISELED_QUARTZ_BLOCK);
    }
    /** Казино, алкомаркет и нормальная улица между ними и ПВЗ. Сам ПВЗ и склад не трогает. */
    public void buildAnnex() {
        fill(-2, OY - 1, -17, 28, CEIL + 4, 2, Material.AIR);
        // улица: дорога, тротуары, зебра
        for (int x = -1; x <= 26; x++) {
            for (int z = 3; z <= 12; z++) set(x, OY, z, z == 8 && Math.floorMod(x, 3) == 0 ? Material.WHITE_CONCRETE : Material.GRAY_CONCRETE);
            for (int z = 13; z <= 14; z++) if (w.getBlockAt(x, OY, z).getType().isAir()) set(x, OY, z, Material.SMOOTH_STONE);
            set(x, OY, 2, Material.SMOOTH_STONE);
        }
        for (int z = 3; z <= 12; z++) for (int x = 7; x <= 11; x++) set(x, OY, z, z % 2 == 0 ? Material.WHITE_CONCRETE : Material.GRAY_CONCRETE);
        // казино
        fill(CX0, OY, CZ0, CX1, CEIL, CZ1, Material.BLACK_CONCRETE);
        fill(CX0 + 1, Y, CZ0 + 1, CX1 - 1, CEIL - 1, CZ1 - 1, Material.AIR);
        fill(CX0, Y, CZ0, CX0, CEIL - 1, CZ1 - 1, Material.RED_TERRACOTTA);                  // стены внутри бордовые, чтобы колёса не терялись
        fill(CX1, Y, CZ0, CX1, CEIL - 1, CZ1 - 1, Material.RED_TERRACOTTA);
        fill(CX0, Y, CZ0, CX1, CEIL - 1, CZ0, Material.RED_TERRACOTTA);
        for (int x = CX0 + 1; x < CX1; x++) for (int z = CZ0 + 1; z < CZ1; z++) {
            set(x, OY, z, ((x + z) & 1) == 0 ? Material.PURPLE_CONCRETE : Material.CRIMSON_PLANKS);
            if (Math.floorMod(x, 4) == 0 && Math.floorMod(z, 4) == 2) set(x, CEIL, z, Material.SEA_LANTERN);
        }
        fill(7, OY, TZ1 + 1, 9, OY, CZ1, Material.RED_WOOL);                                  // дорожка от входа к рулетке
        fill(CX0, CEIL, CZ1, CX1, CEIL, CZ1, Material.GOLD_BLOCK);
        for (int x : new int[]{CX0, 6, 10, CX1}) fill(x, OY, CZ1, x, CEIL, CZ1, Material.GOLD_BLOCK);
        fill(6, Y + 3, CZ1, 10, Y + 3, CZ1, Material.GOLD_BLOCK);
        fill(7, Y, CZ1, 9, Y + 2, CZ1, Material.AIR);
        fill(2, Y + 1, CZ1, 4, Y + 2, CZ1, Material.MAGENTA_STAINED_GLASS);
        fill(12, Y + 1, CZ1, 14, Y + 2, CZ1, Material.MAGENTA_STAINED_GLASS);
        fill(CX0 + 1, CEIL - 1, CZ0 + 1, CX1 - 1, CEIL - 1, CZ0 + 1, Material.GOLD_BLOCK);
        fill(TX0, Y, TZ0, TX1, Y, TZ1, Material.GREEN_WOOL);
        // алкомаркет
        fill(MX0 + 1, OY, MZ0, MX1, CEIL - 1, CZ1, Material.BRICKS);
        fill(MX0 + 1, Y, MZ0 + 1, MX1 - 1, CEIL - 2, CZ1 - 1, Material.AIR);
        for (int x = MX0 + 1; x < MX1; x++) for (int z = MZ0 + 1; z < CZ1; z++) {
            set(x, OY, z, ((x + z) & 1) == 0 ? Material.WHITE_CONCRETE : Material.LIGHT_GRAY_CONCRETE);
            if (Math.floorMod(x, 4) == 2 && Math.floorMod(z, 3) == 1) set(x, CEIL - 1, z, Material.SEA_LANTERN);
        }
        fill(20, Y, CZ1, 21, Y + 1, CZ1, Material.AIR);
        fill(18, Y + 1, CZ1, 18, Y + 1, CZ1, Material.GLASS); fill(23, Y + 1, CZ1, 23, Y + 1, CZ1, Material.GLASS);
        fill(MX0 + 1, Y, MZ0 + 1, MX1 - 1, Y, MZ0 + 1, Material.SPRUCE_PLANKS);
        BlockData shelf = Bukkit.createBlockData("minecraft:spruce_trapdoor[half=bottom,open=false,facing=south]");
        for (int x = MX0 + 1; x < MX1; x++) set(x, Y + 2, MZ0 + 1, shelf);
        fill(MX0 + 1, Y, MZ0 + 4, MX1 - 1, Y, MZ0 + 4, Material.SPRUCE_PLANKS);
    }
    /** Всё, что можно затопить на высоте y: ПВЗ, склад, туалет. */
    public List<Block> floodLayer(int y) {
        List<Block> out = new ArrayList<>();
        if (y <= OY + 4) for (int x = 8; x <= 17; x++) for (int z = 16; z <= 22; z++) out.add(w.getBlockAt(x, y, z));
        for (int x = xMin; x <= xMax; x++) for (int z = WALL_Z + 1; z <= zMax; z++) out.add(w.getBlockAt(x, y, z));
        for (int x = xMin - 5; x <= xMin - 2; x++) for (int z = WALL_Z + 1; z <= WALL_Z + 4; z++) out.add(w.getBlockAt(x, y, z));
        if (y <= Y + 1) for (int z = WALL_Z + 1; z <= WALL_Z + 2; z++) out.add(w.getBlockAt(xMin - 1, y, z));
        return out;
    }
    /** Центр взрыва: стеллаж рядом с дальней или восточной стеной, чтобы вынесло и её. */
    public Location boomCenter(Random r) {
        for (int i = 0; i < 200; i++) {
            boolean south = r.nextInt(3) > 0;
            int x = south ? xMin + 3 + r.nextInt(xMax - xMin - 5) : xMax - 3 - r.nextInt(2), z = south ? zMax - 2 - r.nextInt(2) : ROW_Z0 + r.nextInt(zMax - ROW_Z0);
            if (isShelf(x, z)) return new Location(w, x + 0.5, Y + 2.5, z + 0.5);
        }
        return new Location(w, xMin + 8.5, Y + 2.5, zMax - 1.5);
    }
    /** Дыра в стене за кабинками: оттуда сразу тротуар. */
    public List<Block> wallHole() {
        List<Block> out = new ArrayList<>();
        for (int y = Y; y <= Y + 2; y++) for (int x = 15; x <= 16; x++) out.add(w.getBlockAt(x, y, 16));
        return out;
    }
    public static final double[] WALL_IN = {16.0, 18.5}, WALL_OUT = {16.0, 13.5};
    public Block local(int[] l) { return w.getBlockAt(PX - l[0], OY + l[1], PZ - l[2]); }

    // туалет пристроен к складу с запада (зависит от ширины склада)
    public double[] upgrader() { return new double[]{xMin - 2.5, 26.5}; }
    public int[] button() { return new int[]{xMin - 5, OY + 2, 26}; }

    private final World w;

    public PvzBuild(World w, int rows, int sections) {
        this.w = w;
        this.rows = Math.max(2, Math.min(LETTERS.length() / 2, rows));
        int secs = Math.max(3, Math.min(9, sections));
        int left = (secs - 3) / 2;
        this.sMin = -left;
        this.sMax = sMin + secs - 1;
        this.xMin = 1 + 9 * sMin - 3;
        this.xMax = 6 + 9 * sMax + 3;
        this.zMax = ROW_Z0 + 4 * (this.rows - 1) + 1 + 2;
        this.dockZ = ROW_Z0 + 4 * (this.rows / 2) - 1;   // посередине, в проходе
    }

    // ---------------- адресация ячеек ----------------
    public boolean isShelf(int x, int z) {
        if (x < xMin || x > xMax || z < ROW_Z0 || z > zMax - 2) return false;
        int dz = z - ROW_Z0;
        if (Math.floorMod(dz, 4) > 1) return false;
        int s = Math.floorDiv(x - 1, 9);
        return s >= sMin && s <= sMax && Math.floorMod(x - 1, 9) <= 5;
    }
    public boolean isCell(Block b) {
        return b.getWorld().equals(w) && b.getY() >= Y && b.getY() < Y + LEVELS && isShelf(b.getX(), b.getZ());
    }
    public char lineLetter(int z) {
        int dz = z - ROW_Z0;
        int line = (dz / 4) * 2 + Math.floorMod(dz, 4);
        return LETTERS.charAt(Math.min(LETTERS.length() - 1, line));
    }
    public int column(int x) {
        int s = Math.floorDiv(x - 1, 9);
        return (s - sMin) * 6 + Math.floorMod(x - 1, 9) + 1;
    }
    public String address(Block b) { return lineLetter(b.getZ()) + "-" + column(b.getX()) + "-" + (b.getY() - OY); }
    /** Клетка прохода, из которой берут из ячейки. */
    public int[] standCell(int x, int z) {
        return Math.floorMod(z - ROW_Z0, 4) == 0 ? new int[]{x, z - 1} : new int[]{x, z + 1};
    }
    public List<Block> allCells() {
        List<Block> out = new ArrayList<>();
        for (int x = xMin; x <= xMax; x++) for (int z = ROW_Z0; z <= zMax; z++) if (isShelf(x, z))
            for (int y = Y; y < Y + LEVELS; y++) out.add(w.getBlockAt(x, y, z));
        return out;
    }

    // ---------------- грузовик/рампа ----------------
    public int dockWallX() { return xMax + 1; }
    public Location dockInside() { return new Location(w, xMax - 0.5, Y, dockZ + 0.5, -90, 0); }
    public Location trailerDoor() { return new Location(w, dockWallX() + 1.3, Y, dockZ + 0.5); }

    // ---------------- постройка ----------------
    private void set(int x, int y, int z, Material m) { w.getBlockAt(x, y, z).setType(m, false); }
    private void set(int x, int y, int z, BlockData d) { w.getBlockAt(x, y, z).setBlockData(d, false); }
    private void fill(int x1, int y1, int z1, int x2, int y2, int z2, Material m) {
        for (int x = Math.min(x1, x2); x <= Math.max(x1, x2); x++)
            for (int y = Math.min(y1, y2); y <= Math.max(y1, y2); y++)
                for (int z = Math.min(z1, z2); z <= Math.max(z1, z2); z++) set(x, y, z, m);
    }

    /** Блоки, которые меняются между pickup_point_on и pickup_point_off (свет). */
    private final List<Object[]> lightDiff = new ArrayList<>();
    private boolean lightsOn = true;

    private static Structure load(DobroPlugin pl, String res) throws Exception {
        try (InputStream in = pl.getResource(res)) {
            if (in == null) throw new IllegalStateException(res + " нет в джарке");
            return Bukkit.getStructureManager().loadStructure(in);
        }
    }
    /** Сравниваем две версии структуры и запоминаем, где свет. */
    public void prepareLights(DobroPlugin pl) throws Exception {
        lightDiff.clear();
        java.util.Map<String, BlockData> on = new java.util.HashMap<>(), off = new java.util.HashMap<>();
        for (org.bukkit.block.BlockState st : load(pl, "pickup_point_on.nbt").getPalettes().get(0).getBlocks())
            on.put(st.getX() + "," + st.getY() + "," + st.getZ(), st.getBlockData());
        for (org.bukkit.block.BlockState st : load(pl, "pickup_point_off.nbt").getPalettes().get(0).getBlocks())
            off.put(st.getX() + "," + st.getY() + "," + st.getZ(), st.getBlockData());
        BlockData air = Material.AIR.createBlockData();
        for (String k : on.keySet()) {
            BlockData a = on.get(k), b = off.getOrDefault(k, air);
            if (a.matches(b)) continue;
            if (a.getMaterial() != Material.SEA_LANTERN && a.getMaterial() != Material.LIGHT) continue;
            String[] c = k.split(",");
            int bx = Integer.parseInt(c[0]), by = Integer.parseInt(c[1]), bz = Integer.parseInt(c[2]);
            lightDiff.add(new Object[]{PX - bx, OY + by, PZ - bz, a, b});
        }
        // лампы склада и туалета (гаснут только при отключении света)
        houseLamps.clear();
        BlockData lampOn = Material.SEA_LANTERN.createBlockData(), lampOff = Material.GRAY_CONCRETE.createBlockData();
        for (int x = xMin; x <= xMax; x++) for (int z = WALL_Z + 2; z <= zMax; z += 4)
            if (Math.floorMod(x - 1, 9) == 7) houseLamps.add(new Object[]{x, CEIL, z, lampOn, lampOff});
        houseLamps.add(new Object[]{xMin - 4, CEIL, WALL_Z + 2, lampOn, lampOff});
    }
    private final List<Object[]> houseLamps = new ArrayList<>();
    private final List<Object[]> flickering = new ArrayList<>();
    private void lamp(Object[] d, boolean on) { w.getBlockAt((int) d[0], (int) d[1], (int) d[2]).setBlockData((BlockData) (on ? d[3] : d[4]), false); }
    /** Авария на подстанции: гаснет всё, кроме нескольких мигающих ламп. */
    public void powerCut(boolean cut, Random r) {
        flickering.clear();
        forceLights(!cut);
        for (Object[] d : houseLamps) lamp(d, !cut);
        if (!cut) return;
        List<Object[]> all = new ArrayList<>(houseLamps);
        for (Object[] d : lightDiff) if (((BlockData) d[3]).getMaterial() == Material.SEA_LANTERN) all.add(d);
        java.util.Collections.shuffle(all, r);
        flickering.addAll(all.subList(0, Math.max(3, all.size() / 5)));
    }
    public void flicker(Random r) { for (Object[] d : flickering) if (r.nextInt(3) == 0) lamp(d, r.nextInt(3) == 0); }
    public int lampsLit() {
        int n = 0;
        for (Object[] d : houseLamps) if (w.getBlockAt((int) d[0], (int) d[1], (int) d[2]).getType() == Material.SEA_LANTERN) n++;
        for (Object[] d : lightDiff) if (w.getBlockAt((int) d[0], (int) d[1], (int) d[2]).getType() == Material.SEA_LANTERN) n++;
        return n;
    }
    /** Два сундука возвратов друг на друге, дверцей к проходу. Содержимое не трогаем. */
    public void placeReturnChests() {
        for (int x = 12; x <= 17; x++) if (w.getBlockAt(x, OY, 15).getType().isAir()) set(x, OY, 15, Material.SMOOTH_STONE);   // щель между стеной и тротуаром
        BlockData c = Bukkit.createBlockData("minecraft:chest[facing=east]");
        for (int dy = 0; dy <= 1; dy++) {
            Block bl = w.getBlockAt(RETURN_CHEST[0], RETURN_CHEST[1] + dy, RETURN_CHEST[2]);
            if (!bl.getBlockData().equals(c)) bl.setBlockData(c, false);
        }
    }
    public boolean isReturnChest(Block bl) {
        return bl.getWorld().equals(w) && bl.getX() == RETURN_CHEST[0] && bl.getZ() == RETURN_CHEST[2] && (bl.getY() == RETURN_CHEST[1] || bl.getY() == RETURN_CHEST[1] + 1);
    }
    public void forceLights(boolean on) { lightsOn = !on; setLights(on); }
    public void setLights(boolean on) {
        if (on == lightsOn) return;
        lightsOn = on;
        for (Object[] d : lightDiff) w.getBlockAt((int) d[0], (int) d[1], (int) d[2]).setBlockData((BlockData) (on ? d[3] : d[4]), false);
    }

    /** Автодвери: железную дверь руками не открыть. */
    public void setDoor(int[] pos, boolean open) {
        for (int dy = 0; dy <= 1; dy++) {
            Block b = w.getBlockAt(pos[0], pos[1] + dy, pos[2]);
            if (b.getBlockData() instanceof org.bukkit.block.data.Openable o && o.isOpen() != open) {
                o.setOpen(open);
                b.setBlockData(o, false);
                if (dy == 0) w.playSound(b.getLocation(), open ? org.bukkit.Sound.BLOCK_IRON_DOOR_OPEN : org.bukkit.Sound.BLOCK_IRON_DOOR_CLOSE, 0.6f, 1f);
            }
        }
    }

    public void build(DobroPlugin pl) throws Exception {
        long t0 = System.currentTimeMillis();
        // 1. чистим площадку (и старый ПВЗ, если был)
        fill(xMin - 8, OY - 1, -3, dockWallX() + 32, CEIL + 2, zMax + 3, Material.AIR);
        // 2. улица перед входом
        fill(2, OY, 3, 17, OY, 14, Material.GRAY_CONCRETE);
        fill(2, OY, 13, 17, OY, 14, Material.SMOOTH_STONE);
        for (int x = 3; x <= 16; x += 3) set(x, OY, 8, Material.WHITE_CONCRETE);
        // 3. ПВЗ друга (со светом), повёрнут на 180° так, чтобы дверь под баннерами смотрела на склад
        load(pl, "pickup_point_on.nbt").place(new Location(w, PX, OY, PZ), false, StructureRotation.CLOCKWISE_180, Mirror.NONE, 0, 1f, new Random(1));
        // 4. склад (его коробка затирает чёрный макет склада из структуры)
        fill(xMin - 1, OY, WALL_Z + 1, xMax + 1, CEIL, zMax + 1, Material.WHITE_CONCRETE);
        for (int x = xMin - 1; x <= xMax + 1; x++) {
            if (x >= PX - 11 && x <= PX) { set(x, CEIL, WALL_Z, Material.WHITE_CONCRETE); continue; } // тут стена из структуры
            for (int y = OY; y <= CEIL; y++) set(x, y, WALL_Z, Material.WHITE_CONCRETE);
        }
        fill(xMin, Y, WALL_Z + 1, xMax, CEIL - 1, zMax, Material.AIR);
        fill(xMin, OY, WALL_Z + 1, xMax, OY, zMax, Material.POLISHED_DIORITE);
        for (int x = xMin; x <= xMax; x++) for (int z = WALL_Z + 2; z <= zMax; z += 4)
            if (Math.floorMod(x - 1, 9) == 7) set(x, CEIL, z, Material.SEA_LANTERN);
        BlockData north = Material.BARREL.createBlockData(bd -> ((Directional) bd).setFacing(BlockFace.NORTH));
        BlockData south = Material.BARREL.createBlockData(bd -> ((Directional) bd).setFacing(BlockFace.SOUTH));
        for (int x = xMin; x <= xMax; x++) for (int z = ROW_Z0; z <= zMax; z++) if (isShelf(x, z))
            for (int y = Y; y < Y + LEVELS; y++) set(x, y, z, Math.floorMod(z - ROW_Z0, 4) == 0 ? north : south);
        // 5. рампа на восточной стене + асфальт
        int dx = dockWallX();
        fill(dx, Y, dockZ - 1, dx, Y + 2, dockZ + 1, Material.AIR);
        fill(dx, OY, dockZ - 1, dx, OY, dockZ + 1, Material.YELLOW_CONCRETE);
        fill(dx + 1, OY, dockZ - 7, dx + 30, OY, dockZ + 7, Material.GRAY_CONCRETE);
        for (int x = dx + 1; x <= dx + 30; x += 3) { set(x, OY, dockZ - 3, Material.WHITE_CONCRETE); set(x, OY, dockZ + 3, Material.WHITE_CONCRETE); }
        fill(dx + 1, OY, dockZ - 2, dx + 1, OY, dockZ + 2, Material.YELLOW_CONCRETE);
        // 6. туалет с завхозом, пристроен к западной стене склада
        int wx0 = xMin - 6, wx1 = xMin - 1;           // стены -17 и -12
        fill(wx0, OY, WALL_Z, wx1, CEIL, WALL_Z + 5, Material.WHITE_CONCRETE);
        fill(wx0 + 1, Y, WALL_Z + 1, wx1 - 1, CEIL - 1, WALL_Z + 4, Material.AIR);
        for (int x = wx0 + 1; x < wx1; x++) for (int z = WALL_Z + 1; z <= WALL_Z + 4; z++)
            set(x, OY, z, ((x + z) & 1) == 0 ? Material.WHITE_CONCRETE : Material.PURPLE_CONCRETE);
        for (int x = wx0 + 1; x < wx1; x++) set(x, Y + 1, WALL_Z, Material.PURPLE_CONCRETE);
        set(wx0 + 2, CEIL, WALL_Z + 2, Material.SEA_LANTERN);
        fill(wx1, Y, WALL_Z + 1, wx1, Y + 1, WALL_Z + 2, Material.AIR);                 // проём со склада
        set(wx0, Y, WALL_Z + 2, Material.QUARTZ_BLOCK); set(wx0, Y + 1, WALL_Z + 2, Material.QUARTZ_BLOCK); // бачок
        set(wx0 + 1, Y, WALL_Z + 2, Bukkit.createBlockData("minecraft:water_cauldron[level=2]"));
        int[] bt = button();
        set(bt[0], bt[1], bt[2], Bukkit.createBlockData("minecraft:stone_button[face=wall,facing=east]"));
        set(RETURN_CHEST[0], RETURN_CHEST[1], RETURN_CHEST[2], Bukkit.createBlockData("minecraft:chest[facing=east]"));
        prepareLights(pl);
        lightsOn = true;
        pl.getLogger().info("ПВЗ построен за " + (System.currentTimeMillis() - t0) + " мс, ячеек: " + allCells().size() + ", ламп: " + lightDiff.size());
    }

    /** Убираем посылки, оставшиеся с прошлого запуска. */
    public int wipeParcels(java.util.function.Predicate<ItemStack> isParcel) {
        int n = 0;
        for (Block b : allCells()) {
            if (!(b.getState(false) instanceof Container c)) continue;
            Inventory inv = c.getInventory();
            for (int i = 0; i < inv.getSize(); i++) {
                ItemStack it = inv.getItem(i);
                if (it != null && isParcel.test(it)) { inv.setItem(i, null); n++; }
            }
        }
        return n;
    }

    /** Подписи на торцах двойных рядов, на уровне глаз, со стороны поперечных проходов:  " 13-18 / <А  Б> ". */
    public List<TextDisplay> spawnLabels() {
        List<TextDisplay> out = new ArrayList<>();
        for (int k = 0; k < rows; k++) {
            int z0 = ROW_Z0 + 4 * k;
            char a = lineLetter(z0), bb = lineLetter(z0 + 1);
            for (int s = sMin; s <= sMax; s++) {
                int x0 = 1 + 9 * s, x1 = x0 + 5;
                String cols = column(x0) + "-" + column(x1);
                // западный торец: смотрим на восток, север (А) слева
                out.add(label(new Location(w, x0 - 0.03, Y + 1.15, z0 + 1.0, 90, 0), cols, "<" + a + "  " + bb + ">"));
                // восточный торец: смотрим на запад, север (А) справа
                out.add(label(new Location(w, x1 + 1.03, Y + 1.15, z0 + 1.0, -90, 0), cols, "<" + bb + "  " + a + ">"));
            }
        }
        out.add(label(new Location(w, xMax + 0.95, Y + 2.2, dockZ + 0.5, 90, 0), "РАМПА", "завоз сюда"));
        return out;
    }
    private TextDisplay label(Location l, String top, String bottom) {
        return w.spawn(l, TextDisplay.class, t -> {
            t.setPersistent(false);
            t.text(Component.text(top + "\n", NamedTextColor.WHITE).decorate(TextDecoration.BOLD)
                    .append(Component.text(bottom, NamedTextColor.YELLOW).decoration(TextDecoration.BOLD, true)));
            t.setBillboard(Display.Billboard.FIXED);
            t.setRotation(l.getYaw(), 0);
            t.setAlignment(TextDisplay.TextAlignment.CENTER);
            t.setBackgroundColor(Color.fromARGB(210, 60, 20, 110));
            t.setBrightness(new Display.Brightness(15, 15));
            t.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(), new Vector3f(0.75f, 0.75f, 0.75f), new AxisAngle4f()));
            t.addScoreboardTag("pvz");
        });
    }

    public void ticketChunks(DobroPlugin pl) {
        for (int cx = (xMin - 2) >> 4; cx <= (dockWallX() + 32) >> 4; cx++)
            for (int cz = -2; cz <= (zMax + 2) >> 4; cz++) w.addPluginChunkTicket(cx, cz, pl);
        for (int cx = (xMin - 8) >> 4; cx < (xMin - 2) >> 4; cx++) for (int cz = -1; cz <= (zMax + 2) >> 4; cz++) w.addPluginChunkTicket(cx, cz, pl);
    }

    // ---------------- сетка проходимости для A* ----------------
    public int gx0, gz0, gw, gh;
    public boolean[] walk;

    public void computeGrid() {
        gx0 = Math.min(xMin - 7, BX0 - 1); gz0 = CZ0 - 1;      // вместе с казино и алкомаркетом
        gw = dockWallX() + 32 - gx0 + 1;
        gh = zMax + 2 - gz0 + 1;
        walk = new boolean[gw * gh];
        for (int i = 0; i < gw; i++) for (int j = 0; j < gh; j++) {
            int x = gx0 + i, z = gz0 + j;
            Block floor = w.getBlockAt(x, OY, z), b1 = w.getBlockAt(x, Y, z), b2 = w.getBlockAt(x, Y + 1, z);
            boolean door = (x == DOOR_STREET[0] && z == DOOR_STREET[2]) || (x == DOOR_WAREHOUSE[0] && z == DOOR_WAREHOUSE[2]);
            boolean low = b1.isPassable() || b1.getType().name().endsWith("_CARPET");
            walk[i + j * gw] = door || (!floor.isPassable() && low && b2.isPassable());
        }
    }
    public boolean walkable(int x, int z) {
        int i = x - gx0, j = z - gz0;
        return i >= 0 && j >= 0 && i < gw && j < gh && walk[i + j * gw];
    }

    /** A* по клеткам, возвращает центры клеток-поворотов. */
    public List<Location> path(double fx, double fz, double tx, double tz) {
        int sx = (int) Math.floor(fx), sz = (int) Math.floor(fz), ex = (int) Math.floor(tx), ez = (int) Math.floor(tz);
        List<Location> out = new ArrayList<>();
        if (!walkable(ex, ez)) { out.add(new Location(w, tx, Y, tz)); return out; }
        if (!walkable(sx, sz)) { int[] n = nearestWalkable(sx, sz); sx = n[0]; sz = n[1]; }
        if (!walkable(sx, sz)) { out.add(new Location(w, tx, Y, tz)); return out; }   // совсем вне карты — по прямой
        int N = gw * gh;
        int start = (sx - gx0) + (sz - gz0) * gw, goal = (ex - gx0) + (ez - gz0) * gw;
        int[] came = new int[N];
        int[] g = new int[N];
        java.util.Arrays.fill(g, Integer.MAX_VALUE);
        java.util.Arrays.fill(came, -1);
        java.util.PriorityQueue<long[]> open = new java.util.PriorityQueue<>((a, b) -> Long.compare(a[0], b[0]));
        g[start] = 0;
        open.add(new long[]{h(start, goal), start});
        int[] dxs = {1, -1, 0, 0}, dzs = {0, 0, 1, -1};
        boolean found = false;
        while (!open.isEmpty()) {
            int cur = (int) open.poll()[1];
            if (cur == goal) { found = true; break; }
            int ci = cur % gw, cj = cur / gw;
            for (int k = 0; k < 4; k++) {
                int ni = ci + dxs[k], nj = cj + dzs[k];
                if (ni < 0 || nj < 0 || ni >= gw || nj >= gh) continue;
                int nb = ni + nj * gw;
                if (!walk[nb]) continue;
                int ng = g[cur] + 1;
                if (ng < g[nb]) { g[nb] = ng; came[nb] = cur; open.add(new long[]{ng + h(nb, goal), nb}); }
            }
        }
        if (!found) { out.add(new Location(w, tx, Y, tz)); return out; }
        List<int[]> cells = new ArrayList<>();
        for (int c = goal; c != -1; c = came[c]) cells.add(0, new int[]{c % gw + gx0, c / gw + gz0});
        // оставляем только повороты
        for (int i = 1; i < cells.size(); i++) {
            boolean last = i == cells.size() - 1;
            if (!last) {
                int[] a = cells.get(i - 1), b = cells.get(i), c = cells.get(i + 1);
                if ((b[0] - a[0]) == (c[0] - b[0]) && (b[1] - a[1]) == (c[1] - b[1])) continue;
            }
            int[] b = cells.get(i);
            out.add(last ? new Location(w, tx, Y, tz) : new Location(w, b[0] + 0.5, Y, b[1] + 0.5));
        }
        if (out.isEmpty()) out.add(new Location(w, tx, Y, tz));
        return out;
    }
    private int h(int a, int b) { return Math.abs(a % gw - b % gw) + Math.abs(a / gw - b / gw); }
    private int[] nearestWalkable(int x, int z) {
        for (int r = 1; r < 6; r++) for (int dx = -r; dx <= r; dx++) for (int dz = -r; dz <= r; dz++)
            if (walkable(x + dx, z + dz)) return new int[]{x + dx, z + dz};
        return new int[]{x, z};
    }
}
