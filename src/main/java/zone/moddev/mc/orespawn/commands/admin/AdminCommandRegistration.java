package zone.moddev.mc.orespawn.commands.admin;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import zone.moddev.mc.orespawn.worldgen.WorldGeologyProfileManager;

/** Adds diagnostics without replacing the existing status, reload or explicit retrogen commands. */
public final class AdminCommandRegistration {
    private AdminCommandRegistration() { }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        LiteralArgumentBuilder<CommandSourceStack> root = Commands.literal("orespawn");
        for (String action : new String[]{"help", "chunk", "survey", "explain", "jobs", "cancel", "clearchunk", "undo"}) {
            int permission = action.equals("clearchunk") || action.equals("undo") ? 4 : 2;
            root.then(command(action, action, permission));
        }
        root.then(Commands.literal("status").then(command("verbose", "status verbose", 2)));
        root.then(Commands.literal("retrogen").requires(source -> source.hasPermission(2))
                .then(command("status", "retrogen status", 2)));
        dispatcher.register(root);
        for (String alias : new String[]{"clearchunk", "clearchunks"}) {
            if (dispatcher.getRoot().getChild(alias) == null)
                dispatcher.register(command(alias, "clearchunk", 4));
        }
    }

    private static LiteralArgumentBuilder<CommandSourceStack> command(String literal, String action, int permission) {
        return Commands.literal(literal).requires(source -> source.hasPermission(permission))
                .executes(context -> execute(context.getSource(), action))
                .then(Commands.argument("arguments", StringArgumentType.greedyString())
                        .suggests((context, builder) -> {
                            String remaining = builder.getRemaining();
                            int split = remaining.lastIndexOf(' ');
                            com.mojang.brigadier.suggestion.SuggestionsBuilder tail = builder.createOffset(
                                    builder.getStart() + split + 1);
                            java.util.Set<String> choices = new java.util.TreeSet<>(java.util.Arrays.asList(
                                    "--dimension", "--center", "--y", "--block", "preview", "confirm", "cancel", "backups"));
                            com.google.gson.JsonObject profile = WorldGeologyProfileManager.activeProfile().rootCopy();
                            if (action.equals("explain") && profile.has("ores"))
                                profile.getAsJsonObject("ores").entrySet().forEach(entry -> choices.add(entry.getKey()));
                            if (remaining.contains("--dimension"))
                                context.getSource().getServer().forgeGetWorldMap().values().forEach(
                                        world -> choices.add(world.dimension().location().toString()));
                            for (String choice : choices)
                                if (choice.startsWith(tail.getRemaining())) tail.suggest(choice);
                            return tail.buildFuture();
                        })
                        .executes(context -> execute(context.getSource(), action + " "
                                + StringArgumentType.getString(context, "arguments"))));
    }

    private static int execute(CommandSourceStack source, String command) throws CommandSyntaxException {
        try {
            return AdminCommands.handle(source.getServer(), AdminSource.from(source), command.split("\\s+")) ? 1 : 0;
        } catch (AdminFailure failure) {
            throw new SimpleCommandExceptionType(failure.message).create();
        }
    }

    public static void tick(net.minecraftforge.event.TickEvent.ServerTickEvent event) {
        if (event.phase == net.minecraftforge.event.TickEvent.Phase.END) {
            AdminJobs.pollExports();
            AdminJobs.tick();
        }
    }
    public static void unload(net.minecraftforge.event.world.WorldEvent.Unload event) { if (event.getWorld() instanceof net.minecraft.world.level.Level) AdminJobs.unload((net.minecraft.world.level.Level) event.getWorld()); }
    public static void stopped(net.minecraftforge.fmlserverevents.FMLServerStoppedEvent event) {
        AdminJobs.shutdown();
        AdminLighting.clear();

    }
}
