# Signing-Key für die APK anlegen

Android installiert nur signierte APKs. Und ein **Update** installiert es nur, wenn es mit
**demselben Schlüssel** signiert ist wie die installierte Version. Deshalb legst du den
Schlüssel einmal an und hinterlegst ihn als GitHub Secret. Die CI signiert damit jede APK.

> ⚠️ **Sichere die Datei `postbuddy-release.jks` und die Passwörter gut, z. B. im Passwortmanager.**
> Wenn sie verloren gehen, kann keine neue Version mehr als Update installiert werden. Du
> müsstest PostBuddy dann deinstallieren, und alle Lerndaten auf dem Handy wären weg
> (außer du hast sie vorher in den Einstellungen exportiert).

## 1. Schlüssel erzeugen (einmalig, am Computer)

Du brauchst `keytool`. Es ist in jedem Java-JDK enthalten und auch in Android Studio
(Ordner `jbr/bin`).

```bash
keytool -genkeypair -v \
  -keystore postbuddy-release.jks \
  -alias postbuddy \
  -keyalg RSA -keysize 4096 -validity 10000 \
  -dname "CN=PostBuddy"
```

`keytool` fragt nach einem Passwort. Wähle ein langes und merke es dir: Es ist das
**Keystore-Passwort**. Fragt `keytool` zusätzlich nach einem Schlüssel-Passwort, nimm dasselbe.

Wo du `keytool` findest, falls der Befehl unbekannt ist:

| System | Typischer Pfad (Android Studio) |
|---|---|
| Windows | `"C:\Program Files\Android\Android Studio\jbr\bin\keytool.exe"` |
| macOS | `"/Applications/Android Studio.app/Contents/jbr/Contents/Home/bin/keytool"` |
| Linux | `~/android-studio/jbr/bin/keytool` |

## 2. Keystore in Base64 umwandeln

GitHub Secrets können nur Text speichern, deshalb wandelst du die Datei in Base64 um:

- **macOS:** `base64 -i postbuddy-release.jks | pbcopy` (landet direkt in der Zwischenablage)
- **Linux:** `base64 -w0 postbuddy-release.jks > keystore.b64.txt`
- **Windows (PowerShell):**
  `[Convert]::ToBase64String([IO.File]::ReadAllBytes("postbuddy-release.jks")) | Set-Clipboard`

## 3. Secrets in GitHub anlegen

Öffne im Repository **Settings → Secrets and variables → Actions → New repository secret**
und lege diese zwei Secrets an:

| Name | Wert |
|---|---|
| `SIGNING_KEYSTORE_BASE64` | der Base64-Text aus Schritt 2 |
| `SIGNING_KEYSTORE_PASSWORD` | dein Keystore-Passwort |

Nur falls dein Schlüssel einen anderen Alias als `postbuddy` oder ein eigenes
Schlüssel-Passwort hat, legst du zusätzlich `SIGNING_KEY_ALIAS` bzw. `SIGNING_KEY_PASSWORD` an.

Secrets sind auch in einem öffentlichen Repository geschützt: Niemand kann sie lesen, auch
nicht in den Build-Logs. Builds aus fremden Forks bekommen sie nicht.

## 4. Build starten

Unter **Actions → Build APK → Run workflow** startest du einen Build für den gewünschten Branch.
Danach passiert das automatisch bei jedem Push auf `main` und auf die Test-Branches.

Löschen kannst du die Datei `keystore.b64.txt` danach. Die `.jks`-Datei behältst du als Backup,
gehört aber **nie** ins Repository (die `.gitignore` schließt sie aus).
