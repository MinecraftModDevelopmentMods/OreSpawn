package zone.moddev.mc.orespawn.commands.admin;

import net.minecraft.command.CommandSource;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.world.server.ServerWorld;

/** The small part of a command source that a running diagnostic job needs. */
public interface AdminSource {
    String getName();
    Entity getCommandSenderEntity();
    ServerWorld getEntityWorld();
    BlockPos getPosition();
    boolean canUseCommand(int level, String command);
    void sendMessage(ITextComponent message);

    static AdminSource from(CommandSource source) {
        return new AdminSource() {
            public String getName() { return source.getTextName(); }
            public Entity getCommandSenderEntity() { return source.getEntity(); }
            public ServerWorld getEntityWorld() { return source.getLevel(); }
            public BlockPos getPosition() { return new BlockPos(source.getPosition()); }
            public boolean canUseCommand(int level, String command) { return source.hasPermission(level); }
            public void sendMessage(ITextComponent message) { source.sendSuccess(message, false); }
        };
    }
}
