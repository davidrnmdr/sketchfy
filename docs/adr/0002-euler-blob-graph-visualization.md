# Nested Euler-blob Graph visualization

Sketchify's **Graph** represents parent-child **Note** nesting as **fluid, continuously undulating organic Blobs** (Euler-diagram containment with gentle living membrane motion and smooth collapse/expand morphing, never rigid static shapes) while rendering explicit **Links** as curved edges across or within **Blobs**, with collapse/expand controls and a Global/Local toggle.

## Considered Options

- **Flat force-directed graph (Obsidian style):** Simple to compute, but loses the Notion-like hierarchical organization unless hierarchy is flattened into noisy extra edges.
- **Venn diagrams with partial overlaps:** Requires multi-parent membership or tag-based sets, which contradicts Sketchify's single-parent **Note** tree and degrades visually with more than 3–4 overlapping sets.

## Consequences

- Graph layout requires hierarchical containment (e.g., nested force/pack layout with smooth contour hulls around each parent **Note**'s descendants) rather than an off-the-shelf flat force layout.
- Fluid contour deformation must be bounded inside each **Blob**'s safety padding band so undulating membranes never clip child nodes or collide with sibling **Blobs**.
- Explicit **Links** anchor to each **Blob**'s live undulating contour margin (with a small origin dot on the source rim) and inherit the source **Blob**'s accent color so nested parent vs. child outgoing edges stay visually unambiguous.
- Collapsing a **Blob** hides its descendants and aggregates their cross-links onto the collapsed node so large study vaults remain readable.
