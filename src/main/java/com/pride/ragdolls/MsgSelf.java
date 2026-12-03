package com.pride.ragdolls;

import io.netty.buffer.ByteBuf;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.util.math.Vec3d;
import net.minecraftforge.fml.common.network.simpleimpl.IMessage;
import net.minecraftforge.fml.common.network.simpleimpl.IMessageHandler;
import net.minecraftforge.fml.common.network.simpleimpl.MessageContext;

/** client -> server: "ragdoll me" keybind */
public class MsgSelf implements IMessage {
    @Override public void fromBytes(ByteBuf b) { }
    @Override public void toBytes(ByteBuf b) { }

    public static class Handler implements IMessageHandler<MsgSelf, IMessage> {
        @Override public IMessage onMessage(MsgSelf m, MessageContext ctx) {
            EntityPlayerMP p = ctx.getServerHandler().player;
            p.getServerWorld().addScheduledTask(() -> {
                long now = p.world.getTotalWorldTime();
                if (now - p.getEntityData().getLong("prideragdolls:self") < 20) return;   // 1/s spam guard
                p.getEntityData().setLong("prideragdolls:self", now);
                Vec3d look = p.getLookVec();
                ServerEvents.start(p, 60, MsgRagdoll.MANUAL, -look.x * 0.5, 0.45, -look.z * 0.5);
            });
            return null;
        }
    }
}
