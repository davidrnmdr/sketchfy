# Theme-bound Ink Canvas Stroke colors

**Strokes** on an **Ink Canvas** store a semantic **Theme** color role (falling back to raw ARGB only for legacy strokes) rather than fixed physical ink colors, and the **Ink Canvas** paper and grid always follow the active **Theme**. When the user switches between dark, light, or custom **Themes**, every **Ink Canvas** immediately re-renders in the new **Theme**'s calibrated palette with guaranteed readability and zero color-inversion artifacts.

## Considered Options

- **Raw ARGB strokes with runtime lightness inversion:** Preserves arbitrary off-palette pen colors, but algorithmic lightness inversion produces washed-out or clashing hues when switching between dark and light **Themes** and requires tracking per-canvas authoring polarity.
- **Always-dark Ink Canvas paper:** Avoids stroke contrast issues in light **Themes**, but breaks visual cohesion when using Default Light or custom light **Themes**.

## Consequences

- **Ink Canvas** pen and highlighter presets map 1:1 to semantic slots in the active **Theme**, so custom **Themes** automatically theme existing handwritten notes and exported SVGs.
- Switching **Themes** must invalidate the **Ink Canvas** tile cache (`InkBandCache`) so cached bands repaint with the new paper, grid, and **Stroke** colors.
- Arbitrary per-stroke off-palette RGB picking is intentionally excluded; all new **Strokes** use the active **Theme**'s ink roles.
