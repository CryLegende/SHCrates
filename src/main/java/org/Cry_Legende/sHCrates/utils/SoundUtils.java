package org.Cry_Legende.sHCrates.utils;

import org.Cry_Legende.sHCrates.NomsJeu;
import org.bukkit.Sound;
import org.bukkit.entity.Player;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

public final class SoundUtils {

    // Les sons des animations sont relus à chaque cran : on garde la résolution en mémoire
    private static final Map<String, Optional<Sound>> CACHE = new ConcurrentHashMap<>();

    private SoundUtils() {
    }

    /**
     * Son lu en config : ancien nom (ENTITY_PLAYER_LEVELUP) ou clé (minecraft:entity.player.levelup).
     *
     * @return le son, ou null s'il est inconnu.
     */
    public static Sound sound(String raw) {
        if (raw == null || raw.isBlank()) return null;
        return CACHE.computeIfAbsent(raw, SoundUtils::resolve).orElse(null);
    }

    /**
     * Joue au joueur un son de la config : NOM, ou NOM;volume;hauteur (le NOM seul garde le volume et la hauteur par défaut).
     * Vide ou none : aucun son.
     */
    public static void play(Player player, String spec, float defaultVolume, float defaultPitch) {
        if (player == null || spec == null || spec.isBlank() || spec.trim().equalsIgnoreCase("none")) return;
        String[] parts = spec.split(";");
        Sound sound = sound(parts[0].trim());
        if (sound == null) return;
        float volume = defaultVolume;
        float pitch = defaultPitch;
        try {
            if (parts.length > 1) volume = Float.parseFloat(parts[1].trim());
            if (parts.length > 2) pitch = Float.parseFloat(parts[2].trim());
        } catch (NumberFormatException e) {
            return;
        }
        player.playSound(player.getLocation(), sound, volume, pitch);
    }

    private static Optional<Sound> resolve(String raw) {
        // Sans journal : un son inconnu ne joue rien, comme une option vide
        return Optional.ofNullable(NomsJeu.son(raw, null, null));
    }
}
