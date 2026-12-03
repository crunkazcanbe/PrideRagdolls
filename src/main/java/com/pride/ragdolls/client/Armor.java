package com.pride.ragdolls.client;

import net.minecraft.client.model.ModelBase;
import net.minecraft.client.model.ModelBiped;
import net.minecraft.client.model.ModelRenderer;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.entity.RenderLivingBase;
import net.minecraft.client.renderer.entity.layers.LayerArmorBase;
import net.minecraft.client.renderer.entity.layers.LayerRenderer;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.inventory.EntityEquipmentSlot;
import net.minecraft.item.ItemArmor;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.client.ForgeHooksClient;
import net.minecraftforge.fml.common.ObfuscationReflectionHelper;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/** Worn armor rides the ragdoll's biped parts (vanilla + Forge custom armor models, leather dye + overlay). */
final class Armor {
    private static final EntityEquipmentSlot[] SLOTS = {EntityEquipmentSlot.FEET, EntityEquipmentSlot.LEGS, EntityEquipmentSlot.CHEST, EntityEquipmentSlot.HEAD};
    private static final Map<RenderLivingBase<?>, LayerArmorBase<?>> LAYER = new IdentityHashMap<>();

    @SuppressWarnings("unchecked")
    private static LayerArmorBase<?> layer(RenderLivingBase<?> r) {
        if (LAYER.containsKey(r)) return LAYER.get(r);
        LayerArmorBase<?> found = null;
        try {
            List<LayerRenderer<?>> layers = ObfuscationReflectionHelper.getPrivateValue(RenderLivingBase.class, r, "field_177097_h");
            for (LayerRenderer<?> l : layers) if (l instanceof LayerArmorBase) { found = (LayerArmorBase<?>) l; break; }
        } catch (Throwable ignored) { }
        LAYER.put(r, found);
        return found;
    }

    static void render(Ragdoll d, float alpha) {
        LayerArmorBase<?> layer = layer(d.renderer);
        if (layer == null) return;
        EntityLivingBase e = d.entity;
        for (EntityEquipmentSlot slot : SLOTS) {
            ItemStack s = e.getItemStackFromSlot(slot);
            if (!(s.getItem() instanceof ItemArmor) || ((ItemArmor) s.getItem()).getEquipmentSlot() != slot) continue;
            ItemArmor ia = (ItemArmor) s.getItem();
            try {
                ModelBase base = layer.getModelFromSlot(slot);
                if (!(base instanceof ModelBiped)) continue;
                ModelBiped m = ForgeHooksClient.getArmorModel(e, s, slot, (ModelBiped) base);
                Pose.bind(layer.getArmorResource(e, s, slot, null));
                if (ia.hasOverlay(s)) {
                    int c = ia.getColor(s);
                    GlStateManager.color((c >> 16 & 255) / 255F, (c >> 8 & 255) / 255F, (c & 255) / 255F, alpha);
                    parts(d, m, slot);
                    Pose.bind(layer.getArmorResource(e, s, slot, "overlay"));
                }
                GlStateManager.color(1F, 1F, 1F, alpha);
                parts(d, m, slot);
            } catch (Throwable ignored) {
                // a modded armor model that cannot be drawn this way: skip it, keep the ragdoll
            }
        }
        ResourceLocation tex = d.texture;
        if (tex != null) Pose.bind(tex);
    }

    private static void parts(Ragdoll d, ModelBiped m, EntityEquipmentSlot slot) {
        switch (slot) {
            case HEAD: draw(d, 0, m.bipedHead); draw(d, 0, m.bipedHeadwear); break;
            case CHEST: draw(d, 1, m.bipedBody); draw(d, 2, m.bipedRightArm); draw(d, 3, m.bipedLeftArm); break;
            case LEGS: draw(d, 1, m.bipedBody); draw(d, 4, m.bipedRightLeg); draw(d, 5, m.bipedLeftLeg); break;
            case FEET: draw(d, 4, m.bipedRightLeg); draw(d, 5, m.bipedLeftLeg); break;
            default:
        }
    }

    private static void draw(Ragdoll d, int role, ModelRenderer r) {
        int part = d.role[role];
        if (part < 0 || r == null || r.isHidden) return;
        boolean shown = r.showModel;          // vanilla's armor layer leaves only its last slot's parts shown
        r.showModel = true;
        try { d.drawPart(part, r); } finally { r.showModel = shown; }
    }

    private Armor() { }
}
