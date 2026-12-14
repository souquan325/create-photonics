package com.example.createphotonics.gametest;

import com.example.createphotonics.block.ModBlocks;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Sable 物理属性（mass / volume / inertia）的**前提**守卫。
 *
 * <h2>为什么要测这个</h2>
 * <ol>
 *   <li><b>碰撞箱不能为空</b>：Sable 的 {@code getMass()} 先判
 *       {@code VoxelNeighborhoodState.isSolid(...)}（等价于「{@code getCollisionShape} 非空」），
 *       非实体方块直接返回 <b>0</b>，数据包里写的 {@code sable:mass} 完全不参与。
 *       一旦有人给光伏板加上 {@code Properties.noCollission()}，质量会静默变成 0。</li>
 *   <li><b>板体尺寸必须与数据包一致</b>：{@code physics_block_properties} 里的
 *       {@code volume} 与 {@code inertia} 是按「边长 14/16 或 1.0、厚 1/16」算出来的。
 *       改了 {@code VoxelShape} 而没改 JSON，物理表现就会错，而且**不会有任何报错**。</li>
 * </ol>
 *
 * <p><b>这是代理断言，不是直接验证物理量。</b>
 * GameTest 服务端没有 Sable，读不到 {@code sable:mass/volume/inertia}；
 * 这里守的是「那些值能生效、且算式成立」的必要条件。
 * 真正的数值表现需在装了 Sable 的实机确认。
 */
@GameTestHolder("create_photonics")
@PrefixGameTestTemplate(false)
public class PanelPhysicsShapeTest {

    /** 与 tools/check_sable_mass.py 的 GEOM 表、数据包 JSON 三处必须一致 */
    private static final double INSET = 14 / 16.0;   // 普通版板体边长
    private static final double FULL = 1.0;          // 无缝版板体边长
    private static final double THICK = 1 / 16.0;    // 板厚

    private static final double EPS = 1e-6;

    private static VoxelShape shapeOf(GameTestHelper helper, Block block, BlockPos rel, Direction facing) {
        helper.setBlock(rel, PanelTestSupport.facingState(block, facing));
        return helper.getLevel().getBlockState(helper.absolutePos(rel))
                .getCollisionShape(helper.getLevel(), helper.absolutePos(rel));
    }

    private static void assertBox(GameTestHelper helper, VoxelShape shape, String what,
                                  double sx, double sy, double sz) {
        helper.assertFalse(shape.isEmpty(),
                what + " 的碰撞箱为空 —— Sable 会判定 isSolid=false，"
                        + "sable:mass 将被忽略（质量恒 0）。检查是否误加了 Properties.noCollission()");
        AABB b = shape.bounds();
        double ax = b.maxX - b.minX;
        double ay = b.maxY - b.minY;
        double az = b.maxZ - b.minZ;
        helper.assertTrue(Math.abs(ax - sx) < EPS && Math.abs(ay - sy) < EPS && Math.abs(az - sz) < EPS,
                what + " 的碰撞箱尺寸与数据包算式的假设不符：实际 "
                        + String.format("%.4f×%.4f×%.4f", ax, ay, az)
                        + "，期望 " + String.format("%.4f×%.4f×%.4f", sx, sy, sz)
                        + "。改过 VoxelShape 就必须同步 physics_block_properties 的 volume/inertia");
    }

    /** 四种板都必须有非空碰撞箱，否则 Sable 的质量属性不生效。 */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 60)
    public void allPanelsHaveSolidCollision(GameTestHelper helper) {
        BlockPos p = new BlockPos(2, PanelTestSupport.PANEL_Y, 2);
        for (Block b : new Block[]{
                ModBlocks.BASIC_PANEL.get(), ModBlocks.ADVANCED_PANEL.get(),
                ModBlocks.BASIC_SEAMLESS.get(), ModBlocks.ADVANCED_SEAMLESS.get()}) {
            VoxelShape s = shapeOf(helper, b, p, Direction.UP);
            helper.assertFalse(s.isEmpty(),
                    b.getDescriptionId() + " 的碰撞箱为空 —— Sable 会判定 isSolid=false，"
                            + "sable:mass 将被忽略（质量恒 0）");
        }
        helper.succeed();
    }

    /**
     * 板体碰撞箱尺寸必须与数据包算 volume/inertia 时用的几何一致。
     *
     * <p>平放：14/16 × 1/16 × 14/16（普通）、1 × 1/16 × 1（无缝）
     * <p>贴北墙：14/16 × 14/16 × 1/16（普通）、1 × 1 × 1/16（无缝）
     */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 60)
    public void panelBoundsMatchPhysicsAssumptions(GameTestHelper helper) {
        // 平放
        assertBox(helper, shapeOf(helper, ModBlocks.BASIC_PANEL.get(), new BlockPos(2, 1, 2), Direction.UP),
                "普通板（平放）", INSET, THICK, INSET);
        assertBox(helper, shapeOf(helper, ModBlocks.ADVANCED_PANEL.get(), new BlockPos(4, 1, 2), Direction.UP),
                "高效板（平放）", INSET, THICK, INSET);
        assertBox(helper, shapeOf(helper, ModBlocks.BASIC_SEAMLESS.get(), new BlockPos(6, 1, 2), Direction.UP),
                "普通无缝板（平放）", FULL, THICK, FULL);
        assertBox(helper, shapeOf(helper, ModBlocks.ADVANCED_SEAMLESS.get(), new BlockPos(8, 1, 2), Direction.UP),
                "高效无缝板（平放）", FULL, THICK, FULL);
        assertBox(helper, shapeOf(helper, ModBlocks.DOUBLE_GLASS_PANEL.get(), new BlockPos(9, 1, 2), Direction.UP),
                "双玻组件（平放）", FULL, THICK, FULL);

        // 贴北墙：厚度换到 z 轴 —— 这正是 inertia 要按 facing 分档的原因
        assertBox(helper, shapeOf(helper, ModBlocks.BASIC_PANEL.get(), new BlockPos(2, 2, 4), Direction.NORTH),
                "普通板（贴北墙）", INSET, INSET, THICK);
        assertBox(helper, shapeOf(helper, ModBlocks.BASIC_SEAMLESS.get(), new BlockPos(4, 2, 4), Direction.NORTH),
                "普通无缝板（贴北墙）", FULL, FULL, THICK);
        assertBox(helper, shapeOf(helper, ModBlocks.DOUBLE_GLASS_PANEL.get(), new BlockPos(9, 2, 4), Direction.NORTH),
                "双玻组件（贴北墙）", FULL, FULL, THICK);

        helper.succeed();
    }
}
