package com.example.createphotonics.mixin;

import com.example.createphotonics.block.SolarPanelBlock;
import com.example.createphotonics.block.SolarPanelBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Axiom 兼容（二）：幕墙方块实体"同类型换状态"的直接写入。
 *
 * <p>Axiom 直写区块时，若位置上已有合法方块实体（幕墙都是同一个 {@code solar_panel} 方块实体类型，
 * 所以换色/改状态都走这条），它调 {@code be.setBlockState(newState)} +
 * {@code chunk.updateBlockEntityTicker(be)}，同样不触发 {@code onPlace}。
 * 在 {@code setBlockState} 的 TAIL 补登记一次刷新（客户端会被 {@code SolarPanelBlock#markDirty} 自己跳过）。
 */
@Mixin(BlockEntity.class)
public abstract class BlockEntityPanelRefreshMixin {

    @Inject(method = "setBlockState", at = @At("TAIL"))
    private void createPhotonics$afterExternalBlockStateChange(BlockState state, CallbackInfo ci) {
        if ((Object) this instanceof SolarPanelBlockEntity solar && solar.getLevel() != null) {
            SolarPanelBlock.onExternalPanelWrite(solar.getLevel(), solar.getBlockPos());
        }
    }
}
