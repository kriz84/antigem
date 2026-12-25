# AntiGem V3 im Fork

Stand 21.12.2026 · [Änderungen des Forks](../CHANGELOG_DEV.md) · [Original](../CHANGELOG.md) · [Teststand](antigem-teststand.md)

## Was in main steckt

Ausgangspunkt ist unser letzter Entwicklungsstand [d35e23be](https://github.com/kriz84/antigem/commit/d35e23be1045d0cfeb35a29e51b93d4d596f549c). Der umbenannte GitHub-Zweig `main` stand auf `97c22b47`. Alle seine Commits sind bereits in `d35e23be` enthalten.

Der zweite Elternstand kommt vom [Original auf main](https://github.com/antigem/antigem/commit/7c4e4b7598866a5f6d257b04c777253fa9d72491). Die 80 neuen Commits umfassen die V3-Alphas, Beta 1 und fünf weitere Commits nach dem Beta-Changelog. Git fand 28 Konflikte. V3 hat unter anderem drei alte Einstellungsseiten entfernt und ihre Funktionen auf mehrere neue Seiten verteilt.

Der Merge behält beide Historien. `main` ist der gemeinsame Stand. Neue Arbeit beginnt auf `main-dev`. Die alten Zweige `standalone` und `standalone-dev` bleiben dort erhalten, wo sie vor der Migration existierten. Der Sprach-Fork verwendet weiter `antigem-canary`, der Plugin-Fork `toolchain-dev` und Termux X11 `antigem-x11-dev`.

## Wo finde ich meine Funktionen?

| Aufgabe | Weg in V3 |
| --- | --- |
| Chroot und Droidspaces verwalten | Einstellungen → Verbindungen → Wo Agenten laufen. Auf dem Smartphone stehen die lokalen Systeme und die Droidspaces-Engine zur Verfügung. |
| Ubuntu zum Standard machen | In „Wo Agenten laufen“ das Ubuntu wählen, die Änderung speichern und die App erneut öffnen. „Ubuntu hinzufügen oder suchen“ registriert zunächst ein System. |
| Eine Sitzung in einem anderen System öffnen | Im Terminal neben dem Blitz das Sitzungsmenü öffnen und das Ziel wählen. Das ändert die Umgebung bereits laufender Prozesse nicht. |
| Zwischen den Arbeitsumgebungen wechseln | Im Sitzungsmenü „Arbeitsumgebung verwalten“ öffnen. Bei einem Wechsel des lokalen Standards zuerst Änderungen im Editor speichern und den Wechsel bestätigen. |
| SDK, NDK, CMake oder JDK installieren | Einstellungen → Gerätewerkzeuge → Entwicklung → Pakete und Werkzeuge. Zuerst das Zielsystem wählen. Bei Bedarf die Ubuntu-Umgebung ausdrücklich prüfen. Dabei können die Einrichtungsdateien in das gewählte System kopiert werden. |
| Speicher, Netzwerk, Konto oder Sicherung verwalten | Beim betreffenden Ubuntu auf „Verwalten“ tippen. Die Paketverwaltung bleibt zentral. Die jeweilige Containerzeile öffnet die Droidspaces-Optionen. |
| Projekt durchsuchen und Treffer ersetzen | In der IDE die Suche in der Seitenleiste öffnen. Suche und Ersetzen laufen über die Bridge der gewählten Arbeitsumgebung. Eine neuere Bearbeitung seit der Vorschau verhindert das Überschreiben. |

Getrennte Laufzeiten können über einen Bind-Mount denselben Projektordner sehen. Eine Änderung an einer gemeinsam eingebundenen Datei wird in beiden Systemen sichtbar. Das gilt auch beim Ersetzen über die IDE.

## Builds und Updates

Die [Versionsdatei](../version.json) enthält verschiedene Kanäle. Die größte Versionsnummer im Feld `version_code` entscheidet. Zum Zeitpunkt des Umstiegs ist das Beta 1 mit Code 172. Die stabile Version 2.0.9 hat Code 169 und Alpha 2 den Code 171. Eine Versionsanzeige aus dem ersten Block der Datei würde die falsche APK benennen.

Die Entwicklungs-APK verwendet `ai.antidev`. Die Gitea-Variablen für Debug und Release gelten jeweils auch für das mitgelieferte Termux-Hilfsprogramm. Die IDs `ai.antigem` und `ai.antialp` sind beim Fork-Build reserviert. [Gitea Actions](antigem-gitea.md) bleibt ein manueller Vorgang. Ein Push löst keine Veröffentlichung aus.

Für die Android-Module wird SDK 37.2 benötigt. Die [Bauanleitung](antigem-build-tools.md) und die [Sicherung](antigem-sichern.md) beschreiben die Abhängigkeiten und Wiederherstellung. Ein Git-Backup enthält keine laufenden Container, privaten Schlüssel oder unversionierten App-Daten.

## Was prüfe ich vor der nächsten Übernahme?

Im sauberen Entwicklungszweig zuerst die Remote-Stände abrufen. Mit diesen Befehlen lassen sich die beiden Elternstände der V3-Migration unabhängig von den Branch-Namen prüfen.

```bash
git fetch origin
git fetch gitea
git merge-base --is-ancestor d35e23be main && echo "V2-Entwicklung enthalten"
git merge-base --is-ancestor 7c4e4b75 main && echo "V3-Basis enthalten"
git log --oneline main..main-dev
git rev-list --left-right --count origin/main...gitea/main
```

Die letzte Zeile ergibt bei gleichem Stand zwei Nullen. Bei künftig auseinanderlaufenden Verläufen in einem eigenen Arbeitsverzeichnis integrieren, testen und erst dann beide Server per Fast-Forward aktualisieren. Die Versionshinweise des Forks gehören in [changelog_dev.json](../scripts/changelog_dev.json).

## Wie prüfe ich ein neues Update vor dem Zusammenführen?

Der Originalentwickler und unser Fork arbeiten beide auf `main`. GitHub vergleicht seit dem letzten gemeinsamen Stand alle Änderungen auf beiden Seiten. Sobald beide Seiten denselben Abschnitt unterschiedlich geändert haben, kann schon ein einzelner Commit eine Entscheidung verlangen. Das gilt auch dann, wenn beide Seiten denselben Fehler behoben haben.

Diese Vorschau aktualisiert nur die abgerufenen Git-Referenzen und lässt die Arbeitsdateien und beide lokalen Branches unverändert.

```bash
git fetch origin
git fetch gitea
git fetch https://github.com/antigem/antigem.git main:refs/remotes/antigem-readonly/main
git rev-list --left-right --count origin/main...gitea/main
git log --oneline origin/main..antigem-readonly/main
git diff --stat origin/main...antigem-readonly/main
git merge-tree --write-tree origin/main antigem-readonly/main
```

Bei der ersten Zählung bedeuten zwei Nullen, dass die beiden Server denselben Stand haben. Sonst zuerst die Unterschiede prüfen. Der letzte Befehl simuliert mit einem aktuellen Git den Merge. Bei einem Konflikt nennt er die betroffenen Dateien und endet mit Status 1. Bei Erfolg gibt er eine Baum-ID aus. Ob das Ergebnis zusammen funktioniert, zeigen erst die Tests.

1. Den Originalstand in einer sauberen Arbeitskopie in unseren `main` mergen. Bei Konflikten beide Funktionen prüfen und die Entscheidung im Merge-Commit festhalten. Die Option zum Verwerfen der Fork-Änderungen würde eigene Arbeit entfernen.
2. Den geprüften `main` in `main-dev` übernehmen. So bleiben die zusätzlichen Entwicklungsarbeiten in ihrem eigenen Zweig.
3. Auf beiden Ständen die betroffenen Funktionen testen und die Einträge in `scripts/changelog_dev.json` mit `python3 scripts/changelog_dev.py` in `CHANGELOG_DEV.md` übertragen.
4. Beide Zweige auf GitHub und Gitea ohne Force-Push aktualisieren. Mit `git rev-list --left-right --count origin/main-dev...gitea/main-dev` auch den Entwicklungszweig prüfen.
