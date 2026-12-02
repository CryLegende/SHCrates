package org.Cry_Legende.sHCrates.crates;

import org.Cry_Legende.sHCrates.NomsJeu;
import org.Cry_Legende.sHCrates.SHCrates;
import org.Cry_Legende.sHCrates.config.ConfigManager;
import org.Cry_Legende.sHCrates.config.CrateConfigManager;
import org.Cry_Legende.sHCrates.config.MessageManager;
import org.Cry_Legende.sHCrates.crates.config.AnimationConfig;
import org.Cry_Legende.sHCrates.scenes.ParticleSpec;
import org.Cry_Legende.sHCrates.crates.config.PreviewGUIConfig;
import org.Cry_Legende.sHCrates.storage.PlayerDataManager;
import org.Cry_Legende.sHCrates.utils.ActionLog;
import org.Cry_Legende.sHCrates.utils.ChatUtils;
import org.Cry_Legende.sHCrates.utils.ItemBuilder;
import org.bukkit.*;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.logging.Level;
import java.util.stream.Collectors;

public class CrateManager {

    private final SHCrates plugin;
    private final ConfigManager configManager;
    private final MessageManager messageManager;
    private final CrateConfigManager crateConfigManager;

    private final Map<String, Crate> loadedCrates = new HashMap<>();
    // Index des caisses posées, par monde (en minuscules) et coordonnées de bloc
    private final Map<BlockKey, CrateLocation> crateLocations = new LinkedHashMap<>();
    // Entrées de locations.yml inutilisables pour l'instant (type de caisse non chargé, entrée incomplète) :
    // réécrites telles quelles à chaque sauvegarde pour ne jamais les perdre
    private final List<Object> unresolvedLocationEntries = new ArrayList<>();
    // Mondes pas encore chargés au démarrage qui portent des caisses (nom en minuscules -> nombre)
    private final Map<String, Integer> pendingWorlds = new HashMap<>();
    private File locationsFile;
    private FileConfiguration locationsConfig;

    private record BlockKey(String world, int x, int y, int z) {
        static BlockKey of(CrateLocation crateLoc) {
            return new BlockKey(crateLoc.getWorldName().toLowerCase(Locale.ROOT), crateLoc.getX(), crateLoc.getY(), crateLoc.getZ());
        }

        static BlockKey of(Location location) {
            return new BlockKey(location.getWorld().getName().toLowerCase(Locale.ROOT),
                location.getBlockX(), location.getBlockY(), location.getBlockZ());
        }
    }

    public CrateManager(SHCrates plugin) {
        this.plugin = plugin;
        this.configManager = plugin.getConfigManager();
        this.messageManager = plugin.getMessageManager();
        this.crateConfigManager = plugin.getCrateConfigManager();
        setupLocationsFile();
    }

    private void setupLocationsFile() {
        String fileName = plugin.getConfigManager().getCrateLocationsFileName();
        if (fileName == null || fileName.isEmpty()) {
            fileName = "locations.yml";
            plugin.getLogger().warning("CrateLocationsFileName not set in config, using default 'locations.yml'");
        }

        locationsFile = new File(plugin.getDataFolder(), fileName);
        if (!locationsFile.exists()) {
            try {
                if (locationsFile.createNewFile()) {
                    plugin.getLogger().info(fileName + " created.");
                    locationsConfig = YamlConfiguration.loadConfiguration(locationsFile);
                    if (!locationsConfig.isConfigurationSection("locations")) {
                        locationsConfig.createSection("locations");
                        locationsConfig.save(locationsFile);
                    }
                }
            } catch (IOException e) {
                plugin.getLogger().log(Level.SEVERE, "Could not create " + fileName, e);
            }
        }
        locationsConfig = YamlConfiguration.loadConfiguration(locationsFile);
    }

    public void loadCrates() {
        loadedCrates.clear();
        List<File> crateFiles = crateConfigManager.getCrateConfigFiles();
        if (crateFiles.isEmpty()) {
            plugin.getLogger().warning("No crate configuration files found in '" + crateConfigManager.getCratesFolder().getName() + "' folder.");
        }

        for (File crateFile : crateFiles) {
            String crateId = crateFile.getName().replace(".yml", "");
            FileConfiguration config = crateConfigManager.loadCrateConfig(crateFile);
            if (config == null) {
                plugin.getLogger().severe("Failed to load crate config: " + crateFile.getName());
                continue;
            }
            try {
                Crate crate = buildCrate(crateId, config);
                if (crate != null) {
                    loadedCrates.put(crateId.toLowerCase(), crate);
                }
            } catch (Exception e) {
                plugin.getLogger().log(Level.SEVERE, "Error parsing crate file: " + crateFile.getName(), e);
            }
        }
        loadCrateLocations();
        plugin.getLogger().info(loadedCrates.size() + " caisse(s) chargée(s) : " + String.join(", ", loadedCrates.keySet()) + ".");
        // Deux caisses au même InternalID partagent leurs clés (inventaire et mises de côté) : l'une ouvre l'autre
        Map<String, String> parId = new HashMap<>();
        for (Crate c : loadedCrates.values()) {
            String autre = parId.putIfAbsent(c.getInternalID(), c.getId());
            if (autre != null) {
                plugin.getLogger().severe("InternalID en double (" + c.getInternalID() + ") : caisses " + autre + " et " + c.getId()
                    + ". Leurs clés s'ouvrent l'une l'autre : donnez un InternalID unique à l'une des deux.");
            }
        }
    }

    /** Construit une caisse depuis son fichier (identifiant interne généré et réécrit s'il manque), sans l'enregistrer. */
    private Crate buildCrate(String crateId, FileConfiguration config) {
        Crate crate = parseCrate(crateId, config);
        if (crate == null) {
            return null;
        }
        String internalId = config.getString("InternalID");
        boolean saveConfigBack = false;
        if (internalId == null || internalId.isEmpty()) {
            internalId = UUID.randomUUID().toString();
            config.set("InternalID", internalId);
            saveConfigBack = true;
            plugin.getLogger().info("Generated new InternalID for crate: " + crateId);
        }
        crate.setInternalID(internalId);
        ItemStack physicalKey = createPhysicalKeyItem(crate);
        crate.setPhysicalKeyItem(physicalKey);
        if (saveConfigBack) {
            crateConfigManager.saveCrateConfig(crateId, config);
        }
        return crate;
    }

    private Crate parseCrate(String id, FileConfiguration config) {
        String displayName = ChatUtils.colorize(config.getString("DisplayName", "&cUnnamed Crate"));
        Material blockType = Material.matchMaterial(config.getString("BlockType", "CHEST"));
        if (blockType == null) {
            plugin.getLogger().warning("Invalid BlockType for crate " + id + ". Defaulting to CHEST.");
            blockType = Material.CHEST;
        }
        CrateKey keyConfig = parseCrateKey(config.getConfigurationSection("Key"), id);
        if (keyConfig == null) {
            plugin.getLogger().severe("Critical error: Key configuration is missing or invalid for crate " + id + ". Crate will not be loaded.");
            return null;
        }
        PreviewGUIConfig previewGUIConfig = parsePreviewGUIConfig(config.getConfigurationSection("PreviewGUI"), displayName, id);
        AnimationConfig animationConfig = parseAnimationConfig(config.getConfigurationSection("Animation"), displayName, id);
        Crate crate = new Crate(id, displayName, blockType, keyConfig, previewGUIConfig, animationConfig);
        crate.setLogFile(config.getString("LogFile", id));
        ConfigurationSection rewardsSection = config.getConfigurationSection("Rewards");
        if (rewardsSection != null) {
            for (String rewardKey : rewardsSection.getKeys(false)) {
                ConfigurationSection rewardConfig = rewardsSection.getConfigurationSection(rewardKey);
                if (rewardConfig != null) {
                    Reward reward = parseReward(rewardKey, rewardConfig, crate.getDisplayName());
                    if (reward != null) {
                        crate.addReward(reward);
                    }
                }
            }
        }
        crate.calculateTotalChanceWeight();
        if (crate.getRewards().isEmpty()) {
            plugin.getLogger().warning("Crate '" + id + "' has no rewards defined or failed to load them.");
        }
        parseProgression(id, config, crate);
        return crate;
    }

    /** Jauge de garantie, première clé, ouverture multiple et rotation d'une caisse. */
    private void parseProgression(String id, FileConfiguration config, Crate crate) {
        crate.setOpenAllAllowed(config.getBoolean("OuvertureMultiple", true));
        crate.setRerollAllowed(config.getBoolean("Relance", true));
        crate.setWinMessage(config.getString("MessageGain"));
        crate.setDraws(config.getInt("Tirages", 1));
        crate.setAnnounceReception(config.getBoolean("AnnonceReception", false));
        crate.setKeyLineNames(config.getString("NomCle"), config.getString("NomClePluriel"));

        ConfigurationSection gaugeSection = config.getConfigurationSection("Jauge");
        if (gaugeSection != null) {
            int threshold = gaugeSection.getInt("Seuil", 0);
            Set<String> tierIds = new LinkedHashSet<>();
            for (String tierId : gaugeSection.getStringList("Paliers")) {
                if (configManager.getTier(tierId) == null) {
                    plugin.getLogger().warning("Caisse " + id + " : palier inconnu « " + tierId + " » dans Jauge.Paliers.");
                } else {
                    tierIds.add(tierId.toLowerCase(Locale.ROOT));
                }
            }
            if (threshold >= 2 && !tierIds.isEmpty()) {
                crate.setGauge(new Crate.Gauge(threshold, tierIds, ChatUtils.colorize(gaugeSection.getString("Nom", "&eJauge"))));
            } else {
                plugin.getLogger().warning("Caisse " + id + " : Jauge ignorée (Seuil d'au moins 2 et un palier connu attendus).");
            }
        }

        String firstTier = config.getString("PremiereOuverture", "");
        if (!firstTier.isEmpty()) {
            if (configManager.getTier(firstTier) == null) {
                plugin.getLogger().warning("Caisse " + id + " : palier inconnu « " + firstTier + " » dans PremiereOuverture.");
            } else {
                crate.setFirstOpenMinTier(firstTier.toLowerCase(Locale.ROOT));
            }
        }

        ConfigurationSection rotationSection = config.getConfigurationSection("Rotation");
        if (rotationSection != null) {
            List<String> ids = new ArrayList<>();
            for (String rewardId : rotationSection.getStringList("Lots")) {
                boolean exists = crate.getRewards().stream().anyMatch(r -> r.getId().equals(rewardId));
                if (exists) ids.add(rewardId);
                else plugin.getLogger().warning("Caisse " + id + " : lot inconnu « " + rewardId + " » dans Rotation.Lots.");
            }
            java.time.YearMonth start = null;
            String startText = rotationSection.getString("Debut", "");
            if (!startText.isEmpty()) {
                try {
                    start = java.time.YearMonth.parse(startText);
                } catch (java.time.format.DateTimeParseException e) {
                    plugin.getLogger().warning("Caisse " + id + " : Rotation.Debut « " + startText + " » illisible (format AAAA-MM).");
                }
            }
            crate.setRotation(ids, start);
        }

        ConfigurationSection blockSection = config.getConfigurationSection("Bloc");
        if (blockSection != null) {
            crate.setBlockOpening(blockSection.getStringList("Commandes"), blockSection.getInt("DelaiMenu", 0));
        }
    }

    private CrateKey parseCrateKey(ConfigurationSection keySection, String crateId) {
        if (keySection == null) {
            return null;
        }
        String materialName = keySection.getString("Material", "TRIPWIRE_HOOK");
        Material material = Material.matchMaterial(materialName);
        if (material == null) {
            plugin.getLogger().warning("Invalid key material '" + materialName + "' for crate: " + crateId + ". Defaulting to TRIPWIRE_HOOK.");
            material = Material.TRIPWIRE_HOOK;
        }
        String name = keySection.getString("Name", "&eCrate Key");
        List<String> lore = keySection.getStringList("Lore");
        int customModelData = keySection.getInt("CustomModelData", 0);
        boolean enchanted = keySection.getBoolean("Enchanted", false);
        return new CrateKey(material, name, lore, customModelData, enchanted);
    }

    private PreviewGUIConfig parsePreviewGUIConfig(ConfigurationSection guiSection, String crateDisplayName, String crateId) {
        if (guiSection == null) {
            guiSection = new YamlConfiguration().createSection("dummy");
        }
        String title = guiSection.getString("Title", "&8Preview: %crate_display_name%").replace("%crate_display_name%", crateDisplayName);
        int size = guiSection.getInt("Size", 54);
        if (size % 9 != 0 || size < 9 || size > 54) {
            plugin.getLogger().warning("PreviewGUI size for crate " + crateId + " (" + size + ") is invalid. Adjusting to 54.");
            size = 54;
        }

        PreviewGUIConfig.DefaultFillerConfig defaultFillerConfig = null;
        ConfigurationSection defaultFillerSec = guiSection.getConfigurationSection("FillerItems.DefaultFiller");
        if (defaultFillerSec != null) {
            String dfMatName = defaultFillerSec.getString("Material", "GRAY_STAINED_GLASS_PANE");
            Material defaultMat = NomsJeu.materiau(dfMatName, plugin.getLogger(), "crates/" + crateId + ".yml FillerItems.DefaultFiller.Material");
            if (defaultMat == null) defaultMat = Material.GRAY_STAINED_GLASS_PANE;
            defaultFillerConfig = new PreviewGUIConfig.DefaultFillerConfig(defaultMat, defaultFillerSec.getString("Name", " "));
        }

        Map<String, PreviewGUIConfig.FillerEntryConfig> fillerEntries = new HashMap<>();
        ConfigurationSection fillerItemsParentSec = guiSection.getConfigurationSection("FillerItems");
        if (fillerItemsParentSec != null) {
            for (String key : fillerItemsParentSec.getKeys(false)) {
                if (key.equalsIgnoreCase("DefaultFiller")) continue;
                ConfigurationSection entrySec = fillerItemsParentSec.getConfigurationSection(key);
                if (entrySec != null) {
                    List<Integer> slots = new ArrayList<>();
                    String slotsStr = entrySec.getString("Slots", "");
                    if (!slotsStr.isEmpty()) {
                        try {
                            Arrays.stream(slotsStr.split(","))
                                .map(String::trim).filter(s -> !s.isEmpty())
                                .map(Integer::parseInt).forEach(slots::add);
                        } catch (NumberFormatException e) {
                            plugin.getLogger().warning("Invalid slot format in FillerItems for crate " + crateId + ", key " + key + ": '" + slotsStr + "'. Error: " + e.getMessage());
                        }
                    }
                    Material entryMat = NomsJeu.materiau(entrySec.getString("Material", ""), plugin.getLogger(),
                        "crates/" + crateId + ".yml FillerItems." + key + ".Material");
                    fillerEntries.put(key, new PreviewGUIConfig.FillerEntryConfig(
                        entryMat, entrySec.getString("Name", " "),
                        entrySec.getStringList("Lore"), slots,
                        entrySec.getStringList("CommandsOnClick"),
                        entrySec.getInt("CustomModelData", 0),
                        entrySec.getBoolean("CloseOnClick", false)
                    ));
                }
            }
        }

        int itemsPerPage = guiSection.getInt("ItemsPerPage", 28);
        List<Integer> layout = guiSection.getIntegerList("Layout");

        Map<String, PreviewGUIConfig.ButtonConfig> buttons = new HashMap<>();
        ConfigurationSection buttonsSection = guiSection.getConfigurationSection("Buttons");
        if (buttonsSection != null) {
            for (String buttonKey : buttonsSection.getKeys(false)) {
                ConfigurationSection btnCfgSec = buttonsSection.getConfigurationSection(buttonKey);
                if (btnCfgSec != null && btnCfgSec.contains("Slot")) {
                    Material btnMat = NomsJeu.materiau(btnCfgSec.getString("Item.Material", "STONE"), plugin.getLogger(),
                        "crates/" + crateId + ".yml Buttons." + buttonKey + ".Item.Material");
                    PreviewGUIConfig.ItemConfig itemConfig = new PreviewGUIConfig.ItemConfig(
                        btnMat, btnCfgSec.getString("Item.Name", "&cButton"),
                        btnCfgSec.getStringList("Item.Lore"),
                        btnCfgSec.getInt("Item.CustomModelData", 0));
                    buttons.put(buttonKey.toLowerCase(), new PreviewGUIConfig.ButtonConfig(
                        btnCfgSec.getInt("Slot"), itemConfig,
                        btnCfgSec.getStringList("Commands"),
                        btnCfgSec.getBoolean("CloseOnClick", false)
                    ));
                }
            }
        }

        return new PreviewGUIConfig(title, size, defaultFillerConfig, fillerEntries, itemsPerPage, layout, buttons);
    }

    private AnimationConfig parseAnimationConfig(ConfigurationSection animSection, String crateDisplayName, String crateId) {
        if (animSection == null) {
            animSection = new YamlConfiguration().createSection("dummy");
        }
        String type = animSection.getString("Type", configManager.getDefaultAnimationType()).toUpperCase();
        String guiTitle = animSection.getString("GUITitle", "&8Opening %crate_display_name%...").replace("%crate_display_name%", crateDisplayName);
        int spinDuration = animSection.getInt("SpinDurationTicks", 100);
        String soundOpen = animSection.getString("SoundOpen", "BLOCK_CHEST_OPEN");
        String soundSpin = animSection.getString("SoundSpin", "ENTITY_EXPERIENCE_ORB_PICKUP");
        String soundWin = animSection.getString("SoundWin", "ENTITY_PLAYER_LEVELUP");
        int rerollButtonSlot = animSection.getInt("RerollButtonSlot", 22);
        // Animation en menu jouée quand une scène ne trouve pas de place (ou pour un joueur Bedrock)
        String fallback = animSection.getString("Repli", "ROULETTE").toUpperCase(Locale.ROOT);

        ConfigurationSection quickCrateSection = animSection.getConfigurationSection("QuickCrateAnimation");
        if (quickCrateSection == null) {
            quickCrateSection = new YamlConfiguration().createSection("dummy");
        }

        AnimationConfig.QuickCrateAnimConfig quickConfig = new AnimationConfig.QuickCrateAnimConfig(
            quickCrateSection.getBoolean("Enabled", true),
            quickCrateSection.getInt("DurationSeconds", 3),
            quickCrateSection.getBoolean("DisplayHologram", true),
            quickCrateSection.getDouble("ItemHeightOffset", 1.0),
            quickCrateSection.getDouble("HologramHeightOffset", 0.5),
            quickCrateSection.getInt("DelaiApparition", 0),
            quickCrateSection.contains("HauteurDepart") ? quickCrateSection.getDouble("HauteurDepart") : Double.NaN,
            quickCrateSection.getInt("DureeMontee", 0)
        );
        return new AnimationConfig(type, guiTitle, spinDuration, soundOpen, soundSpin, soundWin, rerollButtonSlot, quickConfig, fallback);
    }

    /** Essayage du Miroir : Type COMPAGNON, PARTICULE (Particules: [...]) ou TITRE (Titre: "..."). */
    private TryOn parseTryOn(ConfigurationSection section, String rewardId, String crateDisplayName) {
        if (section == null) return null;
        String typeName = section.getString("Type", "");
        TryOn.Type type;
        try {
            type = TryOn.Type.valueOf(typeName.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            plugin.getLogger().warning("Récompense " + rewardId + " (" + crateDisplayName + ") : Essayage.Type « " + typeName
                + " » inconnu (COMPAGNON, PARTICULE ou TITRE).");
            return null;
        }
        List<ParticleSpec> particles = new ArrayList<>();
        for (String raw : section.getStringList("Particules")) {
            ParticleSpec spec = ParticleSpec.parse(raw);
            if (spec == null) {
                plugin.getLogger().warning("Récompense " + rewardId + " (" + crateDisplayName + ") : particule « " + raw + " » inconnue.");
            } else {
                particles.add(spec);
            }
        }
        return new TryOn(type, section.getString("Titre", ""), List.copyOf(particles));
    }

    private Reward parseReward(String rewardId, ConfigurationSection rewardConfig, String crateDisplayName) {
        boolean displayInPreview = rewardConfig.getBoolean("DisplayInPreview", true);
        String displayName = ChatUtils.colorize(rewardConfig.getString("DisplayName", "&cUnnamed Reward"));
        Material displayItemMat = NomsJeu.materiau(rewardConfig.getString("DisplayItem", "STONE"), plugin.getLogger(),
            "Récompense " + rewardId + " (" + crateDisplayName + ") DisplayItem");
        if (displayItemMat == null) {
            displayItemMat = Material.STONE;
        }
        String playerSkinTexture = rewardConfig.getString("PlayerSkinTexture");
        int displayAmount = Math.max(1, rewardConfig.getInt("DisplayAmount", 1));
        List<String> lore = rewardConfig.getStringList("Lore");
        double chance = rewardConfig.getDouble("Chance", 1.0);
        boolean firework = rewardConfig.getBoolean("FireworkOnWin", true);
        boolean glowing = rewardConfig.getBoolean("GlowingDisplayItem", false);
        boolean hideFlags = rewardConfig.getBoolean("HideItemFlags", true);
        List<String> commands = rewardConfig.getStringList("Commands");
        List<String> messages = rewardConfig.getStringList("Messages");
        List<String> reqPerms = rewardConfig.getStringList("Required-Permissions");
        List<String> blackPerms = rewardConfig.getStringList("Blacklisted-Permissions");
        Reward reward = new Reward(rewardId, displayInPreview, displayName, displayItemMat, playerSkinTexture,
            displayAmount, lore, chance, firework, glowing, hideFlags, commands, messages, reqPerms, blackPerms);
        String tierId = rewardConfig.getString("Palier", "");
        if (!tierId.isEmpty()) {
            if (configManager.getTier(tierId) == null) {
                plugin.getLogger().warning("Récompense " + rewardId + " (" + crateDisplayName + ") : palier inconnu « " + tierId + " ».");
            } else {
                reward.setTierId(tierId.toLowerCase(Locale.ROOT));
            }
        }
        String condition = rewardConfig.getString("Condition", "");
        if (!condition.isBlank()) {
            reward.setCondition(condition);
        }
        reward.setTryOn(parseTryOn(rewardConfig.getConfigurationSection("Essayage"), rewardId, crateDisplayName));
        reward.setEmpty(rewardConfig.getBoolean("Vide", false));
        ItemBuilder itemBuilder = new ItemBuilder(reward.getDisplayItemMaterial(), reward.getDisplayAmount())
            .setName(reward.getDisplayName())
            .setLore(reward.getLore());
        if (reward.getDisplayItemMaterial() == Material.PLAYER_HEAD && reward.getPlayerSkinTexture() != null) {
            itemBuilder.setSkullTexture(reward.getPlayerSkinTexture());
        }
        if (reward.isGlowingDisplayItem()) {
            itemBuilder.addEnchant(Enchantment.LUCK_OF_THE_SEA, 1, true).addItemFlags(ItemFlag.HIDE_ENCHANTS);
        }
        if (reward.shoudHideItemFlags()) {
            itemBuilder.hideAllFlags();
        }
        reward.setDisplayItemStack(itemBuilder.build());
        return reward;
    }

    public ItemStack createPhysicalKeyItem(Crate crate) {
        if (crate == null || crate.getKeyConfig() == null) {
            return null;
        }
        CrateKey keyConfig = crate.getKeyConfig();
        ItemBuilder keyBuilder = new ItemBuilder(keyConfig.getMaterial())
            .setName(ChatUtils.colorize(keyConfig.getName()))
            .setLore(ChatUtils.colorize(keyConfig.getLore()))
            .setCustomModelData(keyConfig.getCustomModelData());
        if (keyConfig.isEnchanted()) {
            keyBuilder.addEnchant(Enchantment.LUCK_OF_THE_SEA, 1, true).addItemFlags(ItemFlag.HIDE_ENCHANTS);
        }
        keyBuilder.setPersistentData(plugin, configManager.getPhysicalKeyNbtTag(), PersistentDataType.STRING, crate.getInternalID());
        return keyBuilder.build();
    }

    public Optional<Crate> getCrate(String id) {
        if (id == null) return Optional.empty();
        return Optional.ofNullable(loadedCrates.get(id.toLowerCase()));
    }

    public Collection<Crate> getAllCrates() {
        return Collections.unmodifiableCollection(loadedCrates.values());
    }

    /**
     * Charge locations.yml. Une caisse dont le monde n'est pas encore chargé reste indexée par nom de monde
     * (elle devient utilisable dès que le monde arrive) ; une caisse dont le type n'est pas chargé est
     * conservée telle quelle. Rien n'est jamais retiré du fichier à cause d'un monde ou d'un type absent.
     */
    public void loadCrateLocations() {
        crateLocations.clear();
        unresolvedLocationEntries.clear();
        pendingWorlds.clear();
        if (locationsFile == null || !locationsFile.exists()) return;

        YamlConfiguration config = new YamlConfiguration();
        try {
            config.load(locationsFile);
        } catch (IOException | InvalidConfigurationException e) {
            backupUnreadableLocationsFile(e);
            return;
        }
        locationsConfig = config;

        ConfigurationSection locSection = config.getConfigurationSection("locations");
        if (locSection == null) return;
        for (String key : locSection.getKeys(false)) {
            ConfigurationSection entry = locSection.getConfigurationSection(key);
            String worldName = entry != null ? entry.getString("world") : null;
            String crateId = entry != null ? entry.getString("crateId") : null;
            if (worldName == null || crateId == null) {
                plugin.getLogger().warning("Crate location '" + key + "' in " + locationsFile.getName() + " is incomplete (world or crateId missing), kept as is.");
                unresolvedLocationEntries.add(toRawValue(locSection.get(key)));
                continue;
            }
            if (!loadedCrates.containsKey(crateId.toLowerCase())) {
                plugin.getLogger().warning("Crate location '" + key + "' uses crate type '" + crateId + "' which is not loaded, kept as is.");
                unresolvedLocationEntries.add(toRawValue(entry));
                continue;
            }
            CrateLocation crateLoc = new CrateLocation(worldName,
                (int) Math.floor(entry.getDouble("x")), (int) Math.floor(entry.getDouble("y")), (int) Math.floor(entry.getDouble("z")),
                crateId);
            crateLocations.putIfAbsent(BlockKey.of(crateLoc), crateLoc);
            if (Bukkit.getWorld(worldName) == null) {
                pendingWorlds.merge(worldName.toLowerCase(Locale.ROOT), 1, Integer::sum);
            }
        }
        pendingWorlds.forEach((world, count) -> plugin.getLogger().info(count + " crate(s) waiting for world '" + world + "' to load."));
    }

    /**
     * Appelé au chargement d'un monde (WorldLoadEvent) : les caisses de ce monde, déjà indexées, deviennent actives.
     */
    public void onWorldLoaded(World world) {
        Integer count = pendingWorlds.remove(world.getName().toLowerCase(Locale.ROOT));
        if (count != null) {
            plugin.getLogger().info("World '" + world.getName() + "' loaded: " + count + " crate(s) now active.");
        }
    }

    /**
     * locations.yml illisible : on le copie à côté avant qu'une sauvegarde ne l'écrase.
     */
    private void backupUnreadableLocationsFile(Exception cause) {
        File backup = new File(locationsFile.getParentFile(), locationsFile.getName() + ".illisible-"
            + new SimpleDateFormat("yyyyMMdd-HHmmss").format(new Date()));
        try {
            Files.copy(locationsFile.toPath(), backup.toPath(), StandardCopyOption.REPLACE_EXISTING);
            plugin.getLogger().log(Level.SEVERE, "Could not read " + locationsFile.getName() + ", copy kept as " + backup.getName() + ". No crate location loaded.", cause);
        } catch (IOException e) {
            plugin.getLogger().log(Level.SEVERE, "Could not read " + locationsFile.getName() + " nor back it up.", e);
        }
    }

    /**
     * Copie brute d'une entrée YAML (section -> map) pour pouvoir la réécrire à l'identique.
     */
    private static Object toRawValue(Object value) {
        if (value instanceof ConfigurationSection section) {
            Map<String, Object> map = new LinkedHashMap<>();
            for (Map.Entry<String, Object> e : section.getValues(false).entrySet()) {
                map.put(e.getKey(), toRawValue(e.getValue()));
            }
            return map;
        }
        return value;
    }

    public void saveCrateLocations() {
        if (locationsFile == null) setupLocationsFile();
        FileConfiguration newConfig = new YamlConfiguration();
        ConfigurationSection locSection = newConfig.createSection("locations");
        int i = 0;
        for (CrateLocation crateLoc : crateLocations.values()) {
            String path = String.valueOf(i++);
            locSection.set(path + ".world", crateLoc.getWorldName());
            locSection.set(path + ".x", (double) crateLoc.getX());
            locSection.set(path + ".y", (double) crateLoc.getY());
            locSection.set(path + ".z", (double) crateLoc.getZ());
            locSection.set(path + ".crateId", crateLoc.getCrateId());
        }
        for (Object raw : unresolvedLocationEntries) {
            locSection.set(String.valueOf(i++), raw);
        }
        try {
            newConfig.save(locationsFile);
            this.locationsConfig = newConfig;
        } catch (IOException e) {
            plugin.getLogger().log(Level.SEVERE, "Could not save crate locations to " + locationsFile.getName(), e);
        }
    }

    public boolean addCrateLocation(Location location, String crateId) {
        if (isCrateLocation(location)) return false;
        if (getCrate(crateId).isPresent()) {
            CrateLocation crateLoc = new CrateLocation(location, crateId);
            crateLocations.put(BlockKey.of(crateLoc), crateLoc);
            saveCrateLocations();
            return true;
        }
        return false;
    }

    public boolean removeCrateLocation(Location location) {
        if (location == null || location.getWorld() == null) return false;
        boolean removed = crateLocations.remove(BlockKey.of(location)) != null;
        if (removed) saveCrateLocations();
        return removed;
    }

    public Optional<CrateLocation> getCrateLocation(Location location) {
        if (location == null || location.getWorld() == null) return Optional.empty();
        return Optional.ofNullable(crateLocations.get(BlockKey.of(location)));
    }

    public boolean isCrateLocation(Location location) {
        return getCrateLocation(location).isPresent();
    }

    public boolean isPhysicalKey(ItemStack item, Crate crate) {
        if (item == null || item.getType().isAir() || crate == null) return false;
        ItemMeta meta = item.getItemMeta();
        if (meta == null) return false;
        NamespacedKey nbtKey = new NamespacedKey(plugin, configManager.getPhysicalKeyNbtTag());
        if (meta.getPersistentDataContainer().has(nbtKey, PersistentDataType.STRING)) {
            String itemCrateInternalId = meta.getPersistentDataContainer().get(nbtKey, PersistentDataType.STRING);
            return Objects.equals(itemCrateInternalId, crate.getInternalID());
        }
        if (configManager.isCompatibilityModeEnabled()) {
            CrateKey keyConfig = crate.getKeyConfig();
            if (configManager.isCompatibilityMatchMaterial() && item.getType() != keyConfig.getMaterial()) {
                return false;
            }
            if (!meta.hasDisplayName() || !ChatColor.stripColor(meta.getDisplayName()).equals(ChatColor.stripColor(ChatUtils.colorize(keyConfig.getName())))) {
                return false;
            }
            if (keyConfig.getLore() != null && !keyConfig.getLore().isEmpty()) {
                if (!meta.hasLore() || meta.getLore() == null) return false;
                List<String> itemLore = meta.getLore().stream().map(ChatColor::stripColor).collect(Collectors.toList());
                List<String> configLore = keyConfig.getLore().stream().map(ChatUtils::colorize).map(ChatColor::stripColor).collect(Collectors.toList());
                if (configManager.isCompatibilityMatchLoreExactly()) {
                    return itemLore.equals(configLore);
                } else {
                    return new HashSet<>(itemLore).containsAll(configLore);
                }
            }
            return true;
        }
        return false;
    }

    /** Matières des clés de toutes les caisses chargées : seuls les objets de ces matières passent par la conversion. */
    public Set<Material> keyMaterials() {
        Set<Material> materials = EnumSet.of(Material.TRIPWIRE_HOOK);
        for (Crate crate : loadedCrates.values()) {
            if (crate.getKeyConfig() != null) materials.add(crate.getKeyConfig().getMaterial());
        }
        return materials;
    }

    /**
     * Clé telle que le plugin la donne aujourd'hui pour la caisse à laquelle appartient cette clé (même identifiant
     * interne dans sa marque), pour remplacer une clé donnée avec un ancien format ou un ancien texte : nom et description
     * (texte, mise en forme, lien cliquable). Null quand il n'y a rien à changer : pas une clé, caisse disparue, deux
     * caisses au même identifiant (on ne sait pas laquelle), ou clé déjà identique à l'actuelle.
     */
    public ItemStack currentKeyOf(ItemStack item) {
        if (item == null || item.getType().isAir()) return null;
        ItemMeta meta = item.getItemMeta();
        if (meta == null) return null;
        NamespacedKey nbtKey = new NamespacedKey(plugin, configManager.getPhysicalKeyNbtTag());
        String internalId = meta.getPersistentDataContainer().get(nbtKey, PersistentDataType.STRING);
        if (internalId == null) return null;
        Crate found = null;
        for (Crate crate : loadedCrates.values()) {
            if (!internalId.equals(crate.getInternalID())) continue;
            if (found != null) return null;
            found = crate;
        }
        if (found == null) return null;
        ItemStack current = createPhysicalKeyItem(found);
        return current == null || current.isSimilar(item) ? null : current;
    }

    public int takePhysicalKeys(Player player, Crate crate, int amountToTake) {
        if (player == null || crate == null || amountToTake <= 0) {
            return 0;
        }
        int removedCount = 0;
        PlayerInventory inventory = player.getInventory();
        for (int i = 0; i < inventory.getSize(); i++) {
            if (removedCount >= amountToTake) break;
            ItemStack item = inventory.getItem(i);
            if (isPhysicalKey(item, crate)) {
                int stackAmount = item.getAmount();
                int toRemove = Math.min(amountToTake - removedCount, stackAmount);
                item.setAmount(stackAmount - toRemove);
                removedCount += toRemove;
            }
        }
        if (removedCount > 0) {
            player.updateInventory();
        }
        return removedCount;
    }

    /** Nombre de clés {@code key} que l'inventaire (hors armure et seconde main) peut encore recevoir. */
    private int roomFor(PlayerInventory inventory, ItemStack key) {
        int room = 0;
        for (ItemStack item : inventory.getStorageContents()) {
            if (item == null || item.getType() == Material.AIR) {
                room += key.getMaxStackSize();
            } else if (item.isSimilar(key)) {
                room += Math.max(0, item.getMaxStackSize() - item.getAmount());
            }
        }
        return room;
    }

    /** Met {@code amount} clés dans l'inventaire ; rend le nombre qui n'a pas tenu. */
    private int addKeys(Player player, ItemStack key, int amount) {
        if (amount <= 0) return 0;
        ItemStack stack = key.clone();
        stack.setAmount(amount);
        int left = 0;
        for (ItemStack rest : player.getInventory().addItem(stack).values()) {
            left += rest.getAmount();
        }
        player.updateInventory();
        return left;
    }

    /** Caisse dont la clé porte cet identifiant interne, ou null. */
    public Crate getCrateByInternalId(String internalId) {
        for (Crate crate : loadedCrates.values()) {
            if (crate.getInternalID() != null && crate.getInternalID().equalsIgnoreCase(internalId)) {
                return crate;
            }
        }
        return null;
    }

    /**
     * Donne des clés. Ce qui tient va dans l'inventaire ; le reste est mis de côté et arrive tout seul dès qu'une
     * place se libère (voir {@link org.Cry_Legende.sHCrates.storage.PendingKeys}).
     *
     * @return le nombre de clés mises de côté, ou -1 si la caisse ou sa clé n'existe pas
     */
    public int giveKey(Player player, String crateId, int amount) {
        Optional<Crate> crateOpt = getCrate(crateId);
        if (crateOpt.isEmpty()) {
            messageManager.sendMessage(player, "crate_not_exist", MessageManager.ph("%crate_name%", crateId));
            return -1;
        }
        Crate crate = crateOpt.get();
        ItemStack keyItem = createPhysicalKeyItem(crate);
        if (keyItem == null) {
            messageManager.sendMessage(player, "error_occurred", MessageManager.ph("%details%", "Crate key is invalid."));
            return -1;
        }
        int fits = Math.min(amount, roomFor(player.getInventory(), keyItem));
        int aside = amount - fits + addKeys(player, keyItem, fits);
        if (aside < amount) {
            messageManager.sendMessage(player, "key_received_physical", MessageManager.ph("%amount%", String.valueOf(amount - aside), "%crate_name%", crate.getDisplayName()));
        }
        if (aside > 0) {
            keepAside(player, crate, aside);
        }
        announceReception(player, crate, amount);
        if (aside > 0) {
            sendKeysMessage(player, crate, "key_set_aside", aside);
        }
        return aside;
    }

    /** Rend la clé d'une ouverture qui n'a pas pu se faire : dans l'inventaire, sinon mise de côté. */
    public void returnKey(Player player, Crate crate) {
        ItemStack keyItem = createPhysicalKeyItem(crate);
        int aside = keyItem == null ? 1 : 1 - Math.min(1, roomFor(player.getInventory(), keyItem));
        if (aside == 0) {
            aside = addKeys(player, keyItem, 1);
        }
        if (aside == 0) {
            sendKeysMessage(player, crate, "key_refunded", 1);
            return;
        }
        keepAside(player, crate, aside);
        sendKeysMessage(player, crate, "key_set_aside", aside);
    }

    /**
     * Message sur des clés : {@code key} pour une seule, {@code key + "_plural"} au-delà. %amount%, %cles% (« 2 Clés
     * Ordinaires »), %cle_nom% (« Clé Ordinaire » ou « Clés Ordinaires »), %crate_name%.
     */
    private void sendKeysMessage(Player player, Crate crate, String key, int amount) {
        messageManager.sendMessage(player, amount > 1 ? key + "_plural" : key, MessageManager.ph(
            "%amount%", String.valueOf(amount),
            "%cles%", crate.keyCount(amount),
            "%cle_nom%", crate.keyName(amount),
            "%crate_name%", crate.getDisplayName()));
    }

    private void keepAside(Player player, Crate crate, int amount) {
        plugin.getPlayerDataManager().addVirtualKeys(player.getUniqueId(), crate.getInternalID(), amount);
        plugin.getPendingKeys().watch(player.getUniqueId());
        ActionLog.write(plugin, "cles", player.getName() + " : " + amount + " clé(s) "
            + ChatColor.stripColor(crate.getDisplayName()) + " mise(s) de côté (inventaire plein)");
    }

    /**
     * Met dans l'inventaire les clés mises de côté qui y tiennent, un message par caisse.
     *
     * @return vrai s'il reste des clés de côté pour une caisse qui existe
     */
    public boolean deliverPendingKeys(Player player) {
        UUID uuid = player.getUniqueId();
        PlayerDataManager data = plugin.getPlayerDataManager();
        Map<String, Integer> pending = data.getAllVirtualKeysForPlayer(uuid);
        boolean left = false;
        for (Map.Entry<String, Integer> entry : pending.entrySet()) {
            Crate crate = getCrateByInternalId(entry.getKey());
            ItemStack keyItem = crate == null ? null : createPhysicalKeyItem(crate);
            if (keyItem == null) {
                continue; // caisse retirée : ses clés restent de côté
            }
            int wanted = Math.min(entry.getValue(), roomFor(player.getInventory(), keyItem));
            if (wanted > 0) {
                int taken = data.takeVirtualKeys(uuid, crate.getInternalID(), wanted);
                int back = addKeys(player, keyItem, taken);
                if (back > 0) {
                    data.addVirtualKeys(uuid, crate.getInternalID(), back);
                }
                int delivered = taken - back;
                if (delivered > 0) {
                    sendKeysMessage(player, crate, "key_pending_delivered", delivered);
                    ActionLog.write(plugin, "cles", player.getName() + " : " + delivered + " clé(s) "
                        + ChatColor.stripColor(crate.getDisplayName()) + " mise(s) de côté livrée(s) dans l'inventaire");
                }
            }
            if (data.getVirtualKeys(uuid, crate.getInternalID()) > 0) {
                left = true;
            }
        }
        return left;
    }

    /**
     * Ligne de réception (key_received_line, au format des listes de récompenses, pour toutes les caisses), puis, si la
     * caisse a « AnnonceReception: true » (achat, quête, événement) : message key_received_announce, son et jauge.
     */
    private void announceReception(Player player, Crate crate, int amount) {
        messageManager.sendRawMessage(player, "key_received_line", MessageManager.ph(
            "%cles%", crate.keyLine(amount),
            "%amount%", String.valueOf(amount),
            "%crate_display_name%", crate.getDisplayName()));
        if (!crate.isAnnounceReception()) return;
        messageManager.sendRawMessage(player, "key_received_announce", MessageManager.ph(
            "%amount%", String.valueOf(amount),
            "%key_name%", ChatUtils.colorize(crate.getKeyConfig().getName()),
            "%crate_display_name%", crate.getDisplayName()));
        org.Cry_Legende.sHCrates.utils.SoundUtils.play(player, configManager.getKeyReceivedSound(), 1f, 1.2f);
        plugin.getAnimationManager().sendGaugeStatus(player, crate);
    }

    private static String describe(String file, Exception e) {
        String reason = String.valueOf(e.getMessage()).strip();
        int newline = reason.indexOf('\n');
        return file + "\n" + (newline < 0 ? reason : reason.substring(0, newline));
    }

    /**
     * Relit config.yml, messages.yml, chaque fichier de crates/ et locations.yml. Tout est d'abord lu à part : si un
     * fichier est illisible, ou si une caisse est inutilisable, rien n'est remplacé et l'état précédent reste en
     * place. Ne touche ni à playerdata/ ni à locations.yml en écriture.
     *
     * @return une entrée « fichier\nerreur » par fichier en erreur, vide si tout a été rechargé
     */
    public List<String> reloadAll() {
        List<String> errors = new ArrayList<>();
        YamlConfiguration newConfig = null;
        YamlConfiguration newMessages = null;
        try {
            newConfig = configManager.parse();
        } catch (IOException | InvalidConfigurationException e) {
            errors.add(describe("config.yml", e));
        }
        try {
            newMessages = messageManager.parse();
        } catch (IOException | InvalidConfigurationException e) {
            errors.add(describe("messages.yml", e));
        }
        Map<String, FileConfiguration> crateConfigs = new LinkedHashMap<>();
        for (File crateFile : crateConfigManager.getCrateConfigFiles()) {
            try {
                crateConfigs.put(crateFile.getName().replace(".yml", ""), crateConfigManager.parseCrateConfig(crateFile));
            } catch (IOException | InvalidConfigurationException e) {
                errors.add(describe("crates/" + crateFile.getName(), e));
            }
        }
        String locationsName = newConfig != null ? newConfig.getString("storage.crate_locations_file", "locations.yml") : configManager.getCrateLocationsFileName();
        if (locationsName == null || locationsName.isEmpty()) {
            locationsName = "locations.yml";
        }
        File newLocationsFile = new File(plugin.getDataFolder(), locationsName);
        if (newLocationsFile.exists()) {
            try {
                new YamlConfiguration().load(newLocationsFile);
            } catch (IOException | InvalidConfigurationException e) {
                errors.add(describe(locationsName, e));
            }
        }
        if (!errors.isEmpty()) {
            return errors;
        }

        // Les caisses se construisent avec les nouveaux réglages ; si l'une est inutilisable, on remet les anciens
        YamlConfiguration oldConfig = configManager.getYaml();
        configManager.apply(newConfig);
        Map<String, Crate> rebuilt = new LinkedHashMap<>();
        for (Map.Entry<String, FileConfiguration> entry : crateConfigs.entrySet()) {
            try {
                Crate crate = buildCrate(entry.getKey(), entry.getValue());
                if (crate == null) {
                    errors.add("crates/" + entry.getKey() + ".yml\nsection Key absente ou invalide");
                } else {
                    rebuilt.put(entry.getKey().toLowerCase(), crate);
                }
            } catch (Exception e) {
                errors.add(describe("crates/" + entry.getKey() + ".yml", e));
            }
        }
        if (!errors.isEmpty()) {
            configManager.apply(oldConfig);
            return errors;
        }

        messageManager.apply(newMessages);
        loadedCrates.clear();
        loadedCrates.putAll(rebuilt);
        setupLocationsFile();
        loadCrateLocations();
        plugin.getLogger().info("SHCrates reloaded: " + loadedCrates.size() + " crate types.");
        return errors;
    }

    /** Nombre de blocs posés par caisse (clé : identifiant de la caisse en minuscules), par monde. */
    public Map<String, Integer> placedBlocksByWorld(String crateId) {
        Map<String, Integer> perWorld = new java.util.TreeMap<>();
        for (CrateLocation location : crateLocations.values()) {
            if (location.getCrateId().equalsIgnoreCase(crateId)) {
                perWorld.merge(location.getWorldName(), 1, Integer::sum);
            }
        }
        return perWorld;
    }
}
