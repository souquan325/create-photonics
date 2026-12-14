package com.example.createphotonics.compat;

import com.example.createphotonics.PhotonicsMod;
import com.example.createphotonics.item.FanHatItem;
import com.example.createphotonics.item.ModItems;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.fml.common.EventBusSubscriber;

/**
 * Curios（头饰栏）兼容：让鸭舌帽能放进 Curios 的 {@code head} 槽，并且**在那个槽里也照常工作**。
 *
 * <h2>为什么必须单独接一层</h2>
 * 放进 Curios 槽的物品**不在**玩家主背包里，所以：
 * <ol>
 *   <li>{@code FanHatItem#inventoryTick} 根本不触发（耗电、冷热、日照充电全停）；</li>
 *   <li>原来"是否戴着"用的是 {@code getItemBySlot(HEAD) == stack}，Curios 槽里这判据恒为假，
 *       会被当成"没戴"。</li>
 * </ol>
 * 所以这里实现 {@code ICurioItem#curioTick} 直接调 {@link FanHatItem#tickWorn}，
 * 和头盔槽共用同一份结算逻辑。
 *
 * <h2>没装 Curios 会怎样</h2>
 * 引用 Curios 类型的字节码**全部**在 {@link Impl} 里，而 {@code Impl} 只在
 * {@link ModList#isLoaded(String)} 为真时才会被类加载 —— 没装 Curios 的整合包
 * 连 {@code NoClassDefFoundError} 的机会都没有。编译期是 {@code compileOnly}，
 * Curios 的类不进发布 jar。
 */
@EventBusSubscriber(modid = PhotonicsMod.MOD_ID)
public final class CuriosCompat {

    private CuriosCompat() {
    }

    /** 必须等注册表填好（DeferredItem 已 .get() 可用）再注册，所以挂在公共 setup 阶段 */
    @SubscribeEvent
    public static void onCommonSetup(FMLCommonSetupEvent event) {
        if (!ModList.get().isLoaded("curios")) {
            return;
        }
        event.enqueueWork(Impl::register);
    }

    /**
     * 这个玩家身上（Curios 头饰栏里）有没有戴着鸭舌帽。
     *
     * <p>给 {@link FanHatItem#inventoryTick} 用：头盔槽里没有帽子时，它原本要判定
     * "没戴 → 收尾"。但帽子放在头饰栏时头盔槽本来就是空的 —— 不查这一下，
     * 背包里再放一顶帽子就会每 tick 把 buff 撤掉（和 §44 那个背包 bug 同一类）。
     */
    public static boolean isWornInCurios(Player player) {
        return ModList.get().isLoaded("curios") && Impl.isWorn(player);
    }

    /** 真正的 Curios 引用都关在这里：只有装了 Curios 才会被加载 */
    private static final class Impl {

        /** 头饰栏里是否已有任意一款鸭舌帽 */
        private static boolean isWorn(Player player) {
            return top.theillusivec4.curios.api.CuriosApi.getCuriosInventory(player)
                    .map(handler -> handler
                            .findFirstCurio(s -> s.getItem() instanceof FanHatItem)
                            .isPresent())
                    .orElse(false);
        }

        private static void register() {
            HatCurio curio = new HatCurio();
            top.theillusivec4.curios.api.CuriosApi.registerCurio(ModItems.FAN_HAT.get(), curio);
            top.theillusivec4.curios.api.CuriosApi.registerCurio(ModItems.SOLAR_FAN_HAT.get(), curio);
        }

        private static final class HatCurio
                implements top.theillusivec4.curios.api.type.capability.ICurioItem {

            @Override
            public void curioTick(top.theillusivec4.curios.api.SlotContext ctx, ItemStack stack) {
                if (!(ctx.entity() instanceof Player player) || player.level().isClientSide()) {
                    return;
                }
                // **双戴去重**：头盔槽已经戴着同款时，以头盔槽那顶结算。
                // 否则两顶各扣一份电、各跑一遍冷热，续航凭空掉一半。
                if (player.getItemBySlot(EquipmentSlot.HEAD).getItem() instanceof FanHatItem) {
                    return;
                }
                if (stack.getItem() instanceof FanHatItem hat) {
                    hat.tickWorn(stack, player, player.level());
                }
            }

            @Override
            public void onUnequip(top.theillusivec4.curios.api.SlotContext ctx,
                                  ItemStack stack, ItemStack newStack) {
                // 和摘头盔一致：立刻撤效果 + 冷气清零，而不是等效果自己过期
                if (ctx.entity() instanceof Player player && !player.level().isClientSide()) {
                    FanHatItem.onUnequipped(stack, player);
                }
            }
        }
    }
}
