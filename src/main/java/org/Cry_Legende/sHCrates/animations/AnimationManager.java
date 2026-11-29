package org.Cry_Legende.sHCrates.animations;

import org.Cry_Legende.sHCrates.SHCrates;
import org.Cry_Legende.sHCrates.config.ConfigManager;
import org.Cry_Legende.sHCrates.config.MessageManager;
import org.Cry_Legende.sHCrates.crates.Crate;
import org.Cry_Legende.sHCrates.crates.Reward;
import org.Cry_Legende.sHCrates.crates.CrateManager;
import org.Cry_Legende.sHCrates.crates.Tier;
import org.Cry_Legende.sHCrates.utils.Papi;
import org.Cry_Legende.sHCrates.utils.SoundUtils;
import org.Cry_Legende.sHCrates.scenes.ItemTotem;
import org.Cry_Legende.sHCrates.scenes.Scene;
import org.Cry_Legende.sHCrates.scenes.SceneKind;
import org.Cry_Legende.sHCrates.scenes.MultiSceneListener;
import org.Cry_Legende.sHCrates.scenes.Placement;
import org.Cry_Legende.sHCrates.scenes.SceneManager;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.title.Title;
import org.Cry_Legende.sHCrates.gui.GUIManager;
import org.Cry_Legende.sHCrates.storage.PlayerDataManager;
import org.Cry_Legende.sHCrates.utils.ActionLog;
import org.Cry_Legende.sHCrates.utils.ChatUtils;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.EntityEffect;
import org.bukkit.FireworkEffect;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Firework;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.FireworkMeta;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.logging.Level;

public class AnimationManager {

    private final SHCrates plugin;
    private final CrateManager crateManager;
    private final PlayerDataManager playerDataManager;
    private final MessageManager messageManager;
    private final ConfigManager configManager;
    private final GUIManager guiManager;

    private final Map<String, Animation> registeredAnimations = new HashMap<>();
    private final Map<UUID, ActiveAnimationInfo> activeAnimations = new HashMap<>();
    private final Random random = new Random();
    private final Map<Location, List<Entity>> activeDisplayEntities = new HashMap<>();
    // Joueurs en pleine ouverture multiple
    private final Set<UUID> bulkOpening = new HashSet<>();
    // Garantie d'une ouverture QuickCrate, dévoilée à la fin de son hologramme
    private final Map<UUID, Guarantee> pendingQuickGuarantee = new HashMap<>();
    // Ouvertures sans clé en attente (/shcrates forceopen), jouées l'une après l'autre, par joueur
    private final Map<UUID, java.util.ArrayDeque<String>> forcedOpenings = new HashMap<>();
    private org.bukkit.scheduler.BukkitTask forcedTask;
    // Ouvertures à plusieurs tirages en cours (option Tirages) : lots montrés par une seule scène, donnés un par un
    private final Map<UUID, MultiOpening> multiOpenings = new HashMap<>();
    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.legacySection();

    /** Garantie appliquée à un tirage : aucune, première clé du joueur, ou jauge pleine. */
    public enum Guarantee { NONE, FIRST_OPEN, GAUGE }

    /** Lot tiré et garantie qui l'a imposé. */
    public record Draw(Reward reward, Guarantee guarantee) {
    }

    public AnimationManager(SHCrates plugin) {
        this.plugin = plugin;
        this.crateManager = plugin.getCrateManager();
        this.playerDataManager = plugin.getPlayerDataManager();
        this.messageManager = plugin.getMessageManager();
        this.configManager = plugin.getConfigManager();
        this.guiManager = plugin.getGuiManager();

        registerAnimation(new NoneAnimation(plugin));
        registerAnimation(new QuickCrateAnimation(plugin));
        registerAnimation(new RouletteAnimation(plugin));
        registerAnimation(new CSGOAnimation(plugin));
        registerAnimation(new WheelAnimation(plugin));
        registerAnimation(new SceneAnimation(plugin, SceneKind.COFFRE_CELESTE));
        registerAnimation(new SceneAnimation(plugin, SceneKind.MIROIR));
        registerAnimation(new SceneAnimation(plugin, SceneKind.PINATA));
        registerAnimation(new SceneAnimation(plugin, SceneKind.PAQUET));
    }

    public void registerAnimation(Animation animation) {
        registeredAnimations.put(animation.getName().toUpperCase(), animation);
    }

    public Optional<Animation> getAnimation(String name) {
        if (name == null) return Optional.empty();
        return Optional.ofNullable(registeredAnimations.get(name.toUpperCase()));
    }

    public boolean isPlayerInAnimation(Player player) {
        return activeAnimations.containsKey(player.getUniqueId());
    }

    /** Vrai pendant une ouverture multiple du joueur, ou une ouverture à plusieurs tirages pas encore toute donnée. */
    public boolean isBulkOpening(Player player) {
        return bulkOpening.contains(player.getUniqueId()) || multiOpenings.containsKey(player.getUniqueId());
    }

    public ActiveAnimationInfo getActiveAnimationInfo(Player player) {
        return activeAnimations.get(player.getUniqueId());
    }

    public boolean attemptStartCrateOpening(Player player, Crate crate, Location crateLocation, boolean isQuickOpenAll) {
        // Seules les animations en GUI sont suivies ici (récompense pas encore donnée) : on ne les
        // interrompt jamais, sinon la récompense déjà payée par la clé serait perdue.
        if (isPlayerInAnimation(player) || isBulkOpening(player)) {
            messageManager.sendMessage(player, "error_already_in_animation");
            return false;
        }

        ItemStack itemInHand = player.getInventory().getItemInMainHand();
        boolean usedPhysicalKey = false;
        boolean usedVirtualKey = false;

        if (crateManager.isPhysicalKey(itemInHand, crate)) {
            itemInHand.setAmount(itemInHand.getAmount() - 1);
            usedPhysicalKey = true;
            // Le clic sur le bloc est annulé : sans resynchronisation, le client garde l'ancien inventaire
            // (clé encore visible, gain invisible) jusqu'au clic suivant.
            Bukkit.getScheduler().runTask(plugin, player::updateInventory);
        } else if (playerDataManager.getVirtualKeys(player.getUniqueId(), crate.getInternalID()) > 0) {
            playerDataManager.consumeVirtualKey(player.getUniqueId(), crate.getInternalID());
            usedVirtualKey = true;
        } else if (!playerDataManager.isReady(player.getUniqueId())) {
            // Mode réseau : les clés virtuelles du joueur ne sont pas encore lues en base
            messageManager.sendMessage(player, "network_loading");
            return false;
        } else {
            messageManager.sendMessage(player, "no_key_any", MessageManager.ph("%key_name%", crate.getKeyConfig().getName()));
            if (configManager.isKnockbackOnNoKey() && crateLocation != null) {
                Vector knockback = player.getLocation().getDirection().multiply(-1).normalize().multiply(configManager.getKnockbackStrength());
                knockback.setY(0.2);
                player.setVelocity(knockback);
            }
            return false;
        }

        if (crate.getDraws() > 1) {
            if (usedPhysicalKey)
                messageManager.sendMessage(player, "key_used_physical", MessageManager.ph("%crate_display_name%", crate.getDisplayName()));
            if (usedVirtualKey)
                messageManager.sendMessage(player, "key_used_virtual", MessageManager.ph("%crate_display_name%", crate.getDisplayName()));
            if (startMultiOpening(player, crate)) {
                return true;
            }
            playerDataManager.addVirtualKeys(player.getUniqueId(), crate.getInternalID(), 1);
            messageManager.sendMessage(player, "key_refunded_virtual");
            return false;
        }

        Draw draw = drawReward(player, crate);
        Reward chosenReward = draw == null ? null : draw.reward();
        if (chosenReward == null) {
            messageManager.sendMessage(player, "error_no_eligible_reward", MessageManager.ph("%crate_display_name%", crate.getDisplayName()));
            if (usedPhysicalKey) {
                plugin.getPlayerDataManager().addVirtualKeys(player.getUniqueId(), crate.getInternalID(), 1);
                messageManager.sendMessage(player, "key_refunded_virtual");
            } else if (usedVirtualKey) {
                playerDataManager.addVirtualKeys(player.getUniqueId(), crate.getInternalID(), 1);
                messageManager.sendMessage(player, "key_refunded_virtual");
            }
            return false;
        }

        String animationTypeName = isQuickOpenAll ? "NONE" : crate.getAnimationConfig().getType();
        startCrateOpeningLogic(player, crate, crateLocation, draw, usedPhysicalKey, usedVirtualKey, animationTypeName);
        return true;
    }

    /** Shift+clic sur une QuickCrate : ouvre toutes les clés du joueur pour cette caisse. */
    public boolean attemptShiftOpenQuickCrate(Player player, Crate crate, Location crateLocation) {
        openAllCrates(player, crate, crateLocation);
        return true;
    }

    private void startCrateOpeningLogic(Player player, Crate crate, Location crateLocation, Draw draw, boolean usedPhysicalKey, boolean usedVirtualKey, String animationTypeName) {
        Reward chosenReward = draw.reward();
        Animation configured = getAnimation(animationTypeName).orElseGet(() -> getAnimation(configManager.getDefaultAnimationType()).orElse(getAnimation("NONE").get()));
        // Scène dans le monde sans place correcte ici (ou joueur Bedrock) : animation de repli en menu de la caisse
        Animation animation = configured.isWorld() && !configured.prepare(player, crate, crateLocation)
            ? fallbackAnimation(crate) : configured;
        ActiveAnimationInfo animationInfo = new ActiveAnimationInfo(animation, crate, chosenReward, crateLocation);
        animationInfo.setGuarantee(draw.guarantee());

        if (usedPhysicalKey)
            messageManager.sendMessage(player, "key_used_physical", MessageManager.ph("%crate_display_name%", crate.getDisplayName()));
        if (usedVirtualKey)
            messageManager.sendMessage(player, "key_used_virtual", MessageManager.ph("%crate_display_name%", crate.getDisplayName()));

        // Ouverture sur le bloc : ses commandes (animation du coffre par exemple), puis le délai avant l'animation
        runBlockCommands(player, crate, crateLocation);
        int delay = crateLocation == null ? 0 : crate.getMenuDelayTicks();
        if (delay <= 0) {
            beginAnimation(player, crate, crateLocation, draw, animation, animationInfo);
            return;
        }
        // Pendant le délai le joueur est « en ouverture » : pas de seconde ouverture, et son lot lui est donné
        // s'il se déconnecte (stopAnimationForPlayer) ou si le plugin s'arrête (finishAllAnimations).
        UUID uuid = player.getUniqueId();
        activeAnimations.put(uuid, animationInfo);
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (activeAnimations.get(uuid) != animationInfo) {
                return; // ouverture déjà soldée entre-temps
            }
            if (!player.isOnline()) {
                stopAnimationForPlayer(player, true);
                return;
            }
            activeAnimations.remove(uuid, animationInfo);
            beginAnimation(player, crate, crateLocation, draw, animation, animationInfo);
        }, delay);
    }

    /**
     * Lance l'animation d'une ouverture : lot donné tout de suite pour une animation sans menu, sinon ouverture suivie
     * jusqu'à la fin du menu.
     */
    private void beginAnimation(Player player, Crate crate, Location crateLocation, Draw draw, Animation animation, ActiveAnimationInfo animationInfo) {
        Reward chosenReward = draw.reward();
        boolean isInstantAnimation = !animation.usesGUI() && !animation.isWorld();
        if (isInstantAnimation) {
            // Récompense donnée tout de suite : l'ouverture n'a pas besoin d'être suivie. L'enregistrer
            // bloquait le joueur (« déjà en train d'ouvrir ») quand un autre joueur relançait la même
            // QuickCrate avant la fin de l'affichage, car le callback de fin n'était alors jamais appelé.
            giveReward(player, crate, chosenReward, crateLocation);
            animationInfo.setRewardGiven(true);
            // QuickCrate dévoile le lot à la fin de son hologramme ; sans hologramme, tout de suite
            if (!animation.getName().equalsIgnoreCase("QUICKCRATE") || crateLocation == null
                || !crate.getAnimationConfig().getQuickCrateAnimConfig().isEnabled()) {
                reveal(player, crate, chosenReward, crateLocation, draw.guarantee());
            } else {
                pendingQuickGuarantee.put(player.getUniqueId(), draw.guarantee());
            }
        } else {
            activeAnimations.put(player.getUniqueId(), animationInfo);
        }

        // Ne touche que sa propre ouverture, jamais celle qui serait enregistrée entre-temps
        Runnable onAnimationFinish = () -> animationInfo.setAnimationFinished(true);

        try {
            animation.play(player, crate, crateLocation, chosenReward, onAnimationFinish);
        } catch (Exception e) {
            plugin.getLogger().log(Level.SEVERE, "Error playing animation " + animation.getName(), e);
            activeAnimations.remove(player.getUniqueId(), animationInfo);
            animation.stop(player, false);
            if (!animationInfo.isRewardGiven()) {
                animationInfo.setRewardGiven(true);
                giveReward(player, crate, chosenReward, crateLocation);
            }
            return;
        }

        // GUI refusé (InventoryOpenEvent annulé par un autre plugin) : sans inventaire ouvert, la récompense
        // ne serait donnée qu'à la déconnexion et le joueur resterait bloqué « en ouverture ».
        if (animation.usesGUI() && activeAnimations.get(player.getUniqueId()) == animationInfo
            && !guiManager.isAnimationInventory(player.getOpenInventory().getTopInventory())) {
            plugin.getLogger().warning("Animation GUI for " + player.getName() + " did not open, reward given directly.");
            stopAnimationForPlayer(player, true);
        }
    }

    /**
     * Commandes {@code Bloc.Commandes} d'une caisse ouverte sur son bloc, lancées par la console : %player% (ou
     * %player_name%) est le joueur, %world% %x% %y% %z% le bloc, %crate% l'identifiant de la caisse, puis les
     * placeholders PlaceholderAPI du joueur. Rien pour une ouverture sans bloc (/crate open, menu /box).
     */
    private void runBlockCommands(Player player, Crate crate, Location crateLocation) {
        if (crateLocation == null || crateLocation.getWorld() == null || crate.getBlockCommands().isEmpty()) {
            return;
        }
        for (String command : crate.getBlockCommands()) {
            String line = command
                .replace("%player_name%", player.getName())
                .replace("%player%", player.getName())
                .replace("%world%", crateLocation.getWorld().getName())
                .replace("%x%", String.valueOf(crateLocation.getBlockX()))
                .replace("%y%", String.valueOf(crateLocation.getBlockY()))
                .replace("%z%", String.valueOf(crateLocation.getBlockZ()))
                .replace("%crate%", crate.getId());
            line = Papi.apply(player, line);
            if (line.startsWith("/")) {
                line = line.substring(1);
            }
            try {
                Bukkit.dispatchCommand(Bukkit.getConsoleSender(), line);
            } catch (RuntimeException e) {
                plugin.getLogger().log(Level.WARNING, "Crate " + crate.getId() + ": block command failed: " + line, e);
            }
        }
    }

    /** Animation de repli (Animation.Repli) d'une caisse dont la scène ne peut pas se jouer : toujours une animation en menu. */
    private Animation fallbackAnimation(Crate crate) {
        return getAnimation(crate.getAnimationConfig().getFallbackType())
            .filter(a -> !a.isWorld())
            .orElseGet(() -> getAnimation("ROULETTE").orElse(getAnimation("NONE").get()));
    }

    // ------------------------------------------------------------------ scènes

    /**
     * Le lot sort d'une scène : effets du palier, puis lot donné, sauf si le joueur peut encore le relancer (le dialogue
     * de relance arrive à la fin de la scène). {@code scene} est null quand la scène n'a pas pu se rejouer (relance sans
     * place) : le lot est alors donné tout de suite.
     */
    public void onSceneReveal(Player player, Scene scene) {
        ActiveAnimationInfo info = activeAnimations.get(player.getUniqueId());
        if (info == null) return;
        reveal(player, info.getCrate(), info.getChosenReward(), info.getCrateLocation(), info.getGuarantee(), scene);
        if (!info.isRewardGiven() && (info.hasRerollUsed() || !canReroll(player, info.getCrate()))) {
            info.setRewardGiven(true);
            activeAnimations.remove(player.getUniqueId(), info);
            giveReward(player, info.getCrate(), info.getChosenReward(), info.getCrateLocation());
        }
    }

    /** Fin d'une scène : dialogue de relance si le lot attend encore. */
    public void onSceneEnd(Player player, Scene scene) {
        if (!player.isOnline()) return;
        ActiveAnimationInfo info = activeAnimations.get(player.getUniqueId());
        if (info != null && !info.isRewardGiven()) {
            plugin.getRewardDialogs().showReroll(player, info.getChosenReward());
        }
    }

    /** Le joueur a quitté la scène (trop loin, autre monde) : son lot lui est donné tout de suite. */
    public void onSceneAbandon(Player player, Scene scene, boolean wasRevealed) {
        ActiveAnimationInfo info = activeAnimations.get(player.getUniqueId());
        if (info == null || info.isRewardGiven()) return;
        if (!wasRevealed) {
            reveal(player, info.getCrate(), info.getChosenReward(), info.getCrateLocation(), info.getGuarantee(), null);
        }
        info.setRewardGiven(true);
        activeAnimations.remove(player.getUniqueId(), info);
        giveReward(player, info.getCrate(), info.getChosenReward(), info.getCrateLocation());
    }

    /** Dialogue de relance : le joueur garde son lot (bouton, Échap ou délai dépassé). */
    public void keepReward(Player player) {
        ActiveAnimationInfo info = activeAnimations.get(player.getUniqueId());
        if (info == null || info.isRewardGiven()) return;
        info.setRewardGiven(true);
        activeAnimations.remove(player.getUniqueId(), info);
        giveReward(player, info.getCrate(), info.getChosenReward(), info.getCrateLocation());
    }

    public void performReroll(Player player) {
        ActiveAnimationInfo animInfo = getActiveAnimationInfo(player);
        if (animInfo == null || !animInfo.isAnimationFinished() || animInfo.isRewardGiven()) return;

        Crate crate = animInfo.getCrate();
        if (!player.hasPermission("shcrates.reroll." + crate.getId()) && !player.hasPermission("shcrates.reroll.*")) {
            messageManager.sendMessage(player, "no_permission_reroll");
            return;
        }

        // CORRECTION: Vérifier le flag de l'objet animInfo existant
        if (animInfo.hasRerollUsed()) {
            messageManager.sendMessage(player, "no_more_rerolls");
            return;
        }

        // CORRECTION: Mettre à jour le flag sur l'objet existant
        animInfo.setRerollUsed(true);
        messageManager.sendMessage(player, "reroll_successful");

        Draw redraw = drawReward(player, crate);
        Reward newReward = redraw == null ? null : redraw.reward();
        if (newReward == null) {
            messageManager.sendMessage(player, "reroll_failed_no_reward");
            player.closeInventory();
            return;
        }

        // CORRECTION: Mettre à jour l'objet existant au lieu d'en créer un nouveau
        animInfo.setChosenReward(newReward);
        animInfo.setGuarantee(redraw.guarantee());
        animInfo.setAnimationFinished(false);

        // Relancer l'animation sans consommer de nouvelle clé
        try {
            Runnable onAnimationFinish = () -> animInfo.setAnimationFinished(true);
            animInfo.getAnimation().play(player, crate, animInfo.getCrateLocation(), newReward, onAnimationFinish);
        } catch (Exception e) {
            plugin.getLogger().log(Level.SEVERE, "Error during reroll animation for " + player.getName(), e);
            player.closeInventory(); // Ferme pour donner la nouvelle récompense et nettoyer
        }
    }

    // ------------------------------------------------------------------ tirage

    /**
     * Tire un lot pour le joueur : parmi les lots du palier minimal si c'est sa toute première clé de cette caisse,
     * parmi les paliers de la jauge si elle est pleine, sinon parmi tous les lots qu'il peut gagner.
     * Ne change aucun compteur : ils avancent quand le lot est donné.
     */
    public Draw drawReward(Player player, Crate crate) {
        List<Reward> pool = crate.getEligibleRewards(player);
        if (pool.isEmpty()) {
            return null;
        }
        UUID uuid = player.getUniqueId();
        String crateId = crate.getId().toLowerCase();
        if (crate.getFirstOpenMinTier() != null && playerDataManager.getCounter(uuid, "premiere-" + crateId) == 0) {
            Tier min = configManager.getTier(crate.getFirstOpenMinTier());
            if (min != null) {
                List<Reward> best = pool.stream().filter(r -> tierRank(r) >= min.rank()).collect(Collectors.toList());
                if (!best.isEmpty()) {
                    return new Draw(Crate.pick(best), Guarantee.FIRST_OPEN);
                }
            }
        }
        Crate.Gauge gauge = crate.getGauge();
        if (gauge != null && playerDataManager.getCounter(uuid, "jauge-" + crateId) + 1 >= gauge.threshold()) {
            List<Reward> targets = pool.stream()
                .filter(r -> r.getTierId() != null && gauge.tierIds().contains(r.getTierId()))
                .collect(Collectors.toList());
            if (!targets.isEmpty()) {
                return new Draw(Crate.pick(targets), Guarantee.GAUGE);
            }
        }
        return new Draw(Crate.pick(pool), Guarantee.NONE);
    }

    /** Palier d'un lot, ou null pour un lot sans palier. */
    public Tier tierOf(Reward reward) {
        return reward == null ? null : configManager.getTier(reward.getTierId());
    }

    /** Rang du palier d'un lot, 0 sans palier. */
    public int tierRank(Reward reward) {
        Tier tier = tierOf(reward);
        return tier == null ? 0 : tier.rank();
    }

    /** Fait avancer les compteurs du joueur pour un lot donné : ouvertures, première clé, meilleur palier, jauge. */
    private void recordOpening(Player player, Crate crate, Reward reward, boolean quiet) {
        UUID uuid = player.getUniqueId();
        String crateId = crate.getId().toLowerCase();
        playerDataManager.addCounter(uuid, "ouvertures-" + crateId, 1);
        if (playerDataManager.getCounter(uuid, "premiere-" + crateId) == 0) {
            playerDataManager.setCounter(uuid, "premiere-" + crateId, 1);
        }
        int rank = tierRank(reward);
        if (rank > playerDataManager.getCounter(uuid, "meilleur-" + crateId)) {
            playerDataManager.setCounter(uuid, "meilleur-" + crateId, rank);
        }
        Crate.Gauge gauge = crate.getGauge();
        if (gauge != null) {
            String counter = "jauge-" + crateId;
            if (reward.getTierId() != null && gauge.tierIds().contains(reward.getTierId())) {
                playerDataManager.setCounter(uuid, counter, 0);
            } else {
                playerDataManager.addCounter(uuid, counter, 1);
            }
            if (!quiet) {
                sendGaugeStatus(player, crate);
            }
        }
    }

    /** Barre d'action avec l'état de la jauge, et un message quand la prochaine clé est garantie. */
    public void sendGaugeStatus(Player player, Crate crate) {
        Crate.Gauge gauge = crate.getGauge();
        if (gauge == null) return;
        int current = playerDataManager.getCounter(player.getUniqueId(), "jauge-" + crate.getId().toLowerCase());
        Map<String, String> ph = MessageManager.ph(
            "%gauge_name%", gauge.name(),
            "%current%", String.valueOf(current),
            "%threshold%", String.valueOf(gauge.threshold()),
            "%remaining%", String.valueOf(Math.max(1, gauge.threshold() - current)),
            "%crate_display_name%", crate.getDisplayName(),
            "%tiers%", gaugeTierNames(gauge));
        String bar = messageManager.getRawPrefixedMessage("gauge_actionbar", ph);
        if (!bar.isEmpty()) {
            player.sendActionBar(LEGACY.deserialize(bar));
        }
        if (current + 1 >= gauge.threshold()) {
            messageManager.sendRawMessage(player, "gauge_next_guaranteed", ph);
        }
    }

    /** Noms des paliers visés par une jauge, séparés par des virgules. */
    public String gaugeTierNames(Crate.Gauge gauge) {
        return gauge.tierIds().stream().map(configManager::getTier).filter(t -> t != null)
            .map(Tier::name).collect(Collectors.joining(ChatUtils.colorize("&7, ")));
    }

    // ------------------------------------------------------------------ dévoilement

    /**
     * Le lot apparaît : son, feu d'artifice, animation du totem et titre selon son palier, et le message de la
     * garantie qui l'a imposé. Un lot sans palier garde l'ancien comportement (son de la caisse, FireworkOnWin).
     */
    public void reveal(Player player, Crate crate, Reward reward, Location crateLocation, Guarantee guarantee) {
        reveal(player, crate, reward, crateLocation, guarantee, null);
    }

    /**
     * @param scene scène d'où sort le lot, ou null : le feu d'artifice éclate alors au-dessus du bloc ou du joueur ; avec
     *              une scène, au-dessus du lot, et seuls ceux qui la voient le voient.
     */
    public void reveal(Player player, Crate crate, Reward reward, Location crateLocation, Guarantee guarantee, Scene scene) {
        if (reward == null || !player.isOnline()) return;
        Tier tier = tierOf(reward);
        Location fireworkAt = scene != null ? scene.focus().add(0, 0.6, 0)
            : crateLocation != null ? crateLocation.clone().add(0.5, 1.5, 0.5) : player.getLocation().add(0, 2, 0);
        if (tier == null) {
            SoundUtils.play(player, crate.getAnimationConfig().getSoundWin(), 1f, 1f);
            if (reward.hasFireworkOnWin() && (crateLocation != null || scene != null)) {
                spawnFirework(fireworkAt, scene);
            }
        } else {
            playSound(player, tier.sound(), tier.volume(), tier.pitch());
            if (tier.firework()) {
                spawnFirework(fireworkAt, scene);
            }
            if (tier.totem()) {
                // le lot lui-même jaillit à l'écran du joueur, à la place du totem
                ItemTotem.play(plugin, player, reward.getDisplayItemStack());
            }
            // dans une scène, le titre cacherait le lot au centre de l'écran : la scène l'affiche à sa fin
            if (scene == null) {
                showTierTitle(player, reward);
            }
        }
        if (guarantee == Guarantee.FIRST_OPEN) {
            messageManager.sendRawMessage(player, "guarantee_first_open", MessageManager.ph("%crate_display_name%", crate.getDisplayName()));
        } else if (guarantee == Guarantee.GAUGE && crate.getGauge() != null) {
            messageManager.sendRawMessage(player, "guarantee_gauge", MessageManager.ph(
                "%gauge_name%", crate.getGauge().name(), "%crate_display_name%", crate.getDisplayName()));
        }
    }

    /** Titre et sous-titre du palier du lot (rien pour un lot sans palier ou un palier sans titre). */
    public void showTierTitle(Player player, Reward reward) {
        Tier tier = tierOf(reward);
        if (tier == null || !player.isOnline() || (tier.title().isEmpty() && tier.subtitle().isEmpty())) return;
        player.showTitle(Title.title(
            LEGACY.deserialize(ChatUtils.colorize(tier.title().replace("%reward%", reward.getDisplayName()))),
            LEGACY.deserialize(ChatUtils.colorize(tier.subtitle().replace("%reward%", reward.getDisplayName())))));
    }

    /** Fin de l'hologramme d'une QuickCrate : dévoilement avec la garantie retenue à l'ouverture. */
    public void revealQuick(Player player, Crate crate, Reward reward, Location crateLocation) {
        Guarantee guarantee = pendingQuickGuarantee.remove(player.getUniqueId());
        reveal(player, crate, reward, crateLocation, guarantee == null ? Guarantee.NONE : guarantee);
    }

    /** Vitre du cadre pendant le ralentissement : celle du palier du lot, aucune pour un lot sans palier ou sans vitre. */
    public org.bukkit.Material suspenseGlass(Reward reward) {
        Tier tier = tierOf(reward);
        return tier == null ? null : tier.glass();
    }

    private void playSound(Player player, String soundName, float volume, float pitch) {
        if (soundName == null || soundName.isEmpty()) return;
        Sound sound = SoundUtils.sound(soundName);
        if (sound != null) {
            player.playSound(player.getLocation(), sound, volume, pitch);
        }
    }

    /** Le joueur peut relancer ce tirage (relance activée et droit sur la caisse). */
    public boolean canReroll(Player player, Crate crate) {
        return configManager.isRerollEnabled() && crate.isRerollAllowed()
            && (player.hasPermission("shcrates.reroll." + crate.getId()) || player.hasPermission("shcrates.reroll.*"));
    }

    /**
     * Fin du défilement d'une animation en GUI : le lot est dévoilé, puis donné tout de suite si le joueur ne peut
     * plus le relancer. Sinon il l'est à la fermeture du GUI, une fois le choix fait.
     */
    public void onSpinFinished(Player player) {
        ActiveAnimationInfo info = activeAnimations.get(player.getUniqueId());
        if (info == null) return;
        reveal(player, info.getCrate(), info.getChosenReward(), info.getCrateLocation(), info.getGuarantee());
        if (!info.isRewardGiven() && (info.hasRerollUsed() || !canReroll(player, info.getCrate()))) {
            info.setRewardGiven(true);
            giveReward(player, info.getCrate(), info.getChosenReward(), info.getCrateLocation());
        }
    }

    // ------------------------------------------------------------------ ouverture multiple

    public void openAllCrates(Player player, Crate crate) {
        openAllCrates(player, crate, null);
    }

    /**
     * Ouvre d'un coup les clés du joueur pour une caisse (virtuelles d'abord, puis physiques de l'inventaire),
     * {@code ouverture_multiple.par_tick} par tick et {@code ouverture_multiple.max} au plus. S'arrête quand
     * l'inventaire est plein. Un récapitulatif, un seul son et le dévoilement du meilleur lot à la fin.
     */
    public void openAllCrates(Player player, Crate crate, Location crateLocation) {
        UUID uuid = player.getUniqueId();
        if (!crate.isOpenAllAllowed()) {
            messageManager.sendRawMessage(player, "openall_not_allowed", MessageManager.ph("%crate_display_name%", crate.getDisplayName()));
            return;
        }
        if (isPlayerInAnimation(player) || isBulkOpening(player)) {
            messageManager.sendMessage(player, "error_already_in_animation");
            return;
        }
        if (!playerDataManager.isReady(uuid)) {
            messageManager.sendMessage(player, "network_loading");
            return;
        }
        int available = playerDataManager.getVirtualKeys(uuid, crate.getInternalID()) + countPhysicalKeys(player, crate);
        if (available <= 0) {
            messageManager.sendMessage(player, "no_key_any", MessageManager.ph("%key_name%", crate.getKeyConfig().getName()));
            return;
        }
        int toOpen = Math.min(available, configManager.getOpenAllMax());
        int perTick = configManager.getOpenAllPerTick();
        bulkOpening.add(uuid);
        // une seule fois pour toute l'ouverture multiple, sans délai
        runBlockCommands(player, crate, crateLocation);
        messageManager.sendRawMessage(player, "openall_starting", MessageManager.ph(
            "%amount%", String.valueOf(toOpen), "%crate_display_name%", crate.getDisplayName()));

        new BukkitRunnable() {
            private int opened = 0;
            private final Map<String, Integer> counts = new LinkedHashMap<>();
            private final Map<String, Reward> byId = new HashMap<>();
            private Reward best = null;
            private boolean inventoryFull = false;

            @Override
            public void run() {
                boolean done = !player.isOnline();
                for (int i = 0; i < perTick && !done; i++) {
                    if (opened >= toOpen) {
                        done = true;
                        break;
                    }
                    if (player.getInventory().firstEmpty() == -1) {
                        inventoryFull = true;
                        done = true;
                        break;
                    }
                    if (!consumeVirtualKey(player, crate) && !consumePhysicalKey(player, crate)) {
                        done = true;
                        break;
                    }
                    Draw draw = drawReward(player, crate);
                    if (draw == null || draw.reward() == null) {
                        // rien de gagnable : la clé est rendue en virtuelle
                        playerDataManager.addVirtualKeys(uuid, crate.getInternalID(), 1);
                        messageManager.sendMessage(player, "error_no_eligible_reward", MessageManager.ph("%crate_display_name%", crate.getDisplayName()));
                        done = true;
                        break;
                    }
                    Reward reward = draw.reward();
                    giveReward(player, crate, reward, crateLocation, true, true);
                    opened++;
                    counts.merge(reward.getId(), 1, Integer::sum);
                    byId.putIfAbsent(reward.getId(), reward);
                    if (best == null || tierRank(reward) > tierRank(best)) {
                        best = reward;
                    }
                }
                if (done || opened >= toOpen) {
                    this.cancel();
                    finish();
                }
            }

            private void finish() {
                bulkOpening.remove(uuid);
                playerDataManager.savePlayerData(uuid);
                if (!player.isOnline()) return;
                Bukkit.getScheduler().runTask(plugin, player::updateInventory);
                if (opened > 0) {
                    messageManager.sendRawMessage(player, "openall_summary_header", MessageManager.ph(
                        "%amount%", String.valueOf(opened), "%crate_display_name%", crate.getDisplayName()));
                    // du plus courant au plus rare : le meilleur lot finit en bas du chat, sous les yeux
                    counts.entrySet().stream()
                        .sorted(Comparator.comparingInt((Map.Entry<String, Integer> e) -> tierRank(byId.get(e.getKey())))
                            .thenComparing(Map.Entry::getValue, Comparator.reverseOrder()))
                        .forEach(e -> {
                            Reward r = byId.get(e.getKey());
                            Tier t = tierOf(r);
                            messageManager.sendRawMessage(player, "openall_summary_line", MessageManager.ph(
                                "%count%", String.valueOf(e.getValue()),
                                "%reward_display_name%", r.getDisplayName(),
                                "%tier%", t == null ? "" : t.name()));
                        });
                    Tier bestTier = tierOf(best);
                    messageManager.sendRawMessage(player, "openall_summary_best", MessageManager.ph(
                        "%reward_display_name%", best.getDisplayName(), "%tier%", bestTier == null ? "" : bestTier.name()));
                    reveal(player, crate, best, crateLocation, Guarantee.NONE);
                    sendGaugeStatus(player, crate);
                }
                if (inventoryFull) {
                    int left = playerDataManager.getVirtualKeys(uuid, crate.getInternalID()) + countPhysicalKeys(player, crate);
                    messageManager.sendRawMessage(player, "openall_inventory_full", MessageManager.ph(
                        "%remaining%", String.valueOf(left), "%crate_display_name%", crate.getDisplayName()));
                }
            }
        }.runTaskTimer(plugin, 1L, 1L);
    }

    private int countPhysicalKeys(Player player, Crate crate) {
        int amount = 0;
        for (ItemStack item : player.getInventory().getStorageContents()) {
            if (crateManager.isPhysicalKey(item, crate)) amount += item.getAmount();
        }
        return amount;
    }

    /** Consomme une clé virtuelle ; faux s'il n'y en a plus. */
    private boolean consumeVirtualKey(Player player, Crate crate) {
        return playerDataManager.getVirtualKeys(player.getUniqueId(), crate.getInternalID()) > 0
            && playerDataManager.consumeVirtualKey(player.getUniqueId(), crate.getInternalID());
    }

    /** Consomme une clé physique, d'abord celle de la main ; faux s'il n'y en a plus. */
    private boolean consumePhysicalKey(Player player, Crate crate) {
        ItemStack hand = player.getInventory().getItemInMainHand();
        if (crateManager.isPhysicalKey(hand, crate)) {
            hand.setAmount(hand.getAmount() - 1);
            return true;
        }
        for (ItemStack item : player.getInventory().getStorageContents()) {
            if (crateManager.isPhysicalKey(item, crate)) {
                item.setAmount(item.getAmount() - 1);
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------ remise du lot

    public void giveReward(Player player, Crate crate, Reward reward, Location physicalCrateLocation) {
        giveReward(player, crate, reward, physicalCrateLocation, false);
    }

    public void giveReward(Player player, Crate crate, Reward reward, Location physicalCrateLocation, boolean immediate) {
        giveReward(player, crate, reward, physicalCrateLocation, immediate, false);
    }

    /**
     * @param immediate true quand le joueur ne sera plus là au tick suivant (déconnexion, arrêt) :
     *                  les commandes de récompense sont alors exécutées tout de suite.
     */
    /**
     * @param quiet vrai pendant une ouverture multiple : pas de message par lot ni de barre de jauge, le
     *              récapitulatif s'en charge ; l'annonce au serveur d'un lot rare reste.
     */
    public void giveReward(Player player, Crate crate, Reward reward, Location physicalCrateLocation, boolean immediate, boolean quiet) {
        giveReward(player, crate, reward, physicalCrateLocation, immediate, quiet, !quiet);
    }

    /**
     * @param talk vrai pour écrire le bloc du lot : message de gain (titre), puis les commandes (qui écrivent leurs
     *             lignes : clés, SHCoins…), puis les Messages du lot. Une ouverture à plusieurs tirages parle lot par
     *             lot (quiet, mais talk) ; /crate openall se tait (récapitulatif).
     */
    public void giveReward(Player player, Crate crate, Reward reward, Location physicalCrateLocation, boolean immediate,
                           boolean quiet, boolean talk) {
        if (reward == null) return;
        if (!player.isOnline()) {
            plugin.getLogger().warning(String.format("Reward %s from %s NOT given: %s is offline.", reward.getDisplayName(), crate.getDisplayName(), player.getName()));
            return;
        }

        Runnable give = () -> {
            Tier tier = tierOf(reward);
            if (talk) {
                sendWinMessage(player, crate, reward);
            }
            for (String cmd : reward.getCommands()) {
                Bukkit.dispatchCommand(Bukkit.getConsoleSender(), Papi.apply(player, cmd.replace("%player_name%", player.getName())));
            }
            if (talk) {
                for (String msg : reward.getMessages()) {
                    player.sendMessage(ChatUtils.colorize(msg.replace("%player_name%", player.getName())));
                }
            }
            if (tier != null && tier.announce()) {
                String announce = messageManager.getRawPrefixedMessage("announce_win", MessageManager.ph(
                    "%player_name%", player.getName(), "%reward_display_name%", reward.getDisplayName(),
                    "%crate_display_name%", crate.getDisplayName(), "%tier%", tier.name()));
                if (!announce.isEmpty()) {
                    // le gagnant a déjà entendu son lot : le son d'annonce ne va qu'aux autres
                    Bukkit.getOnlinePlayers().forEach(p -> {
                        p.sendMessage(announce);
                        if (!p.getUniqueId().equals(player.getUniqueId())) {
                            SoundUtils.play(p, tier.announceSound(), 0.6f, 1.0f);
                        }
                    });
                    Bukkit.getConsoleSender().sendMessage(announce);
                }
            }
            recordOpening(player, crate, reward, quiet);
            if (!quiet) {
                playerDataManager.savePlayerData(player.getUniqueId());
                Bukkit.getScheduler().runTask(plugin, player::updateInventory);
            }
            ActionLog.write(plugin, crate.getLogFile(), configManager.getRewardLogFormat()
                    .replace("%player_name%", player.getName())
                    .replace("%reward_name%", reward.getDisplayName()));
            if (configManager.isLogRewardsToConsole()) {
                plugin.getLogger().info(String.format("%s won: %s from %s", player.getName(), reward.getDisplayName(), crate.getDisplayName()));
            }
        };
        // Plugin en cours d'arrêt : runTask lèverait une exception et la récompense serait perdue
        if (immediate || !plugin.isEnabled()) {
            give.run();
        } else {
            Bukkit.getScheduler().runTask(plugin, give);
        }
    }

    /** Message de gain d'un lot : MessageGain de la caisse s'il y en a un (butin, voucher...), sinon crate_opened. */
    private void sendWinMessage(Player player, Crate crate, Reward reward) {
        Tier tier = tierOf(reward);
        if (crate.getWinMessage() != null) {
            // MessageGain: '' = pas de titre par lot (le titre est écrit une fois à l'ouverture, ex. piñata de la VoteParty)
            if (crate.getWinMessage().isEmpty()) return;
            player.sendMessage(ChatUtils.colorize(crate.getWinMessage()
                .replace("%crate_display_name%", crate.getDisplayName())
                .replace("%reward_display_name%", reward.getDisplayName())
                .replace("%tier%", tier == null ? "" : tier.name())
                .replace("%player_name%", player.getName())));
        } else {
            messageManager.sendMessage(player, "crate_opened", MessageManager.ph("%crate_display_name%", crate.getDisplayName(),
                "%reward_display_name%", reward.getDisplayName(), "%tier%", tier == null ? "" : tier.name()));
        }
    }

    // ------------------------------------------------------------------ ouvertures à plusieurs tirages

    /** Lots d'une ouverture à plusieurs tirages : ceux que la scène montre, dans son ordre, et ceux déjà donnés. */
    private static final class MultiOpening {
        final Crate crate;
        final List<Reward> shown;
        final boolean[] given;

        MultiOpening(Crate crate, List<Reward> shown) {
            this.crate = crate;
            this.shown = shown;
            this.given = new boolean[shown.size()];
        }
    }

    /**
     * Ouverture d'une caisse à plusieurs tirages (option Tirages) : tous ses lots sont tirés d'un coup et montrés par une
     * seule scène (PINATA), chacun donné quand il rejoint le joueur, avec le message de gain de la caisse. Les tirages
     * perdants (option Vide) ne sont pas montrés. Sans scène possible (pas de place, joueur Bedrock), tout est donné de suite.
     *
     * @return faux si rien n'a pu être tiré
     */
    public boolean startMultiOpening(Player player, Crate crate) {
        List<Reward> drawn = new ArrayList<>();
        for (int i = 0; i < crate.getDraws(); i++) {
            Draw draw = drawReward(player, crate);
            if (draw != null && draw.reward() != null) drawn.add(draw.reward());
        }
        if (drawn.isEmpty()) {
            plugin.getLogger().warning("Tirages " + crate.getId() + " pour " + player.getName() + " : aucune récompense possible.");
            messageManager.sendMessage(player, "error_no_eligible_reward", MessageManager.ph("%crate_display_name%", crate.getDisplayName()));
            return false;
        }
        for (Reward r : drawn) {
            if (r.isEmpty()) giveReward(player, crate, r, null, false, true);
        }
        // du plus courant au plus rare (tri stable : l'ordre du tirage à palier égal) : le meilleur sort et arrive en dernier
        List<Reward> shown = drawn.stream().filter(r -> !r.isEmpty())
            .sorted(Comparator.comparingInt(this::tierRank)).collect(Collectors.toList());
        MultiOpening opening = new MultiOpening(crate, shown);
        multiOpenings.put(player.getUniqueId(), opening);

        SceneManager scenes = plugin.getSceneManager();
        SceneKind kind = null;
        for (SceneKind k : SceneKind.values()) {
            if (k.multi() && k.type().equalsIgnoreCase(crate.getAnimationConfig().getType())) kind = k;
        }
        Placement placement = null;
        if (kind != null && scenes != null && !shown.isEmpty() && !(scenes.settings().bedrockFallback() && scenes.isBedrock(player))) {
            placement = scenes.prepare(player, kind) == null ? null : scenes.placementFor(player, kind);
        }
        if (placement == null) {
            finishMultiOpening(player, opening);
            return true;
        }
        if (player.getOpenInventory().getType() != org.bukkit.event.inventory.InventoryType.CRAFTING
            && !guiManager.isAnimationInventory(player.getOpenInventory().getTopInventory())) {
            player.closeInventory();
        }
        Scene scene = scenes.playMulti(player, crate, shown, placement, kind, false, new MultiSceneListener() {
            @Override
            public void onCollect(Scene s, int index) {
                giveMultiReward(player, opening, index, false);
            }

            @Override
            public void onCollectNow(Scene s, int index) {
                giveMultiRewardNow(player, opening, index);
            }

            @Override
            public void onReveal(Scene s) {
                // les lots sont donnés un par un (onCollect)
            }

            @Override
            public void onEnd(Scene s) {
                finishMultiOpening(player, opening);
            }

            @Override
            public void onAbandon(Scene s, boolean wasRevealed) {
                finishMultiOpening(player, opening);
            }
        });
        if (scene == null) {
            finishMultiOpening(player, opening);
        }
        return true;
    }

    private void giveMultiReward(Player player, MultiOpening opening, int index, boolean immediate) {
        if (index < 0 || index >= opening.shown.size() || opening.given[index]) return;
        opening.given[index] = true;
        Reward reward = opening.shown.get(index);
        boolean talk = !immediate && player.isOnline();
        giveReward(player, opening.crate, reward, null, immediate, true, talk);
        if (talk) {
            Bukkit.getScheduler().runTask(plugin, player::updateInventory);
        }
    }

    /** Comme {@link #giveMultiReward}, mais les commandes du lot sont jouées avant le retour (pas au tick suivant). */
    private void giveMultiRewardNow(Player player, MultiOpening opening, int index) {
        if (index < 0 || index >= opening.shown.size() || opening.given[index]) return;
        opening.given[index] = true;
        // pas de renvoi de tout l'inventaire (≈7 Ko) : les commandes qui donnent un objet envoient déjà la case changée
        giveReward(player, opening.crate, opening.shown.get(index), null, true, true, player.isOnline());
    }

    /** Fin de l'ouverture : les lots pas encore donnés le sont (dans l'ordre), puis les données du joueur sont écrites. */
    private void finishMultiOpening(Player player, MultiOpening opening) {
        if (multiOpenings.get(player.getUniqueId()) != opening) return;
        for (int i = 0; i < opening.shown.size(); i++) giveMultiReward(player, opening, i, false);
        multiOpenings.remove(player.getUniqueId(), opening);
        playerDataManager.savePlayerData(player.getUniqueId());
    }

    /** Déconnexion ou arrêt du plugin pendant une ouverture à plusieurs tirages : le reste est donné tout de suite. */
    public void flushMultiOpening(Player player) {
        MultiOpening opening = multiOpenings.remove(player.getUniqueId());
        if (opening == null) return;
        if (plugin.getSceneManager() != null) plugin.getSceneManager().abort(player);
        for (int i = 0; i < opening.shown.size(); i++) giveMultiReward(player, opening, i, true);
        playerDataManager.savePlayerData(player.getUniqueId());
    }

    public void spawnFirework(Location location) {
        spawnFirework(location, null);
    }

    /** Feu d'artifice qui ne blesse personne ; pour une scène, montré seulement à ceux qui la voient. */
    public void spawnFirework(Location location, Scene scene) {
        if (location == null || location.getWorld() == null) return;
        Firework firework = location.getWorld().spawn(location, Firework.class, fw -> {
            FireworkMeta fwm = fw.getFireworkMeta();
            fwm.setPower(1);
            fwm.addEffect(FireworkEffect.builder().with(FireworkEffect.Type.BALL_LARGE).withColor(Color.ORANGE, Color.YELLOW).withFade(Color.WHITE).build());
            fw.setFireworkMeta(fwm);
            if (plugin.getSceneManager() != null) plugin.getSceneManager().tagFirework(fw);
            if (scene != null) fw.setVisibleByDefault(false);
        });
        if (scene != null) {
            for (Player viewer : scene.viewers()) viewer.showEntity(plugin, firework);
        }
        firework.detonate();
    }

    // ------------------------------------------------------------------ ouvertures sans clé

    /**
     * /shcrates forceopen : ouvre {@code count} fois la caisse au joueur sans clé, avec son animation (récompense d'un boss,
     * d'un événement...). La première commence tout de suite si le joueur n'ouvre rien, chaque suivante à la fin de la
     * précédente (scène terminée, menu de l'animation fermé).
     */
    public void queueForcedOpenings(Player player, Crate crate, int count) {
        java.util.ArrayDeque<String> queue = forcedOpenings.computeIfAbsent(player.getUniqueId(), k -> new java.util.ArrayDeque<>());
        for (int i = 0; i < count; i++) {
            queue.add(crate.getId());
        }
        startNextForcedOpenings();
        if (!forcedOpenings.isEmpty() && forcedTask == null) {
            forcedTask = Bukkit.getScheduler().runTaskTimer(plugin, this::startNextForcedOpenings, 10L, 10L);
        }
    }

    /** Lance l'ouverture suivante de chaque joueur qui n'a plus rien en cours. */
    private void startNextForcedOpenings() {
        for (UUID uuid : new ArrayList<>(forcedOpenings.keySet())) {
            Player player = Bukkit.getPlayer(uuid);
            java.util.ArrayDeque<String> queue = forcedOpenings.get(uuid);
            if (player == null || queue == null) {
                continue; // déconnexion : soldée par flushForcedOpenings
            }
            if (isPlayerInAnimation(player) || isBulkOpening(player)
                || (plugin.getSceneManager() != null && plugin.getSceneManager().sceneOf(player) != null)
                || guiManager.isAnimationInventory(player.getOpenInventory().getTopInventory())) {
                continue;
            }
            String crateId = queue.poll();
            if (queue.isEmpty()) forcedOpenings.remove(uuid);
            Optional<Crate> crate = crateId == null ? Optional.empty() : crateManager.getCrate(crateId);
            if (crate.isEmpty()) continue;
            if (crate.get().getDraws() > 1) {
                startMultiOpening(player, crate.get());
                continue;
            }
            Draw draw = drawReward(player, crate.get());
            if (draw == null || draw.reward() == null) {
                plugin.getLogger().warning("forceopen " + crateId + " pour " + player.getName() + " : aucune récompense possible.");
                messageManager.sendMessage(player, "error_no_eligible_reward", MessageManager.ph("%crate_display_name%", crate.get().getDisplayName()));
                continue;
            }
            startCrateOpeningLogic(player, crate.get(), null, draw, false, false, crate.get().getAnimationConfig().getType());
        }
        if (forcedOpenings.isEmpty() && forcedTask != null) {
            forcedTask.cancel();
            forcedTask = null;
        }
    }

    /**
     * Déconnexion ou arrêt du plugin : les ouvertures sans clé encore en attente sont données tout de suite, sans animation.
     */
    public void flushForcedOpenings(Player player) {
        java.util.ArrayDeque<String> queue = forcedOpenings.remove(player.getUniqueId());
        if (queue == null) return;
        for (String crateId : queue) {
            Optional<Crate> crate = crateManager.getCrate(crateId);
            if (crate.isEmpty()) continue;
            for (int i = 0; i < crate.get().getDraws(); i++) {
                Draw draw = drawReward(player, crate.get());
                if (draw != null && draw.reward() != null) {
                    giveReward(player, crate.get(), draw.reward(), null, true);
                }
            }
        }
    }

    /**
     * @param giveRewardIfApplicable true pour donner la récompense pas encore donnée, immédiatement
     *                               (utilisé à la déconnexion, où le joueur ne sera plus là au tick suivant).
     */
    public void stopAnimationForPlayer(Player player, boolean giveRewardIfApplicable) {
        ActiveAnimationInfo animInfo = activeAnimations.remove(player.getUniqueId());
        if (animInfo != null) {
            animInfo.getAnimation().stop(player, false);
            if (giveRewardIfApplicable && !animInfo.isRewardGiven()) {
                animInfo.setRewardGiven(true);
                giveReward(player, animInfo.getCrate(), animInfo.getChosenReward(), animInfo.getCrateLocation(), true);
            }
        }
    }

    /**
     * Arrêt du plugin : toutes les ouvertures en cours sont soldées, récompense comprise.
     */
    public void finishAllAnimations() {
        if (forcedTask != null) {
            forcedTask.cancel();
            forcedTask = null;
        }
        for (UUID uuid : new ArrayList<>(forcedOpenings.keySet())) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null) {
                flushForcedOpenings(player);
            } else {
                plugin.getLogger().warning("forceopen " + forcedOpenings.remove(uuid) + " NOT given: player " + uuid + " is offline.");
            }
        }
        for (UUID uuid : new ArrayList<>(multiOpenings.keySet())) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null) {
                flushMultiOpening(player);
            } else {
                plugin.getLogger().warning("Tirages " + multiOpenings.remove(uuid).crate.getId() + " NOT given: player " + uuid + " is offline.");
            }
        }
        for (UUID uuid : new ArrayList<>(activeAnimations.keySet())) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null) {
                stopAnimationForPlayer(player, true);
            } else {
                ActiveAnimationInfo animInfo = activeAnimations.remove(uuid);
                if (animInfo != null && !animInfo.isRewardGiven()) {
                    plugin.getLogger().warning("Reward " + animInfo.getChosenReward().getDisplayName() + " NOT given: player " + uuid + " is offline.");
                }
            }
        }
    }

    public void addDisplayEntity(Location location, Entity entity) {
        activeDisplayEntities.computeIfAbsent(location.getBlock().getLocation(), k -> new ArrayList<>()).add(entity);
    }

    public void clearDisplayEntities(Location location) {
        List<Entity> entities = activeDisplayEntities.remove(location.getBlock().getLocation());
        if (entities != null) {
            entities.forEach(entity -> {
                if (entity != null && entity.isValid()) {
                    entity.remove();
                }
            });
        }
    }

    /**
     * --- CORRECTION 3 : AJOUT D'UNE MÉTHODE DE NETTOYAGE GLOBAL ---
     * Nettoie TOUTES les entités d'affichage actives gérées par ce manager.
     * Doit être appelée lors de la désactivation du plugin pour éviter que des entités
     * ne restent dans le monde après un redémarrage ou un /reload.
     */
    public void cleanupAllDisplayEntities() {
        if (activeDisplayEntities.isEmpty()) {
            return;
        }
        int count = 0;
        // Itérer sur une copie des valeurs pour éviter ConcurrentModificationException
        for (List<Entity> entityList : new ArrayList<>(activeDisplayEntities.values())) {
            if (entityList != null) {
                for (Entity entity : entityList) {
                    if (entity != null && entity.isValid()) {
                        entity.remove();
                        count++;
                    }
                }
            }
        }
        activeDisplayEntities.clear();
        if (count > 0) {
            plugin.getLogger().info("Removed " + count + " leftover display entities.");
        }
    }


    public static class ActiveAnimationInfo {
        private final Animation animation;
        private final Crate crate;
        private Reward chosenReward;
        private final Location crateLocation;
        private boolean rewardGiven;
        private boolean animationFinished;
        private boolean rerollUsed;
        private Guarantee guarantee = Guarantee.NONE;

        public ActiveAnimationInfo(Animation animation, Crate crate, Reward chosenReward, Location crateLocation) {
            this.animation = animation;
            this.crate = crate;
            this.chosenReward = chosenReward;
            this.crateLocation = crateLocation;
            this.rewardGiven = false;
            this.animationFinished = false;
            this.rerollUsed = false;
        }

        public Animation getAnimation() {
            return animation;
        }

        public Crate getCrate() {
            return crate;
        }

        public Reward getChosenReward() {
            return chosenReward;
        }

        public void setChosenReward(Reward reward) {
            this.chosenReward = reward;
        }

        public Location getCrateLocation() {
            return crateLocation;
        }

        public boolean isRewardGiven() {
            return rewardGiven;
        }

        public void setRewardGiven(boolean rewardGiven) {
            this.rewardGiven = rewardGiven;
        }

        public boolean isAnimationFinished() {
            return animationFinished;
        }

        public void setAnimationFinished(boolean animationFinished) {
            this.animationFinished = animationFinished;
        }

        public boolean hasRerollUsed() {
            return rerollUsed;
        }

        public void setRerollUsed(boolean rerollUsed) {
            this.rerollUsed = rerollUsed;
        }

        public Guarantee getGuarantee() {
            return guarantee;
        }

        public void setGuarantee(Guarantee guarantee) {
            this.guarantee = guarantee == null ? Guarantee.NONE : guarantee;
        }
    }
}
