package tr.novaris.novarisac;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public class NovarisAC extends JavaPlugin implements Listener {

    private final Map<UUID, Integer> violations = new HashMap<>();
    private final Map<UUID, Long> lastHitTime = new HashMap<>();
    private final Map<UUID, Integer> airTicks = new HashMap<>();

    @Override
    public void onEnable() {
        Bukkit.getPluginManager().registerEvents(this, this);
        getLogger().info("NovarisAC v1.0 aktif edildi!");
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (command.getName().equalsIgnoreCase("novarisac")) {
            sender.sendMessage("§b§lNovarisAC §8» §aKoruma aktif! §7(v1.0 - 1.21.8)");
            return true;
        }
        return false;
    }

    // 1. REACH & AUTOCLICKER (CPS) KONTROLÜ
    @EventHandler
    public void onCombat(EntityDamageByEntityEvent event) {
        if (!(event.getDamager() instanceof Player attacker)) return;
        if (attacker.hasPermission("novarisac.bypass")) return;
        if (attacker.getGameMode() == GameMode.CREATIVE) return;

        // Reach Kontrolü (3.4 blok üzeri şüpheli vuruş)
        double distance = attacker.getEyeLocation().distance(event.getEntity().getLocation());
        if (distance > 3.55) {
            event.setCancelled(true);
            flag(attacker, "Reach", String.format("%.2f blok", distance), 2);
            return;
        }

        // Hızlı Vuruş / AutoClicker Kontrolü (20+ CPS engeli)
        long now = System.currentTimeMillis();
        long last = lastHitTime.getOrDefault(attacker.getUniqueId(), 0L);
        if (now - last < 45) { // 45ms altı insanüstü tıklama hızı
            event.setCancelled(true);
            flag(attacker, "AutoClicker/KillAura", (1000 / Math.max(1, (now - last))) + " CPS", 1);
        }
        lastHitTime.put(attacker.getUniqueId(), now);
    }

    // 2. FLY (HAVADA SÜZÜLME) KONTROLÜ
    @EventHandler
    public void onMove(PlayerMoveEvent event) {
        Player player = event.getPlayer();
        if (player.hasPermission("novarisac.bypass")) return;
        if (player.getAllowFlight() || player.isGliding() || player.isInsideVehicle()) {
            airTicks.put(player.getUniqueId(), 0);
            return;
        }

        // Oyuncu havadaysa ve yukarı/yatay süzülüyorsa
        Material blockBelow = player.getLocation().subtract(0, 0.5, 0).getBlock().getType();
        if (blockBelow == Material.AIR && event.getTo().getY() >= event.getFrom().getY()) {
            int ticks = airTicks.getOrDefault(player.getUniqueId(), 0) + 1;
            airTicks.put(player.getUniqueId(), ticks);

            if (ticks > 25) { // ~1.25 saniyeden uzun havada asılı kalma
                event.setTo(event.getFrom());
                flag(player, "Fly / Hover", ticks + " tick", 2);
            }
        } else {
            airTicks.put(player.getUniqueId(), 0);
        }
    }

    // UYARI VE CEZA SİSTEMİ
    private void flag(Player player, String check, String info, int addVl) {
        UUID uuid = player.getUniqueId();
        int vl = violations.getOrDefault(uuid, 0) + addVl;
        violations.put(uuid, vl);

        String alertMsg = "§b§lNovarisAC §8» §f" + player.getName() + " §7şüpheli: §c" + check + " §8(§e" + info + "§8) §8[§cVL:" + vl + "§8]";
        for (Player staff : Bukkit.getOnlinePlayers()) {
            if (staff.hasPermission("novarisac.alerts")) {
                staff.sendMessage(alertMsg);
            }
        }

        // 15 Uyarı puanına ulaşınca sunucudan at
        if (vl >= 15) {
            violations.remove(uuid);
            Bukkit.getScheduler().runTask(this, () ->
                player.kickPlayer("§b§lNovarisAC\n\n§cHile kullanımı tespit edildi! (" + check + ")")
            );
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        violations.remove(uuid);
        lastHitTime.remove(uuid);
        airTicks.remove(uuid);
    }
}
