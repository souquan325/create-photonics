# Create: Photonics — CurseForge 发布文案（EN，0.6.5）

> 2026-12-22 上传到 CurseForge 的英文文案备份（0.6.5）。
> 描述已更新：About 下删除 Event-driven 整段；补充模块化电机 / 升级模块 / 黄铜框架 / 配方；Highlights 补 0.6.2–0.6.5。

## Summary

Solar panels, curtain walls, batteries and motors for Create: turn sunlight into rotational force.

## Description

# Create: Photonics

> **Turn sunlight into rotational force.**
> An addon for Create · Minecraft 1.21.1 · NeoForge 21.1.x · Build 0.6.5

## About

**Create: Photonics** adds a complete solar power and energy conversion chain to Create: spread out photovoltaic panels, turn building facades into generating surfaces with glass curtain walls, store the energy, and convert FE into rotational stress with photonic motors — including the new chainable **Modular Motor**.

**Every number is verifiable**: output = base power × sun × skylight × weather × occlusion × mounting × biome × altitude, and every factor can be tuned in the config.

All content shows its full stats while holding **Shift** in the inventory or while wearing Create **Engineer's Goggles**.

## Contents

### 1. Photovoltaic Panels

| Block | Base power (noon, clear, plains) | Max array | Internal buffer (default) | Notes |
|---|---|---|---|---|
| Basic Photovoltaic Panel | 40 FE/t | 2 blocks (1×2) | 640 FE | Light silicon face |
| High-Efficiency Photovoltaic Panel | 80 FE/t | 6 blocks (2×3) | 3,840 FE | Dark polycrystalline face |
| Basic Photovoltaic Panel (Seamless) | 40 FE/t | **64 blocks, never split** | 20,480 FE | Oversized arrays stop entirely |
| High-Efficiency Photovoltaic Panel (Seamless) | 80 FE/t | **128 blocks, never split** | 81,920 FE | Same rule |
| Double-Glass Photovoltaic Module | 104 FE/t (80 FE/t when sitting on a full non-glass block) | 128 blocks | 106,496 FE | Fixed 0.80 vertical efficiency, all-glass sounds |
| Photovoltaic Sail | 40 FE/t | 64 blocks | 20,480 FE | A sail that generates power; the contact face can transmit energy directly |

**Array rules**

- Same-type panels connect horizontally; the block with the smallest coordinates (x first, then z) becomes the **array origin** (where the internal buffer lives).
- The whole array shares one FE buffer, and every block exposes the same FE capability.
- Regular panels split into valid sub-arrays when oversized; seamless panels never split and simply stop generating when over the limit.
- Oversized / occluded / unlit states are shown directly on the Engineer's Goggles overlay.
- Breaking any block in an array clears the remaining energy of the whole array (no transfer) and refreshes connections immediately.

### 2. Glass Curtain Wall (new in 0.6.0)

| Property | Value |
|---|---|
| Generation | **2 FE/t** (× the array's sky ratio) |
| Max array | **1024 blocks**, 6-way connectivity (vertical stacks count as one array) |
| Internal buffer | **40,960 FE** shared by the whole array |
| Colors | Colorless + **16 colored variants** (white, orange, magenta, light blue, yellow, lime, pink, gray, light gray, cyan, purple, blue, brown, green, red, black). Colors connect to each other |
| Crafting | 3×3: 1 photovoltaic silicon cell group in the center + 8 stained glass of the matching color → **8** curtain walls |

**Glass semantics**: sounds, hardness (0.3) and blast resistance (0.3) match vanilla glass; it does not block redstone, suffocate, block sight, or spawn mobs, and it lets skylight through. It can be broken by hand and drops itself.

**Sky ratio (occlusion factor)**

```
h = min(glassCurtain.skySampleH (default 100), array height in blocks)
sample plane y = array min Y
XZ range: the array bounding box expanded by h in every direction
sample cells = all cells except the array's own columns
ratio = visible cells / total sampled cells, rounded to 0.1 steps
```

- Open sky = 1.0, fully enclosed = 0; intermediate values (0.9 / 0.8 / 0.7 …) appear continuously as the sky is blocked.
- Above 4096 cells the sampler automatically strides to keep the cost bounded for large arrays.
- Generation accumulates fractionally into the buffer, so the 0.1 steps really affect output; the readout shows one decimal on the Engineer's Goggles.

### 3. Energy Storage

| Device | Capacity | Notes |
|---|---|---|
| LP1000 (AA battery block) | 2,000,000 FE per cell | Up to 5 coaxial cells form one battery pack |
| Storage Battery | 1,000,000 FE per cell, up to 2 cells per block | Adjacent same-type blocks form an array of up to 16 blocks (32 cells = 32M FE); redstone can control output |
| Blade Battery Frame | 8 slots × 1M FE per module, 8M FE per frame | Up to 16 frames form an array (128M FE); supports mechanical arm insertion/removal, 6-way rotation, redstone output |
| AA Battery / AA Battery Pack | Materials (50,000 / 450,000 FE nominal) | Used to refill fan hats and craft battery packs |

### 4. Transmission & Rotation

| Device | Function |
|---|---|
| Power Cable (experimental) | Transmits FE, up to 19,200 FE/t and 4,096 members per network. **This is not finished yet** and is experimental only |
| YKK Motor | FE → rotational power generator, 256 RPM / 65,536 SU, 7.5 FE/RPM·t (19,200 FE buffer) |
| Small Motor | Half the YKK spec: 256 RPM / 32,768 SU, 3.75 FE/RPM·t (9,600 FE buffer), supports 6-way rotation |
| **Modular Motor** (new in 0.6.3) | **FE → rotational power, chainable motor**: a single block that can be placed in all 6 directions; same-axis neighbors form a chain of up to **21** motors. Base output **6,144 SU @ 256 RPM** (24 SU/RPM); the Power Upgrade Module adds **+2,048 SU** (8,192 SU @ 256 RPM, 32 SU/RPM). Base power draw **0.703125 FE/RPM·t** (min 3 → 180 FE/t @ 256 RPM); with the Power module **0.9375 FE/RPM·t** (min 4 → 240 FE/t @ 256 RPM). Buffer 5,000 FE + 1,000,000 FE per Capacity module. |
| **Power Upgrade Module** | +2,048 SU @ 256 RPM (8,192 SU total); max 1 per motor |
| **Capacity Upgrade Module** | +1,000,000 FE buffer per level, up to 2 levels (5,000 / 1,005,000 / 2,005,000 FE per motor) |

**Modular Motor rules**

- Each motor has **2 upgrade slots**: at most 1 Power module; Capacity modules stack (1 + 1 = 2 levels, filling both slots). Upgrades are per motor — chain output, consumption and buffer are summed across all motors, and the whole chain shares **one FE pool**.
- Energy can be inserted into any motor in the chain; the chain stops when the shared pool runs empty. Input is limited only by the remaining buffer; the "supplied power" stat used by free mode is capped at 2 × the full-speed draw of the whole chain.
- Fixed speed and free mode (speed follows input power) are selected on the 3-row panel (right-click with an empty hand); redstone uses the strongest signal in the chain.
- Breaking one motor drops only that motor; its installed modules (and stored energy, if a Capacity module is installed) stay in the dropped item, and the rest of the chain splits, sharing the pool by buffer capacity.

**Crafting the Modular Motor**

1. **Brass Frame**: cut a Brass Block with a **Mechanical Saw** → 1 Brass Frame + 45 Brass Nuggets.
2. **Modular Motor**: **Sequenced Assembly** starting from a Brass Frame — 6× Copper Wire → 1× Block of Coal → 1× Shaft → 2× Iron Bars. The transition item is the Incomplete Modular Motor (it uses the Brass Frame model).
3. **Power Upgrade Module**: 3×3 crafting — 4 Copper Wires (cross) around 1 Iron Sheet.
4. **Capacity Upgrade Module**: 3×3 crafting — 4 Ultra-Thin Battery Laminates (corners), 3 Dried Kelp (middle row left/right and bottom middle), 1 Copper Nugget (top middle), 1 Blue Dye (center).

- All motors support **fixed speed** and **free mode** (speed follows input power). Right-click with an empty hand on the Modular Motor (or right-click once with Engineer's Goggles on YKK / Small Motors) to open the speed panel.
- Redstone signal controls speed: 0 = full speed, 15 = stopped (inverse). The Modular Motor uses the strongest signal in its chain.

### 5. Fan Hats

- **Fan Hat** and **Fan Hat (Photovoltaic)**: worn on the head and powered by an AA battery.
- In hot biomes with charge they keep you **cool** (slightly faster movement and mining); staying in cold biomes for a while makes you **chill** (slightly slower).
- Can be refilled with an AA battery and dyed in the crafting grid; works in the **Curios** head slot and renders on **armor stands** (since 0.6.1).
- The photovoltaic variant also recharges itself in sunlight.

### 6. Probes & Materials

| Item | Notes |
|---|---|
| Biome Factor Probe | Right-click a block or air to sample the local solar coefficients (biome / altitude / light / weather / occlusion / total) |
| Silicon Block → Silicon Wafer → Photovoltaic Silicon Cell Group → Refined Photovoltaic Silicon Cell Group | The silicon processing chain behind curtain walls and panels |
| High-Purity Silicon Block / Refined Wafer | Higher-tier material branch |
| Battery Laminate / Ultra-Thin Battery Laminate | Intermediates for battery devices |
| Copper Wire / Gold Wire | Crafting materials (automatically uses Create Crafts & Additions wires when installed) |
| **Brass Frame** (new in 0.6.5) | Cut from a Brass Block with a Mechanical Saw (1 frame + 45 Brass Nuggets). Placeable in all 6 directions; hollow — you can fall through the middle when placed vertically. Starting item for the Modular Motor sequence |
| Incomplete Modular Motor | Transition item of the Modular Motor sequenced assembly; uses the Brass Frame look |

## Power Formula

```
generation (FE/t) = round(base power × sun × skylight × weather × occlusion × mounting × biome × altitude)
```

| Factor | Range | Notes |
|---|---|---|
| Sun | 0 – 1 | `sin(π × dayTime / 12000)`, 0 at night |
| Skylight | 0 – 1 | sky light level / 15 (always 1.0 for glass curtain walls) |
| Weather | clear 1.0 / rain 0.30 / thunder 0.15 | Configurable |
| Occlusion | 0 – 1 | Full blocks block output; for regular panels each non-full block adds ×0.9 (zero above 5; leaves count once); glass curtain walls use the sky ratio |
| Mounting | flat 1.0 / side 0.55 (double-glass fixed 0.80) | Wall-mounted panels are less efficient |
| Biome | 0 – 1.20 | `1 + (temperature − 0.8) × 0.25`; Nether/End always 0 |
| Altitude | 0.80 – 1.40 | Sea level (64) and below = 0.80, top (default 256) and above = 1.40, linear between |

- Panels settle every 4 ticks.
- Array buffer capacity = maximum total power × reserve multiplier (derived from the weather factor, default 8).
- All of the above can be tuned in `create_photonics-common.toml`.

## Installation

| Requirement | Version |
|---|---|
| Minecraft | 1.21.1 |
| NeoForge | 21.1.x (built with 21.1.266) |
| Create | 6.0.10 or newer (required) |
| Create Crafts & Additions | Optional (automatically uses its wires/storage) |
| Curios API | Optional (head slot) |
| Sable | Optional (in-structure sampling support) |

Drop `create_photonics-0.6.5.jar` into `mods/`. No extra configuration is needed.

## Highlights

- **0.6.0**: Glass curtain walls (colorless + 16 colors), sky-ratio occlusion factor, cross-color array connectivity, glass semantics, sky ratio and exact output on the Engineer's Goggles.
- **0.6.1**: Fixed seamless panel side-placement frame rotation, aggregated sync storm and sky-sampling cost, energy sync display and fan hat rendering on armor stands; finalized glass curtain / 16-color numbers and text.
- **0.6.2**: Server compatibility fixes — every client-only UI check is dist-guarded; dedicated server start verified.
- **0.6.3**: **New Modular Motor** (chain up to 21, Power / Capacity upgrade modules, 3-row panel, chain-wide redstone, procedural start/loop sounds, drops keep the installed modules); compatibility with Axiom / Easy Building bulk placement (panel arrays refresh correctly after batch edits).
- **0.6.4**: Performance & balance pass — solar panels no longer run a block-entity ticker (origin-scheduled 4-tick generation, less sync traffic, 200-tick solar sampling, night fast path); battery/motor per-tick neighbor lookups cached; Modular Motor rebalanced to 6,144 SU (24 SU/RPM) and +2,048 SU Power (180 / 240 FE/t) with a chain-wide input cap; fan hat unequip cleanup fast path.
- **0.6.5**: Recipes for the Modular Motor and both upgrade modules; new placeable **Brass Frame** (hollow, 6-way, cut from a Brass Block) and the Incomplete Modular Motor transition item; the Modular Motor no longer says "no recipe yet".

## Compatibility & Notes

- **Sable**: panels inside physics structures project coordinates back to the parent world for height/biome/light sampling and use the same formula as ground panels.
- **Curios**: a fan hat behaves the same in the head slot as on the helmet slot.
- **Create Crafts & Additions**: its copper/gold wires are preferred when installed.
- Breaking a glass curtain wall does not transfer the remaining energy of the pool.
- Every number and behavior is configurable; server and client must share the same `common` config.

## License

MIT License.


## Changelog 0.6.5

﻿0.6.5 (includes everything since 0.6.1)

New content
- Added recipes for the Modular Motor and both upgrade modules:
  - Modular Motor: Sequenced Assembly starting from a Brass Frame — 6x Copper Wire -> Block of Coal -> Shaft -> 2x Iron Bars.
  - Power Upgrade Module: crafting table — 4 Copper Wires around an Iron Sheet.
  - Capacity Upgrade Module: crafting table — 4 Ultra-Thin Battery Laminates in the corners, 3 Dried Kelp, 1 Copper Nugget (top middle), 1 Blue Dye (center).
- Added Brass Frame: cut from a Brass Block with a Mechanical Saw (1 frame + 45 Brass Nuggets). Placeable in all 6 directions; hollow — you can fall through the middle when placed vertically.
- Added Incomplete Modular Motor (sequenced assembly transition item; uses the Brass Frame look).
- Modular Motor no longer shows "no recipe yet" in its tooltip.

Changes since 0.6.1
- 0.6.2: server compatibility fixes (client-only UI checks are dist-guarded; dedicated server start verified).
- 0.6.3: new Modular Motor (chains up to 21 motors, 2 upgrade slots with Power / Capacity modules, 3-row speed panel, chain-wide redstone, start/loop sounds, dropped motor keeps installed modules); compatibility with Axiom / Easy Building bulk placement (panel arrays refresh after batch edits).
- 0.6.4: performance and balance pass — panels no longer run a block-entity ticker (origin-scheduled 4-tick generation, less sync traffic, 200-tick solar sampling, night fast path); battery and motor per-tick neighbor lookups cached; Modular Motor values rebalanced to 6,144 SU base (24 SU/RPM), Power module +2,048 SU (8,192 SU total), 180 / 240 FE/t; input cap now scales with the whole chain; fan hat unequip cleanup fast path.

