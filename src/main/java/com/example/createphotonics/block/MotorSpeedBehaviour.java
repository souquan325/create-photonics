package com.example.createphotonics.block;

import com.simibubi.create.foundation.blockEntity.behaviour.BehaviourType;
import com.simibubi.create.foundation.blockEntity.behaviour.ValueBoxTransform;
import com.simibubi.create.foundation.blockEntity.behaviour.ValueSettingsBoard;
import com.simibubi.create.foundation.blockEntity.behaviour.ValueSettingsBehaviour.ValueSettings;
import com.simibubi.create.foundation.blockEntity.behaviour.ValueSettingsFormatter;
import com.simibubi.create.foundation.blockEntity.behaviour.scrollValue.ScrollValueBehaviour;
import com.mojang.blaze3d.vertex.PoseStack;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.BlockHitResult;

/**
 * YKK 电机的转速面板行为：<b>复用机械动力的转速控制器 UI</b>（{@code ValueSettingsScreen}），
 * 但把面板做成两行。
 *
 * <h2>为什么是两行</h2>
 * Create 的转速控制器（{@code KineticScrollValueBehaviour}）本身就是两行：
 * 第 0 行转向、第 1 行转速。本类沿用这个形状：
 * <ul>
 *   <li>第 {@link #ROW_MODE} 行 —— 自由 / 固定 切换</li>
 *   <li>第 {@link #ROW_SPEED} 行 —— 固定转速 0…256 RPM（0 = 停转）</li>
 * </ul>
 *
 * <h2>为什么模式行也是一条 0…256 的滑块</h2>
 * {@code ValueSettingsBoard} 的 {@code maxValue} 是<b>整块板共用</b>的（屏幕按它算刻度与坐标），
 * 没有"这一行只有两个位置"的表达方式。硬要做二元开关只能自己在 {@code Screen} 里画，
 * 那就不是"复用"了。所以模式行两端各代表一个状态：
 * <b>左端 = 自由</b>、<b>右端 = 固定</b>，以 {@link #MODE_SWITCH_AT} 为界吸附。
 * 拖到左半边就是自由、右半边就是固定，语义上仍然是一个双位开关，
 * 而且行的文字（{@link #formatSettings}）会把当前状态写清楚，不会误读。
 *
 * <h2>自由模式下滑条只读</h2>
 * 自由模式的转速由输入功率决定，拖它没有意义。这里在 {@link #setValueSettings} 里
 * <b>服务端拒绝</b>第 1 行的写入 —— 屏幕仍然能拖（那是 Create 的屏幕，改不了），
 * 但松手后数值不会变，等于只读。面板会在第 1 行显示当前实际转速。
 */
public class MotorSpeedBehaviour extends ScrollValueBehaviour {

    /**
     * 独立的 {@link BehaviourType}。
     *
     * <p>不能沿用 {@code ScrollValueBehaviour.TYPE}：那是所有滚动行为共用的静态常量，
     * 同一次 {@code getBehaviour(TYPE)} 只能拿到第一个，将来本机器再加一个滚动行为就会串。
     */
    public static final BehaviourType<MotorSpeedBehaviour> TYPE = new BehaviourType<>();

    public static final int ROW_MODE = 0;
    public static final int ROW_SPEED = 1;
    /** 模式行以此为界：小于它算自由，否则算固定 */
    public static final int MODE_SWITCH_AT = 128;

    /**
     * 贴片位置：**永不命中**。
     *
     * <p>原来用的是 {@code CenteredSideValueBoxTransform((state, dir) -> dir == UP)}，
     * 那会在顶面正中圈出一块可点击区域 —— Create 的 {@code ValueSettingsInputHandler}
     * 一旦发现 {@code testHit} 为真，就会<b>先一步取消右键事件</b>（并设结果为 SUCCESS），
     * 于是扳手的 {@code WrenchItem#useOn} 永远收不到这次点击：<b>拿着扳手点机器顶部根本转不动</b>。
     *
     * <p>本机器的面板是"点一下打开"（{@code MotorInteract}），不需要 Create 那套
     * "按住 5 tick 打开"的入口；而贴片本身也从不渲染（几何全走 BER）。
     * 所以让它永不命中：既不让 Create 抢事件，也不影响我们自己的入口。
     */
    private static final ValueBoxTransform SLOT = new ValueBoxTransform() {
        @Override
        public Vec3 getLocalOffset(LevelAccessor level, BlockPos pos, BlockState state) {
            return Vec3.ZERO;
        }

        @Override
        public void rotate(LevelAccessor level, BlockPos pos, BlockState state, PoseStack ms) {
        }

        @Override
        public boolean testHit(LevelAccessor level, BlockPos pos, BlockState state, Vec3 localHit) {
            return false;
        }

        @Override
        public boolean shouldRender(LevelAccessor level, BlockPos pos, BlockState state) {
            return false;
        }
    };

    private final AbstractMotorBlockEntity motor;

    public MotorSpeedBehaviour(Component label, AbstractMotorBlockEntity motor) {
        super(label, motor, SLOT);
        this.motor = motor;
        between(0, (int) AbstractMotorBlockEntity.MAX_SPEED);
        value = (int) AbstractMotorBlockEntity.MAX_SPEED;
    }

    @Override
    public BehaviourType<?> getType() {
        return TYPE;
    }

    /**
     * 拿着扳手时，这个值设置行为<b>整块绕开输入</b>。
     *
     * <p>Create 的 {@code ValueSettingsInputHandler} 在遍历行为时先问这个方法，
     * 返回 true 就 {@code continue}，连 {@code testHit} / {@code getHitVec} 都不碰，
     * 也<b>不会</b> {@code event.setCanceled(true)} —— 于是扳手的
     * {@code WrenchItem#useOn} 拿得到这次点击，机器才转得动。
     *
     * <p>为什么不能只靠 {@link #SLOT} 永不命中：
     * <ul>
     *   <li>那条判断里有一个 {@code player instanceof FakePlayer} 的短路 ——
     *       对假玩家一律当成"命中了"（Create 用它给部署器/自动化开路）。
     *       于是任何用假玩家写的用例都验证不到"贴片不命中 ⇒ 不取消"，
     *       也就没法守住这个回归。{@code bypassesInput} 在短路<b>之前</b>生效，
     *       假玩家同样绕得过去。</li>
     *   <li>绕开输入是<b>语义</b>上的正确表达：这台机器的面板入口是我们自己的
     *       {@code MotorInteract}（点一下开），Create 那套"按住 5 tick"的入口
     *       本来就不该对扳手生效。</li>
     * </ul>
     */
    @Override
    public boolean bypassesInput(ItemStack stack) {
        return MotorInteract.isWrench(stack);
    }

    // ---------------------------------------------------------------- 存档

    /**
     * {@code ScrollValueBehaviour} 的读法是 {@code tag.getInt("ScrollValue")}，
     * 键不存在时得到 0 —— 对本机器就是"永远停转"，而且<b>不报错</b>。
     * 0.3.5 及更早的存档里没有这个键（那时转速存在 {@code TargetSpeed} 里），
     * 所以首读必须补默认值，否则老存档里的电机会静默变成 0 转速。
     */
    @Override
    public void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.read(tag, registries, clientPacket);
        if (!tag.contains("ScrollValue")) {
            value = (int) AbstractMotorBlockEntity.MAX_SPEED;
        }
    }

    // ---------------------------------------------------------------- 面板

    @Override
    public ValueSettingsBoard createBoard(Player player, BlockHitResult hitResult) {
        return new ValueSettingsBoard(label, max, 32,
                List.of(Component.translatable(motor.langPrefix() + "row.mode"),
                        Component.translatable(motor.langPrefix() + "row.speed")),
                new ValueSettingsFormatter(this::formatSettings));
    }

    /**
     * 面板上显示的值文字。
     *
     * <p>{@code ValueSettingsScreen} 只对"光标所在行"画一次这段文字，另一行只画行名，
     * 所以两行都要能独立读懂：模式行读"自由/固定"，转速行读 {@code n RPM}。
     * 自由模式的转速不是设定值而是实时推导值，这里显式显示真实转速，
     * 玩家才能看出"拖了没用"的原因。
     */
    private MutableComponent formatSettings(ValueSettings settings) {
        if (settings.row() == ROW_MODE) {
            boolean fixed = settings.value() >= MODE_SWITCH_AT;
            return Component.translatable(fixed
                    ? "create_photonics.ykk_motor.mode.fixed"
                    : "create_photonics.ykk_motor.mode.free");
        }
        int rpm = motor.freeMode() ? motor.displaySpeed() : settings.value();
        return Component.literal(rpm + " RPM");
    }

    /** 面板打开时把光标放在"当前真正在用的那一行" */
    @Override
    public ValueSettings getValueSettings() {
        if (motor.freeMode()) {
            return new ValueSettings(ROW_MODE, 0);
        }
        return new ValueSettings(ROW_SPEED, value);
    }

    @Override
    public void setValueSettings(Player player, ValueSettings settings, boolean ctrlDown) {
        if (settings.row() == ROW_MODE) {
            boolean free = settings.value() < MODE_SWITCH_AT;
            if (free != motor.freeMode()) {
                motor.setFreeMode(free);
                playFeedbackSound(this);
            }
            return;
        }

        // 自由模式：转速条只读（由输入功率决定），丢弃这次写入
        if (motor.freeMode()) {
            return;
        }
        // min/max 在 ScrollValueBehaviour 里是包私有字段，跨包只能用字面量边界；
        // setValue 内部还会再夹一次，这里只为"值没变就别出声"做个比较
        int target = Mth.clamp(settings.value(), 0, max);
        if (target != value) {
            setValue(target);      // 内部会 setChanged + sendData
            playFeedbackSound(this);
        }
    }
}
