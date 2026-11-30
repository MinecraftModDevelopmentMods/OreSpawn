package zone.moddev.mc.orespawn.worldgen;

import java.util.Random;

import net.minecraft.util.math.BlockPos;
import net.minecraft.world.ISeedReader;
import net.minecraft.world.gen.ChunkGenerator;
import net.minecraft.world.gen.feature.IFeatureConfig;

/** Target-local adapter for the context object introduced by Minecraft 1.17. */
final class FeaturePlaceContext<FC extends IFeatureConfig> {
	private final ISeedReader level;
	private final ChunkGenerator chunkGenerator;
	private final Random random;
	private final BlockPos origin;
	private final FC config;

	FeaturePlaceContext(ISeedReader level, ChunkGenerator chunkGenerator, Random random,
			BlockPos origin, FC config) {
		this.level = level;
		this.chunkGenerator = chunkGenerator;
		this.random = random;
		this.origin = origin;
		this.config = config;
	}

	ISeedReader level() {
		return level;
	}

	ChunkGenerator chunkGenerator() {
		return chunkGenerator;
	}

	Random random() {
		return random;
	}

	BlockPos origin() {
		return origin;
	}

	FC config() {
		return config;
	}

    net.minecraft.world.chunk.IChunk decorationChunk() {
        if (level instanceof net.minecraft.world.gen.WorldGenRegion) {
            net.minecraft.world.gen.WorldGenRegion region = (net.minecraft.world.gen.WorldGenRegion) level;
            return region.getChunk(region.getCenterX(), region.getCenterZ());
        }
        return level.getChunk(origin.getX() >> 4, origin.getZ() >> 4,
                net.minecraft.world.chunk.ChunkStatus.EMPTY, false);
    }
}
