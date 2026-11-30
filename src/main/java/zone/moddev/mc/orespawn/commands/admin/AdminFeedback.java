package zone.moddev.mc.orespawn.commands.admin;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.util.text.IFormattableTextComponent;
import net.minecraft.util.text.Style;
import net.minecraft.util.text.StringTextComponent;
import net.minecraft.util.text.TranslationTextComponent;
import net.minecraft.util.text.TextFormatting;
import net.minecraft.util.text.event.ClickEvent;
import net.minecraft.util.text.event.HoverEvent;

/** Keeps routine chat short while leaving exact commands and reports available. */
public final class AdminFeedback {
    private AdminFeedback() { }

    static ITextComponent action(String key, String command, TextFormatting colour) {
        IFormattableTextComponent text = new TranslationTextComponent("commands.orespawn." + key);
        text.setStyle(Style.EMPTY.applyFormats(colour, TextFormatting.BOLD, TextFormatting.UNDERLINE)
                .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, command))
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                        new TranslationTextComponent("commands.orespawn.action_hint", command))));
        return text;
    }

    static String confirmation(String token, boolean undo, String backupId) {
        return undo ? "/orespawn undo " + backupId + " confirm " + token : "/orespawn clearchunk confirm " + token;
    }

    static ITextComponent details(String id) {
        return action("details", "/orespawn jobs " + id, TextFormatting.AQUA);
    }

    static List<ITextComponent> previewLines(String id, String token, boolean undo, String backupId,
            String dimension, int cx, int cz, int minY, int maxY, int changes, int preserved) {
        List<ITextComponent> lines = new ArrayList<>();
        IFormattableTextComponent title = new TranslationTextComponent("commands.orespawn.preview_title");
        title.withStyle(TextFormatting.YELLOW, TextFormatting.BOLD);
        lines.add(title);
        lines.add(new TranslationTextComponent("commands.orespawn.preview_location", dimensionLabel(dimension), cx, cz, minY, maxY));
        lines.add(new TranslationTextComponent("commands.orespawn." + (undo ? "preview_undo_counts" : "preview_clear_counts"), changes, preserved));
        IFormattableTextComponent warning = new TranslationTextComponent("commands.orespawn." + (undo ? "preview_undo_warning" : "preview_warning"));
        warning.withStyle(TextFormatting.YELLOW);
        lines.add(warning);
        IFormattableTextComponent expiry = new TranslationTextComponent("commands.orespawn.preview_expiry");
        expiry.withStyle(TextFormatting.GRAY);
        lines.add(expiry);
        IFormattableTextComponent buttons = new StringTextComponent("");
        buttons.append(action(undo ? "confirm_undo" : "confirm_clear", confirmation(token, undo, backupId), TextFormatting.RED));
        buttons.append("  ").append(action("preview_cancel", "/orespawn clearchunk cancel " + token, TextFormatting.GRAY));
        buttons.append("  ").append(details(id));
        lines.add(buttons);
        return lines;
    }

    public static void preview(AdminSource sender, String id, String token, boolean undo, String backupId,
            String dimension, int cx, int cz, int minY, int maxY, int changes, int preserved) {
        for (ITextComponent line : previewLines(id, token, undo, backupId, dimension, cx, cz, minY, maxY, changes, preserved)) sender.sendMessage(line);
        consoleCommand(sender, confirmation(token, undo, backupId));
    }

    static void started(AdminSource sender, String id) {
        sender.sendMessage(new TranslationTextComponent("commands.orespawn.started", details(id)));
        consoleCommand(sender, "/orespawn jobs " + id);
    }

    static void completed(AdminSource sender, String id, int edited, boolean undo, String backupId, String dimension) {
        if (undo) sender.sendMessage(new TranslationTextComponent("commands.orespawn.complete_undo", edited, details(id)));
        else {
            String command = "/orespawn undo " + backupId + " --dimension " + dimension;
            sender.sendMessage(new TranslationTextComponent("commands.orespawn.complete_clear", edited,
                    action("undo_preview", command, TextFormatting.AQUA), details(id)));
            consoleCommand(sender, command);
        }
    }

    static void result(AdminSource sender, String id, String status, String message) {
        String shortMessage = message.length() > 1024 ? message.substring(0, 1021) + "..." : message;
        sender.sendMessage(new TranslationTextComponent("commands.orespawn.job_result", details(id), status, shortMessage));
        consoleCommand(sender, "/orespawn jobs " + id);
    }

    private static void consoleCommand(AdminSource sender, String command) {
        // Server consoles cannot click chat, so they still need a copyable command.
        if (!(sender.getCommandSenderEntity() instanceof PlayerEntity)) sender.sendMessage(new StringTextComponent(command));
    }

    private static ITextComponent dimensionLabel(String dimension) {
        if ("minecraft:overworld".equals(dimension) || "minecraft:the_nether".equals(dimension) || "minecraft:the_end".equals(dimension))
            return new TranslationTextComponent("value.orespawn.dimension." + dimension.substring("minecraft:".length()));
        return new StringTextComponent(dimension);
    }
}
