package com.example.createphotonics.block;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.energy.IEnergyStorage;

/**
 * 动力线的方块实体：只做一件事 —— 把自己这一格的能量接口接到
 * {@link PowerCableNetwork}（整条线的直通通道）上。
 *
 * <p>线缆本身<b>不存电</b>：{@code receiveEnergy} 直接转给网络另一头的设备，
 * {@code extractEnergy} 反过来抽。见 {@link PowerCableNetwork} 的类注释。
 *
 * <p>网络对象按 Level 缓存在 {@code PowerCableNetwork} 里，这里每次查表拿 ——
 * 查表是 HashMap 命中，不是每 tick 的 BFS；结构变化时那边会整层作废。
 *
 * <p>BE 里没有需要落盘的字段：连接状态全在 blockstate（六个 {@code Connection} 属性）上。
 * 所以这里不写 {@code saveAdditional} / {@code loadAdditional}。
 */
public class PowerCableBlockEntity extends BlockEntity {

    private final IEnergyStorage storage = new IEnergyStorage() {
        @Override
        public int receiveEnergy(int maxReceive, boolean simulate) {
            ServerLevel level = serverLevel();
            return level == null ? 0 : network(level).receive(level, maxReceive, simulate);
        }

        @Override
        public int extractEnergy(int maxExtract, boolean simulate) {
            ServerLevel level = serverLevel();
            return level == null ? 0 : network(level).extract(level, maxExtract, simulate);
        }

        /**
         * 线缆自身没有存量 —— 报 0 是刻意的：报网络另一头的电量会让外部误以为
         * "这格有电"，从而把线缆当成电池去抽（同一份电会被反复统计）。
         */
        @Override
        public int getEnergyStored() {
            return 0;
        }

        @Override
        public int getMaxEnergyStored() {
            return PowerCableNetwork.MAX_THROUGHPUT;
        }

        @Override
        public boolean canExtract() {
            ServerLevel level = serverLevel();
            return level != null && network(level).canExtract();
        }

        @Override
        public boolean canReceive() {
            ServerLevel level = serverLevel();
            return level != null && network(level).canReceive();
        }
    };

    public PowerCableBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlocks.POWER_CABLE_BE.get(), pos, state);
    }

    /**
     * 区块加载时作废整层网络缓存。
     *
     * <p>为什么需要：缓存里可能存着"这个区块还没加载时"算出来的成员/端点表
     * （那时邻居被当成不存在而跳过）。区块加载不会给线缆发邻居更新，
     * 所以必须在这里主动让缓存作废，让下一次查询重新 BFS。
     *
     * <p>整层清空是刻意的：线缆网络规模小，重建一次比维护"哪些条目受影响"的增量索引
     * 更不容易出错。重复清空只是 HashMap.remove，代价可以忽略。
     */
    @Override
    public void onLoad() {
        super.onLoad();
        if (!(level instanceof ServerLevel serverLevel)) {
            return;
        }
        PowerCableNetwork.invalidate(serverLevel);
        // 本块加载 ≠ 邻居也加载过。两种情况都会留下过期的连接值：
        //   ① 本块自己被卸载过，这期间邻居变了（区块卸载不会发 neighborChanged）；
        //   ② 邻居区块当时未加载，本块那一面被判成 NONE（见 PowerCableBlock#connection 的守卫）。
        // 这一刻是唯一"不会有第二次"的补齐时机：把自己和六个邻居里的线缆登记进 PENDING，
        // 由 tick 末尾的 mergeRefresh 重算。不在 onLoad 里直接 setBlock ——
        // 那是在区块加载过程中改方块状态，属于自找麻烦。
        PowerCableBlock.markDirty(serverLevel, worldPosition);
        for (Direction d : Direction.values()) {
            BlockPos n = worldPosition.relative(d);
            if (serverLevel.isLoaded(n) && serverLevel.getBlockState(n).is(ModBlocks.POWER_CABLE.get())) {
                PowerCableBlock.markDirty(serverLevel, n);
            }
        }
    }

    private ServerLevel serverLevel() {
        return level instanceof ServerLevel serverLevel ? serverLevel : null;
    }

    private PowerCableNetwork network(ServerLevel level) {
        return PowerCableNetwork.of(level, worldPosition);
    }

    public IEnergyStorage getEnergyStorage() {
        return storage;
    }
}
