package com.pride.ragdolls;

import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.SharedMonsterAttributes;
import net.minecraft.entity.ai.attributes.AttributeModifier;
import net.minecraft.entity.ai.attributes.IAttributeInstance;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import net.minecraftforge.common.config.Config;
import net.minecraftforge.common.config.ConfigManager;
import net.minecraftforge.event.entity.EntityJoinWorldEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.living.LivingEvent;
import net.minecraftforge.event.entity.living.LivingKnockBackEvent;
import net.minecraftforge.event.world.ExplosionEvent;
import net.minecraftforge.fml.client.event.ConfigChangedEvent;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;

import java.util.UUID;

/** Server side: decides knockback / explosion / fall / impulse ragdolls, tells clients, holds tumbling mobs still. */
public class ServerEvents {
    /** entity id -> ticks left (server); ids never repeat while a server runs */
    static final Int2IntOpenHashMap TIMERS = new Int2IntOpenHashMap();
    private static final Int2ObjectOpenHashMap<Airflow.Tracker> FANS = new Int2ObjectOpenHashMap<>();
    private static final UUID LIMP = UUID.fromString("6d3f1c52-9a8e-4b7e-a1f2-2a5c0e7b9d11");
    private static final AttributeModifier LIMP_MOD = new AttributeModifier(LIMP, "Pride Ragdolls: tumbling", -1.0, 2).setSaved(false);

    /** start (or extend) a ragdoll and tell everyone who can see it */
    public static void start(EntityLivingBase e, int ticks, byte kind, double vx, double vy, double vz) {
        if (e.world.isRemote || !RagdollConfig.allowed(e) || e.isRiding()) return;
        int id = e.getEntityId();
        TIMERS.put(id, Math.max(TIMERS.get(id), ticks + 10));
        limp(e, true);
        MsgRagdoll m = new MsgRagdoll(id, ticks, kind, vx, vy, vz);
        PrideRagdolls.NET.sendToAllTracking(m, e);
        if (e instanceof EntityPlayerMP && ((EntityPlayerMP) e).connection != null) PrideRagdolls.NET.sendTo(m, (EntityPlayerMP) e);
    }

    /** silent extend (both sides see the fan stream themselves, no packet needed) */
    static void sustain(EntityLivingBase e, int ticks) {
        if (!RagdollConfig.allowed(e) || e.isRiding()) return;
        int id = e.getEntityId();
        if (TIMERS.get(id) < ticks) TIMERS.put(id, ticks);
        limp(e, true);
    }

    /** a tumbling mob cannot walk: movement speed x0 (not saved, removed when it gets up) */
    private static void limp(EntityLivingBase e, boolean on) {
        if (!(e instanceof EntityLiving)) return;
        IAttributeInstance a = e.getEntityAttribute(SharedMonsterAttributes.MOVEMENT_SPEED);
        if (a == null) return;
        boolean has = a.getModifier(LIMP) != null;
        if (on && !has) a.applyModifier(LIMP_MOD);
        else if (!on && has) a.removeModifier(LIMP);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void knockback(LivingKnockBackEvent ev) {
        EntityLivingBase e = ev.getEntityLiving();
        if (ev.isCanceled() || e.world.isRemote || ev.getStrength() < RagdollConfig.knockbackThreshold) return;
        start(e, RagdollConfig.knockdownTicks + (int) (ev.getStrength() * 20), MsgRagdoll.KNOCK, 0, 0, 0);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void explosion(ExplosionEvent.Detonate ev) {
        if (ev.getWorld().isRemote || !RagdollConfig.explosions) return;
        Vec3d c = ev.getExplosion().getPosition();
        for (Entity e : ev.getAffectedEntities()) {
            if (!(e instanceof EntityLivingBase) || e.getDistanceSq(c.x, c.y, c.z) > 100) continue;
            start((EntityLivingBase) e, RagdollConfig.knockdownTicks + 30, MsgRagdoll.EXPLODE, 0, 0, 0);
        }
    }

    @SubscribeEvent
    public void living(LivingEvent.LivingUpdateEvent ev) {
        EntityLivingBase e = ev.getEntityLiving();
        if (e.world.isRemote || !RagdollConfig.enabled) return;
        int id = e.getEntityId();
        int t = TIMERS.isEmpty() ? 0 : TIMERS.get(id);
        if (t > 0) {
            if (e.fallDistance > 1.5F && !e.onGround) t = Math.max(t, 6);     // keep tumbling until it lands
            if (--t <= 0) { TIMERS.remove(id); limp(e, false); } else TIMERS.put(id, t);
            return;
        }
        if (e.isRiding() || e.isDead || e.getHealth() <= 0) return;
        if (RagdollConfig.fallThreshold > 0 && e.fallDistance >= RagdollConfig.fallThreshold && !e.isElytraFlying()
                && !(e instanceof EntityPlayer && ((EntityPlayer) e).capabilities.isFlying)) {
            start(e, 10, MsgRagdoll.FALL, 0, 0, 0);
            return;
        }
        // any sudden push (trains, vehicles, modded knockback): this tick's motion vs last tick's real move.
        // players move client side, so only mobs here; the owning client checks its own player.
        if (!(e instanceof EntityPlayer) && e.ticksExisted > 20) {
            double ix = e.motionX - (e.posX - e.prevPosX), iy = Math.max(0, e.motionY - (e.posY - e.prevPosY)), iz = e.motionZ - (e.posZ - e.prevPosZ);
            double th = RagdollConfig.impulseThreshold;
            if (ix * ix + iy * iy + iz * iz > th * th) start(e, RagdollConfig.knockdownTicks, MsgRagdoll.KNOCK, 0, 0, 0);
        }
    }

    @SubscribeEvent
    public void worldTick(TickEvent.WorldTickEvent ev) {
        if (ev.phase != TickEvent.Phase.END || ev.world.isRemote) return;
        World w = ev.world;
        int dim = w.provider.getDimension();
        Airflow.Tracker t = FANS.get(dim);
        if (t == null) FANS.put(dim, t = new Airflow.Tracker());
        Airflow.tick(w, t, (e, dx, dy, dz, push, strength) -> {
            if (e instanceof EntityPlayer || !RagdollConfig.allowed(e)) return;   // players: their own client pushes them
            sustain(e, 12);
            Airflow.boost(e, dx, dy, dz, push);
        });
    }

    @SubscribeEvent
    public void death(LivingDeathEvent ev) {
        if (!ev.getEntityLiving().world.isRemote) TIMERS.remove(ev.getEntityLiving().getEntityId());
    }

    @SubscribeEvent
    public void join(EntityJoinWorldEvent ev) {
        if (!ev.getWorld().isRemote && ev.getEntity() instanceof EntityLiving) limp((EntityLivingBase) ev.getEntity(), false);
    }

    @SubscribeEvent
    public void config(ConfigChangedEvent.OnConfigChangedEvent ev) {
        if (ev.getModID().equals(PrideRagdolls.MODID)) ConfigManager.sync(PrideRagdolls.MODID, Config.Type.INSTANCE);
    }
}
