package com.example.createphotonics.block;

import com.simibubi.create.api.connectivity.ConnectivityHandler;
import com.simibubi.create.content.equipment.wrench.IWrenchable;
import com.simibubi.create.content.kinetics.base.DirectionalKineticBlock;
import com.simibubi.create.content.kinetics.base.KineticBlockEntity;
import com.simibubi.create.foundation.block.IBE;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.stats.Stats;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.minecraft.world.phys.shapes.Shapes;
import java.util.function.BiConsumer;
import org.jetbrains.annotations.Nullable;

/**
 * 模块化电机（0.6.3）：单格、**六向**（含上下）、两端出轴（沿 {@code FACING} 轴）。
 *
 * <h2>形态</h2>
 * 模型（{@code D:\模型\模块化电机\模块化电机.bbmodel}）只有 Z 轴 ±45° 旋转、单格，
 * 所以**主体与升级叠层都可以是 vanilla JSON**（`tools/export_modular_motor.py` 生成）；
 * 只有传动杆要跟转速转 → 走 BER（{@code ModularMotorRenderer}）。
 * 方块模型是 {@code modular_motor_base}；升级叠层（动力/容量 1 级/2 级）也由 BER 画。
 *
 * <h2>串联</h2>
 * 与柴油模块化引擎同款：{@link ModularMotorBlockEntity} 实现
 * {@code IMultiBlockEntityContainer}（轴 = FACING 轴、宽 1、最长 21）。
 * 放置 / 扳手旋转时 resetConnectivity，tick 里由控制器调用
 * {@code ConnectivityHandler.formMulti}；拆除时先分摊能量池、移除 BE、再 {@code splitMulti}。
 *
 * <h2>掉落</h2>
 * 1.21.1 的 {@code Block#getDrops} 只有 static 版本 → 自己发掉落物（和 YKK 电机一样）：
 * 掉落 1 个电机物品；槽内模块**不以独立物品掉落**，而是写进物品的 {@code BLOCK_ENTITY_DATA}；
 * 只有装了容量升级时才写电量（用户 2026-12-16 确认）。
 */
public class ModularMotorBlock extends DirectionalKineticBlock
        implements IBE<ModularMotorBlockEntity> {

    /**
     * 六向朝向（与 {@code DirectionalKineticBlock.FACING} 是同一个属性实例）：
     * 放置时取"最近的视线方向"（潜行时朝视线、否则背对视线），并优先对齐相邻的旋转方块；
     * 扳手旋转由 {@code IWrenchable#getRotatedBlockState} 的 6 向分支处理。
     */
    public static final DirectionProperty FACING = DirectionalKineticBlock.FACING;

    public ModularMotorBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(FACING, Direction.NORTH));
    }

    @Override
    public Class<ModularMotorBlockEntity> getBlockEntityClass() {
        return ModularMotorBlockEntity.class;
    }

    @Override
    public BlockEntityType<? extends ModularMotorBlockEntity> getBlockEntityType() {
        return ModBlocks.MODULAR_MOTOR_BE.get();
    }

    // ---------------------------------------------------------------- 动力学

    @Override
    public Direction.Axis getRotationAxis(BlockState state) {
        return state.getValue(FACING).getAxis();
    }

    /** 两端出轴（串联靠它） */
    @Override
    public boolean hasShaftTowards(LevelReader level, BlockPos pos, BlockState state, Direction face) {
        return face.getAxis() == state.getValue(FACING).getAxis();
    }

    /** 发电机不施加应力，护目镜里不显示 impact */
    @Override
    public boolean hideStressImpact() {
        return true;
    }

    // ---------------------------------------------------------------- 多方块钩子

    @Override
    public void onPlace(BlockState state, Level level, BlockPos pos, BlockState oldState, boolean moved) {
        super.onPlace(state, level, pos, oldState, moved);
        withBlockEntityDo(level, pos, ModularMotorBlockEntity::resetConnectivity);
    }

    @Override
    public void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean moved) {
        if (!state.is(newState.getBlock())) {
            if (level.getBlockEntity(pos) instanceof ModularMotorBlockEntity be) {
                if (!level.isClientSide) {
                    be.prepareRemoval();        // 池电量按缓冲比例分给各段；本段那份记着给掉落物
                }
                level.removeBlockEntity(pos);
                ConnectivityHandler.splitMulti(be);
            }
        }
        super.onRemove(state, level, pos, newState, moved);
    }

    /**
     * 邻居变化 → 让 BE 重读相邻红石信号（1.21.1 的 BE 没有 neighborChanged，只能挂在方块上）。
     * 串联成形/断开不在这里做：成形由新放置那台的 resetConnectivity → formMulti 触发，断开走 onRemove → splitMulti。
     */
    @Override
    protected void neighborChanged(BlockState state, Level level, BlockPos pos, Block neighbour,
                                   BlockPos fromPos, boolean isMoving) {
        super.neighborChanged(state, level, pos, neighbour, fromPos, isMoving);
        if (!level.isClientSide && level.getBlockEntity(pos) instanceof ModularMotorBlockEntity be) {
            be.refreshRedstone();
            be.markEndsDirty();
            // 0.6.4：相邻的电机被放置/拆除/旋转 → 整串成员缓存失效（普通方块变化不动缓存）
            if (neighbour instanceof ModularMotorBlock) {
                be.invalidateControllerChainCache();
            }
        }
    }

    /**
     * 扳手旋转：走 IWrenchable 默认（getRotatedBlockState + switchToBlockState，保留 BE 数据）。
     * 旋转后旧轴上的邻居不再属于这一串 → 给 6 个邻居都做一次 resetConnectivity，
     * 它们下一 tick 各自重新 formMulti；本台自己在 onPlace 里已经 reset 过。
     */
    @Override
    public InteractionResult onWrenched(BlockState state, UseOnContext context) {
        InteractionResult result = super.onWrenched(state, context);
        if (result.consumesAction() && context.getLevel() instanceof ServerLevel level) {
            BlockPos pos = context.getClickedPos();
            for (Direction d : Direction.values()) {
                BlockPos q = pos.relative(d);
                if (level.getBlockEntity(q) instanceof ModularMotorBlockEntity be) {
                    be.resetConnectivity();
                }
            }
        }
        return result;
    }

    // ---------------------------------------------------------------- 掉落

    @Override
    public void playerDestroy(Level level, Player player, BlockPos pos, BlockState state,
                              @Nullable BlockEntity blockEntity, ItemStack tool) {
        player.awardStat(Stats.BLOCK_MINED.get(this));
        player.causeFoodExhaustion(0.005F);
        if (level.isClientSide) {
            return;
        }
        if (!player.isCreative()) {
            Block.popResource(level, pos, createDrop(blockEntity));
        }
    }

    @Override
    public InteractionResult onSneakWrenched(BlockState state, UseOnContext context) {
        Level level = context.getLevel();
        BlockPos pos = context.getClickedPos();
        Player player = context.getPlayer();
        if (level.isClientSide) {
            return InteractionResult.SUCCESS;
        }
        BlockEntity blockEntity = level.getBlockEntity(pos);
        if (blockEntity instanceof ModularMotorBlockEntity be) {
            be.prepareRemoval();
        }
        if (player != null) {
            player.awardStat(Stats.BLOCK_MINED.get(this));
            player.causeFoodExhaustion(0.005F);
            if (!player.isCreative()) {
                Block.popResource(level, pos, createDrop(blockEntity));
            }
        }
        level.removeBlock(pos, false);
        IWrenchable.playRemoveSound(level, pos);
        return InteractionResult.SUCCESS;
    }

    @Override
    protected void onExplosionHit(BlockState state, Level level, BlockPos pos, Explosion explosion,
                                  BiConsumer<ItemStack, BlockPos> dropConsumer) {
        if (!level.isClientSide && level.getBlockEntity(pos) instanceof ModularMotorBlockEntity be) {
            be.prepareRemoval();
            dropConsumer.accept(createDrop(be), pos);
            return;
        }
        super.onExplosionHit(state, level, pos, explosion, dropConsumer);
    }

    /**
     * 掉落物：1 个电机物品 + BLOCK_ENTITY_DATA（Upgrades / 有容量升级时的 Energy）。
     * 槽内模块不单独掉落（用户 2026-12-16 确认）；物品放置时由 BE 的 read() 读回。
     */
    private ItemStack createDrop(@Nullable BlockEntity blockEntity) {
        ItemStack stack = new ItemStack(ModBlocks.MODULAR_MOTOR_ITEM.get());
        if (blockEntity instanceof ModularMotorBlockEntity be) {
            CompoundTag tag = new CompoundTag();
            ListTag list = new ListTag();
            for (ModularMotorUpgrade upgrade : be.upgrades()) {
                list.add(StringTag.valueOf(upgrade.id()));
            }
            if (!list.isEmpty()) {
                tag.put("Upgrades", list);
            }
            int energy = be.dropEnergy();
            if (energy > 0) {
                tag.putInt("Energy", energy);
            }
            if (!tag.isEmpty()) {
                BlockItem.setBlockEntityData(stack, ModBlocks.MODULAR_MOTOR_BE.get(), tag);
            }
        }
        return stack;
    }

    @Override
    protected boolean isPathfindable(BlockState state,
                                     net.minecraft.world.level.pathfinder.PathComputationType type) {
        return false;
    }

    /**
     * 空手右键的兜底入口。
     *
     * <p>主路径是 {@link MotorInteract} 的 {@code RightClickBlock} 事件（安装模块 / 拆模块 / 开面板都在那里）；
     * 正常时它已经把事件取消了，这里不会走到。但万一那次事件没到（被其它模组提前处理等），
     * 方块自己的 {@code useWithoutItem} 还能把面板打开 —— 任何一面（含两个出轴端面）都走这里。
     */
    @Override
    protected net.minecraft.world.InteractionResult useWithoutItem(
            BlockState state, Level level, BlockPos pos,
            net.minecraft.world.entity.player.Player player, net.minecraft.world.phys.BlockHitResult hitResult) {
        if (!MotorInteract.shouldOpenPanel(player, player.getMainHandItem())) {
            // 只有空手（且未潜行）才开面板；手持方块/其它物品交给原版（放方块、用物品）
            return net.minecraft.world.InteractionResult.PASS;
        }
        if (level.isClientSide) {
            com.example.createphotonics.client.ModularMotorSpeedScreen.arm(pos, hitResult);
        }
        return net.minecraft.world.InteractionResult.SUCCESS;
    }
}
