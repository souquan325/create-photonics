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
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/**
 * 模块化电机的 3 行面板：模式 / 转速 / 转向（复用机械动力的 {@code ValueSettingsScreen}）。
 *
 * <p>与 {@link MotorSpeedBehaviour}（2 行）同一个套路：
 * <ul>
 *   <li>第 0 行：自由 / 固定（&lt;128 自由，≥128 固定）—— 沿用旧电机的两行板子写法；</li>
 *   <li>第 1 行：固定转速 0…256 RPM；自由模式只读（显示实际值）；</li>
 *   <li>第 2 行：转向 —— &lt;128 正转，≥128 反转。</li>
 * </ul>
 *
 * <p>写入统一走 {@link ModularMotorBlockEntity#setSpeedValue}/{@code setFreeMode}/{@code setDirection}：
 * 它们会解析到控制器并广播整串（改一台 = 改全体）。
 */
public class ModularMotorBehaviour extends ScrollValueBehaviour {

    public static final BehaviourType<ModularMotorBehaviour> TYPE = new BehaviourType<>();

    public static final int ROW_MODE = 0;
    public static final int ROW_SPEED = 1;
    public static final int ROW_DIRECTION = 2;
    /** 模式/转向行以此为界：小于它算前者，否则算后者 */
    public static final int SWITCH_AT = 128;

    /** 永不命中的贴片（理由同 MotorSpeedBehaviour：不让 Create 抢右键，面板入口是我们自己的） */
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

    private final ModularMotorBlockEntity motor;

    public ModularMotorBehaviour(Component label, ModularMotorBlockEntity motor) {
        super(label, motor, SLOT);
        this.motor = motor;
        between(0, (int) ModularMotorBlockEntity.MAX_SPEED);
        value = (int) ModularMotorBlockEntity.MAX_SPEED;
    }

    @Override
    public BehaviourType<?> getType() {
        return TYPE;
    }

    @Override
    public boolean bypassesInput(ItemStack stack) {
        return MotorInteract.isWrench(stack);
    }

    // ---------------------------------------------------------------- 面板

    @Override
    public ValueSettingsBoard createBoard(Player player, BlockHitResult hitResult) {
        return new ValueSettingsBoard(label, max, 32,
                List.of(Component.translatable(motor.langPrefix() + "row.mode"),
                        Component.translatable(motor.langPrefix() + "row.speed"),
                        Component.translatable(motor.langPrefix() + "row.direction")),
                new ValueSettingsFormatter(this::formatSettings));
    }

    private MutableComponent formatSettings(ValueSettings settings) {
        String p = motor.langPrefix();
        return switch (settings.row()) {
            case ROW_MODE -> Component.translatable(settings.value() >= SWITCH_AT
                    ? p + "mode.fixed" : p + "mode.free");
            case ROW_DIRECTION -> Component.translatable(settings.value() >= SWITCH_AT
                    ? p + "direction.reverse" : p + "direction.forward");
            default -> {
                int rpm = motor.freeMode() ? motor.displaySpeed() : settings.value();
                yield Component.literal(rpm + " RPM");
            }
        };
    }

    @Override
    public ValueSettings getValueSettings() {
        if (motor.freeMode()) {
            return new ValueSettings(ROW_MODE, 0);
        }
        return new ValueSettings(ROW_SPEED, value);
    }

    @Override
    public void setValueSettings(Player player, ValueSettings settings, boolean ctrlDown) {
        switch (settings.row()) {
            case ROW_MODE -> {
                boolean free = settings.value() < SWITCH_AT;
                if (free != motor.freeMode()) {
                    motor.setFreeMode(free);
                    playFeedbackSound(this);
                }
            }
            case ROW_DIRECTION -> {
                int direction = settings.value() >= SWITCH_AT ? -1 : 1;
                if (direction != motor.direction()) {
                    motor.setDirection(direction);
                    playFeedbackSound(this);
                }
            }
            default -> {
                // 自由模式：转速条只读（由输入功率决定）
                if (motor.freeMode()) {
                    return;
                }
                int target = Mth.clamp(settings.value(), 0, max);
                if (target != value) {
                    motor.setSpeedValue(target);
                    playFeedbackSound(this);
                }
            }
        }
    }
}
