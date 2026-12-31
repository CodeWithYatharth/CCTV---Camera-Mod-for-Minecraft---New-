package me.cctv;

import org.bukkit.attribute.Attribute;
import io.papermc.paper.datacomponent.item.ResolvableProfile;
import net.kyori.adventure.text.Component;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.command.*;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import java.util.*;

public class CCTV extends JavaPlugin implements Listener {
    private static final Material CAMERA = Material.OBSERVER, MONITOR = Material.LODESTONE;
    private NamespacedKey typeKey, backKey;
    private final Map<UUID, String> viewing = new HashMap<>();
    private static final double[] ZOOM = {0.0, 0.05, 0.1, 0.2}; // chhota = zyada zoom
    private final Map<UUID, Integer> zoom = new HashMap<>();
    private final Map<UUID, Location> spots = new HashMap<>();
    private final Map<UUID, Entity> bodies = new HashMap<>();
    private final Map<UUID, String> linking = new HashMap<>();

    private static class Menu implements InventoryHolder {
        final List<String> cams = new ArrayList<>();
        Inventory inv;
        public Inventory getInventory() { return inv; }
    }

    @Override public void onEnable() {
        typeKey = new NamespacedKey(this, "type");
        backKey = new NamespacedKey(this, "back");
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getScheduler().runTaskTimer(this, this::watch, 1, 1);
    }

    @Override public void onDisable() {
        for (UUID id : new ArrayList<>(viewing.keySet())) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) stop(p);
        }
    }

    private ItemStack item(String type, Material m, String name) {
        ItemStack it = new ItemStack(m);
        ItemMeta meta = it.getItemMeta();
        meta.displayName(Component.text(name));
        meta.getPersistentDataContainer().set(typeKey, PersistentDataType.STRING, type);
        it.setItemMeta(meta);
        return it;
    }

    @Override public boolean onCommand(CommandSender s, Command c, String label, String[] args) {
        if (!(s instanceof Player p)) return true;
        ItemStack cams = item("camera", CAMERA, "CCTV Camera");
        cams.setAmount(8);
        p.getInventory().addItem(cams, item("monitor", MONITOR, "CCTV Monitor"));
        return true;
    }

    private static String key(Block b) {
        return b.getWorld().getName() + "," + b.getX() + "," + b.getY() + "," + b.getZ();
    }

    @EventHandler(ignoreCancelled = true)
    public void place(BlockPlaceEvent e) {
        ItemMeta meta = e.getItemInHand().getItemMeta();
        if (meta == null) return;
        String type = meta.getPersistentDataContainer().get(typeKey, PersistentDataType.STRING);
        if (type == null) return;
        String k = key(e.getBlockPlaced());
        if (type.equals("camera")) {
            getConfig().set("cameras." + k + ".yaw", e.getPlayer().getLocation().getYaw() + 180);
            getConfig().set("cameras." + k + ".pitch", 20);
        } else {
            getConfig().set("monitors." + k, new ArrayList<String>());
        }
        saveConfig();
    }

    @EventHandler(ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        String k = key(e.getBlock());
        boolean cam = getConfig().contains("cameras." + k);
        if (!cam && !getConfig().contains("monitors." + k)) return;
        getConfig().set((cam ? "cameras." : "monitors.") + k, null);
        saveConfig();
        e.setDropItems(false);
        e.getBlock().getWorld().dropItemNaturally(e.getBlock().getLocation(),
            cam ? item("camera", CAMERA, "CCTV Camera") : item("monitor", MONITOR, "CCTV Monitor"));
    }

    private boolean ours(Block b) {
        return getConfig().contains("cameras." + key(b)) || getConfig().contains("monitors." + key(b));
    }
    @EventHandler public void explode(EntityExplodeEvent e) { e.blockList().removeIf(this::ours); }
    @EventHandler public void blockExplode(BlockExplodeEvent e) { e.blockList().removeIf(this::ours); }
    @EventHandler public void push(BlockPistonExtendEvent e) { if (e.getBlocks().stream().anyMatch(this::ours)) e.setCancelled(true); }
    @EventHandler public void pull(BlockPistonRetractEvent e) { if (e.getBlocks().stream().anyMatch(this::ours)) e.setCancelled(true); }

    @EventHandler
    public void click(PlayerInteractEvent e) {
        Player p = e.getPlayer();
        if (viewing.containsKey(p.getUniqueId())) { e.setCancelled(true); return; }
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getHand() != EquipmentSlot.HAND) return;
        String k = key(e.getClickedBlock());
        if (getConfig().contains("monitors." + k)) {
            e.setCancelled(true);
            if (p.isSneaking()) {
                linking.put(p.getUniqueId(), k);
                p.sendMessage("Link mode ON: ab har camera par right-click karo. Khatam hone par monitor kholo.");
            } else {
                linking.remove(p.getUniqueId());
                open(p, k);
            }
        } else if (getConfig().contains("cameras." + k)) {
            String mon = linking.get(p.getUniqueId());
            if (mon == null || !getConfig().contains("monitors." + mon)) return;
            e.setCancelled(true);
            List<String> list = getConfig().getStringList("monitors." + mon);
            if (!list.contains(k) && list.size() < 54) list.add(k);
            getConfig().set("monitors." + mon, list);
            saveConfig();
            p.sendMessage("Camera connected! Total: " + list.size());
        }
    }

    private void open(Player p, String mon) {
        Menu menu = new Menu();
        menu.inv = Bukkit.createInventory(menu, 54, Component.text("CCTV Monitor"));
        for (String k : getConfig().getStringList("monitors." + mon)) {
            if (!getConfig().contains("cameras." + k)) continue;
            menu.inv.setItem(menu.cams.size(), item("icon", CAMERA, "Camera " + (menu.cams.size() + 1) + " (" + k + ")"));
            menu.cams.add(k);
        }
        p.openInventory(menu.inv);
    }

    @EventHandler
    public void menuClick(InventoryClickEvent e) {
        if (!(e.getInventory().getHolder() instanceof Menu menu)) return;
        e.setCancelled(true);
        int slot = e.getRawSlot();
        if (slot < 0 || slot >= menu.cams.size()) return;
        Player p = (Player) e.getWhoClicked();
        String k = menu.cams.get(slot);
        getServer().getScheduler().runTask(this, () -> { p.closeInventory(); view(p, k); });
    }

    private void view(Player p, String k) {
        String[] a = k.split(",");
        World w = Bukkit.getWorld(a[0]);
        if (w == null || !getConfig().contains("cameras." + k) || viewing.containsKey(p.getUniqueId())) return;
        float yaw = (float) getConfig().getDouble("cameras." + k + ".yaw");
        float pitch = (float) getConfig().getDouble("cameras." + k + ".pitch");
        Location l = new Location(w, Integer.parseInt(a[1]) + 0.5, Integer.parseInt(a[2]) + 0.5, Integer.parseInt(a[3]) + 0.5, yaw, pitch);
        double r = Math.toRadians(yaw);
        l.add(-Math.sin(r) * 0.75, 0, Math.cos(r) * 0.75);

        Location b = p.getLocation();
        p.getPersistentDataContainer().set(backKey, PersistentDataType.STRING, b.getWorld().getName() + "," + b.getX() + ","
            + b.getY() + "," + b.getZ() + "," + b.getYaw() + "," + b.getPitch() + "," + p.getGameMode());
        bodies.put(p.getUniqueId(), b.getWorld().spawn(b, Mannequin.class, m -> {
            m.setPersistent(false);
            m.setImmovable(true);
            m.setProfile(ResolvableProfile.resolvableProfile(p.getPlayerProfile()));
            m.customName(Component.text(p.getName()));
            m.setCustomNameVisible(true);
            m.getEquipment().setArmorContents(p.getInventory().getArmorContents());
            m.getEquipment().setItemInMainHand(p.getInventory().getItemInMainHand());
        }));
        p.setGameMode(GameMode.ADVENTURE);
        l.subtract(0, p.getEyeHeight(true), 0); // aankh camera ki jagah par aaye
        p.teleport(l);
        p.setAllowFlight(true);
        p.setFlying(true);
        p.setFlySpeed(0);
        p.setInvisible(true);
        p.setInvulnerable(true);
        p.setCollidable(false);
        viewing.put(p.getUniqueId(), k);
        spots.put(p.getUniqueId(), l);
        zoom.put(p.getUniqueId(), 2);
        p.sendMessage("Mouse = ghumao, Scroll = Zoom, Shift = bahar aao");
    }

    // Player ko camera par rokna aur Shift se bahar nikalna
    private void watch() {
        for (UUID id : new ArrayList<>(viewing.keySet())) {
            Player p = Bukkit.getPlayer(id);
            if (p == null) continue;
            if (p.getCurrentInput().isSneak()) { stop(p); continue; }
            Location spot = spots.get(id), now = p.getLocation();
            p.setFlying(true);
            if (now.getWorld() != spot.getWorld() || now.distanceSquared(spot) > 0.01) {
                Location back = spot.clone();
                back.setYaw(now.getYaw());
                back.setPitch(now.getPitch());
                p.teleport(back);
            }
        }
    }

    @EventHandler
    public void scroll(PlayerItemHeldEvent e) {
        Player p = e.getPlayer();
        if (!viewing.containsKey(p.getUniqueId())) return;
        e.setCancelled(true);
        int diff = e.getNewSlot() - e.getPreviousSlot();
        if (diff > 4) diff -= 9;
        if (diff < -4) diff += 9;
        int level = Math.max(0, Math.min(ZOOM.length - 1, zoom.get(p.getUniqueId()) + Integer.signum(diff)));
        zoom.put(p.getUniqueId(), level);
        p.getAttribute(Attribute.MOVEMENT_SPEED).setBaseValue(ZOOM[level]);
    }

    @EventHandler
    public void drop(PlayerDropItemEvent e) { if (viewing.containsKey(e.getPlayer().getUniqueId())) e.setCancelled(true); }
    @EventHandler
    public void swap(PlayerSwapHandItemsEvent e) { if (viewing.containsKey(e.getPlayer().getUniqueId())) e.setCancelled(true); }
    @EventHandler
    public void touch(PlayerInteractEntityEvent e) { if (viewing.containsKey(e.getPlayer().getUniqueId())) e.setCancelled(true); }

    private void stop(Player p) {
        String k = viewing.remove(p.getUniqueId());
        spots.remove(p.getUniqueId());
        zoom.remove(p.getUniqueId());
        if (k != null && getConfig().contains("cameras." + k)) {
            getConfig().set("cameras." + k + ".yaw", p.getLocation().getYaw());
            getConfig().set("cameras." + k + ".pitch", p.getLocation().getPitch());
            saveConfig();
        }
        restore(p);
        Entity body = bodies.remove(p.getUniqueId());
        if (body != null) body.remove();
    }

    private void restore(Player p) {
        String s = p.getPersistentDataContainer().get(backKey, PersistentDataType.STRING);
        if (s == null) return;
        p.getAttribute(Attribute.MOVEMENT_SPEED).setBaseValue(0.1);
        p.setFlySpeed(0.1f);
        p.setFlying(false);
        p.setAllowFlight(false);
        p.setInvisible(false);
        p.setInvulnerable(false);
        p.setCollidable(true);
        String[] a = s.split(",");
        World w = Bukkit.getWorld(a[0]);
        if (w == null) w = Bukkit.getWorlds().get(0);
        p.teleport(new Location(w, Double.parseDouble(a[1]), Double.parseDouble(a[2]), Double.parseDouble(a[3]),
            Float.parseFloat(a[4]), Float.parseFloat(a[5])));
        p.setGameMode(GameMode.valueOf(a[6]));
        p.getPersistentDataContainer().remove(backKey);
    }

    // Character par hit hua to player camera se bahar aa jayega
    @EventHandler
    public void bodyHit(EntityDamageEvent e) {
        for (Map.Entry<UUID, Entity> en : bodies.entrySet()) {
            if (!en.getValue().equals(e.getEntity())) continue;
            e.setCancelled(true);
            Player p = Bukkit.getPlayer(en.getKey());
            if (p != null) getServer().getScheduler().runTask(this, () -> stop(p));
            return;
        }
    }

    @EventHandler public void quit(PlayerQuitEvent e) { linking.remove(e.getPlayer().getUniqueId()); stop(e.getPlayer()); }
    @EventHandler public void join(PlayerJoinEvent e) { restore(e.getPlayer()); }
}
