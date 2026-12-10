package zone.moddev.mc.orespawn.commands.admin;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.world.entity.player.Player;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextComponent;
import net.minecraft.network.chat.TranslatableComponent;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.HoverEvent;

/** Keeps routine chat short while leaving exact commands and reports available. */
public final class AdminFeedback {
    private AdminFeedback() { }

    static Component action(String key, String command, ChatFormatting colour) {
        MutableComponent text = new TranslatableComponent("commands.orespawn." + key);
        text.setStyle(Style.EMPTY.applyFormats(colour, ChatFormatting.BOLD, ChatFormatting.UNDERLINE)
                .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, command))
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                        new TranslatableComponent("commands.orespawn.action_hint", command))));
        return text;
    }

    static String confirmation(String token, boolean undo, String backupId) {
        return undo ? "/orespawn undo " + backupId + " confirm " + token : "/orespawn clearchunk confirm " + token;
    }

    static Component details(String id) {
        return action("details", "/orespawn jobs " + id, ChatFormatting.AQUA);
    }

    static List<Component> previewLines(String id, String token, boolean undo, String backupId,
            String dimension, int cx, int cz, int minY, int maxY, int changes, int preserved) {
        List<Component> lines = new ArrayList<>();
        MutableComponent title = new TranslatableComponent("commands.orespawn.preview_title");
        title.withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD);
        lines.add(title);
        lines.add(new TranslatableComponent("commands.orespawn.preview_location", dimensionLabel(dimension), cx, cz, minY, maxY));
        lines.add(new TranslatableComponent("commands.orespawn." + (undo ? "preview_undo_counts" : "preview_clear_counts"), changes, preserved));
        MutableComponent warning = new TranslatableComponent("commands.orespawn." + (undo ? "preview_undo_warning" : "preview_warning"));
        warning.withStyle(ChatFormatting.YELLOW);
        lines.add(warning);
        MutableComponent expiry = new TranslatableComponent("commands.orespawn.preview_expiry");
        expiry.withStyle(ChatFormatting.GRAY);
        lines.add(expiry);
        MutableComponent buttons = new TextComponent("");
        buttons.append(action(undo ? "confirm_undo" : "confirm_clear", confirmation(token, undo, backupId), ChatFormatting.RED));
        buttons.append("  ").append(action("preview_cancel", "/orespawn clearchunk cancel " + token, ChatFormatting.GRAY));
        buttons.append("  ").append(details(id));
        lines.add(buttons);
        return lines;
    }

    public static void preview(AdminSource sender, String id, String token, boolean undo, String backupId,
            String dimension, int cx, int cz, int minY, int maxY, int changes, int preserved) {
        for (Component line : previewLines(id, token, undo, backupId, dimension, cx, cz, minY, maxY, changes, preserved)) sender.sendMessage(line);
        consoleCommand(sender, confirmation(token, undo, backupId));
    }

    static void started(AdminSource sender, String id) {
        sender.sendMessage(new TranslatableComponent("commands.orespawn.started", details(id)));
        consoleCommand(sender, "/orespawn jobs " + id);
    }

    static void completed(AdminSource sender, String id, int edited, boolean undo, String backupId, String dimension) {
        if (undo) sender.sendMessage(new TranslatableComponent("commands.orespawn.complete_undo", edited, details(id)));
        else {
            String command = "/orespawn undo " + backupId + " --dimension " + dimension;
            sender.sendMessage(new TranslatableComponent("commands.orespawn.complete_clear", edited,
                    action("undo_preview", command, ChatFormatting.AQUA), details(id)));
            consoleCommand(sender, command);
        }
    }

    static void result(AdminSource sender, String id, String status, String message) {
        String shortMessage = message.length() > 1024 ? message.substring(0, 1021) + "..." : message;
        sender.sendMessage(new TranslatableComponent("commands.orespawn.job_result", details(id), status, shortMessage));
        consoleCommand(sender, "/orespawn jobs " + id);
    }

    private static void consoleCommand(AdminSource sender, String command) {
        // Server consoles cannot click chat, so they still need a copyable command.
        if (!(sender.getCommandSenderEntity() instanceof Player)) sender.sendMessage(new TextComponent(command));
    }

    private static Component dimensionLabel(String dimension) {
        if ("minecraft:overworld".equals(dimension) || "minecraft:the_nether".equals(dimension) || "minecraft:the_end".equals(dimension))
            return new TranslatableComponent("value.orespawn.dimension." + dimension.substring("minecraft:".length()));
        return new TextComponent(dimension);
    }
}
