# Home-screen widgets

Two Glance `AppWidget`s modeled on the iPhone Alexa home-screen experience:

1. **Favorites** — a grid of favorite lights/switches/plugs; tap a tile to toggle it.
2. **On now** — a 2×1 summary pill showing how many favorites are on right now; tap to
   open the app.

## Favorites widget

### What it does

- Shows up to **12 favorites** (3 columns × 4 rows on a wide card; 2 columns × 4 rows on a
  narrow one). Extra favorites appear as a **"+N more in the app"** footer line.
- Tap tile → send `power/turnOn` or `power/turnOff` through the same GraphQL transport as
  the app.
- The tile keeps its last **confirmed** value while a command is in flight — there is no
  "Updating…" state and no optimistic flip. The first push after a tap carries the
  confirmed read-back state.
- After a command is acknowledged, a read-back samples the real state at 0 ms, 800 ms,
  1.5 s, 3 s, and 5 s. Only a matching read-back changes the tile.
- A failed or unconfirmed command leaves the old confirmed value and shows **Failed** for
  the tile / an error in the footer.
- **Refresh** (header action) re-reads every favorite.
- **Open** launches `MainActivity`.
- The footer shows the last successful read time ("Updated h:mm a"), not a claim that
  Amazon is streaming events.
- If the encrypted session is gone, the widget says so instead of showing stale values.

### Layout notes

- Columns are capped at 3 (2 on narrow widths). Tile gaps are explicit
  `Spacer(width = 16.dp)` between fixed-width tiles — Glance `weight`-distributed gaps
  rendered inconsistently row-to-row on some launchers.
- Tile content is sized so the status line ("On · 90%") never clips: 20 dp icon,
  4 dp vertical padding.
- The widget picker shows a **static preview mockup** (`widget_favorites_preview.xml`,
  a 3×4 grid of placeholder tiles) — no spinner or live layout.

### What it deliberately does not do

- No optimistic state. The tile never flips at tap time.
- No brightness control from the tile. Brightness stays in the app.
- No scenes, groups, cameras, doorbells, or locks. The favorite button is hidden for
  endpoints that do not advertise switch/light/plug/dimmer capability or that are
  camera/doorbell/lock types.
- No local device discovery, no hub, no re-registration.
- Favorites are managed by the user in the app (home screen and Devices tab); nothing is
  scripted.

## On now widget

- 2×1 pill: app icon, count of favorites currently on ("3 on"), and the last-updated time.
- Tap opens the app.
- Static preview mockup in the widget picker (`widget_onnow_preview.xml`).

## Where things live

| File | Purpose |
|---|---|
| `widget/FavoritesWidget.kt` | Glance composition, tiles, action callbacks |
| `widget/OnNowWidget.kt` | 2×1 summary widget |
| `widget/WidgetRepository.kt` | Favorites + command/read-back rules, dual widget push |
| `widget/WidgetStore.kt` | DataStore cache (`alexa_widget`) |
| `widget/WidgetData.kt` | Serializable favorite/state model |
| `widget/WidgetScheduler.kt` | WorkManager jobs (power, refresh, 15-min periodic, 10 s redraw) |
| `res/xml/favorites_widget_info.xml` | Favorites widget metadata + preview |
| `res/xml/onnow_widget_info.xml` | On-now widget metadata + preview |
| `res/layout/widget_favorites_preview.xml` | Picker preview mockup (favorites) |
| `res/layout/widget_onnow_preview.xml` | Picker preview mockup (on now) |
| `AndroidManifest.xml` | Widget receiver registrations |

## Refresh behavior

- A one-shot WorkManager job runs after each tile tap and header refresh.
- A unique periodic job runs every 15 minutes; `ExistingPeriodicWorkPolicy.KEEP` prevents
  duplicate schedules.
- A 10 s one-shot **redraw** worker re-pushes the last confirmed state after every
  command, as a safety net so the launcher tile can never sit stale.
- WorkManager is network-constrained. A locked screen, Doze, or battery optimization can
  delay the periodic job; that is why the footer is explicit.
- Glance widgets keep their last render until the app pushes an update — launching the app
  after an install forces a re-render.

## Current verification

- Verified on a Samsung Galaxy phone (Android 17 / SDK 37): favorites grid renders up to 12
  tiles, tile tap sends a power command and updates from `Off` to `On · 90%` after
  read-back, on-now pill counts correctly.
- The earlier stale-tile issue (DataStore correct, launcher tile stale after a second
  toggle) is fixed by the no-"Updating…" push + 10 s redraw safety net.
- Brightness from the tile is intentionally absent; use the app for `setBrightness`.

## Security and policy

Tokens/cookies remain in the Android Keystore-encrypted session store. The widget cache
contains only endpoint ids, friendly names, last confirmed values, and timestamps — no
tokens or cookies. This is an unofficial integration against undocumented endpoints;
Amazon can change them at any time.
