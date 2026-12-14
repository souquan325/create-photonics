package com.example.createphotonics.block;

import com.simibubi.create.content.kinetics.mechanicalArm.ArmBlockEntity;
import com.simibubi.create.content.kinetics.mechanicalArm.ArmInteractionPoint;
import com.simibubi.create.content.kinetics.mechanicalArm.ArmInteractionPointType;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.items.IItemHandler;
import org.jetbrains.annotations.Nullable;

/**
 * 机械臂对刀片电池簇框架的交互点。
 *
 * <h2>为什么只覆写 getHandler</h2>
 * {@code ArmInteractionPoint} 的 {@code insert} / {@code extract} 都基于
 * {@code protected IItemHandler getHandler(...)}（已用 javap 确认），所以规则只写一处即可，
 * 不必复刻 Create 的 {@code ItemHandlerHelper}。
 *
 * <h2>两条规则（池化语义）</h2>
 * <ul>
 *   <li><b>放入</b>：物品自带电量 &gt; 50%（{@link BladeBatteryFrameBlock#DEPOSIT_ABOVE}）</li>
 *   <li><b>取出</b>：框架<b>平均每片</b> ≤ 5%（{@link BladeBatteryFrameBlock#TAKE_BELOW}），
 *       取出量 = {@code total − (n−1)·(total/n)}，这样剩余平均不变，才能连续收走 8 片</li>
 * </ul>
 * 两者天然互斥（≤5% 不满足 &gt;50%），手臂不会把刚取出的又塞回去。
 *
 * <p><b>这两条只管机械臂。</b>玩家潜行取出走 {@code BlockState#useWithoutItem} →
 * {@code BladeBatteryFrameBlockEntity#canTakeByPlayer()}，**不看电量** —— 与装入侧
 * "50% 只属于机械臂"同一口径（见 {@code BladeBatteryFrameBlock#useItemOn}）。
 */
public final class BladeFrameArmPoint {

    private BladeFrameArmPoint() {
    }

    public static class Type extends ArmInteractionPointType {
        @Override
        public boolean canCreatePoint(Level level, BlockPos pos, BlockState state) {
            return state.is(ModBlocks.BLADE_BATTERY_FRAME.get());
        }

        @Override
        public ArmInteractionPoint createPoint(Level level, BlockPos pos, BlockState state) {
            return new Point(this, level, pos, state);
        }
    }

    /** 供用例直接构造视图；生产路径是 {@link Point#getHandler} */
    public static IItemHandler viewFor(BladeBatteryFrameBlockEntity be) {
        return new View(be);
    }

    public static class Point extends ArmInteractionPoint {
        Point(ArmInteractionPointType type, Level level, BlockPos pos, BlockState state) {
            super(type, level, pos, state);
        }

        @Override
        protected @Nullable IItemHandler getHandler(ArmBlockEntity arm) {
            if (level.getBlockEntity(pos) instanceof BladeBatteryFrameBlockEntity be) {
                return new View(be);
            }
            return null;      // 方块没了：当成没有物品栏，手臂会自己移开
        }
    }

    /** 只读视图 + 两条规则；不改数据，改数据全部委托给方块实体 */
    static final class View implements IItemHandler {
        private final BladeBatteryFrameBlockEntity be;

        View(BladeBatteryFrameBlockEntity be) {
            this.be = be;
        }

        @Override
        public int getSlots() {
            return BladeBatteryFrameBlockEntity.MAX_MODULES;
        }

        @Override
        public ItemStack getStackInSlot(int slot) {
            if (slot < 0 || slot >= be.modules()) {
                return ItemStack.EMPTY;
            }
            return BladeBatteryModuleBlock.createWithEnergy(be.energyPerModule());
        }

        @Override
        public ItemStack insertItem(int slot, ItemStack stack, boolean simulate) {
            if (stack.isEmpty() || !isItemValid(slot, stack)) {
                return stack;
            }
            // 只能顺序占用下一格：槽位与 blockstate 的 modules 一一对应
            if (slot != be.modules()) {
                return stack;
            }
            if (simulate) {
                return stack.copyWithCount(stack.getCount() - 1);
            }
            return be.insertModule(BladeBatteryModuleBlock.energyOf(stack))
                    ? stack.copyWithCount(stack.getCount() - 1)
                    : stack;
        }

        @Override
        public ItemStack extractItem(int slot, int amount, boolean simulate) {
            if (amount <= 0 || slot < 0 || slot >= be.modules() || !be.armCanTake()) {
                return ItemStack.EMPTY;
            }
            if (simulate) {
                int n = be.modules();
                int avg = be.energy() / Math.max(1, n);
                return BladeBatteryModuleBlock.createWithEnergy(n == 0 ? 0 : be.energy() - (n - 1) * avg);
            }
            int take = be.extractModuleShare();
            return BladeBatteryModuleBlock.createWithEnergy(take);
        }

        @Override
        public int getSlotLimit(int slot) {
            return 1;
        }

        @Override
        public boolean isItemValid(int slot, ItemStack stack) {
            return stack.getItem() == ModBlocks.BLADE_BATTERY_MODULE_ITEM.get()
                    && BladeBatteryModuleBlock.energyOf(stack) > BladeBatteryFrameBlock.DEPOSIT_ABOVE;
        }
    }
}
