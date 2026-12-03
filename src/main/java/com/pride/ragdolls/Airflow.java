package com.pride.ragdolls;

import net.minecraft.block.properties.IProperty;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.World;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * Finds Create Legacy+ Encased Fans and reports who stands in their air stream. Zero edits to Create:
 * the fan class, its private {@code range} and public {@code getSpeed()} are read by reflection, and the
 * push follows the fan's own formula (TileEntityEncasedFan#tick) so our boost lines up with Create's.
 * No Create installed = this does nothing.
 */
public final class Airflow {
    public interface Sink { void wind(EntityLivingBase e, double dx, double dy, double dz, double push, double strength); }

    private static final String FAN = "nl.melonstudios.create.tileentity.actor.TileEntityEncasedFan";
    private static Class<?> fanClass;
    private static Field rangeF;
    private static Method speedM;
    private static boolean tried;

    private static final class Fan {
        TileEntity te; AxisAlignedBB box; EnumFacing face; double strength; double range;
    }

    /** one per side (server keeps one per dimension) */
    public static final class Tracker {
        private final ArrayList<Fan> fans = new ArrayList<>();
        private final ArrayList<Fan> pool = new ArrayList<>();
        private long nextList, nextBoxes;
    }

    private static boolean init() {
        if (!tried) {
            tried = true;
            try {
                fanClass = Class.forName(FAN);
                rangeF = fanClass.getDeclaredField("range");
                rangeF.setAccessible(true);
                speedM = fanClass.getMethod("getSpeed");
            } catch (Throwable t) {
                fanClass = null;   // no Create Legacy+ (or a version without fans): airflow off
            }
        }
        return fanClass != null;
    }

    public static void tick(World w, Tracker t, Sink sink) {
        if (!RagdollConfig.airflow || !RagdollConfig.enabled || !init()) return;
        long now = w.getTotalWorldTime();
        if (now >= t.nextList) {                 // re-find fans every 2 s
            t.nextList = now + 40; t.nextBoxes = 0;
            t.pool.addAll(t.fans); t.fans.clear();
            List<TileEntity> tes = w.loadedTileEntityList;
            for (int i = 0, n = tes.size(); i < n; i++) {
                TileEntity te = tes.get(i);
                if (!fanClass.isInstance(te)) continue;
                Fan f = t.pool.isEmpty() ? new Fan() : t.pool.remove(t.pool.size() - 1);
                f.te = te; f.box = null;
                t.fans.add(f);
            }
        }
        if (now >= t.nextBoxes) {                // speed/range/facing every 1/2 s, like the fan's own scan
            t.nextBoxes = now + 10;
            for (Fan f : t.fans) refresh(f);
        }
        double minStrength = RagdollConfig.airflowMinRpm / 256.0;
        for (int i = 0, n = t.fans.size(); i < n; i++) {
            Fan f = t.fans.get(i);
            if (f.box == null || f.strength < minStrength || f.te.isInvalid()) continue;
            BlockPos p = f.te.getPos();
            List<EntityLivingBase> list = w.getEntitiesWithinAABB(EntityLivingBase.class, f.box);
            for (int k = 0, m = list.size(); k < m; k++) {
                EntityLivingBase e = list.get(k);
                double dist = Math.abs((e.posX - p.getX() - 0.5) * f.face.getFrontOffsetX()
                        + (e.posY - p.getY() - 0.5) * f.face.getFrontOffsetY()
                        + (e.posZ - p.getZ() - 0.5) * f.face.getFrontOffsetZ());
                double falloff = 1.0 - Math.min(1.0, dist / (f.range + 1.0)) * 0.75;
                double push = Math.min(f.strength, 1.0) * 0.12 * falloff;
                sink.wind(e, f.face.getFrontOffsetX(), f.face.getFrontOffsetY(), f.face.getFrontOffsetZ(), push, f.strength);
            }
        }
    }

    private static void refresh(Fan f) {
        f.box = null;
        try {
            if (f.te.isInvalid() || f.te.getWorld() == null) return;
            float speed = (Float) speedM.invoke(f.te);
            int range = rangeF.getInt(f.te);
            if (speed <= 0 || range <= 0) return;           // pulling fans suck you in gently, no ragdoll
            IBlockState s = f.te.getWorld().getBlockState(f.te.getPos());
            EnumFacing face = null;
            for (IProperty<?> prop : s.getPropertyKeys()) {
                if (prop.getName().equals("facing") && prop.getValueClass() == EnumFacing.class) { face = (EnumFacing) s.getValue(prop); break; }
            }
            if (face == null) return;
            BlockPos a = f.te.getPos().offset(face), b = f.te.getPos().offset(face, range);
            f.box = new AxisAlignedBB(Math.min(a.getX(), b.getX()), Math.min(a.getY(), b.getY()), Math.min(a.getZ(), b.getZ()),
                    Math.max(a.getX(), b.getX()) + 1, Math.max(a.getY(), b.getY()) + 1, Math.max(a.getZ(), b.getZ()) + 1);
            f.face = face;
            f.range = range;
            f.strength = MathHelper.clamp(Math.abs(speed) / 256.0, 0.05, 1.0);
        } catch (Throwable ignored) {
            f.box = null;
        }
    }

    /** extra push + lift for a ragdolled entity in a strong stream (Create already applied push x1) */
    public static void boost(EntityLivingBase e, double dx, double dy, double dz, double push) {
        double extra = push * (RagdollConfig.airflowBoost - 1.0);
        e.motionX += dx * extra; e.motionY += dy * extra; e.motionZ += dz * extra;
        if (dy == 0 && e.onGround) e.motionY = Math.max(e.motionY, RagdollConfig.airflowLift * push / 0.12);
        e.fallDistance = 0;
        if (!e.world.isRemote) e.velocityChanged = true;
    }

    private Airflow() { }
}
