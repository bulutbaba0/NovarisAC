package tr.novaris.novarisac;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerVelocityEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

import java.time.Duration;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public class NovarisAC extends JavaPlugin implements Listener {

    // Oyuncu Veri Depoları (Thread-Safe)
    private final Map<UUID, Integer> violations = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastHitTime = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastHitInterval = new ConcurrentHashMap<>();
    private final Map<UUID, UUID> lastTarget = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> airTicks = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> waterWalkTicks = new ConcurrentHashMap<>();
    private final Map<UUID, Double> fallDistanceTracker = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastKnockbackTime = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastFireworkBoost = new ConcurrentHashMap<>();
    private final Map<UUID, Float> lastYaw = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastBlockPlaceTime = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> movePacketCount = new ConcurrentHashMap<>();
    private final Map<UUID, Long> packetWindowStart = new ConcurrentHashMap<>();
    private final Set<UUID> testFallProtection = ConcurrentHashMap.newKeySet();

    // Ceza Animasyonu Kilitleri
    private final Map<UUID, Location> lockedLocations = new ConcurrentHashMap<>();
    private final Set<UUID> testModePunishments = ConcurrentHashMap.newKeySet();
    private final Set<UUID> acLlamas = ConcurrentHashMap.newKeySet();

    private static final int BAN_THRESHOLD = 20;

    @Override
    public void onEnable() {
        Bukkit.getPluginManager().registerEvents(this, this);

        // Her 15 saniyede bir masum oyuncuların anlık lag kaynaklı VL puanını erit (VL Decay)
        new BukkitRunnable() {
            @Override
            public void run() {
                for (UUID uuid : violations.keySet()) {
                    int current = violations.getOrDefault(uuid, 0);
                    if (current <= 2) {
                        violations.remove(uuid);
                    } else {
                        violations.put(uuid, current - 2);
                    }
                }
            }
        }.runTaskTimer(this, 300L, 300L);

        getLogger().info("NovarisAC v3.0 Pro Engine aktif edildi!");
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (command.getName().equalsIgnoreCase("novarisac")) {
            sender.sendMessage("§8§m----------------------------------------");
            sender.sendMessage("§b§lNovarisAC §fPro Engine §7(v3.0 - 1.21.8)");
            sender.sendMessage("§7Aktif Modüller: §aReach, KillAura, MultiAura, AutoClicker,");
            sender.sendMessage("§aCriticals, Fly, Speed, NoFall, Jesus, Scaffold, Timer, ElytraTarget");
            sender.sendMessage("§7Test Komutu: §e/novaristest <oyuncu>");
            sender.sendMessage("§8§m----------------------------------------");
            return true;
        }

        if (command.getName().equalsIgnoreCase("novaristest")) {
            if (!sender.hasPermission("novarisac.admin")) {
                sender.sendMessage("§cBu komutu kullanmak için yetkin yok!");
                return true;
            }
            if (args.length == 0) {
                sender.sendMessage("§cKullanım: §e/novaristest <oyuncu>");
                return true;
            }
            Player target = Bukkit.getPlayer(args[0]);
            if (target == null || !target.isOnline()) {
                sender.sendMessage("§cOyuncu sunucuda bulunamadı!");
                return true;
            }
            if (lockedLocations.containsKey(target.getUniqueId())) {
                sender.sendMessage("§cBu oyuncu üzerinde zaten bir animasyon çalışıyor!");
                return true;
            }

            sender.sendMessage("§b§lNovarisAC §8» §e" + target.getName() + " §7üzerinde Lama Ban animasyonu §a(BAN ATMADAN) §7test ediliyor...");
            startLlamaBanSequence(target, "Test Animasyonu", true);
            return true;
        }
        return false;
    }

    @EventHandler
    public void onVelocity(PlayerVelocityEvent event) {
        lastKnockbackTime.put(event.getPlayer().getUniqueId(), System.currentTimeMillis());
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

    // 1. GELİŞMİŞ COMBAT KONTROLLERİ (Reach Hitbox, KillAura, MultiAura, Criticals, AutoClicker, ElytraTarget)
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onCombat(EntityDamageByEntityEvent event) {
        // NovarisAC Lamaları ve tükürükleri asla hasar vermez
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
        UUID uuid = attacker.getUniqueId();

        if (lockedLocations.containsKey(uuid)) {
            event.setCancelled(true);
            return;
        }
        if (attacker.hasPermission("novarisac.bypass") || attacker.getGameMode() == GameMode.CREATIVE) return;

        Entity victim = event.getEntity();
        Location eyeLoc = attacker.getEyeLocation();

        // Hitbox (BoundingBox) bazlı hassas 3D Reach hesaplaması
        BoundingBox box = victim.getBoundingBox().expand(0.15);
        double closestX = Math.max(box.getMinX(), Math.min(eyeLoc.getX(), box.getMaxX()));
        double closestY = Math.max(box.getMinY(), Math.min(eyeLoc.getY(), box.getMaxY()));
        double closestZ = Math.max(box.getMinZ(), Math.min(eyeLoc.getZ(), box.getMaxZ()));
        double realDistance = eyeLoc.distance(new Location(attacker.getWorld(), closestX, closestY, closestZ));

        Vector toTarget = victim.getLocation().add(0, victim.getHeight() / 2.0, 0).toVector().subtract(eyeLoc.toVector()).normalize();
        Vector direction = eyeLoc.getDirection().normalize();
        double dot = toTarget.dot(direction);

        // ELYTRA TARGET KONTROLÜ
        if (attacker.isGliding()) {
            if (realDistance > 3.55 || (realDistance > 1.4 && dot < 0.50)) {
                event.setCancelled(true);
                flag(attacker, "ElytraTarget", String.format("Mesafe:%.2fm Açı:%.2f", realDistance, dot), 5);
                return;
            }
        }

        // REACH KONTROLÜ (3.25 blok üzeri hitbox mesafesi hiledir)
        if (realDistance > 3.35) {
            event.setCancelled(true);
            flag(attacker, "Reach", String.format("%.2f blok", realDistance), 4);
            return;
        }

        // KILLAURA BAKIŞ AÇISI (ANGLE) KONTROLÜ
        if (realDistance > 1.5 && dot < 0.30) {
            event.setCancelled(true);
            flag(attacker, "KillAura", "Görüş Dışı Vuruş", 4);
            return;
        }

        // CRITICALS HİLESİ (Yerdeyken sahte kritik paketleri)
        boolean isCritical = attacker.getFallDistance() > 0.0F && !attacker.isOnGround() && !attacker.isInWater() && !attacker.isClimbing();
        if (isCritical && attacker.getLocation().subtract(0, 0.1, 0).getBlock().getType().isSolid() && attacker.getVelocity().getY() >= -0.05) {
            event.setCancelled(true);
            flag(attacker, "Criticals", "Sahte Kritik Paketi", 3);
            return;
        }

        long now = System.currentTimeMillis();
        long lastHit = lastHitTime.getOrDefault(uuid, 0L);
        long interval = now - lastHit;

        // MULTIAURA (Aynı anda farklı hedeflere insanüstü hızda vurma)
        UUID prevVictim = lastTarget.get(uuid);
        if (prevVictim != null && !prevVictim.equals(victim.getUniqueId()) && interval < 95) {
            event.setCancelled(true);
            flag(attacker, "MultiAura", interval + "ms Hedef Değişimi", 5);
            return;
        }
        lastTarget.put(uuid, victim.getUniqueId());

        // AUTOCLICKER / MAKRO KONTROLÜ (22+ CPS ve Sabit Milisaniye)
        if (interval < 42) {
            event.setCancelled(true);
            flag(attacker, "AutoClicker", (1000 / Math.max(1, interval)) + " CPS", 3);
            return;
        }
        long prevInterval = lastHitInterval.getOrDefault(uuid, -1L);
        if (prevInterval > 0 && interval < 85 && Math.abs(interval - prevInterval) <= 1) {
            flag(attacker, "AutoClicker (Makro)", "Sabit Gecikme: " + interval + "ms", 2);
        }

        lastHitInterval.put(uuid, interval);
        lastHitTime.put(uuid, now);
    }

    // LAMALAR HASAR ALMAZ + TEST SONRASI DÜŞME HASARI KORUMASI
    @EventHandler
    public void onEntityDamage(EntityDamageEvent event) {
        if (acLlamas.contains(event.getEntity().getUniqueId())) {
            event.setCancelled(true);
            return;
        }
        if (event.getEntity() instanceof Player player && event.getCause() == EntityDamageEvent.DamageCause.FALL) {
            if (testFallProtection.contains(player.getUniqueId())) {
                event.setCancelled(true);
            }
        }
    }

    // 2. GELİŞMİŞ HAREKET KONTROLLERİ (Fly, Speed, NoFall, Jesus, Timer, ElytraTarget)
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();

        // CEZA ANİMASYONU KİLİDİ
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

        // TIMER / BLINK PAKET FREKANS KONTROLÜ (Saniyede normalden fazla hareket paketi)
        long now = System.currentTimeMillis();
        long windowStart = packetWindowStart.getOrDefault(uuid, now);
        if (now - windowStart >= 1000) {
            int packets = movePacketCount.getOrDefault(uuid, 0);
            if (packets > 26) { // Normal Minecraft saniyede max 20 tick paket gönderir
                flag(player, "Timer / Blink", packets + " paket/sn", 3);
            }
            packetWindowStart.put(uuid, now);
            movePacketCount.put(uuid, 1);
        } else {
            movePacketCount.put(uuid, movePacketCount.getOrDefault(uuid, 0) + 1);
        }

        double dx = event.getTo().getX() - event.getFrom().getX();
        double dy = event.getTo().getY() - event.getFrom().getY();
        double dz = event.getTo().getZ() - event.getFrom().getZ();
        double horizontalSpeed = Math.hypot(dx, dz);

        // ELYTRA TARGET HAREKET KONTROLÜ
        if (player.isGliding()) {
            airTicks.put(uuid, 0);
            fallDistanceTracker.put(uuid, 0.0);
            long lastBoost = lastFireworkBoost.getOrDefault(uuid, 0L);
            boolean recentlyBoosted = (now - lastBoost) < 3500;

            if (!recentlyBoosted && dy > 0.60 && horizontalSpeed > 0.85) {
                event.setTo(event.getFrom());
                flag(player, "ElytraTarget (Boost)", String.format("Y:%.2f Hız:%.2f", dy, horizontalSpeed), 4);
                return;
            }

            float currentYaw = event.getTo().getYaw();
            float prevYaw = lastYaw.getOrDefault(uuid, currentYaw);
            float yawDiff = Math.abs(currentYaw - prevYaw);
            if (yawDiff > 180) yawDiff = 360 - yawDiff;
            lastYaw.put(uuid, currentYaw);

            if (yawDiff > 110 && horizontalSpeed > 0.82) {
                flag(player, "ElytraTarget (Snap)", String.format("%.0f° Kilitlenme", yawDiff), 4);
            }
            return;
        }

        // NOFALL KONTROLÜ (Havadan düşerken sahte yer paketi gönderme)
        if (!player.isOnGround() && dy < -0.1 && !player.isInWater() && !player.isClimbing()) {
            fallDistanceTracker.put(uuid, fallDistanceTracker.getOrDefault(uuid, 0.0) + Math.abs(dy));
        } else if (player.isOnGround()) {
            double trackedFall = fallDistanceTracker.getOrDefault(uuid, 0.0);
            if (trackedFall > 4.2 && player.getFallDistance() < 1.0 && !player.isInWater()) {
                flag(player, "NoFall", String.format("%.1fm Düşüş İptali", trackedFall), 4);
            }
            fallDistanceTracker.put(uuid, 0.0);
        }

        // JESUS (SU / LAV ÜSTÜNDE YÜRÜME) KONTROLÜ
        Block blockAtFeet = player.getLocation().getBlock();
        Block blockBelow = player.getLocation().subtract(0, 0.2, 0).getBlock();
        if ((blockBelow.getType() == Material.WATER || blockBelow.getType() == Material.LAVA)
                && blockAtFeet.getType() == Material.AIR && Math.abs(dy) < 0.01 && horizontalSpeed > 0.22) {
            int wTicks = waterWalkTicks.getOrDefault(uuid, 0) + 1;
            waterWalkTicks.put(uuid, wTicks);
            if (wTicks > 12) {
                event.setTo(event.getFrom());
                flag(player, "Jesus (Su Yürüme)", wTicks + " tick", 3);
                return;
            }
        } else {
            waterWalkTicks.put(uuid, 0);
        }

        // GELİŞMİŞ SPEED KONTROLÜ (Knockback, İksir ve Buz toleranslı)
        boolean recentKB = (now - lastKnockbackTime.getOrDefault(uuid, 0L)) < 1200;
        if (!recentKB) {
            double maxSpeed = 0.68;
            if (player.hasPotionEffect(PotionEffectType.SPEED)) {
                int amp = player.getPotionEffect(PotionEffectType.SPEED).getAmplifier() + 1;
                maxSpeed += (amp * 0.16);
            }
            if (blockBelow.getType().name().contains("ICE")) {
                maxSpeed += 0.35;
            }

            if (horizontalSpeed > maxSpeed && player.getVelocity().getY() <= 0.1) {
                event.setTo(event.getFrom());
                flag(player, "Speed", String.format("%.2f blok/tick", horizontalSpeed), 3);
                return;
            }
        }

        // FLY / HOVER KONTROLÜ
        if (blockBelow.getType() == Material.AIR && dy >= 0 && !player.isClimbing()) {
            int ticks = airTicks.getOrDefault(uuid, 0) + 1;
            airTicks.put(uuid, ticks);
            if (ticks > 22) {
                event.setTo(event.getFrom());
                flag(player, "Fly / Hover", ticks + " tick havada", 4);
            }
        } else {
            airTicks.put(uuid, 0);
        }
    }

    // 3. SCAFFOLD & FASTPLACE BLOK KONTROLÜ
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockPlace(BlockPlaceEvent event) {
        Player player = event.getPlayer();
        if (player.hasPermission("novarisac.bypass") || player.getGameMode() == GameMode.CREATIVE) return;

        UUID uuid = player.getUniqueId();
        long now = System.currentTimeMillis();
        long lastPlace = lastBlockPlaceTime.getOrDefault(uuid, 0L);
        lastBlockPlaceTime.put(uuid, now);

        // Saniyede 18+ blok koyma (FastPlace / Scaffold)
        if (now - lastPlace < 52) {
            event.setCancelled(true);
            flag(player, "FastPlace / Scaffold", (1000 / Math.max(1, (now - lastPlace))) + " blok/sn", 3);
            return;
        }

        // Oyuncu altına blok koyarken yukarı/ileri bakıyorsa (Scaffold)
        if (event.getBlockPlaced().getY() < player.getLocation().getY() && player.getLocation().getPitch() < 35) {
            event.setCancelled(true);
            flag(player, "Scaffold", "Bakmadan Yol Yapma", 4);
        }
    }

    // YENİ GELİŞMİŞ YETKİLİ LOG / UYARI SİSTEMİ
    private void flag(Player player, String check, String detail, int addVl) {
        UUID uuid = player.getUniqueId();
        if (lockedLocations.containsKey(uuid)) return;

        int vl = violations.getOrDefault(uuid, 0) + addVl;
        violations.put(uuid, vl);

        // Modern, şık ve sade yetkili uyarı mesajı (Sadece yetkililere gider)
        String logMsg = "§8[§b§lNovarisAC§8] §f" + player.getName()
                + " §8| §c" + check
                + " §8(§7" + detail + "§8)"
                + " §8[§e" + vl + "§7/§c" + BAN_THRESHOLD + " VL§8]";

        for (Player staff : Bukkit.getOnlinePlayers()) {
            if (staff.hasPermission("novarisac.alerts")) {
                staff.sendMessage(logMsg);
            }
        }

        // 20 VL'ye ulaşınca gerçek Lama Ban şovunu başlat
        if (vl >= BAN_THRESHOLD) {
            violations.remove(uuid);
            startLlamaBanSequence(player, check, false);
        }
    }

    // LAMA BAN & TEST ANİMASYON MOTORU
    private void startLlamaBanSequence(Player target, String reason, boolean isTest) {
        UUID uuid = target.getUniqueId();
        target.setGliding(false);
        target.setGravity(false);
        target.setVelocity(new Vector(0, 0, 0));

        Location baseLoc = target.getLocation().clone();
        lockedLocations.put(uuid, baseLoc);
        if (isTest) {
            testModePunishments.add(uuid);
        }

        Title title = Title.title(
                Component.text("§c§lHile açtığın için mutlu musun?"),
                Component.text(isTest ? "§b§l(Test Modu - Ban Atılmayacak)" : "§e§lO zaman ban zamanı!"),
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
            llama.setGravity(false);
            llama.setAdult();
            llama.setColor(Llama.Color.values()[i % Llama.Color.values().length]);
            llama.setCustomName("§b§lNovarisAC §cGardiyanı");
            llama.setCustomNameVisible(true);

            acLlamas.add(llama.getUniqueId());
            spawnedLlamas.add(llama);
        }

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
                    boolean wasTest = testModePunishments.remove(uuid);

                    if (target.isOnline()) {
                        target.setGravity(true);

                        if (wasTest) {
                            // Test modundaysa ban atma, yere düşerken ölmemesi için 4 sn koruma ver
                            testFallProtection.add(uuid);
                            target.sendMessage("§b§lNovarisAC §8» §aTest animasyonu tamamlandı! (Ban atılmadı)");
                            Bukkit.getScheduler().runTaskLater(NovarisAC.this, () -> testFallProtection.remove(uuid), 80L);
                        } else {
                            // Sohbete ekstra duyuru atmadan doğrudan LiteBans ile banla
                            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "litebans:ban " + target.getName() + " 14d Hile Kullanımı");
                        }
                    }
                    cancel();
                    return;
                }

                // Oyuncuyu yukarı doğru uçur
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
        lastHitInterval.remove(uuid);
        lastTarget.remove(uuid);
        airTicks.remove(uuid);
        waterWalkTicks.remove(uuid);
        fallDistanceTracker.remove(uuid);
        lastKnockbackTime.remove(uuid);
        lastFireworkBoost.remove(uuid);
        lastYaw.remove(uuid);
        lastBlockPlaceTime.remove(uuid);
        movePacketCount.remove(uuid);
        packetWindowStart.remove(uuid);
        testFallProtection.remove(uuid);

        boolean wasTest = testModePunishments.remove(uuid);
        if (lockedLocations.remove(uuid) != null) {
            player.setGravity(true);
            // Eğer test animasyonu DEĞİLSE ve oyuncu kaçtıysa LiteBans banı at
            if (!wasTest) {
                Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "litebans:ban " + player.getName() + " 14d Hile Kullanımı");
            }
        }
    }
}
