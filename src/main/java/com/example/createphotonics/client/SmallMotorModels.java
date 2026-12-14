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
 * 缓存小电机的两块已烘焙模型（静态主体 + 传动轴）。
 *
 * <p>与 {@link YkkMotorModels} 同一套做法的理由：这两个模型是<b>独立 OBJ</b>、
 * 不挂在任何 blockstate 上，必须先用 {@code ModelEvent.RegisterAdditional} 登记才会被烘焙；
 * 取不到时只打一次日志然后静默跳过绘制，不让日志每帧刷屏。
 *
 * <p>单独一份而不是和 YKK 共用，是因为两台的模型文件名不同、且各自独立失效：
 * 将来只换其中一台的模型时，不需要动另一台的缓存。
 */
@OnlyIn(Dist.CLIENT)
public final class SmallMotorModels {

    private static final Logger LOGGER = LogUtils.getLogger();

    public static final ModelResourceLocation BODY = standalone("small_motor_body");
    public static final ModelResourceLocation SHAFT = standalone("small_motor_shaft");

    private static BakedModel bodyCache;
    private static BakedModel shaftCache;
    private static boolean warned;

    private SmallMotorModels() {
    }

    private static ModelResourceLocation standalone(String path) {
        return ModelResourceLocation.standalone(
                ResourceLocation.fromNamespaceAndPath("create_photonics", "block/" + path));
    }

    public static BakedModel body() {
        if (bodyCache == null) {
            bodyCache = resolve(BODY, "small_motor_body");
        }
        return bodyCache;
    }

    public static BakedModel shaft() {
        if (shaftCache == null) {
            shaftCache = resolve(SHAFT, "small_motor_shaft");
        }
        return shaftCache;
    }

    private static BakedModel resolve(ModelResourceLocation mrl, String what) {
        var manager = Minecraft.getInstance().getModelManager();
        BakedModel model = manager.getModel(mrl);
        if (model == manager.getMissingModel()) {
            // 兜底：RegisterAdditional 的键（standalone 变体）与烘焙表的键不一致时，
            // 再按"空变体 / inventory 变体"两种写法各试一次，避免整块变隐形。
            for (ModelResourceLocation alt : alternatives(mrl)) {
                BakedModel other = manager.getModel(alt);
                if (other != manager.getMissingModel()) {
                    return other;
                }
            }
            if (!warned) {
                warned = true;
                LOGGER.error("小电机模型 {} 未烘焙成功（{}）—— 检查 OBJ/MTL/贴图是否打进包内。"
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
