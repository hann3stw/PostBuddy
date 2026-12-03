# PostBuddy

Android-App, die neue Fotos aus einem Ordner beobachtet, die besten Bilder auswählt und daraus
fertige Posts für Instagram und TikTok zusammenstellt: Bildauswahl, Reihenfolge, Zuschnitt,
Caption und Hashtags. Komplett offline mit lokaler KI. Mit der Zeit lernt PostBuddy deinen
Geschmack und deinen Caption-Stil.

Zielgerät: Samsung Galaxy S24+ (Exynos 2400, 12 GB RAM), Android 14+. Mindestversion: Android 12.

## APK installieren

- **Stabile Version (main):** [PostBuddy.apk](https://github.com/hann3stw/PostBuddy/releases/latest/download/PostBuddy.apk)
- **Test-Builds:** unter [Releases](https://github.com/hann3stw/PostBuddy/releases), als „Pre-release“ markiert

Beim ersten Mal fragt Android, ob der Browser Apps installieren darf. Das musst du einmal erlauben.

## Stand der Etappen

| # | Etappe | Status |
|---|---|---|
| 1 | Grundgerüst, Ordner-Auswahl, APK-Build per GitHub Actions | ✅ |
| 2 | Technische Bewertung (Schärfe, Belichtung, Rauschen, Augen) und Duplikat-Erkennung | ⏳ |
| 3 | Lokales Vision-Modell, Scores inkl. Hook-Stärke, Captions | ⏳ |
| 4 | Post-Regeln, Post-Vorschlag, Editor mit Post-Check, Teilen an Instagram | ⏳ |
| 5 | TikTok-Version (9:16, Titel und Beschreibung) und Teilen an TikTok | ⏳ |
| 6 | Lernen aus Entscheidungen und Caption-Stil pro Plattform | ⏳ |

## Architektur

Kotlin, Jetpack Compose (Material 3), MVVM, Room, DataStore, WorkManager, Coil.

```
app/src/main/java/app/postbuddy/
├── PostBuddyApp.kt / AppContainer.kt   App-Start und manuelle Dependency Injection
├── MainActivity.kt
├── data/
│   ├── db/          Room: Fotos (später Scores, Entscheidungen, Post-Historie)
│   ├── folder/      Ordnerzugriff per Storage Access Framework (nur lesend) und Scan
│   └── settings/    DataStore-Einstellungen
├── domain/          Abläufe über mehrere Repositories (z. B. Ordner gewählt → Scan)
├── work/            Hintergrund-Jobs: Medien-Trigger, periodischer Scan
└── ui/              Compose-Screens (Vorschläge, Galerie, Einstellungen) und Theme
```

**Neue Fotos erkennen:** Ein WorkManager-Job mit Content-URI-Trigger auf den MediaStore startet
einen Scan, sobald Android ein neues Bild meldet. Dazu kommen ein stündlicher Sicherheits-Scan
und ein Scan bei jedem Öffnen der App. Der Scan liest nur Metadaten. Die Originale sind
technisch geschützt, weil die App nur Leserechte auf den Ordner anfordert.

## Selbst bauen

```bash
./gradlew assembleDebug          # Debug-APK (parallel zur Release-Version installierbar)
./gradlew testDebugUnitTest      # Unit-Tests
```

Signierte Release-Builds entstehen in GitHub Actions (`.github/workflows/build-apk.yml`).
Den Signing-Key richtest du nach [docs/SIGNING.md](docs/SIGNING.md) ein.
