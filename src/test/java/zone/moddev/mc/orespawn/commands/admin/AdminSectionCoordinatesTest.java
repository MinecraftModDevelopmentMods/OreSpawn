package zone.moddev.mc.orespawn.commands.admin;

import static org.junit.jupiter.api.Assertions.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.LevelChunkSection;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class AdminSectionCoordinatesTest {
    @BeforeAll static void bootstrap() { zone.moddev.mc.orespawn.test.Forge36TestBootstrap.registerVanilla(); }
    @Test void restoredSectionsKeepTheNativeSectionCoordinatesAndTickCounts() {
        LevelChunkSection[] sections = new LevelChunkSection[16];
        for (int index : new int[]{0, 1, 7, 15}) {
            LevelChunkSection section = AdminWorldAccess.section(sections, index);
            assertEquals(index * 16, section.bottomBlockY(), "Wrong saved Y would make a chunk unreadable");
            assertSame(section, AdminWorldAccess.section(sections, index));
            section.setBlockState(1, 2, 3, Blocks.GRASS_BLOCK.defaultBlockState());
            assertFalse(section.isEmpty()); assertTrue(section.isRandomlyTicking());
            section.setBlockState(1, 2, 3, Blocks.AIR.defaultBlockState());
            assertTrue(section.isEmpty()); assertFalse(section.isRandomlyTicking());
        }
    }
}
