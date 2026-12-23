# In den Play Store: Checkliste

Stand Dezember 2026. Google ändert die Regeln öfter, im Zweifel gilt die Play Console.

## 1. Das kannst nur du

- [ ] **Entwicklerkonto** anlegen (einmalig 25 $, mit Identitätsprüfung). Bei privaten Konten zeigt
      Google deinen Namen im Store an.
- [ ] **12 Tester** finden. Neue private Konten müssen die App erst 14 Tage am Stück geschlossen mit
      mindestens 12 angemeldeten Testern testen ([Regel](https://support.google.com/googleplay/android-developer/answer/14151465)).
- [ ] **Name und E-Mail** in [PRIVACY.md](PRIVACY.md) eintragen (zweimal, deutsch und englisch).
- [ ] **Namen prüfen:** Gibt es „PostBuddy“ schon als App oder Marke?
- [ ] **Screenshots** vom Handy machen, am besten 4 bis 8: Ereignis mit Vorschlägen, ein Post,
      TikTok-Ansicht, Editor. Nur Fotos zeigen, auf denen alle einverstanden sind.
- [ ] **Kurzes Video** für die Hintergrund-Dienste (Punkt 4), nicht gelistet auf YouTube reicht.

## 2. Liegt bereit

| Was | Wo |
|---|---|
| App-Bundle (AAB) | GitHub → Actions → letzter Build auf `main` (oder „Run workflow“) → Artifacts → `PostBuddy-AAB` |
| Datenschutzerklärung | [PRIVACY.md](PRIVACY.md), als Link reicht die GitHub-Seite auf `main` |
| Store-Texte | [Deutsch](store/listing-de.md), [Englisch](store/listing-en.md) |
| Icon und Vorstellungsgrafik | [store/](store) |

**App-Signatur:** Beim ersten Upload bietet Google an, einen neuen Schlüssel zu erzeugen. Lade lieber
deinen vorhandenen hoch („Eigenen Schlüssel verwenden“). Sonst lässt sich die Store-Version nicht als
Update über die APK von GitHub installieren, und deine Daten in der App gingen beim Wechsel verloren.

## 3. Formular „Datensicherheit“

Vorschlag, passend zum Stand der App. Verantwortlich für die Angaben bist du.

- **Erhebt oder teilt die App Nutzerdaten?** Nein. Fotos, Orte und Gesichtsdaten werden nur auf dem
  Gerät verarbeitet, das zählt bei Google nicht als Erheben.
- **Vorsicht bei ML Kit:** Google beschreibt für ML Kit
  [Geräte- und Leistungsdaten](https://developers.google.com/ml-kit/android-data-disclosure).
  PostBuddy schaltet den Versand ab, die Gesichtserkennung meldet den Play-Diensten aber Laufzeit und
  Fehlercodes. Wenn du ganz sichergehen willst, gib an: „App-Informationen und Leistung → Diagnose“,
  erhoben, nicht geteilt, Zweck Analyse.

## 4. Weitere Erklärungen in der Play Console

- **Vordergrund-Dienst `dataSync`:** Zweck „lokale Verarbeitung“ (Fotos analysieren) und „Download“
  (KI-Modell). Das Video soll zeigen: Analyse starten, Benachrichtigung mit Fortschritt, Stoppen.
  Hier wird am ehesten nachgefragt.
- **KI-Inhalte:** Google verlangt bei Apps, die mit KI Inhalte erzeugen, eine
  [Meldemöglichkeit in der App](https://support.google.com/googleplay/android-developer/answer/14094294).
  Ausgenommen sind Apps, in denen die KI nur eine Funktion ergänzt. Ob das für PostBuddy gilt, ist
  Auslegung. Ein Knopf „Text melden“ wäre die sichere Lösung, **der fehlt noch**.
- **Datenschutz in der App:** Google erwartet dort auch einen Link zur Datenschutzerklärung. Er kommt
  in die Einstellungen, sobald Name und E-Mail eingetragen sind, **fehlt also noch**.
- **Altersfreigabe:** Fragebogen ausfüllen. Zielgruppe ab 16 oder 18, nicht für Kinder.
- **Werbung:** nein. **Anmeldung nötig:** nein.

## 5. Vorher noch testen

- [ ] Handy mit 6 oder 8 GB Arbeitsspeicher: Läuft das KI-Modell, oder stürzt es ab?
- [ ] Android 12 oder 13
- [ ] App auf Englisch
