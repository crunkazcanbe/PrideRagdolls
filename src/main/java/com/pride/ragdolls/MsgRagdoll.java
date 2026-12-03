package com.pride.ragdolls;

import io.netty.buffer.ByteBuf;
import net.minecraftforge.fml.common.network.simpleimpl.IMessage;
import net.minecraftforge.fml.common.network.simpleimpl.IMessageHandler;
import net.minecraftforge.fml.common.network.simpleimpl.MessageContext;

/** server -> client: entity goes ragdoll for N ticks, with an optional push (applied by the owning client for players) */
public class MsgRagdoll implements IMessage {
    public static final byte KNOCK = 0, EXPLODE = 1, FALL = 2, MANUAL = 3;
    public int entityId, ticks;
    public byte kind;
    public float vx, vy, vz;

    public MsgRagdoll() { }

    public MsgRagdoll(int entityId, int ticks, byte kind, double vx, double vy, double vz) {
        this.entityId = entityId; this.ticks = ticks; this.kind = kind;
        this.vx = (float) vx; this.vy = (float) vy; this.vz = (float) vz;
    }

    @Override public void fromBytes(ByteBuf b) {
        entityId = b.readInt(); ticks = b.readShort(); kind = b.readByte();
        vx = b.readFloat(); vy = b.readFloat(); vz = b.readFloat();
    }

    @Override public void toBytes(ByteBuf b) {
        b.writeInt(entityId); b.writeShort(Math.min(ticks, Short.MAX_VALUE)); b.writeByte(kind);
        b.writeFloat(vx); b.writeFloat(vy); b.writeFloat(vz);
    }

    public static class Handler implements IMessageHandler<MsgRagdoll, IMessage> {
        @Override public IMessage onMessage(MsgRagdoll m, MessageContext ctx) {
            PrideRagdolls.clientHandler.accept(m);
            return null;
        }
    }
}
