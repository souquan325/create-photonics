package com.example.createphotonics.gametest;

import com.example.createphotonics.block.ModBlocks;
import com.example.createphotonics.block.SmallMotorBlock;
import com.example.createphotonics.block.SmallMotorBlockEntity;
import com.example.createphotonics.block.YkkMotorBlockEntity;
import com.mojang.authlib.GameProfile;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.energy.IEnergyStorage;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * 守卫：两台电机都必须**通过方块能力（capability）**对外提供 FE 输入。
 *
 * <h2>为什么这条必须走 {@code level.getCapability} 而不是 {@code be.getEnergyStorage()}</h2>
 * BE 自己实现 {@code IEnergyStorage} 只是"有这个对象"；能不能被外部访问，取决于
 * {@code PhotonicsMod#registerCapabilities} 里有没有登记。
 * 漏登记时：{@code be.getEnergyStorage()} 照样返回可用对象（所以旧用例全绿），
 * 但发电机/线缆通过能力查不到 → **接上电也不转、护目镜一直显示无电**。
 * 小电机就这么漏过一次（0.3.11）。
 *
 * <p>用例里同时断言 YKK —— 不是凑数：它已经注册过，如果连它都测不到，
 * 说明判据本身写错了（空转保护）。
 */
@GameTestHolder("create_photonics")
@PrefixGameTestTemplate(false)
public class MotorCapabilityTest {

    private static ServerPlayer fakePlayer(ServerLevel level, String name) {
        return FakePlayerFactory.get(level, new GameProfile(
                UUID.nameUUIDFromBytes(("cap/" + name).getBytes()), "cap_" + name));
    }

    private static BlockPos placeSmall(GameTestHelper helper, BlockPos rel, String name) {
        helper.setBlock(rel, ModBlocks.SMALL_MOTOR.get().defaultBlockState()
                .setValue(SmallMotorBlock.FACING, Direction.NORTH));
        BlockPos abs = helper.absolutePos(rel);
        ServerLevel level = helper.getLevel();
        BlockState state = level.getBlockState(abs);
        state.getBlock().setPlacedBy(level, abs, state,
                fakePlayer(level, name), new ItemStack(ModBlocks.SMALL_MOTOR_ITEM.get()));
        return rel;
    }

    /**
     * 小电机：六面都能查到 IEnergyStorage、能收电、电量真的涨；并且**收够电之后会转**。
     *
     * <p>最后那一步是端到端的：只断言"capability 非空"还不够 ——
     * 缓冲满了/耗电曲线算错/转速写入口断了，都会表现为"能接电但不动"。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "cap", timeoutTicks = 80)
    public void smallMotorReceivesEnergyAndSpins(GameTestHelper helper) {
        BlockPos rel = placeSmall(helper, new BlockPos(4, 5, 4), "smallcap");
        ServerLevel level = helper.getLevel();
        BlockPos abs = helper.absolutePos(rel);
        SmallMotorBlockEntity motor = helper.getBlockEntity(rel);
        helper.assertTrue(motor != null, "没有方块实体");

        for (Direction side : Direction.values()) {
            IEnergyStorage cap = level.getCapability(
                    Capabilities.EnergyStorage.BLOCK, abs, null, null, side);
            helper.assertTrue(cap != null,
                    "从 " + side + " 面查不到 IEnergyStorage —— "
                            + "PhotonicsMod#registerCapabilities 里漏登记了小电机的方块实体？");
            helper.assertTrue(cap.canReceive(), "从 " + side + " 面应可输入电能");
            helper.assertTrue(!cap.canExtract(), "电机只进不出，" + side + " 面不该能抽电");
        }

        IEnergyStorage cap = level.getCapability(
                Capabilities.EnergyStorage.BLOCK, abs, null, null, Direction.UP);
        helper.assertTrue(cap.getMaxEnergyStored() == SmallMotorBlockEntity.ENERGY_BUFFER,
                "缓冲容量应为 " + SmallMotorBlockEntity.ENERGY_BUFFER
                        + "，实际 " + cap.getMaxEnergyStored());

        int before = motor.storedEnergy();
        int accepted = cap.receiveEnergy(1000, false);
        helper.assertTrue(accepted > 0, "receiveEnergy 一点都没收下（实际 " + accepted + "）");
        helper.assertTrue(motor.storedEnergy() == before + accepted,
                "电量没有真的进到 BE：" + before + " + " + accepted
                        + " ≠ " + motor.storedEnergy());

        // 端到端：充满电，几 tick 后必须转起来（默认固定转速 256 RPM）
        cap.receiveEnergy(SmallMotorBlockEntity.ENERGY_BUFFER, false);
        helper.runAfterDelay(5, () -> {
            helper.assertTrue(motor.displaySpeed() > 0,
                    "有电却不转（转速 " + motor.displaySpeed() + "）—— "
                            + "检查 tickPower 的耗电扣减与 applySpeed");
            helper.succeed();
        });
    }

    /**
     * YKK 电机：同样走 capability。这条同时是上面判据的"空转保护"——
     * 一台已经验收过的机器如果都测不到，说明 {@code level.getCapability} 的用法写错了。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "cap", timeoutTicks = 60)
    public void ykkMotorReceivesEnergyThroughCapability(GameTestHelper helper) {
        BlockPos rel = new BlockPos(8, 5, 4);
        helper.setBlock(rel, ModBlocks.YKK_MOTOR.get().defaultBlockState());
        BlockPos abs = helper.absolutePos(rel);
        ServerLevel level = helper.getLevel();
        BlockState state = level.getBlockState(abs);
        state.getBlock().setPlacedBy(level, abs, state,
                fakePlayer(level, "ykkcap"), new ItemStack(ModBlocks.YKK_MOTOR_ITEM.get()));

        YkkMotorBlockEntity motor = helper.getBlockEntity(rel);
        helper.assertTrue(motor != null, "没有方块实体");

        IEnergyStorage cap = level.getCapability(
                Capabilities.EnergyStorage.BLOCK, abs, null, null, Direction.UP);
        helper.assertTrue(cap != null, "YKK 电机也查不到 IEnergyStorage（判据或注册有问题）");
        helper.assertTrue(cap.canReceive(), "YKK 电机应可输入电能");
        int accepted = cap.receiveEnergy(1000, false);
        helper.assertTrue(accepted > 0, "YKK 电机收不下电（实际 " + accepted + "）");
        helper.assertTrue(motor.storedEnergy() > 0, "YKK 电机电量没涨");
        helper.succeed();
    }
}
