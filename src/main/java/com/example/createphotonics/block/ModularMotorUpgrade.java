package com.example.createphotonics.block;

/**
 * 模块化电机的两种升级模块。
 *
 * <p>槽位规则（用户 2026-12-16 确认）：
 * <ul>
 *   <li>一台电机 2 个槽；</li>
 *   <li>{@link #POWER} 每台最多 1 个；</li>
 *   <li>{@link #CAPACITY} 是同一种物品：1 个 = 容量 1 级（占 1 槽），2 个 = 容量 2 级（占满两槽）；</li>
 *   <li>每个模块只影响它所在的那台电机（串联时各算各的）。</li>
 * </ul>
 */
public enum ModularMotorUpgrade {

    /** 动力升级：应力与耗电都 ×2（数值见 {@link ModularMotorBlockEntity}） */
    POWER("power"),

    /** 容量升级：每级 +1,000,000 FE 缓冲（数值见 {@link ModularMotorBlockEntity}） */
    CAPACITY("capacity");

    private final String id;

    ModularMotorUpgrade(String id) {
        this.id = id;
    }

    public String id() {
        return id;
    }

    /** 供 NBT 序列化；未知 id 返回 null（旧存档 / 改过名时不至于崩） */
    public static ModularMotorUpgrade byId(String id) {
        for (ModularMotorUpgrade upgrade : values()) {
            if (upgrade.id.equals(id)) {
                return upgrade;
            }
        }
        return null;
    }
}
