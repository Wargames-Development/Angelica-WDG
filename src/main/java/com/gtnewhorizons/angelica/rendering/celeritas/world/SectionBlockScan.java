package com.gtnewhorizons.angelica.rendering.celeritas.world;

import java.util.Arrays;
import java.util.function.IntFunction;

import net.minecraft.block.Block;
import net.minecraft.world.chunk.NibbleArray;

/** Scratch for one vanilla section pass. Never carry registry answers across fills or callbacks into another scan. */
public final class SectionBlockScan implements AutoCloseable {
    private static final ThreadLocal<SectionBlockScan> LOCAL = ThreadLocal.withInitial(
        () -> new SectionBlockScan(Block::getBlockById));

    private final IntFunction<Block> lookup;
    // One entry per 12-bit ID. Recount uses contribution counts, tile discovery uses negative metadata masks.
    private final int[] palette = new int[4096];
    private boolean busy;
    private int previousId;
    private Block previousBlock;

    SectionBlockScan(IntFunction<Block> lookup) {
        this.lookup = lookup;
    }

    public static SectionBlockScan acquire() {
        SectionBlockScan scan = LOCAL.get();
        // A mod callback can trigger a nested scan on this same thread.
        if (scan.busy) scan = new SectionBlockScan(scan.lookup);
        scan.busy = true;
        return scan;
    }

    @Override
    public void close() {
        previousBlock = null;
        busy = false;
    }

    public static boolean isSectionArray(NibbleArray array) {
        return array != null && array.getClass() == NibbleArray.class && array.depthBits == 4
            && array.depthBitsPlusFour == 8 && array.data != null && array.data.length == 2048;
    }

    // Only for validated 16x16x16 storage. Even x is the low nibble, odd x the high nibble.
    public static int nibbleAt(NibbleArray array, int index) {
        return (array.data[index >>> 1] >>> ((index & 1) << 2)) & 15;
    }

    public static int idAt(byte[] low, NibbleArray high, int index) {
        int id = low[index] & 255;
        if (high != null) id |= nibbleAt(high, index) << 8;
        return id;
    }

    // A section holds at most 4096 blocks, so the low count cannot carry into the high count.
    public int recount(byte[] low, NibbleArray high, Block air) {
        Arrays.fill(palette, 0, high == null ? 256 : 4096, -1);
        palette[0] = 0;
        int counts = 0;
        for (int index = 0; index < low.length; index++) {
            final int id = idAt(low, high, index);
            int contribution = palette[id];
            if (contribution < 0) {
                final Block block = lookup.apply(id);
                contribution = block == air ? 0 : block.getTickRandomly() ? 0x10001 : 1;
                palette[id] = contribution;
            }
            counts += contribution;
        }
        return counts;
    }

    public void beginTileEntities(NibbleArray high) {
        Arrays.fill(palette, 0, high == null ? 256 : 4096, 0);
        previousId = -1;
        previousBlock = null;
    }

    /** Forge allows one block ID to provide a tile entity only for particular metadata values. */
    public Block tileEntityBlock(int id, int metadata) {
        final int bit = metadata >= 0 && metadata < 16 ? 1 << metadata : 0;
        if ((palette[id] & bit) != 0) return null;
        if (id != previousId) {
            previousBlock = lookup.apply(id);
            previousId = id;
        }
        if (previousBlock != null && previousBlock.hasTileEntity(metadata)) return previousBlock;
        palette[id] |= bit;
        return null;
    }
}
