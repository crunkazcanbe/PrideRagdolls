package com.pride.ragdolls.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.model.ModelBase;
import net.minecraft.client.model.ModelBiped;
import net.minecraft.client.model.ModelQuadruped;
import net.minecraft.client.model.ModelRenderer;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.entity.Render;
import net.minecraft.client.renderer.entity.RenderLivingBase;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.common.ObfuscationReflectionHelper;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;

import java.lang.reflect.Method;
import java.nio.FloatBuffer;

/**
 * Reads an entity's real render pose: lets the entity's own renderer build its base matrix (position, yaw,
 * custom rotations, preRenderCallback scale) into an identity GL matrix and reads it back, then applies the
 * model's own animation angles. So any RenderLivingBase mob, modded ones included, poses exactly as drawn.
 * Main (render) thread only.
 */
final class Pose {
    static final FloatBuffer BUF = BufferUtils.createFloatBuffer(16);
    /** last capture: linear part (row-major 3x3) and translation */
    private static final double[] B = new double[9], BT = new double[3];
    /** per-part output of parts(): pivot offset from the entity (3) and linear map (9) */
    static final double[] P = new double[Ragdoll.MAXPART * 3], L = new double[Ragdoll.MAXPART * 9];
    private static final double[] RR = new double[9];

    private static Method renderAt, applyRot, prepScale, getTex;
    private static boolean reflected, reflectOk;

    private static boolean reflect() {
        if (!reflected) {
            reflected = true;
            try {
                renderAt = ObfuscationReflectionHelper.findMethod(RenderLivingBase.class, "func_77039_a", void.class,
                        EntityLivingBase.class, double.class, double.class, double.class);
                applyRot = ObfuscationReflectionHelper.findMethod(RenderLivingBase.class, "func_77043_a", void.class,
                        EntityLivingBase.class, float.class, float.class, float.class);
                prepScale = ObfuscationReflectionHelper.findMethod(RenderLivingBase.class, "func_188322_c", float.class,
                        EntityLivingBase.class, float.class);
                getTex = ObfuscationReflectionHelper.findMethod(Render.class, "func_110775_a", ResourceLocation.class, Entity.class);
                reflectOk = true;
            } catch (Throwable t) {
                ClientRagdolls.LOG.error("Pride Ragdolls: renderer hooks not found, ragdolls off", t);
            }
        }
        return reflectOk;
    }

    static float lerpRot(float a, float b, float pt) {
        float d = b - a;
        while (d < -180) d += 360;
        while (d >= 180) d -= 360;
        return a + pt * d;
    }

    /** run the model's own animation for this entity (sets every ModelRenderer's angles) */
    static boolean animate(RenderLivingBase<?> r, ModelBase m, EntityLivingBase e, float pt) {
        try {
            m.swingProgress = 0; m.isRiding = false; m.isChild = e.isChild();
            float yaw = lerpRot(e.prevRenderYawOffset, e.renderYawOffset, pt);
            float head = lerpRot(e.prevRotationYawHead, e.rotationYawHead, pt);
            float amount = Math.min(1F, e.prevLimbSwingAmount + (e.limbSwingAmount - e.prevLimbSwingAmount) * pt);
            float swing = e.limbSwing - e.limbSwingAmount * (1F - pt);
            if (e.isChild()) swing *= 3F;
            float pitch = e.prevRotationPitch + (e.rotationPitch - e.prevRotationPitch) * pt;
            m.setLivingAnimations(e, swing, amount, pt);
            m.setRotationAngles(swing, amount, e.ticksExisted + pt, head - yaw, pitch, 0.0625F, e);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** the renderer's base matrix for e (relative to the entity's interpolated position) */
    @SuppressWarnings("unchecked")
    static boolean capture(RenderLivingBase<?> r, EntityLivingBase e, float pt) {
        if (!reflect()) return false;
        int dt = e.deathTime;
        e.deathTime = 0;                       // no vanilla death tip-over in the pose
        GlStateManager.matrixMode(GL11.GL_MODELVIEW);
        GlStateManager.pushMatrix();
        GlStateManager.loadIdentity();
        try {
            renderAt.invoke(r, e, 0D, 0D, 0D);
            applyRot.invoke(r, e, e.ticksExisted + pt, lerpRot(e.prevRenderYawOffset, e.renderYawOffset, pt), pt);
            prepScale.invoke(r, e, pt);
            BUF.clear();
            GL11.glGetFloat(GL11.GL_MODELVIEW_MATRIX, BUF);
        } catch (Throwable t) {
            return false;
        } finally {
            e.deathTime = dt;
            GlStateManager.popMatrix();
            GlStateManager.disableRescaleNormal();
        }
        for (int row = 0; row < 3; row++) for (int c = 0; c < 3; c++) B[row * 3 + c] = BUF.get(c * 4 + row);
        BT[0] = BUF.get(12); BT[1] = BUF.get(13); BT[2] = BUF.get(14);
        ModelBase m = r.getMainModel();
        if (m != null && e.isChild() && (m instanceof ModelBiped || m instanceof ModelQuadruped)) {
            // these models draw babies at half size, lifted 24 px (ModelBiped/ModelQuadruped#render)
            for (int i = 0; i < 3; i++) BT[i] += B[i * 3 + 1] * 0.75;
            for (int i = 0; i < 9; i++) B[i] *= 0.5;
        }
        return true;
    }

    /** fill P/L from each part's first renderer's current angles and the last capture; returns part count */
    static int parts(Ragdoll d) {
        for (int i = 0; i < d.np; i++) {
            ModelRenderer r = d.members[i][0];
            double px = r.offsetX + r.rotationPointX * 0.0625, py = r.offsetY + r.rotationPointY * 0.0625, pz = r.offsetZ + r.rotationPointZ * 0.0625;
            P[i * 3] = B[0] * px + B[1] * py + B[2] * pz + BT[0];
            P[i * 3 + 1] = B[3] * px + B[4] * py + B[5] * pz + BT[1];
            P[i * 3 + 2] = B[6] * px + B[7] * py + B[8] * pz + BT[2];
            zyx(r.rotateAngleZ, r.rotateAngleY, r.rotateAngleX, RR);
            for (int row = 0; row < 3; row++) for (int c = 0; c < 3; c++)
                L[i * 9 + row * 3 + c] = B[row * 3] * RR[c] + B[row * 3 + 1] * RR[3 + c] + B[row * 3 + 2] * RR[6 + c];
        }
        return d.np;
    }

    /** Rz * Ry * Rx, the order ModelRenderer#render applies them */
    static void zyx(float az, float ay, float ax, double[] m) {
        double cz = Math.cos(az), sz = Math.sin(az), cy = Math.cos(ay), sy = Math.sin(ay), cx = Math.cos(ax), sx = Math.sin(ax);
        m[0] = cz * cy; m[1] = cz * sy * sx - sz * cx; m[2] = cz * sy * cx + sz * sx;
        m[3] = sz * cy; m[4] = sz * sy * sx + cz * cx; m[5] = sz * sy * cx - cz * sx;
        m[6] = -sy;     m[7] = cy * sx;                m[8] = cy * cx;
    }

    /** column-major GL matrix from row-major L and a translation */
    static void load(double[] l, double tx, double ty, double tz) {
        BUF.clear();
        BUF.put(0, (float) l[0]); BUF.put(1, (float) l[3]); BUF.put(2, (float) l[6]); BUF.put(3, 0F);
        BUF.put(4, (float) l[1]); BUF.put(5, (float) l[4]); BUF.put(6, (float) l[7]); BUF.put(7, 0F);
        BUF.put(8, (float) l[2]); BUF.put(9, (float) l[5]); BUF.put(10, (float) l[8]); BUF.put(11, 0F);
        BUF.put(12, (float) tx); BUF.put(13, (float) ty); BUF.put(14, (float) tz); BUF.put(15, 1F);
    }

    /** draw a renderer (and its children) in its own box frame: our matrix replaces its pivot + angles */
    static void renderBare(ModelRenderer m) {
        float px = m.rotationPointX, py = m.rotationPointY, pz = m.rotationPointZ;
        float ax = m.rotateAngleX, ay = m.rotateAngleY, az = m.rotateAngleZ;
        float fx = m.offsetX, fy = m.offsetY, fz = m.offsetZ;
        m.rotationPointX = m.rotationPointY = m.rotationPointZ = 0;
        m.rotateAngleX = m.rotateAngleY = m.rotateAngleZ = 0;
        m.offsetX = m.offsetY = m.offsetZ = 0;
        try {
            m.render(0.0625F);
        } finally {
            m.rotationPointX = px; m.rotationPointY = py; m.rotationPointZ = pz;
            m.rotateAngleX = ax; m.rotateAngleY = ay; m.rotateAngleZ = az;
            m.offsetX = fx; m.offsetY = fy; m.offsetZ = fz;
        }
    }

    static ResourceLocation texture(RenderLivingBase<?> r, EntityLivingBase e) {
        if (!reflect()) return null;
        try {
            return (ResourceLocation) getTex.invoke(r, e);
        } catch (Throwable t) {
            return null;
        }
    }

    static void bind(ResourceLocation tex) {
        Minecraft.getMinecraft().getTextureManager().bindTexture(tex);
    }

    private Pose() { }
}
