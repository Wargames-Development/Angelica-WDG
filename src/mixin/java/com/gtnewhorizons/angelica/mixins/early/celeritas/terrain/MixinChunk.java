package com.gtnewhorizons.angelica.mixins.early.celeritas.terrain;

import java.util.Map;

import net.minecraft.block.Block;
import net.minecraft.world.chunk.NibbleArray;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.ChunkPosition;
import net.minecraft.world.World;
import net.minecraft.world.biome.BiomeGenBase;
import net.minecraft.world.biome.WorldChunkManager;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.gtnewhorizon.gtnhlib.hash.Fnv1a64;
import com.gtnewhorizons.angelica.compat.ModStatus;
import com.gtnewhorizons.angelica.event.ChunkBiomeDataChangedEvent;
import com.gtnewhorizons.angelica.mixins.interfaces.IChunkTileEntityMapHolder;
import com.gtnewhorizons.angelica.rendering.RenderThreadContext;
import com.gtnewhorizons.angelica.rendering.celeritas.world.SectionBlockScan;
import com.gtnewhorizons.angelica.rendering.celeritas.world.WorldSlice;
import com.gtnewhorizons.angelica.utils.AwaitingDescriptor;
import com.gtnewhorizons.angelica.utils.ConcurrentTileEntityMap;

@Mixin(Chunk.class)
public abstract class MixinChunk implements IChunkTileEntityMapHolder {

    @Shadow public Map<ChunkPosition, TileEntity> chunkTileEntityMap;
    @Shadow public World worldObj;
    @Shadow private ExtendedBlockStorage[] storageArrays;
    @Final @Shadow public int xPosition;
    @Final @Shadow public int zPosition;

    @Shadow public abstract void addTileEntity(TileEntity te);

    @Shadow public abstract BiomeGenBase getBiomeGenForWorldCoords(int x, int z, WorldChunkManager wcm);

    @Unique private long angelica$biomeHash;
    @Unique private boolean angelica$biomeHashValid;

    @Redirect(method = "generateHeightMap", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/chunk/Chunk;getBlock(III)Lnet/minecraft/block/Block;"), require = 0)
    private Block angelica$skipUnusedHeightMapLookup(Chunk chunk, int x, int y, int z) {
        if (chunk.worldObj.isRemote && chunk.getClass() == Chunk.class
            && !ModStatus.isCubicChunksLoaded && !ModStatus.isChunkAPILoaded
            && !ModStatus.isNEIDLoaded && !ModStatus.isEIDLoaded) {
            // Vanilla discards this local. Forge's following opacity call still does
            // its own block lookup and queries the block with full world context.
            return null;
        }
        return chunk.getBlock(x, y, z);
    }

    @Inject(method = "<init>", at = @At("TAIL"))
    private void angelica$wrapTEMapIfNeeded(CallbackInfo ci) {
        // Wrap the cubic chunks map, since it uses a custom map
        if (ModStatus.isCubicChunksLoaded) {
            this.chunkTileEntityMap = new ConcurrentTileEntityMap(this.chunkTileEntityMap);
        } else {
            this.chunkTileEntityMap = new ConcurrentTileEntityMap();
        }
    }

    @Override
    public ConcurrentTileEntityMap angelica$getConcurrentTEMap() {
        return (ConcurrentTileEntityMap) this.chunkTileEntityMap;
    }

    @Redirect(method = "getTileEntityUnsafe", at = @At(value = "INVOKE", target = "Ljava/util/Map;get(Ljava/lang/Object;)Ljava/lang/Object;"), remap = false)
    private Object angelica$redirectGetTEUnsafe(Map<ChunkPosition, TileEntity> map, Object key) {
        return angelica$snapshotFirst(map, key);
    }

    @Redirect(method = "func_150806_e", at = @At(value = "INVOKE", target = "Ljava/util/Map;get(Ljava/lang/Object;)Ljava/lang/Object;"))
    private Object angelica$redirectGetTEFunc(Map<ChunkPosition, TileEntity> map, Object key) {
        return angelica$snapshotFirst(map, key);
    }

    @Unique
    private Object angelica$snapshotFirst(Map<ChunkPosition, TileEntity> map, Object key) {
        final WorldSlice slice = RenderThreadContext.get();
        if (slice != null) {
            final ChunkPosition pos = (ChunkPosition) key;
            final TileEntity te = slice.getTileEntity((this.xPosition << 4) + pos.chunkPosX, pos.chunkPosY, (this.zPosition << 4) + pos.chunkPosZ);
            if (te != null) return te;
        }
        return map.get(key);
    }

    @Redirect(method = "func_150806_e", at = @At(value = "INVOKE", target = "Lnet/minecraft/block/Block;hasTileEntity(I)Z"), remap = false)
    private boolean angelica$noWorkerTileEntityCreation(Block block, int meta) {
        if (RenderThreadContext.hasWorldSlice()) return false;
        return block.hasTileEntity(meta);
    }

    @Redirect(method = "func_150806_e", at = @At(value = "INVOKE", target = "Ljava/util/Map;remove(Ljava/lang/Object;)Ljava/lang/Object;"))
    private Object angelica$deferRemoveFunc150806e(Map<ChunkPosition, TileEntity> map, Object key) {
        return angelica$deferRemoveImpl(map, key);
    }

    @Redirect(method = "getTileEntityUnsafe", at = @At(value = "INVOKE", target = "Ljava/util/Map;remove(Ljava/lang/Object;)Ljava/lang/Object;"), remap = false)
    private Object angelica$deferRemoveGetTEUnsafe(Map<ChunkPosition, TileEntity> map, Object key) {
        return angelica$deferRemoveImpl(map, key);
    }

    @Redirect(method = "removeInvalidTileEntity", at = @At(value = "INVOKE", target = "Ljava/util/Map;remove(Ljava/lang/Object;)Ljava/lang/Object;"), remap = false)
    private Object angelica$deferRemoveInvalidTE(Map<ChunkPosition, TileEntity> map, Object key) {
        return angelica$deferRemoveImpl(map, key);
    }

    private Object angelica$deferRemoveImpl(Map<ChunkPosition, TileEntity> map, Object key) {
        if (!RenderThreadContext.hasWorldSlice()) return map.remove(key);
        ((ConcurrentTileEntityMap) map).queueInvalidation((ChunkPosition) key);
        return null;
    }

    @Inject(method = "fillChunk", at = @At("RETURN"))
    private void angelica$createTileEntities(byte[] data, int primaryBitMask, int addBitMask, boolean groundUp, CallbackInfo ci) {
        if (primaryBitMask == 0) return;
        final ConcurrentTileEntityMap tileEntities = (ConcurrentTileEntityMap) this.chunkTileEntityMap;
        tileEntities.writeLock();
        try (SectionBlockScan scan = SectionBlockScan.acquire()) {
            final boolean hasExistingTEs = !tileEntities.isEmpty();

            for (int sectionY = 0; sectionY < this.storageArrays.length; sectionY++) {
                if ((primaryBitMask & (1 << sectionY)) == 0) continue;

                final ExtendedBlockStorage section = this.storageArrays[sectionY];
                if (section == null) continue;
                // Raw IDs are safe for vanilla storage. Keep virtual lookups for custom sections.
                final boolean vanillaStorage = section.getClass() == ExtendedBlockStorage.class;
                if (vanillaStorage && section.isEmpty()) continue;
                final boolean rawIds = vanillaStorage && !ModStatus.isNEIDLoaded && !ModStatus.isEIDLoaded
                    && !ModStatus.isMetadataExtended && !ModStatus.isCubicChunksLoaded && !ModStatus.isChunkAPILoaded;
                final byte[] lowIds = rawIds ? section.getBlockLSBArray() : null;
                final NibbleArray highIds = rawIds ? section.getBlockMSBArray() : null;
                final NibbleArray metadata = rawIds ? section.getMetadataArray() : null;
                final boolean usePalette = lowIds != null && lowIds.length == 4096 && SectionBlockScan.isSectionArray(metadata)
                    && (highIds == null || SectionBlockScan.isSectionArray(highIds));
                if (usePalette) scan.beginTileEntities(highIds);

                final int baseY = sectionY << 4;
                for (int index = 0; index < 4096; index++) {
                    final int x = index & 15;
                    final int z = (index >> 4) & 15;
                    final int y = index >> 8;
                    final Block block;
                    final int meta;
                    if (usePalette) {
                        final int id = SectionBlockScan.idAt(lowIds, highIds, index);
                        if (id == 0) continue;
                        meta = SectionBlockScan.nibbleAt(metadata, index);
                        block = scan.tileEntityBlock(id, meta);
                        if (block == null) continue;
                    } else {
                        block = section.getBlockByExtId(x, y, z);
                        if (block == null) continue;
                        meta = section.getExtBlockMetadata(x, y, z);
                        if (!block.hasTileEntity(meta)) continue;
                    }
                    final int worldY = baseY + y;
                    if (hasExistingTEs) {
                        final ChunkPosition pos = new ChunkPosition(x, worldY, z);
                        final TileEntity existing = tileEntities.get(pos);
                        if (existing != null && !existing.isInvalid()) continue;
                    }
                    final TileEntity te = block.createTileEntity(this.worldObj, meta);
                    if (te != null) {
                        te.xCoord = (this.xPosition << 4) + x;
                        te.yCoord = worldY;
                        te.zCoord = (this.zPosition << 4) + z;
                        AwaitingDescriptor.begin(te);
                        this.addTileEntity(te);
                    }
                }
            }
        } finally {
            tileEntities.writeUnlock();
        }
    }

    @Inject(method = "fillChunk", at = @At("RETURN"))
    private void angelica$onBiomesFilled(byte[] data, int primaryBitMask, int addBitMask, boolean groundUp, CallbackInfo ci) {
        if (!groundUp || !this.worldObj.isRemote) return;
        final long hash = angelica$hashBiomes();
        if (!this.angelica$biomeHashValid) {
            this.angelica$biomeHashValid = true;
            this.angelica$biomeHash = hash;
            return;
        }
        if (hash == this.angelica$biomeHash) return;
        this.angelica$biomeHash = hash;
        ChunkBiomeDataChangedEvent.post(this.xPosition, this.zPosition);
    }

    @Unique
    private long angelica$hashBiomes() {
        final WorldChunkManager wcm = this.worldObj.getWorldChunkManager();
        long hash = Fnv1a64.initialState();
        for (int z = 0; z < 16; z++) {
            for (int x = 0; x < 16; x++) {
                hash = Fnv1a64.hashStep(hash, getBiomeGenForWorldCoords(x, z, wcm).biomeID);
            }
        }
        return hash;
    }
}
