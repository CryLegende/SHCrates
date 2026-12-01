package org.Cry_Legende.sHCrates.config;

import org.Cry_Legende.sHCrates.FichierConfig;
import org.Cry_Legende.sHCrates.NomsJeu;
import org.Cry_Legende.sHCrates.SHCrates;
import org.Cry_Legende.sHCrates.crates.Tier;
import org.Cry_Legende.sHCrates.scenes.SceneSettings;
import org.Cry_Legende.sHCrates.utils.ChatUtils;
import org.Cry_Legende.sHCrates.utils.ItemBuilder;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Color;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;

import java.io.File;
import java.io.IOException;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.logging.Level;

public class ConfigManager {

    /** Sections de config.yml dont les clés sont des entrées du serveur : les exemples du jar n'y sont jamais ajoutés. */
    private static final String[] CONTENUS = {"conditions", "paliers"};

    private final SHCrates plugin;
    private File configFile;
    private FileConfiguration config;

    // Default config values
    private boolean debugMode;
    private String physicalKeyNbtTag;
    private String defaultAnimationType;

    // Knockback settings
    private boolean knockbackOnNoKey;
    private double knockbackStrength;

    // Logging
    private boolean logRewardsToConsole;
    private String rewardLogFormat;

    // Opening settings
    private int openAllDelayTicks;
    private int autoCloseGUIDelaySeconds;
    private int openAllMax;
    private int openAllPerTick;
    private int pendingKeysJoinDelayTicks;
    private int pendingKeysIntervalTicks;
    private String keyReceivedSound;
    private String navigationSound;
    private int gaugeBarSegments;
    private int rerollDialogTimeoutSeconds;
    // Conditions nommées (section conditions) : nom -> expression
    private Map<String, String> namedConditions = Collections.emptyMap();

    // Paliers de rareté, par identifiant, dans l'ordre du fichier
    private Map<String, Tier> tiers = Collections.emptyMap();
    // Scènes d'ouverture dans le monde (section scenes)
    private SceneSettings sceneSettings = SceneSettings.defaults();

    // Reroll Settings
    private boolean rerollEnabled;
    private ItemStack rerollButtonItem;
    private ItemStack rerollUsedButtonItem;

    // Storage settings
    private String crateLocationsFileName;
    private String virtualKeysStorageType;

    // Compatibility Mode settings
    private boolean compatibilityModeEnabled;
    private boolean compatibilityMatchMaterial;
    private boolean compatibilityMatchLoreExactly;


    public ConfigManager(SHCrates plugin) {
        this.plugin = plugin;
    }

    /**
     * Premier chargement : config.yml est créé depuis le jar s'il manque et reçoit les options nouvelles du jar. Un
     * fichier illisible est signalé et les valeurs par défaut s'appliquent.
     */
    public void loadConfigs() {
        configFile = new File(plugin.getDataFolder(), "config.yml");
        YamlConfiguration yaml;
        try {
            yaml = parse();
        } catch (IOException | InvalidConfigurationException e) {
            plugin.getLogger().log(Level.SEVERE, "Cannot load config.yml, default values apply", e);
            yaml = new YamlConfiguration();
        }
        apply(yaml);
    }

    /** Lit config.yml (créé depuis le jar s'il manque, complété des options nouvelles du jar) sans rien appliquer. */
    public YamlConfiguration parse() throws IOException, InvalidConfigurationException {
        configFile = new File(plugin.getDataFolder(), "config.yml");
        try {
            return FichierConfig.charger(plugin, "config.yml", CONTENUS);
        } catch (InvalidConfigurationException e) {
            // l'erreur de syntaxe telle quelle : le message de /shcrates reload nomme déjà le fichier
            throw e.getCause() instanceof InvalidConfigurationException cause ? cause : e;
        }
    }

    public YamlConfiguration getYaml() {
        return (YamlConfiguration) config;
    }

    /** Remplace les réglages par ceux d'une lecture réussie de config.yml. */
    public void apply(YamlConfiguration yaml) {
        config = yaml;

        // Charger les valeurs
        debugMode = config.getBoolean("debug_mode", false);
        physicalKeyNbtTag = config.getString("physical_key_nbt_tag", "SHCrates_KeyID");
        defaultAnimationType = config.getString("default_animation_type", "ROULETTE").toUpperCase();

        knockbackOnNoKey = config.getBoolean("knockback_on_no_key.enabled", true);
        knockbackStrength = config.getDouble("knockback_on_no_key.strength", 0.5);

        logRewardsToConsole = config.getBoolean("log_rewards_to_console", false);
        rewardLogFormat = config.getString("reward_log_format", "%player_name% gagne %reward_name%");
        openAllDelayTicks = config.getInt("open_all_delay_ticks", 2);
        autoCloseGUIDelaySeconds = config.getInt("auto_close_gui_delay_seconds", 7);
        openAllMax = Math.max(1, config.getInt("ouverture_multiple.max", 200));
        openAllPerTick = Math.max(1, config.getInt("ouverture_multiple.par_tick", 20));
        pendingKeysJoinDelayTicks = Math.max(1, config.getInt("cles-de-cote.delai-connexion", 60));
        pendingKeysIntervalTicks = Math.max(1, config.getInt("cles-de-cote.intervalle", 40));
        keyReceivedSound = config.getString("son_cle_recue", "ENTITY_PLAYER_LEVELUP;0.5;1.0");
        navigationSound = config.getString("son_navigation", "ITEM_BOOK_PAGE_TURN;0.8;1.0");
        gaugeBarSegments = Math.max(1, config.getInt("jauge_barre_segments", 20));
        rerollDialogTimeoutSeconds = Math.max(1, config.getInt("reroll.delai-reponse-secondes", 30));
        Map<String, String> named = new LinkedHashMap<>();
        ConfigurationSection conditionsSection = config.getConfigurationSection("conditions");
        if (conditionsSection != null) {
            for (String name : conditionsSection.getKeys(false)) {
                named.put(name.toLowerCase(Locale.ROOT), conditionsSection.getString(name, ""));
            }
        }
        namedConditions = named;
        tiers = loadTiers(config.getConfigurationSection("paliers"));
        sceneSettings = SceneSettings.load(config.getConfigurationSection("scenes"), plugin.getLogger());

        // Load Reroll Settings
        rerollEnabled = config.getBoolean("reroll.enabled", true);
        loadRerollButtons();

        crateLocationsFileName = config.getString("storage.crate_locations_file", "locations.yml");
        virtualKeysStorageType = config.getString("storage.virtual_keys_storage_type", "YAML").toUpperCase();

        compatibilityModeEnabled = config.getBoolean("compatibility_mode.enabled", false);
        compatibilityMatchMaterial = config.getBoolean("compatibility_mode.match_material", true);
        compatibilityMatchLoreExactly = config.getBoolean("compatibility_mode.match_lore_exactly", true);


        if (debugMode) {
            plugin.getLogger().log(Level.INFO, "[DEBUG] Debug mode is enabled via config.yml.");
        }
        if (compatibilityModeEnabled) {
            plugin.getLogger().log(Level.WARNING, "[COMPATIBILITY] Key compatibility mode is ENABLED. This is less secure and intended for transitioning from other crate plugins. Disable once no longer needed.");
        }
    }

    private void loadRerollButtons() {
        ConfigurationSection rerollButtonSection = config.getConfigurationSection("reroll.reroll_button");
        if (rerollButtonSection != null) {
            ItemBuilder builder = new ItemBuilder(materialOr(rerollButtonSection.getString("material", "ENDER_EYE"), Material.ENDER_EYE))
                .setName(rerollButtonSection.getString("name", "&a&lRELANCER"))
                .setLore(rerollButtonSection.getStringList("lore"));
            if (rerollButtonSection.getBoolean("glowing", true)) {
                builder.addEnchant(Enchantment.LURE, 1, true).addItemFlags(ItemFlag.HIDE_ENCHANTS);
            }
            rerollButtonItem = builder.build();
        } else {
            rerollButtonItem = new ItemBuilder(Material.ENDER_EYE).setName("&a&lRELANCER").build(); // Fallback
        }

        ConfigurationSection rerollUsedButtonSection = config.getConfigurationSection("reroll.reroll_used_button");
        if (rerollUsedButtonSection != null) {
            rerollUsedButtonItem = new ItemBuilder(materialOr(rerollUsedButtonSection.getString("material", "BARRIER"), Material.BARRIER))
                .setName(rerollUsedButtonSection.getString("name", "&c&lRELANCE UTILISÉE"))
                .setLore(rerollUsedButtonSection.getStringList("lore"))
                .build();
        } else {
            rerollUsedButtonItem = new ItemBuilder(Material.BARRIER).setName("&c&lRELANCE UTILISÉE").build(); // Fallback
        }
    }

    /**
     * Matériau lu en config, ou le repli s'il est invalide (null faisait planter le chargement).
     */
    private Map<String, Tier> loadTiers(ConfigurationSection section) {
        Map<String, Tier> loaded = new LinkedHashMap<>();
        if (section == null) {
            return loaded;
        }
        for (String id : section.getKeys(false)) {
            ConfigurationSection t = section.getConfigurationSection(id);
            if (t == null) continue;
            String glassName = t.getString("vitre", "");
            Material glass = NomsJeu.materiau(glassName, plugin.getLogger(), "config.yml paliers." + id + ".vitre");
            String rawName = t.getString("nom", id);
            loaded.put(id.toLowerCase(Locale.ROOT), new Tier(
                id.toLowerCase(Locale.ROOT),
                t.getInt("rang", loaded.size() + 1),
                ChatUtils.colorize(rawName),
                glass,
                t.getString("son", ""),
                (float) t.getDouble("volume", 1.0),
                (float) t.getDouble("hauteur", 1.0),
                t.getBoolean("feu-artifice", false),
                t.getBoolean("totem", false),
                t.getString("titre", ""),
                t.getString("sous-titre", ""),
                t.getBoolean("annonce", false),
                t.getString("son-annonce", ""),
                tierColor(t.getString("couleur", ""), rawName, id)));
        }
        return loaded;
    }

    /**
     * Couleur d'un palier : « couleur » en #RRGGBB, sinon la première couleur du nom (&6, &#FFAA00), sinon blanc.
     */
    private Color tierColor(String configured, String rawName, String id) {
        if (configured != null && !configured.isBlank()) {
            Color parsed = parseHexColor(configured);
            if (parsed != null) return parsed;
            plugin.getLogger().warning("Palier " + id + " : couleur « " + configured + " » illisible (format #RRGGBB).");
        }
        String name = rawName == null ? "" : rawName;
        for (int i = 0; i + 1 < name.length(); i++) {
            char c = name.charAt(i);
            if (c != '&' && c != '§') continue;
            char code = Character.toLowerCase(name.charAt(i + 1));
            if (code == '#' && i + 8 <= name.length()) {
                Color hex = parseHexColor(name.substring(i + 1, i + 8));
                if (hex != null) return hex;
            }
            NamedTextColor legacy = LEGACY_COLORS.get(code);
            if (legacy != null) {
                return Color.fromRGB(legacy.value());
            }
        }
        return Color.WHITE;
    }

    /** #RRGGBB ou RRGGBB, null si illisible. */
    public static Color parseHexColor(String text) {
        String s = text.trim();
        if (s.startsWith("#")) s = s.substring(1);
        if (s.length() != 6) return null;
        try {
            return Color.fromRGB(Integer.parseInt(s, 16));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static final Map<Character, NamedTextColor> LEGACY_COLORS = Map.ofEntries(
        Map.entry('0', NamedTextColor.BLACK), Map.entry('1', NamedTextColor.DARK_BLUE),
        Map.entry('2', NamedTextColor.DARK_GREEN), Map.entry('3', NamedTextColor.DARK_AQUA),
        Map.entry('4', NamedTextColor.DARK_RED), Map.entry('5', NamedTextColor.DARK_PURPLE),
        Map.entry('6', NamedTextColor.GOLD), Map.entry('7', NamedTextColor.GRAY),
        Map.entry('8', NamedTextColor.DARK_GRAY), Map.entry('9', NamedTextColor.BLUE),
        Map.entry('a', NamedTextColor.GREEN), Map.entry('b', NamedTextColor.AQUA),
        Map.entry('c', NamedTextColor.RED), Map.entry('d', NamedTextColor.LIGHT_PURPLE),
        Map.entry('e', NamedTextColor.YELLOW), Map.entry('f', NamedTextColor.WHITE));

    /** Palier par identifiant (sans tenir compte de la casse), ou null s'il n'existe pas. */
    public Tier getTier(String id) {
        return id == null ? null : tiers.get(id.toLowerCase(Locale.ROOT));
    }

    public SceneSettings getSceneSettings() {
        return sceneSettings;
    }

    public Collection<Tier> getTiers() {
        return tiers.values();
    }

    /** Ticks entre la connexion et la première livraison des clés mises de côté. */
    public int getPendingKeysJoinDelayTicks() {
        return pendingKeysJoinDelayTicks;
    }

    /** Ticks entre deux essais de livraison pour les joueurs qui ont des clés mises de côté. */
    public int getPendingKeysIntervalTicks() {
        return pendingKeysIntervalTicks;
    }

    /** Nombre maximal de clés ouvertes par une ouverture multiple. */
    public int getOpenAllMax() {
        return openAllMax;
    }

    /** Expression d'une condition nommée (section conditions), ou null si ce nom n'existe pas. */
    public String getNamedCondition(String name) {
        return name == null ? null : namedConditions.get(name.trim().toLowerCase(Locale.ROOT));
    }

    /** Secondes laissées pour répondre au dialogue de relance ; sans réponse, le lot est gardé. */
    public int getRerollDialogTimeoutSeconds() {
        return rerollDialogTimeoutSeconds;
    }

    /** Nombre de segments de %shcrates_jauge_barre_<caisse>%. */
    public int getGaugeBarSegments() {
        return gaugeBarSegments;
    }

    /** Son joué à la réception de clés d'une caisse qui a AnnonceReception. */
    public String getKeyReceivedSound() {
        return keyReceivedSound;
    }

    /** Son des boutons de page de l'aperçu d'une caisse (NOM;volume;hauteur). */
    public String getNavigationSound() {
        return navigationSound;
    }

    /** Clés ouvertes par tick pendant une ouverture multiple. */
    public int getOpenAllPerTick() {
        return openAllPerTick;
    }

    private Material materialOr(String name, Material fallback) {
        Material material = name == null ? null : Material.matchMaterial(name);
        if (material == null) {
            plugin.getLogger().warning("Invalid reroll button material '" + name + "', using " + fallback + ".");
            return fallback;
        }
        return material;
    }

    public void saveConfig() {
        if (config == null || configFile == null) {
            plugin.getLogger().warning("Attempted to save config, but it's not loaded properly.");
            return;
        }
        try {
            config.save(configFile);
        } catch (IOException ex) {
            plugin.getLogger().log(Level.SEVERE, "Could not save config to " + configFile, ex);
        }
    }

    // --- Getters ---
    public boolean isDebugMode() {
        return debugMode;
    }

    public String getPhysicalKeyNbtTag() {
        return physicalKeyNbtTag;
    }

    public String getDefaultAnimationType() {
        return defaultAnimationType;
    }

    public boolean isKnockbackOnNoKey() {
        return knockbackOnNoKey;
    }

    public double getKnockbackStrength() {
        return knockbackStrength;
    }

    public String getRewardLogFormat() {
        return rewardLogFormat;
    }

    public boolean isLogRewardsToConsole() {
        return logRewardsToConsole;
    }

    public int getOpenAllDelayTicks() {
        return openAllDelayTicks;
    }

    public int getAutoCloseGUIDelaySeconds() {
        return autoCloseGUIDelaySeconds;
    }

    public String getCrateLocationsFileName() {
        return crateLocationsFileName;
    }

    public String getVirtualKeysStorageType() {
        return virtualKeysStorageType;
    }

    public boolean isCompatibilityModeEnabled() {
        return compatibilityModeEnabled;
    }

    public boolean isCompatibilityMatchMaterial() {
        return compatibilityMatchMaterial;
    }

    public boolean isCompatibilityMatchLoreExactly() {
        return compatibilityMatchLoreExactly;
    }

    public boolean isRerollEnabled() {
        return rerollEnabled;
    }

    public ItemStack getRerollButtonItem() {
        return rerollButtonItem.clone();
    }

    public ItemStack getRerollUsedButtonItem() {
        return rerollUsedButtonItem.clone();
    }

    public FileConfiguration getConfig() {
        if (config == null) {
            loadConfigs();
        }
        return config;
    }

    public String getString(String path, String def) {
        return getConfig().getString(path, def);
    }

    public int getInt(String path, int def) {
        return getConfig().getInt(path, def);
    }

    public boolean getBoolean(String path, boolean def) {
        return getConfig().getBoolean(path, def);
    }

    public List<String> getStringList(String path) {
        return getConfig().getStringList(path);
    }
}
