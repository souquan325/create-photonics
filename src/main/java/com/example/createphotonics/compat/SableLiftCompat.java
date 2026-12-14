package com.example.createphotonics.compat;

import com.example.createphotonics.block.PhotovoltaicSailBlock;
import com.example.createphotonics.block.SolarPanelType;
import com.example.createphotonics.compat.sable.SableSailFactory;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.fml.ModList;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Method;

/**
 * 光伏风帆的 Sable 升力接管开关（<b>本类不引用任何 Sable 类型</b>，未装 Sable 也能加载）。
 *
 * <h2>要解决的问题</h2>
 * Sable 用 {@code instanceof BlockSubLevelLiftProvider} 判定谁能产生升力，
 * 而 {@code instanceof} 无法用反射伪造 —— 接口必须是方块类的<b>超接口</b>。
 * 本模组又不硬依赖 Sable（装了才生效），于是分成三种情况：
 * <table border="1">
 *   <tr><th>情况</th><th>注册的方块类</th><th>结果</th></tr>
 *   <tr><td>没装 Sable</td><td>{@link PhotovoltaicSailBlock}</td><td>纯光伏板，不含任何 Sable 引用</td></tr>
 *   <tr><td>装了且接口对得上</td><td>{@code SableSailBlock}</td><td>继承全部默认气动系数，与 Create 风帆一致</td></tr>
 *   <tr><td>装了但接口签名变了</td><td>{@link PhotovoltaicSailBlock}</td><td>退回纯板 + 一条 WARN，不崩</td></tr>
 * </table>
 *
 * <h2>为什么类加载是安全的</h2>
 * 只有 {@link #createSail} 走 {@code SableSailFactory} 这一句才需要 Sable 的类型，
 * 而它被 {@link #isAvailable()} 挡住。JVM 的符号引用是<b>首次执行到该指令</b>才解析，
 * 所以未装 Sable 时 {@code SableSailFactory} / {@code SableSailBlock} 永远不会被加载，
 * 也就不会出现 {@code NoClassDefFoundError}。
 * 这也是为什么实例化要绕一层工厂类：直接在同一个方法里 {@code new SableSailBlock(...)}
 * 会让栈帧类型里出现它，可能在校验阶段就被提前解析。
 *
 * <h2>为什么要运行时校验签名</h2>
 * 编译桩（{@code libs/sable-api/src}）只是照着 sable-main 抄的方法签名。
 * 如果哪天 Sable 改了名字（例如去掉 {@code sable$} 前缀），
 * 我们就会"implements 成功但不覆盖任何方法" → Sable 调用时抛 {@code AbstractMethodError}。
 * 这里显式反射检查一次，对不上就直接放弃升力，
 * 把"一次崩溃"换成"少一个特性 + 一行日志"。
 */
public final class SableLiftCompat {

    private static final Logger LOGGER = LoggerFactory.getLogger("create_photonics/sable_lift");

    /** Sable 的真实升力接口（字符串形式：本类不 import，未装 Sable 时可安全加载） */
    private static final String LIFT_IFACE = "dev.ryanhcode.sable.api.block.BlockSubLevelLiftProvider";
    private static final String COM_IFACE = "dev.ryanhcode.sable.api.block.BlockSubLevelCustomCenterOfMass";
    /** 必须覆盖的抽象方法名（其余全是 default，靠继承拿 Sable 的默认气动系数） */
    private static final String NORMAL_METHOD = "sable$getNormal";

    /** 结果缓存：true=能接管，false=不能（含"装了但签名不符"） */
    private static volatile Boolean available;
    private static volatile boolean loggedOnce;

    private SableLiftCompat() {
    }

    /** Sable 升力是否可用（首次调用做 ModList + 反射校验，之后只读缓存） */
    public static boolean isAvailable() {
        Boolean cached = available;
        if (cached != null) {
            return cached;
        }
        boolean ok;
        try {
            ok = ModList.get().isLoaded("sable") && interfacesMatch();
        } catch (Throwable t) {
            ok = false;
            LOGGER.debug("[Sable] 升力可用性检测异常，按不可用处理：{}", t.toString());
        }
        available = ok;
        if (!loggedOnce) {
            loggedOnce = true;
            if (ok) {
                LOGGER.info("[Sable] 已接管光伏风帆的升力（继承 Sable 默认气动系数，与 Create 风帆一致）");
            } else if (ModList.get().isLoaded("sable")) {
                LOGGER.warn("[Sable] 已安装但升力接口签名不符（缺 {}），光伏风帆退回纯光伏板",
                        NORMAL_METHOD);
            }
        }
        return ok;
    }

    /**
     * 创建光伏风帆方块：装 Sable 且接口匹配时用带升力的子类，否则用普通实现。
     *
     * <p>返回类型是 {@link PhotovoltaicSailBlock}（不含任何 Sable 类型），
     * 这样调用方（含 {@code MapCodec} 的 lambda）的签名里不会出现 Sable 相关类。
     */
    public static PhotovoltaicSailBlock createSail(Block.Properties props, SolarPanelType type) {
        if (!isAvailable()) {
            return new PhotovoltaicSailBlock(props, type);
        }
        try {
            return SableSailFactory.create(props, type);
        } catch (Throwable t) {
            // 链接/初始化失败也要能开服：退回普通风帆，并把缓存关掉免得每块都抛一次
            available = false;
            LOGGER.warn("[Sable] 升力方块实例化失败，已退回纯光伏风帆：{}", t.toString());
            return new PhotovoltaicSailBlock(props, type);
        }
    }

    private static boolean interfacesMatch() throws Exception {
        ClassLoader cl = SableLiftCompat.class.getClassLoader();
        Class<?> lift = Class.forName(LIFT_IFACE, false, cl);
        Class<?> com = Class.forName(COM_IFACE, false, cl);
        if (!lift.isInterface() || !com.isInterface()) {
            return false;
        }
        return declaresLiftNormal(lift) && declaresCenterOfMass(com);
    }

    private static boolean declaresLiftNormal(Class<?> iface) {
        for (Method m : iface.getMethods()) {
            if (NORMAL_METHOD.equals(m.getName())
                    && m.getParameterCount() == 1
                    && m.getParameterTypes()[0] == BlockState.class
                    && m.getReturnType() == Direction.class) {
                return true;
            }
        }
        return false;
    }

    /** 质心接口的方法名/签名同样要核对，否则子类会链接失败 */
    private static boolean declaresCenterOfMass(Class<?> iface) {
        for (Method m : iface.getMethods()) {
            if ("getCenterOfMass".equals(m.getName())
                    && m.getParameterCount() == 2
                    && m.getReturnType() == org.joml.Vector3dc.class) {
                return true;
            }
        }
        return false;
    }
}
