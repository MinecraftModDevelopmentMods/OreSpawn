package zone.moddev.mc.orespawn.worldgen;
import static org.junit.jupiter.api.Assertions.*;
import java.util.Random;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.world.chunk.ChunkPrimer;
import org.junit.jupiter.api.Test;

class SurfacePrimerTest {
    @Test void preservesDryAndWetTopsIncludingAirRemovalResetAndRoof(){
        Bootstrap.register();
        NaturalTerrainSurface.SurfacePrimer actual=new NaturalTerrainSurface.SurfacePrimer();
        Random r=new Random(987123); IBlockState[] blocks={Blocks.STONE.getDefaultState(),Blocks.WATER.getDefaultState(),Blocks.AIR.getDefaultState(),Blocks.LAVA.getDefaultState()};
        for(int epoch=0;epoch<2;epoch++){
            ChunkPrimer expected=new ChunkPrimer();actual.reset();
            for(int i=0;i<20000;i++){
                int x=r.nextInt(16),z=r.nextInt(16),y=r.nextInt(256);
                IBlockState s=blocks[r.nextInt(4)];actual.setBlockState(x,y,z,s);expected.setBlockState(x,y,z,s);
            }
            short[] tops=actual.snapshot();
            for(int x=0;x<16;x++)for(int z=0;z<16;z++){
                int top=-1;for(int y=0;y<256;y++){IBlockState s=expected.getBlockState(x,y,z);
                    assertSame(s,actual.getBlockState(x,y,z));
                    if(s.getMaterial()!=Material.AIR)top=s.getMaterial().isLiquid()?-1:y;}
                assertEquals(top,tops[z*16+x]);
            }
        }
    }
}
