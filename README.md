# Create: Photonics

**Turn sunlight into rotational force.**

Create: Photonics is an addon for [Create](https://www.curseforge.com/minecraft/mc-mods/create) on **Minecraft 1.21.1 / NeoForge** that adds a complete solar power and energy conversion chain: photovoltaic panels, glass curtain walls, energy storage, power cables and FE-to-rotation motors.

- CurseForge: <https://www.curseforge.com/minecraft/mc-mods/create-photonics>
- Modrinth: <https://modrinth.com/mod/create-photonics>

![Glass curtain walls — colorless + 16 colors](docs/screenshots/curtain-wall-17-colors.png)

## Features

- **Photovoltaic panels** — Basic (40 FE/t), High-Efficiency (80 FE/t), Seamless variants that never split (64 / 128 blocks), Double-Glass modules (104 FE/t) and Photovoltaic Sails (40 FE/t). Same-type panels merge into arrays sharing one buffer.
- **Glass curtain walls** — colorless + 16 colors, 2 FE/t each, arrays up to 1024 blocks with 6-way connectivity. Output is scaled by a sky-ratio occlusion factor, rounded to 0.1 steps.
- **Energy storage** — LP1000 cells (2,000,000 FE each, up to 5 coaxial), Storage Batteries (1,000,000 FE per cell, up to 2 per block), Blade Battery Frames (8 × 1M FE slots, arrays up to 16 frames) and AA Batteries / Battery Packs.
- **Transmission & rotation** — Power Cable (experimental — not finished yet, 19,200 FE/t per network, 4,096 members), YKK Motor (256 RPM / 65,536 SU, 7.5 FE/RPM·t) and Small Motor (256 RPM / 32,768 SU, 3.75 FE/RPM·t).
- **Fan hats** — cool / chill effects depending on biome, refillable with AA batteries, dyable, Curios head slot support and armor-stand rendering.
- **Tools & materials** — Biome Factor Probe and a silicon processing chain (silicon block → wafer → photovoltaic cell group → refined cell group).

Every coefficient is configurable in `create_photonics-common.toml`. Arrays are event-driven: they are recomputed only when blocks are placed/removed or neighbours change, never scanned every tick.

For the full Chinese documentation (formulas, numbers, array rules): [docs/模组介绍.md](docs/模组介绍.md)

## Screenshots

| | |
|---|---|
| ![Photovoltaic panels](docs/screenshots/photovoltaic-panels.jpg) | ![Power cable, batteries and motors](docs/screenshots/power-cable-batteries-motors.jpg) |
| ![Fan hats on armor stands](docs/screenshots/fan-hats-armor-stands.jpg) | ![17-color curtain wall](docs/screenshots/curtain-wall-17-colors.png) |

## Installation

| Requirement | Version |
|---|---|
| Minecraft | 1.21.1 |
| NeoForge | 21.1.x (built with 21.1.266) |
| Create | 6.0.10 or newer (required) |
| Create Crafts & Additions | Optional (uses its wires/storage when installed) |
| Curios API | Optional (head slot) |
| Sable | Optional (in-structure sampling support) |

Drop `create_photonics-0.6.1.jar` into the `mods/` folder. No extra configuration is needed.

## Building

Requires **JDK 21**. A Gradle 8.10.2 wrapper is included.

```bash
./gradlew build          # Windows: gradlew.bat build
# -> build/libs/create_photonics-0.6.1.jar
```

The GameTest suite is run with:

```bash
./gradlew runGameTestServer
```

Notes:

- `libs/curios-neoforge-9.5.1+1.21.1.jar` is a compile-only dependency, not bundled into the jar.
- `libs/sable-api` holds compile-time API stubs for optional Sable integration (generated classes under `libs/sable-api/classes` are ignored by git).

## Version Highlights

- **0.6.0** — Glass curtain walls (colorless + 16 colors), sky-ratio occlusion factor, cross-color array connectivity, glass semantics, sky ratio and exact output on the Engineer's Goggles.
- **0.6.1** — Fixed seamless panel frame rotation on side placement, aggregated sync storm and sky-sampling cost, energy sync display and fan hat rendering on armor stands; finalized glass curtain / 16-color numbers and text.

## License

MIT — see [LICENSE](LICENSE).

## Development Note

Code and documentation were written with AI assistance (also disclosed on the Modrinth project page).
