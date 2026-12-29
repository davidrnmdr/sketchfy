# Sketchify

Personal study and note-taking application combining structured hierarchical notes, graph visualization, and natural pressure-sensitive handwriting for studying math.

## Language

**Note**:
A nestable document composed of an ordered sequence of **Blocks**. Any **Note** can contain child **Notes** directly, with no separate folder concept.
_Avoid_: Page, Document, File, Folder

**Block**:
An individual content unit inside a **Note** — a heading, rich text (supporting LaTeX math), a **Code Block**, an **Image Block**, or an **Ink Canvas**.
_Avoid_: Element, Widget, Chunk

**Section**:
A named part of a **Note** anchored by a heading **Block**, which can be targeted directly by a **Link**.
_Avoid_: Subpage, Anchor, Chapter

**Code Block**:
A **Block** containing syntax-highlighted source code inside a **Note**.
_Avoid_: Snippet, Code Fragment

**Image Block**:
A **Block** displaying an embedded raster image (such as a pasted textbook screenshot or diagram) inside a **Note**.
_Avoid_: Attachment, Media, Picture

**Ink Canvas**:
A handwritten drawing **Block** embedded inside a **Note**, with a fixed logical sheet width that expands vertically as needed, containing **Strokes** rendered over a selectable paper background. Editable on Windows with a stylus/tablet; view-only on Android.
_Avoid_: Whiteboard, Sketchpad, Drawing Box

**Stroke**:
A single continuous pen or highlighter mark on an **Ink Canvas**, preserving raw pointer path and pressure data with minimal smoothing.
_Avoid_: Path, Line, Curve

**Link**:
A directional reference from a **Note** to another **Note** or to a specific **Section** inside another **Note**, bound to stable IDs so renames never break it.
_Avoid_: Hyperlink, Reference

**Backlink**:
The reverse view of a **Link**, listing every **Note** that points to the current **Note** or one of its **Sections**.
_Avoid_: Incoming Reference, Mention

**Graph**:
An interactive map of **Notes** rendered as nested organic **Blobs** for parent-child containment and curved edges for explicit **Links**, supporting both global and local views.
_Avoid_: Mind Map, Network View

**Blob**:
A fluid, softly undulating organic contour shape in the **Graph** representing a parent **Note** and enclosing its child **Notes** (and nested inner **Blobs**), collapsible into a single node.
_Avoid_: Circle, Cluster, Group, Venn Ring

**Theme**:
A named set of colors and light-or-dark polarity that defines the visual appearance across **Notes**, **Ink Canvases**, and the **Graph** — either built-in or user-defined.
_Avoid_: Color Scheme, Palette, Skin
