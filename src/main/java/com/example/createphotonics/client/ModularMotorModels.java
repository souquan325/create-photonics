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
 * 缓存模块化电机 BER 要用的独立模型（传动杆 + 3 种升级叠层 + 两端的端面）。
 *
 * <p>这些模型没挂在任何 blockstate 上（方块本体只挂 {@code modular_motor_base}），
 * 所以必须先用 {@code ModelEvent.RegisterAdditional} 登记、烘焙后才能通过
 * {@code ModelManager#getModel} 取到（与 {@link YkkMotorModels} 同一套路）。
 */
@OnlyIn(Dist.CLIENT)
public final class ModularMotorModels {

    private static final Logger LOGGER = LogUtils.getLogger();

    public static final ModelResourceLocation SHAFT = standalone("modular_motor_shaft");
    public static final ModelResourceLocation POWER = standalone("modular_motor_power");
    public static final ModelResourceLocation CAPACITY_1 = standalone("modular_motor_capacity_1");
    public static final ModelResourceLocation CAPACITY_2 = standalone("modular_motor_capacity_2");
    public static final ModelResourceLocation END_NORTH = standalone("modular_motor_end_north");
    public static final ModelResourceLocation END_SOUTH = standalone("modular_motor_end_south");

    private static BakedModel shaftCache;
    private static BakedModel powerCache;
    private static BakedModel capacity1Cache;
    private static BakedModel capacity2Cache;
    private static BakedModel endNorthCache;
    private static BakedModel endSouthCache;
    private static boolean warned;

    private ModularMotorModels() {
    }

    private static ModelResourceLocation standalone(String path) {
        return ModelResourceLocation.standalone(
                ResourceLocation.fromNamespaceAndPath("create_photonics", "block/" + path));
    }

    public static BakedModel shaft() {
        if (shaftCache == null) {
            shaftCache = resolve(SHAFT, "modular_motor_shaft");
        }
        return shaftCache;
    }

    public static BakedModel power() {
        if (powerCache == null) {
            powerCache = resolve(POWER, "modular_motor_power");
        }
        return powerCache;
    }

    public static BakedModel capacity1() {
        if (capacity1Cache == null) {
            capacity1Cache = resolve(CAPACITY_1, "modular_motor_capacity_1");
        }
        return capacity1Cache;
    }

    public static BakedModel capacity2() {
        if (capacity2Cache == null) {
            capacity2Cache = resolve(CAPACITY_2, "modular_motor_capacity_2");
        }
        return capacity2Cache;
    }

    public static BakedModel endNorth() {
        if (endNorthCache == null) {
            endNorthCache = resolve(END_NORTH, "modular_motor_end_north");
        }
        return endNorthCache;
    }

    public static BakedModel endSouth() {
        if (endSouthCache == null) {
            endSouthCache = resolve(END_SOUTH, "modular_motor_end_south");
        }
        return endSouthCache;
    }

    private static BakedModel resolve(ModelResourceLocation mrl, String what) {
        var manager = Minecraft.getInstance().getModelManager();
        BakedModel model = manager.getModel(mrl);
        if (model == manager.getMissingModel()) {
            // 兜底：万一 RegisterAdditional 的键与烘焙表的键不一致，再按另外两种写法各试一次
            for (ModelResourceLocation alt : alternatives(mrl)) {
                BakedModel other = manager.getModel(alt);
                if (other != manager.getMissingModel()) {
                    return other;
                }
            }
            if (!warned) {
                warned = true;
                LOGGER.error("模块化电机模型 {} 未烘焙成功（{}）—— 检查 JSON/贴图是否打进包内。"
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
        shaftCache = null;
        powerCache = null;
        capacity1Cache = null;
        capacity2Cache = null;
        endNorthCache = null;
        endSouthCache = null;
        warned = false;
    }
}
