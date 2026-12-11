package zone.moddev.mc.orespawn.worldgen;

import java.util.LinkedHashMap;
import java.util.Map;
import java.lang.ref.WeakReference;
import net.minecraft.block.state.IBlockState;
import net.minecraft.block.material.Material;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.ChunkPrimer;
import net.minecraft.world.gen.ChunkProviderOverworld;
import net.minecraft.init.Blocks;
import java.util.Arrays;

/** Bounded height cache; never calls provideChunk or generates a neighbouring world chunk. */
final class NaturalTerrainSurface {
    private final WeakReference<WorldServer> world;
    private final Map<Long, short[]> cache = new LinkedHashMap<Long, short[]>(128, .75F, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<Long, short[]> e) { return size() > 512; }
    };
    private Map<Long, short[]> fastCache;
    NaturalTerrainSurface(WorldServer world) { this.world = new WeakReference<>(world); }
    private SurfacePrimer scratch;

    static ChunkProviderOverworld nativeGenerator(WorldServer world) {
        net.minecraft.world.chunk.IChunkGenerator generator = world.getChunkProvider().chunkGenerator;
        // Amplified, Large Biomes and Customized use this same implementation.
        // Subclasses may change population order or lake geometry, so exclude them.
        return generator != null && generator.getClass() == ChunkProviderOverworld.class
                ? (ChunkProviderOverworld) generator : null;
    }

    synchronized int at(int x, int z) { return at(x, z, false); }

    synchronized int at(int x, int z, boolean accelerated) {
        WorldServer world = this.world.get();
        if (world == null) return -1;
        ChunkProviderOverworld generator = nativeGenerator(world);
        if (generator == null) return -1;
        int cx = x >> 4, cz = z >> 4;
        long key = ((long) cx << 32) ^ (cz & 0xffffffffL);
        // A legacy planner never reads the optional prediction cache, even
        // when newer and older deposit rules are active in the same profile.
        if (accelerated && fastCache == null) fastCache = new LinkedHashMap<Long, short[]>(128, .75F, true) {
            @Override protected boolean removeEldestEntry(Map.Entry<Long, short[]> e) { return size() > 512; }
        };
        Map<Long, short[]> selected = accelerated ? fastCache : cache;
        short[] heights = selected.get(key);
        if (heights == null) {
            if (accelerated) {
                heights = cache.get(key);
                if (heights == null) heights = NativeDryHeightLattice.sample(world, cx, cz);
            }
            if (heights == null) {
                if(scratch==null)scratch=new SurfacePrimer();
                scratch.reset();
                generator.setBlocksInChunk(cx,cz,scratch);
                heights=scratch.snapshot();
            }
            selected.put(key, heights);
        }
        return heights[(z & 15) * 16 + (x & 15)];
    }
    /** Only used by the exact vanilla base fill, which reads/writes individual
     * cells. Keep canonical block states directly; a survey needs no conversion
     * into a registered chunk palette, no structures and no persistent chunk. */
    static final class SurfacePrimer extends ChunkPrimer {
        private final IBlockState[] states=new IBlockState[65536];
        private final short[] top=new short[256];
        SurfacePrimer(){reset();}
        void reset(){Arrays.fill(states,null);Arrays.fill(top,(short)-1);}
        @Override public IBlockState getBlockState(int x,int y,int z){
            IBlockState s=states[(((z<<4)|x)<<8)|y];return s==null?Blocks.AIR.getDefaultState():s;
        }
        @Override public void setBlockState(int x,int y,int z,IBlockState state){
            int col=(z<<4)|x,idx=(col<<8)|y;
            states[idx]=state;
            if(state!=null&&state.getMaterial()!=Material.AIR){if(y>top[col])top[col]=(short)y;}
            else if(y==top[col]){
                while(--y>=0){IBlockState s=states[(col<<8)|y];if(s!=null&&s.getMaterial()!=Material.AIR)break;}
                top[col]=(short)y;
            }
        }
        short[] snapshot(){
            short[] result=top.clone();for(int c=0;c<256;c++)if(result[c]>=0
                    &&states[(c<<8)|result[c]].getMaterial().isLiquid())result[c]=-1;
            return result;
        }
    }
}
