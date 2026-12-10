package zone.moddev.mc.orespawn.commands.admin;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.world.entity.Entity;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;

/** The small part of a command source that a running diagnostic job needs. */
public interface AdminSource {
    String getName();
    Entity getCommandSenderEntity();
    ServerLevel getEntityWorld();
    BlockPos getPosition();
    boolean canUseCommand(int level, String command);
    void sendMessage(Component message);

    static AdminSource from(CommandSourceStack source) {
        return new AdminSource() {
            public String getName() { return source.getTextName(); }
            public Entity getCommandSenderEntity() { return source.getEntity(); }
            public ServerLevel getEntityWorld() { return source.getLevel(); }
            public BlockPos getPosition() { return new BlockPos(source.getPosition()); }
            public boolean canUseCommand(int level, String command) { return source.hasPermission(level); }
            public void sendMessage(Component message) { source.sendSuccess(message, false); }
        };
    }
}
