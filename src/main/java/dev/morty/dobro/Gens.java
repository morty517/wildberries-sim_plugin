package dev.morty.dobro;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Biome;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Directional;
import org.bukkit.block.data.Lightable;
import org.bukkit.entity.Villager;
import org.bukkit.generator.BiomeProvider;
import org.bukkit.generator.BlockPopulator;
import org.bukkit.generator.ChunkGenerator;
import org.bukkit.generator.LimitedRegion;
import org.bukkit.generator.WorldInfo;

import java.util.List;
import java.util.Random;

/** Генераторы миров: пустота для "дома" и бесконечный склад для ПВЗ. */
public final class Gens {
    private Gens() {}

    // ---------------- пустота (болотная, чтобы вода в унитазе была мутной) ----------------
    public static final class VoidGen extends ChunkGenerator {
        @Override public BiomeProvider getDefaultBiomeProvider(WorldInfo info) { return new OneBiome(Biome.SWAMP); }
        @Override public Location getFixedSpawnLocation(org.bukkit.World world, Random random) {
            return new Location(world, 4.5, 100, 0.5);
        }
    }

    public static final class OneBiome extends BiomeProvider {
        private final Biome biome;
        public OneBiome(Biome b) { this.biome = b; }
        @Override public Biome getBiome(WorldInfo info, int x, int y, int z) { return biome; }
        @Override public List<Biome> getBiomes(WorldInfo info) { return List.of(biome); }
    }

    // ---------------- склад ----------------
    public static final int FLOOR = 64;      // верх пола, игрок стоит на y=65
    public static final int CEIL = 71;       // потолок
    public static final int ROOM = 8;        // ПВЗ: |x|,|z| <= 8

    public static boolean inRoom(int x, int z) { return Math.abs(x) <= ROOM && Math.abs(z) <= ROOM; }
    /** Ячейка стеллажа (два ряда в глубину, проход 3 блока, поперечный проход каждые 20). */
    public static boolean isShelf(int x, int z) {
        return !inRoom(x, z) && Math.floorMod(z, 5) <= 1 && Math.floorMod(x, 20) >= 3;
    }
    public static boolean isLamp(int x, int z) {
        return !inRoom(x, z) && Math.floorMod(z, 5) == 3 && Math.floorMod(x, 10) == 5;
    }
    public static BlockFace shelfFacing(int z) { return Math.floorMod(z, 5) == 0 ? BlockFace.NORTH : BlockFace.SOUTH; }

    static long hash(long x, long y, long z) {
        long h = x * 73428767L ^ y * 912931L ^ z * 2147483647L ^ 0x5DEECE66DL;
        h ^= (h >>> 29); h *= 0xBF58476D1CE4E5B9L; h ^= (h >>> 32);
        return h;
    }

    public static final class SkladGen extends ChunkGenerator {
        private final double shulkerChance;
        private final BlockData stone = Material.STONE.createBlockData();
        private final BlockData floor = Material.SMOOTH_STONE.createBlockData();
        private final BlockData ceil = Material.GRAY_CONCRETE.createBlockData();
        private final BlockData roof = Material.BLACK_CONCRETE.createBlockData();
        private final BlockData lamp;
        private final BlockData[] barrels = new BlockData[2];
        private final BlockData[][] shulkers;
        private final BlockData white = Material.WHITE_CONCRETE.createBlockData();
        private final BlockData blue = Material.BLUE_CONCRETE.createBlockData();
        private final BlockData lgray = Material.LIGHT_GRAY_CONCRETE.createBlockData();
        private final BlockData quartz = Material.SMOOTH_QUARTZ.createBlockData();
        private final BlockData seaLantern = Material.SEA_LANTERN.createBlockData();
        private static final Material[] SHULKERS = {
                Material.BROWN_SHULKER_BOX, Material.BROWN_SHULKER_BOX, Material.ORANGE_SHULKER_BOX,
                Material.YELLOW_SHULKER_BOX, Material.WHITE_SHULKER_BOX, Material.LIGHT_GRAY_SHULKER_BOX,
                Material.BLUE_SHULKER_BOX, Material.PURPLE_SHULKER_BOX, Material.RED_SHULKER_BOX,
                Material.GREEN_SHULKER_BOX, Material.PINK_SHULKER_BOX, Material.SHULKER_BOX};

        public SkladGen(double shulkerChance) {
            this.shulkerChance = shulkerChance;
            lamp = Material.REDSTONE_LAMP.createBlockData(b -> ((Lightable) b).setLit(true));
            barrels[0] = Material.BARREL.createBlockData(b -> ((Directional) b).setFacing(BlockFace.NORTH));
            barrels[1] = Material.BARREL.createBlockData(b -> ((Directional) b).setFacing(BlockFace.SOUTH));
            shulkers = new BlockData[SHULKERS.length][2];
            for (int i = 0; i < SHULKERS.length; i++) {
                Material m = SHULKERS[i];
                shulkers[i][0] = m.createBlockData(b -> ((Directional) b).setFacing(BlockFace.NORTH));
                shulkers[i][1] = m.createBlockData(b -> ((Directional) b).setFacing(BlockFace.SOUTH));
            }
        }

        @Override public BiomeProvider getDefaultBiomeProvider(WorldInfo info) { return new OneBiome(Biome.PLAINS); }
        @Override public Location getFixedSpawnLocation(org.bukkit.World world, Random random) {
            return new Location(world, 0.5, FLOOR + 1, 0.5);
        }
        @Override public List<BlockPopulator> getDefaultPopulators(org.bukkit.World world) { return List.of(new Employees()); }

        @Override
        public void generateSurface(WorldInfo info, Random random, int cx, int cz, ChunkData data) {
            for (int lx = 0; lx < 16; lx++) for (int lz = 0; lz < 16; lz++) {
                int x = (cx << 4) + lx, z = (cz << 4) + lz;
                for (int y = FLOOR - 4; y < FLOOR; y++) data.setBlock(lx, y, lz, stone);
                data.setBlock(lx, FLOOR, lz, floor);
                data.setBlock(lx, CEIL + 1, lz, roof);
                if (inRoom(x, z)) { room(data, lx, lz, x, z); continue; }
                data.setBlock(lx, CEIL, lz, isLamp(x, z) ? lamp : ceil);
                if (isShelf(x, z)) {
                    int face = Math.floorMod(z, 5) == 0 ? 0 : 1;
                    for (int y = FLOOR + 1; y <= FLOOR + 5; y++) {
                        long h = hash(x, y, z);
                        double r = (h >>> 11) * 0x1.0p-53;
                        if (r < 0.035) continue; // пустая ячейка, для реализма
                        if (r < 0.035 + shulkerChance) {
                            int c = (int) Math.floorMod(h >>> 3, (long) SHULKERS.length);
                            data.setBlock(lx, y, lz, shulkers[c][face]);
                        } else {
                            data.setBlock(lx, y, lz, barrels[face]);
                        }
                    }
                }
            }
        }

        /** ПВЗ в центре мира: касса, клиентская зона, служебка, дверь на склад сзади. */
        private void room(ChunkData d, int lx, int lz, int x, int z) {
            d.setBlock(lx, FLOOR, lz, z < -1 ? lgray : white);
            boolean wall = Math.abs(x) == ROOM || Math.abs(z) == ROOM;
            boolean light = (x == -4 || x == 0 || x == 4) && (z == -4 || z == 0 || z == 4);
            d.setBlock(lx, CEIL, lz, light ? seaLantern : white);
            if (wall) {
                boolean door = z == ROOM && Math.abs(x) <= 1;
                for (int y = FLOOR + 1; y < CEIL; y++) {
                    if (door && y <= FLOOR + 3) continue;
                    d.setBlock(lx, y, lz, y == FLOOR + 3 ? blue : white);
                }
                return;
            }
            if (z == -1 && Math.abs(x) <= ROOM - 1) d.setBlock(lx, FLOOR + 1, lz, quartz); // касса
            // мини-стеллажи в служебке у стен
            if (Math.abs(x) == ROOM - 1 && z >= 1 && z <= 6) {
                BlockData b = Material.BARREL.createBlockData(bd -> ((Directional) bd).setFacing(x < 0 ? BlockFace.EAST : BlockFace.WEST));
                for (int y = FLOOR + 1; y <= FLOOR + 3; y++) d.setBlock(lx, y, lz, b);
            }
        }
    }

    /** Редкие "сотрудники склада": житель молча смотрит в стеллаж. */
    public static final class Employees extends BlockPopulator {
        @Override
        public void populate(WorldInfo info, Random random, int cx, int cz, LimitedRegion region) {
            if (Math.abs(cx) <= 1 && Math.abs(cz) <= 1) return;
            if (random.nextDouble() > 0.035) return;
            int x = (cx << 4) + random.nextInt(16);
            int z = (cz << 4) + random.nextInt(16);
            int m = Math.floorMod(z, 5);
            if (m <= 1) z += (2 - m); // в проход
            m = Math.floorMod(z, 5);
            float yaw = (m == 2) ? 180f : 0f; // лицом к ближайшему стеллажу
            if (m == 3) yaw = random.nextBoolean() ? 0f : 180f;
            Location loc = new Location(null, x + 0.5, FLOOR + 1, z + 0.5, yaw, 0);
            if (!region.isInRegion(loc)) return;
            try {
                region.spawn(loc, Villager.class, v -> {
                    v.setAI(false);
                    v.setInvulnerable(true);
                    v.setSilent(true);
                    v.setRotation(loc.getYaw(), 0);
                    v.setVillagerType(Villager.Type.PLAINS);
                    v.setProfession(Villager.Profession.NITWIT);
                    v.addScoreboardTag("dobro_employee");
                });
            } catch (Throwable ignored) { }
        }
    }
}
