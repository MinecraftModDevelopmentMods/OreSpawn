package zone.moddev.mc.orespawn.commands.admin;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.TranslatableComponent;

/** Keeps translated command failures intact until Brigadier displays them. */
final class AdminFailure extends RuntimeException {
    final Component message;
    AdminFailure(String key, Object... arguments) {
        super(key);
        message = new TranslatableComponent(key, arguments);
    }
}
