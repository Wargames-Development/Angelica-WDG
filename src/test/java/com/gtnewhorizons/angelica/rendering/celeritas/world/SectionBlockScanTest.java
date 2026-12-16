package com.gtnewhorizons.angelica.rendering.celeritas.world;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.Random;

import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.world.chunk.NibbleArray;
import org.junit.jupiter.api.Test;

class SectionBlockScanTest {
    private static final class TestBlock extends Block {
        int checks;
        int tileMeta = 15;

        TestBlock(boolean ticking) {
            super(Material.rock);
            setTickRandomly(ticking);
        }

        @Override
        public boolean hasTileEntity(int meta) {
            checks++;
            return meta == tileMeta;
        }
    }

    @Test
    void packedReadsMatchVanillaAndRejectCustomLayouts() {
        NibbleArray array = new NibbleArray(4096, 4);
        assertTrue(SectionBlockScan.isSectionArray(array));
        assertFalse(SectionBlockScan.isSectionArray(null));
        assertFalse(SectionBlockScan.isSectionArray(new NibbleArray(4096, 5)));
        assertFalse(SectionBlockScan.isSectionArray(new NibbleArray(2048, 4)));
        assertFalse(SectionBlockScan.isSectionArray(new NibbleArray(4096, 4) {}));

        new Random(42).nextBytes(array.data);
        for (int y = 0; y < 16; y++) {
            for (int z = 0; z < 16; z++) {
                for (int x = 0; x < 16; x++) {
                    assertEquals(array.get(x, y, z), SectionBlockScan.nibbleAt(array, y << 8 | z << 4 | x));
                }
            }
        }
    }

    @Test
    void recountResolvesEachDistinctNonzeroIdOnceAndResetsBetweenSections() {
        TestBlock air = new TestBlock(false);
        TestBlock solid = new TestBlock(false);
        TestBlock ticking = new TestBlock(true);
        Block[] registry = new Block[4096];
        Arrays.fill(registry, air);
        registry[1] = registry[256] = solid;
        registry[255] = registry[4095] = ticking;
        int[] reads = new int[4096];
        SectionBlockScan scan = new SectionBlockScan(id -> {
            reads[id]++;
            return registry[id];
        });
        byte[] low = new byte[4096];
        NibbleArray high = new NibbleArray(4096, 4);
        int[] ids = { 0, 1, 255, 256, 4095, 256, 1, 3500 };
        for (int i = 0; i < low.length; i++) {
            int id = ids[i % ids.length];
            low[i] = (byte) id;
            high.set(i & 15, i >>> 8, (i >>> 4) & 15, id >>> 8);
        }
        for (int i = 0; i < low.length; i++) {
            assertEquals(ids[i % ids.length], SectionBlockScan.idAt(low, high, i));
        }
        int counts = scan.recount(low, high, air);
        assertEquals(3072, counts & 0xffff);
        assertEquals(1024, counts >>> 16);
        assertEquals(5, Arrays.stream(reads).sum());
        assertEquals(0, reads[0]);

        registry[1] = ticking;
        Arrays.fill(low, (byte) 1);
        counts = scan.recount(low, null, air);
        assertEquals(4096, counts & 0xffff);
        assertEquals(4096, counts >>> 16);
        Arrays.fill(low, (byte) 0);
        assertEquals(0, scan.recount(low, null, air));
    }

    @Test
    void tileDiscoverySkipsOnlyRepeatedNegativeIdAndMetadataPairs() {
        TestBlock block = new TestBlock(false);
        SectionBlockScan scan = new SectionBlockScan(id -> block);
        NibbleArray high = new NibbleArray(4096, 4);
        scan.beginTileEntities(high);
        for (int i = 0; i < 4096; i++) {
            assertNull(scan.tileEntityBlock((i & 1) == 0 ? 255 : 4095, 0));
        }
        assertEquals(2, block.checks);
        assertSame(block, scan.tileEntityBlock(4095, 15));
        assertSame(block, scan.tileEntityBlock(4095, 15));
        assertNull(scan.tileEntityBlock(4095, 16));
        assertNull(scan.tileEntityBlock(4095, 16));
        assertEquals(6, block.checks);

        block.tileMeta = 0;
        scan.beginTileEntities(null);
        assertSame(block, scan.tileEntityBlock(255, 0));
        scan.beginTileEntities(high);
        assertSame(block, scan.tileEntityBlock(4095, 0));
    }

    @Test
    void nestedScansDoNotOverwriteOuterScratch() {
        SectionBlockScan first = SectionBlockScan.acquire();
        try (SectionBlockScan outer = first) {
            try (SectionBlockScan nested = SectionBlockScan.acquire()) {
                assertNotSame(outer, nested);
            }
            try (SectionBlockScan next = SectionBlockScan.acquire()) {
                assertNotSame(outer, next);
            }
        }
        try (SectionBlockScan reused = SectionBlockScan.acquire()) {
            assertSame(first, reused);
        }
    }
}
