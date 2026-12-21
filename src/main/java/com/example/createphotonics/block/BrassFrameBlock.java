package com.example.createphotonics.block;

import com.simibubi.create.foundation.block.WrenchableDirectionalBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * 黄铜框架（0.6.5）：模块化电机 bbmodel 里「机壳」的<b>外框 8 个元素</b>（最中间的纯色块已去掉）。
 *
 * <h2>朝向（用户 2026-12-22）</h2>
 * "放置出来的允许垂直放置"：继承 Create 的 {@link WrenchableDirectionalBlock}（六向 FACING，放置取视线最近方向，
 * 扳手可转），模型与碰撞盒随 FACING 旋转（与 blockstate JSON 的 x/y 旋转一一对应）。
 *
 * <h2>中空：可以从中间掉下去</h2>
 * 碰撞盒 = 这 8 个元素本身（4 根 ±45° 角梁用旋转后的 AABB 近似，并夹在方块内），
 * 中间是空的 → 竖着放时玩家/物品能从中间的洞掉下去；横着放时可以从管子里穿过。
 */
public class BrassFrameBlock extends WrenchableDirectionalBlock {

    /**
     * 8 个外框元素的盒子（模型像素 0..16）：左右竖梁 ×2、±45° 角梁 ×4（旋转后的 AABB，已夹到 0..16）、
     * 底板 / 顶板 ×2。坐标来自 {@code 模块化电机.bbmodel}（name == "机壳"，排除 from=[6,4,2] to=[10,12,14] 的中心块）。
     */
    private static final double[][] FRAME_BOXES = {
            {0.2929, 1.7071, 0.0, 1.2929, 14.2929, 16.0},
            {14.7071, 1.7071, 0.0, 15.7071, 14.2929, 16.0},
            {0.5, 0.0, 0.0, 2.9142, 2.2071, 16.0},
            {13.0858, 0.0, 0.0, 15.5, 2.2071, 16.0},
            {2.0, 0.0, 0.0, 14.0, 1.0, 16.0},
            {13.0858, 13.7929, 0.0, 15.5, 16.0, 16.0},
            {0.5, 13.7929, 0.0, 2.9142, 16.0, 16.0},
            {2.0, 15.0, 0.0, 14.0, 16.0, 16.0},
    };

    private static final VoxelShape[] SHAPES = new VoxelShape[6];

    static {
        for (Direction facing : Direction.values()) {
            VoxelShape shape = Shapes.empty();
            for (double[] box : FRAME_BOXES) {
                double[] r = rotateBox(box, facing);
                shape = Shapes.or(shape, Block.box(r[0], r[1], r[2], r[3], r[4], r[5]));
            }
            SHAPES[facing.get3DDataValue()] = shape.optimize();
        }
    }

    public BrassFrameBlock(BlockBehaviour.Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(FACING, Direction.NORTH));
    }

    /** 当前朝向下的碰撞/选中形状（8 个外框盒子，中间是空的）。 */
    public static VoxelShape shapeFor(BlockState state) {
        return SHAPES[state.getValue(FACING).get3DDataValue()];
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return shapeFor(state);
    }

    @Override
    public VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos,
                                        CollisionContext context) {
        return shapeFor(state);
    }

    /**
     * 朝向 → 盒子旋转。与 blockstate JSON 的 x/y 旋转逐项对应：
     * north 不转 / east y=90 / south y=180 / west y=270 / down x=90 / up x=270。
     */
    private static double[] rotateBox(double[] b, Direction facing) {
        double x0 = b[0];
        double y0 = b[1];
        double z0 = b[2];
        double x1 = b[3];
        double y1 = b[4];
        double z1 = b[5];
        return switch (facing) {
            case NORTH -> b;
            case EAST -> new double[]{16 - z1, y0, x0, 16 - z0, y1, x1};
            case SOUTH -> new double[]{16 - x1, y0, 16 - z1, 16 - x0, y1, 16 - z0};
            case WEST -> new double[]{z0, y0, 16 - x1, z1, y1, 16 - x0};
            case DOWN -> new double[]{x0, z0, 16 - y1, x1, z1, 16 - y0};
            case UP -> new double[]{x0, 16 - z1, y0, x1, 16 - z0, y1};
        };
    }
}
