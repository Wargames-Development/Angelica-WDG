package com.gtnewhorizons.angelica.mixins.early.celeritas.terrain;

import com.gtnewhorizons.angelica.compat.ModStatus;
import com.gtnewhorizons.angelica.rendering.celeritas.world.SectionBlockScan;
import net.minecraft.init.Blocks;
import net.minecraft.world.chunk.NibbleArray;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ExtendedBlockStorage.class)
public abstract class MixinExtendedBlockStorage {
    @Shadow private byte[] blockLSBArray;
    @Shadow private NibbleArray blockMSBArray;
    @Shadow private int blockRefCount;
    @Shadow private int tickRefCount;

    @Inject(method = "removeInvalidBlocks", at = @At("HEAD"), cancellable = true)
    private void angelica$recountSection(CallbackInfo ci) {
        if (!ExtendedBlockStorage.class.equals(getClass()) || ModStatus.isNEIDLoaded || ModStatus.isEIDLoaded
                || ModStatus.isCubicChunksLoaded || ModStatus.isChunkAPILoaded
                || blockLSBArray == null || blockLSBArray.length != 4096
                || (blockMSBArray != null && !SectionBlockScan.isSectionArray(blockMSBArray))) return;
        try (SectionBlockScan scan = SectionBlockScan.acquire()) {
            final int counts = scan.recount(blockLSBArray, blockMSBArray, Blocks.air);
            blockRefCount = counts & 0xFFFF;
            tickRefCount = counts >>> 16;
        }
        ci.cancel();
    }
}
