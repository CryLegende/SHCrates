package org.Cry_Legende.sHCrates.scenes;

import me.general_breddok.blockdisplaycreator.BlockDisplayCreator;
import me.general_breddok.blockdisplaycreator.custom.block.AbstractCustomBlock;
import org.bukkit.Bukkit;
import org.bukkit.GameRules;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Transformation;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Modèle 3D d'un bloc de BlockDisplayCreator, pour qu'une scène le montre en petit : le bloc est posé une fois par son
 * propre code (API de BlockDisplayCreator), mille blocs au-dessus du monde, ses entités lues puis retirées dans le même
 * tick ; le résultat est gardé jusqu'au prochain /shcrates reload. Cette classe n'est chargée que si BlockDisplayCreator
 * est actif ({@link #available()}).
 */
final class BdcModels {

    /**
     * Une pièce du modèle : un objet (item) ou un bloc affiché, sa transformation et son décalage depuis le pied du
     * bloc, en blocs.
     */
    record Part(ItemStack item, ItemDisplay.ItemDisplayTransform itemTransform, BlockData block, Transformation tf, Vector3f offset,
                Display.Billboard billboard, Display.Brightness brightness) {
    }

    /**
     * @param parts   ses pièces
     * @param pivot   pied du modèle (centre en x et z, bas en y), dans le repère du bloc
     * @param height  hauteur dessinée, en blocs
     */
    record Model(List<Part> parts, Vector3f pivot, float height) {
    }

    private static final Map<String, Model> CACHE = new ConcurrentHashMap<>();
    /** Au-delà, le modèle n'est pas montré (la scène montre l'objet du lot) : un décor d'équipe, pas une décoration. */
    private static final int MAX_PARTS = 90;

    private BdcModels() {
    }

    static boolean available() {
        org.bukkit.plugin.Plugin bdc = Bukkit.getPluginManager().getPlugin("BlockDisplayCreator");
        return bdc != null && bdc.isEnabled();
    }

    static void clear() {
        CACHE.clear();
        index = null;
    }

    // ------------------------------------------------------------------ copie sur disque
    // Un modèle lu est aussi écrit dans plugins/SHCrates/modeles-bdc/<nom>.yml avec la taille et la date de son fichier
    // BlockDisplayCreator : après un redémarrage, il est repris de là sans reposer le bloc (rien n'est envoyé aux joueurs).
    // Un fichier de bloc modifié change sa signature : le modèle est relu.

    private static volatile Map<String, java.io.File> index;

    /** Signature du fichier du bloc (taille et date), null si BlockDisplayCreator ou le fichier est introuvable. */
    private static String signature(String name) {
        Map<String, java.io.File> files = index;
        if (files == null) {
            Map<String, java.io.File> built = new java.util.HashMap<>();
            org.bukkit.plugin.Plugin bdc = Bukkit.getPluginManager().getPlugin("BlockDisplayCreator");
            java.io.File root = bdc == null ? null : new java.io.File(bdc.getDataFolder(), "custom-blocks");
            if (root != null && root.isDirectory()) {
                try (java.util.stream.Stream<java.nio.file.Path> walk = java.nio.file.Files.walk(root.toPath())) {
                    walk.filter(java.nio.file.Files::isRegularFile).forEach(p -> {
                        String f = p.getFileName().toString();
                        int dot = f.lastIndexOf('.');
                        built.putIfAbsent(dot > 0 ? f.substring(0, dot) : f, p.toFile());
                    });
                } catch (java.io.IOException ignored) {
                    // pas de signature : le modèle sera lu
                }
            }
            index = files = built;
        }
        java.io.File f = files.get(name);
        return f == null || !f.isFile() ? null : f.length() + "-" + f.lastModified();
    }

    private static java.io.File copyFile(java.io.File dataFolder, String name) {
        return new java.io.File(new java.io.File(dataFolder, "modeles-bdc"), name.replaceAll("[^A-Za-z0-9_.-]", "_") + ".yml");
    }

    private static Model loadCopy(java.io.File file, String signature) {
        if (!file.isFile()) return null;
        org.bukkit.configuration.file.YamlConfiguration y = org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(file);
        if (!signature.equals(y.getString("signature"))) return null;
        List<Part> parts = new ArrayList<>();
        for (Map<?, ?> m : y.getMapList("pieces")) {
            List<?> t = (List<?>) m.get("t");
            List<?> o = (List<?>) m.get("decalage");
            float[] v = new float[14];
            for (int i = 0; i < 14; i++) v[i] = ((Number) t.get(i)).floatValue();
            Transformation tf = new Transformation(new Vector3f(v[0], v[1], v[2]), new Quaternionf(v[3], v[4], v[5], v[6]),
                new Vector3f(v[7], v[8], v[9]), new Quaternionf(v[10], v[11], v[12], v[13]));
            Vector3f offset = new Vector3f(((Number) o.get(0)).floatValue(), ((Number) o.get(1)).floatValue(), ((Number) o.get(2)).floatValue());
            Display.Billboard billboard = Display.Billboard.valueOf(String.valueOf(m.get("panneau")));
            Display.Brightness light = null;
            if (m.get("lumiere") instanceof List<?> l && l.size() == 2) {
                light = new Display.Brightness(((Number) l.get(0)).intValue(), ((Number) l.get(1)).intValue());
            }
            if (m.get("objet") != null) {
                ItemStack item = ItemStack.deserializeBytes(java.util.Base64.getDecoder().decode(String.valueOf(m.get("objet"))));
                ItemDisplay.ItemDisplayTransform how = ItemDisplay.ItemDisplayTransform.valueOf(String.valueOf(m.get("rendu")));
                parts.add(new Part(item, how, null, tf, offset, billboard, light));
            } else {
                parts.add(new Part(null, null, Bukkit.createBlockData(String.valueOf(m.get("bloc"))), tf, offset, billboard, light));
            }
        }
        List<?> pivot = y.getList("pivot");
        if (parts.isEmpty() || pivot == null) return null;
        return new Model(List.copyOf(parts), new Vector3f(((Number) pivot.get(0)).floatValue(), ((Number) pivot.get(1)).floatValue(),
            ((Number) pivot.get(2)).floatValue()), (float) y.getDouble("hauteur"));
    }

    private static void saveCopy(org.bukkit.plugin.Plugin plugin, java.io.File file, String signature, Model model) {
        org.bukkit.configuration.file.YamlConfiguration y = new org.bukkit.configuration.file.YamlConfiguration();
        y.set("signature", signature);
        y.set("pivot", List.of(model.pivot().x, model.pivot().y, model.pivot().z));
        y.set("hauteur", model.height());
        List<Map<String, Object>> parts = new ArrayList<>();
        for (Part p : model.parts()) {
            Map<String, Object> m = new java.util.LinkedHashMap<>();
            Transformation tf = p.tf();
            Vector3f t = tf.getTranslation(), sc = tf.getScale();
            Quaternionf l = tf.getLeftRotation(), r = tf.getRightRotation();
            m.put("t", List.of(t.x, t.y, t.z, l.x, l.y, l.z, l.w, sc.x, sc.y, sc.z, r.x, r.y, r.z, r.w));
            m.put("decalage", List.of(p.offset().x, p.offset().y, p.offset().z));
            m.put("panneau", p.billboard().name());
            if (p.brightness() != null) m.put("lumiere", List.of(p.brightness().getBlockLight(), p.brightness().getSkyLight()));
            if (p.item() != null) {
                m.put("objet", java.util.Base64.getEncoder().encodeToString(p.item().serializeAsBytes()));
                m.put("rendu", p.itemTransform().name());
            } else {
                m.put("bloc", p.block().getAsString());
            }
            parts.add(m);
        }
        y.set("pieces", parts);
        String text = y.saveToString();
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                file.getParentFile().mkdirs();
                java.nio.file.Files.writeString(file.toPath(), text, java.nio.charset.StandardCharsets.UTF_8);
            } catch (java.io.IOException e) {
                plugin.getLogger().warning("Copie du modèle " + file.getName() + " impossible : " + e.getMessage());
            }
        });
    }

    /**
     * Modèle du bloc {@code name} : en mémoire, sinon sa copie sur disque si son fichier n'a pas changé, sinon lu
     * au-dessus de {@code near} (puis copié). Null s'il n'existe pas ou s'il est trop gros.
     */
    static Model get(org.bukkit.plugin.Plugin plugin, String name, Location near) {
        Model cached = CACHE.get(name);
        if (cached != null) return cached.parts().isEmpty() ? null : cached;
        String signature = signature(name);
        java.io.File copy = copyFile(plugin.getDataFolder(), name);
        Model model = null;
        if (signature != null) {
            try {
                model = loadCopy(copy, signature);
            } catch (RuntimeException e) {
                plugin.getLogger().warning("Copie du modèle " + name + " illisible, il est relu : " + e.getMessage());
            }
        }
        if (model == null) {
            long start = System.nanoTime();
            model = read(name, near);
            long ms = (System.nanoTime() - start) / 1_000_000;
            if (ms >= 20) plugin.getLogger().warning("Modèle du bloc " + name + " lu pour les scènes en " + ms + " ms (une fois, puis gardé sur disque)");
            if (model != null && signature != null) saveCopy(plugin, copy, signature, model);
        }
        CACHE.put(name, model == null ? new Model(List.of(), new Vector3f(), 0) : model);
        return model;
    }

    private static Model read(String name, Location near) {
        AbstractCustomBlock definition = BlockDisplayCreator.getInstance().getCustomBlockService().getStorage().getAbstractCustomBlock(name);
        if (definition == null) return null;
        World world = near.getWorld();
        Location at = new Location(world, near.getBlockX() + 0.5, world.getMaxHeight() + 1000, near.getBlockZ() + 0.5);
        Boolean feedback = world.getGameRuleValue(GameRules.SEND_COMMAND_FEEDBACK);
        Boolean logged = world.getGameRuleValue(GameRules.LOG_ADMIN_COMMANDS);
        Interaction sender = world.spawn(at, Interaction.class, i -> {
            i.setPersistent(false);
            i.setVisibleByDefault(false);
        });
        Set<Entity> all = new LinkedHashSet<>();
        try {
            // pose silencieuse : ni retour de commande ni journal des opérateurs pour ces /summon
            world.setGameRule(GameRules.SEND_COMMAND_FEEDBACK, false);
            world.setGameRule(GameRules.LOG_ADMIN_COMMANDS, false);
            for (Display d : definition.spawnDisplay(at, sender, display -> true)) collect(d, all);
        } finally {
            world.setGameRule(GameRules.SEND_COMMAND_FEEDBACK, feedback == null || feedback);
            world.setGameRule(GameRules.LOG_ADMIN_COMMANDS, logged == null || logged);
            sender.remove();
        }
        List<Part> parts = new ArrayList<>();
        float[] lo = {Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE};
        float[] hi = {-Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE};
        try {
            for (Entity e : all) {
                if (!(e instanceof Display d)) continue;
                Location l = d.getLocation();
                Vector3f offset = new Vector3f((float) (l.getX() - at.getX()), (float) (l.getY() - at.getY()), (float) (l.getZ() - at.getZ()));
                Transformation tf = d.getTransformation();
                if (d instanceof ItemDisplay id) {
                    ItemStack item = id.getItemStack();
                    if (item == null || item.getType().isAir()) continue;
                    parts.add(new Part(item.clone(), id.getItemDisplayTransform(), null, tf, offset, d.getBillboard(), d.getBrightness()));
                    // une tête fait un demi-bloc, les autres objets un bloc, centrés sur l'entité
                    float h = item.getType() == Material.PLAYER_HEAD ? 0.25f : 0.5f;
                    bounds(tf, offset, -h, h, lo, hi);
                } else if (d instanceof BlockDisplay bd) {
                    BlockData block = bd.getBlock();
                    if (block.getMaterial().isAir()) continue;
                    parts.add(new Part(null, null, block.clone(), tf, offset, d.getBillboard(), d.getBrightness()));
                    bounds(tf, offset, 0f, 1f, lo, hi);
                }
            }
        } finally {
            for (Entity e : all) e.remove();
        }
        if (parts.isEmpty() || parts.size() > MAX_PARTS) return null;
        Vector3f pivot = new Vector3f((lo[0] + hi[0]) / 2f, lo[1], (lo[2] + hi[2]) / 2f);
        return new Model(List.copyOf(parts), pivot, Math.max(0.05f, hi[1] - lo[1]));
    }

    private static void collect(Entity e, Set<Entity> out) {
        if (!out.add(e)) return;
        for (Entity p : e.getPassengers()) collect(p, out);
    }

    /** Étend la boîte {@code lo}/{@code hi} aux coins du cube [a, b]³ de la pièce une fois transformé. */
    private static void bounds(Transformation tf, Vector3f offset, float a, float b, float[] lo, float[] hi) {
        Matrix4f m = new Matrix4f().translate(new Vector3f(offset).add(tf.getTranslation()))
            .rotate(new Quaternionf(tf.getLeftRotation())).scale(tf.getScale()).rotate(new Quaternionf(tf.getRightRotation()));
        Vector3f c = new Vector3f();
        for (int i = 0; i < 8; i++) {
            m.transformPosition((i & 1) == 0 ? a : b, (i & 2) == 0 ? a : b, (i & 4) == 0 ? a : b, c);
            lo[0] = Math.min(lo[0], c.x);
            lo[1] = Math.min(lo[1], c.y);
            lo[2] = Math.min(lo[2], c.z);
            hi[0] = Math.max(hi[0], c.x);
            hi[1] = Math.max(hi[1], c.y);
            hi[2] = Math.max(hi[2], c.z);
        }
    }

    /**
     * Transformation d'une pièce posée au point {@code slot} de la scène (l'entité y est), le modèle tourné de
     * {@code yaw} autour de son axe vertical, à l'échelle {@code k}, son pied sur le point, décalé de {@code shift}.
     */
    static Transformation place(Part p, Model m, Quaternionf yaw, float k, Vector3f shift) {
        Vector3f local = new Vector3f(p.offset()).add(p.tf().getTranslation()).sub(m.pivot()).mul(k);
        Vector3f t = new Quaternionf(yaw).transform(local).add(shift);
        return new Transformation(t, new Quaternionf(yaw).mul(p.tf().getLeftRotation()),
            new Vector3f(p.tf().getScale()).mul(k), new Quaternionf(p.tf().getRightRotation()));
    }
}
