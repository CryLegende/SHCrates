package org.Cry_Legende.sHCrates.storage;

import org.Cry_Legende.sHCrates.SHCrates;
import org.Cry_Legende.sHCrates.animations.AnimationManager;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.scheduler.BukkitTask;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Clés mises de côté : une clé donnée quand l'inventaire est plein attend ici et arrive toute seule dès qu'une place
 * se libère. Un essai à la connexion ({@code cles-de-cote.delai-connexion}), puis toutes les
 * {@code cles-de-cote.intervalle} ticks pour les seuls joueurs qui en ont. Elles sont rangées avec les clés du joueur
 * (playerdata/, ou la base en mode réseau), là où étaient les anciennes clés virtuelles : celles-ci deviennent donc de
 * vraies clés à la connexion suivante.
 */
public class PendingKeys implements Listener {

    private final SHCrates plugin;
    // Joueurs en ligne qui ont peut-être des clés de côté
    private final Set<UUID> watched = ConcurrentHashMap.newKeySet();
    private BukkitTask task;

    public PendingKeys(SHCrates plugin) {
        this.plugin = plugin;
    }

    public void start() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            watched.add(player.getUniqueId());
        }
        schedule();
    }

    public void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
    }

    /** Le joueur vient d'avoir des clés mises de côté. */
    public void watch(UUID uuid) {
        watched.add(uuid);
    }

    private void schedule() {
        task = Bukkit.getScheduler().runTaskLater(plugin, this::tick, plugin.getConfigManager().getPendingKeysIntervalTicks());
    }

    private void tick() {
        try {
            for (UUID uuid : watched) {
                Player player = Bukkit.getPlayer(uuid);
                if (player == null || !player.isOnline()) {
                    watched.remove(uuid);
                } else {
                    check(player);
                }
            }
        } catch (RuntimeException e) {
            plugin.getLogger().warning("Livraison des clés mises de côté : " + e);
        } finally {
            if (plugin.isEnabled()) {
                schedule();
            }
        }
    }

    private void check(Player player) {
        UUID uuid = player.getUniqueId();
        AnimationManager animations = plugin.getAnimationManager();
        // Mode réseau : clés pas encore lues. Mort ou ouverture en cours : on réessaie au tour suivant.
        if (!plugin.getPlayerDataManager().isReady(uuid) || player.isDead()
            || animations.isPlayerInAnimation(player) || animations.isBulkOpening(player)) {
            return;
        }
        if (!plugin.getCrateManager().deliverPendingKeys(player)) {
            watched.remove(uuid);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null && player.isOnline()) {
                watched.add(uuid);
                check(player);
            }
        }, plugin.getConfigManager().getPendingKeysJoinDelayTicks());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        watched.remove(event.getPlayer().getUniqueId());
    }
}
