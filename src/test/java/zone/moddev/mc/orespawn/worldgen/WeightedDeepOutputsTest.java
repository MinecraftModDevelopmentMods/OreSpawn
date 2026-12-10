package zone.moddev.mc.orespawn.worldgen;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.Supplier;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import zone.moddev.mc.orespawn.init.OreSpawnPatterns;
import zone.moddev.mc.orespawn.test.Forge36TestBootstrap;

class WeightedDeepOutputsTest {

	@BeforeAll
	static void bootstrap() throws Exception {
		Forge36TestBootstrap.registerVanilla();
		var registry = OreSpawnPatterns.registry();
		if (registry == null) {
			var builder = new net.minecraftforge.registries.RegistryBuilder<>()
					.setName(zone.moddev.mc.orespawn.api.OreSpawnPatternRegistry.REGISTRY_NAME)
					.disableSaving().disableSync();
			Method create = builder.getClass().getDeclaredMethod("create"); create.setAccessible(true);
			registry = (net.minecraftforge.registries.IForgeRegistry) create.invoke(builder);
		}
		Field types = OreSpawnPatterns.class.getDeclaredField("TYPES"); types.setAccessible(true);
		Field entries = net.minecraftforge.registries.DeferredRegister.class.getDeclaredField("entries");
		entries.setAccessible(true);
		for (var entry : ((Map<?, ?>) entries.get(types.get(null))).entrySet()) {
			Object id = entry.getKey().getClass().getMethod("getId").invoke(entry.getKey());
			if (registry.getKeys().contains(id)) continue;
			Object value = ((Supplier<?>) entry.getValue()).get();
			Method register = java.util.Arrays.stream(net.minecraftforge.registries.IForgeRegistry.class.getMethods())
					.filter(m -> m.getName().equals("register") && !m.isVarArgs()
							&& (m.getParameterCount() == 2 ? m.getParameterTypes()[0].isInstance(id)
									&& m.getParameterTypes()[1].isInstance(value)
									: m.getParameterCount() == 1 && m.getParameterTypes()[0].isInstance(value)))
					.findFirst().orElseThrow();
			if (register.getParameterCount() == 2) register.invoke(registry, id, value);
			else {
				Method name = java.util.Arrays.stream(value.getClass().getMethods())
						.filter(m -> m.getName().equals("setRegistryName") && m.getParameterCount() == 1
								&& m.getParameterTypes()[0].isInstance(id)).findFirst().orElseThrow();
				name.invoke(value, id); register.invoke(registry, value);
			}
		}
	}

	@Test
	void missingDeepOverrideKeepsTheMixtureBelowZero() throws Exception {
		JsonObject ore = rule();
		ore.add("outputs", outputs(output("minecraft:iron_ore", 8, -64, 32),
				output("minecraft:gold_ore", 2, -64, 32)));
		for (Object path : paths(ore)) {
			for (int y : new int[] { -64, -32, -1, 0, 32 }) {
				assertSame(Blocks.GOLD_ORE.defaultBlockState(), select(path, y, new FixedRandom(0.9)));
			}
		}
	}

	@Test
	void singleAlternateAndHeightFilteredOutputsWorkAtNegativeY() throws Exception {
		JsonObject ore = rule();
		ore.add("outputs", outputs(output("minecraft:gold_ore", 1, -64, -1)));
		for (Object path : paths(ore)) {
			assertSame(Blocks.GOLD_ORE.defaultBlockState(), select(path, -1, new FixedRandom(0.1)));
			assertSame(Blocks.IRON_ORE.defaultBlockState(), select(path, 0, new FixedRandom(0.1)));
		}
		ore.add("outputs", outputs(output("minecraft:diamond_ore", 99, 0, 32),
				output("minecraft:gold_ore", 1, -64, -1)));
		for (Object path : paths(ore)) {
			assertSame(Blocks.GOLD_ORE.defaultBlockState(), select(path, -32, new FixedRandom(0.01)));
		}
	}

	@Test
	void explicitDeepBlockStillOverridesTheMixtureAtTheInclusiveCutoff() throws Exception {
		JsonObject ore = rule();
		ore.add("outputs", outputs(output("minecraft:gold_ore", 1, -64, 32)));
		for (String deep : new String[] { "minecraft:diamond_ore", "minecraft:iron_ore" }) {
			ore.addProperty("deep_output", deep);
			ore.addProperty("deep_output_max_y", -16);
			for (Object path : paths(ore)) {
				Random actual = new Random(918);
				assertSame(deep.contains("diamond") ? Blocks.DIAMOND_ORE.defaultBlockState()
						: Blocks.IRON_ORE.defaultBlockState(), select(path, -16, actual));
				assertEquals(new Random(918).nextLong(), actual.nextLong());
				assertSame(Blocks.GOLD_ORE.defaultBlockState(), select(path, -15, actual));
			}
		}
	}

	@Test
	void thresholdOnlyAndBlockOnlyOverridesKeepTheirOriginalMeaning() throws Exception {
		JsonObject ore = rule();
		ore.add("outputs", outputs(output("minecraft:gold_ore", 1, -64, 32)));
		ore.addProperty("deep_output_max_y", 12);
		for (Object path : paths(ore)) {
			assertSame(Blocks.IRON_ORE.defaultBlockState(), select(path, 12, new FixedRandom(0.1)));
			assertSame(Blocks.GOLD_ORE.defaultBlockState(), select(path, 13, new FixedRandom(0.1)));
		}
		ore.remove("deep_output_max_y");
		ore.addProperty("deep_output", "minecraft:diamond_ore");
		for (Object path : paths(ore)) {
			assertSame(Blocks.DIAMOND_ORE.defaultBlockState(), select(path, -1, new FixedRandom(0.1)));
			assertSame(Blocks.GOLD_ORE.defaultBlockState(), select(path, 0, new FixedRandom(0.1)));
		}
	}

	@Test
	void unchangedFallbacksKeepTheOriginalRandomSequence() throws Exception {
		JsonObject ore = rule();
		List<JsonArray> lists = new ArrayList<>();
		lists.add(null);
		lists.add(new JsonArray());
		lists.add(outputs(output("minecraft:iron_ore", 1, -64, 32)));
		lists.add(outputs(output("minecraft:iron_ore", 3, -64, 32), output("minecraft:iron_ore", 2, -8, 8)));
		lists.add(outputs(output("minecraft:gold_ore", 1, 0, 32)));
		for (JsonArray list : lists) {
			if (list == null) ore.remove("outputs"); else ore.add("outputs", list);
			for (Object path : paths(ore)) {
				Random actual = new Random(831), old = new Random(831);
				for (int y : new int[] { -64, -16, -1 }) {
					assertSame(Blocks.IRON_ORE.defaultBlockState(), select(path, y, actual));
				}
				assertEquals(old.nextLong(), actual.nextLong(), "unchanged negative-Y fallback must not draw");
			}
		}
	}

	@Test
	void positiveHeightSelectionKeepsEveryOriginalDraw() throws Exception {
		JsonObject ore = rule();
		ore.add("outputs", outputs(output("minecraft:iron_ore", 3, -64, 32),
				output("minecraft:gold_ore", 1, -64, 32)));
		for (Object path : paths(ore)) {
			Random actual = new Random(72), old = new Random(72);
			for (int i = 0; i < 2048; i++) {
				BlockState expected = old.nextDouble() * 4 <= 3 ? Blocks.IRON_ORE.defaultBlockState()
						: Blocks.GOLD_ORE.defaultBlockState();
				assertSame(expected, select(path, i % 33, actual));
			}
			assertEquals(old.nextLong(), actual.nextLong());
		}
	}

	@Test
	void implicitChoicesAreDeterministicAndLeaveOtherRulesRandomSequenceAlone() throws Exception {
		JsonObject ore = rule();
		ore.add("outputs", outputs(output("minecraft:iron_ore", 8, -64, 32),
				output("minecraft:gold_ore", 2, -64, 32)));
		Object baked = bakedRule(ore), bundle = selectedBundle(baked);
		Class<?> type = Class.forName(OreSpawnOreGeneration.class.getName() + "$PatternContext");
		var cursor = new net.minecraft.core.BlockPos.MutableBlockPos();
		var constructor = type.getDeclaredConstructor(net.minecraft.core.BlockPos.MutableBlockPos.class);
		constructor.setAccessible(true);
		Object context = constructor.newInstance(cursor);
		Random placement = new Random(198), original = new Random(198);
		put(context, "random", placement); put(context, "ore", baked); put(context, "worldSeed", 42L);
		Method choose = java.util.Arrays.stream(type.getDeclaredMethods())
				.filter(m -> m.getName().equals("randomForOutput")).findFirst().orElseThrow();
		choose.setAccessible(true);
		Object path = field(baked, "outputs").getClass().getSimpleName().equals("OreOutputs")
				? field(bundle, "outputs") : bundle;
		int gold = 0;
		for (int i = 0; i < 4096; i++) {
			cursor.set(i, -32, -i);
			Random choice = (Random) choose.invoke(context, -32, path);
			BlockState selected = select(path, -32, choice);
			assertSame(selected, select(path, -32, (Random) choose.invoke(context, -32, path)));
			if (selected == Blocks.GOLD_ORE.defaultBlockState()) gold++;
		}
		assertTrue(gold > 600 && gold < 1000, "expected the configured 20% gold mixture, got " + gold);
		assertEquals(original.nextLong(), placement.nextLong(), "later veins and rules must keep their stream");
		assertSame(placement, choose.invoke(context, 0, path), "positive Y keeps the original selector");
	}

	private static JsonObject rule() {
		JsonObject ore = new JsonObject();
		ore.addProperty("block", "minecraft:iron_ore");
		ore.addProperty("material", "test:material");
		JsonObject placement = new JsonObject();
		placement.addProperty("min_y", -64);
		placement.addProperty("max_y", 32);
		placement.addProperty("frequency", 1);
		placement.addProperty("quantity", 4);
		placement.addProperty("pattern", "orespawn:vein");
		placement.addProperty("placement_channel", "orespawn:standard");
		JsonArray hosts = new JsonArray(); hosts.add("minecraft:stone");
		placement.add("host_blocks", hosts);
		JsonObject dimensions = new JsonObject(); dimensions.add("minecraft:overworld", placement);
		ore.add("dimensions", dimensions);
		return ore;
	}

	private static JsonObject output(String block, double weight, int minY, int maxY) {
		JsonObject output = new JsonObject();
		output.addProperty("block", block); output.addProperty("weight", weight);
		output.addProperty("min_y", minY); output.addProperty("max_y", maxY);
		return output;
	}

	private static JsonArray outputs(JsonObject... entries) {
		JsonArray result = new JsonArray();
		for (JsonObject entry : entries) result.add(entry);
		return result;
	}

	private static Object bakedRule(JsonObject ore) throws Exception {
		JsonObject profile = new JsonObject(), ores = new JsonObject();
		ores.add("test:weighted", ore); profile.add("ores", ores);
		JsonObject policy = new JsonObject(), policies = new JsonObject();
		policy.addProperty("mode", "consolidated");
		JsonObject selected = new JsonObject(); selected.addProperty("test:weighted", 1);
		JsonObject placements = new JsonObject(); placements.addProperty("orespawn:standard", "test:weighted");
		policy.add("outputs", selected); policy.add("placement_sources", placements);
		policies.add("test:material|minecraft:overworld", policy);
		profile.add("ore_source_policies", policies);
		String original = profile.toString();
		Method configBake = java.util.Arrays.stream(GeomeConfig.class.getDeclaredMethods())
				.filter(m -> m.getName().equals("bake") && m.getParameterCount() == 2).findFirst().orElseThrow();
		configBake.setAccessible(true);
		Object dimension = Level.OVERWORLD.getClass().getMethod("identifier").invoke(Level.OVERWORLD);
		Object config = configBake.invoke(null, new JsonObject(), dimension);
		Method bake = java.util.Arrays.stream(OreSpawnOreGeneration.class.getDeclaredMethods())
				.filter(m -> m.getName().equals("bakeOres"))
				.sorted(java.util.Comparator.comparingInt(Method::getParameterCount)).findFirst().orElseThrow();
		bake.setAccessible(true);
		Object baked = bake.getParameterCount() == 2 ? bake.invoke(null, profile, config)
				: bake.invoke(null, profile, config, new HashMap<>(), new HashMap<>());
		assertEquals(original, profile.toString(), "baking must not change saved settings or management");
		Object[] rules = (Object[]) ((Map<?, ?>) field(baked, "byDimension")).get(Level.OVERWORLD);
		assertNotNull(rules); assertEquals(1, rules.length);
		return rules[0];
	}

	private static List<Object> paths(JsonObject ore) throws Exception {
		Object rule = bakedRule(ore);
		Object bundle = selectedBundle(rule);
		if (field(rule, "outputs").getClass().getSimpleName().equals("OreOutputs")) {
			return List.of(field(rule, "outputs"), field(bundle, "outputs"));
		}
		List<Object> paths = new ArrayList<>(); paths.add(bundle);
		for (Method method : rule.getClass().getDeclaredMethods()) {
			if (method.getName().equals("outputAt")) paths.add(rule);
		}
		return paths;
	}

	private static Object selectedBundle(Object rule) throws Exception {
		Method source = java.util.Arrays.stream(rule.getClass().getDeclaredMethods())
				.filter(m -> m.getName().equals("outputSource")).findFirst().orElseThrow();
		source.setAccessible(true);
		Object bundle = source.getParameterTypes()[1] == long.class
				? source.invoke(rule, 0L, 0L, 0) : source.invoke(rule, 0L, Level.OVERWORLD, 0L);
		assertNotNull(bundle, "the saved Ore Sources policy must select the rule's real output bundle");
		return bundle;
	}

	private static BlockState select(Object path, int y, Random random) throws Exception {
		Method method;
		if (path.getClass().getSimpleName().equals("OreOutputs")) {
			method = path.getClass().getDeclaredMethod("select", int.class, Random.class,
					net.minecraft.world.level.block.Block.class);
			method.setAccessible(true);
			return (BlockState) method.invoke(path, y, random, null);
		}
		method = path.getClass().getDeclaredMethod("outputAt", int.class, Random.class);
		method.setAccessible(true);
		return (BlockState) method.invoke(path, y, random);
	}

	private static void put(Object owner, String name, Object value) throws Exception {
		Field field = owner.getClass().getDeclaredField(name); field.setAccessible(true);
		field.set(owner, value);
	}

	private static Object field(Object owner, String name) throws Exception {
		Field field = owner.getClass().getDeclaredField(name); field.setAccessible(true);
		return field.get(owner);
	}

	private static final class FixedRandom extends Random {
		private final double value;
		FixedRandom(double value) { this.value = value; }
		@Override public double nextDouble() { return value; }
	}
}


