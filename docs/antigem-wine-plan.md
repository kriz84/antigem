# Windows-Programme mit Wine in AntiGem

Stand 23.12.2026 · [Gesamtübersicht](antigem-integration.md) · [Offene Arbeiten bei Droidspaces](antigem-droidspaces-plan.md#offene-punkte-bis-zur-abnahme) · [Bisheriger Teststand](antigem-teststand.md#speicherwechsel-und-dev-apk)

**Vorschlag für die Zeit nach Droidspaces.** Aus einer eigenen Wine-Seite heraus sollst du Windows-Programme installieren, starten und nach einem Wechsel zu Terminal, IDE oder Chat wieder aufrufen können. Die Storage-APK enthält noch keine Wine-Laufzeit.

## Bedienung am Handy

1. **Übersicht → Wine → Programm hinzufügen.** Wähle eine EXE oder einen Programmordner. AntiGem zeigt beispielsweise `setup.exe` und `editor.exe` mit ihren Unterordnern an. Alternativ öffnet **Dateien → Zu Wine hinzufügen** denselben Dialog.
2. **Umgebung wählen.** Du siehst, welche Komponenten auf welchem Linux benötigt werden und wie viel Speicher fehlt. Die Installation öffnet **Pakete und Werkzeuge** mit diesem Ziel und passenden Versionen. Eine funktionierende Version bleibt dem Profil zugeordnet.
3. **Programm speichern.** Standardmäßig bekommt jedes Programm ein eigenes Laufwerk C:. Nach einem Installer wählst du die installierte EXE innerhalb desselben Laufwerks als neues Startziel. Bei einer portablen Anwendung bleibt die Ordnerstruktur samt Bibliotheken erhalten.
4. **Starten und zurückkehren.** Die Karte zeigt Programm, Gast, Laufzeitversion und Zustand. Während der Ausführung bietet sie **Zur Anzeige**, **Protokoll** und **Beenden** an. Ein langes Drücken öffnet die Profilaktionen. Wine soll sich wie die anderen V3-Seiten unten anheften lassen. Die bisherigen Favoriten bleiben erhalten.
5. **Erweiterte Optionen.** Auflösung, virtueller Windows-Desktop, Bildschirmtastatur, Mausmodus, Startargumente und Arbeitsordner pro Programm. Grafiktreiber, DirectX, Umgebungsvariablen, Controller und FPS-Anzeige später ergänzen.

## Drei getrennte Ebenen

| Ebene | Was gehört hinein? | Beispiel |
|---|---|---|
| Linux-Gast | Dateisystem, Konto, Netzwerk, Zugriff auf externe Ordner und Anzeige | Ein eigener unprivilegierter Testgast `wine-test` |
| Laufzeit | Passende Wine-Version, gegebenenfalls CPU-Übersetzer, Bibliotheken und Grafikkomponenten | Wine mit einem für ARM64 gebauten Box64 und einer dazu passenden x86-64-Laufzeit |
| Wine-Profil | Startdatei, Arbeitsverzeichnis, Argumente und Verweis auf einen eigenen Wine-Prefix | Ein Verzeichnis mit `drive_c`, Registrierung und Laufwerkszuordnungen für den Editor |

Zwei Profile können dieselbe Laufzeit verwenden und getrennte Windows-Einstellungen behalten. Ein Prefix trennt die Datenablage. Für den Zugriff auf Linux-Dateien zählen weiterhin das ausführende Konto und die tatsächlich sichtbaren Verzeichnisse. Eine gemeinsame Nutzung desselben Prefix muss ausdrücklich gewählt werden.

## Was der andere Fork tatsächlich macht

Geprüft wurde [kriz84/termux-ide-wine, Branch `master-x11-submodule-tmp`](https://github.com/kriz84/termux-ide-wine/tree/ff6785e8be286cefb852b34a2beb8c489d290996), Stand `ff6785e8`. Er liegt 62 Commits vor `bb525314` aus dem früheren Vergleich. Der ausgecheckte Standardzweig des Nachbarprojekts blieb unverändert. Die folgenden Verweise sind auf den geprüften Commit festgelegt.

| Bereich | Referenz und Befund | Konsequenz für AntiGem |
|---|---|---|
| Oberfläche | [Projektstatus](https://github.com/kriz84/termux-ide-wine/blob/ff6785e8be286cefb852b34a2beb8c489d290996/docs/project-status.md), [Sitzungsansicht](https://github.com/kriz84/termux-ide-wine/blob/ff6785e8be286cefb852b34a2beb8c489d290996/termux-ui/src/main/java/com/termux/ui/wine/activity/GameSessionActivity.java). Wine, Desktop, Terminal und Dateien sind eigene Bereiche. Die Anzeige hängt an `X11SessionView`. | Eigene V3-Seite. Erst den vorhandenen X11-Begleiter nutzen. Ein eingebettetes Bild im Tab ist eine spätere Ausbaustufe. |
| Import | [Dateiauswahl](https://github.com/kriz84/termux-ide-wine/blob/ff6785e8be286cefb852b34a2beb8c489d290996/termux-ui/src/main/java/com/termux/ui/wine/importer/SafGameDocumentTree.java), [EXE-Prüfung](https://github.com/kriz84/termux-ide-wine/blob/ff6785e8be286cefb852b34a2beb8c489d290996/termux-ui/src/main/java/com/termux/ui/wine/importer/PeExecutableInspector.java). DOS-/PE-Kopf, Merkmale und Windows-Subsystem werden geprüft. | Auch den konkreten Maschinentyp auswerten. `.exe` oder PE32+ allein reicht zur Unterscheidung von x86-64 und ARM64 nicht. |
| Laufzeit | [Zwei Startwege](https://github.com/kriz84/termux-ide-wine/blob/ff6785e8be286cefb852b34a2beb8c489d290996/termux-ui/src/main/java/com/termux/ui/wine/domain/GameRuntimeBackendType.java). [Native](https://github.com/kriz84/termux-ide-wine/blob/ff6785e8be286cefb852b34a2beb8c489d290996/termux-ui/src/main/java/com/termux/ui/wine/runtime/GlibcTermuxBoxBackend.java) setzt Termux-glibc samt Skripten, Schriften und passenden Komponenten voraus. [PRoot](https://github.com/kriz84/termux-ide-wine/blob/ff6785e8be286cefb852b34a2beb8c489d290996/termux-ui/src/main/java/com/termux/ui/wine/runtime/RootfsProotBackend.java) prüft seine eigene Rootfs-Struktur und Einhängepunkte. | Beide Wege sind an ihren jeweiligen Host gebunden. Ein Droidspaces-Gast braucht einen eigenen Startweg. |
| Einstellungen | [RuntimeProfile](https://github.com/kriz84/termux-ide-wine/blob/ff6785e8be286cefb852b34a2beb8c489d290996/termux-ui/src/main/java/com/termux/ui/wine/domain/RuntimeProfile.java) enthält unter anderem Wine, Grafik, Ton, Auflösung und Eingabe. [LaunchSpec](https://github.com/kriz84/termux-ide-wine/blob/ff6785e8be286cefb852b34a2beb8c489d290996/termux-ui/src/main/java/com/termux/ui/wine/domain/LaunchSpec.java) hält die Werte eines Starts fest. | Ein geändertes Profil wirkt beim nächsten Start. Laufende Sitzungen behalten Gast, Konto, Version und Dateipfade. |
| Daten | [GameStoragePaths](https://github.com/kriz84/termux-ide-wine/blob/ff6785e8be286cefb852b34a2beb8c489d290996/termux-ui/src/main/java/com/termux/ui/data/GameStoragePaths.java) und [FrontStorage](https://github.com/kriz84/termux-ide-wine/blob/ff6785e8be286cefb852b34a2beb8c489d290996/termux-ui/src/main/java/com/termux/ui/data/FrontStorage.java). Der Code nutzt `files/front/wine/<id>`, native Prefixe je Wine-Paket und eigene PRoot-Pfade. Die Übersicht erwähnt noch `front/containers`. | AntiGem speichert die Zuordnung in der App. Die aktiven Prefixe liegen im Linux-Dateisystem des gewählten Gasts. |
| Start und Ende | [Vorprüfung](https://github.com/kriz84/termux-ide-wine/blob/ff6785e8be286cefb852b34a2beb8c489d290996/termux-ui/src/main/java/com/termux/ui/wine/runtime/LaunchPreflightEvaluator.java), [Dienst](https://github.com/kriz84/termux-ide-wine/blob/ff6785e8be286cefb852b34a2beb8c489d290996/termux-ui/src/main/java/com/termux/ui/wine/service/LocalGameOrchestratorService.java) und [Termux-Anbindung](https://github.com/kriz84/termux-ide-wine/blob/ff6785e8be286cefb852b34a2beb8c489d290996/app/src/main/java/com/termux/app/localgames/TermuxLocalGamesHostFactory.java) verbinden Startauftrag, Terminal und Anzeige. | Eigene Sitzung mit Status, Protokoll und gezieltem Stopp verwenden. AntiGems [TermuxService](../app/src/main/java/ai/antigem/app/TermuxService.kt) verwendet einen anderen Dienstvertrag. |
| Sicherung | [WineCDriveBackupTasks](https://github.com/kriz84/termux-ide-wine/blob/ff6785e8be286cefb852b34a2beb8c489d290996/termux-ui/src/main/java/com/termux/ui/wine/api/WineCDriveBackupTasks.java) beschränkt die Sicherung auf geeignete eigenständige PRoot-Profile. Sie enthält Laufwerk C: und Registrierung. | Die Sicherung eines Programms und ein [Droidspaces-Archiv](antigem-container-und-pakete.md#portable-droidspaces-sicherung) getrennt anbieten. |

Die Startskripte für [Termux mit glibc](https://github.com/kriz84/termux-ide-wine/blob/ff6785e8be286cefb852b34a2beb8c489d290996/termux-ui/src/main/assets/local-games/start_termux_box_game.sh) und [PRoot](https://github.com/kriz84/termux-ide-wine/blob/ff6785e8be286cefb852b34a2beb8c489d290996/termux-ui/src/main/assets/local-games/start_rootfs_game.sh) zeigen die Hostabhängigkeiten. Der PRoot-Weg erwartet beispielsweise `usr/var/lib/proot-distro/games-shared-rootfs` und eigene Einhängepunkte. Diese Struktur gehört nicht zur Standardinstallation eines DS-Gasts. Für den ersten Versuch soll Droidspaces den Linux-Betrieb übernehmen.

## Anzeige und Ton

AntiGems [X11DesktopManager](../app/src/main/java/ai/antigem/data/x11/X11DesktopManager.kt) bildet den Paketnamen aus der App-ID und `.x11`. In der Dev-App ist das `ai.antidev.x11`. Im Chroot-Betrieb erzeugt Android den Socket `files/x11/tmp/.X11-unix/X0` für `DISPLAY=:0`. Der Chroot-Manager bindet das Socketverzeichnis ein. Die Wahl eines DS-Workspaces in der IDE stellt diese Verbindung bisher nicht her.

Die eingebettete Droidspaces-Version erwartet laut [Android-Pfaden](https://github.com/kriz84/Droidspaces-OSS/blob/863eed3ccdefc265566d8d11c3dcd48bad86b9d0/src/include/android/android.h) und [X11-Start](https://github.com/kriz84/Droidspaces-OSS/blob/863eed3ccdefc265566d8d11c3dcd48bad86b9d0/src/android/x11.c) `com.termux`, `com.termux.x11` und `X5` auf Display `:5`. Auch die Pfade für VirGL und [PulseAudio](https://github.com/kriz84/Droidspaces-OSS/blob/863eed3ccdefc265566d8d11c3dcd48bad86b9d0/src/android/pulseaudio.c) liegen im Termux-Präfix. Deshalb reicht es nicht, `enable_x11` zu setzen oder nur `DISPLAY` zu ändern.

**Gemeinsame Vorarbeit mit dem DS-Desktop**

- [ ] Zielgast, Sitzung, Socket und Zugriffsrechte zusammen prüfen. AntiGem soll den Server verwalten. Für den Gast nur den benötigten Socket bereitstellen. Die allgemeine Freigabefunktion für Benutzerordner bleibt davon getrennt.
- [ ] Als normaler Gastbenutzer ein einfaches X11-Fenster öffnen, Text einschließlich Umlauten, Tab, Esc, Maus, Touch, Größenwechsel und Wiederverbinden prüfen. Ein vorhandener Chroot-Desktop darf dabei nicht beendet werden. Bei belegter Anzeige einen klaren Konflikt melden, bis getrennte Anzeigen nachweislich funktionieren.
- [ ] Für ein einzelnes Wine-Fenster zunächst nur X11 und bei Bedarf einen kleinen Fenstermanager testen. XFCE, LXQt und die spätere [Zygone-Erprobung](antigem-droidspaces-plan.md#desktop-im-gast-mit-x11-oder-zygone) sind eigenständige Desktop-Themen.
- [ ] Ton über eine passende, gezielt freigegebene Verbindung prüfen. Die erste Grafikprobe darf ohne Audio funktionieren. Eine fehlende Audioverbindung im Status anzeigen.

## Erste Umsetzung nach Droidspaces

**Vorschlag für das S24 Ultra.** Mit einem eigenen unprivilegierten Ubuntu-24.04-ARM64-Gast und einer selbst erstellten kleinen x86-64-Windows-Anwendung beginnen. Die erste technische Frage ist, ob ein passendes Paar aus Box64 und Wine in diesem Gast korrekt startet. Als Alternative Hangover in einem dafür geeigneten Gast separat prüfen. Eine erfolgreiche Ausführung ist bislang für keinen dieser Wege in AntiGem nachgewiesen.

### 1. Zugriff auf den Gast begrenzen

Der [Installer](../app/src/main/assets/droidspaces/ubuntu.sh) und die [Konfigurationsprüfung](../agy_ide_bridge/cmd/guestctl/settings.go) erwarten bei Entwicklungsgästen eine schreibbare Projektfreigabe. Ein zweiter Gast mit der üblichen Einrichtung sähe damit ebenfalls `~/projects`. Die erste Probe soll wie die bisherigen Gerätetests ausschließlich mit einem leeren Testordner arbeiten.

Für die dauerhafte Lösung eine eigene Gastrolle ohne Projektfreigabe vorsehen. [Gastprüfung](../app/src/main/java/ai/antigem/data/local/droidspaces/Droidspaces.kt), Installer, Start, Speicherwechsel, Sicherung und [Import](../agy_ide_bridge/cmd/guestctl/portable.go) müssen diese Rolle konsistent erhalten. Der heutige Archivimport verbindet Entwicklungsgäste erneut mit dem aktuellen Projektordner. Der Wine-Gast darf dabei nicht versehentlich zum Entwicklungs-Workspace werden.

- [ ] Keine Bind-Mounts auf echte Projekte, `/sdcard`, private Schlüssel oder Agentendaten. Keine automatische Übernahme von Agenten-Sockets, Tokens oder der Shell-Umgebung. Programme als eigener normaler Benutzer ausführen.
- [ ] Für Komponenteninstallation und Programmlauf den Netzwerkbedarf getrennt anzeigen. Die erste EXE offline testen. Keine selbstständige Umstellung auf privilegierten Betrieb oder auf ein anderes Ziel bei Fehlern.
- [ ] Ein Testprogramm schreibt in sein eigenes C-Laufwerk. Testmarkierungen in einer außen liegenden Projektfreigabe und in einem zweiten Profil bleiben unangetastet. Zugriffe über Windows-Laufwerke, Unix-Pfade und symbolische Links mitprüfen. Bei gemeinsamem Linux-Konto ist Profiltrennung keine Zugriffssperre.

### 2. Einen lauffähigen Satz Komponenten nachweisen

- [ ] Gastarchitektur, Linux-Bibliotheken, Wine- und Übersetzerversionen protokollieren. Zuerst eine kleine selbst kompilierte Windows-Konsolenanwendung mit bekanntem Text, Dateiausgabe und Exitcode starten. Danach ein einfaches Fenster mit Eingabefeld und Speichern testen. Den ersten Prefix zweimal starten.
- [ ] Erst anschließend eine 32-Bit-Anwendung mit der gewählten WoW64-Konfiguration testen. Je Architektur und Laufzeit getrennt dokumentieren, was wirklich läuft. Bei einer nicht unterstützten Kombination vor dem Start eine Erklärung anzeigen.
- [ ] Softwaredarstellung als Vergleich verwenden. WineD3D, DXVK, VKD3D, Turnip, VirGL und Zink jeweils nur mit einer passenden, nachgewiesenen Kombination anbieten. Zuerst Start, Bild, Eingabe und Beenden testen. Danach Leistung, Speicher, Temperatur und Akku vergleichen.

### 3. In die gewohnten AntiGem-Menüs einbauen

| Aufgabe | Bestehende Anknüpfungspunkte | Neue Arbeit |
|---|---|---|
| Wine-Seite | [AppViewMode](../app/src/main/java/ai/antigem/AppViewMode.kt), [Navigation](../app/src/main/java/ai/antigem/ui/navigation/NavigationCore.kt), [Seitenübersicht](../app/src/main/java/ai/antigem/ui/components/PageOverview.kt), [Favoriten](../app/src/main/java/ai/antigem/data/preferences/BottomNavigation.kt) | Bibliothek, Programmeditor, Startstatus, Wiederaufnahme und optionaler Pin. Gespeicherte Seitennamen und Reihenfolge erhalten. |
| Komponenten | [PackageCenter](../app/src/main/java/ai/antigem/ui/settings/PackageCenter.kt), [Gastziele](../app/src/main/java/ai/antigem/data/local/droidspaces/PackageGuests.kt) | Eigene Kategorie Wine, Versionswahl und Speicherbedarf pro Ziel. Aufrufer aus Wine öffnen dieselbe Paketverwaltung. Den speziellen Gast über seine eigene Rolle prüfen. |
| Dateien | [FileExplorer](../app/src/main/java/ai/antigem/ui/files/FileExplorer.kt), [Android-Dateidialoge für Archive](../app/src/main/java/ai/antigem/data/local/droidspaces/ArchiveDocuments.kt) | Quelle und Ziel anzeigen, eine freigegebene Kopie übernehmen, Pfade begrenzen. Öffnen der Datei führt nie ungefragt ein Programm aus. |
| Start | [LinuxRuntime](../app/src/main/java/ai/antigem/data/local/LinuxRuntime.kt), [GuestRun](../app/src/main/java/ai/antigem/data/local/droidspaces/GuestRun.kt), [AntiGemService](../app/src/main/java/ai/antigem/data/service/AntiGemService.kt) | Eigenen Startauftrag mit explizitem Gast, Konto, Prefix, Arbeitsverzeichnis und Argumentliste erstellen. Gastkennung und PID vor Start und Stopp erneut prüfen. `GuestRun` ist an die aktive IDE gebunden. Wine braucht auch ohne IDE eine Sitzung. |
| Laufende Aufgaben | [Gastdialog](../app/src/main/java/ai/antigem/ui/components/DroidspacesDialog.kt) und [Speicheroptionen](../app/src/main/java/ai/antigem/ui/components/GuestOptionsDialog.kt) | Während eines Wine-Laufs vor Stopp, Wechsel oder Löschen auf die betroffene Sitzung hinweisen. Nur zugeordnete Prozesse beenden. Nach einem App-Neustart den tatsächlichen Zustand ermitteln. |
| Texte und Tests | [Englisch](../app/src/main/assets/i18n/en.json), `antigem_languages/languages/de/de.json`, [Dev-Changelog](../CHANGELOG_DEV.md) | Deutsche und englische Texte, Regressionstests und getrennte Testgäste. Die erste APK erst mit dokumentiertem Geräteergebnis als Wine-fähig bezeichnen. |

### 4. Aktualisieren, sichern und entfernen

- [ ] Installationsdateien nach Quelle, Version, Zielarchitektur, Größe und SHA-256 erfassen. Unvollständige Downloads und fehlende Bibliotheken erkennbar machen. Ein Update in einem neuen Versionsordner testen. Einen vorhandenen Prefix vor einem Versionswechsel kopieren.
- [ ] Eine Programmsicherung mit C-Laufwerk, Registrierung, Profil und Versionsliste anbieten. Fremde Pfade und Inhalte externer Laufwerke ausschließen. Unter neuer ID wiederherstellen und vor dem ersten Start die Laufzeit prüfen.
- [ ] „Aus Bibliothek entfernen“, „Prefix löschen“ und „Ungenutzte Komponenten entfernen“ getrennt bestätigen. Die ursprüngliche EXE und andere Profile schützen. Mit zwei Profilen derselben EXE, einem abgebrochenen Start, einer verschwundenen Quelle und parallel laufendem Codex prüfen.

## Quellen und mögliche Forks

Für die Planung reichen die vorhandenen Repositories. Im [Paketindex des geprüften Branches](https://github.com/kriz84/termux-ide-wine/blob/ff6785e8be286cefb852b34a2beb8c489d290996/termux-ui/src/main/assets/termux-app-packages/index-v1.json) stehen 83 Einträge. 79 verweisen auf `jiaxinchen-max/termux-app-packages`, drei auf `doitsujin/dxvk` und einer auf `packages.termux.dev`. Diese Zählung beschreibt den Katalog. Verfügbarkeit, Eignung für Droidspaces und Weitergabe der Dateien wurden hier nicht geprüft.

- [termux-app-packages](https://github.com/jiaxinchen-max/termux-app-packages) ist der erste Kandidat, falls wir auf Komponenten des anderen Forks aufbauen. Ein Git-Fork allein stellt die referenzierten Release-Dateien nicht bereit. Vorher Quellen, Build-Anleitungen, Nutzungsbedingungen und Prüfsummen je ausgewähltem Paket prüfen.
- Der Indexeintrag `rootfs_box64_0.4.4` nennt einen PRoot-Loader. `rootfs_wine_10.0` ist eine WoW64-Ausgabe für Box64. Die vorgefertigten Debian-13- und Ubuntu-26.04-Rootfs sind eigene Hangover-Umgebungen. Keine dieser Dateien wird ungeprüft über einen vorhandenen Gast installiert.
- Die neue Zink-Komponente `mesa-zink-27.0.0-devel-20261129-r1` nennt im Katalog Turnip und glibc ab 2.38. Das ist eine Anforderung dieser konkreten Komponente. Die Grafikunterstützung unseres Gasts muss am Gerät nachgewiesen werden.
- Die [Verteilungsdateien im Fork](https://github.com/kriz84/termux-ide-wine/tree/ff6785e8be286cefb852b34a2beb8c489d290996/distribution/termux-app-packages) und [dessen Lizenzdatei](https://github.com/kriz84/termux-ide-wine/blob/ff6785e8be286cefb852b34a2beb8c489d290996/LICENSE.md) als Ausgangspunkt für die Prüfung je Laufzeit verwenden. Weitere Repositories erst auswählen, wenn feststeht, welche Komponenten der erste funktionierende Start tatsächlich braucht.

**Erstes Abnahmeziel.** Ein kleines Windows-Programm startet über eine Wine-Karte, öffnet ein sichtbares Fenster, speichert eine Datei in C:, übersteht den Wechsel zur Shell und lässt sich gezielt beenden. Beim zweiten Start ist die Datei wieder da. Eine parallele Codex-Sitzung, die Entwicklungsprojekte und der Chroot-Desktop bleiben unverändert.
