package com.pride.ragdolls.client;

import com.pride.ragdolls.Airflow;
import com.pride.ragdolls.MsgRagdoll;
import com.pride.ragdolls.MsgSelf;
import com.pride.ragdolls.PrideRagdolls;
import com.pride.ragdolls.RagdollConfig;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.RenderHelper;
import net.minecraft.client.renderer.entity.Render;
import net.minecraft.client.renderer.entity.RenderLivingBase;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraftforge.client.event.EntityViewRenderEvent;
import net.minecraftforge.client.event.InputUpdateEvent;
import net.minecraftforge.client.event.RenderHandEvent;
import net.minecraftforge.client.event.RenderLivingEvent;
import net.minecraftforge.client.event.RenderWorldLastEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.client.registry.ClientRegistry;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.input.Keyboard;

import java.util.ArrayList;

/** Client side: owns every ragdoll, ticks the physics, draws them in place of the entity, rides the head camera. */
public final class ClientRagdolls {
    static final Logger LOG = LogManager.getLogger("PrideRagdolls");
    private static final Int2ObjectOpenHashMap<Ragdoll> BY_ID = new Int2ObjectOpenHashMap<>();
    private static final ArrayList<Ragdoll> ALL = new ArrayList<>();
    private static final IntOpenHashSet FAILED = new IntOpenHashSet();
    private static final Airflow.Tracker FANS = new Airflow.Tracker();
    private static final double[] CAM_POS = new double[3], CAM_ROT = new double[9];
    private static final BlockPos.MutableBlockPos LIGHT_POS = new BlockPos.MutableBlockPos();
    private static KeyBinding key;
    private static World lastWorld;
    private static double lastDx, lastDy, lastDz;
    private static boolean warned;

    public static void init() {
        MinecraftForge.EVENT_BUS.register(new ClientRagdolls());
        key = new KeyBinding("key.prideragdolls.self", Keyboard.KEY_J, "key.categories.prideragdolls");
        ClientRegistry.registerKeyBinding(key);
        PrideRagdolls.clientHandler = m -> Minecraft.getMinecraft().addScheduledTask(() -> onPacket(m));
    }

    /** number of live ragdolls (debug / tests) */
    public static int count() { return ALL.size(); }

    // ------------------------------------------------------------------ lifecycle

    private static Ragdoll get(EntityLivingBase e, boolean create) {
        Ragdoll r = BY_ID.get(e.getEntityId());
        if (r != null && r.entity == e) return r;
        if (!create || FAILED.contains(e.getEntityId()) || !RagdollConfig.allowed(e) || e.isInvisible() || e.isRiding()) return null;
        Minecraft mc = Minecraft.getMinecraft();
        Entity view = mc.getRenderViewEntity();
        double cull = RagdollConfig.cullDistance;
        if (view != null && e.getDistanceSq(view) > cull * cull) return null;
        if (ALL.size() >= RagdollConfig.maxRagdolls && !evictOldestCorpse()) return null;
        Render<Entity> rr = mc.getRenderManager().getEntityRenderObject(e);
        if (!(rr instanceof RenderLivingBase)) { FAILED.add(e.getEntityId()); return null; }
        try {
            @SuppressWarnings("unchecked")
            RenderLivingBase<EntityLivingBase> rl = (RenderLivingBase<EntityLivingBase>) (Object) rr;
            r = Ragdoll.create(e, rl);
        } catch (Throwable t) {
            if (!warned) { warned = true; LOG.warn("Pride Ragdolls: could not build a ragdoll for {}", e, t); }
            r = null;
        }
        if (r == null) { FAILED.add(e.getEntityId()); return null; }
        Ragdoll old = BY_ID.put(r.entityId, r);
        if (old != null) ALL.remove(old);
        ALL.add(r);
        r.kick(e.posX - e.lastTickPosX, e.posY - e.lastTickPosY, e.posZ - e.lastTickPosZ, e.world.rand);
        return r;
    }

    private static boolean evictOldestCorpse() {
        Ragdoll worst = null;
        for (Ragdoll r : ALL) if (r.dead && (worst == null || r.linger < worst.linger)) worst = r;
        if (worst == null) return false;
        remove(worst);
        return true;
    }

    private static void remove(Ragdoll r) {
        ALL.remove(r);
        if (BY_ID.get(r.entityId) == r) BY_ID.remove(r.entityId);
    }

    private static void clear() {
        ALL.clear(); BY_ID.clear(); FAILED.clear(); Skeleton.clear();
    }

    /** knock e off its feet for at least `ticks`, optionally with a push */
    static Ragdoll start(EntityLivingBase e, int ticks, double vx, double vy, double vz) {
        Ragdoll r = get(e, true);
        if (r == null || r.dead) return r;
        r.ticksLeft = Math.max(r.ticksLeft, ticks);
        r.blend = -1;
        if (vx != 0 || vy != 0 || vz != 0) r.kick(vx, vy, vz, e.world.rand);
        return r;
    }

    private static void onPacket(MsgRagdoll m) {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.world == null) return;
        Entity e = mc.world.getEntityByID(m.entityId);
        if (!(e instanceof EntityLivingBase)) return;
        start((EntityLivingBase) e, m.ticks, m.vx, m.vy, m.vz);
        if (e == mc.player && m.kind == MsgRagdoll.MANUAL) {     // our own motion is ours to set
            e.motionX += m.vx; e.motionY += m.vy; e.motionZ += m.vz;
        }
    }

    private static void corpse(Ragdoll r) {
        r.dead = true;
        r.blend = -1;
        r.linger = r.lingerMax = RagdollConfig.corpseLingerSeconds * 20;
        EntityLivingBase e = r.entity;
        double vx = e.posX - e.lastTickPosX, vy = e.posY - e.lastTickPosY, vz = e.posZ - e.lastTickPosZ;
        if (e.motionX * e.motionX + e.motionZ * e.motionZ > vx * vx + vz * vz) { vx = e.motionX; vz = e.motionZ; }
        vy = Math.max(vy, e.motionY);
        double k = RagdollConfig.deathImpulse - 1;   // the body already moves at 1x
        if (k != 0) r.kick(vx * k, Math.max(0, vy) * k, vz * k, e.world.rand);
    }

    // ------------------------------------------------------------------ tick

    @SubscribeEvent
    public void clientTick(TickEvent.ClientTickEvent ev) {
        if (ev.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.world != lastWorld) { clear(); lastWorld = mc.world; }
        if (mc.world == null || mc.isGamePaused() || !RagdollConfig.enabled) { if (!RagdollConfig.enabled) clear(); return; }
        while (key.isPressed()) PrideRagdolls.NET.sendToServer(new MsgSelf());

        EntityPlayerSP p = mc.player;
        if (p != null && RagdollConfig.allowed(p) && !p.isRiding() && !p.isSpectator()) {
            double dx = p.posX - p.prevPosX, dy = p.posY - p.prevPosY, dz = p.posZ - p.prevPosZ;
            if (RagdollConfig.fallThreshold > 0 && p.fallDistance >= RagdollConfig.fallThreshold && !p.capabilities.isFlying
                    && !p.isElytraFlying() && !p.isInWater()) start(p, 10, 0, 0, 0);
            // trains, vehicles, modded pushes: a sudden jump in how we move (teleports ignored)
            double jx = dx - lastDx, jy = Math.max(0, dy - lastDy), jz = dz - lastDz, th = RagdollConfig.impulseThreshold;
            if (jx * jx + jy * jy + jz * jz > th * th && dx * dx + dy * dy + dz * dz < 25 && !p.isElytraFlying() && !p.capabilities.isFlying)
                start(p, RagdollConfig.knockdownTicks, 0, 0, 0);
            lastDx = dx; lastDy = dy; lastDz = dz;
        }

        Airflow.tick(mc.world, FANS, (e, dx, dy, dz, push, strength) -> {
            if (!RagdollConfig.allowed(e) || e.isRiding() || e.getHealth() <= 0) return;
            if (e == mc.player) {
                if (mc.player.capabilities.isFlying || mc.player.isSpectator()) return;
                Airflow.boost(e, dx, dy, dz, push);
            }
            Ragdoll r = start(e, 12, 0, 0, 0);
            if (r == null || r.dead) return;
            double s = push * RagdollConfig.airflowBoost * 0.6;
            r.windX = dx * s; r.windY = dy * s; r.windZ = dz * s;
            r.windTicks = 3;
        });

        double cull = RagdollConfig.cullDistance + 16;
        Entity view = mc.getRenderViewEntity();
        for (int i = ALL.size() - 1; i >= 0; i--) {
            Ragdoll r = ALL.get(i);
            EntityLivingBase e = r.entity;
            if (view != null && view.getDistanceSq(r.centerX(), r.centerY(), r.centerZ()) > cull * cull) { remove(r); continue; }
            if (!r.dead && (e.getHealth() <= 0 || e.deathTime > 0)) {
                if (!RagdollConfig.deathCorpses) { remove(r); continue; }
                corpse(r);
            }
            if (r.dead) {
                if (--r.linger <= 0) { remove(r); continue; }
            } else if (e.isDead) {
                remove(r); continue;                       // unloaded / despawned while tumbling
            } else if (r.blend >= 0) {
                if (++r.blend >= Ragdoll.BLEND) { remove(r); continue; }
                if (!Pose.animate(r.renderer, r.model, e, 1F) || !Pose.capture(r.renderer, e, 1F) || !r.poseTargets(e.posX, e.posY, e.posZ)) { remove(r); continue; }
            } else if (--r.ticksLeft <= 0 && r.windTicks <= 0 && (e.onGround || e.isInWater())) {
                double sx = e.posX - e.lastTickPosX, sy = e.posY - e.lastTickPosY, sz = e.posZ - e.lastTickPosZ;
                if (sx * sx + sy * sy + sz * sz < 0.0144) {       // settled: get up
                    r.blend = 0;
                    if (!Pose.animate(r.renderer, r.model, e, 1F) || !Pose.capture(r.renderer, e, 1F) || !r.poseTargets(e.posX, e.posY, e.posZ)) { remove(r); continue; }
                }
            }
            r.step(mc.world, !r.dead);
        }
    }

    // ------------------------------------------------------------------ render

    private static float alpha(Ragdoll r) {
        return r.dead && r.linger < 20 ? Math.max(0.05F, r.linger / 20F) : 1F;
    }

    @SubscribeEvent(priority = EventPriority.LOW)
    public void renderPre(RenderLivingEvent.Pre<EntityLivingBase> ev) {
        if (ev.isCanceled() || !RagdollConfig.enabled) return;
        EntityLivingBase e = ev.getEntity();
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.currentScreen != null && ev.getX() == 0 && ev.getY() == 0 && ev.getZ() == 0) return;   // inventory preview
        Ragdoll r = BY_ID.get(e.getEntityId());
        if (r == null || r.entity != e) {
            if (!RagdollConfig.deathCorpses || e.getHealth() > 0) return;
            r = get(e, true);                       // died on screen: become a corpse right now
            if (r == null) return;
            corpse(r);
        }
        ev.setCanceled(true);
        float pt = ev.getPartialRenderTick();
        double camX = e.lastTickPosX + (e.posX - e.lastTickPosX) * pt - ev.getX();
        double camY = e.lastTickPosY + (e.posY - e.lastTickPosY) * pt - ev.getY();
        double camZ = e.lastTickPosZ + (e.posZ - e.lastTickPosZ) * pt - ev.getZ();
        if (!r.dead) r.texture = Pose.texture(r.renderer, e);
        r.render(camX, camY, camZ, pt, alpha(r));
    }

    /** corpses whose entity is already gone from the world */
    @SubscribeEvent
    public void renderLast(RenderWorldLastEvent ev) {
        if (ALL.isEmpty()) return;
        Minecraft mc = Minecraft.getMinecraft();
        Entity v = mc.getRenderViewEntity();
        if (v == null || mc.world == null) return;
        float pt = ev.getPartialTicks();
        double cx = v.lastTickPosX + (v.posX - v.lastTickPosX) * pt, cy = v.lastTickPosY + (v.posY - v.lastTickPosY) * pt, cz = v.lastTickPosZ + (v.posZ - v.lastTickPosZ) * pt;
        boolean any = false;
        for (int i = 0, n = ALL.size(); i < n; i++) {
            Ragdoll r = ALL.get(i);
            if (!r.dead || !r.entity.isDead) continue;
            if (!any) {
                any = true;
                mc.entityRenderer.enableLightmap();
                RenderHelper.enableStandardItemLighting();
                GlStateManager.enableDepth();
            }
            LIGHT_POS.setPos(r.centerX(), r.centerY() + 0.3, r.centerZ());
            int light = mc.world.getCombinedLight(LIGHT_POS, 0);
            OpenGlHelper.setLightmapTextureCoords(OpenGlHelper.lightmapTexUnit, light % 65536, light / 65536);
            r.render(cx, cy, cz, pt, alpha(r));
        }
        if (any) {
            RenderHelper.disableStandardItemLighting();
            mc.entityRenderer.disableLightmap();
        }
    }

    private static Ragdoll own() {
        Minecraft mc = Minecraft.getMinecraft();
        Entity v = mc.getRenderViewEntity();
        if (v == null) return null;
        Ragdoll r = BY_ID.get(v.getEntityId());
        return r != null && r.entity == v ? r : null;
    }

    /** first person: the camera rides the tumbling head */
    @SubscribeEvent(priority = EventPriority.LOW)
    public void camera(EntityViewRenderEvent.CameraSetup ev) {
        Minecraft mc = Minecraft.getMinecraft();
        if (!RagdollConfig.firstPersonCamera || mc.gameSettings.thirdPersonView != 0) return;
        Ragdoll r = own();
        if (r == null || !r.headView((float) ev.getRenderPartialTicks(), CAM_POS, CAM_ROT)) return;
        Entity v = ev.getEntity();
        float pt = (float) ev.getRenderPartialTicks();
        ev.setYaw(0); ev.setPitch(0); ev.setRoll(0);
        // view = head rotation inverted (transpose), then step from the vanilla eye to the head
        Pose.BUF.clear();
        for (int c = 0; c < 3; c++) for (int row = 0; row < 3; row++) Pose.BUF.put(c * 4 + row, (float) CAM_ROT[c * 3 + row]);
        Pose.BUF.put(3, 0F); Pose.BUF.put(7, 0F); Pose.BUF.put(11, 0F);
        Pose.BUF.put(12, 0F); Pose.BUF.put(13, 0F); Pose.BUF.put(14, 0F); Pose.BUF.put(15, 1F);
        GlStateManager.multMatrix(Pose.BUF);
        double ex = v.lastTickPosX + (v.posX - v.lastTickPosX) * pt;
        double ey = v.lastTickPosY + (v.posY - v.lastTickPosY) * pt + v.getEyeHeight();
        double ez = v.lastTickPosZ + (v.posZ - v.lastTickPosZ) * pt;
        GlStateManager.translate(-(CAM_POS[0] - ex), -(CAM_POS[1] - ey), -(CAM_POS[2] - ez));
    }

    @SubscribeEvent
    public void hand(RenderHandEvent ev) {
        if (RagdollConfig.firstPersonCamera && own() != null) ev.setCanceled(true);
    }

    @SubscribeEvent
    public void input(InputUpdateEvent ev) {
        Ragdoll r = own();
        if (r == null || r.dead) return;
        ev.getMovementInput().moveForward = 0;
        ev.getMovementInput().moveStrafe = 0;
        ev.getMovementInput().jump = false;
        ev.getMovementInput().sneak = false;
    }
}
