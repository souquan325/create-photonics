package com.example.createphotonics.mixin;

import com.example.createphotonics.block.SolarPanelBlock;
import com.example.createphotonics.block.SolarPanelBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Axiom 兼容（一）：补上"绕过 {@code Level#setBlock} 的直接区块写入"里对幕墙的刷新登记。
 *
 * <p>Axiom 的 {@code AxiomServerboundSetBlock#setWithoutUpdates} 不走 {@code LevelChunk#setBlockState}，
 * 而是直接改区块段，然后自己调 {@code LevelChunk} 的方块实体管理方法：
 * <ul>
 *   <li>新方块实体：{@code chunk.addAndRegisterBlockEntity(be)}（不触发 {@code onPlace}）→ 这里 TAIL 补登记；</li>
 *   <li>删除方块实体：{@code chunk.removeBlockEntity(pos)}（不触发 {@code onRemove}）→ 这里 HEAD 补做清理与邻位登记。</li>
 * </ul>
 * "同类型换状态"的既有方块实体走 {@code BlockEntity#setBlockState}，见
 * {@link BlockEntityPanelRefreshMixin}。
 *
 * <p>普通原版/本模组路径也会经过这两个方法（{@code onPlace}/{@code onRemove} 已经登记过），
 * 重复登记进的是同一个集合，且 flush 期间会被 {@code duringFlush} 抑制，因此无副作用。
 */
@Mixin(LevelChunk.class)
public abstract class LevelChunkPanelRefreshMixin {

    /** Axiom 直接写入幕墙后：方块实体刚注册完（区块段里已经是新状态）→ 以该位置为种子补登记一次刷新。 */
    @Inject(method = "addAndRegisterBlockEntity", at = @At("TAIL"))
    private void createPhotonics$afterExternalBlockEntityAdd(BlockEntity be, CallbackInfo ci) {
        if (be instanceof SolarPanelBlockEntity solar && solar.getLevel() != null) {
            SolarPanelBlock.onExternalPanelWrite(solar.getLevel(), solar.getBlockPos());
        }
    }

    /** Axiom 直接删幕墙前：此刻旧方块实体还在，据此判断是不是幕墙，补做 onRemove 的清理与邻位登记。 */
    @Inject(method = "removeBlockEntity", at = @At("HEAD"))
    private void createPhotonics$beforeExternalBlockEntityRemove(BlockPos pos, CallbackInfo ci) {
        BlockEntity be = ((LevelChunk) (Object) this).getBlockEntity(pos);
        if (be instanceof SolarPanelBlockEntity solar && solar.getLevel() != null) {
            SolarPanelBlock.onExternalPanelRemoval(solar.getLevel(), pos);
        }
    }
}
