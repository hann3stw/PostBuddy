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
| 2 | Technische Bewertung (Schärfe, Belichtung, Rauschen, Augen) und Duplikat-Erkennung | ✅ |
| 3 | Lokales Vision-Modell, Scores inkl. Hook-Stärke, Captions | ✅ |
| 4 | Post-Regeln, Post-Vorschlag, Editor mit Post-Check, Teilen an Instagram | ⏳ |
| 5 | TikTok-Version (9:16, Titel und Beschreibung) und Teilen an TikTok | ⏳ |
| 6 | Lernen aus Entscheidungen und Caption-Stil pro Plattform | ⏳ |

## Architektur

Kotlin, Jetpack Compose (Material 3), MVVM, Room, DataStore, WorkManager, Coil.

```
app/src/main/java/app/postbuddy/
├── PostBuddyApp.kt / AppContainer.kt   App-Start und manuelle Dependency Injection
├── MainActivity.kt
├── ai/              Lokales Bild-Sprachmodell: Prompt, Auswertung, Gesamtwert, Modell-Ablage
├── analysis/        Bildanalyse: Messwerte, Scoring, Gesichter, Embeddings, Serien
├── data/
│   ├── db/          Room: Fotos, Analyse (später Entscheidungen, Post-Historie)
│   ├── folder/      Ordnerzugriff per Storage Access Framework (nur lesend) und Scan
│   └── settings/    DataStore-Einstellungen
├── domain/          Abläufe über mehrere Repositories (z. B. Ordner gewählt → Scan)
├── work/            Hintergrund-Jobs: Medien-Trigger, Scan, Bildanalyse, Modell-Download
└── ui/              Compose-Screens (Vorschläge, Galerie, Detail, Einstellungen) und Theme
```

**Neue Fotos erkennen:** Ein WorkManager-Job mit Content-URI-Trigger auf den MediaStore startet
einen Scan, sobald Android ein neues Bild meldet. Dazu kommen ein stündlicher Sicherheits-Scan
und ein Scan bei jedem Öffnen der App. Der Scan liest nur Metadaten. Die Originale sind
technisch geschützt, weil die App nur Leserechte auf den Ordner anfordert.

**Technische Bewertung (Etappe 2):** Jedes Foto wird auf ca. 1024 px verkleinert geladen und
komplett auf dem Gerät analysiert:

| Merkmal | Verfahren |
|---|---|
| Schärfe | Kantenschärfe: Verhältnis aus 99.-Perzentil des Laplace-Betrags und des Gradienten pro Kachel eines 8×8-Rasters, die 3 schärfsten Kacheln zählen. Misst, wie steil Kanten sind, nicht wie viel Struktur es gibt: Glatte Haut oder Himmel zählen nicht als unscharf, Porträts mit Bokeh-Hintergrund werden nicht abgewertet |
| Belichtung | Histogramm: ausgefressene Lichter (≥ 250), abgesoffene Tiefen (≤ 5), mittlere Helligkeit. Mit Gesicht zählt vor allem dessen Belichtung: Eine helle Wand hinter einem gut belichteten Gesicht kostet wenig, ein ausgefressenes oder zu dunkles Gesicht viel |
| Rauschen | Schätzung nach Immerkær, starke Kanten ausgeklammert |
| Augen | ML Kit Face Detection (gebündelt, offline); geschlossene Augen halbieren den Score. Als geschlossen gilt nur ein Gesicht, das zur Kamera schaut (nicht stark gedreht, nicht nach unten blickend), denn ein gesenkter Blick sieht für das Modell wie geschlossene Augen aus |
| Serien/Duplikate | MediaPipe Image Embedder (MobileNet V3 Large); Fotos ≤ 3 min auseinander und mit Kosinus-Ähnlichkeit ≥ 0,88 bilden eine Serie, das beste Bild repräsentiert sie |

Rohmesswerte und Scores werden getrennt gespeichert. Ändern sich die Schwellen in
`TechnicalScoring` (dabei `VERSION` erhöhen), berechnet die App alle Scores aus den Rohwerten neu,
ohne die Bilder erneut zu laden. Ändert sich die Messung selbst (`PhotoAnalyzer.ANALYZER_VERSION`),
werden betroffene Fotos beim nächsten App-Start neu in die Warteschlange gestellt. Die Analyse läuft standardmäßig nur beim Laden oder auf Knopfdruck.
Vom Altbestand werden nur die letzten 30 Tage analysiert (einstellbar); neue Fotos immer.

**KI-Bewertung (Etappe 3):** [Gemma 4 E2B](https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm)
(Google, Apache 2.0) läuft über [LiteRT-LM](https://github.com/google-ai-edge/LiteRT-LM) komplett auf
dem Gerät, bevorzugt auf der GPU, sonst auf der CPU. Die Modelldatei (≈ 2,6 GB) ist nicht in der APK:
Die App lädt sie auf Wunsch einmalig im WLAN (fortsetzbar, Prüfung per SHA-256) oder übernimmt
eine ausgewählte `.litertlm`-Datei.

- **Was das Modell liefert:** Noten von 1 bis 10 für Ästhetik, Komposition, Licht, Moment und Hook
  (stoppt das Bild beim Scrollen?), außerdem ob technische Mängel gewollt wirken, eine kurze
  Beschreibung, eine Caption, Hashtags und englische Schlagwörter. Die Ausgabe ist per JSON-Schema
  erzwungen.
- **Welche Fotos bewertet werden:** jedes Einzelfoto, auch technisch schwache, und aus jeder Serie
  das technisch beste (mit „Das bin ich“-Bonus). So fällt kein ästhetisch starkes Foto vorher heraus;
  bewertete Bilder gehen bei der Wahl des besten Serienbilds vor.
- **Gesamtwert:** 70 % KI-Urteil und 30 % Technik. Wirken die Mängel gewollt (Bewegungsunschärfe,
  Silhouette), zählt die Technik nur noch 10 %. Nach dem Gesamtwert sortieren Galerie und Serien.
  Der Hook geht nicht in den Gesamtwert ein; er bestimmt ab Etappe 4 das erste Bild eines Posts.
- **Hashtags:** 3 bis 5 pro Bild.
- **Absicherung:** Stürzt die GPU ab, merkt die App das beim nächsten Start und rechnet nur noch
  auf der CPU. In den Einstellungen lässt sich das zurücksetzen.

**„Das bin ich“:** Bei der Analyse findet ML Kit Gesichter samt Augen und Mundwinkeln. Jedes
Gesicht (ab 48 px, höchstens 6 pro Foto, nicht stärker als 40° seitlich gedreht) wird daran auf 112 × 112 px ausgerichtet; MobileFaceNet
(LiteRT, 4 MB, in der APK) macht daraus einen 128-Zahlen-Vektor. In den Einstellungen zeigt die App
die häufigsten Gesichter, nach Person gruppiert (Kosinus ≥ 0,38 zum Gruppenmittel). Du tippst die
Gruppen an, die du bist; der Mittelwert dieser Gesichter ist dein Profil. Fotos mit einem Gesicht
mit Kosinus ≥ 0,33 zu deinem Profil gelten als „mit dir“ und bekommen beim Sortieren +1,5 Punkte
(`AiScoring.ME_BONUS`). Der angezeigte Wert bleibt die reine Bildqualität. Gesichter und Profil
verlassen nie das Gerät.

## Selbst bauen

```bash
./gradlew assembleDebug          # Debug-APK (parallel zur Release-Version installierbar)
./gradlew testDebugUnitTest      # Unit-Tests
```

Zum Kalibrieren an eigenen Fotos (nur lokal, Fotos nie ins Repository): Bilder als PPM in einen
Ordner legen und `PB_CALIB_DIR=/pfad ./gradlew testDebugUnitTest --tests '*CalibrationTest*' -i`
ausführen. Die Ausgabe zeigt Messwerte und Scores je Bild.

Signierte Release-Builds entstehen in GitHub Actions (`.github/workflows/build-apk.yml`).
Den Signing-Key richtest du nach [docs/SIGNING.md](docs/SIGNING.md) ein.
