# Nested Euler-blob Graph visualization

Sketchfy's **Graph** represents parent-child **Note** nesting as nested organic **Blobs** (Euler-diagram containment) while rendering explicit **Links** as curved edges across or within **Blobs**, with collapse/expand controls and a Global/Local toggle.

## Considered Options

- **Flat force-directed graph (Obsidian style):** Simple to compute, but loses the Notion-like hierarchical organization unless hierarchy is flattened into noisy extra edges.
- **Venn diagrams with partial overlaps:** Requires multi-parent membership or tag-based sets, which contradicts Sketchfy's single-parent **Note** tree and degrades visually with more than 3–4 overlapping sets.

## Consequences

- Graph layout requires hierarchical containment (e.g., nested force/pack layout with smooth contour hulls around each parent **Note**'s descendants) rather than an off-the-shelf flat force layout.
- Collapsing a **Blob** hides its descendants and aggregates their cross-links onto the collapsed node so large study vaults remain readable.
