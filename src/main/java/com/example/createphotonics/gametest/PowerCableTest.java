package com.example.createphotonics.gametest;

import com.example.createphotonics.block.BatteryBlock;
import com.example.createphotonics.block.ModBlocks;
import com.example.createphotonics.block.PowerCableBlock;
import com.example.createphotonics.block.PowerCableNetwork;
import com.mojang.authlib.GameProfile;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.energy.IEnergyStorage;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * 动力线（方案 A）的验收：连接判定、六面能力、直通输送、整网上限。
 *
 * <h2>为什么放置一定要走 {@code BlockItem#place}</h2>
 * {@code helper.setBlock} 直接写状态，会**绕过 {@code getStateForPlacement}** ——
 * 那样即使 {@code refresh()} 完全写错，用例也会绿（假绿）。这里所有线缆都按玩家的真实
 * 放置路径放下。
 *
 * <h2>为什么能力必须走 {@code level.getCapability}</h2>
 * BE 自己实现了 {@code IEnergyStorage} 不等于外部能访问，取决于
 * {@code PhotonicsMod#registerCapabilities} 有没有登记。漏登记时
 * {@code be.getEnergyStorage()} 照样返回可用对象，只有走能力查询才测得出来
 * （小电机 0.3.11 就这么漏过一次）。
 */
@GameTestHolder("create_photonics")
@PrefixGameTestTemplate(false)
public class PowerCableTest {

    private static final String BATCH = "cable";

    private static ServerPlayer fakePlayer(ServerLevel level, String name) {
        return FakePlayerFactory.get(level, new GameProfile(
                UUID.nameUUIDFromBytes(("cable/" + name).getBytes()), "cable_" + name));
    }

    /** 按玩家真实路径放一格动力线；放不上就立刻失败（避免后续断言在没有方块的情况下空转） */
    private static void placeCable(GameTestHelper helper, BlockPos rel, String who) {
        ServerLevel level = helper.getLevel();
        BlockPos abs = helper.absolutePos(rel);
        BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(abs), Direction.UP, abs, false);
        BlockPlaceContext context = new BlockPlaceContext(
                fakePlayer(level, who), InteractionHand.MAIN_HAND,
                new ItemStack(ModBlocks.POWER_CABLE_ITEM.get()), hit);
        ModBlocks.POWER_CABLE_ITEM.get().place(context);
        helper.assertTrue(level.getBlockState(abs).is(ModBlocks.POWER_CABLE.get()),
                "动力线没放上：" + rel + "（走的是 BlockItem#place 真实放置路径）");
    }

    private static BlockState cell() {
        return ModBlocks.AA_BATTERY.get().defaultBlockState().setValue(BatteryBlock.AXIS, Direction.Axis.X);
    }

    private static PowerCableBlock.Connection conn(GameTestHelper helper, BlockPos rel, Direction dir) {
        return helper.getLevel().getBlockState(helper.absolutePos(rel))
                .getValue(PowerCableBlock.property(dir));
    }

    private static IEnergyStorage cap(GameTestHelper helper, BlockPos rel, Direction side) {
        return helper.getLevel().getCapability(Capabilities.EnergyStorage.BLOCK,
                helper.absolutePos(rel), null, null, side);
    }

    // ---------------------------------------------------------------- 连接判定

    /**
     * 空地上单独一格：六个面都必须是 NONE。
     *
     * <p>这条看起来平淡，但它同时是"六面能力都登记了"的反向守卫：如果某个面被误判成
     * DEVICE，说明 {@code connection()} 的能力查询写错了方向（查到了自己或者查错了面）。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = BATCH, timeoutTicks = 40)
    public void freshCableHasNoConnections(GameTestHelper helper) {
        BlockPos rel = new BlockPos(4, 2, 4);
        placeCable(helper, rel, "fresh");
        for (Direction dir : Direction.values()) {
            PowerCableBlock.Connection c = conn(helper, rel, dir);
            helper.assertTrue(c == PowerCableBlock.Connection.NONE,
                    "空地上单独一格在 " + dir + " 面不该有连接，实际 " + c);
        }
        helper.succeed();
    }

    /** 相邻两根线：两个面都必须是 CABLE，不能只有一边认。 */
    @GameTest(template = "panelarena", skyAccess = true, batch = BATCH, timeoutTicks = 40)
    public void adjacentCablesConnectBothWays(GameTestHelper helper) {
        BlockPos a = new BlockPos(4, 2, 4);
        BlockPos b = new BlockPos(5, 2, 4);
        placeCable(helper, a, "adj-a");
        placeCable(helper, b, "adj-b");

        helper.assertTrue(conn(helper, a, Direction.EAST) == PowerCableBlock.Connection.CABLE,
                "a 的东面应接上 b（实际 " + conn(helper, a, Direction.EAST) + "）");
        helper.assertTrue(conn(helper, b, Direction.WEST) == PowerCableBlock.Connection.CABLE,
                "b 的西面应接上 a（实际 " + conn(helper, b, Direction.WEST) + "）—— 双向谓词只对了一边");
        helper.assertTrue(conn(helper, a, Direction.UP) == PowerCableBlock.Connection.NONE,
                "朝上的面没有东西，不该连（实际 " + conn(helper, a, Direction.UP) + "）");
        helper.succeed();
    }

    /** 邻居有能量池：那一面必须是 DEVICE（不是 CABLE，也不是 NONE）。 */
    @GameTest(template = "panelarena", skyAccess = true, batch = BATCH, timeoutTicks = 40)
    public void connectsToEnergyDevice(GameTestHelper helper) {
        BlockPos battery = new BlockPos(4, 2, 5);
        BlockPos cable = new BlockPos(4, 2, 4);
        helper.setBlock(battery, cell());
        placeCable(helper, cable, "dev");

        helper.assertTrue(conn(helper, cable, Direction.SOUTH) == PowerCableBlock.Connection.DEVICE,
                "南面挨着电池，应判成 DEVICE，实际 " + conn(helper, cable, Direction.SOUTH));
        helper.assertTrue(conn(helper, cable, Direction.UP) == PowerCableBlock.Connection.NONE,
                "朝上的面没有东西，不该连（实际 " + conn(helper, cable, Direction.UP) + "）");
        helper.succeed();
    }

    /** 拆掉邻居：那一面必须立刻回到 NONE（updateShape 路径）。 */
    @GameTest(template = "panelarena", skyAccess = true, batch = BATCH, timeoutTicks = 40)
    public void disconnectsWhenNeighborRemoved(GameTestHelper helper) {
        BlockPos a = new BlockPos(4, 2, 4);
        BlockPos b = new BlockPos(5, 2, 4);
        placeCable(helper, a, "rm-a");
        placeCable(helper, b, "rm-b");
        helper.assertTrue(conn(helper, a, Direction.EAST) == PowerCableBlock.Connection.CABLE,
                "前提不成立：a 的东面一开始就没连上");

        helper.destroyBlock(b);
        helper.assertTrue(conn(helper, a, Direction.EAST) == PowerCableBlock.Connection.NONE,
                "拆掉邻居后 a 的东面应回到 NONE，实际 " + conn(helper, a, Direction.EAST)
                        + "（updateShape 没重算？）");
        helper.succeed();
    }

    // ---------------------------------------------------------------- 能量

    /** 六面都要能查到能力（漏登记是静默失效，只能走能力查询测出来）。 */
    @GameTest(template = "panelarena", skyAccess = true, batch = BATCH, timeoutTicks = 40)
    public void capabilityRegisteredOnAllFaces(GameTestHelper helper) {
        BlockPos rel = new BlockPos(4, 2, 4);
        placeCable(helper, rel, "cap");
        for (Direction side : Direction.values()) {
            helper.assertTrue(cap(helper, rel, side) != null,
                    "从 " + side + " 面查不到 IEnergyStorage —— "
                            + "PhotonicsMod#registerCapabilities 里漏登记了动力线的方块实体？");
        }
        helper.succeed();
    }

    /** 直通不储电：报 0 存量、上限报整网吞吐。 */
    @GameTest(template = "panelarena", skyAccess = true, batch = BATCH, timeoutTicks = 40)
    public void reportsZeroStoredAndNetworkCapacity(GameTestHelper helper) {
        BlockPos rel = new BlockPos(4, 2, 4);
        placeCable(helper, rel, "report");
        IEnergyStorage cable = cap(helper, rel, Direction.UP);
        helper.assertTrue(cable != null, "查不到能力");
        helper.assertTrue(cable.getEnergyStored() == 0,
                "线缆自身不该存电，实际报 " + cable.getEnergyStored());
        helper.assertTrue(cable.getMaxEnergyStored() == PowerCableNetwork.MAX_THROUGHPUT,
                "上限应报 " + PowerCableNetwork.MAX_THROUGHPUT + "，实际 " + cable.getMaxEnergyStored());
        helper.succeed();
    }

    /**
     * 从"线的一端"抽电，电应该来自另一端的电池。
     *
     * <p>这条是整条链路的端到端断言：连接判定 → BFS 建表 → 端点能力解析 → 真的抽到电。
     * 任何一环写错都会在这里掉。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = BATCH, timeoutTicks = 60)
    public void extractsFromChargedBattery(GameTestHelper helper) {
        BlockPos battery = new BlockPos(4, 2, 5);
        BlockPos cable = new BlockPos(4, 2, 4);
        helper.setBlock(battery, cell());

        IEnergyStorage cellCap = cap(helper, battery, null);
        helper.assertTrue(cellCap != null, "电池本身没有能量能力，前提不成立");
        helper.assertTrue(cellCap.receiveEnergy(5_000, false) == 5_000, "电池应能充入 5000 FE");

        placeCable(helper, cable, "src");
        IEnergyStorage cableCap = cap(helper, cable, Direction.UP);
        helper.assertTrue(cableCap != null, "线缆没有能量能力");
        helper.assertTrue(cableCap.canExtract(), "另一头接着有电的电池，线缆应可被抽电");

        int before = cellCap.getEnergyStored();
        int moved = cableCap.extractEnergy(1_000, false);
        helper.assertTrue(moved > 0, "一点电都没抽到（extractEnergy 返回 0）");
        helper.assertTrue(cellCap.getEnergyStored() == before - moved,
                "电池电量应减少 " + moved + "，实际 " + before + " -> " + cellCap.getEnergyStored());
        helper.succeed();
    }

    /** 往线的这一端送电，电应该进到另一端的电池里。 */
    @GameTest(template = "panelarena", skyAccess = true, batch = BATCH, timeoutTicks = 60)
    public void receivesIntoSinkBattery(GameTestHelper helper) {
        BlockPos battery = new BlockPos(4, 2, 5);
        BlockPos cable = new BlockPos(4, 2, 4);
        helper.setBlock(battery, cell());

        IEnergyStorage cellCap = cap(helper, battery, null);
        helper.assertTrue(cellCap != null, "电池本身没有能量能力，前提不成立");

        placeCable(helper, cable, "sink");
        IEnergyStorage cableCap = cap(helper, cable, Direction.UP);
        helper.assertTrue(cableCap != null, "线缆没有能量能力");
        helper.assertTrue(cableCap.canReceive(), "另一头接着电池，线缆应可被送电");

        int before = cellCap.getEnergyStored();
        int moved = cableCap.receiveEnergy(700, false);
        helper.assertTrue(moved == 700, "应完整收下 700 FE，实际 " + moved);
        helper.assertTrue(cellCap.getEnergyStored() == before + moved,
                "电池电量应增加 " + moved + "，实际 " + before + " -> " + cellCap.getEnergyStored());
        helper.succeed();
    }

    /**
     * 整条网每 tick 最多 19200 FE。
     *
     * <p>连打两次：第一次应该刚好吃满上限，第二次在同一 tick 内必须是 0。
     * 如果计数器挂在 BE 而不是网络上，或者按"每个端点各 19200"，这条会露馅。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = BATCH, timeoutTicks = 60)
    public void throughputIsCappedPerNetworkPerTick(GameTestHelper helper) {
        BlockPos battery = new BlockPos(4, 2, 5);
        BlockPos cable = new BlockPos(4, 2, 4);
        helper.setBlock(battery, cell());
        placeCable(helper, cable, "throttle");

        IEnergyStorage cableCap = cap(helper, cable, Direction.UP);
        helper.assertTrue(cableCap != null, "线缆没有能量能力");

        int first = cableCap.receiveEnergy(999_999, false);
        helper.assertTrue(first == PowerCableNetwork.MAX_THROUGHPUT,
                "单 tick 应刚好吃满 " + PowerCableNetwork.MAX_THROUGHPUT + "，实际 " + first);

        int second = cableCap.receiveEnergy(999_999, false);
        helper.assertTrue(second == 0,
                "同一 tick 内第二次不该还能送，" + "实际又送进去 " + second);
        helper.succeed();
    }

    /** 拆掉线之后，电池那面不该再被线占着（防止 onRemove 漏清缓存）。 */
    @GameTest(template = "panelarena", skyAccess = true, batch = BATCH, timeoutTicks = 40)
    public void removingCableLeavesNoCapability(GameTestHelper helper) {
        BlockPos cable = new BlockPos(4, 2, 4);
        placeCable(helper, cable, "gone");
        helper.assertTrue(cap(helper, cable, Direction.UP) != null, "前提不成立：刚放上就该有能力");

        helper.setBlock(cable, Blocks.AIR.defaultBlockState());
        helper.assertTrue(cap(helper, cable, Direction.UP) == null,
                "线被拆掉后该位置不应再提供能量能力");
        helper.succeed();
    }

    /**
     * 动力线悬停必须带一条常驻「试验品」备注。
     *
     * <p>不按键也出现（不是 Shift 折叠），且走语言键而不是写死字符串：
     * 这里直接调 {@code appendHoverText} 校验键名，服务端就能测，不必进游戏看渲染。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = BATCH, timeoutTicks = 40)
    public void hoverAlwaysShowsExperimentalNote(GameTestHelper helper) {
        ItemStack stack = new ItemStack(ModBlocks.POWER_CABLE_ITEM.get());
        java.util.List<net.minecraft.network.chat.Component> tip = new java.util.ArrayList<>();
        ModBlocks.POWER_CABLE_ITEM.get().appendHoverText(
                stack, net.minecraft.world.item.Item.TooltipContext.EMPTY, tip,
                net.minecraft.world.item.TooltipFlag.Default.NORMAL);

        boolean hasWip = tip.stream().anyMatch(c ->
                c.getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents tc
                        && "tooltip.create_photonics.power_cable.wip".equals(tc.getKey()));
        helper.assertTrue(hasWip,
                "动力线悬停应常驻试验品备注键，实际行数 " + tip.size() + "，内容 " + tip);
        helper.succeed();
    }
}
