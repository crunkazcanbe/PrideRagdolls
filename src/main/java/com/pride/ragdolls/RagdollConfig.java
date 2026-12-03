package com.pride.ragdolls;

import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.item.EntityArmorStand;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.common.config.Config;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

@Config(modid = PrideRagdolls.MODID, name = "prideragdolls")
public class RagdollConfig {
    @Config.Comment("Master switch.")
    public static boolean enabled = true;
    @Config.Comment("Players go ragdoll (knockback, explosions, falls, fans, keybind).")
    public static boolean ragdollPlayers = true;
    @Config.Comment("Mobs go ragdoll.")
    public static boolean ragdollMobs = true;
    @Config.Comment("Dead mobs/players leave a tumbling corpse instead of the vanilla tip-over.")
    public static boolean deathCorpses = true;
    @Config.Comment("How long a corpse stays (seconds). It fades out over the last second.")
    @Config.RangeInt(min = 1, max = 600)
    public static int corpseLingerSeconds = 12;
    @Config.Comment("Corpses keep the killing blow's speed times this (1 = exact).")
    @Config.RangeDouble(min = 0, max = 5)
    public static double deathImpulse = 1.4;

    @Config.Comment("Knockback strength that knocks you off your feet (vanilla hit 0.4, sprint hit / Knockback I = 0.5, Knockback II = 1.0).")
    @Config.RangeDouble(min = 0, max = 10)
    public static double knockbackThreshold = 0.5;
    @Config.Comment("Any sudden speed change (blocks/tick) bigger than this ragdolls: trains, vehicles, modded pushes.")
    @Config.RangeDouble(min = 0.2, max = 10)
    public static double impulseThreshold = 0.75;
    @Config.Comment("Explosions ragdoll everything they push.")
    public static boolean explosions = true;
    @Config.Comment("Falling more than this many blocks ragdolls (0 = off).")
    @Config.RangeDouble(min = 0, max = 256)
    public static double fallThreshold = 5.0;
    @Config.Comment("Minimum time on the ground before getting up (ticks).")
    @Config.RangeInt(min = 5, max = 400)
    public static int knockdownTicks = 30;

    @Config.Comment("Create Legacy+ Encased Fans blow living things away, tumbling.")
    public static boolean airflow = true;
    @Config.Comment("Fan speed (RPM) that ragdolls whoever stands in its stream.")
    @Config.RangeInt(min = 1, max = 256)
    public static int airflowMinRpm = 96;
    @Config.Comment("Fan push multiplier on ragdolled entities (1 = Create's own push only).")
    @Config.RangeDouble(min = 1, max = 10)
    public static double airflowBoost = 2.5;
    @Config.Comment("Lift a side-blowing fan gives (so you leave the ground and fly).")
    @Config.RangeDouble(min = 0, max = 1)
    public static double airflowLift = 0.22;

    @Config.Comment("Most ragdolls at once (oldest corpses go first).")
    @Config.RangeInt(min = 1, max = 256)
    public static int maxRagdolls = 32;
    @Config.Comment("No ragdolls further than this from you (blocks).")
    @Config.RangeInt(min = 8, max = 256)
    public static int cullDistance = 64;
    @Config.Comment("First person camera rides your tumbling head.")
    public static boolean firstPersonCamera = true;
    @Config.Comment("Bounce off blocks (0 = dead stop, 1 = rubber).")
    @Config.RangeDouble(min = 0, max = 1)
    public static double bounce = 0.2;
    @Config.Comment("Ground friction (0 = ice, 1 = glue).")
    @Config.RangeDouble(min = 0, max = 1)
    public static double friction = 0.45;
    @Config.Comment("Entities that never ragdoll (registry ids).")
    public static String[] entityBlacklist = {"minecraft:ender_dragon", "minecraft:wither", "minecraft:armor_stand", "minecraft:giant"};

    private static String[] cachedFrom;
    private static Set<ResourceLocation> blacklist = new HashSet<>();

    public static boolean allowed(Entity e) {
        if (!enabled || !(e instanceof EntityLivingBase) || e instanceof EntityArmorStand) return false;
        if (e instanceof EntityPlayer ? !ragdollPlayers : !ragdollMobs) return false;
        if (cachedFrom != entityBlacklist) {
            Set<ResourceLocation> s = new HashSet<>();
            for (String id : entityBlacklist) s.add(new ResourceLocation(id.trim()));
            blacklist = s; cachedFrom = entityBlacklist;
        }
        if (e instanceof EntityPlayer) return true;
        ResourceLocation id = EntityList.getKey(e);
        return id == null || !blacklist.contains(id);
    }

    static String describe() { return Arrays.toString(entityBlacklist); }
}
