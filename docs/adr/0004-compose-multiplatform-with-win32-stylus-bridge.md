# Kotlin & Compose Multiplatform with native Win32 stylus bridge

Sketchify is built with Kotlin Multiplatform and Compose Multiplatform (JVM/Skia on Windows, native Jetpack Compose on Android), avoiding TypeScript/React, Flutter/Dart, and Electron. Because standard JVM/AWT drops Windows pen pressure, Windows desktop uses a small native Win32 `WM_POINTER` bridge (`GetPointerPenInfoHistory`) to stream raw 233 PPS / 1024-level OS-normalized stylus data (with barrel/eraser flags; Wintab only as a fallback if the M0 spike reveals a driver issue) from the Zinnia Momentum MT100 directly into Compose's Skia `InkCanvas`.

## Considered Options

- **Rust Core + Rust Windows UI + Kotlin/Compose Android UI (UniFFI):** Unbeatable raw Windows ink performance with zero JVM overhead, but requires building and maintaining two separate UI codebases plus `cargo-ndk`/`UniFFI` plumbing.
- **Pure Rust + Slint (single codebase):** Single language and tiny binaries, but fighting Slint's widget model for a Notion-like inline LaTeX/code block editor, custom GPU ink canvas, and Android IME/OAuth ergonomics is too high-friction.
- **C++ / Qt 6:** Mature `QTabletEvent` support, but heavy C++/QML + Android NDK toolchain with none of it pre-installed on the dev machine.

## Consequences

- ~90%+ of UI, Skia rendering (**Ink Canvas** and Euler-**Blob** **Graph**), local SQLite storage, and Google Drive sync logic is shared between Windows and Android.
- Android gets native Jetpack Compose text editing, IME/keyboard handling, OAuth, and standalone APK packaging.
- Windows requires validating the custom Win32 `WM_POINTER` bridge early on the Zinnia MT100 (e.g. via a throwaway spike) to guarantee Xournal++-grade latency and raw pressure fidelity.
