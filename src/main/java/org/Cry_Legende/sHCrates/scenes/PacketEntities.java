package org.Cry_Legende.sHCrates.scenes;

import org.bukkit.Location;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.UUID;
import java.util.logging.Logger;

/**
 * Entités de scène que seuls les clients connaissent. L'entité est créée par le serveur ({@code World#createEntity}) mais
 * jamais ajoutée au monde : la scène la règle avec l'API Bukkit comme une vraie (transformation, interpolation, objet,
 * texte…), puis {@link Scene} l'envoie par paquets construits avec les données du serveur lui-même, les mêmes que celles
 * du suivi des entités. Le serveur n'a rien à faire vivre, suivre ni sauvegarder, et rien ne reste après un arrêt.
 * <p>
 * Seules les entités d'affichage (objet, bloc, texte) passent par là ; le reflet du Miroir (Mannequin) reste une vraie
 * entité. Les classes du serveur (noms Mojang, Paper 26.3) sont lues par réflexion : si l'une manque, {@link #load} rend
 * null et les scènes reprennent de vraies entités.
 */
final class PacketEntities {

    private final Method handle;
    private final Method id;
    private final Method uuid;
    private final Method type;
    private final Method data;
    private final Method packDirty;
    private final Method nonDefault;
    private final Method snapTo;
    private final Method positionSync;
    private final Constructor<?> add;
    private final Constructor<?> setData;
    private final Constructor<?> bundle;
    private final Constructor<?> remove;
    private final Object zero;
    private final Field connection;
    private final Method send;

    private PacketEntities() throws ReflectiveOperationException {
        Class<?> craftEntity = Class.forName("org.bukkit.craftbukkit.entity.CraftEntity");
        Class<?> nmsEntity = Class.forName("net.minecraft.world.entity.Entity");
        Class<?> entityData = Class.forName("net.minecraft.network.syncher.SynchedEntityData");
        Class<?> entityType = Class.forName("net.minecraft.world.entity.EntityType");
        Class<?> vec3 = Class.forName("net.minecraft.world.phys.Vec3");
        String game = "net.minecraft.network.protocol.game.";
        handle = craftEntity.getMethod("getHandle");
        id = nmsEntity.getMethod("getId");
        uuid = nmsEntity.getMethod("getUUID");
        type = nmsEntity.getMethod("getType");
        data = nmsEntity.getMethod("getEntityData");
        snapTo = nmsEntity.getMethod("snapTo", double.class, double.class, double.class, float.class, float.class);
        packDirty = entityData.getMethod("packDirty");
        nonDefault = entityData.getMethod("getNonDefaultValues");
        positionSync = Class.forName(game + "ClientboundEntityPositionSyncPacket").getMethod("of", nmsEntity);
        add = Class.forName(game + "ClientboundAddEntityPacket").getConstructor(int.class, UUID.class, double.class,
            double.class, double.class, float.class, float.class, entityType, int.class, vec3, double.class);
        setData = Class.forName(game + "ClientboundSetEntityDataPacket").getConstructor(int.class, List.class);
        bundle = Class.forName(game + "ClientboundBundlePacket").getConstructor(Iterable.class);
        remove = Class.forName(game + "ClientboundRemoveEntitiesPacket").getConstructor(int[].class);
        zero = vec3.getField("ZERO").get(null);
        connection = Class.forName("net.minecraft.server.level.ServerPlayer").getField("connection");
        send = connection.getType().getMethod("send", Class.forName("net.minecraft.network.protocol.Packet"));
    }

    /** Null si le serveur n'a pas les classes attendues (le message dit laquelle). */
    static PacketEntities load(Logger log) {
        try {
            return new PacketEntities();
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            log.warning("Scènes par paquets indisponibles sur ce serveur (" + e + ") : les scènes utilisent de vraies entités.");
            return null;
        }
    }

    /** Types envoyés par paquets ; les autres restent de vraies entités. */
    boolean handles(Class<? extends Entity> type) {
        return Display.class.isAssignableFrom(type);
    }

    /** Apparition à sa place actuelle avec toutes ses données, dans un seul envoi (aucune image sans elles). */
    Object spawn(Entity e) {
        try {
            Object nms = handle.invoke(e);
            Location at = e.getLocation();
            int n = (int) id.invoke(nms);
            Object addPacket = add.newInstance(n, uuid.invoke(nms), at.getX(), at.getY(), at.getZ(), at.getPitch(),
                at.getYaw(), type.invoke(nms), 0, zero, (double) at.getYaw());
            Object values = nonDefault.invoke(data.invoke(nms));
            return values == null ? addPacket : bundle.newInstance(List.of(addPacket, setData.newInstance(n, values)));
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException(ex);
        }
    }

    /** Données changées depuis le dernier appel (elles ne sont alors plus « à envoyer »), ou null. */
    Object changes(Entity e) {
        try {
            Object nms = handle.invoke(e);
            Object values = packDirty.invoke(data.invoke(nms));
            return values == null ? null : setData.newInstance((int) id.invoke(nms), values);
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException(ex);
        }
    }

    /** Place l'entité (côté serveur seulement : {@link #position} l'envoie). */
    void moveTo(Entity e, Location to) {
        try {
            snapTo.invoke(handle.invoke(e), to.getX(), to.getY(), to.getZ(), to.getYaw(), to.getPitch());
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException(ex);
        }
    }

    /** Position actuelle : le client y glisse en « teleport_duration » ticks, comme pour une vraie entité. */
    Object position(Entity e) {
        try {
            return positionSync.invoke(null, handle.invoke(e));
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException(ex);
        }
    }

    Object remove(int... ids) {
        try {
            return remove.newInstance((Object) ids);
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException(ex);
        }
    }

    void send(Player p, Object packet) {
        if (packet == null || !p.isOnline()) return;
        try {
            Object c = connection.get(handle.invoke(p));
            if (c != null) send.invoke(c, packet);
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
