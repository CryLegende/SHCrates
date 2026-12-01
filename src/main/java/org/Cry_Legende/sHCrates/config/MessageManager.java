package org.Cry_Legende.sHCrates.config;

import org.Cry_Legende.sHCrates.FichierConfig;
import org.Cry_Legende.sHCrates.SHCrates;
import org.Cry_Legende.sHCrates.utils.ChatUtils;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;
import java.util.stream.Collectors;

public class MessageManager {

    private final SHCrates plugin;
    private File messagesFile;
    private FileConfiguration messagesConfig;

    private String prefix;

    public MessageManager(SHCrates plugin) {
        this.plugin = plugin;
        setup();
    }

    private void setup() {
        messagesFile = new File(plugin.getDataFolder(), "messages.yml");
        messagesConfig = new YamlConfiguration();
    }

    public void loadMessages() {
        YamlConfiguration yaml;
        try {
            yaml = parse();
        } catch (IOException | InvalidConfigurationException e) {
            plugin.getLogger().log(Level.SEVERE, "Cannot load messages.yml, the texts of the jar apply", e);
            yaml = new YamlConfiguration();
            yaml.setDefaults(jarMessages());
        }
        apply(yaml);
    }

    private YamlConfiguration jarMessages() {
        try (InputStream in = plugin.getResource("messages.yml")) {
            return in == null ? new YamlConfiguration()
                : YamlConfiguration.loadConfiguration(new InputStreamReader(in, StandardCharsets.UTF_8));
        } catch (IOException e) {
            plugin.getLogger().log(Level.WARNING, "messages.yml du jar illisible : " + e.getMessage());
            return new YamlConfiguration();
        }
    }

    /**
     * Lit messages.yml sans rien appliquer : créé depuis le jar s'il manque, complété des messages nouveaux du jar, et
     * le texte du jar pour toute clé encore absente.
     */
    public YamlConfiguration parse() throws IOException, InvalidConfigurationException {
        if (messagesFile == null) {
            messagesFile = new File(plugin.getDataFolder(), "messages.yml");
        }
        try {
            return FichierConfig.charger(plugin, "messages.yml");
        } catch (InvalidConfigurationException e) {
            // l'erreur de syntaxe telle quelle : le message de /shcrates reload nomme déjà le fichier
            throw e.getCause() instanceof InvalidConfigurationException cause ? cause : e;
        }
    }

    /** Remplace les messages par ceux d'une lecture réussie. */
    public void apply(YamlConfiguration yaml) {
        messagesConfig = yaml;
        String configured = messagesConfig.getString("prefix");
        prefix = configured != null ? configured : "&f&l« &d&lSH &f&l» &f";
    }

    /** Texte d'un message : celui du serveur, sinon celui du jar, sinon une ligne qui signale la clé manquante. */
    private String text(String key) {
        String message = messagesConfig.getString(key);
        return message != null ? message : "&cMessage not found: " + key;
    }

    public String getMessage(String key) {
        String message = text(key);
        if (message.isEmpty()) return ""; // Allow disabling messages by setting them to ""
        return ChatUtils.colorize(prefix + message);
    }

    public String getRawMessage(String key) {
        String message = text(key);
        if (message.isEmpty()) return "";
        return ChatUtils.colorize(message); // No prefix
    }

    public String getPrefixedMessage(String key, Map<String, String> placeholders) {
        String message = text(key);
        if (message.isEmpty()) return "";

        for (Map.Entry<String, String> entry : placeholders.entrySet()) {
            message = message.replace(entry.getKey(), entry.getValue());
        }
        return ChatUtils.colorize(prefix + message);
    }

    public String getRawPrefixedMessage(String key, Map<String, String> placeholders) {
        String message = text(key);
        if (message.isEmpty()) return "";

        for (Map.Entry<String, String> entry : placeholders.entrySet()) {
            message = message.replace(entry.getKey(), entry.getValue());
        }
        return ChatUtils.colorize(message);
    }

    public List<String> getMessageList(String key, Map<String, String> placeholders) {
        List<String> messages = messagesConfig.getStringList(key);
        if (messages.isEmpty()) return List.of(ChatUtils.colorize(prefix + "&cMessage list not found: " + key));

        return messages.stream()
            .map(line -> {
                String tempLine = line;
                for (Map.Entry<String, String> entry : placeholders.entrySet()) {
                    tempLine = tempLine.replace(entry.getKey(), entry.getValue());
                }
                return ChatUtils.colorize(tempLine); // Prefix is often part of the list lines themselves
            })
            .collect(Collectors.toList());
    }

    public void sendMessage(CommandSender sender, String key) {
        String message = getMessage(key);
        if (!message.isEmpty()) {
            sender.sendMessage(message);
        }
    }

    public void sendMessage(CommandSender sender, String key, Map<String, String> placeholders) {
        String message = getPrefixedMessage(key, placeholders);
        if (!message.isEmpty()) {
            sender.sendMessage(message);
        }
    }

    public void sendRawMessage(CommandSender sender, String key, Map<String, String> placeholders) {
        String message = getRawPrefixedMessage(key, placeholders);
        if (!message.isEmpty()) {
            sender.sendMessage(message);
        }
    }

    // Helper pour créer rapidement une map de placeholders
    public static Map<String, String> ph(String... keyValuePairs) {
        if (keyValuePairs.length % 2 != 0) {
            throw new IllegalArgumentException("Must provide an even number of arguments for key-value pairs.");
        }
        Map<String, String> placeholders = new HashMap<>();
        for (int i = 0; i < keyValuePairs.length; i += 2) {
            placeholders.put(keyValuePairs[i], keyValuePairs[i + 1]);
        }
        // Nom de la caisse sans ses couleurs, pour un titre qui impose la sienne (listes de récompenses)
        String nom = placeholders.get("%crate_display_name%");
        if (nom != null && !placeholders.containsKey("%crate_plain_name%")) {
            placeholders.put("%crate_plain_name%", org.bukkit.ChatColor.stripColor(ChatUtils.colorize(nom)));
        }
        return placeholders;
    }
}
