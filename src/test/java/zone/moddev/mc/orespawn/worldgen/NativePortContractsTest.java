package zone.moddev.mc.orespawn.worldgen;

import static org.junit.jupiter.api.Assertions.*;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.levelgen.feature.ConfiguredFeature;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.configurations.OreConfiguration;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import zone.moddev.mc.orespawn.test.Forge36TestBootstrap;
import zone.moddev.mc.orespawn.util.ConfiguredBlockState;

class NativePortContractsTest {
    @BeforeAll static void bootstrap() { Forge36TestBootstrap.registerVanilla(); }

    @Test void retainedLegacyMetadataDoesNotReinterpretFlattenedHostIds() throws Exception {
        JsonObject host = new JsonObject();
        host.addProperty("block", "minecraft:stone"); host.addProperty("metadata", 3);
        JsonArray hosts = new JsonArray(); hosts.add(host);
        Map<Block, Double> blocks = new IdentityHashMap<>();
        Map<BlockState, Double> exact = new IdentityHashMap<>();
        Method add = OreSpawnOreGeneration.class.getDeclaredMethod("addBlocks", Map.class, Map.class, com.google.gson.JsonElement.class);
        add.setAccessible(true); add.invoke(null, blocks, exact, hosts);
        assertEquals(java.util.Collections.singletonMap(Blocks.STONE, 1.0), blocks);
        assertTrue(exact.isEmpty(), "Existing 1.13 profiles used flattened IDs, not legacy variants");
    }

    @Test void exactPropertiesUseMinecraftValidationWithoutChangingTheDefinition() {
        JsonObject block = new JsonObject(); block.addProperty("block", "minecraft:oak_log");
        JsonObject properties = new JsonObject(); properties.addProperty("axis", "x");
        block.add("properties", properties);
        String original = block.toString();
        assertEquals(net.minecraft.core.Direction.Axis.X,
                ConfiguredBlockState.read(block).getValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.AXIS));
        assertEquals(original, block.toString());
        properties.addProperty("axis", "sideways");
        assertThrows(IllegalArgumentException.class, () -> ConfiguredBlockState.read(block));
    }

    @Test void oreGateDoesNotHideNativeStonePatchesFromTerrainReplacement() {
        ConfiguredFeature<?, ?> patch = Feature.ORE.configured(
                new OreConfiguration(new net.minecraft.world.level.levelgen.structure.templatesystem.TagMatchTest(net.minecraft.tags.BlockTags.BASE_STONE_OVERWORLD), Blocks.GRANITE.defaultBlockState(), 10))
                .decorated(net.minecraft.world.level.levelgen.placement.FeatureDecorator.NOPE.configured(net.minecraft.world.level.levelgen.feature.configurations.NoneDecoratorConfiguration.INSTANCE));
        List<java.util.function.Supplier<ConfiguredFeature<?, ?>>> features = new ArrayList<>(); features.add(() -> patch);
        assertTrue(VanillaOreFeatureGate.wrapFeatureList(features));
        assertTrue(StoneReplacer.removeVanillaMatchingStoneFeatures(features));
        assertTrue(features.isEmpty());
    }

    @Test void nestedNativeStoneContextsRestoreTheirOuterPass() {
        boolean outer = NativeStonePatchContext.enter(true, Blocks.GRANITE);
        try {
            assertTrue(NativeStonePatchContext.active());
            boolean inner = NativeStonePatchContext.enter(true, Blocks.IRON_ORE);
            assertFalse(NativeStonePatchContext.active());
            NativeStonePatchContext.restore(inner);
            assertTrue(NativeStonePatchContext.active());
        } finally { NativeStonePatchContext.restore(outer); }
        assertFalse(NativeStonePatchContext.active());
    }
    @Test void formationsRecogniseTheNativeDeepslateAndTuffSubstrateButNotOres() {
        for (Block block : new Block[]{Blocks.STONE, Blocks.GRANITE, Blocks.DIORITE, Blocks.ANDESITE, Blocks.DEEPSLATE, Blocks.TUFF})
            assertTrue(NaturalFormations.nativeStoneVariant(block.defaultBlockState()));
        for (Block block : new Block[]{Blocks.DIAMOND_ORE, Blocks.DEEPSLATE_COPPER_ORE, Blocks.SMOOTH_BASALT})
            assertFalse(NaturalFormations.nativeStoneVariant(block.defaultBlockState()));
    }
}
