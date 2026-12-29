# Serverless sync via Google Drive API

Sketchify stores all data locally first (SQLite cache on Windows and Android) and syncs directly with the user's personal Google Drive via Google Drive REST API v3 over OAuth, with no custom backend server. **Note** structure/text/code blocks, each **Ink Canvas**, and each **Image Block** are synced as separate files so Android text edits and Windows handwriting edits rarely collide, using Drive's `changes.list` endpoint for incremental pulls.

## Considered Options

- **Managed free-tier cloud DB (Supabase / Firebase / Cloudflare D1):** Simpler real-time sync, but Supabase pauses free projects after 7 days of inactivity, and all managed DBs keep data outside the user's Drive.
- **Pure local folder + Syncthing:** Zero cloud dependency, but Android 11+ Scoped Storage friction, peer-online requirements, and `.sync-conflict` files under two-way text editing add operational overhead.

## Consequences

- Requires a one-time personal Google Cloud Console OAuth setup (desktop loopback redirect on Windows, native OAuth/Custom Tabs on Android).
- Sync is push/pull on save, app open, and periodic interval (~1–2 s latency) rather than real-time websockets, which fits single-user cross-device study.
- Conflict resolution must run client-side (last-write-wins per **Block** / separate **Ink Canvas** file, preserving conflict copies only if the same text block was edited offline on both devices simultaneously).
