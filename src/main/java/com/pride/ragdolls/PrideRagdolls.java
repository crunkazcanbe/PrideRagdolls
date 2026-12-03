package com.pride.ragdolls;

import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLPreInitializationEvent;
import net.minecraftforge.fml.common.event.FMLServerStartingEvent;
import net.minecraftforge.fml.common.event.FMLServerStoppedEvent;
import net.minecraftforge.fml.common.network.NetworkRegistry;
import net.minecraftforge.fml.common.network.simpleimpl.SimpleNetworkWrapper;
import net.minecraftforge.fml.relauncher.Side;

import java.util.function.Consumer;

/**
 * Pride Ragdolls: verlet limb physics for players and mobs (death corpses, big knockback, explosions,
 * long falls, Create Legacy+ fan streams). Physics + rendering are client side; the server decides the
 * triggers it alone knows (knockback, explosions, falls, commands) and holds mobs still while they tumble.
 */
@Mod(modid = PrideRagdolls.MODID, name = PrideRagdolls.NAME, version = PrideRagdolls.VERSION, acceptedMinecraftVersions = "[1.12.2]")
public class PrideRagdolls {
    public static final String MODID = "prideragdolls";
    public static final String NAME = "Pride Ragdolls";
    public static final String VERSION = "0.1.0";

    public static final SimpleNetworkWrapper NET = NetworkRegistry.INSTANCE.newSimpleChannel(MODID);
    /** set by the client side; keeps client classes out of the message handler */
    public static Consumer<MsgRagdoll> clientHandler = m -> { };

    @Mod.EventHandler
    public void preInit(FMLPreInitializationEvent e) {
        NET.registerMessage(MsgRagdoll.Handler.class, MsgRagdoll.class, 0, Side.CLIENT);
        NET.registerMessage(MsgSelf.Handler.class, MsgSelf.class, 1, Side.SERVER);
        MinecraftForge.EVENT_BUS.register(new ServerEvents());
        if (e.getSide().isClient()) com.pride.ragdolls.client.ClientRagdolls.init();
    }

    @Mod.EventHandler
    public void serverStarting(FMLServerStartingEvent e) {
        e.registerServerCommand(new CommandRagdoll());
    }

    @Mod.EventHandler
    public void serverStopped(FMLServerStoppedEvent e) {
        ServerEvents.TIMERS.clear();
    }
}
