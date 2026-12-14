package com.example.createphotonics.gametest;

import com.example.createphotonics.item.EnergyTooltip;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.List;

/**
 * 物品悬停的「能量条 + 数字」（{@link EnergyTooltip}）。
 *
 * <h2>为什么这套能测</h2>
 * 它是纯函数：输入电量/容量，输出一个 {@link Component}。{@code Component#getString()} 在
 * 服务端也能拿到纯文本，所以"几格、数字对不对"都能直接断言 —— 不必进游戏看渲染。
 *
 * <p>渲染层（颜色、字形）仍需人工确认；这里只守<b>逻辑</b>：
 * 格数比例、上下夹取、千分位与单位。
 */
@GameTestHolder("create_photonics")
@PrefixGameTestTemplate(false)
public class EnergyTooltipTest {

    /** 渲染一行的纯文本 */
    private static String render(int energy, int capacity) {
        List<Component> tip = new ArrayList<>();
        EnergyTooltip.append(tip, energy, capacity);
        return tip.get(0).getString();
    }

    /** 点亮了多少格（█ 的个数） */
    private static long filled(String s) {
        return s.chars().filter(c -> c == '█').count();
    }

    /** 未点亮的格数（░ 的个数） */
    private static long empty(String s) {
        return s.chars().filter(c -> c == '░').count();
    }

    @GameTest(template = "panelarena", skyAccess = true, batch = "acc", timeoutTicks = 60)
    public void barScalesWithCharge(GameTestHelper helper) {
        helper.assertTrue(filled(render(1_000_000, 1_000_000)) == 10, "满电应为 10 格");
        helper.assertTrue(filled(render(500_000, 1_000_000)) == 5, "半电应为 5 格");
        helper.assertTrue(filled(render(0, 1_000_000)) == 0, "空电应为 0 格");
        helper.assertTrue(empty(render(0, 1_000_000)) == 10, "空电时 10 格全空");
        // 有电但不足半格：必须点亮 1 格，否则"有电却全空"会被当成 bug
        helper.assertTrue(filled(render(1, 1_000_000)) == 1, "有电但不足半格应点亮 1 格");
        // 超容量按满格夹取
        helper.assertTrue(filled(render(9_999_999, 1_000_000)) == 10, "超容量应按满格夹取");
        // 负电量按 0
        helper.assertTrue(filled(render(-5, 1_000_000)) == 0, "负电量应按 0 处理");
        helper.succeed();
    }

    @GameTest(template = "panelarena", skyAccess = true, batch = "acc", timeoutTicks = 60)
    public void numbersAreReadable(GameTestHelper helper) {
        String s = render(1_234_567, 2_000_000);
        helper.assertTrue(s.contains("1,234,567"), "应显示带千分位的电量，实际 " + s);
        helper.assertTrue(s.contains("2,000,000"), "应显示带千分位的容量，实际 " + s);
        helper.assertTrue(s.contains("FE"), "应带 FE 单位，实际 " + s);

        // 容量 0（例如没装片数的空框架）：仍要出数字，不能除零或抛异常
        String zero = render(0, 0);
        helper.assertTrue(zero.contains("0 / 0"), "容量 0 时应显示 0 / 0，实际 " + zero);
        helper.assertTrue(filled(zero) == 0 && empty(zero) == 10, "容量 0 时应全空");
        helper.succeed();
    }
}
