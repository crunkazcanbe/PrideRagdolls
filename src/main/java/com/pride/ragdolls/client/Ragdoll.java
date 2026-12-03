package com.pride.ragdolls.client;

import com.pride.ragdolls.RagdollConfig;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.model.ModelBase;
import net.minecraft.client.model.ModelBiped;
import net.minecraft.client.model.ModelQuadruped;
import net.minecraft.client.model.ModelRenderer;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.entity.RenderLivingBase;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.World;

/**
 * One ragdoll. Our own light limb physics (written for Pride; the idea follows Sable: Ragdolls, Apache-2.0):
 * <ul>
 * <li>the torso ("root" = biggest model box) is 8 verlet corner points held rigid by 28 distance constraints;</li>
 * <li>every limb (head, arms, legs, any modded part that hangs off a pivot) is a pivot point pinned to the torso
 *     plus a tip point at its far end; a cone joint limit keeps poses natural;</li>
 * <li>corners and tips collide with block collision boxes (bounce + friction);</li>
 * <li>rendering rebuilds each part's rotation from those constraint frames: torso frame from its corners, limb =
 *     torso rotation followed by the shortest swing onto the limb's current axis.</li>
 * </ul>
 * All arrays are allocated once per ragdoll; ticking and rendering allocate nothing.
 */
final class Ragdoll {
    static final int MAXPART = 24, MAXLIMB = 14;
    static final int MAXP = 8 + 2 * MAXLIMB, MAXC = 28 + 5 * MAXLIMB;
    static final int BLEND = 10;
    static final byte ROOT = 0, LIMB = 1, RIGID = 2;
    private static final int[] TETRA = {0, 3, 5, 6};          // 4 non-coplanar corners pin each limb pivot

    final EntityLivingBase entity;
    final int entityId;
    final RenderLivingBase<EntityLivingBase> renderer;
    final ModelBase model;
    ResourceLocation texture;

    // parts
    int np, root, head = -1;
    /** biped part index per role: head, body, right arm, left arm, right leg, left leg (-1 = none) */
    final int[] role = {-1, -1, -1, -1, -1, -1};
    final ModelRenderer[][] members = new ModelRenderer[MAXPART][];
    final byte[] kind = new byte[MAXPART];
    final int[] piv = new int[MAXPART], tip = new int[MAXPART];
    final double[] cosMax = new double[MAXPART], sinMax = new double[MAXPART];
    final double[] grest = new double[MAXPART * 9];
    final double[] restP = new double[MAXPART * 3];
    final double[] a0 = new double[MAXPART * 3];
    final float[] center = new float[MAXPART * 3];

    // particles
    int n;
    final double[] x = new double[MAXP], y = new double[MAXP], z = new double[MAXP];
    final double[] ox = new double[MAXP], oy = new double[MAXP], oz = new double[MAXP];
    final double[] lx = new double[MAXP], ly = new double[MAXP], lz = new double[MAXP];
    final double[] ix = new double[MAXP], iy = new double[MAXP], iz = new double[MAXP];
    final double[] rad = new double[MAXP];
    final int[] owner = new int[MAXP];
    final float[] locX = new float[MAXP], locY = new float[MAXP], locZ = new float[MAXP];
    // constraints
    int nc;
    final int[] ca = new int[MAXC], cb = new int[MAXC];
    final double[] cl = new double[MAXC];

    final double[] F0 = new double[9];
    double c0x, c0y, c0z;

    // state
    int ticksLeft, linger, lingerMax, age, still, blend = -1, windTicks;
    boolean dead, sleeping;
    double windX, windY, windZ, impulseX, impulseY, impulseZ;

    // scratch (per ragdoll: never shared between threads, never reallocated)
    private final double[] F = new double[9], R = new double[9], Q = new double[9], L = new double[9], T = new double[9];
    private final double[] tx = new double[MAXP], ty = new double[MAXP], tz = new double[MAXP];
    private final BlockPos.MutableBlockPos mpos = new BlockPos.MutableBlockPos();

    private Ragdoll(EntityLivingBase e, RenderLivingBase<EntityLivingBase> r, ModelBase m) {
        this.entity = e; this.entityId = e.getEntityId(); this.renderer = r; this.model = m;
    }

    // ------------------------------------------------------------------ build

    static Ragdoll create(EntityLivingBase e, RenderLivingBase<EntityLivingBase> r) {
        ModelBase m = r.getMainModel();
        if (m == null) return null;
        ModelRenderer[] tops = Skeleton.tops(m);
        if (tops.length == 0) return null;
        Ragdoll d = new Ragdoll(e, r, m);
        if (!Pose.animate(r, m, e, 1F)) return null;
        // group renderers that move together (head + hat layer, arm + sleeve...): same pivot, angles and box centre
        for (ModelRenderer t : tops) {
            if (t.isHidden || !t.showModel) continue;
            float[] b = Skeleton.bounds(t);
            int g = -1;
            for (int i = 0; i < d.np && g < 0; i++) if (sameJoint(d.members[i][0], t, b)) g = i;
            if (g >= 0) {
                ModelRenderer[] old = d.members[g], nw = new ModelRenderer[old.length + 1];
                System.arraycopy(old, 0, nw, 0, old.length); nw[old.length] = t; d.members[g] = nw;
            } else if (d.np < MAXPART) {
                d.members[d.np] = new ModelRenderer[]{t};
                d.center[d.np * 3] = (b[0] + b[3]) / 2; d.center[d.np * 3 + 1] = (b[1] + b[4]) / 2; d.center[d.np * 3 + 2] = (b[2] + b[5]) / 2;
                d.np++;
            }
        }
        if (d.np == 0) return null;
        // roles
        double best = -1;
        for (int i = 0; i < d.np; i++) {
            float[] b = Skeleton.bounds(d.members[i][0]);
            double v = Math.max(b[3] - b[0], 1) * Math.max(b[4] - b[1], 1) * Math.max(b[5] - b[2], 1);
            if (v > best) { best = v; d.root = i; }
        }
        double generic = Math.toRadians(70);
        for (int i = 0; i < d.np; i++) { d.cosMax[i] = Math.cos(generic); d.sinMax[i] = Math.sin(generic); }
        if (m instanceof ModelBiped) {
            ModelBiped mb = (ModelBiped) m;
            for (int i = 0; i < d.np; i++) {
                ModelRenderer[] g = d.members[i];
                double lim = -1;
                if (has(g, mb.bipedBody)) { d.root = i; d.role[1] = i; }
                if (has(g, mb.bipedHead)) { d.head = i; d.role[0] = i; lim = 55; }
                if (has(g, mb.bipedRightArm)) { d.role[2] = i; lim = 150; }
                if (has(g, mb.bipedLeftArm)) { d.role[3] = i; lim = 150; }
                if (has(g, mb.bipedRightLeg)) { d.role[4] = i; lim = 85; }
                if (has(g, mb.bipedLeftLeg)) { d.role[5] = i; lim = 85; }
                if (lim > 0) { d.cosMax[i] = Math.cos(Math.toRadians(lim)); d.sinMax[i] = Math.sin(Math.toRadians(lim)); }
            }
        } else if (m instanceof ModelQuadruped) {
            for (int i = 0; i < d.np; i++) if (has(d.members[i], ((ModelQuadruped) m).head)) {
                d.head = i; d.cosMax[i] = Math.cos(Math.toRadians(50)); d.sinMax[i] = Math.sin(Math.toRadians(50));
            }
        }
        // particles: torso corners
        float[] rb = Skeleton.bounds(d.members[d.root][0]).clone();
        for (int k = 0; k < 3; k++) {
            float c = (rb[k] + rb[k + 3]) / 2, h = Math.max((rb[k + 3] - rb[k]) / 2, 1.5F);
            rb[k] = c - h; rb[k + 3] = c + h;
        }
        d.kind[d.root] = ROOT;
        for (int i = 0; i < 8; i++) {
            d.particle(d.root, (i & 1) != 0 ? rb[3] : rb[0], (i & 2) != 0 ? rb[4] : rb[1], (i & 4) != 0 ? rb[5] : rb[2], 0.04);
        }
        // limbs
        int limbs = 0;
        for (int i = 0; i < d.np; i++) {
            if (i == d.root) continue;
            float cx = d.center[i * 3], cy = d.center[i * 3 + 1], cz = d.center[i * 3 + 2];
            double reach = Math.sqrt(cx * cx + cy * cy + cz * cz);
            if (reach < 1.5 || limbs >= MAXLIMB) { d.kind[i] = RIGID; continue; }
            d.kind[i] = LIMB; limbs++;
            float[] b = Skeleton.bounds(d.members[i][0]);
            double half = Math.min(b[3] - b[0], Math.min(b[4] - b[1], b[5] - b[2])) / 2;
            d.piv[i] = d.particle(i, 0, 0, 0, 0);
            d.tip[i] = d.particle(i, cx * 2, cy * 2, cz * 2, MathHelper.clamp(half * 0.0625, 0.05, 0.3));
        }
        // place everything at the current pose
        if (!Pose.capture(r, e, 1F) || !d.poseTargets(e.posX, e.posY, e.posZ)) return null;
        for (int i = 0; i < d.n; i++) {
            d.x[i] = d.ox[i] = d.lx[i] = d.tx[i];
            d.y[i] = d.oy[i] = d.ly[i] = d.ty[i];
            d.z[i] = d.oz[i] = d.lz[i] = d.tz[i];
        }
        for (int i = 0; i < d.np; i++) {
            System.arraycopy(Pose.L, i * 9, d.grest, i * 9, 9);
            d.restP[i * 3] = Pose.P[i * 3] + e.posX; d.restP[i * 3 + 1] = Pose.P[i * 3 + 1] + e.posY; d.restP[i * 3 + 2] = Pose.P[i * 3 + 2] + e.posZ;
        }
        // constraints: rigid torso, pinned pivots, limb lengths
        for (int a = 0; a < 8; a++) for (int b = a + 1; b < 8; b++) d.link(a, b);
        for (int i = 0; i < d.np; i++) {
            if (d.kind[i] != LIMB) continue;
            for (int c : TETRA) d.link(c, d.piv[i]);
            d.link(d.piv[i], d.tip[i]);
            int p = d.piv[i], t = d.tip[i];
            double ax = d.x[t] - d.x[p], ay = d.y[t] - d.y[p], az = d.z[t] - d.z[p], l = Math.sqrt(ax * ax + ay * ay + az * az);
            if (l < 1e-6) { d.kind[i] = RIGID; continue; }
            d.a0[i * 3] = ax / l; d.a0[i * 3 + 1] = ay / l; d.a0[i * 3 + 2] = az / l;
        }
        frame(d.x, d.y, d.z, d.F0);
        d.c0x = centroid(d.x); d.c0y = centroid(d.y); d.c0z = centroid(d.z);
        d.texture = Pose.texture(r, e);
        return d;
    }

    private static boolean has(ModelRenderer[] g, ModelRenderer r) {
        for (ModelRenderer m : g) if (m == r) return true;
        return false;
    }

    private static boolean sameJoint(ModelRenderer a, ModelRenderer b, float[] bb) {
        if (Math.abs(a.rotationPointX - b.rotationPointX) > 0.01 || Math.abs(a.rotationPointY - b.rotationPointY) > 0.01
                || Math.abs(a.rotationPointZ - b.rotationPointZ) > 0.01) return false;
        if (Math.abs(a.rotateAngleX - b.rotateAngleX) > 1e-3 || Math.abs(a.rotateAngleY - b.rotateAngleY) > 1e-3
                || Math.abs(a.rotateAngleZ - b.rotateAngleZ) > 1e-3) return false;
        if (Math.abs(a.offsetX - b.offsetX) > 1e-3 || Math.abs(a.offsetY - b.offsetY) > 1e-3 || Math.abs(a.offsetZ - b.offsetZ) > 1e-3) return false;
        float[] ab = Skeleton.bounds(a);
        return Math.abs((ab[0] + ab[3]) - (bb[0] + bb[3])) < 2 && Math.abs((ab[1] + ab[4]) - (bb[1] + bb[4])) < 2
                && Math.abs((ab[2] + ab[5]) - (bb[2] + bb[5])) < 2;
    }

    private int particle(int part, double lx, double ly, double lz, double r) {
        int i = n++;
        owner[i] = part; locX[i] = (float) lx; locY[i] = (float) ly; locZ[i] = (float) lz; rad[i] = r;
        return i;
    }

    private void link(int a, int b) {
        ca[nc] = a; cb[nc] = b;
        double dx = x[b] - x[a], dy = y[b] - y[a], dz = z[b] - z[a];
        cl[nc++] = Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    /** particle targets (tx/ty/tz) from the pose in Pose.P / Pose.L, entity at (ex, ey, ez) */
    boolean poseTargets(double ex, double ey, double ez) {
        if (Pose.parts(this) != np) return false;
        for (int i = 0; i < n; i++) {
            int p = owner[i], o = p * 9;
            double lx = locX[i] * 0.0625, ly = locY[i] * 0.0625, lz = locZ[i] * 0.0625;
            tx[i] = ex + Pose.P[p * 3] + Pose.L[o] * lx + Pose.L[o + 1] * ly + Pose.L[o + 2] * lz;
            ty[i] = ey + Pose.P[p * 3 + 1] + Pose.L[o + 3] * lx + Pose.L[o + 4] * ly + Pose.L[o + 5] * lz;
            tz[i] = ez + Pose.P[p * 3 + 2] + Pose.L[o + 6] * lx + Pose.L[o + 7] * ly + Pose.L[o + 8] * lz;
        }
        return true;
    }

    void kick(double vx, double vy, double vz, java.util.Random rand) {
        // whole body gets the push; tips a little extra and a random twist so no two tumbles look alike
        for (int i = 0; i < n; i++) {
            double s = rad[i] > 0.045 ? 1.25 : 1.0;
            double jx = (rand.nextDouble() - 0.5) * 0.12, jz = (rand.nextDouble() - 0.5) * 0.12;
            ox[i] -= (vx * s + (i < 8 ? 0 : jx)) * 0.5;
            oy[i] -= vy * s * 0.5;
            oz[i] -= (vz * s + (i < 8 ? 0 : jz)) * 0.5;
        }
        sleeping = false; still = 0;
    }

    // ------------------------------------------------------------------ physics

    void step(World w, boolean alive) {
        age++;
        System.arraycopy(x, 0, lx, 0, n); System.arraycopy(y, 0, ly, 0, n); System.arraycopy(z, 0, lz, 0, n);
        if (sleeping && age % 20 != 0) return;
        double g = 0.02, damp = 0.99;
        mpos.setPos(x[0], y[0], z[0]);
        if (w.getBlockState(mpos).getMaterial().isLiquid()) { g = 0.003; damp = 0.85; }
        double fric = RagdollConfig.friction, bounce = RagdollConfig.bounce;
        for (int sub = 0; sub < 2; sub++) {
            for (int i = 0; i < n; i++) {
                double vx = (x[i] - ox[i]) * damp, vy = (y[i] - oy[i]) * damp, vz = (z[i] - oz[i]) * damp;
                double v2 = vx * vx + vy * vy + vz * vz;
                if (v2 > 0.81) { double s = 0.9 / Math.sqrt(v2); vx *= s; vy *= s; vz *= s; }
                ox[i] = x[i]; oy[i] = y[i]; oz[i] = z[i];
                x[i] += vx; y[i] += vy - g; z[i] += vz;
                if (windTicks > 0 && rad[i] > 0.045) {           // limbs flap downwind in a fan stream
                    double flutter = 0.6 + 0.8 * Math.sin(age * 1.7 + i * 2.3);
                    x[i] += windX * 0.25 * flutter; y[i] += windY * 0.25 * flutter; z[i] += windZ * 0.25 * flutter;
                }
            }
            for (int it = 0; it < 6; it++) {
                for (int c = 0; c < nc; c++) {
                    int a = ca[c], b = cb[c];
                    double dx = x[b] - x[a], dy = y[b] - y[a], dz = z[b] - z[a];
                    double d = Math.sqrt(dx * dx + dy * dy + dz * dz);
                    if (d < 1e-9) continue;
                    double k = (d - cl[c]) / d * 0.5;
                    x[a] += dx * k; y[a] += dy * k; z[a] += dz * k;
                    x[b] -= dx * k; y[b] -= dy * k; z[b] -= dz * k;
                }
                if (it % 2 == 1) limits();
                if (it == 2 || it == 5) collide(w, it == 5, fric, bounce);
            }
            if (alive && blend < 0) follow();
            if (blend >= 0) pull();
        }
        if (windTicks > 0) windTicks--;
        double moved = 0;
        for (int i = 0; i < n; i++) moved = Math.max(moved, Math.abs(x[i] - lx[i]) + Math.abs(y[i] - ly[i]) + Math.abs(z[i] - lz[i]));
        if (!alive && moved < 0.004) { if (++still > 20) sleeping = true; } else { still = 0; sleeping = false; }
    }

    /** cone joint limits: each limb stays within its angle of where the torso says it should hang */
    private void limits() {
        frame(x, y, z, F);
        rot(F, F0, R);
        for (int i = 0; i < np; i++) {
            if (kind[i] != LIMB) continue;
            int o = i * 3, p = piv[i], t = tip[i];
            double ux = R[0] * a0[o] + R[1] * a0[o + 1] + R[2] * a0[o + 2];
            double uy = R[3] * a0[o] + R[4] * a0[o + 1] + R[5] * a0[o + 2];
            double uz = R[6] * a0[o] + R[7] * a0[o + 1] + R[8] * a0[o + 2];
            double ax = x[t] - x[p], ay = y[t] - y[p], az = z[t] - z[p];
            double len = Math.sqrt(ax * ax + ay * ay + az * az);
            if (len < 1e-9) continue;
            ax /= len; ay /= len; az /= len;
            double dot = ax * ux + ay * uy + az * uz;
            if (dot >= cosMax[i]) continue;
            double px = ax - ux * dot, py = ay - uy * dot, pz = az - uz * dot, pl = Math.sqrt(px * px + py * py + pz * pz);
            if (pl < 1e-6) { px = -uz; py = 0; pz = ux; pl = Math.sqrt(px * px + pz * pz); if (pl < 1e-6) { px = 1; pl = 1; } }
            px /= pl; py /= pl; pz /= pl;
            double c = cosMax[i], s = sinMax[i];
            double nx = x[p] + (ux * c + px * s) * len, ny = y[p] + (uy * c + py * s) * len, nz = z[p] + (uz * c + pz * s) * len;
            // move the tip most of the way, nudge the pivot (and so the torso) the other way a little
            double ex = nx - x[t], ey = ny - y[t], ez = nz - z[t];
            x[t] += ex * 0.8; y[t] += ey * 0.8; z[t] += ez * 0.8;
            x[p] -= ex * 0.2; y[p] -= ey * 0.2; z[p] -= ez * 0.2;
        }
    }

    private void collide(World w, boolean respond, double fric, double bounce) {
        for (int i = 0; i < n; i++) {
            double r = rad[i];
            if (r <= 0) continue;
            int x0 = MathHelper.floor(x[i] - r), x1 = MathHelper.floor(x[i] + r);
            int y0 = MathHelper.floor(y[i] - r), y1 = MathHelper.floor(y[i] + r);
            int z0 = MathHelper.floor(z[i] - r), z1 = MathHelper.floor(z[i] + r);
            for (int bx = x0; bx <= x1; bx++) for (int by = y0; by <= y1; by++) for (int bz = z0; bz <= z1; bz++) {
                mpos.setPos(bx, by, bz);
                IBlockState s = w.getBlockState(mpos);
                if (s.getMaterial() == Material.AIR) continue;
                AxisAlignedBB bb = s.getCollisionBoundingBox(w, mpos);
                if (bb == null) continue;
                double minX = bx + bb.minX, maxX = bx + bb.maxX, minY = by + bb.minY, maxY = by + bb.maxY, minZ = bz + bb.minZ, maxZ = bz + bb.maxZ;
                if (x[i] + r <= minX || x[i] - r >= maxX || y[i] + r <= minY || y[i] - r >= maxY || z[i] + r <= minZ || z[i] - r >= maxZ) continue;
                // push out along the shallowest side; prefer up when it is close (things rest on floors)
                double best = maxY - (y[i] - r) * 1.0 - 0.02; int axis = 1, sign = 1;
                double d;
                if ((d = (y[i] + r) - minY) < best) { best = d; axis = 1; sign = -1; }
                if ((d = maxX - (x[i] - r)) < best) { best = d; axis = 0; sign = 1; }
                if ((d = (x[i] + r) - minX) < best) { best = d; axis = 0; sign = -1; }
                if ((d = maxZ - (z[i] - r)) < best) { best = d; axis = 2; sign = 1; }
                if ((d = (z[i] + r) - minZ) < best) { best = d; axis = 2; sign = -1; }
                if (axis == 1 && sign == 1) best += 0.02;
                double vx = x[i] - ox[i], vy = y[i] - oy[i], vz = z[i] - oz[i];
                if (axis == 0) x[i] += best * sign; else if (axis == 1) y[i] += best * sign; else z[i] += best * sign;
                if (!respond) continue;
                // velocity: kill the part going into the block (with a little bounce), rub off some sideways speed
                double vn = axis == 0 ? vx : axis == 1 ? vy : vz;
                if (vn * sign >= 0) continue;
                double keep = 1 - fric;
                vx *= keep; vy *= keep; vz *= keep;
                double nv = -vn * bounce;
                if (axis == 0) vx = nv; else if (axis == 1) vy = nv; else vz = nv;
                ox[i] = x[i] - vx; oy[i] = y[i] - vy; oz[i] = z[i] - vz;
            }
        }
    }

    /** alive ragdolls stay with their (server-moved) entity: torso drifts to it and takes on its speed */
    private void follow() {
        EntityLivingBase e = entity;
        double cx = centroid(x), cy = centroid(y), cz = centroid(z);
        double dx = e.posX - cx, dz = e.posZ - cz, dy = 0;
        double lo = e.posY + 0.08, hi = e.posY + e.height * 0.85;
        if (cy < lo && !e.onGround) dy = lo - cy; else if (cy > hi) dy = hi - cy;
        double vcx = 0, vcy = 0, vcz = 0;
        for (int i = 0; i < 8; i++) { vcx += x[i] - ox[i]; vcy += y[i] - oy[i]; vcz += z[i] - oz[i]; }
        vcx /= 8; vcy /= 8; vcz /= 8;
        double vex = (e.posX - e.lastTickPosX) * 0.5, vey = (e.posY - e.lastTickPosY) * 0.5, vez = (e.posZ - e.lastTickPosZ) * 0.5;
        double kv = 0.6, kp = 0.3;
        double far = Math.sqrt(dx * dx + dz * dz);
        if (far > 1.2) {                                     // never trail far behind a fast-flying body
            double k = (far - 1.2) / far;
            for (int i = 0; i < n; i++) { x[i] += dx * k; z[i] += dz * k; ox[i] += dx * k; oz[i] += dz * k; }
            dx -= dx * k; dz -= dz * k;
        }
        double fx = (vex - vcx) * kv, fy = (vey - vcy) * kv, fz = (vez - vcz) * kv;
        if (e.onGround && vey > -0.01 && vey < 0.01) fy = 0;          // lying still: no vertical pull
        for (int i = 0; i < 8; i++) {
            x[i] += dx * kp; y[i] += dy * kp; z[i] += dz * kp;
            ox[i] += dx * kp - fx; oy[i] += dy * kp - fy; oz[i] += dz * kp - fz;
        }
    }

    /** getting up: ease every point onto the entity's live pose */
    private void pull() {
        double t = Math.min(1.0, (blend + 1.0) / BLEND), w = 0.08 + 0.6 * t * t;
        for (int i = 0; i < n; i++) {
            x[i] += (tx[i] - x[i]) * w; y[i] += (ty[i] - y[i]) * w; z[i] += (tz[i] - z[i]) * w;
            ox[i] += (tx[i] - ox[i]) * w; oy[i] += (ty[i] - oy[i]) * w; oz[i] += (tz[i] - oz[i]) * w;
        }
    }

    // ------------------------------------------------------------------ render

    /** interpolated positions -> per-part transform (L 3x3 row-major, P world) for part i, written to Pose.out* */
    private void interpolate(float pt) {
        for (int i = 0; i < n; i++) {
            ix[i] = lx[i] + (x[i] - lx[i]) * pt; iy[i] = ly[i] + (y[i] - ly[i]) * pt; iz[i] = lz[i] + (z[i] - lz[i]) * pt;
        }
        frame(ix, iy, iz, F);
        rot(F, F0, R);
    }

    /** part i's world transform from the interpolated state: L into out (9), pivot into p (3) */
    private void partTransform(int i, double[] out, double[] p) {
        int o = i * 3;
        if (kind[i] == LIMB) {
            int a = piv[i], b = tip[i];
            p[0] = ix[a]; p[1] = iy[a]; p[2] = iz[a];
            double ax = ix[b] - ix[a], ay = iy[b] - iy[a], az = iz[b] - iz[a], l = Math.sqrt(ax * ax + ay * ay + az * az);
            double ux = R[0] * a0[o] + R[1] * a0[o + 1] + R[2] * a0[o + 2];
            double uy = R[3] * a0[o] + R[4] * a0[o + 1] + R[5] * a0[o + 2];
            double uz = R[6] * a0[o] + R[7] * a0[o + 1] + R[8] * a0[o + 2];
            if (l > 1e-9) between(ux, uy, uz, ax / l, ay / l, az / l, Q); else identity(Q);
            mul(Q, R, T);
            mulOff(T, grest, i * 9, out);
        } else {
            double cx = centroid(ix), cy = centroid(iy), cz = centroid(iz);
            double rx = restP[o] - c0x, ry = restP[o + 1] - c0y, rz = restP[o + 2] - c0z;
            p[0] = cx + R[0] * rx + R[1] * ry + R[2] * rz;
            p[1] = cy + R[3] * rx + R[4] * ry + R[5] * rz;
            p[2] = cz + R[6] * rx + R[7] * ry + R[8] * rz;
            mulOff(R, grest, i * 9, out);
        }
    }

    private final double[] pp = new double[3];
    /** this frame's per-part transforms (also used by the armor pass) */
    final double[] frameL = new double[MAXPART * 9], frameP = new double[MAXPART * 3];

    void render(double camX, double camY, double camZ, float pt, float alpha) {
        interpolate(pt);
        for (int i = 0; i < np; i++) {
            partTransform(i, L, pp);
            System.arraycopy(L, 0, frameL, i * 9, 9);
            frameP[i * 3] = pp[0] - camX; frameP[i * 3 + 1] = pp[1] - camY; frameP[i * 3 + 2] = pp[2] - camZ;
        }
        if (texture != null) Pose.bind(texture);
        GlStateManager.pushMatrix();
        GlStateManager.disableCull();
        GlStateManager.enableRescaleNormal();
        GlStateManager.enableAlpha();
        if (alpha < 1) { GlStateManager.enableBlend(); GlStateManager.blendFunc(770, 771); }
        GlStateManager.color(1F, 1F, 1F, alpha);
        for (int i = 0; i < np; i++) {
            for (ModelRenderer m : members[i]) drawPart(i, m);
        }
        if (role[1] >= 0) Armor.render(this, alpha);
        if (alpha < 1) GlStateManager.disableBlend();
        GlStateManager.color(1F, 1F, 1F, 1F);
        GlStateManager.disableRescaleNormal();
        GlStateManager.enableCull();
        GlStateManager.popMatrix();
    }

    /** draw any renderer in part i's frame for this frame */
    void drawPart(int i, ModelRenderer m) {
        System.arraycopy(frameL, i * 9, L, 0, 9);
        Pose.load(L, frameP[i * 3], frameP[i * 3 + 1], frameP[i * 3 + 2]);
        GlStateManager.pushMatrix();
        GlStateManager.multMatrix(Pose.BUF);
        Pose.renderBare(m);
        GlStateManager.popMatrix();
    }

    /** first-person camera: head centre (world) into pos, head rotation (proper, unscaled, row-major) into rot */
    boolean headView(float pt, double[] pos, double[] rot) {
        if (head < 0) return false;
        interpolate(pt);
        partTransform(head, L, pp);
        int o = head * 3;
        double cx = center[o] * 0.0625, cy = center[o + 1] * 0.0625, cz = center[o + 2] * 0.0625;
        pos[0] = pp[0] + L[0] * cx + L[1] * cy + L[2] * cz;
        pos[1] = pp[1] + L[3] * cx + L[4] * cy + L[5] * cz;
        pos[2] = pp[2] + L[6] * cx + L[7] * cy + L[8] * cz;
        // model space is mirrored (scale -1,-1,1): H = L * diag(-1,-1,1), then strip the scale per column
        for (int r = 0; r < 3; r++) { rot[r * 3] = -L[r * 3]; rot[r * 3 + 1] = -L[r * 3 + 1]; rot[r * 3 + 2] = L[r * 3 + 2]; }
        for (int c = 0; c < 3; c++) {
            double l = Math.sqrt(rot[c] * rot[c] + rot[3 + c] * rot[3 + c] + rot[6 + c] * rot[6 + c]);
            if (l < 1e-9) return false;
            rot[c] /= l; rot[3 + c] /= l; rot[6 + c] /= l;
        }
        return true;
    }

    double centerX() { return centroid(x); }
    double centerY() { return centroid(y); }
    double centerZ() { return centroid(z); }

    // ------------------------------------------------------------------ math (row-major 3x3)

    private static double centroid(double[] a) {
        return (a[0] + a[1] + a[2] + a[3] + a[4] + a[5] + a[6] + a[7]) * 0.125;
    }

    /** orthonormal frame (columns = torso axes) from the 8 corners; keeps the corners' handedness */
    static void frame(double[] px, double[] py, double[] pz, double[] f) {
        double axx = 0, axy = 0, axz = 0, ayx = 0, ayy = 0, ayz = 0, azx = 0, azy = 0, azz = 0;
        for (int i = 0; i < 8; i++) {
            double sx = (i & 1) != 0 ? 1 : -1, sy = (i & 2) != 0 ? 1 : -1, sz = (i & 4) != 0 ? 1 : -1;
            axx += sx * px[i]; axy += sx * py[i]; axz += sx * pz[i];
            ayx += sy * px[i]; ayy += sy * py[i]; ayz += sy * pz[i];
            azx += sz * px[i]; azy += sz * py[i]; azz += sz * pz[i];
        }
        double l = Math.sqrt(axx * axx + axy * axy + axz * axz);
        axx /= l; axy /= l; axz /= l;
        double d = ayx * axx + ayy * axy + ayz * axz;
        ayx -= axx * d; ayy -= axy * d; ayz -= axz * d;
        l = Math.sqrt(ayx * ayx + ayy * ayy + ayz * ayz);
        ayx /= l; ayy /= l; ayz /= l;
        double cx = axy * ayz - axz * ayy, cy = axz * ayx - axx * ayz, cz = axx * ayy - axy * ayx;
        if (cx * azx + cy * azy + cz * azz < 0) { cx = -cx; cy = -cy; cz = -cz; }
        f[0] = axx; f[1] = ayx; f[2] = cx;
        f[3] = axy; f[4] = ayy; f[5] = cy;
        f[6] = axz; f[7] = ayz; f[8] = cz;
    }

    /** out = F * F0^T */
    static void rot(double[] f, double[] f0, double[] out) {
        for (int r = 0; r < 3; r++) for (int c = 0; c < 3; c++)
            out[r * 3 + c] = f[r * 3] * f0[c * 3] + f[r * 3 + 1] * f0[c * 3 + 1] + f[r * 3 + 2] * f0[c * 3 + 2];
    }

    static void mul(double[] a, double[] b, double[] out) {
        for (int r = 0; r < 3; r++) for (int c = 0; c < 3; c++)
            out[r * 3 + c] = a[r * 3] * b[c] + a[r * 3 + 1] * b[3 + c] + a[r * 3 + 2] * b[6 + c];
    }

    private static void mulOff(double[] a, double[] b, int bo, double[] out) {
        for (int r = 0; r < 3; r++) for (int c = 0; c < 3; c++)
            out[r * 3 + c] = a[r * 3] * b[bo + c] + a[r * 3 + 1] * b[bo + 3 + c] + a[r * 3 + 2] * b[bo + 6 + c];
    }

    static void identity(double[] m) {
        m[0] = m[4] = m[8] = 1; m[1] = m[2] = m[3] = m[5] = m[6] = m[7] = 0;
    }

    /** shortest rotation taking unit u onto unit v (Rodrigues) */
    static void between(double ux, double uy, double uz, double vx, double vy, double vz, double[] m) {
        double kx = uy * vz - uz * vy, ky = uz * vx - ux * vz, kz = ux * vy - uy * vx;
        double c = ux * vx + uy * vy + uz * vz, s2 = kx * kx + ky * ky + kz * kz;
        if (s2 < 1e-12) {
            if (c > 0) { identity(m); return; }
            // 180 degrees about any axis perpendicular to u
            double px = -uy, py = ux, pz = 0;
            if (px * px + py * py < 1e-6) { px = 0; py = -uz; pz = uy; }
            double l = Math.sqrt(px * px + py * py + pz * pz); px /= l; py /= l; pz /= l;
            m[0] = 2 * px * px - 1; m[1] = 2 * px * py; m[2] = 2 * px * pz;
            m[3] = 2 * py * px; m[4] = 2 * py * py - 1; m[5] = 2 * py * pz;
            m[6] = 2 * pz * px; m[7] = 2 * pz * py; m[8] = 2 * pz * pz - 1;
            return;
        }
        double f = (1 - c) / s2;
        m[0] = 1 + f * (-ky * ky - kz * kz); m[1] = -kz + f * kx * ky;          m[2] = ky + f * kx * kz;
        m[3] = kz + f * kx * ky;          m[4] = 1 + f * (-kx * kx - kz * kz); m[5] = -kx + f * ky * kz;
        m[6] = -ky + f * kx * kz;         m[7] = kx + f * ky * kz;          m[8] = 1 + f * (-kx * kx - ky * ky);
    }
}
