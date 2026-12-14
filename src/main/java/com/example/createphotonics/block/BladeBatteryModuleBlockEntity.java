package com.example.createphotonics.block;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.energy.IEnergyStorage;

/**
 * 刀片电池模组方块实体：单片 1 M FE，无阵列。
 *
 * <p>它是「从框架里取出后落地」的那一份容器。电量的真身始终是**物品上的
 * {@code BLOCK_ENTITY_DATA}**，这里只是它在世界里的落脚点 —— 所以放下、挖走、再放下，
 * 电量都不该变（用例 {@code moduleEnergySurvivesPlaceAndPickup} 守这条）。
 */
public class BladeBatteryModuleBlockEntity extends BlockEntity {

    /** 单片容量：1 M FE（与电瓶一节同档，项目里 M 一直按 1e6） */
    public static final int CAPACITY = 1_000_000;
    /** 单方块最多叠几片（需求：4；不组阵列） */
    public static final int MAX_MODULES = 4;

    private int energy;

    public BladeBatteryModuleBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlocks.BLADE_BATTERY_MODULE_BE.get(), pos, state);
    }

    public int energy() {
        return energy;
    }

    /** 本方块里叠了几片（1..4） */
    public int modules() {
        return getBlockState().getValue(BladeBatteryModuleBlock.MODULES);
    }

    /** 容量 = 片数 × 1 M */
    public int blockCapacity() {
        return modules() * CAPACITY;
    }

    /** 平均每片电量 —— 与刀片框架同一套，拆走时按它算 */
    public int energyPerModule() {
        int n = modules();
        return n == 0 ? 0 : energy / n;
    }

    public boolean canInsert() {
        return modules() < MAX_MODULES;
    }

    /** 叠一片进来（调用方负责判 canInsert） */
    public boolean insertModule(int incoming) {
        if (!canInsert()) {
            return false;
        }
        BlockState state = getBlockState();
        int next = modules() + 1;
        int total = Math.min(blockCapacity() + CAPACITY, energy + Math.max(0, incoming));
        level.setBlockAndUpdate(worldPosition, state.setValue(BladeBatteryModuleBlock.MODULES, next));
        if (level.getBlockEntity(worldPosition) instanceof BladeBatteryModuleBlockEntity be) {
            be.energy = total;
            be.setChanged();
        }
        return true;
    }

    /** 取走一片：take = total − (n−1)·(total/n)，剩余平均不变 */
    public int extractModuleShare() {
        int n = modules();
        if (n <= 1) {
            return 0;
        }
        int avg = energy / n;
        int take = energy - (n - 1) * avg;
        level.setBlockAndUpdate(worldPosition,
                getBlockState().setValue(BladeBatteryModuleBlock.MODULES, n - 1));
        if (level.getBlockEntity(worldPosition) instanceof BladeBatteryModuleBlockEntity be) {
            be.energy = Math.max(0, energy - take);
            be.setChanged();
        }
        return take;
    }

    public void setEnergy(int value) {
        int clamped = Math.max(0, Math.min(blockCapacity(), value));
        if (clamped != energy) {
            energy = clamped;
            setChanged();
        }
    }

    private final IEnergyStorage storage = new IEnergyStorage() {
        @Override
        public int receiveEnergy(int max, boolean simulate) {
            int room = blockCapacity() - energy;
            int got = Math.max(0, Math.min(room, max));
            if (got > 0 && !simulate) {
                setEnergy(energy + got);
            }
            return got;
        }

        @Override
        public int extractEnergy(int max, boolean simulate) {
            int got = Math.max(0, Math.min(energy, max));
            if (got > 0 && !simulate) {
                setEnergy(energy - got);
            }
            return got;
        }

        @Override
        public int getEnergyStored() {
            return energy;
        }

        @Override
        public int getMaxEnergyStored() {
            return blockCapacity();
        }

        @Override
        public boolean canExtract() {
            return true;
        }

        @Override
        public boolean canReceive() {
            return true;
        }
    };

    public IEnergyStorage getEnergyStorage() {
        return storage;
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        tag.putInt("Energy", energy);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        energy = Math.max(0, Math.min(MAX_MODULES * CAPACITY, tag.getInt("Energy")));
    }
}
