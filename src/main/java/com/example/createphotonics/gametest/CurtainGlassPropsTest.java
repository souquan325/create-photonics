package com.example.createphotonics.gametest;

import com.example.createphotonics.block.ModBlocks;
import com.example.createphotonics.block.SolarPanelBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * 玻璃幕墙的「玻璃语义」（0.6.0 §55，2026-12-12 用户要求 1~10 项全加）。
 *
 * <p>逐项钉住，避免以后有人把 {@code curtainProps()} 又改回通用面板属性：
 * 音效 / 地图色 / 硬度 / 爆抗 / 不窒息 / 不挡视线 / 不导红石 / 透天光 / 不长怪 / 直接掉落。
 */
@GameTestHolder("create_photonics")
@PrefixGameTestTemplate(false)
public class CurtainGlassPropsTest {

    private static final int Y = 5;

    private static BlockState curtain() {
        return PanelTestSupport.flatState(ModBlocks.GLASS_CURTAIN_WALL.get());
    }

    @GameTest(template = "panelarena_large", batch = "curtainGlassSound", timeoutTicks = 40)
    public void soundIsVanillaGlass(GameTestHelper helper) {
        SoundType sound = curtain().getSoundType();
        helper.assertTrue(sound == SoundType.GLASS, "音效类型应直接是 SoundType.GLASS");
        helper.assertTrue(sound.getBreakSound() == SoundType.GLASS.getBreakSound(), "破坏音效应为玻璃");
        helper.assertTrue(sound.getPlaceSound() == SoundType.GLASS.getPlaceSound(), "放置音效应为玻璃");
        helper.assertTrue(sound.getStepSound() == SoundType.GLASS.getStepSound(), "踩踏音效应为玻璃");
        helper.assertTrue(sound.getHitSound() == SoundType.GLASS.getHitSound(), "打击音效应为玻璃");
        helper.assertTrue(sound.getFallSound() == SoundType.GLASS.getFallSound(), "摔落音效应为玻璃");
        helper.succeed();
    }

    @GameTest(template = "panelarena_large", batch = "curtainGlassHardness", timeoutTicks = 40)
    public void hardnessAndResistanceMatchGlass(GameTestHelper helper) {
        BlockPos pos = helper.absolutePos(new BlockPos(6, Y, 6));
        BlockState state = curtain();
        helper.assertTrue(Math.abs(state.getDestroySpeed(helper.getLevel(), pos) - 0.3F) < 1.0e-6F,
                "破坏硬度应为 0.3（原版玻璃），实际 " + state.getDestroySpeed(helper.getLevel(), pos));
        helper.assertTrue(Math.abs(state.getBlock().getExplosionResistance() - 0.3F) < 1.0e-6F,
                "爆炸抗性应为 0.3，实际 " + state.getBlock().getExplosionResistance());
        helper.assertTrue(state.getBlock() instanceof SolarPanelBlock panel
                        && panel.type() == com.example.createphotonics.block.SolarPanelType.GLASS_CURTAIN,
                "幕墙应仍然是 GLASS_CURTAIN 类型");
        helper.succeed();
    }

    @GameTest(template = "panelarena_large", batch = "curtainGlassSemantics", timeoutTicks = 40)
    public void behavesLikeGlass(GameTestHelper helper) {
        BlockPos pos = helper.absolutePos(new BlockPos(9, Y, 9));
        BlockState state = curtain();
        helper.assertTrue(!state.isSuffocating(helper.getLevel(), pos), "幕墙不应让人窒息");
        helper.assertTrue(!state.isViewBlocking(helper.getLevel(), pos), "幕墙不应挡视线");
        helper.assertTrue(!state.isRedstoneConductor(helper.getLevel(), pos), "幕墙不应是红石导体");
        helper.assertTrue(state.propagatesSkylightDown(helper.getLevel(), pos), "幕墙应透天光");
        helper.assertTrue(!state.isValidSpawn(helper.getLevel(), pos, EntityType.ZOMBIE),
                "幕墙上不应生成生物");
        helper.succeed();
    }

    /** P2-6：17 个幕墙（无色 + 16 色）都必须有掉落表且掉自身，别只测无色那一个 */
    @GameTest(template = "panelarena_large", batch = "curtainGlassDropAll", timeoutTicks = 60)
    public void allCurtainColorsDropThemselves(GameTestHelper helper) {
        java.util.List<net.minecraft.world.level.block.Block> all = new java.util.ArrayList<>();
        all.add(ModBlocks.GLASS_CURTAIN_WALL.get());
        for (var colored : ModBlocks.CURTAIN_COLOR_BLOCKS) {
            all.add(colored.get());
        }
        helper.assertTrue(all.size() == 17, "幕墙方块应为 17 个，实际 " + all.size());
        BlockPos abs = helper.absolutePos(new BlockPos(6, Y, 9));
        for (net.minecraft.world.level.block.Block b : all) {
            java.util.List<net.minecraft.world.item.ItemStack> drops =
                    net.minecraft.world.level.block.Block.getDrops(
                            b.defaultBlockState(), helper.getLevel(), abs, null, null,
                            net.minecraft.world.item.ItemStack.EMPTY);
            boolean ok = drops.stream().anyMatch(stack -> stack.is(b.asItem()));
            helper.assertTrue(ok, "掉落表缺失或不对: " + b.builtInRegistryHolder().key().location()
                    + " 实际掉落=" + drops);
        }
        helper.succeed();
    }
    @GameTest(template = "panelarena_large", batch = "curtainGlassDrop", timeoutTicks = 60)
    public void dropsItselfWhenBroken(GameTestHelper helper) {
        BlockPos pos = new BlockPos(6, Y, 9);
        helper.setBlock(pos, curtain());
        helper.runAfterDelay(2, () -> {
            // GameTest 的 destroyBlock 内部是 drop=false，不会触发掉落表；这里直接走真实掉落查询
            BlockPos abs = helper.absolutePos(pos);
            BlockState state = helper.getBlockState(pos);
            java.util.List<net.minecraft.world.item.ItemStack> drops = net.minecraft.world.level.block.Block.getDrops(
                    state, helper.getLevel(), abs, helper.getLevel().getBlockEntity(abs), null,
                    net.minecraft.world.item.ItemStack.EMPTY);
            boolean found = drops.stream()
                    .anyMatch(stack -> stack.is(ModBlocks.GLASS_CURTAIN_WALL_ITEM.get()));
            helper.assertTrue(found, "破坏幕墙应掉落自身，实际掉落 = " + drops);
            helper.succeed();
        });
    }
}
