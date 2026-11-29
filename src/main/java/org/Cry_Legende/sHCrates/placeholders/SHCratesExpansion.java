package org.Cry_Legende.sHCrates.placeholders;

import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.Cry_Legende.sHCrates.SHCrates;
import org.Cry_Legende.sHCrates.config.MessageManager;
import org.Cry_Legende.sHCrates.crates.Crate;
import org.Cry_Legende.sHCrates.crates.Reward;
import org.Cry_Legende.sHCrates.crates.Tier;
import org.Cry_Legende.sHCrates.crates.CrateManager;
import org.Cry_Legende.sHCrates.storage.PlayerDataManager;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.Optional;

public class SHCratesExpansion extends PlaceholderExpansion {

    private final SHCrates plugin;
    private final CrateManager crateManager;
    private final PlayerDataManager playerDataManager;

    public SHCratesExpansion(SHCrates plugin) {
        this.plugin = plugin;
        this.crateManager = plugin.getCrateManager();
        this.playerDataManager = plugin.getPlayerDataManager();
    }

    @Override
    public @NotNull String getIdentifier() {
        return "shcrates"; // Ce sera le préfixe, ex: %shcrates_...%
    }

    @Override
    public @NotNull String getAuthor() {
        return plugin.getDescription().getAuthors().toString();
    }

    @Override
    public @NotNull String getVersion() {
        return plugin.getDescription().getVersion();
    }

    @Override
    public boolean persist() {
        return true; // Les placeholders peuvent être mis à jour sans /papi reload
    }

    @Override
    public @Nullable String onRequest(OfflinePlayer offlinePlayer, @NotNull String params) {
        if (offlinePlayer == null) {
            return null;
        }
        Player player = offlinePlayer.getPlayer(); // Peut être null si le joueur est hors ligne

        // Les totaux sont testés avant virtual_<crate>/physical_<crate>, qui les capturaient
        // (ils renvoyaient « Crate_Not_Found »).
        // Placeholder pour le nombre total de clés mises de côté pour toutes les caisses
        // %shcrates_virtual_total%
        if (params.equalsIgnoreCase("virtual_total")) {
            int totalVirtual = 0;
            Map<String, Integer> allVirtualKeys = playerDataManager.peekPlayerData(offlinePlayer.getUniqueId()).getAllVirtualKeys();
            for (int count : allVirtualKeys.values()) {
                totalVirtual += count;
            }
            return String.valueOf(totalVirtual);
        }

        // Placeholder pour le nombre total de clés physiques pour toutes les caisses
        // %shcrates_physical_total%
        if (params.equalsIgnoreCase("physical_total")) {
            if (player == null) {
                return "Player_Offline";
            }
            int totalPhysical = 0;
            for (Crate crate : crateManager.getAllCrates()) {
                for (ItemStack item : player.getInventory().getContents()) {
                    if (crateManager.isPhysicalKey(item, crate)) {
                        totalPhysical += item.getAmount();
                    }
                }
            }
            return String.valueOf(totalPhysical);
        }

        // Format: %shcrates_virtual_<cratename>%
        if (params.startsWith("virtual_")) {
            String crateName = params.substring("virtual_".length());
            Optional<Crate> crateOpt = crateManager.getCrate(crateName);
            if (crateOpt.isPresent()) {
                Crate crate = crateOpt.get();
                int keyCount = playerDataManager.peekPlayerData(offlinePlayer.getUniqueId()).getVirtualKeys(crate.getInternalID());
                return String.valueOf(keyCount);
            } else {
                return "Crate_Not_Found";
            }
        }

        // Format: %shcrates_physical_<cratename>%
        if (params.startsWith("physical_")) {
            if (player == null) { // Nécessite que le joueur soit en ligne pour scanner l'inventaire
                return "Player_Offline";
            }
            String crateName = params.substring("physical_".length());
            Optional<Crate> crateOpt = crateManager.getCrate(crateName);
            if (crateOpt.isPresent()) {
                Crate crate = crateOpt.get();
                int physicalAmount = 0;
                for (ItemStack item : player.getInventory().getContents()) {
                    if (crateManager.isPhysicalKey(item, crate)) {
                        physicalAmount += item.getAmount();
                    }
                }
                return String.valueOf(physicalAmount);
            } else {
                return "Crate_Not_Found";
            }
        }

        String progress = progressPlaceholder(offlinePlayer, params);
        if (progress != null) {
            return progress;
        }

        return null; // Placeholder non reconnu
    }

    /**
     * Jauge, ouvertures, première clé et lot du mois :
     * %shcrates_jauge_<caisse>%, %shcrates_jauge_seuil_<caisse>%, %shcrates_jauge_reste_<caisse>%,
     * %shcrates_jauge_barre_<caisse>%, %shcrates_ouvertures_<caisse>%, %shcrates_premiere_<caisse>%,
     * %shcrates_rotation_<caisse>%.
     */
    private String progressPlaceholder(OfflinePlayer offlinePlayer, String params) {
        String[] prefixes = {"jauge_seuil_", "jauge_reste_", "jauge_barre_", "jauge_", "ouvertures_", "premiere_", "rotation_"};
        for (String prefix : prefixes) {
            if (!params.startsWith(prefix)) continue;
            Optional<Crate> crateOpt = crateManager.getCrate(params.substring(prefix.length()));
            if (crateOpt.isEmpty()) return "Crate_Not_Found";
            Crate crate = crateOpt.get();
            String crateId = crate.getId().toLowerCase();
            var data = playerDataManager.peekPlayerData(offlinePlayer.getUniqueId());
            Crate.Gauge gauge = crate.getGauge();
            int current = data.getCounter("jauge-" + crateId);
            switch (prefix) {
                case "jauge_seuil_":
                    return gauge == null ? "" : String.valueOf(gauge.threshold());
                case "jauge_reste_":
                    return gauge == null ? "" : String.valueOf(Math.max(1, gauge.threshold() - current));
                case "jauge_barre_": {
                    if (gauge == null) return "";
                    int segments = plugin.getConfigManager().getGaugeBarSegments();
                    int filled = (int) Math.round((double) Math.min(current, gauge.threshold()) / gauge.threshold() * segments);
                    MessageManager mm = plugin.getMessageManager();
                    return mm.getRawMessage("placeholder_gauge_filled").repeat(filled)
                        + mm.getRawMessage("placeholder_gauge_empty").repeat(segments - filled);
                }
                case "jauge_":
                    return gauge == null ? "" : String.valueOf(current);
                case "ouvertures_":
                    return String.valueOf(data.getCounter("ouvertures-" + crateId));
                case "premiere_":
                    if (crate.getFirstOpenMinTier() == null || data.getCounter("premiere-" + crateId) > 0) return "";
                    Tier tier = plugin.getConfigManager().getTier(crate.getFirstOpenMinTier());
                    return plugin.getMessageManager().getRawPrefixedMessage("placeholder_first_open",
                        MessageManager.ph("%tier%", tier == null ? "" : tier.name()));
                default: {
                    String rewardId = crate.getCurrentRotationId();
                    if (rewardId == null) return "";
                    return crate.getRewards().stream().filter(r -> r.getId().equals(rewardId)).findFirst()
                        .map(Reward::getDisplayName).orElse("");
                }
            }
        }
        return null;
    }
}
