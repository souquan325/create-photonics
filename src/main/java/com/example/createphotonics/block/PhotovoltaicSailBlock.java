package com.example.createphotonics.block;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * 光伏风帆：把光伏板的发电能力与 Create 的「帆」属性合到同一个方块上。
 *
 * <h2>它同时是两样东西</h2>
 * <ul>
 *   <li><b>光伏板</b>：继承 {@link SolarPanelBlock}，所以发电、能量池、阵列、相邻输电
 *       全部复用同一套逻辑，不需要另写一份。类型取
 *       {@link SolarPanelType#BASIC_SAIL}，数值与基础无缝板逐项相同（40 FE/t、64 块上限）。</li>
 *   <li><b>风帆</b>：方块 id 被写进 {@code data/create/tags/block/windmill_sails.json}。
 *       Create 的风力轴承在 {@code BearingContraption#addBlock} 里用
 *       {@code AllTags.AllBlockTags.WINDMILL_SAILS.matches(state)} 统计帆数，
 *       所以**只要进标签就生效，不必继承 Create 的 {@code SailBlock}**
 *       （{@code SailBlock} 管的是"被风吹动时的贴图/摆角"，对风力轴承不是必需的）。</li>
 * </ul>
 *
 * <h2>外观与形状</h2>
 * 模型 {@code photovoltaic_sail.json} 由 {@code tools/export_solar_sail.py} 从
 * {@code solar sails.bbmodel} 生成：一张 16×1×16 的帆面 + 四根角柱 + 四条边框，
 * 共 9 个 element、3 张贴图。
 *
 * <p>碰撞箱**不手写**：{@link PhotovoltaicSailShapes} 是
 * {@code tools/gen_sail_shapes.py} 从「blockstate 里的真实 x/y 旋转 + 模型顶点」生成的。
 * 手写一张 {@code rotate()} 表等于把 MC 的 blockstate 旋转语义抄一遍，
 * 抄错（±90 反了、漏掉绕 0.5 中心的平移）不会有任何报错，只表现为"模型对、碰撞框歪"。
 */
public class PhotovoltaicSailBlock extends SolarPanelBlock {

    /** 按朝向缓存的形状；索引 = Direction.ordinal() */
    private static final VoxelShape[] SHAPES = new VoxelShape[6];

    static {
        for (Direction d : Direction.values()) {
            VoxelShape s = Shapes.empty();
            for (int[] b : PhotovoltaicSailShapes.BY_FACING[d.ordinal()]) {
                s = Shapes.or(s, Shapes.box(b[0] / 16.0, b[1] / 16.0, b[2] / 16.0,
                        b[3] / 16.0, b[4] / 16.0, b[5] / 16.0));
            }
            SHAPES[d.ordinal()] = s.optimize();
        }
    }

    public PhotovoltaicSailBlock(Properties props, SolarPanelType type) {
        super(props, type);
    }

    @Override
    protected MapCodec<? extends BaseEntityBlock> codec() {
        // 必须覆盖：父类的 simpleCodec 会 new SolarPanelBlock，反序列化后类型丢失。
        // 走工厂而不是直接 new：注册的实例可能是带升力的 SableSailBlock（装了 Sable 时），
        // codec 必须给出同一个实现，否则反序列化出来的风帆会静默丢掉升力。
        return simpleCodec(props ->
                com.example.createphotonics.compat.SableLiftCompat.createSail(props, type()));
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos,
                                  CollisionContext context) {
        return SHAPES[state.getValue(FACING).ordinal()];
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        // 与父类一致：风帆沿用同一套连接/朝向属性，阵列刷新逻辑因此完全复用
        builder.add(NORTH, SOUTH, EAST, WEST, UP, DOWN, FACING);
    }
}
