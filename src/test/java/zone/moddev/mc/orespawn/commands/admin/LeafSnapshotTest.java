package zone.moddev.mc.orespawn.commands.admin;

import static org.junit.jupiter.api.Assertions.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import zone.moddev.mc.orespawn.test.Forge36TestBootstrap;

class LeafSnapshotTest {
    @BeforeAll static void bootstrap() throws Exception { Forge36TestBootstrap.registerVanilla(); }

    @Test void protectedVanillaLeafDistanceDoesNotInvalidateAPreview() {
        for (net.minecraft.world.level.block.Block block : new net.minecraft.world.level.block.Block[] {
                Blocks.OAK_LEAVES, Blocks.BIRCH_LEAVES, Blocks.SPRUCE_LEAVES,
                Blocks.JUNGLE_LEAVES, Blocks.ACACIA_LEAVES, Blocks.DARK_OAK_LEAVES}) {
            BlockState leaf = block.defaultBlockState();
            assertEquals(DiagnosticStates.snapshotState(leaf.setValue(LeavesBlock.DISTANCE, 1), false),
                    DiagnosticStates.snapshotState(leaf.setValue(LeavesBlock.DISTANCE, 7), false));
        }
    }

    @Test void persistenceAndBlockChangesStillInvalidateTheSnapshot() {
        BlockState leaf = Blocks.OAK_LEAVES.defaultBlockState();
        assertNotEquals(DiagnosticStates.snapshotState(leaf.setValue(LeavesBlock.PERSISTENT, false), false),
                DiagnosticStates.snapshotState(leaf.setValue(LeavesBlock.PERSISTENT, true), false));
        assertNotEquals(DiagnosticStates.snapshotState(leaf, false),
                DiagnosticStates.snapshotState(Blocks.AIR.defaultBlockState(), false));
    }

    @Test void editableStatesAndReportsKeepTheirExactProperties() {
        BlockState leaf = Blocks.OAK_LEAVES.defaultBlockState().setValue(LeavesBlock.DISTANCE, 2);
        assertSame(leaf, DiagnosticStates.snapshotState(leaf, true));
        assertEquals(leaf, DiagnosticStates.resolve(DiagnosticStates.key(leaf)));
        assertSame(Blocks.STONE.defaultBlockState(), DiagnosticStates.snapshotState(Blocks.STONE.defaultBlockState(), false));
    }
}
