package org.Cry_Legende.sHCrates.commands;

import org.Cry_Legende.sHCrates.SHCrates;
import org.Cry_Legende.sHCrates.config.MessageManager;
import org.Cry_Legende.sHCrates.crates.Crate;
import org.Cry_Legende.sHCrates.crates.CrateManager;
import org.Cry_Legende.sHCrates.gui.GUIManager;
import org.Cry_Legende.sHCrates.network.NetworkKeys;
import org.Cry_Legende.sHCrates.network.NetworkLink;
import org.Cry_Legende.sHCrates.storage.PlayerDataManager;
import org.Cry_Legende.sHCrates.utils.ActionLog;
import org.Cry_Legende.sHCrates.utils.ChatUtils;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.StringUtil;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays; // Assurez-vous que cet import est là
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

public class CrateCommand implements CommandExecutor, TabCompleter {

    private final SHCrates plugin;
    private final CrateManager crateManager;
    private final PlayerDataManager playerDataManager;
    private final GUIManager guiManager;
    private final MessageManager messageManager;

    // 5e mot de givekey / giveall : ancien choix du type de clé, sans effet (toujours de vraies clés)
    private static final Set<String> GIVE_MODES = Set.of("physical", "p", "virtual", "v");
    // 5e mot de takekey pour les clés mises de côté
    private static final Set<String> PENDING_MODES = Set.of("cote", "virtual", "v");

    // /crate : fonctions joueur ; /shcrates : administration. Chaque nom accepte toutes les sous-commandes, sous réserve des droits.
    private static final List<String> PLAYER_SUBCOMMANDS = List.of("preview", "open", "openall", "keys", "stats", "list");
    private static final List<String> ADMIN_SUBCOMMANDS = List.of("givekey", "takekey", "giveall", "setblock", "removeblock", "reload", "import", "info", "scene", "forceopen");


    public CrateCommand(SHCrates plugin) {
        this.plugin = plugin;
        this.crateManager = plugin.getCrateManager();
        this.playerDataManager = plugin.getPlayerDataManager();
        this.guiManager = plugin.getGuiManager();
        this.messageManager = plugin.getMessageManager();
    }

    private static boolean admin(CommandSender sender, String sub) {
        return sender.hasPermission("shcrates.admin." + sub) || sender.hasPermission("shcrates.admin");
    }

    /** Sous-commandes que l'expéditeur peut utiliser (preview, open et openall dépendent des droits par caisse). */
    private List<String> allowedSubCommands(CommandSender sender) {
        List<String> allowed = new ArrayList<>();
        if (sender.hasPermission("shcrates.use")) {
            for (String sub : PLAYER_SUBCOMMANDS) {
                boolean ok = switch (sub) {
                    case "list" -> sender.hasPermission("shcrates.list") || sender.hasPermission("shcrates.admin");
                    case "keys" -> sender.hasPermission("shcrates.keys") || sender.hasPermission("shcrates.admin");
                    default -> true;
                };
                if (ok) allowed.add(sub);
            }
        }
        for (String sub : ADMIN_SUBCOMMANDS) {
            if (admin(sender, sub)) allowed.add(sub);
        }
        return allowed;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, @NotNull String[] args) {
        List<String> allowed = allowedSubCommands(sender);
        String subCommand = args.length == 0 ? "" : args[0].toLowerCase();
        if (!allowed.contains(subCommand)) {
            boolean known = PLAYER_SUBCOMMANDS.contains(subCommand) || ADMIN_SUBCOMMANDS.contains(subCommand);
            if (known || allowed.isEmpty()) {
                messageManager.sendMessage(sender, "no_permission");
            } else {
                messageManager.sendMessage(sender, "usage", MessageManager.ph("%command%", command.getName(), "%subcommands%", String.join("|", allowed)));
            }
            return true;
        }

        switch (subCommand) {
            case "list":
                handleListCrates(sender);
                break;
            case "preview":
                handlePreviewCommand(sender, args);
                break;
            case "open":
                handleOpenCommand(sender, args, false);
                break;
            case "openall":
                handleOpenCommand(sender, args, true);
                break;
            case "keys":
                handleKeysCommand(sender, args);
                break;
            case "stats":
                handleStatsCommand(sender, args);
                break;
            case "givekey":
                handleGiveKeyCommand(sender, args);
                break;
            case "takekey":
                handleTakeKeyCommand(sender, args);
                break;
            case "giveall":
                handleGiveAllKeyCommand(sender, args);
                break;
            case "setblock":
                handleSetBlockCommand(sender, args);
                break;
            case "removeblock":
                handleRemoveBlockCommand(sender, args);
                break;
            case "reload":
                handleReloadCommand(sender);
                break;
            case "import":
                handleImportCommand(sender);
                break;
            case "scene":
                new SceneCommand(plugin).handle(sender, args);
                break;
            case "forceopen":
                handleForceOpenCommand(sender, args);
                break;
            default:
                handleInfoCommand(sender, args);
                break;
        }
        return true;
    }

    private void handleListCrates(CommandSender sender) {
        if (!sender.hasPermission("shcrates.list") && !sender.hasPermission("shcrates.admin")) {
            messageManager.sendMessage(sender, "no_permission");
            return;
        }
        Collection<Crate> crates = crateManager.getAllCrates();
        if (crates.isEmpty()) {
            messageManager.sendMessage(sender, "no_crates_defined");
            return;
        }
        messageManager.sendRawMessage(sender, "crate_list_header", Collections.emptyMap());
        for (Crate crate : crates) {
            messageManager.sendRawMessage(sender, "crate_list_entry", MessageManager.ph(
                "%crate_id%", crate.getId(),
                "%crate_display_name%", crate.getDisplayName()
            ));
        }
    }

    private void handlePreviewCommand(CommandSender sender, String[] args) {
        if (args.length < 2) {
            messageManager.sendMessage(sender, "command_usage_preview");
            return;
        }
        String crateName = args[1];
        Optional<Crate> crateOpt = crateManager.getCrate(crateName);
        if (crateOpt.isEmpty()) {
            messageManager.sendMessage(sender, "crate_not_exist", MessageManager.ph("%crate_name%", crateName));
            return;
        }
        Crate crate = crateOpt.get();
        Player targetPlayer;
        if (args.length >= 3) {
            if (!sender.hasPermission("shcrates.admin.previewothers") && !sender.hasPermission("shcrates.admin")) {
                messageManager.sendMessage(sender, "no_permission");
                return;
            }
            targetPlayer = Bukkit.getPlayer(args[2]);
            if (targetPlayer == null) {
                if (refuseRemote(sender, args[2])) return;
                messageManager.sendMessage(sender, "player_not_found", MessageManager.ph("%player%", args[2]));
                return;
            }
        } else {
            if (!(sender instanceof Player)) {
                messageManager.sendMessage(sender, "console_cannot_execute_personal");
                return;
            }
            targetPlayer = (Player) sender;
        }
        if (!targetPlayer.hasPermission("shcrates.preview." + crate.getId()) && !targetPlayer.hasPermission("shcrates.preview.*") && !targetPlayer.hasPermission("shcrates.admin")) {
            messageManager.sendMessage(sender, "no_permission_for_target", MessageManager.ph("%player%", targetPlayer.getName()));
            return;
        }
        guiManager.openPreviewGUI(targetPlayer, crate);
    }

    private void handleOpenCommand(CommandSender sender, String[] args, boolean openAll) {
        if (args.length < 2) {
            String usageKey = openAll ? "command_usage_openall" : "command_usage_open";
            messageManager.sendMessage(sender, usageKey);
            return;
        }
        String crateName = args[1];
        Optional<Crate> crateOpt = crateManager.getCrate(crateName);
        if (crateOpt.isEmpty()) {
            messageManager.sendMessage(sender, "crate_not_exist", MessageManager.ph("%crate_name%", crateName));
            return;
        }
        Crate crate = crateOpt.get();
        Player targetPlayer;
        if (args.length >= 3) {
            if (!sender.hasPermission("shcrates.admin.openothers") && !sender.hasPermission("shcrates.admin")) {
                messageManager.sendMessage(sender, "no_permission");
                return;
            }
            targetPlayer = Bukkit.getPlayer(args[2]);
            if (targetPlayer == null) {
                if (forwardToOtherServer(sender, args, 2)) return;
                messageManager.sendMessage(sender, "player_not_found", MessageManager.ph("%player%", args[2]));
                return;
            }
        } else {
            if (!(sender instanceof Player)) {
                messageManager.sendMessage(sender, "console_cannot_execute_personal");
                return;
            }
            targetPlayer = (Player) sender;
        }
        if (!targetPlayer.hasPermission("shcrates.open." + crate.getId()) && !targetPlayer.hasPermission("shcrates.open.*") && !targetPlayer.hasPermission("shcrates.admin")) {
            messageManager.sendMessage(sender, "no_permission_for_target", MessageManager.ph("%player%", targetPlayer.getName()));
            return;
        }
        if (openAll) {
            plugin.getAnimationManager().openAllCrates(targetPlayer, crate);
        } else {
            plugin.getAnimationManager().attemptStartCrateOpening(targetPlayer, crate, null, false);
        }
    }

    /** /crate stats [joueur] : clés ouvertes, meilleur palier, jauge et collection, par caisse. */
    private void handleStatsCommand(CommandSender sender, String[] args) {
        Player target;
        if (args.length >= 2) {
            if (!sender.hasPermission("shcrates.admin.statsothers") && !sender.hasPermission("shcrates.admin")) {
                messageManager.sendMessage(sender, "no_permission");
                return;
            }
            target = Bukkit.getPlayerExact(args[1]);
            if (target == null) {
                if (refuseRemote(sender, args[1])) return;
                messageManager.sendMessage(sender, "player_not_found", MessageManager.ph("%player%", args[1]));
                return;
            }
        } else {
            if (!(sender instanceof Player)) {
                messageManager.sendMessage(sender, "console_cannot_execute_personal");
                return;
            }
            target = (Player) sender;
        }
        List<String> lines = new ArrayList<>();
        List<Crate> crates = new ArrayList<>(crateManager.getAllCrates());
        crates.sort(java.util.Comparator.comparing(Crate::getId));
        for (Crate crate : crates) {
            String crateId = crate.getId().toLowerCase();
            int opened = playerDataManager.getCounter(target.getUniqueId(), "ouvertures-" + crateId);
            Crate.Gauge gauge = crate.getGauge();
            if (opened == 0 && gauge == null) continue;
            int bestRank = playerDataManager.getCounter(target.getUniqueId(), "meilleur-" + crateId);
            String best = plugin.getConfigManager().getTiers().stream().filter(t -> t.rank() == bestRank)
                .map(org.Cry_Legende.sHCrates.crates.Tier::name).findFirst()
                .orElse(messageManager.getRawMessage("stats_no_best"));
            lines.add(messageManager.getRawPrefixedMessage("stats_line", MessageManager.ph(
                "%crate_display_name%", crate.getDisplayName(), "%opened%", String.valueOf(opened), "%best%", best)));
            if (gauge != null) {
                int current = playerDataManager.getCounter(target.getUniqueId(), "jauge-" + crateId);
                lines.add(messageManager.getRawPrefixedMessage("stats_gauge_line", MessageManager.ph(
                    "%gauge_name%", gauge.name(), "%current%", String.valueOf(current),
                    "%threshold%", String.valueOf(gauge.threshold()))));
            }
            // Collection : les lots qu'on ne peut gagner qu'une fois (Blacklisted-Permissions)
            int total = 0;
            int owned = 0;
            for (var reward : crate.getRewards()) {
                if (reward.getBlacklistedPermissions().isEmpty()) continue;
                total++;
                if (reward.getBlacklistedPermissions().stream().anyMatch(target::hasPermission)) owned++;
            }
            if (total > 0) {
                lines.add(messageManager.getRawPrefixedMessage("stats_collection_line", MessageManager.ph(
                    "%owned%", String.valueOf(owned), "%total%", String.valueOf(total))));
            }
        }
        if (lines.isEmpty()) {
            messageManager.sendRawMessage(sender, "stats_empty", MessageManager.ph("%player%", target.getName()));
            return;
        }
        messageManager.sendRawMessage(sender, "stats_header", MessageManager.ph("%player%", target.getName()));
        lines.forEach(sender::sendMessage);
    }

    private void handleKeysCommand(CommandSender sender, String[] args) {
        Player targetPlayer;
        if (args.length >= 2) {
            if (!sender.hasPermission("shcrates.admin.keysothers") && !sender.hasPermission("shcrates.admin")) {
                messageManager.sendMessage(sender, "no_permission");
                return;
            }
            targetPlayer = Bukkit.getPlayerExact(args[1]);
            if (targetPlayer == null) {
                // Cache local uniquement : getOfflinePlayer(String) peut interroger Mojang sur le thread principal
                if (refuseRemote(sender, args[1])) return;
                OfflinePlayer offlineTarget = Bukkit.getOfflinePlayerIfCached(args[1]);
                if (offlineTarget == null || !offlineTarget.hasPlayedBefore()) {
                    messageManager.sendMessage(sender, "player_never_played", MessageManager.ph("%player%", args[1]));
                } else {
                    messageManager.sendMessage(sender, "keys_offline_player_not_supported_yet");
                }
                return;
            }
        } else {
            if (!(sender instanceof Player)) {
                messageManager.sendMessage(sender, "console_cannot_execute_personal");
                return;
            }
            targetPlayer = (Player) sender;
        }
        if (!targetPlayer.hasPermission("shcrates.keys") && !targetPlayer.hasPermission("shcrates.admin")) {
            messageManager.sendMessage(sender, "no_permission_for_target", MessageManager.ph("%player%", targetPlayer.getName()));
            return;
        }

        Map<String, Integer> virtualKeys = playerDataManager.getAllVirtualKeysForPlayer(targetPlayer.getUniqueId());
        List<String> keyLines = new ArrayList<>();
        virtualKeys.forEach((crateInternalId, amount) -> {
            crateManager.getAllCrates().stream()
                .filter(c -> c.getInternalID().equals(crateInternalId))
                .findFirst()
                .ifPresent(crate -> keyLines.add(messageManager.getRawPrefixedMessage("player_keys_pending_format", MessageManager.ph(
                    "%crate_name%", crate.getDisplayName(),
                    "%amount%", String.valueOf(amount)
                ))));
        });
        for (Crate crate : crateManager.getAllCrates()) {
            int physicalAmount = 0;
            for (ItemStack item : targetPlayer.getInventory().getContents()) {
                if (crateManager.isPhysicalKey(item, crate)) {
                    physicalAmount += item.getAmount();
                }
            }
            if (physicalAmount > 0) {
                keyLines.add(messageManager.getRawPrefixedMessage("player_keys_physical_format", MessageManager.ph(
                    "%crate_name%", crate.getDisplayName(),
                    "%amount%", String.valueOf(physicalAmount)
                )));
            }
        }
        if (keyLines.isEmpty()) {
            messageManager.sendMessage(targetPlayer, "player_keys_no_keys");
            if (!sender.equals(targetPlayer)) {
                messageManager.sendMessage(sender, "target_has_no_keys", MessageManager.ph("%player%", targetPlayer.getName()));
            }
        } else {
            messageManager.sendMessage(targetPlayer, "player_keys_header");
            keyLines.forEach(targetPlayer::sendMessage);
            if (!sender.equals(targetPlayer)) {
                messageManager.sendMessage(sender, "target_keys_header", MessageManager.ph("%player%", targetPlayer.getName()));
                keyLines.forEach(sender::sendMessage);
            }
        }
    }

    /**
     * /shcrates forceopen &lt;joueur&gt; &lt;caisse&gt; [nombre] : ouvre la caisse au joueur sans clé, avec son animation ;
     * plusieurs ouvertures se jouent l'une après l'autre.
     */
    private void handleForceOpenCommand(CommandSender sender, String[] args) {
        if (args.length < 3) {
            messageManager.sendMessage(sender, "command_usage_forceopen");
            return;
        }
        Player targetPlayer = Bukkit.getPlayerExact(args[1]);
        if (targetPlayer == null) {
            messageManager.sendMessage(sender, "player_not_found", MessageManager.ph("%player%", args[1]));
            return;
        }
        Optional<Crate> crateOpt = crateManager.getCrate(args[2]);
        if (crateOpt.isEmpty()) {
            messageManager.sendMessage(sender, "crate_not_exist", MessageManager.ph("%crate_name%", args[2]));
            return;
        }
        int amount = 1;
        if (args.length >= 4) {
            try {
                amount = Integer.parseInt(args[3]);
                if (amount <= 0 || amount > 64) throw new NumberFormatException();
            } catch (NumberFormatException e) {
                messageManager.sendMessage(sender, "invalid_amount", MessageManager.ph("%amount%", args[3]));
                return;
            }
        }
        plugin.getAnimationManager().queueForcedOpenings(targetPlayer, crateOpt.get(), amount);
        messageManager.sendMessage(sender, "forceopen_queued", MessageManager.ph(
            "%amount%", String.valueOf(amount),
            "%crate_name%", crateOpt.get().getDisplayName(),
            "%target_player%", targetPlayer.getName()));
    }

    private void handleGiveKeyCommand(CommandSender sender, String[] args) {
        if (!sender.hasPermission("shcrates.admin.givekey") && !sender.hasPermission("shcrates.admin")) {
            messageManager.sendMessage(sender, "no_permission");
            return;
        }
        if (args.length < 4) {
            messageManager.sendMessage(sender, "command_usage_givekey");
            return;
        }
        Player targetPlayer = Bukkit.getPlayer(args[1]);
        if (targetPlayer == null) {
            if (forwardKeyCommand(sender, args)) return;
            messageManager.sendMessage(sender, "player_not_found", MessageManager.ph("%player%", args[1]));
            return;
        }
        String crateName = args[2];
        Optional<Crate> crateOpt = crateManager.getCrate(crateName);
        if (crateOpt.isEmpty()) {
            messageManager.sendMessage(sender, "crate_not_exist", MessageManager.ph("%crate_name%", crateName));
            return;
        }
        Crate crate = crateOpt.get();
        int amount;
        try {
            amount = Integer.parseInt(args[3]);
            if (amount <= 0) throw new NumberFormatException();
        } catch (NumberFormatException e) {
            messageManager.sendMessage(sender, "invalid_amount", MessageManager.ph("%amount%", args[3]));
            return;
        }
        // Les clés sont toujours de vraies clés ; « physical » ou « virtual » en 5e mot reste accepté (anciens appels)
        if (args.length >= 5 && !GIVE_MODES.contains(args[4].toLowerCase())) {
            messageManager.sendMessage(sender, "invalid_key_type", MessageManager.ph("%type%", args[4]));
            return;
        }
        int aside = crateManager.giveKey(targetPlayer, crate.getId(), amount);
        if (aside < 0) {
            return;
        }
        ActionLog.write(plugin, "cles", targetPlayer.getName() + " : +" + amount + " clé(s) "
            + org.bukkit.ChatColor.stripColor(crate.getDisplayName()) + " (par " + sender.getName() + ")");
        // La console (votes, site, menus, quêtes) en donne des centaines par jour : la trace est dans SHLogs (cles)
        if (sender instanceof org.bukkit.command.ConsoleCommandSender || sender instanceof org.bukkit.command.RemoteConsoleCommandSender) {
            return;
        }
        messageManager.sendMessage(sender, "key_given_sender", MessageManager.ph(
            "%amount%", String.valueOf(amount),
            "%crate_name%", crate.getDisplayName(),
            "%target_player%", targetPlayer.getName()
        ));
        if (aside > 0) {
            messageManager.sendMessage(sender, "key_given_aside_sender", MessageManager.ph(
                "%amount%", String.valueOf(aside),
                "%target_player%", targetPlayer.getName()
            ));
        }
    }

    private void handleTakeKeyCommand(CommandSender sender, String[] args) {
        if (!sender.hasPermission("shcrates.admin.takekey") && !sender.hasPermission("shcrates.admin")) {
            messageManager.sendMessage(sender, "no_permission");
            return;
        }
        if (args.length < 4) {
            messageManager.sendMessage(sender, "command_usage_takekey");
            return;
        }

        Player targetPlayer = Bukkit.getPlayer(args[1]);
        if (targetPlayer == null) {
            if (forwardKeyCommand(sender, args)) return;
            messageManager.sendMessage(sender, "player_not_found", MessageManager.ph("%player%", args[1]));
            return;
        }

        String crateName = args[2];
        Optional<Crate> crateOpt = crateManager.getCrate(crateName);
        if (crateOpt.isEmpty()) {
            messageManager.sendMessage(sender, "crate_not_exist", MessageManager.ph("%crate_name%", crateName));
            return;
        }
        Crate crate = crateOpt.get();

        int amountToRemove;
        try {
            amountToRemove = Integer.parseInt(args[3]);
            if (amountToRemove <= 0) throw new NumberFormatException();
        } catch (NumberFormatException e) {
            messageManager.sendMessage(sender, "invalid_amount", MessageManager.ph("%amount%", args[3]));
            return;
        }

        // Clés de l'inventaire, ou « cote » pour les clés mises de côté (« virtual » accepté, ancien nom)
        boolean physical = true;
        if (args.length >= 5) {
            if (PENDING_MODES.contains(args[4].toLowerCase())) {
                physical = false;
            } else if (!args[4].equalsIgnoreCase("physical") && !args[4].equalsIgnoreCase("p")) {
                messageManager.sendMessage(sender, "invalid_key_type", MessageManager.ph("%type%", args[4]));
                return;
            }
        }

        int actualAmountTaken;
        if (physical) {
            actualAmountTaken = crateManager.takePhysicalKeys(targetPlayer, crate, amountToRemove);
        } else {
            if (!playerDataManager.isReady(targetPlayer.getUniqueId())) {
                // Mode réseau : les clés mises de côté du joueur ne sont pas encore lues en base
                messageManager.sendMessage(sender, "network_loading_other", MessageManager.ph("%player%", targetPlayer.getName()));
                return;
            }
            actualAmountTaken = playerDataManager.takeVirtualKeys(targetPlayer.getUniqueId(), crate.getInternalID(), amountToRemove);
        }

        if (actualAmountTaken > 0) {
            String msgKeySender = physical ? "key_taken_physical_sender" : "key_taken_pending_sender";
            messageManager.sendMessage(sender, msgKeySender, MessageManager.ph(
                "%amount%", String.valueOf(actualAmountTaken),
                "%crate_name%", crate.getDisplayName(),
                "%target_player%", targetPlayer.getName()
            ));
            String msgKeyTarget = physical ? "key_taken_physical_target" : "key_taken_pending_target";
            messageManager.sendMessage(targetPlayer, msgKeyTarget, MessageManager.ph(
                "%amount%", String.valueOf(actualAmountTaken),
                "%crate_name%", crate.getDisplayName()
            ));
        } else {
            messageManager.sendMessage(sender, "not_enough_keys_to_take", MessageManager.ph(
                "%player%", targetPlayer.getName(),
                "%crate_name%", crate.getDisplayName(),
                "%key_type%", physical ? "dans l'inventaire" : "mise(s) de côté"
            ));
        }
    }

    private void handleGiveAllKeyCommand(CommandSender sender, String[] args) {
        if (!sender.hasPermission("shcrates.admin.giveall") && !sender.hasPermission("shcrates.admin")) {
            messageManager.sendMessage(sender, "no_permission");
            return;
        }
        if (args.length < 3) {
            messageManager.sendMessage(sender, "command_usage_giveallkeys");
            return;
        }
        String crateName = args[1];
        Optional<Crate> crateOpt = crateManager.getCrate(crateName);
        if (crateOpt.isEmpty()) {
            messageManager.sendMessage(sender, "crate_not_exist", MessageManager.ph("%crate_name%", crateName));
            return;
        }
        Crate crate = crateOpt.get();
        int amount;
        try {
            amount = Integer.parseInt(args[2]);
            if (amount <= 0) throw new NumberFormatException();
        } catch (NumberFormatException e) {
            messageManager.sendMessage(sender, "invalid_amount", MessageManager.ph("%amount%", args[2]));
            return;
        }
        if (args.length >= 4 && !GIVE_MODES.contains(args[3].toLowerCase())) {
            messageManager.sendMessage(sender, "invalid_key_type", MessageManager.ph("%type%", args[3]));
            return;
        }
        int playerCount = 0;
        for (Player onlinePlayer : Bukkit.getOnlinePlayers()) {
            crateManager.giveKey(onlinePlayer, crate.getId(), amount);
            playerCount++;
        }
        // Mode réseau : les joueurs des autres serveurs reçoivent leurs clés eux aussi
        NetworkKeys network = plugin.getNetwork();
        if (network != null) {
            network.broadcastGiveAll(crate.getId(), amount);
        }
        messageManager.sendMessage(sender, "keys_given_to_all", MessageManager.ph(
            "%amount%", String.valueOf(amount),
            "%key_type%", "",
            "%crate_name%", crate.getDisplayName(),
            "%player_count%", String.valueOf(playerCount)
        ));
    }

    // ------------------------------------------------------------------ mode réseau

    /** Joueur absent de ce serveur mais connecté sur un autre (mode réseau), sinon vide. */
    private Optional<NetworkLink.Remote> remotePlayer(String name) {
        NetworkKeys network = plugin.getNetwork();
        if (network == null) {
            return Optional.empty();
        }
        NetworkLink link = network.link();
        return link.find(name).filter(remote -> !remote.server().equalsIgnoreCase(link.serverName()));
    }

    /**
     * Mode réseau : la commande vise un joueur connecté sur un autre serveur. Elle y est exécutée, là où se trouve
     * le joueur (ses clés y sont en mémoire), et l'expéditeur en est prévenu.
     *
     * @param playerArg position du pseudo dans la commande
     * @return vrai si la commande a été transmise
     */
    private boolean forwardToOtherServer(CommandSender sender, String[] args, int playerArg) {
        Optional<NetworkLink.Remote> remote = remotePlayer(args[playerArg]);
        if (remote.isEmpty()) {
            return false;
        }
        String[] forwarded = args.clone();
        forwarded[playerArg] = remote.get().name();
        plugin.getNetwork().link().runFor(remote.get().name(), "shcrates " + String.join(" ", forwarded));
        messageManager.sendMessage(sender, "network_forwarded", MessageManager.ph(
            "%player%", remote.get().name(),
            "%server%", remote.get().server()
        ));
        return true;
    }

    /** givekey et takekey vers un joueur d'un autre serveur : mêmes vérifications qu'ici, puis transmission. */
    private boolean forwardKeyCommand(CommandSender sender, String[] args) {
        if (remotePlayer(args[1]).isEmpty()) {
            return false;
        }
        if (crateManager.getCrate(args[2]).isEmpty()) {
            messageManager.sendMessage(sender, "crate_not_exist", MessageManager.ph("%crate_name%", args[2]));
            return true;
        }
        try {
            if (Integer.parseInt(args[3]) <= 0) throw new NumberFormatException();
        } catch (NumberFormatException e) {
            messageManager.sendMessage(sender, "invalid_amount", MessageManager.ph("%amount%", args[3]));
            return true;
        }
        if (args.length >= 5 && !GIVE_MODES.contains(args[4].toLowerCase()) && !PENDING_MODES.contains(args[4].toLowerCase())) {
            messageManager.sendMessage(sender, "invalid_key_type", MessageManager.ph("%type%", args[4]));
            return true;
        }
        return forwardToOtherServer(sender, args, 1);
    }

    /** Commande qui ne peut pas viser un joueur d'un autre serveur : on le dit au lieu de le croire hors ligne. */
    private boolean refuseRemote(CommandSender sender, String name) {
        Optional<NetworkLink.Remote> remote = remotePlayer(name);
        if (remote.isEmpty()) {
            return false;
        }
        messageManager.sendMessage(sender, "network_remote_player", MessageManager.ph(
            "%player%", remote.get().name(),
            "%server%", remote.get().server()
        ));
        return true;
    }

    private void handleImportCommand(CommandSender sender) {
        if (!sender.hasPermission("shcrates.admin.import") && !sender.hasPermission("shcrates.admin")) {
            messageManager.sendMessage(sender, "no_permission");
            return;
        }
        NetworkKeys network = plugin.getNetwork();
        if (network == null) {
            messageManager.sendMessage(sender, "import_no_network");
            return;
        }
        messageManager.sendMessage(sender, "import_started");
        network.importFiles(new java.io.File(plugin.getDataFolder(), "playerdata"), result -> {
            if (result == null) {
                messageManager.sendMessage(sender, "import_failed");
            } else {
                messageManager.sendMessage(sender, "import_done", MessageManager.ph(
                    "%imported%", String.valueOf(result[0]),
                    "%present%", String.valueOf(result[1])
                ));
            }
        });
    }

    private void handleSetBlockCommand(CommandSender sender, String[] args) {
        if (!(sender instanceof Player)) {
            messageManager.sendMessage(sender, "console_cannot_execute");
            return;
        }
        Player player = (Player) sender;
        if (!player.hasPermission("shcrates.admin.setblock") && !player.hasPermission("shcrates.admin")) {
            messageManager.sendMessage(player, "no_permission");
            return;
        }
        if (args.length < 2) {
            messageManager.sendMessage(player, "command_usage_setblock");
            return;
        }
        String crateName = args[1];
        Optional<Crate> crateOpt = crateManager.getCrate(crateName);
        if (crateOpt.isEmpty()) {
            messageManager.sendMessage(player, "crate_not_exist", MessageManager.ph("%crate_name%", crateName));
            return;
        }
        Block targetBlock = player.getTargetBlockExact(5);
        if (targetBlock == null || targetBlock.getType().isAir()) {
            messageManager.sendMessage(player, "must_look_at_block");
            return;
        }
        if (crateManager.isCrateLocation(targetBlock.getLocation())) {
            Crate existingCrate = crateManager.getCrate(crateManager.getCrateLocation(targetBlock.getLocation()).get().getCrateId()).orElse(null);
            messageManager.sendMessage(player, "block_already_crate", MessageManager.ph(
                "%crate_name%", existingCrate != null ? existingCrate.getDisplayName() : "Inconnue"
            ));
            return;
        }
        Crate crateToSet = crateOpt.get();
        crateManager.addCrateLocation(targetBlock.getLocation(), crateToSet.getId());
        Material newBlockType = crateToSet.getBlockType();
        if (newBlockType != null && targetBlock.getType() != newBlockType) {
            targetBlock.setType(newBlockType);
        }
        messageManager.sendMessage(player, "crate_block_set", MessageManager.ph("%crate_name%", crateToSet.getDisplayName()));
    }

    private void handleRemoveBlockCommand(CommandSender sender, String[] args) {
        if (!(sender instanceof Player)) {
            messageManager.sendMessage(sender, "console_cannot_execute");
            return;
        }
        Player player = (Player) sender;
        if (!player.hasPermission("shcrates.admin.removeblock") && !player.hasPermission("shcrates.admin")) {
            messageManager.sendMessage(player, "no_permission");
            return;
        }
        Block targetBlock = player.getTargetBlockExact(5);
        if (targetBlock == null || targetBlock.getType().isAir()) {
            messageManager.sendMessage(player, "must_look_at_block");
            return;
        }
        Optional<org.Cry_Legende.sHCrates.crates.CrateLocation> crateLocationOpt = crateManager.getCrateLocation(targetBlock.getLocation());
        if (crateLocationOpt.isEmpty()) {
            messageManager.sendMessage(player, "block_is_not_crate");
            return;
        }
        crateManager.removeCrateLocation(targetBlock.getLocation());
        messageManager.sendMessage(player, "crate_block_removed");
    }

    private void handleReloadCommand(CommandSender sender) {
        if (!admin(sender, "reload")) {
            messageManager.sendMessage(sender, "no_permission");
            return;
        }
        List<String> errors;
        try {
            errors = crateManager.reloadAll();
        } catch (Exception e) {
            plugin.getLogger().log(java.util.logging.Level.SEVERE, "Error during SHCrates reload", e);
            messageManager.sendMessage(sender, "reload_failure");
            return;
        }
        if (!errors.isEmpty()) {
            for (String error : errors) {
                int split = error.indexOf('\n');
                messageManager.sendMessage(sender, "reload_error", MessageManager.ph("%file%", error.substring(0, split), "%error%", error.substring(split + 1)));
            }
            return;
        }
        plugin.getSceneManager().spots().load();
        plugin.startConversion();
        plugin.getRewardDialogs().setBlind(plugin.getConfigManager().getBoolean("aveugler-pendant-dialogues", true));
        // modèles des blocs BlockDisplayCreator montrés par les scènes : relus à leur prochaine apparition
        if (plugin.getSceneManager() != null) plugin.getSceneManager().forgetBdcModels();
        messageManager.sendMessage(sender, "reload_success");
        messageManager.sendMessage(sender, "reload_network_notice");
    }

    private void handleInfoCommand(CommandSender sender, String[] args) {
        if (!admin(sender, "info")) {
            messageManager.sendMessage(sender, "no_permission");
            return;
        }
        if (args.length < 2) {
            messageManager.sendMessage(sender, "command_usage_info");
            return;
        }
        Optional<Crate> crateOpt = crateManager.getCrate(args[1]);
        if (crateOpt.isEmpty()) {
            messageManager.sendMessage(sender, "crate_not_exist", MessageManager.ph("%crate_name%", args[1]));
            return;
        }
        Crate crate = crateOpt.get();
        messageManager.sendMessage(sender, "info_header", MessageManager.ph("%crate_id%", crate.getId(), "%crate_display_name%", crate.getDisplayName()));
        messageManager.sendRawMessage(sender, "info_block", MessageManager.ph("%block%", String.valueOf(crate.getBlockType())));
        messageManager.sendRawMessage(sender, "info_key", MessageManager.ph("%key%", String.valueOf(crate.getKeyConfig().getMaterial()),
            "%key_name%", String.valueOf(crate.getKeyConfig().getName())));
        messageManager.sendRawMessage(sender, "info_animation", MessageManager.ph("%animation%", String.valueOf(crate.getAnimationConfig().getType())));
        messageManager.sendRawMessage(sender, "info_rewards", MessageManager.ph("%count%", String.valueOf(crate.getRewards().size()),
            "%weight%", String.format(java.util.Locale.ROOT, "%.2f", crate.getTotalChanceWeight())));
        Map<String, Integer> perWorld = crateManager.placedBlocksByWorld(crate.getId());
        if (perWorld.isEmpty()) {
            messageManager.sendRawMessage(sender, "info_blocks_none", Collections.emptyMap());
        } else {
            int total = perWorld.values().stream().mapToInt(Integer::intValue).sum();
            messageManager.sendRawMessage(sender, "info_blocks", MessageManager.ph("%count%", String.valueOf(total),
                "%worlds%", perWorld.entrySet().stream().map(e -> e.getKey() + " " + e.getValue()).collect(Collectors.joining(", "))));
        }
    }

    @Nullable
    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, @NotNull String[] args) {
        List<String> allowed = allowedSubCommands(sender);
        List<String> completions = new ArrayList<>();
        List<String> suggestions = new ArrayList<>();
        String currentArg = args[args.length - 1].toLowerCase();

        if (args.length == 1) {
            suggestions.addAll(allowed);
        } else {
            String subCommand = args[0].toLowerCase();
            if (!allowed.contains(subCommand)) {
                return Collections.emptyList();
            }

            switch (subCommand) {
                case "preview":
                case "open":
                case "openall":
                    if (args.length == 2) { // <crateName>
                        crateManager.getAllCrates().stream().map(Crate::getId).forEach(suggestions::add);
                    } else if (args.length == 3) { // [player]
                        if (sender.hasPermission("shcrates.admin.previewothers") || sender.hasPermission("shcrates.admin.openothers") || sender.hasPermission("shcrates.admin")) {
                            Bukkit.getOnlinePlayers().stream().map(Player::getName).forEach(suggestions::add);
                        }
                    }
                    break;
                case "stats":
                    if (args.length == 2 && (sender.hasPermission("shcrates.admin.statsothers") || sender.hasPermission("shcrates.admin"))) {
                        Bukkit.getOnlinePlayers().stream().map(Player::getName).forEach(suggestions::add);
                    }
                    break;
                case "keys":
                    if (args.length == 2 && (sender.hasPermission("shcrates.admin.keysothers") || sender.hasPermission("shcrates.admin"))) {
                        Bukkit.getOnlinePlayers().stream().map(Player::getName).forEach(suggestions::add);
                    }
                    break;
                case "givekey":
                case "takekey":
                    if (args.length == 2) { // <player>
                        Bukkit.getOnlinePlayers().stream().map(Player::getName).forEach(suggestions::add);
                    } else if (args.length == 3) { // <crateName>
                        crateManager.getAllCrates().stream().map(Crate::getId).forEach(suggestions::add);
                    } else if (args.length == 4) { // <amount>
                        suggestions.addAll(List.of("1", "5", "10", "32", "64"));
                    } else if (args.length == 5 && args[0].equalsIgnoreCase("takekey")) { // [cote]
                        suggestions.add("cote");
                    }
                    break;
                case "giveall":
                    if (args.length == 2) { // <crateName>
                        crateManager.getAllCrates().stream().map(Crate::getId).forEach(suggestions::add);
                    } else if (args.length == 3) { // <amount>
                        suggestions.addAll(List.of("1", "5", "10"));
                    }
                    break;
                case "scene":
                    suggestions.addAll(SceneCommand.complete(plugin, args));
                    break;
                case "forceopen":
                    if (args.length == 2) { // <joueur>
                        Bukkit.getOnlinePlayers().stream().map(Player::getName).forEach(suggestions::add);
                    } else if (args.length == 3) { // <caisse>
                        crateManager.getAllCrates().stream().map(Crate::getId).forEach(suggestions::add);
                    } else if (args.length == 4) { // [nombre]
                        suggestions.addAll(List.of("1", "2", "3"));
                    }
                    break;
                case "setblock":
                case "info":
                    if (args.length == 2) { // <crateName>
                        crateManager.getAllCrates().stream().map(Crate::getId).forEach(suggestions::add);
                    }
                    break;
                default:
                    break;
            }
        }
        StringUtil.copyPartialMatches(currentArg, suggestions, completions);
        Collections.sort(completions);
        return completions;
    }
}
