package org.Cry_Legende.sHCrates.scenes;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.Cry_Legende.sHCrates.config.MessageManager;
import org.Cry_Legende.sHCrates.crates.Crate;
import org.Cry_Legende.sHCrates.crates.Reward;
import org.Cry_Legende.sHCrates.crates.Tier;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Boîte de 3 décorations, « le carton » (une seule scène pour tous les tirages de l'ouverture, option Tirages) :
 * <ol>
 *   <li>un carton tombe devant le joueur, s'écrase, rebondit (ses rabats, plus légers, se soulèvent sous le choc) ;</li>
 *   <li>il gigote ; le joueur le frappe (clic gauche en le visant), ou il s'ouvre seul au bout de quelques secondes ;</li>
 *   <li>le scotch se décolle et s'envole, les rabats s'ouvrent, le papier de soie gonfle ; les lots sortent un par un, du plus courant au
 *   plus rare, le meilleur en dernier au milieu. Un lot est donné au moment où il sort : si c'est un bloc de
 *   BlockDisplayCreator (une décoration), son vrai modèle 3D sort du paquet en petit, sinon son objet ;</li>
 *   <li>ils tournent lentement, leur nom au-dessus (pour le joueur seul), puis filent vers lui un par un ; le paquet vide
 *   s'écrase et disparaît.</li>
 * </ol>
 * Le carton vient de Blockbench ({@code scenes/boite_decoration.yml}, voir {@link SceneModel}) ; jusqu'à 1.5.0 c'était un
 * paquet cadeau (Cry 29/11 : un carton qui s'ouvre se comprend mieux). Rien n'est lié à une
 * liste de lots : la scène regarde ce que la récompense a réellement donné (inventaire, ou objet tombé au sol s'il est
 * plein).
 */
final class PaquetScene extends Scene {

    static final String MODEL = "boite_decoration";
    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.legacySection();
    /** Le carton est vu un peu de trois quarts : deux faces, le scotch et l'étiquette visibles. */
    private static final float YAW = 18f;
    /** Centre du carton fermé et haut de ses parois (blocs, échelle 1). */
    private static final double BODY = 0.45;
    private static final double TOP = 0.8;
    private static final int FALL = 20;
    private static final int OPEN = 24;
    /** Après le coup : le couvercle est parti quand le premier lot sort ; écart entre deux lots. */
    private static final int FIRST_POP = 12;
    private static final int POP_GAP = 13;
    private static final int POP_GAP_FAST = 5;
    /** Un lot posé dans le même tick que son entité arrive en retard chez le client : il attend avant de bouger. */
    private static final int SPAWN_WAIT = SETTLE;
    private static final int RISE_A = 6;
    private static final int RISE_B = 6;
    private static final int SPIN_EVERY = 30;
    private static final int HOLD = 50;
    private static final int COLLECT_GAP = 5;
    private static final int LIFT = 3;
    private static final int FLIGHT = 7;
    private static final int END = 12;
    /** Places des lots : de côté un peu plus bas, le meilleur au milieu, plus haut et plus près du joueur. */
    private static final double SIDE_X = 0.95;
    private static final double SIDE_Y = 1.25;
    private static final double SIDE_Z = 0.12;
    private static final double BEST_Y = 1.55;
    private static final double BEST_Z = 0.32;
    /** Brins de papier à l'ouverture : kraft, scotch violet, étoile dorée, papier de soie. */
    private static final Color[] CONFETTI = {Color.fromRGB(0xC99A5C), Color.fromRGB(0x7A3FC0), Color.fromRGB(0xFFD24A), Color.fromRGB(0xFBF7EF)};
    /** Les rabats s'ouvrent ce nombre de ticks après le coup (le scotch part d'abord). */
    private static final int FLAPS = 3;

    /** Un lot de la scène : ce qu'il a donné, son modèle, sa place, ses entités. */
    private static final class Lot {
        final Reward reward;
        final int index;
        double x;
        double y;
        double z;
        BdcModels.Model model;
        final List<Display> parts = new ArrayList<>();
        TextDisplay name;
        float k;
        float spin;
        int popAt = -1;
        int settleAt = -1;
        int risenAt = -1;
        int leaveAt = -1;
        boolean prepared;
        boolean popped;
        boolean collected;

        Lot(Reward reward, int index) {
            this.reward = reward;
            this.index = index;
        }
    }

    private final List<Lot> lots = new ArrayList<>();
    private final SceneListener follow;
    private final NamespacedKey bdcKey;
    private SceneModel.Instance model;
    private TextDisplay label;
    private int readyAt;
    private int openAt = -1;
    private int lastRisenAt = -1;
    private int collectAt = -1;
    private int endAt = Integer.MAX_VALUE;
    private boolean fast;
    /** Accroupi pendant la chute : le paquet s'ouvre dès qu'il est posé. */
    private boolean openWhenReady;

    /** Ticks d'attente du coup avant que le carton s'ouvre seul (scenes.paquet.attente-ticks), lu à la création de la scène. */
    private final int waitTicks;

    PaquetScene(SceneManager manager, Player owner, Crate crate, List<Reward> rewards, Placement place, boolean test, SceneListener listener) {
        super(manager, owner, crate, best(manager, rewards), place, SceneKind.PAQUET, test, listener);
        this.waitTicks = manager.settings().paquetWait();
        this.follow = listener;
        for (int i = 0; i < rewards.size(); i++) lots.add(new Lot(rewards.get(i), i));
        this.bdcKey = NamespacedKey.fromString(manager.settings().bdcKey());
        placeLots();
    }

    private static Reward best(SceneManager manager, List<Reward> rewards) {
        return rewards.stream().max(Comparator.comparingInt(r -> manager.plugin().getAnimationManager().tierRank(r))).orElse(null);
    }

    /** Places : de chaque côté d'abord, en alternant, le dernier (le meilleur) au milieu. */
    private void placeLots() {
        int n = lots.size();
        for (int i = 0; i < n; i++) {
            Lot l = lots.get(i);
            int fromEnd = n - 1 - i;
            if (fromEnd == 0) {
                l.x = 0;
                l.y = BEST_Y;
                l.z = BEST_Z;
            } else {
                int rank = (fromEnd + 1) / 2;
                double side = fromEnd % 2 == 1 ? -1 : 1;
                l.x = side * SIDE_X * Math.min(1.6, 0.75 + 0.25 * rank);
                l.y = SIDE_Y - 0.08 * (rank - 1);
                l.z = SIDE_Z - 0.1 * (rank - 1);
            }
        }
    }

    // ------------------------------------------------------------------ déroulé

    @Override
    protected void onStart() {
        Quaternionf orient = facing().rotateY((float) Math.toRadians(YAW));
        // posé minuscule : la chute lui donne sa taille dès sa première image, sans montrer le carton au sol avant
        model = new SceneModel.Instance(this, SceneModel.get(plugin, MODEL), at(0, 0, 0), orient, 0.02f, Audience.ALL);
        String labelText = plugin.getMessageManager().getRawPrefixedMessage("scene_spectator_label",
            MessageManager.ph("%player_name%", owner.getName(), "%crate_display_name%", crate.getDisplayName()));
        if (!labelText.isEmpty()) {
            label = spawn(at(0, 2.6, 0), TextDisplay.class, Audience.SPECTATORS, td -> {
                td.text(LEGACY.deserialize(labelText));
                td.setBillboard(Display.Billboard.CENTER);
                td.setShadowed(true);
                td.setBackgroundColor(Color.fromARGB(0, 0, 0, 0));
                td.setTransformation(itemTf(new Vector3f(), new Quaternionf(), 0.001f));
            });
        }
        addLight(at(0, 1.2, 0));
        readyAt = SETTLE + FALL;
    }

    @Override
    protected void onTick(int t) {
        if (model != null) model.tick(t);

        // 1. arrivée : le carton tombe (chute = sa première image), s'écrase, ses rabats retombent juste après
        if (t == SETTLE) {
            model.rescale((float) s);
            model.play("chute", t);
            sound("paquet-arrivee", "block.note_block.chime", 0.7f, 1.0f, 0.3f);
            if (label != null) move(label, itemTf(new Vector3f(), new Quaternionf(), (float) (0.7 * s)), 6);
        }
        if (t == SETTLE + 7) {
            sound("paquet-impact", "block.wool.place", 1f, 0.7f, 0.5f);
            particle(false, Particle.POOF, at(0, 0.05, 0), 4, 0.35 * s, 0.01, null);
        }
        if (t == SETTLE + 9) sound("paquet-couvercle-pose", "block.wool.place", 0.6f, 1.25f, 0f);
        if (openAt < 0 && t >= readyAt) {
            if (t == readyAt) {
                if (openWhenReady) {
                    open(t);
                    return;
                }
                model.play("attente", t);
            }
            if ((t - readyAt) % 20 == 0) hint();
            if (t >= readyAt + waitTicks) open(t);
        }

        // 2. ouverture : les lots se préparent (donnés, modèle lu, posé minuscule) puis sortent un par un
        if (openAt >= 0 && t == openAt + FLAPS) sound("paquet-rabats", "item.armor.equip_leather", 1f, 0.8f, 0.3f);
        if (openAt >= 0) {
            // ouvert, le carton garde la dernière pose de l'ouverture : rien à envoyer pendant que les lots sortent
            for (Lot l : lots) {
                if (!l.prepared && l.popAt >= 0 && t >= l.popAt - SPAWN_WAIT) prepare(l);
                if (l.prepared && !l.popped && t >= l.popAt) pop(l, t);
                if (l.popped && l.settleAt == t) settle(l);
                if (l.popped && l.risenAt == t) risen(l);
            }
            if (lastRisenAt < 0 && !lots.isEmpty() && lots.stream().allMatch(l -> l.popped)) {
                lastRisenAt = lots.stream().mapToInt(l -> l.risenAt).max().orElse(t);
            }
            if (collectAt < 0) {
                for (Lot l : lots) {
                    if (l.risenAt >= 0 && t > l.risenAt && (t - l.risenAt) % SPIN_EVERY == 0) spin(l);
                }
                if (lastRisenAt >= 0 && t >= lastRisenAt + (fast ? 4 : HOLD)) startCollect(t);
            }
        }

        // 3. les lots rejoignent le joueur, le carton vide se replie et disparaît
        if (collectAt >= 0) collectTick(t);
        if (t >= endAt) {
            ending();
            finish();
        }
    }

    @Override
    public void skip() {
        if (openAt < 0) {
            fast = true;
            if (t >= readyAt) open(t);
            else openWhenReady = true;
        } else if (collectAt < 0) {
            fast = true;
            // les lots pas encore sortis sortent tout de suite (le temps que leur entité arrive chez le client)
            int at = t + SPAWN_WAIT;
            for (Lot l : lots) {
                if (!l.popped && (l.popAt < 0 || l.popAt > at)) {
                    l.popAt = at;
                    at += 2;
                }
            }
            if (lastRisenAt >= 0 && lots.stream().allMatch(l -> l.risenAt >= 0 && l.risenAt <= t)) startCollect(t);
        }
    }

    @Override
    public void onOwnerSwing() {
        if (openAt >= 0 || openWhenReady || t < SETTLE || model == null) return;
        Location eye = owner.getEyeLocation();
        Vector dir = eye.getDirection();
        Vector to = at(0, BODY, 0).toVector().subtract(eye.toVector());
        double along = to.dot(dir);
        if (along < 0.5 || along > 7.5) return;
        double off = to.clone().subtract(dir.clone().multiply(along)).length();
        if (off > 0.85 * s) return;
        sound("paquet-coup", "entity.player.attack.weak", 1f, 1.2f, 0.4f);
        // frappé pendant la chute : il s'ouvre dès qu'il est posé
        if (t < readyAt) openWhenReady = true;
        else open(t);
    }

    @Override
    public Location focus() {
        return at(0, 1.0, 0.3);
    }

    // ------------------------------------------------------------------ étapes

    private void hint() {
        String text = plugin.getMessageManager().getRawPrefixedMessage("scene_paquet_hint", MessageManager.ph());
        if (!text.isEmpty()) owner.sendActionBar(LEGACY.deserialize(text));
    }

    private void open(int t) {
        if (openAt >= 0) return;
        openAt = t;
        model.play("ouverture", t);
        owner.sendActionBar(Component.empty());
        sound("paquet-ruban", "entity.leash_knot.break", 1f, 1.1f, 0.5f);
        sound("paquet-froissement", "item.bundle.drop_contents", 0.8f, 1.2f, 0.3f);
        Location top = at(0, TOP + 0.3, 0);
        for (Color c : CONFETTI) particle(false, Particle.DUST, top, 5, 0.3 * s, 0, dust(c, 1.1f));
        particle(false, Particle.POOF, top, 2, 0.2 * s, 0.01, null);
        int at = t + (fast ? SPAWN_WAIT + 2 : FIRST_POP);
        for (Lot l : lots) {
            l.popAt = at;
            at += fast ? POP_GAP_FAST : POP_GAP;
        }
        if (lots.isEmpty()) endAt = t + OPEN + 10;
    }

    /**
     * Le lot est donné (sa récompense joue ses commandes), ce qu'il a donné est lu, puis son modèle est posé minuscule au
     * fond du paquet : il en sortira quelques ticks plus tard.
     */
    private void prepare(Lot l) {
        l.prepared = true;
        ItemStack given = give(l);
        Location slot = slot(l);
        String id = given == null ? null : bdcId(given);
        BdcModels.Model m = null;
        if (id != null && BdcModels.available()) {
            try {
                m = BdcModels.get(plugin, id, slot);
            } catch (RuntimeException | LinkageError e) {
                plugin.getLogger().warning("Modèle du bloc " + id + " illisible pour la scène : " + e);
            }
        }
        l.model = m;
        Vector3f inside = boxShift(l, TOP - 0.25);
        if (m != null) {
            // même hauteur pour toutes (réglage « taille », en blocs) : un pouf est grandi, un cerf réduit, jamais
            // au-delà de la taille réelle
            float target = (float) manager.settings().bdcSize();
            l.k = (float) (Math.max(0.3f, Math.min(1f, target / m.height())) * s);
            Quaternionf yaw = yawOf(l, -70);
            for (BdcModels.Part p : m.parts()) {
                Transformation tf = BdcModels.place(p, m, yaw, l.k * 0.06f, inside);
                if (p.item() != null) {
                    l.parts.add(spawn(slot, ItemDisplay.class, Audience.ALL, d -> {
                        d.setItemStack(p.item());
                        d.setItemDisplayTransform(p.itemTransform());
                        d.setTransformation(tf);
                        d.setBillboard(p.billboard());
                        d.setViewRange(1.5f);
                        if (p.brightness() != null) d.setBrightness(p.brightness());
                    }));
                } else {
                    l.parts.add(spawn(slot, BlockDisplay.class, Audience.ALL, d -> {
                        d.setBlock(p.block());
                        d.setTransformation(tf);
                        d.setBillboard(p.billboard());
                        if (p.brightness() != null) d.setBrightness(p.brightness());
                    }));
                }
            }
        } else {
            // pas un bloc BlockDisplayCreator (ou rien de lisible) : l'objet donné, sinon celui du lot
            ItemStack shown = given != null ? given.clone() : l.reward.getDisplayItemStack().clone();
            shown.setAmount(1);
            l.k = (float) (0.62 * s);
            Quaternionf yaw = yawOf(l, -70);
            l.parts.add(spawn(slot, ItemDisplay.class, Audience.ALL, d -> {
                d.setItemStack(shown);
                d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.FIXED);
                d.setTransformation(itemTf(new Vector3f(inside).add(0, 0.3f * l.k, 0), yaw, l.k * 0.06f));
            }));
        }
        Component name = nameOf(given, l.reward);
        double top = (m != null ? m.height() * l.k : 0.62 * s) + 0.22 * s;
        l.name = spawn(slot.clone().add(0, top, 0), TextDisplay.class, Audience.OWNER, td -> {
            td.text(name);
            td.setBillboard(Display.Billboard.CENTER);
            td.setShadowed(true);
            td.setBackgroundColor(Color.fromARGB(110, 0, 0, 0));
            td.setTransformation(itemTf(new Vector3f(), new Quaternionf(), 0.001f));
        });
    }

    /** Joue la récompense du lot et rend ce qu'elle a donné (nouvel objet de l'inventaire, ou posé sur le joueur). */
    private ItemStack give(Lot l) {
        ItemStack[] before = copy(owner.getInventory().getContents());
        manager.beginCapture(owner);
        try {
            if (follow instanceof MultiSceneListener multi) multi.onCollectNow(this, l.index);
            else reveal();
        } finally {
            List<ItemStack> dropped = manager.endCapture();
            ItemStack[] after = owner.getInventory().getContents();
            ItemStack found = null;
            for (int i = 0; i < after.length; i++) {
                ItemStack a = after[i];
                if (a == null || a.getType().isAir()) continue;
                ItemStack b = i < before.length ? before[i] : null;
                boolean added = b == null || b.getType().isAir() || !b.isSimilar(a) || a.getAmount() > b.getAmount();
                if (!added) continue;
                if (bdcId(a) != null) return a.clone();
                if (found == null) found = a;
            }
            for (ItemStack d : dropped) {
                if (bdcId(d) != null) return d.clone();
                if (found == null) found = d;
            }
            if (found != null) return found.clone();
        }
        return null;
    }

    private void pop(Lot l, int t) {
        l.popped = true;
        Tier tr = plugin.getAnimationManager().tierOf(l.reward);
        Vector3f over = new Vector3f(0, (float) (0.16 * s), 0);
        // jaillit en grandissant un peu trop, puis se pose à sa place : un départ vif, une fin douce
        for (int i = 0; i < l.parts.size(); i++) {
            Display d = l.parts.get(i);
            move(d, partTf(l, i, yawOf(l, -20), l.k * 1.12f, new Vector3f(boxShift(l, TOP)).mul(0.12f).add(over)), RISE_A);
        }
        l.settleAt = t + RISE_A;
        l.risenAt = t + RISE_A + RISE_B;
        float pitch = (float) Math.min(2.0, 1.0 + l.index * 0.13);
        sound("paquet-lot", "block.note_block.chime", 0.9f, pitch, 0.4f);
        Color c = colorOf(tr);
        Location top = at(0, TOP + 0.1, 0);
        particle(false, Particle.DUST, top, 8, 0.18 * s, 0, dust(c, 1.0f));
        if (tr != null && tr.rank() >= 2) particle(false, Particle.FIREWORK, slot(l).add(0, 0.3 * s, 0), 6 + 6 * (tr.rank() - 2), 0.25 * s, 0.05, null);
        if (tr != null && tr.rank() >= 3) sound("paquet-rare", "entity.player.levelup", 0.5f, 1.4f, 0.2f);
    }

    /** Seconde moitié du jaillissement : il redescend à sa place, à sa taille. */
    private void settle(Lot l) {
        Quaternionf yaw = yawOf(l, 0);
        for (int i = 0; i < l.parts.size(); i++) move(l.parts.get(i), partTf(l, i, yaw, l.k, new Vector3f()), RISE_B);
    }

    private void risen(Lot l) {
        // le nom apparaît en grandissant
        if (l.name != null) move(l.name, itemTf(new Vector3f(), new Quaternionf(), (float) (0.62 * s)), 4);
        Tier tr = plugin.getAnimationManager().tierOf(l.reward);
        if (tr != null && tr.rank() >= 3) {
            Location at = slot(l).add(0, 0.2 * s, 0);
            particle(false, Particle.END_ROD, at, 10, 0.3 * s, 0.03, null);
            particle(false, Particle.DUST, at, 10, 0.35 * s, 0, dust(colorOf(tr), 1.2f));
        }
    }

    /** Un quart de tour, glissé sur {@link #SPIN_EVERY} ticks : le lot tourne doucement sur lui-même. */
    private void spin(Lot l) {
        l.spin += 90f;
        Quaternionf yaw = yawOf(l, l.spin);
        for (int i = 0; i < l.parts.size(); i++) move(l.parts.get(i), partTf(l, i, yaw, l.k, new Vector3f()), SPIN_EVERY);
    }

    private void startCollect(int t) {
        if (collectAt >= 0) return;
        collectAt = t;
        int at = t;
        for (Lot l : lots) {
            l.leaveAt = at;
            at += COLLECT_GAP;
        }
        endAt = at - COLLECT_GAP + LIFT + FLIGHT + END + 4;
    }

    private void collectTick(int t) {
        for (Lot l : lots) {
            if (l.collected || l.leaveAt < 0) continue;
            Quaternionf yaw = yawOf(l, l.spin);
            if (t == l.leaveAt) {
                // élan : il se soulève un peu en grossissant, puis part
                for (int i = 0; i < l.parts.size(); i++) {
                    move(l.parts.get(i), partTf(l, i, yaw, l.k * 1.08f, new Vector3f(0, (float) (0.12 * s), 0)), LIFT);
                }
                if (l.name != null) move(l.name, itemTf(new Vector3f(), new Quaternionf(), 0.001f), 3);
            }
            if (t == l.leaveAt + LIFT) {
                Location from = slot(l);
                Location to = owner.getLocation().add(0, 1.0, 0);
                Vector3f delta = new Vector3f((float) (to.getX() - from.getX()), (float) (to.getY() - from.getY()), (float) (to.getZ() - from.getZ()));
                for (int i = 0; i < l.parts.size(); i++) move(l.parts.get(i), partTf(l, i, yaw, l.k * 0.15f, delta), FLIGHT);
                sound("paquet-envol", "entity.breeze.jump", 0.35f, 1.6f, 0f);
            }
            if (t == l.leaveAt + LIFT + FLIGHT) {
                l.collected = true;
                for (Display d : l.parts) remove(d);
                l.parts.clear();
                remove(l.name);
                sound("paquet-ramasse", "entity.item.pickup", 0.9f, (float) Math.min(2.0, 0.9 + l.index * 0.1), 0f);
            }
        }
        if (lots.stream().allMatch(l -> l.collected) && model != null && !model.isPlaying("fin") && t < endAt - 4) {
            model.play("fin", t);
            sound("paquet-fin", "block.wool.break", 0.7f, 1.3f, 0.2f);
            particle(false, Particle.POOF, at(0, 0.4, 0), 6, 0.3 * s, 0.02, null);
            if (label != null) move(label, itemTf(new Vector3f(), new Quaternionf(), 0.001f), 6);
            endAt = Math.min(endAt, t + END + 2);
        }
    }

    private void ending() {
        if (model != null) model.remove();
        model = null;
    }

    // ------------------------------------------------------------------ outils

    private Location slot(Lot l) {
        return at(l.x, l.y, l.z);
    }

    /** Vecteur (monde, échelle de la scène) de la place du lot vers le haut du paquet, à la hauteur {@code y}. */
    private Vector3f boxShift(Lot l, double y) {
        return offset(-l.x, y - l.y, -l.z);
    }

    /** Rotation du lot : face au joueur, tournée de {@code degrees} autour de son axe vertical. */
    private Quaternionf yawOf(Lot l, float degrees) {
        return facing().rotateY((float) Math.toRadians(degrees));
    }

    /** Transformation de la pièce {@code i} du lot (modèle 3D, ou objet seul), décalée de {@code shift}. */
    private Transformation partTf(Lot l, int i, Quaternionf yaw, float k, Vector3f shift) {
        if (l.model != null) return BdcModels.place(l.model.parts().get(i), l.model, yaw, k, shift);
        return itemTf(new Vector3f(shift).add(0, 0.3f * k, 0), yaw, k);
    }

    private String bdcId(ItemStack item) {
        if (bdcKey == null || item == null || !item.hasItemMeta()) return null;
        return item.getItemMeta().getPersistentDataContainer().get(bdcKey, PersistentDataType.STRING);
    }

    private static Component nameOf(ItemStack given, Reward reward) {
        if (given != null && given.hasItemMeta()) {
            ItemMeta meta = given.getItemMeta();
            if (meta.hasDisplayName() && meta.displayName() != null) return meta.displayName();
        }
        return LEGACY.deserialize(reward.getDisplayName() == null ? "" : reward.getDisplayName());
    }

    private static ItemStack[] copy(ItemStack[] items) {
        ItemStack[] out = new ItemStack[items.length];
        for (int i = 0; i < items.length; i++) out[i] = items[i] == null ? null : items[i].clone();
        return out;
    }
}
