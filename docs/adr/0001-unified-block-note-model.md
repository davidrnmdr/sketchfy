# Unified block-based Note model

Sketchify uses a single unified **Note** type made of ordered **Blocks** (headings, text with LaTeX, **Code Blocks**, and embedded **Ink Canvases**) rather than fixed-size pages or separate text/handwriting note types. This lets math derivations sit directly beneath explanations or code snippets, allows **Links** to target any heading **Section**, and keeps **Notes** readable on Android (text reflows naturally while **Ink Canvases** scale as crisp vectors).

## Considered Options

- **Fixed-page Xournal++ notebook (floating text/code boxes on A4 pages):** Natural for pure paper sketching, but breaks Notion-style section linking, code formatting, and comfortable reading on a phone screen.
- **Separate Text Notes and Handwritten Notes:** Simpler to implement independently, but forces constant context-switching when studying math alongside definitions and code.

## Consequences

- **Ink Canvases** must support vertical growth or multi-page expansion inside a block flow so long math proofs don't feel cramped.
- Syncing can operate at the **Block** level, reducing conflicts when Android edits text/code blocks while Windows edits **Ink Canvases**.
