package com.pride.ragdolls;

import net.minecraft.command.CommandBase;
import net.minecraft.command.CommandException;
import net.minecraft.command.ICommandSender;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.TextComponentString;

import javax.annotation.Nullable;
import java.util.Collections;
import java.util.List;

/** /ragdoll [targets] [seconds] [power] - knock someone (or yourself) off their feet for fun */
public class CommandRagdoll extends CommandBase {
    @Override public String getName() { return "ragdoll"; }
    @Override public String getUsage(ICommandSender s) { return "/ragdoll [targets] [seconds] [power]"; }
    @Override public int getRequiredPermissionLevel() { return 2; }

    @Override
    public void execute(MinecraftServer server, ICommandSender sender, String[] args) throws CommandException {
        List<Entity> targets = args.length > 0 ? getEntityList(server, sender, args[0])
                : Collections.<Entity>singletonList(getCommandSenderAsPlayer(sender));
        int seconds = args.length > 1 ? parseInt(args[1], 1, 600) : 3;
        double power = args.length > 2 ? parseDouble(args[2], 0, 10) : 0.5;
        int n = 0;
        for (Entity e : targets) {
            if (!(e instanceof EntityLivingBase) || !RagdollConfig.allowed(e)) continue;
            double a = e.world.rand.nextDouble() * Math.PI * 2;
            double vx = Math.cos(a) * power, vy = power * 0.9, vz = Math.sin(a) * power;
            if (!(e instanceof EntityPlayer)) { e.motionX += vx; e.motionY += vy; e.motionZ += vz; e.velocityChanged = true; }
            ServerEvents.start((EntityLivingBase) e, seconds * 20, MsgRagdoll.MANUAL, vx, vy, vz);
            n++;
        }
        sender.sendMessage(new TextComponentString("Ragdolled " + n + " entit" + (n == 1 ? "y" : "ies") + "."));
    }

    @Override
    public List<String> getTabCompletions(MinecraftServer server, ICommandSender sender, String[] args, @Nullable BlockPos pos) {
        return args.length == 1 ? getListOfStringsMatchingLastWord(args, server.getOnlinePlayerNames()) : Collections.<String>emptyList();
    }

    @Override public boolean isUsernameIndex(String[] args, int index) { return index == 0; }
}
