package com.example.createphotonics.client;

import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import org.slf4j.Logger;

/**
 * 缓存 YKK 电机的两块已烘焙模型。
 *
 * <h2>为什么要单独缓存</h2>
 * 这两个模型是**独立 OBJ**（不挂在任何 blockstate 上），所以必须先用
 * {@code ModelEvent.RegisterAdditional} 登记，烘焙后才能通过
 * {@code ModelManager#getModel} 取到。渲染器每帧去取一次会走 map 查找，虽然不贵，
 * 但更重要的是要处理"取不到"的情况：资源缺失时只打一次日志，然后静默跳过绘制，
 * 不让日志每帧刷屏。
 *
 * <h2>失效</h2>
 * F3+T 重载资源后旧对象失效，所以 {@code ModelEvent.BakingCompleted} 里复位一次。
 */
@OnlyIn(Dist.CLIENT)
public final class YkkMotorModels {

    private static final Logger LOGGER = LogUtils.getLogger();

    public static final ModelResourceLocation BODY = standalone("ykk_motor_body");
    public static final ModelResourceLocation SHAFT = standalone("ykk_motor_shaft");

    private static BakedModel bodyCache;
    private static BakedModel shaftCache;
    private static boolean warned;

    private YkkMotorModels() {
    }

    private static ModelResourceLocation standalone(String path) {
        return ModelResourceLocation.standalone(
                ResourceLocation.fromNamespaceAndPath("create_photonics", "block/" + path));
    }

    public static BakedModel body() {
        if (bodyCache == null) {
            bodyCache = resolve(BODY, "ykk_motor_body");
        }
        return bodyCache;
    }

    public static BakedModel shaft() {
        if (shaftCache == null) {
            shaftCache = resolve(SHAFT, "ykk_motor_shaft");
        }
        return shaftCache;
    }

    private static BakedModel resolve(ModelResourceLocation mrl, String what) {
        var manager = Minecraft.getInstance().getModelManager();
        BakedModel model = manager.getModel(mrl);
        if (model == manager.getMissingModel()) {
            // 兜底：万一 RegisterAdditional 的键（standalone 变体）与烘焙表的键不一致，
            // 再按"空变体 + 直接模型路径"两种写法各试一次，避免整块变成隐形。
            for (ModelResourceLocation alt : alternatives(mrl)) {
                BakedModel other = manager.getModel(alt);
                if (other != manager.getMissingModel()) {
                    return other;
                }
            }
            if (!warned) {
                warned = true;
                LOGGER.error("YKK 电机模型 {} 未烘焙成功（{}）—— 检查 OBJ/MTL/贴图是否打进包内。"
                        + "本次会话不再重复提示。", mrl, what);
            }
            return null;
        }
        return model;
    }

    private static ModelResourceLocation[] alternatives(ModelResourceLocation mrl) {
        return new ModelResourceLocation[]{
                new ModelResourceLocation(mrl.id(), ""),
                new ModelResourceLocation(mrl.id(), "inventory"),
        };
    }

    /** 资源重载后复位（烘焙产物已换对象） */
    public static void invalidate() {
        bodyCache = null;
        shaftCache = null;
        warned = false;
    }
}
