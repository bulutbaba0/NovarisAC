package tr.novaris.novarisac;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import org.bukkit.*;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Llama;
import org.bukkit.entity.LlamaSpit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Vector;

import java.time.Duration;
import java.util.*;

public class NovarisAC extends JavaPlugin implements Listener {

    private final Map<UUID, Integer> violations = new HashMap<>();
    private final Map<UUID, Long> lastHitTime = new HashMap<>();
    private final Map<UUID, Integer> airTicks = new HashMap<>();
    private final Map<UUID, Long> lastFireworkBoost = new HashMap<>();
    private final Map<UUID, Float> lastYaw = new HashMap<>();
    private final Map<UUID, Location> lockedLocations = new HashMap<>();
    private final Set<UUID> acLlamas = new HashSet<>();

    @Override
    public void onEnable() {
        Bukkit.getPluginManager().registerEvents(this, this);
        getLogger().info("NovarisAC v2.3 (LiteBans + Uçuran Lama Ban Sistemi) aktif edildi!");
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (command.getName().equalsIgnoreCase("novarisac")) {
            sender.sendMessage("§b§lNovarisAC §8» §aGelişmiş Koruma & LiteBans Lama Sistemi aktif! §7(v2.3)");
            return true;
        }
        return false;
    }

    @EventHandler
    public void onFireworkUse(PlayerInteractEvent event) {
        Player player = event.getPlayer();
        if (player.isGliding() && event.getItem() != null) {
            Material type = event.getItem().getType();
            if (type == Material.FIREWORK_ROCKET || type == Material.WIND_CHARGE) {
                lastFireworkBoost.put(player.getUniqueId(), System.currentTimeMillis());
            }
        }
    }

    // 1. REACH, AUTOCLICKER, KILLAURA & ELYTRA TARGET COMBAT KONTROLÜ
    @EventHandler
    public void onCombat(EntityDamageByEntityEvent event) {
        if (acLlamas.contains(event.getDamager().getUniqueId())) {
            event.setCancelled(true);
            return;
        }
        if (event.getDamager() instanceof LlamaSpit spit && spit.getShooter() instanceof Entity shooter) {
            if (acLlamas.contains(shooter.getUniqueId())) {
                event.setCancelled(true);
                return;
            }
        }

        if (!(event.getDamager() instanceof Player attacker)) return;
        if (lockedLocations.containsKey(attacker.getUniqueId())) {
            event.setCancelled(true);
            return;
        }
        if (attacker.hasPermission("novarisac.bypass") || attacker.getGameMode() == GameMode.CREATIVE) return;

        double distance = attacker.getEyeLocation().distance(event.getEntity().getLocation());
        Vector toTarget = event.getEntity().getLocation().toVector().subtract(attacker.getLocation().toVector()).normalize();
        Vector direction = attacker.getLocation().getDirection().normalize();
        double dot = toTarget.dot(direction);

        // ELYTRA TARGET KONTROLÜ
        if (attacker.isGliding()) {
            if (distance > 3.65 || (distance > 1.5 && dot < 0.55)) {
                event.setCancelled(true);
                flag(attacker, "ElytraTarget", String.format("Mesafe: %.2f | Açı: %.2f", distance, dot), 4);
                return;
            }
        }

        // Reach Kontrolü
        if (distance > 3.55) {
            event.setCancelled(true);
            flag(attacker, "Reach", String.format("%.2f blok", distance), 3);
            return;
        }

        // KillAura Bakış Açısı Kontrolü
        if (distance > 1.8 && dot < 0.35) {
            event.setCancelled(true);
            flag(attacker, "KillAura (Açı)", "Bakmadan Vuruş", 3);
            return;
        }

        // AutoClicker Kontrolü
        long now = System.currentTimeMillis();
        long last = lastHitTime.getOrDefault(attacker.getUniqueId(), 0L);
        if (now - last < 45) {
            event.setCancelled(true);
            flag(attacker, "AutoClicker", (1000 / Math.max(1, (now - last))) + " CPS", 2);
        }
        lastHitTime.put(attacker.getUniqueId(), now);
    }

    // LAMALAR ASLA HASAR ALMAZ
    @EventHandler
    public void onLlamaDamage(EntityDamageEvent event) {
        if (acLlamas.contains(event.getEntity().getUniqueId())) {
            event.setCancelled(true);
        }
    }

    // 2. TAM HAREKET KİLİDİ, ELYTRA TARGET, FLY VE SPEED KONTROLÜ
    @EventHandler
    public void onMove(PlayerMoveEvent event) {
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();

        // CEZA ANİMASYONU SIRASINDA X, Y, Z TAMAMEN KİLİTLİ (Sadece etrafına bakabilir)
        if (lockedLocations.containsKey(uuid)) {
            Location locked = lockedLocations.get(uuid);
            if (event.getTo().getX() != locked.getX() || event.getTo().getY() != locked.getY() || event.getTo().getZ() != locked.getZ()) {
                Location freezeLoc = locked.clone();
                freezeLoc.setYaw(event.getTo().getYaw());
                freezeLoc.setPitch(event.getTo().getPitch());
                event.setTo(freezeLoc);
            }
            return;
        }

        if (player.hasPermission("novarisac.bypass") || player.getGameMode() == GameMode.CREATIVE || player.getGameMode() == GameMode.SPECTATOR) return;
        if (player.getAllowFlight() || player.isInsideVehicle()) {
            airTicks.put(uuid, 0);
            return;
        }

        double dx = event.getTo().getX() - event.getFrom().getX();
        double dy = event.getTo().getY() - event.getFrom().getY();
        double dz = event.getTo().getZ() - event.getFrom().getZ();
        double horizontalSpeed = Math.hypot(dx, dz);

        // ELYTRA TARGET HAREKET KONTROLÜ
        if (player.isGliding()) {
            airTicks.put(uuid, 0);
            long lastBoost = lastFireworkBoost.getOrDefault(uuid, 0L);
            boolean recentlyBoosted = (System.currentTimeMillis() - lastBoost) < 3500;

            if (!recentlyBoosted && dy > 0.65 && horizontalSpeed > 0.9) {
                event.setTo(event.getFrom());
                flag(player, "ElytraTarget (Boost)", String.format("Y:%.2f Hız:%.2f", dy, horizontalSpeed), 3);
                return;
            }

            float currentYaw = event.getTo().getYaw();
            float prevYaw = lastYaw.getOrDefault(uuid, currentYaw);
            float yawDiff = Math.abs(currentYaw - prevYaw);
            if (yawDiff > 180) yawDiff = 360 - yawDiff;
            lastYaw.put(uuid, currentYaw);

            if (yawDiff > 115 && horizontalSpeed > 0.85) {
                flag(player, "ElytraTarget (Snap)", String.format("%.0f° Dönüş", yawDiff), 3);
            }
            return;
        }

        // Normal Speed Kontrolü
        double maxSpeed = player.hasPotionEffect(PotionEffectType.SPEED) ? 0.95 : 0.72;
        if (horizontalSpeed > maxSpeed && player.getVelocity().getY() <= 0.1) {
            event.setTo(event.getFrom());
            flag(player, "Speed", String.format("%.2f hız", horizontalSpeed), 2);
            return;
        }

        // Fly / Hover Kontrolü
        Material blockBelow = player.getLocation().subtract(0, 0.5, 0).getBlock().getType();
        if (blockBelow == Material.AIR && dy >= 0) {
            int ticks = airTicks.getOrDefault(uuid, 0) + 1;
            airTicks.put(uuid, ticks);

            if (ticks > 25) {
                event.setTo(event.getFrom());
                flag(player, "Fly / Hover", ticks + " tick", 3);
            }
        } else {
            airTicks.put(uuid, 0);
        }
    }

    // UYARI VE LAMA BAN ŞOVU BAŞLATICI
    private void flag(Player player, String check, String info, int addVl) {
        UUID uuid = player.getUniqueId();
        if (lockedLocations.containsKey(uuid)) return;

        int vl = violations.getOrDefault(uuid, 0) + addVl;
        violations.put(uuid, vl);

        String alertMsg = "§b§lNovarisAC §8» §f" + player.getName() + " §7şüpheli: §c" + check + " §8(§e" + info + "§8) §8[§cVL:" + vl + "§8]";
        for (Player staff : Bukkit.getOnlinePlayers()) {
            if (staff.hasPermission("novarisac.alerts")) {
                staff.sendMessage(alertMsg);
            }
        }

        if (vl >= 15) {
            violations.remove(uuid);
            startLlamaBanSequence(player, check);
        }
    }

    private void startLlamaBanSequence(Player target, String reason) {
        UUID uuid = target.getUniqueId();
        target.setGliding(false);
        target.setGravity(false); // Yerçekimini kapat ki düşmesin
        target.setVelocity(new Vector(0, 0, 0));

        // Oyuncunun kilitleneceği başlangıç konumu
        Location baseLoc = target.getLocation().clone();
        lockedLocations.put(uuid, baseLoc);

        Title title = Title.title(
                Component.text("§c§lHile açtığın için mutlu musun?"),
                Component.text("§e§lO zaman ban zamanı!"),
                Title.Times.times(Duration.ofMillis(300), Duration.ofSeconds(4), Duration.ofMillis(300))
        );
        target.showTitle(title);
        target.playSound(baseLoc, Sound.ENTITY_WITHER_SPAWN, 1.0f, 1.0f);

        List<Llama> spawnedLlamas = new ArrayList<>();
        double radius = 2.8;

        for (int i = 0; i < 6; i++) {
            double angle = 2 * Math.PI * i / 6;
            double x = baseLoc.getX() + radius * Math.cos(angle);
            double z = baseLoc.getZ() + radius * Math.sin(angle);
            Location spawnLoc = new Location(baseLoc.getWorld(), x, baseLoc.getY(), z);

            Llama llama = (Llama) baseLoc.getWorld().spawnEntity(spawnLoc, EntityType.LLAMA);
            llama.setInvulnerable(true);
            llama.setGravity(false); // Lamalar da havada dursun
            llama.setAdult();
            llama.setColor(Llama.Color.values()[i % Llama.Color.values().length]);
            llama.setCustomName("§b§lNovarisAC §cGardiyanı");
            llama.setCustomNameVisible(true);

            acLlamas.add(llama.getUniqueId());
            spawnedLlamas.add(llama);
        }

        // Lamalar ve Oyuncu 4 Saniye Boyunca Havaya Yükselsin (Uçsun)
        new BukkitRunnable() {
            int ticks = 0;

            @Override
            public void run() {
                if (!target.isOnline() || ticks >= 80) {
                    for (Llama l : spawnedLlamas) {
                        acLlamas.remove(l.getUniqueId());
                        if (l.isValid()) l.remove();
                    }
                    lockedLocations.remove(uuid);
                    if (target.isOnline()) {
                        target.setGravity(true);
                    }

                    // LiteBans Üzerinden 14 Gün Ban At ("Hile Kullanımı" sebebiyle)
                    if (target.isOnline()) {
                        Bukkit.broadcast(Component.text("§b§lNovarisAC §8» §c" + target.getName() + " §7lamalar tarafından gökyüzüne uçurularak yasaklandı! §8(§e" + reason + "§8)"));
                        Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "litebans:ban " + target.getName() + " 14d Hile Kullanımı");
                    }
                    cancel();
                    return;
                }

                // Her adımda oyuncuyu ve kilitli konumu yukarı doğru uçur (+0.22 blok)
                Location currentLocked = lockedLocations.get(uuid);
                if (currentLocked != null) {
                    currentLocked.add(0, 0.22, 0);
                    Location tpLoc = currentLocked.clone();
                    tpLoc.setYaw(target.getLocation().getYaw());
                    tpLoc.setPitch(target.getLocation().getPitch());
                    target.teleport(tpLoc);
                }

                double rotationOffset = ticks * 0.14;
                for (int i = 0; i < spawnedLlamas.size(); i++) {
                    Llama llama = spawnedLlamas.get(i);
                    if (!llama.isValid()) continue;

                    double angle = (2 * Math.PI * i / spawnedLlamas.size()) + rotationOffset;
                    double x = currentLocked.getX() + radius * Math.cos(angle);
                    double z = currentLocked.getZ() + radius * Math.sin(angle);
                    Location nextLoc = new Location(currentLocked.getWorld(), x, currentLocked.getY(), z);

                    Vector dir = target.getEyeLocation().toVector().subtract(nextLoc.toVector()).normalize();
                    nextLoc.setDirection(dir);
                    llama.teleport(nextLoc);

                    if (ticks % 15 == 0) {
                        LlamaSpit spit = llama.launchProjectile(LlamaSpit.class);
                        spit.setVelocity(dir.multiply(1.3));
                        target.playSound(target.getLocation(), Sound.ENTITY_LLAMA_SPIT, 1.0f, 1.0f);
                    }
                }

                ticks += 5;
            }
        }.runTaskTimer(this, 0L, 5L);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();
        violations.remove(uuid);
        lastHitTime.remove(uuid);
        airTicks.remove(uuid);
        lastFireworkBoost.remove(uuid);
        lastYaw.remove(uuid);

        // Oyuncu animasyon sırasında kaçarsa yine LiteBans üzerinden banlanır
        if (lockedLocations.remove(uuid) != null) {
            player.setGravity(true);
            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "litebans:ban " + player.getName() + " 14d Hile Kullanımı");
        }
    }
}
