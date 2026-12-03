package com.pride.ragdolls.client;

import net.minecraft.client.model.ModelBase;
import net.minecraft.client.model.ModelBox;
import net.minecraft.client.model.ModelPlayer;
import net.minecraft.client.model.ModelRenderer;
import net.minecraftforge.fml.common.ObfuscationReflectionHelper;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Which ModelRenderers of a model are top-level parts, and how big each one is. Cached per model. */
final class Skeleton {
    private static final Map<ModelBase, ModelRenderer[]> TOPS = new IdentityHashMap<>();
    private static final Map<ModelRenderer, float[]> BOUNDS = new IdentityHashMap<>();

    static ModelRenderer[] tops(ModelBase m) {
        ModelRenderer[] t = TOPS.get(m);
        if (t != null) return t;
        Set<ModelRenderer> kids = Collections.newSetFromMap(new IdentityHashMap<>());
        for (ModelRenderer r : m.boxList) if (r.childModels != null) kids.addAll(r.childModels);
        Set<ModelRenderer> skip = Collections.newSetFromMap(new IdentityHashMap<>());
        if (m instanceof ModelPlayer) {          // cape + deadmau5 ears are drawn by layers, not by render()
            for (String f : new String[]{"field_178729_w", "field_178736_x"}) {
                try { skip.add(ObfuscationReflectionHelper.getPrivateValue(ModelPlayer.class, (ModelPlayer) m, f)); } catch (Throwable ignored) { }
            }
        }
        List<ModelRenderer> out = new ArrayList<>();
        for (ModelRenderer r : m.boxList) {
            if (kids.contains(r) || skip.contains(r)) continue;
            boolean hasCubes = r.cubeList != null && !r.cubeList.isEmpty();
            boolean hasKids = r.childModels != null && !r.childModels.isEmpty();
            if (hasCubes || hasKids) out.add(r);
        }
        t = out.toArray(new ModelRenderer[0]);
        TOPS.put(m, t);
        return t;
    }

    /** box bounds in the renderer's own frame (model px): its cubes plus its children's, children offset by their pivot */
    static float[] bounds(ModelRenderer r) {
        float[] b = BOUNDS.get(r);
        if (b != null) return b;
        b = new float[]{Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE};
        add(r, 0, 0, 0, b, 0);
        if (b[0] > b[3]) { b[0] = b[1] = b[2] = -1; b[3] = b[4] = b[5] = 1; }
        BOUNDS.put(r, b);
        return b;
    }

    private static void add(ModelRenderer r, float ox, float oy, float oz, float[] b, int depth) {
        if (r.cubeList != null) for (ModelBox c : r.cubeList) {
            b[0] = Math.min(b[0], ox + c.posX1); b[1] = Math.min(b[1], oy + c.posY1); b[2] = Math.min(b[2], oz + c.posZ1);
            b[3] = Math.max(b[3], ox + c.posX2); b[4] = Math.max(b[4], oy + c.posY2); b[5] = Math.max(b[5], oz + c.posZ2);
        }
        if (r.childModels != null && depth < 8) for (ModelRenderer k : r.childModels)
            add(k, ox + k.rotationPointX, oy + k.rotationPointY, oz + k.rotationPointZ, b, depth + 1);
    }

    static void clear() { TOPS.clear(); BOUNDS.clear(); }

    private Skeleton() { }
}
