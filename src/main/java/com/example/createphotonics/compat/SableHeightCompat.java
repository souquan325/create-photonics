package com.example.createphotonics.compat;

import net.minecraft.core.Vec3i;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.ModList;
import org.joml.Matrix4d;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;

/**
 * Sable 软兼容层：把"面板在结构（子世界）里的坐标"投影回父世界坐标。
 *
 * 目的：结构内的面板必须用**父世界坐标**去采样高度 / 群系 / 光照，
 * 否则会拿到 plot 区（x≈2048 万）的群系与另一套高度上限，导致同高度发电量不一致。
 *
 * 为什么用反射：本 mod 没有把 sable 作为编译依赖，直接 import 会编译失败，
 * 且未装 Sable 时还会类加载报错。任何一步失败都退回"不可用"，对原有发电逻辑零影响。
 *
 * <h2>性能：从"每面板两次反射"到"每结构每 4 tick 两次"</h2>
 *
 * <p>Sable 的子世界是父 {@code ServerLevel} 里的 plot 区（{@code ServerSubLevel(ServerLevel, int, int, Pose3d)}），
 * 面板实体本身就在那个 plot 里，所以每次投影都要问 Sable。原先每个面板每 4 tick 各问一次
 * （{@code getContaining} + {@code projectOutOfSubLevel}），128 块阵列就是 32 次/秒的反射 + 空间查询。
 *
 * <p>现在分两层摊掉：
 * <ol>
 *   <li><b>成员身份</b>（{@link #subLevelOf}）：由调用方按 20 tick 缓存 —— 装配/拆卸都会走
 *       {@code neighborChanged}，所以 1 秒粒度足够；</li>
 *   <li><b>投影</b>（{@link #worldPosition}）：按**结构**共享一帧。同一结构里刚体变换相同，
 *       所以只投影一次锚点、只烘一次姿态矩阵，其余面板用**位置差量**做纯数学变换
 *       （{@code A·(p−p0)} 与两次完整投影等价，因为平移项在差量里抵消 —— 这对旋转/缩放同样成立）。</li>
 * </ol>
 *
 * <p>反射调用改用 {@link MethodHandle}：{@code Method.invoke} 每次都要分配 {@code Object[]}，
 * 而句柄的多态 {@code invoke} 调用没有这个分配。
 */
public final class SableHeightCompat {

    private static final Logger LOGGER = LoggerFactory.getLogger("create_photonics/sable");

    /** 每结构共享的投影帧存活 tick 数：与面板自己的投影缓存同频（4 tick），新鲜度不比原来差 */
    private static final int FRAME_TICKS = 4;
    /** 帧表上限：结构数异常时直接清空重建，避免无界增长 */
    private static final int MAX_FRAMES = 64;

    private SableHeightCompat() {
    }

    /*
     * 可见性：这些字段被主线程写、可能被任何线程读（线程化模组会在自己的工作线程
     * 里访问方块实体）。全部标 volatile 提供 happens-before；初始化本身用
     * synchronized + 「先写句柄、最后写 companion」的发布顺序，
     * 保证任何线程只要看到 companion != null，所有句柄必然已就绪。
     */
    private static volatile Boolean installed;
    /** 客户端 / 服务端分别记录失败，避免一端失败把另一端也关掉（单人游戏同 JVM） */
    private static volatile boolean brokenClient;
    private static volatile boolean brokenServer;
    private static volatile boolean loggedFirstSuccess;

    private static volatile Object companion;
    private static volatile MethodHandle mhGetContaining;
    private static volatile MethodHandle mhProjectOut;
    private static volatile MethodHandle mhUniqueId;
    private static volatile MethodHandle mhLogicalPose;
    private static volatile MethodHandle mhBakeIntoMatrix;
    /** 反射初始化失败后不再重试，避免每次调用都做一次 Class.forName */
    private static volatile boolean initFailed;

    /**
     * 每结构共享的投影帧。
     *
     * <p>{@code linear} 是姿态矩阵的 3×3 部分：世界坐标 = 锚点世界坐标 + linear·(本块中心 − 锚点中心)。
     * 该式对平移/旋转/缩放都精确成立（差量抵消平移与 rotationPoint）。
     */
    private record Frame(Vec3 anchorWorld, Vec3 anchorLocal, Matrix4d linear, long born) {
    }

    private static final Map<Object, Frame> FRAMES = new HashMap<>();

    /** Sable 是否已安装（结果缓存；ModList 在加载完成后才可用，因此延迟到首次调用） */
    public static boolean isInstalled() {
        Boolean cached = installed;
        if (cached != null) {
            return cached;
        }
        boolean ok;
        try {
            ok = ModList.get().isLoaded("sable");
        } catch (Throwable t) {
            ok = false;
        }
        // 并发首次调用会重复计算，但结果幂等；用局部变量返回，避免拆箱时被另一线程读到 null
        installed = ok;
        return ok;
    }

    /**
     * 面板是否在某个物理结构（子世界）里；是则返回该结构的**不透明句柄**，否则 {@code null}。
     *
     * <p>返回值只用于回传给 {@link #worldPosition}，调用方不要解析它 ——
     * 解析就意味着把 Sable 的类型泄漏进主代码。
     *
     * <p><b>调用方应按 20 tick 缓存本结果</b>：成员身份只在装配/拆卸时变化，
     * 而这两条路径都会触发方块的邻居更新。
     */
    public static Object subLevelOf(Level level, BlockEntity be) {
        if (!isInstalled() || level == null || be == null) {
            return null;
        }
        boolean client = level.isClientSide();
        if (client ? brokenClient : brokenServer) {
            return null;
        }
        try {
            Object c = ready();
            if (c == null) {
                return null;
            }
            return (Object) mhGetContaining.invoke(c, level, be.getBlockPos());
        } catch (Throwable t) {
            fail(client, t);
            return null;
        }
    }

    /**
     * 把面板位置投影到父世界坐标。
     *
     * @param subLevel {@link #subLevelOf} 的返回值（为 {@code null} 时直接返回 {@code null}）
     * @return 父世界坐标；Sable 未安装 / 反射失败 / 不在结构内时返回 {@code null}（调用方应退回原坐标）
     */
    public static Vec3 worldPosition(Level level, Object subLevel, BlockEntity be) {
        if (!isInstalled() || subLevel == null || level == null || be == null) {
            return null;
        }
        boolean client = level.isClientSide();
        if (client ? brokenClient : brokenServer) {
            return null;
        }
        Frame frame;
        try {
            frame = frameFor(level, subLevel, be);
        } catch (Throwable t) {
            fail(client, t);
            return null;
        }
        if (frame == null) {
            return null;
        }
        Vec3 center = Vec3.atCenterOf(be.getBlockPos());
        if (frame.linear() == null) {
            // 拿不到姿态矩阵：退回逐面板投影（与旧行为一致，只是仍然省掉了 getContaining）
            try {
                Object projected = mhProjectOut.invoke(ready(), level, center);
                return projected instanceof Vec3 world ? world : null;
            } catch (Throwable t) {
                fail(client, t);
                return null;
            }
        }
        Matrix4d m = frame.linear();
        double dx = center.x - frame.anchorLocal().x;
        double dy = center.y - frame.anchorLocal().y;
        double dz = center.z - frame.anchorLocal().z;
        // 手写 3×3 乘法：JOML 的 transformDirection 会归一化，缩放过就不对了
        double wx = m.m00() * dx + m.m10() * dy + m.m20() * dz;
        double wy = m.m01() * dx + m.m11() * dy + m.m21() * dz;
        double wz = m.m02() * dx + m.m12() * dy + m.m22() * dz;
        Vec3 anchor = frame.anchorWorld();
        if (!loggedFirstSuccess) {
            loggedFirstSuccess = true;
            LOGGER.info("[Sable] 投影成功：local={} → world={}（按结构共享帧）", be.getBlockPos(),
                    anchor.add(wx, wy, wz));
        }
        return anchor.add(wx, wy, wz);
    }

    // ---------------------------------------------------------------- 帧缓存

    private static Frame frameFor(Level level, Object subLevel, BlockEntity be) throws Throwable {
        long now = level.getGameTime();
        Object key = frameKey(subLevel);
        Frame existing = FRAMES.get(key);
        if (existing != null && now >= existing.born() && now - existing.born() < FRAME_TICKS) {
            return existing;
        }
        Object c = ready();
        if (c == null) {
            return null;
        }
        Vec3 anchorLocal = Vec3.atCenterOf(be.getBlockPos());
        Object projected = mhProjectOut.invoke(c, level, anchorLocal);
        if (!(projected instanceof Vec3 anchorWorld)) {
            return null;
        }
        // 姿态矩阵只烘一次；失败就退回逐面板投影
        Matrix4d linear = null;
        MethodHandle poseHandle = mhLogicalPose;
        MethodHandle bakeHandle = mhBakeIntoMatrix;
        if (poseHandle != null && bakeHandle != null) {
            Object pose = poseHandle.invoke(subLevel);
            if (pose != null) {
                Matrix4d m = new Matrix4d();
                bakeHandle.invoke(pose, m);
                linear = m;
            }
        }
        Frame frame = new Frame(anchorWorld, anchorLocal, linear, now);
        if (FRAMES.size() >= MAX_FRAMES) {
            FRAMES.clear();   // 结构数异常时不无界增长
        }
        FRAMES.put(key, frame);
        return frame;
    }

    private static Object frameKey(Object subLevel) {
        MethodHandle unique = mhUniqueId;
        if (unique != null) {
            try {
                Object id = unique.invoke(subLevel);
                if (id != null) {
                    return id;
                }
            } catch (Throwable ignored) {
                // 退化为对象本身（identity）
            }
        }
        return subLevel;
    }

    // ---------------------------------------------------------------- 反射初始化

    /** 返回 companion 实例；未就绪则尝试初始化一次 */
    private static Object ready() {
        Object c = companion;
        if (c != null) {
            return c;
        }
        return initReflection() ? companion : null;
    }

    private static synchronized boolean initReflection() {
        if (companion != null) {
            return true;      // 已被其它线程初始化完成
        }
        if (initFailed) {
            return false;     // 失败过就不再重试
        }
        try {
            Class<?> companionClass = Class.forName("dev.ryanhcode.sable.companion.SableCompanion");
            Class<?> subLevelClass = Class.forName("dev.ryanhcode.sable.companion.SubLevelAccess");
            Class<?> poseClass = Class.forName("dev.ryanhcode.sable.companion.math.Pose3dc");
            Field instanceField = companionClass.getField("INSTANCE");

            Method containing = companionClass.getMethod("getContaining", Level.class, Vec3i.class);
            Method project = companionClass.getMethod("projectOutOfSubLevel", Level.class, Vec3.class);
            Method uniqueId = subLevelClass.getMethod("getUniqueId");
            Method logicalPose = subLevelClass.getMethod("logicalPose");
            Method bake = poseClass.getMethod("bakeIntoMatrix", Matrix4d.class);

            MethodHandles.Lookup lookup = MethodHandles.publicLookup();
            // 发布顺序：先句柄，最后 companion。companion 是其它线程判断「已就绪」的标志。
            mhBakeIntoMatrix = lookup.unreflect(bake);
            mhLogicalPose = lookup.unreflect(logicalPose);
            mhUniqueId = lookup.unreflect(uniqueId);
            mhProjectOut = lookup.unreflect(project);
            mhGetContaining = lookup.unreflect(containing);
            companion = instanceField.get(null);
            return true;
        } catch (Throwable t) {
            initFailed = true;
            brokenClient = true;
            brokenServer = true;
            LOGGER.warn("[Sable] 反射初始化失败，兼容关闭：{}", t.toString());
            return false;
        }
    }

    private static void fail(boolean client, Throwable t) {
        if (client) {
            brokenClient = true;
        } else {
            brokenServer = true;
        }
        LOGGER.warn("[Sable] 坐标投影失败，已停用本端兼容：{}", t.toString());
    }
}
