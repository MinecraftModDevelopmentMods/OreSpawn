package zone.moddev.mc.orespawn.commands;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.tree.ArgumentCommandNode;
import com.mojang.serialization.JsonOps;
import net.minecraft.commands.CommandPermissionLevels;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.IntegerArgument;
import net.minecraft.commands.arguments.SerializableArgument;
import net.minecraft.server.permissions.PermissionCheck;
import net.minecraft.server.permissions.PermissionProviderCheck;
import net.minecraft.server.permissions.PermissionSet;
import net.minecraft.server.permissions.Permissions;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import org.junit.jupiter.api.Test;

class OreSpawnCommandsTest {
	@Test
	void retrogenRadiusHasANativeSerializableTypeAndKeepsItsBounds() throws CommandSyntaxException {
		CommandDispatcher<CommandSourceStack> dispatcher = new CommandDispatcher<>();
		OreSpawnCommands.register(new RegisterCommandsEvent(dispatcher, Commands.CommandSelection.ALL, null));
		var radius = (ArgumentCommandNode<CommandSourceStack, ?>) dispatcher.getRoot()
				.getChild("orespawn").getChild("retrogen").getChild("radius");
		assertSame(IntegerArgument.TYPE, SerializableArgument.unwrapOrThrow(radius.getType()).type());
		assertEquals(0, radius.getType().parse(new StringReader("0")));
		assertEquals(32, radius.getType().parse(new StringReader("32")));
		assertThrows(CommandSyntaxException.class, () -> radius.getType().parse(new StringReader("-1")));
		assertThrows(CommandSyntaxException.class, () -> radius.getType().parse(new StringReader("33")));
	}

	@Test
	void maintenancePermissionsSerializeWithoutChangingWhoCanUseThem() {
		CommandDispatcher<CommandSourceStack> dispatcher = new CommandDispatcher<>();
		OreSpawnCommands.register(new RegisterCommandsEvent(dispatcher, Commands.CommandSelection.ALL, null));
		var root = dispatcher.getRoot().getChild("orespawn");
		assertTrue(root.getChild("status").getRequirement().test(null));
		for (String name : new String[] {"reload", "retrogen", "dump-biomes"}) {
			var requirement = assertInstanceOf(PermissionProviderCheck.class,
					root.getChild(name).getRequirement());
			PermissionCheck check = requirement.test();
			assertSame(CommandPermissionLevels.LEVEL_GAMEMASTERS, check);
			assertFalse(check.check(PermissionSet.NO_PERMISSIONS));
			assertFalse(check.check(permission -> permission.equals(Permissions.COMMANDS_MODERATOR)));
			assertTrue(check.check(permission -> permission.equals(Permissions.COMMANDS_GAMEMASTER)));
			assertTrue(PermissionCheck.CODEC.encodeStart(JsonOps.INSTANCE, check).result().isPresent());
		}
	}
}
