# Koltar design

The design system for the Koltar apps on iPhone and Android: one glass look on both platforms, in Inter, with Koltar's own colours and map style.

| Folder | What it holds |
|---|---|
| `system/` | Tokens (`tokens.json`, `tokens.md`), glass materials, motion and a reference page |
| `screens/` | Screen specs with HTML mock-ups for the map, the drive and the menu |
| `style/` | Light and dark MapLibre styles for the Mauritius and Rodrigues basemap, their generator and their check |
| `fonts/` | Inter (Regular, Medium, SemiBold, Bold and the variable font), under the SIL Open Font License in `fonts/OFL.txt` |
| `logo/android/res/` | The Island app icon as Android adaptive icon vector drawables |
| `ui-checklist.md` | What every screen avoids and the interaction tips it follows |

## The logo

The Island mark shows Mauritius from above in its lagoon, with one road crossing it from Port Louis towards Mahébourg. The Android resources go into `android/app/src/main/res/` as they are, and the manifest names them with `android:icon="@mipmap/ic_launcher"` and `android:roundIcon="@mipmap/ic_launcher_round"`. Each adaptive icon has a background, a foreground and a monochrome layer for themed icons on Android 13 and later.
