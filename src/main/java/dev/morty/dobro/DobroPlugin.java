package dev.morty.dobro;

import com.destroystokyo.paper.event.player.PlayerStopSpectatingEntityEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.GameRule;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.FallingBlock;
import org.bukkit.entity.Player;
import org.bukkit.entity.Villager;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerGameModeChangeEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.generator.ChunkGenerator;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.PrintWriter;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

public final class DobroPlugin extends JavaPlugin implements Listener, org.bukkit.command.TabCompleter {
    public static final String DOBRO = "dobro_domoy", SKLAD = "dobro_sklad";
    private World dobro, sklad;
    private PvzGame pvz;
    public PvzGame pvz() { return pvz; }
    private Build build;
    private final Map<UUID, Session> sessions = new HashMap<>();
    private final Set<UUID> damageOk = new HashSet<>();
    private final Session[] cells = new Session[Build.CELLS];
    private final Session[] slots = new Session[4];
    private final Random rnd = new Random();

    public FileConfiguration cfg() { return getConfig(); }
    public World dobro() { return dobro; }
    public World sklad() { return sklad; }
    public Build build() { return build; }
    public static int slotX(int slot) { return -4 + slot * 3; }

    @Override
    public void onEnable() {
        saveDefaultConfig();
        getConfig().options().copyDefaults(true);   // новые настройки дописываются в старый config.yml
        saveConfig();
        dobro = new WorldCreator(DOBRO).generator(new Gens.VoidGen()).generateStructures(false).createWorld();
        sklad = new WorldCreator(SKLAD).generator(new Gens.SkladGen(cfg().getDouble("shulker-chance", 0.04))).generateStructures(false).createWorld();
        for (World w : List.of(dobro, sklad)) {
            w.setGameRule(GameRule.DO_DAYLIGHT_CYCLE, false);
            w.setGameRule(GameRule.DO_WEATHER_CYCLE, false);
            w.setGameRule(GameRule.DO_MOB_SPAWNING, false);
            w.setGameRule(GameRule.FALL_DAMAGE, false);
            w.setGameRule(GameRule.KEEP_INVENTORY, true);
            w.setGameRule(GameRule.DO_IMMEDIATE_RESPAWN, true);
            w.setGameRule(GameRule.ANNOUNCE_ADVANCEMENTS, false);
            w.setGameRule(GameRule.RANDOM_TICK_SPEED, 0);
            w.setGameRule(GameRule.DO_FIRE_TICK, false);
            w.setStorm(false);
            w.setTime(6000);
        }
        sklad.setTime(18000);
        build = new Build(this, dobro);
        build.ticketChunks();
        Build.buildWc(sklad);
        for (int cx = -1; cx <= 0; cx++) for (int cz = -1; cz <= 0; cz++) sklad.addPluginChunkTicket(cx, cz, this);
        build.buildAll();
        build.spawnNpcs();
        // ---- мини-игра ПВЗ ----
        try {
            World pw = new WorldCreator(PvzGame.WORLD).generator(new Gens.VoidGen()).generateStructures(false).createWorld();
            pw.setGameRule(GameRule.DO_DAYLIGHT_CYCLE, false); pw.setGameRule(GameRule.DO_WEATHER_CYCLE, false);
            pw.setGameRule(GameRule.DO_MOB_SPAWNING, false); pw.setGameRule(GameRule.FALL_DAMAGE, false);
            pw.setGameRule(GameRule.KEEP_INVENTORY, true); pw.setGameRule(GameRule.DO_IMMEDIATE_RESPAWN, true);
            pw.setGameRule(GameRule.ANNOUNCE_ADVANCEMENTS, false); pw.setGameRule(GameRule.RANDOM_TICK_SPEED, 0);
            pw.setTime(6000); pw.setStorm(false);
            PvzBuild pb = new PvzBuild(pw, cfg().getInt("pvz.warehouse-rows", 5), cfg().getInt("pvz.warehouse-sections", 3));
            pvz = new PvzGame(this, pw, pb);
            boolean rebuilt = pvz.needsBuild();
            if (rebuilt) pb.build(this);
            pvz.ensureAnnex(rebuilt);
            if (rebuilt) pvz.save();
            pvz.start();
            getServer().getPluginManager().registerEvents(pvz, this);
        } catch (Exception ex) {
            getLogger().severe("ПВЗ не запустился: " + ex);
            ex.printStackTrace();
            pvz = null;
        }
        getServer().getPluginManager().registerEvents(this, this);
        for (String c : List.of("world", "dobro", "pvz")) if (getCommand(c) != null) getCommand(c).setTabCompleter(this);
        Bukkit.getScheduler().runTaskTimer(this, () -> {
            for (Session s : List.copyOf(sessions.values())) {
                try { s.tick(); } catch (Throwable t) { getLogger().warning("tick " + s.p.getName() + ": " + t); }
            }
            if (Bukkit.getCurrentTick() % 20 == 0) for (Player p : Bukkit.getOnlinePlayers()) {
                World pw = p.getWorld();
                if ((pw.equals(dobro) || pw.equals(sklad)) && p.getLocation().getY() < 0) {
                    Session s = sessions.get(p.getUniqueId());
                    p.teleport(s != null ? s.respawnLocation() : pw.getSpawnLocation());
                    p.setFallDistance(0);
                }
            }
            if (pvz != null) try { pvz.tick(); } catch (Throwable t) { getLogger().warning("pvz tick: " + t); t.printStackTrace(); }
        }, 1, 1);
        for (Player p : Bukkit.getOnlinePlayers()) if (!exempt(p)) route(p);
        getLogger().info("ДОБРО ПОЖАЛОВАТЬ ДОМОЙ. Ад запущен.");
    }

    @Override
    public void onDisable() {
        if (pvz != null) pvz.stop();
        for (Session s : sessions.values()) s.destroy();
        sessions.clear();
        for (World w : List.of(dobro, sklad)) {
            if (w == null) continue;
            for (Entity e : w.getEntities()) if (e.getScoreboardTags().contains("dobro_npc") || e.getScoreboardTags().contains("dobro_drop")) e.remove();
        }
    }

    /** Чтобы Multiverse мог создать склад: /mv create sklad normal -g DobroPozhalovatDomoy:sklad */
    @Override
    public ChunkGenerator getDefaultWorldGenerator(String worldName, String id) {
        if ("void".equalsIgnoreCase(id)) return new Gens.VoidGen();
        return new Gens.SkladGen(cfg().getDouble("shulker-chance", 0.04));
    }

    public Location place(String id) {
        return switch (id.toLowerCase()) {
            case "ochered", "queue" -> new Location(dobro, 1.5, Build.QY + 2, 0.5, -90, 10);
            case "domoy", "toilet", "unitaz" -> new Location(dobro, Build.TX + 32.5, 96, Build.TZ - 30.5, 45, 25);
            case "turma", "prison" -> new Location(dobro, 2.5, Build.PY + 1, Build.PZ - 4.5, 0, 0);
            case "sklad" -> new Location(sklad, 0.5, Gens.FLOOR + 1, 3.5, 180, 0);
            case "tualety", "toilets" -> new Location(dobro, 3.5, Build.PY + 1, Build.TZ0 - 3.5, -90, 0);
            case "kozel", "gym" -> new Location(dobro, Build.HORSE_X0 + 1.5, Build.PY + 1, Build.GYM_Z0 + 2.5, 0, 0);
            case "wc" -> new Location(sklad, 11.5, Gens.FLOOR + 1, 4.5, -90, 0);
            case "titry", "credits" -> new Location(dobro, 0.5, Build.CRED_Y, Build.CRED_Z + 6.5, 180, 0);
            case "pvz" -> pvz != null ? new Location(pvz.w, PvzBuild.SPAWN[0], PvzBuild.Y, PvzBuild.SPAWN[1], 180, 0) : null;
            case "main", "spawn" -> Bukkit.getWorlds().get(0).getSpawnLocation();
            default -> null;
        };
    }
    @Override
    public List<String> onTabComplete(CommandSender sender, Command cmd, String alias, String[] args) {
        if (cmd.getName().equalsIgnoreCase("world") && args.length == 1)
            return List.of("ochered", "domoy", "turma", "sklad", "tualety", "kozel", "wc", "titry", "pvz", "main").stream().filter(x -> x.startsWith(args[0].toLowerCase())).toList();
        if (cmd.getName().equalsIgnoreCase("world") && args.length == 2) return null; // ники
        if (cmd.getName().equalsIgnoreCase("pvz") && args.length == 2 && args[0].equalsIgnoreCase("customer") && sender.hasPermission("dobro.admin"))
            return List.of("spawn", "ponos").stream().filter(x -> x.startsWith(args[1].toLowerCase())).toList();
        if (cmd.getName().equalsIgnoreCase("pvz") && args.length == 2 && args[0].equalsIgnoreCase("emeralds")) return null;
        if (cmd.getName().equalsIgnoreCase("pvz") && args.length > 1 && args[0].equalsIgnoreCase("casino") && sender.hasPermission("dobro.admin")) {
            if (args.length == 4 && args[1].equalsIgnoreCase("rig")) return null;   // ники
            List<String> l = args.length == 2 ? List.of("rig", "no-inv-drop", "vacuum") : args[1].equalsIgnoreCase("no-inv-drop") ? (args.length == 3 ? PvzGame.DROP_MODES : List.of()) : args.length == 3 ? List.of("wheel", "slots", "roulette", "list") : args.length == 5 ? new java.util.ArrayList<>(Casino.rigResults(args[2].toLowerCase())) : List.of();
            if (args.length == 5 && args[1].equalsIgnoreCase("rig")) l.add("off");
            return l.stream().filter(x -> x.startsWith(args[args.length - 1].toLowerCase())).toList();
        }
        if (cmd.getName().equalsIgnoreCase("pvz") && args.length == 1)
            return (sender.hasPermission("dobro.admin") ? List.of("leave", "open", "close", "customer", "vandalism", "osha", "blackout", "nointernet", "hack", "flood", "boom", "thief", "school", "credit", "collectors", "loan", "strike", "zarplata", "goat", "inspect", "angry", "truck", "stock", "info", "orders", "reset", "emeralds") : List.of("leave", "info"))
                    .stream().filter(x -> x.startsWith(args[0].toLowerCase())).toList();
        if (cmd.getName().equalsIgnoreCase("dobro") && args.length == 1)
            return List.of("stage", "info", "rebuild").stream().filter(x -> x.startsWith(args[0].toLowerCase())).toList();
        if (cmd.getName().equalsIgnoreCase("dobro") && args.length == 2 && args[0].equalsIgnoreCase("stage"))
            return List.of("queue", "fall", "flyover", "prison", "verdict", "pvz", "toilets", "run", "gym", "pee", "credits").stream().filter(x -> x.startsWith(args[1].toLowerCase())).toList();
        return List.of();
    }

    // ---------------- слоты ----------------
    public int claimCell(Session s) {
        for (int i = 0; i < cells.length; i++) if (cells[i] == null || cells[i] == s) { cells[i] = s; return i; }
        return rnd.nextInt(cells.length);
    }
    public void releaseCell(int i) { if (i >= 0 && i < cells.length) cells[i] = null; }
    public int claimSlot(Session s) {
        for (int i = 0; i < slots.length; i++) if (slots[i] == null || slots[i] == s) { slots[i] = s; return i; }
        return rnd.nextInt(slots.length);
    }
    public void releaseSlot(int i) { if (i >= 0 && i < slots.length && slots[i] != null) slots[i] = null; }
    public void allowDamage(UUID u) { damageOk.add(u); }
    public void disallowDamage(UUID u) { damageOk.remove(u); }

    /** Ад или смена в ПВЗ. */
    private void route(Player p) {
        if (pvz != null && (pvz.isMember(p.getUniqueId()) || "pvz".equalsIgnoreCase(cfg().getString("join-mode", "hell")))) pvz.join(p);
        else if (!"none".equalsIgnoreCase(cfg().getString("join-mode", "hell"))) join(p);
    }
    private void join(Player p) {
        Session old = sessions.remove(p.getUniqueId());
        if (old != null) old.destroy();
        Session s = new Session(this, p);
        sessions.put(p.getUniqueId(), s);
        s.startQueue(false);
    }

    // ---------------- события ----------------
    /** Креатив и спектатор — зрители, их плагин не трогает. */
    public static boolean exempt(Player p) {
        return p.getGameMode() == GameMode.CREATIVE || p.getGameMode() == GameMode.SPECTATOR;
    }
    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        Bukkit.getScheduler().runTaskLater(this, () -> {
            if (!p.isOnline()) return;
            if (exempt(p)) { p.sendMessage(Component.text("[Добро] Ты в " + p.getGameMode().name().toLowerCase() + " — зритель, страдания не для тебя. /world <ochered|domoy|turma|sklad|pvz|main>", NamedTextColor.GRAY)); return; }
            route(p);
        }, 2);
    }
    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        if (pvz != null && e.getPlayer().getWorld().equals(pvz.w)) pvz.stashParcels(e.getPlayer());
        Session s = sessions.remove(e.getPlayer().getUniqueId());
        if (s != null) {
            s.destroy();
            // вышел посреди облёта: не сохраняем ему спектатора, а то при входе посчитаем зрителем
            if (e.getPlayer().getGameMode() == GameMode.SPECTATOR) e.getPlayer().setGameMode(GameMode.ADVENTURE);
        }
    }
    @EventHandler
    public void onGamemode(PlayerGameModeChangeEvent e) {
        if (e.getCause() != PlayerGameModeChangeEvent.Cause.COMMAND) return; // свои переключения (облёт) игнорим
        Player p = e.getPlayer();
        boolean toViewer = e.getNewGameMode() == GameMode.CREATIVE || e.getNewGameMode() == GameMode.SPECTATOR;
        Session s = sessions.get(p.getUniqueId());
        if (toViewer && s != null) {
            sessions.remove(p.getUniqueId());
            s.destroy();
            p.sendMessage(Component.text("[Добро] Тебя отпустило. Пока ты зритель.", NamedTextColor.GRAY));
        } else if (!toViewer && s == null) {
            Bukkit.getScheduler().runTaskLater(this, () -> { if (p.isOnline() && !exempt(p)) route(p); }, 1);
        }
    }
    @EventHandler
    public void onRespawn(PlayerRespawnEvent e) {
        Session s = sessions.get(e.getPlayer().getUniqueId());
        if (s != null) e.setRespawnLocation(s.respawnLocation());
    }
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDamage(EntityDamageEvent e) {
        if (e.getEntity() instanceof Player p) {
            if (!damageOk.contains(p.getUniqueId())) e.setCancelled(true);
            else e.setCancelled(false);
        } else if (e.getEntity().getScoreboardTags().contains("dobro_npc") || e.getEntity().getScoreboardTags().contains("dobro_employee")) {
            e.setCancelled(true);
        }
    }
    @EventHandler public void onFood(FoodLevelChangeEvent e) { e.setCancelled(true); e.getEntity().setFoodLevel(20); }
    @EventHandler public void onDrop(PlayerDropItemEvent e) {
        if (pvz != null && e.getPlayer().getWorld().equals(pvz.w)) { pvz.onDrop(e); return; }
        if (!e.getPlayer().isOp() || sessions.containsKey(e.getPlayer().getUniqueId())) e.setCancelled(true);
    }
    @EventHandler public void onSwap(PlayerSwapHandItemsEvent e) { e.setCancelled(true); }
    @EventHandler public void onBreak(BlockBreakEvent e) { if (isOurWorld(e.getBlock().getWorld()) && e.getPlayer().getGameMode() != org.bukkit.GameMode.CREATIVE) e.setCancelled(true); }
    @EventHandler public void onPlace(BlockPlaceEvent e) { if (isOurWorld(e.getBlock().getWorld()) && e.getPlayer().getGameMode() != org.bukkit.GameMode.CREATIVE) e.setCancelled(true); }
    private boolean isOurWorld(World w) { return w.equals(dobro) || w.equals(sklad) || (pvz != null && w.equals(pvz.w)); }

    @EventHandler
    public void onStopSpectating(PlayerStopSpectatingEntityEvent e) {
        Session s = sessions.get(e.getPlayer().getUniqueId());
        if (s != null && s.stage == Session.Stage.FLYOVER) e.setCancelled(true); // смотри экскурсию, не отвлекайся
    }

    @EventHandler
    public void onFallingLand(EntityChangeBlockEvent e) {
        if (e.getEntity() instanceof FallingBlock fb && fb.getScoreboardTags().contains("dobro_drop")) {
            e.setCancelled(true);
            fb.getWorld().spawnParticle(org.bukkit.Particle.POOF, fb.getLocation(), 6, 0.3, 0.2, 0.3, 0.01);
            fb.getWorld().playSound(fb.getLocation(), org.bukkit.Sound.BLOCK_WOOD_BREAK, 0.7f, 0.8f);
            fb.remove();
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onInteractEntity(PlayerInteractEntityEvent e) {
        Entity en = e.getRightClicked();
        if (pvz != null && en.getScoreboardTags().contains("pvz")) {
            e.setCancelled(true);
            if (e.getHand() == EquipmentSlot.HAND) pvz.onEntityClick(e.getPlayer(), en);
            return;
        }
        if (en.getScoreboardTags().contains("dobro_dirt")) {
            e.setCancelled(true);
            if (e.getHand() != EquipmentSlot.HAND) return;
            Session s = sessions.get(e.getPlayer().getUniqueId());
            if (s != null) s.onDirtClick(en);
            return;
        }
        if (!en.getScoreboardTags().contains("dobro_npc") && !en.getScoreboardTags().contains("dobro_employee")) return;
        e.setCancelled(true);
        if (e.getHand() != EquipmentSlot.HAND) return;
        Session s = sessions.get(e.getPlayer().getUniqueId());
        if (s == null) return;
        if (en.getScoreboardTags().contains("dobro_employee")) {
            e.getPlayer().sendMessage(Component.text("[Сотрудник склада] ", NamedTextColor.GRAY).append(Component.text("...", NamedTextColor.DARK_GRAY)));
            return;
        }
        for (int i = 0; i < Build.CELLS; i++) {
            if (en.equals(build.cellClerks[i])) { s.onClerkClick(i, e.getPlayer().getInventory().getItemInMainHand()); return; }
            if (en.equals(build.citizensB[i])) {
                e.getPlayer().sendMessage(Component.text("[Гражданин Б] ", NamedTextColor.GRAY).append(Component.text("*тяжело дышит. своим воздухом*", NamedTextColor.WHITE)));
                return;
            }
        }
        if (en.equals(s.karen)) { s.onKarenClick(); return; }
        if (en.equals(s.boss)) { s.onBossClick(e.getPlayer().getInventory().getItemInMainHand()); return; }
        if (en instanceof Villager && build.queueVillagers.contains(en)) {
            e.getPlayer().sendMessage(Component.text("[Житель в очереди] ", NamedTextColor.GRAY).append(Component.text("Я только спросить.", NamedTextColor.WHITE)));
        }
    }

    @EventHandler
    public void onAttackDirt(io.papermc.paper.event.player.PrePlayerAttackEntityEvent e) {
        if (!e.getAttacked().getScoreboardTags().contains("dobro_dirt")) return;
        e.setCancelled(true);
        Session s = sessions.get(e.getPlayer().getUniqueId());
        if (s != null) s.onDirtClick(e.getAttacked());
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onInteract(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getClickedBlock() == null) return;
        Block b = e.getClickedBlock();
        if (pvz != null && b.getWorld().equals(pvz.w)) {
            if (e.getHand() == EquipmentSlot.HAND && b.getType() == Material.STONE_BUTTON
                    && b.getX() == pvz.b.button()[0] && b.getY() == pvz.b.button()[1] && b.getZ() == pvz.b.button()[2]) pvz.onButton(e.getPlayer());
            return;
        }
        if (!b.getWorld().equals(sklad)) return;
        Material m = b.getType();
        if (m != Material.BARREL && !m.name().endsWith("SHULKER_BOX")) return;
        e.setCancelled(true);
        if (e.getHand() != EquipmentSlot.HAND) return;
        Session s = sessions.get(e.getPlayer().getUniqueId());
        if (s != null) s.onShelfClick(b);
    }

    // чужие посылки в ячейках
    public static final class JunkHolder implements InventoryHolder {
        Inventory inv;
        @Override public Inventory getInventory() { return inv; }
    }
    private static final String[] NAMES = {"Гражданин А", "Гражданин Б", "Гражданин В", "Гражданка Г", "Житель №47", "ООО «Рога и копыта»", "Морти", "Бабка с 3-го этажа"};
    private static final String[] WHAT = {"Носки (1 шт.)", "Чехол для чехла", "Воздух (возврат)", "Кирпич декоративный", "Подставка под подставку",
            "Ничего (предзаказ)", "Коробка от коробки", "Пульт от пульта", "Половинка хлеба"};
    public void openJunk(Player p, Block b) {
        JunkHolder h = new JunkHolder();
        String cellName = "Стеллаж " + Math.floorDiv(b.getX(), 20) + "/" + Math.floorDiv(b.getZ(), 5) + ", ярус " + (b.getY() - Gens.FLOOR);
        Inventory inv = Bukkit.createInventory(h, 27, Component.text(cellName + " · чужие заказы"));
        h.inv = inv;
        Random r = new Random(Gens.hash(b.getX(), b.getY(), b.getZ()));
        int n = 2 + r.nextInt(7);
        for (int i = 0; i < n; i++) {
            ItemStack it = new ItemStack(r.nextInt(4) == 0 ? Material.BUNDLE : Material.BROWN_SHULKER_BOX);
            ItemMeta m = it.getItemMeta();
            m.displayName(Component.text("Заказ " + (1000 + r.nextInt(9000)) + "-" + (10 + r.nextInt(90)), NamedTextColor.WHITE).decoration(TextDecoration.ITALIC, false));
            m.lore(List.of(Component.text("Получатель: " + NAMES[r.nextInt(NAMES.length)], NamedTextColor.GRAY),
                    Component.text("Содержимое: " + WHAT[r.nextInt(WHAT.length)], NamedTextColor.DARK_GRAY)));
            it.setItemMeta(m);
            inv.setItem(r.nextInt(27), it);
        }
        p.openInventory(inv);
        p.playSound(b.getLocation(), org.bukkit.Sound.BLOCK_BARREL_OPEN, 0.8f, 0.9f + rnd.nextFloat() * 0.2f);
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        InventoryHolder h = e.getView().getTopInventory().getHolder(false);
        if (h instanceof Session.LayerHolder lh) {
            e.setCancelled(true);
            if (e.getClickedInventory() == e.getView().getTopInventory()) lh.s.onLayerClick(e.getRawSlot());
        } else if (h instanceof JunkHolder) {
            e.setCancelled(true);
        }
    }
    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        InventoryHolder h = e.getView().getTopInventory().getHolder(false);
        if (h instanceof Session.LayerHolder || h instanceof JunkHolder) e.setCancelled(true);
    }

    // ---------------- команды ----------------
    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        String name = cmd.getName().toLowerCase();
        if (name.equals("find_this_parcel") || name.equals("unfind_this_parcel")) {
            if (!(sender instanceof Player p)) return true;
            Session s = sessions.get(p.getUniqueId());
            if (s == null) return true;
            if (name.startsWith("find")) s.doFind(); else s.doUnfind();
            return true;
        }
        if (name.equals("pvz")) {
            if (pvz == null) { sender.sendMessage("ПВЗ не запущен, смотри консоль"); return true; }
            String sub = args.length > 0 ? args[0].toLowerCase() : "";
            boolean admin = sender.hasPermission("dobro.admin");
            switch (sub) {
                case "" -> {
                    if (!(sender instanceof Player p)) return true;
                    Session s = sessions.remove(p.getUniqueId());
                    if (s != null) s.destroy();
                    pvz.join(p);
                }
                case "leave" -> { if (sender instanceof Player p) pvz.leave(p); }
                case "info" -> sender.sendMessage(pvz.info());
                case "orders" -> { if (admin) sender.sendMessage(pvz.debugOrders()); }
                case "truck" -> { if (admin) sender.sendMessage(pvz.forceTruck()); }
                case "stock" -> { if (admin) sender.sendMessage("Разложено по ячейкам: " + pvz.stockAll()); }
                case "inspect" -> { if (admin) sender.sendMessage(pvz.forceInspection()); }
                case "angry" -> { if (admin) { pvz.forceAngry(); sender.sendMessage("Кто-то разозлился"); } }
                case "osha" -> { if (admin) sender.sendMessage(pvz.startOsha()); }
                case "vandalism" -> {
                    if (!admin) return true;
                    int n = 0;
                    if (args.length > 1) { try { n = Integer.parseInt(args[1]); } catch (NumberFormatException ignored) { } sender.sendMessage(pvz.startVandals(n)); }
                    else sender.sendMessage(pvz.startVandals());
                }
                case "casino" -> {      // нигде не показываем: ни в справке, ни в подсказках первого уровня
                    if (!admin) return true;
                    if (args.length >= 3 && args[1].equalsIgnoreCase("rig") && args[2].equalsIgnoreCase("list")) sender.sendMessage(pvz.casino.rigList());
                    else if (args.length == 5 && args[1].equalsIgnoreCase("rig")) sender.sendMessage(pvz.casino.rig(args[2], args[3], args[4]));
                    else if (args.length >= 2 && args[1].equalsIgnoreCase("no-inv-drop")) sender.sendMessage(pvz.setDropMode(args.length > 2 ? args[2].toLowerCase() : ""));
                    else if (args.length == 2 && args[1].equalsIgnoreCase("vacuum")) sender.sendMessage(pvz.vacuum(sender instanceof Player p ? p : null, false));
                    else sender.sendMessage("/pvz casino no-inv-drop <casino|drop-one|drop-all|drop-nuke>  ·  /pvz casino vacuum\n/pvz casino rig <wheel|slots|roulette> <ник> <результат|off>  или  /pvz casino rig list");
                }
                case "thief" -> { if (admin) sender.sendMessage(pvz.forceThief()); }
                case "flood" -> { if (admin) sender.sendMessage(pvz.startFlood()); }
                case "boom" -> { if (admin) sender.sendMessage(pvz.startBoom()); }
                case "school" -> { if (admin) sender.sendMessage(pvz.startSchool()); }
                case "credit" -> { if (admin) sender.sendMessage(pvz.startBanker()); }
                case "collectors" -> { if (admin) sender.sendMessage(pvz.startCollectors()); }
                case "loan" -> {
                    if (!admin) return true;
                    try { sender.sendMessage(pvz.setLoan(Integer.parseInt(args[1]))); } catch (Exception ex) { sender.sendMessage("/pvz loan <сколько должны>"); }
                }
                case "hack" -> { if (admin) sender.sendMessage(pvz.startHack()); }
                case "zarplata" -> { if (admin) sender.sendMessage(pvz.startWages()); }
                case "goat" -> { if (admin) sender.sendMessage(pvz.startGoat()); }
                case "blackout" -> { if (admin) sender.sendMessage(pvz.startBlackout()); }
                case "nointernet" -> { if (admin) sender.sendMessage(pvz.startNoInternet()); }
                case "strike" -> { if (admin) sender.sendMessage(pvz.startStrike()); }
                case "open" -> { if (admin) sender.sendMessage(pvz.skipTo(true)); }
                case "close" -> { if (admin) sender.sendMessage(pvz.skipTo(false)); }
                case "customer" -> {
                    if (!admin) return true;
                    String what = args.length > 1 ? args[1].toLowerCase() : "";
                    if (what.equals("ponos")) sender.sendMessage(pvz.startPonos());
                    else if (what.equals("spawn")) {
                        int n = 0;
                        try { n = Integer.parseInt(args.length > 2 ? args[2] : "0"); } catch (NumberFormatException ignored) { }
                        sender.sendMessage(pvz.cmdSpawn(n));
                    } else sender.sendMessage(pvz.cmdWave());
                }
                case "reset" -> { if (admin) { pvz.resetProgress(); sender.sendMessage("Прогресс ПВЗ сброшен"); } }
                case "emeralds" -> {
                    if (!admin || args.length < 3) return true;
                    int n;
                    try { n = Math.min(1_000_000_000, Integer.parseInt(args[2])); } catch (NumberFormatException ex) { sender.sendMessage("/pvz emeralds <ник> <сколько>"); return true; }
                    Player t = Bukkit.getPlayerExact(args[1]);
                    var off = t != null ? t : Bukkit.getOfflinePlayerIfCached(args[1]);
                    if (t != null) pvz.credit(t, n); else if (off != null) { pvz.bankAdd(off.getUniqueId(), n); pvz.save(); }
                    sender.sendMessage(off == null ? "Не знаю такого игрока" : "Выдал " + n + " для " + off.getName());
                }
                default -> sender.sendMessage("/pvz — на смену · /pvz leave — уйти" + (admin ? " · open | close | customer [spawn <n> | ponos] | vandalism [n] | osha | blackout | nointernet | hack | flood | boom | thief | school | credit | collectors | loan <n> | strike | zarplata | goat | inspect | angry | truck | stock | info | orders | reset | emeralds <ник> <n>" : ""));
            }
            return true;
        }
        if (name.equals("world")) {
            if (args.length == 0) { sender.sendMessage("/world <ochered|domoy|turma|sklad|tualety|kozel|wc|titry|main> [игрок]"); return true; }
            Player target = args.length >= 2 ? Bukkit.getPlayerExact(args[1]) : (sender instanceof Player pp ? pp : null);
            if (target == null) { sender.sendMessage("Нет такого игрока"); return true; }
            Location to = place(args[0]);
            if (to == null) { sender.sendMessage("Не знаю такого места. Есть: ochered, domoy, turma, sklad, tualety, kozel, wc, titry, main"); return true; }
            Session s = sessions.remove(target.getUniqueId());
            if (s != null) { s.destroy(); target.sendMessage(Component.text("[Добро] Кинул тебя в спектатора, чтобы плагин не утащил обратно.", NamedTextColor.GRAY)); }
            if (!exempt(target)) target.setGameMode(GameMode.SPECTATOR);
            target.teleport(to);
            return true;
        }
        if (!name.equals("dobro")) return false;
        if (args.length == 0) { sender.sendMessage("/dobro stage <queue|fall|flyover|prison|verdict|pvz> [игрок] | info | rebuild | dump <мир> x1 y1 z1 x2 y2 z2 <файл>"); return true; }
        switch (args[0].toLowerCase()) {
            case "info" -> { for (Session s : sessions.values()) sender.sendMessage(s.info()); }
            case "rebuild" -> { build.buildAll(); sender.sendMessage("Перестроено."); }
            case "becheck" -> {
                int sh = 0, be = 0, bar = 0;
                for (int x = 96; x < 128; x++) for (int z = 96; z < 128; z++) for (int y = Gens.FLOOR + 1; y <= Gens.FLOOR + 5; y++) {
                    Block b = sklad.getBlockAt(x, y, z);
                    if (b.getType().name().endsWith("SHULKER_BOX")) { sh++; if (b.getState() instanceof org.bukkit.block.ShulkerBox) be++; }
                    if (b.getType() == Material.BARREL) bar++;
                }
                sender.sendMessage("шалкеров " + sh + ", с блок-энтити " + be + ", бочек " + bar);
            }
            case "stage" -> {
                if (args.length < 2) return false;
                Player target = args.length >= 3 ? Bukkit.getPlayerExact(args[2]) : (sender instanceof Player pp ? pp : null);
                if (target == null) { sender.sendMessage("Нет такого игрока"); return true; }
                Session s = sessions.get(target.getUniqueId());
                if (s == null) return true;
                switch (args[1].toLowerCase()) {
                    case "queue" -> s.startQueue(false);
                    case "fall" -> s.startFall();
                    case "flyover" -> s.startFlyover();
                    case "prison" -> s.startPrison();
                    case "verdict" -> { s.startPrison(); s.startVerdict(); }
                    case "pvz" -> s.startPvz();
                    case "toilets" -> s.startToilets();
                    case "run" -> s.startRun();
                    case "gym" -> { s.startRun(); s.startGym(); }
                    case "pee" -> s.startPee();
                    case "credits" -> s.startCredits();
                    default -> sender.sendMessage("Не знаю такую стадию");
                }
            }
            case "savestruct" -> {
                // /dobro savestruct <мир> x1 y1 z1 x2 y2 z2 <имя> [entities]
                if (args.length < 9) { sender.sendMessage("/dobro savestruct <мир> x1 y1 z1 x2 y2 z2 <имя> [entities]"); return true; }
                World w = Bukkit.getWorld(args[1]);
                if (w == null) { sender.sendMessage("Нет мира"); return true; }
                int x1 = Integer.parseInt(args[2]), y1 = Integer.parseInt(args[3]), z1 = Integer.parseInt(args[4]);
                int x2 = Integer.parseInt(args[5]), y2 = Integer.parseInt(args[6]), z2 = Integer.parseInt(args[7]);
                org.bukkit.Location a = new org.bukkit.Location(w, Math.min(x1, x2), Math.min(y1, y2), Math.min(z1, z2));
                org.bukkit.Location b = new org.bukkit.Location(w, Math.max(x1, x2) + 1, Math.max(y1, y2) + 1, Math.max(z1, z2) + 1);
                org.bukkit.structure.Structure st = Bukkit.getStructureManager().createStructure();
                st.fill(a, b, args.length >= 10 && args[9].equalsIgnoreCase("entities"));
                File f = new File(getDataFolder(), "structures/" + args[8] + ".nbt");
                f.getParentFile().mkdirs();
                try { Bukkit.getStructureManager().saveStructure(f, st); }
                catch (Exception ex) { sender.sendMessage("Ошибка: " + ex); return true; }
                sender.sendMessage("Сохранил " + f.getPath() + " размер " + st.getSize());
            }
            case "dump" -> {
                if (args.length < 9) return false;
                World w = Bukkit.getWorld(args[1]);
                if (w == null) { sender.sendMessage("Нет мира"); return true; }
                int x1 = Integer.parseInt(args[2]), y1 = Integer.parseInt(args[3]), z1 = Integer.parseInt(args[4]);
                int x2 = Integer.parseInt(args[5]), y2 = Integer.parseInt(args[6]), z2 = Integer.parseInt(args[7]);
                File f = new File(getDataFolder(), args[8]);
                int cnt = 0;
                try (PrintWriter out = new PrintWriter(f, "UTF-8")) {
                    for (int x = Math.min(x1, x2); x <= Math.max(x1, x2); x++)
                        for (int y = Math.min(y1, y2); y <= Math.max(y1, y2); y++)
                            for (int z = Math.min(z1, z2); z <= Math.max(z1, z2); z++) {
                                Block b = w.getBlockAt(x, y, z);
                                if (b.getType().isAir()) continue;
                                out.println(x + " " + y + " " + z + " " + b.getBlockData().getAsString());
                                cnt++;
                            }
                    for (Entity en : w.getEntities()) {
                        org.bukkit.Location l = en.getLocation();
                        if (en instanceof Villager && l.getX() >= Math.min(x1, x2) && l.getX() <= Math.max(x1, x2) + 1 && l.getY() >= Math.min(y1, y2) && l.getY() <= Math.max(y1, y2) + 1
                                && l.getZ() >= Math.min(z1, z2) && l.getZ() <= Math.max(z1, z2) + 1)
                            out.println("E " + l.getX() + " " + l.getY() + " " + l.getZ() + " villager " + l.getYaw());
                    }
                } catch (Exception ex) { sender.sendMessage("Ошибка: " + ex); return true; }
                sender.sendMessage("Сдамплено " + cnt + " блоков в " + f.getName());
            }
            default -> { return false; }
        }
        return true;
    }
}
