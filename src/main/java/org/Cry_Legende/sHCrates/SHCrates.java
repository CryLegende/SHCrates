package org.Cry_Legende.sHCrates;

import org.Cry_Legende.sHCrates.animations.AnimationManager;
import org.Cry_Legende.sHCrates.commands.CrateCommand;
import org.Cry_Legende.sHCrates.config.ConfigManager;
import org.Cry_Legende.sHCrates.config.CrateConfigManager;
import org.Cry_Legende.sHCrates.config.MessageManager;
import org.Cry_Legende.sHCrates.crates.CrateManager;
import org.Cry_Legende.sHCrates.dialogs.RewardDialogs;
import org.Cry_Legende.sHCrates.scenes.SceneManager;
import org.Cry_Legende.sHCrates.gui.GUIManager;
import org.Cry_Legende.sHCrates.listeners.BlockBreakListener;
import org.Cry_Legende.sHCrates.listeners.InventoryClickListener;
import org.Cry_Legende.sHCrates.listeners.PlayerInteractListener;
import org.Cry_Legende.sHCrates.listeners.PlayerQuitListener;
import org.Cry_Legende.sHCrates.listeners.WorldLoadListener;
import org.Cry_Legende.sHCrates.network.KeyDatabase;
import org.Cry_Legende.sHCrates.network.NetworkKeys;
import org.Cry_Legende.sHCrates.network.NetworkLink;
import org.Cry_Legende.sHCrates.network.ShNetworkLink;
import org.Cry_Legende.sHCrates.placeholders.SHCratesExpansion;
import org.Cry_Legende.sHCrates.storage.PendingKeys;
import org.Cry_Legende.sHCrates.storage.PlayerDataManager;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;

import java.time.Duration;
import java.util.Objects;
import java.util.Set;
import java.util.logging.Level;

public final class SHCrates extends JavaPlugin {

    private static SHCrates instance;

    private ConfigManager configManager;
    private MessageManager messageManager;
    private CrateConfigManager crateConfigManager;
    private CrateManager crateManager;
    private GUIManager guiManager;
    private AnimationManager animationManager;
    private PlayerDataManager playerDataManager;
    private PendingKeys pendingKeys;
    // Scènes d'ouverture jouées dans le monde (Box Légendaire, Box Cosmétique) et dialogues de fin
    private SceneManager sceneManager;
    private RewardDialogs rewardDialogs;
    // Non nul seulement avec SHNetwork : clés mises de côté dans la base partagée
    private NetworkKeys network;
    // Remplace les clés données avec un ancien format par la clé actuelle de leur caisse
    private ConversionObjets conversion;

    private boolean placeholderApiHooked = false;

    @Override
    public void onEnable() {
        instance = this;

        // 1. Initialisation et chargement des configurations
        this.configManager = new ConfigManager(this);
        this.configManager.loadConfigs();

        this.messageManager = new MessageManager(this);
        this.messageManager.loadMessages();

        this.crateConfigManager = new CrateConfigManager(this);
        // Le chargement des crates individuelles sera fait par CrateManager

        // 2. Initialisation des managers principaux
        this.playerDataManager = new PlayerDataManager(this);
        this.pendingKeys = new PendingKeys(this);
        this.crateManager = new CrateManager(this);
        this.guiManager = new GUIManager(this);
        this.animationManager = new AnimationManager(this);
        this.sceneManager = new SceneManager(this);
        this.rewardDialogs = new RewardDialogs(this, configManager.getBoolean("aveugler-pendant-dialogues", true));

        // Charger les données des crates (y compris les emplacements physiques et les types de crates)
        this.crateManager.loadCrates(); // Cela va charger les .yml de crates/ et les emplacements
        enableNetwork();
        this.playerDataManager.loadAllPlayerData(); // Charger les données des joueurs (clés mises de côté)

        // 3. Enregistrement des commandes
        registerCommands();

        // 4. Enregistrement des listeners
        registerListeners();
        sceneManager.start();
        pendingKeys.start();
        startConversion();

        // 5. Hook avec PlaceholderAPI
        if (Bukkit.getPluginManager().getPlugin("PlaceholderAPI") != null) {
            new SHCratesExpansion(this).register();
            placeholderApiHooked = true;
        } else {
            getLogger().warning("PlaceholderAPI not found. Some placeholder features will be disabled.");
        }

        if (configManager.isDebugMode()) {
            getLogger().log(Level.INFO, "[DEBUG] SHCrates is running in debug mode.");
        }
    }

    @Override
    public void onDisable() {
        if (conversion != null) {
            conversion.arreter();
        }
        // Solder les ouvertures en cours AVANT toute sauvegarde : le plugin étant déjà désactivé,
        // aucune tâche ne peut plus être planifiée, les récompenses sont donc données tout de suite.
        if (pendingKeys != null) {
            pendingKeys.stop();
        }
        if (animationManager != null) {
            animationManager.finishAllAnimations();
        }

        // Scènes : entités retirées (les lots viennent d'être soldés), vue rendue aux joueurs d'un dialogue
        if (sceneManager != null) {
            sceneManager.shutdown();
        }
        if (rewardDialogs != null) {
            rewardDialogs.shutdown();
        }

        // --- CORRECTION 4 : APPEL AU NETTOYAGE GLOBAL ---
        // Nettoie toutes les entités d'affichage potentiellement restantes pour
        // éviter qu'elles ne persistent après un arrêt ou un reload.
        if (animationManager != null) {
            animationManager.cleanupAllDisplayEntities();
        }

        // Fermer les inventaires ouverts par le plugin pour éviter les problèmes
        if (guiManager != null) {
            guiManager.closeAllPluginInventories();
        }

        // Sauvegarder les données importantes (après les récompenses, qui peuvent donner des clés)
        if (playerDataManager != null) {
            playerDataManager.saveAllPlayerData();
        }
        if (crateManager != null) {
            crateManager.saveCrateLocations(); // Sauvegarder les emplacements physiques des crates
        }
        // Mode réseau : terminer les écritures en base demandées par ce qui précède
        if (network != null) {
            playerDataManager.setNetwork(null);
            network.stop();
        }

    }

    /**
     * Passe en mode réseau si SHNetwork est installé et 'reseau.actif' est vrai. Les classes qui touchent à SHNetwork
     * ne sont chargées qu'ici : sans lui, le plugin se comporte exactement comme avant.
     */
    private void enableNetwork() {
        if (!configManager.getBoolean("reseau.actif", true)) return;
        if (!Bukkit.getPluginManager().isPluginEnabled("SHNetwork")) return;
        KeyDatabase db = null;
        try {
            NetworkLink link = ShNetworkLink.open();
            db = new KeyDatabase(
                configManager.getString("reseau.base-de-donnees.url", ""),
                configManager.getString("reseau.base-de-donnees.utilisateur", ""),
                configManager.getString("reseau.base-de-donnees.mot-de-passe", ""),
                Math.max(250, configManager.getInt("reseau.base-de-donnees.delai-ms", 3000)));
            db.createTable();
            Duration wait = Duration.ofSeconds(Math.max(1, configManager.getInt("reseau.attente-max-secondes", 10)));
            NetworkKeys net = new NetworkKeys(this, db, link, wait);
            net.start();
            playerDataManager.setNetwork(net);
            network = net;
            getLogger().info("SHNetwork détecté : les clés mises de côté sont dans la base partagée.");
        } catch (Exception | LinkageError e) {
            if (db != null) db.close();
            getLogger().log(Level.SEVERE, "SHNetwork présent mais inutilisable, clés mises de côté locales à ce serveur : " + e);
        }
    }

    /**
     * (Re)lance la conversion des anciennes clés : les matières à surveiller viennent des caisses chargées, elle est donc
     * relancée après un /shcrates reload qui a changé la matière d'une clé.
     */
    public void startConversion() {
        if (conversion != null) {
            conversion.arreter();
        }
        Set<Material> materials = crateManager.keyMaterials();
        conversion = new ConversionObjets(this, materials, (item, holder) -> crateManager.currentKeyOf(item));
    }

    /** Mode réseau actif, ou null sur un serveur seul. */
    public NetworkKeys getNetwork() {
        return network;
    }

    private void registerCommands() {
        // /shcrates (administration) et /crate (fonctions joueur) partagent le même exécuteur
        CrateCommand executor = new CrateCommand(this);
        for (String name : new String[]{"shcrates", "crate"}) {
            PluginCommand command = Objects.requireNonNull(getCommand(name));
            command.setExecutor(executor);
            command.setTabCompleter(executor);
        }
    }

    private void registerListeners() {
        PluginManager pm = Bukkit.getPluginManager();
        pm.registerEvents(new PlayerInteractListener(this), this);
        pm.registerEvents(new InventoryClickListener(this), this);
        pm.registerEvents(new BlockBreakListener(this), this);
        pm.registerEvents(new PlayerQuitListener(this), this);
        pm.registerEvents(new WorldLoadListener(this), this);
        pm.registerEvents(pendingKeys, this);
    }

    public static SHCrates getInstance() {
        return instance;
    }

    public ConfigManager getConfigManager() {
        return configManager;
    }

    public MessageManager getMessageManager() {
        return messageManager;
    }

    public CrateConfigManager getCrateConfigManager() {
        return crateConfigManager;
    }

    public CrateManager getCrateManager() {
        return crateManager;
    }

    public GUIManager getGuiManager() {
        return guiManager;
    }

    public AnimationManager getAnimationManager() {
        return animationManager;
    }

    public SceneManager getSceneManager() {
        return sceneManager;
    }

    public RewardDialogs getRewardDialogs() {
        return rewardDialogs;
    }

    public PendingKeys getPendingKeys() {
        return pendingKeys;
    }

    public PlayerDataManager getPlayerDataManager() {
        return playerDataManager;
    }

    public boolean isPlaceholderApiHooked() {
        return placeholderApiHooked;
    }
}