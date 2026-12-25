# Ubuntu mit systemd in AntiGem

Entwicklung `main-dev` · Freigabe `main` · [Gerätetest und Build](antigem-droidspaces.md) · [Teststand](antigem-teststand.md)

- [Umstieg auf V3 und neue Branches](antigem-v3-migration.md)

Die App verwaltet die Engine selbst. Terminal, IDE, Dateiansicht, Agenten und Builds sollen dieselbe ausgewählte Linux-Umgebung verwenden. Termux, Ubuntu-Chroot und bestehende Remote-Verbindungen bleiben erhalten. Die erste Gastdistribution ist Ubuntu 24.04 ARM64 mit systemd, eigenem Benutzer und NAT.

## Was ist fertig und was kommt als Nächstes?

**Stand 25.12.2026 mit [Engine-Wechsel](#engine-stand-und-aktualisierung), [Speicherwechsel](antigem-container-und-pakete.md#gastspeicher-ändern) und [OpenWrt als Gateway](antigem-container-und-pakete.md#openwrt-als-gateway).** Ubuntu und Debian sind Entwicklungsumgebungen. OpenWrt ist ein eigener Router für ausgewählte Gäste. Die neun Schritte sind teilweise parallel umgesetzt. Die vollständige Abnahme und einige Funktionen der Droidspaces-App stehen noch aus.

| Schritt | In AntiGem verfügbar | Noch offen |
|---|---|---|
| 1 · Engine | Eigene Binary, BusyBox, Boot-Modul 2.0 und geprüfter Paketwechsel mit Rückkehr | Modul nach einem echten Android-Neustart und Netzwerk mit neuem Stand prüfen. |
| 2 · Umgebung | Chroot, Termux, Gast-Workspace und getrennte Terminalfenster | Eigenständige Gast-Chats mit Anmeldung, Verlauf und Dienstzugriff. |
| 3 · Installation | Ubuntu 22.04, 24.04 und 26.04, Debian 12 und 13 mit schreibbarem `~/projects`, OpenWrt 24.10.7 ohne Freigaben, gemeinsamer Assistent, zwei Standardquellen und eigene Kataloge | Weitere Profile und neue Routerabbilder einzeln prüfen. |
| 4 · Betrieb | Start, Stopp, Neustart, interaktive Shells, sudo, Prüfung der Projektfreigabe und [Prüfung vor dem Stopp](antigem-container-und-pakete.md#vor-dem-stopp-oder-neustart) | Den Ablauf über die App mit laufendem Gast nach einem Neustart von AntiGem prüfen. |
| 5 · IDE und Agenten | Gast-Bridge, Editor, Git, Dateien, Run und CLI-Agenten | Die Arbeitsumgebung für neue Gast-Chats mit Schritt 2 verbinden. Bestehende Chats behalten ihr Ziel. |
| 6 · Werkzeuge | Zentrale Paketauswahl, Versionen und Installation pro Ziel | Android-Projekt vollständig im Gast bauen, danach NDK/CMake, Flutter und React Native prüfen. Dauerhafte PATH-Änderungen an das Gastkonto binden. |
| 7 · Dateien und Android | Schreibbarer Projektordner und [eigene Bind-Mounts](antigem-container-und-pakete.md#eigene-bind-mounts) mit Zugriff und sichtbarer UID | Wechseldatenträger am Gerät prüfen, Dateitransfer bei eingeschränkten Rechten, Android-Dienste, [Desktop und Ton im Gast](#desktop-im-gast-mit-x11-oder-zygone). |
| 8 · Containeroptionen | Containertyp mit Rückkehr, systemd-Dienste, Prozesse, [Ressourcengrenzen](#ressourcen-eines-gasts), DNS, IPv6, [NAT-Schnittstellen](#nat-verbindung-pro-gast), Offline, [OpenWrt als Gateway](#gateway-mit-openwrt-in-schritt-8), [Portbereiche über IPv4 und IPv6](#portbereiche-und-ipv6-in-schritt-8) sowie lokale und [portable Sicherungen](#portable-sicherung-in-schritt-8) und [Speicherwechsel](#speicherwechsel-in-schritt-8) | [Weitere Optionen](#weitere-optionen-der-droidspaces-app), Reparatur und sicheres Entfernen. |
| 9 · Diagnose | Engine- und Kernelprüfung, Zugriffstest und einzelne Gerätetests | Verständliche Diagnose pro Funktion, vollständiger Ablauf von der Installation bis zum Build und erneute Tests mit Termux und Chroot. |

### Empfohlene nächste Schritte

**Engine am 25.12. isoliert geprüft.** Die [Anleitung](antigem-droidspaces.md#engine-aktualisieren-und-zurückwechseln) beschreibt die Abnahme mit der nächsten Dev-APK. Bisher läuft auf dem Gerät das unveränderte Modul 1.0. Einen echten Neustart erst nach Absprache durchführen.

**Storage-APK am 23.12. installiert.** Die Rückmeldung vom S24 Ultra bestätigt die Datenanzeige im neuen Menü und eine lokale Sicherung. [Prüfsumme und bisherige Tests](antigem-teststand.md#speicherwechsel-und-dev-apk). Der lokale Sicherungsplatz und der Archivexport sind getrennte Funktionen. Als Nächstes mit einem Testgast den Android-Dateidialog, Import unter neuem Namen und Start der Kopie prüfen. Auch der Gaststart nach einem tatsächlichen Speicherwechsel ist noch offen.

Danach die offenen Arbeiten unten schrittweise abschließen. Für [Wine](antigem-wine-plan.md) sammeln wir jetzt Anforderungen. Die Umsetzung folgt nach Droidspaces. [Zygone](#desktop-im-gast-mit-x11-oder-zygone) bleibt der optionale letzte Desktopversuch nach den neun Schritten. Für die ersten Wine-Fenster ist der X11-Weg vorgesehen.

### Offene Punkte bis zur Abnahme

**Gerätetest mit der vorhandenen APK** · Gastdaten und Projektordner ausschließlich aus einer entbehrlichen Testinstallation verwenden.

- [ ] **Speicher und Wiederanlauf.** Einen Ubuntu-Testgast starten. Eine Datei mit bekannten Rechten im Home und eine zweite in der Testfreigabe anlegen. Gast stoppen, unter [Gastspeicher ändern](antigem-container-und-pakete.md#gastspeicher-ändern) vergrößern und verkleinern, zwischen ext4 und Verzeichnis wechseln und einmal zurückkehren. Nach jedem Wechsel `systemd` als PID 1, Konto, Schreibzugriff, Daten, `df -h /` und IDE-Verbindung prüfen. Erst nach der Prüfung die jeweilige Rückkehrkopie freigeben. Änderungen in der Freigabe müssen die Rückkehr überstehen. Bei OpenWrt `procd` und Routerfunktion prüfen.
- [ ] **Archivdatei.** Beide Formate über den Android-Dateidialog exportieren und unter freiem Namen importieren. Kompressionsstufe, Vorschau, Abbruch, voller Speicher auf einem begrenzten Testziel und defekte Datei prüfen. Die Kopie starten. Die externen Projektdaten dürfen nicht im Archiv liegen. Debian als Quelle, große Werkzeugbestände und die Übertragung auf ein zweites Gerät separat protokollieren.
- [ ] **OpenWrt und Netz.** Die Anzeige von WAN, LAN und Client-Gateway mit der Shell vergleichen. Zwei getrennte Router, lokales IPv6 und Wiederanlauf nach einem Routerausfall wurden bereits [am Gerät geprüft](antigem-teststand.md#openwrt-als-gateway). Eingehende Portregeln von einem zweiten Gerät testen. Internet-IPv6 erfordert zuerst eine funktionierende Gegenprobe auf Android. Eine fehlende externe Verbindung separat kennzeichnen.

**Sieben Arbeitspakete zum Abschluss der neun Schritte** · Zuerst muss AntiGem beim Stoppen, Reparieren und Entfernen erkennen, welche Arbeit im Gast noch läuft.

- [x] **1a · Arbeit vor dem Stopp anzeigen.** [Der Dialog](../app/src/main/java/ai/antigem/ui/components/GuestStopDialog.kt) zeigt die aktiven AntiGem-Aufgaben für Gastname und PID, schützt die Gast-IDE und bietet eine Abfrage der laufenden systemd-Dienste. [Tests im Entwicklungszweig](antigem-teststand.md#stopp-und-neustart).
- [x] **1b · Hintergrundprozesse wiederfinden.** Der [Helfer](../agy_ide_bridge/cmd/guestctl/processes.go) prüft den PID-Namensraum des ausgewählten Gasts bei jeder Abfrage neu. Die [Prozesssuche](antigem-container-und-pakete.md#programme-im-gast-finden) braucht keine gespeicherte Sitzung. [Isolierter Test auf dem S24 Ultra](antigem-teststand.md#prozesssuche-im-gast).
- [ ] **1c · Abnahme im Android-Menü.** Zwei getrennte Testgäste verwenden. Die Suche nach einem App-Neustart prüfen, eine veraltete Bestätigung verwerfen und den anderen Gast weiterlaufen lassen. Mit Schritt 6 später grafische Sitzungen zuordnen.
- [ ] **2 · Diagnose, Reparatur und Entfernen.** Startfehler mit gastbezogenem Protokoll und Handlungsmöglichkeit anzeigen. Prüfen und Reparieren trennen. Bei einem beschädigten Abbild zuerst eine geeignete Kopie prüfen. Vor dem Entfernen Gastname, Pfad, Arbeitskopie, lokale Sicherung und abhängige Router-Clients anzeigen. Gastzustand, Identität, Sperren, Mounts und Loop-Geräte erneut prüfen. Bei unbekannten Dateien abbrechen. Nur bestätigte eigene Daten entfernen. Geteilte Projekte, externe Ordner und exportierte Archive erhalten.
- [x] **3a · Engine und Boot-Dienst.** [Versionsvergleich](#engine-stand-und-aktualisierung), Update, Abbruch, Rückkehr und Fehlerfälle auf dem S24 Ultra mit eigenem Testdienst geprüft.
- [ ] **3b · Abnahme mit dem Root-Manager.** Nach einem geplanten manuellen Neustart mit der neuen APK Dienststatus, Paket und gestoppte Gäste prüfen. Danach den Netzwerktest mit einem eigenen Testgast wiederholen.
- [ ] **4 · Agenten und Werkzeuge.** Neue GUI-Chats an Gast, Konto und Projekt binden. Anmeldung und Berechtigungen pro Ziel klären. Bestehende Chats und Shells behalten ihr Ziel. In der Gast-IDE eine kleine APK mit ausgewähltem SDK, JDK und Projekt-Wrapper bauen. Ausgabe, Konto und Werkzeugpfade nach neuer Anmeldung prüfen. Danach NDK/CMake, Flutter und React Native einzeln testen. Keine stillen Installationen im Chroot.
- [ ] **5 · Dateien und Android-Dienste.** Ordner auf Wechseldatenträgern, schreibgeschützte und beschreibbare Einzelordner prüfen. Dokumentanbieter, DeviceAccess und REA an das gewählte Ziel binden. Bei fehlendem Direktzugriff einen gezielten Kopiervorgang anbieten. Als Voraussetzung für Wine einen Gast ohne die standardmäßige schreibbare Projektfreigabe konzipieren.
- [ ] **6 · Gast-Desktop.** Eigene Anzeigeverbindung für den gewählten Gast, XKB, Eingabe, Wiederverbinden, XFCE, LXQt und Ton prüfen. Erst ein einfaches Fenster als normaler Benutzer. Danach Grafikbeschleunigung je Gerät bewerten. [Warum der vorhandene X11-Schalter allein nicht reicht](antigem-wine-plan.md#anzeige-und-ton).
- [ ] **7 · Abschluss.** Den vollständigen Ablauf vom frischen Gast bis zum Projektbuild dokumentieren. Termux und Chroot unabhängig gegenprüfen. Fehler bei fehlendem Root, fehlender Kernelunterstützung oder belegtem Ziel verständlich anzeigen. Verbleibende geräteabhängige Grenzen jeweils als offen oder auf diesem Gerät nicht prüfbar markieren.

**Weitere Funktionen der Referenz-App** · Für jeden Punkt festhalten, ob er übernommen, auf Geräte mit entsprechender Unterstützung begrenzt oder bewusst zurückgestellt wird. Die [Vergleichstabelle](#weitere-optionen-der-droidspaces-app) ergänzt diese Liste.

- [ ] **Dienste und Protokolle.** Vorhandene systemd-Dienstansicht um allgemeines Journal, Unit-Details und gegebenenfalls Overrides erweitern. Eigene Bedienung für OpenWrt-Dienste über `procd` prüfen. OpenRC und runit folgen mit passenden Gastprofilen.
- [ ] **Installationen.** Weitere geprüfte Distributionsprofile, eigene lokale Rootfs-Quellen und externer Speicherort für ein komplettes Abbild prüfen. Ein portables AntiGem-Archiv, ein Katalogeintrag und ein beliebiges Rootfs haben unterschiedliche Importregeln.
- [ ] **Startoptionen.** Umgebungsvariablen pro Gast, freiwilliger Gast-Autostart mit Reihenfolge für Router und Clients, temporäre Sitzung und eigenes Init prüfen. Keine automatisch übernommene Startanweisung aus einer fremden Sicherung.
- [ ] **Geräteabhängige Optionen.** CPU-Zeit und Prozessgrenzen auf passendem Kernel testen. Macvlan, Host-Netz, GPU, VirGL, PulseAudio, Anland und Gerätezugriff separat bewerten. Zusätzliche Privilegien, verschachtelte Sandboxes, SELinux und cgroup-Kompatibilität erfordern eine eigene Entscheidung zum Zugriff auf das Handy.

### Engine-Stand und Aktualisierung

**Schritt 3 hat auf Wunsch Vorrang.** Die Schritte 1c und 2 bleiben offen. Der [Vergleich](https://github.com/kriz84/Droidspaces-OSS/compare/863eed3ccdefc265566d8d11c3dcd48bad86b9d0...e7ccc295ac921849a316d877aafc070b511988ff) umfasst sieben Commits auf dem Zweig `dev` des Forks. Beide Engine-Stände melden 7.6.0. Deshalb identifiziert die Prüfsumme des gesamten Pakets die Installation.

1. Den statischen ARM64-Build auf `e7ccc295` umstellen. BusyBox bleibt bei `ce8fe28e`. Die neue Behandlung langer Mount-Zeilen, des systemd-Netzwerksockets und der IPv4-Weiterleitung prüfen. Bei einer Neuinstallation die Android-Zeitzone an das mitgelieferte Skript übergeben, vorhandene Gastzeitzonen und OpenWrt erhalten.
2. Beim Starten und Beenden eines Gasts die globalen Einstellungen für Energiesparen, Gerätekonfiguration und Prozessgrenzen unverändert lassen. Chroot, Termux, fremde Dienste und das Modul der separaten Droidspaces-App bleiben unabhängig.
3. Im gemeinsamen Verzeichnis der Container den Wechsel gegen Starts und Änderungen sperren. Nur vollständig geprüfte Pakete zulassen. Einen laufenden Gast zuerst im normalen Dialog beenden lassen. Im Direktmodus den Link atomar wechseln. Bei aktivem AntiGem-Dienst nach ausdrücklicher Bestätigung den Wechsel für den manuellen Neustart vormerken. Fremde, veränderte oder deaktivierte Module nicht überschreiben.
4. Eine vorgemerkte Änderung widerrufbar halten und das letzte Paket für eine Rückkehr aufbewahren. Boot-Dienst über Prozess, tatsächlich gestartete Datei und Engine-Antwort identifizieren. Das Startprotokoll vom Modul getrennt halten. Keine Gäste beim Booten starten.
5. Update, Abbruch, Rückkehr und Fehlerfälle in getrennten Testverzeichnissen prüfen. Die Abnahme nach einem echten Neustart erfolgt erst nach Absprache. Beim nächsten Routertest die Android-Netzkonfiguration vor und nach dem Test vergleichen.

**Ergebnis vom 25.12.2026.** Der [Gerätetest](antigem-teststand.md#engine-wechsel-auf-dem-s24-ultra) verwendet zwei separate Builds mit eigenem Socket und Testverzeichnis. Die Moduldateien des Telefons bleiben unverändert. Die Netzkorrektur kann bei unterbrochener Weiterleitung den globalen IPv4-Schalter kurz umschalten. Das gehört in einen geplanten Routertest.

### Was Punkt 5 bei Android-Dateien bedeutet

Du wählst auf Android eine ZIP-Datei auf einem USB-Stick aus und möchtest sie im DS-Ubuntu entpacken. Zuerst muss AntiGem prüfen, ob der angemeldete Benutzer im ausgewählten Gast die Datei lesen und am gewählten Ziel schreiben kann. Bei einer schreibgeschützten Freigabe kannst du die ZIP direkt lesen und beispielsweise ins Home des Gasts entpacken. Wenn nur Android die Datei über den Dateiauswahldialog öffnen kann, soll AntiGem anbieten, genau diese Datei in den Gast zu kopieren.

Die gleiche Zielprüfung ist für Android-Dienste und den Dateizugriff der IDE vorgesehen. Bei einem künftigen Wine-Gast sollen sich einzelne Dateien freigeben lassen, während der übrige Projektordner privat bleibt. Die bestehende Freigabe von `~/projects` bleibt unverändert. Diese Funktionen gehören zu Arbeitspaket 5 und sind noch offen.

### Speicherwechsel in Schritt 8

[Bedienung und Platzbedarf](antigem-container-und-pakete.md#gastspeicher-ändern) · [Teststand](antigem-teststand.md#speicherwechsel-und-dev-apk)

1. Im Speichermenü eines gestoppten Gasts ein neues ext4-Limit von 4 bis 512 GiB oder ein Verzeichnis wählen. Ziel und Gastname müssen bestätigt werden.
2. Unter der Gastsperre Revision, Mounts, Dateisystem und Platzreserve prüfen. Das bisherige Rootfs bleibt während der Arbeit erhalten. Der Wechsel teilt sich den Rückkehrplatz mit dem Wechsel des Containertyps.
3. Dateien und Rechte ohne laufenden Gast in einen privaten Bereich kopieren. Keine Android- oder Projektordner einhängen. Das Ziel neu lesen und vor dem Tausch mit der Quelle vergleichen. Nur den Speicherpfad in der Konfiguration ändern.
4. Beide Verzeichnisse atomar tauschen. Die bisherige Installation samt lokaler Abbildsicherung für eine bestätigte Rückkehr behalten. Unterbrochene Kopien separat erkennen und verwerfen können.
5. Mit getrennten Testgästen Vergrößern, Verkleinern, beide Speicherrichtungen, Ablehnung ungültiger Ziele, Rückkehr und Aufräumen erproben. Anschließend die vollständige Dev-APK erstellen und prüfen.

### Portable Sicherung in Schritt 8

**Umgesetzt auf `main-dev`.** [Bedienung](antigem-container-und-pakete.md#portable-droidspaces-sicherung) · [Teststand](antigem-teststand.md#portable-droidspaces-sicherung) · [TAR-Format und Prüfung](../agy_ide_bridge/cmd/guestctl/archive.go) · [Privater Mount und Veröffentlichung](../agy_ide_bridge/cmd/guestctl/portable.go) · [Kompression](../app/src/main/java/ai/antigem/data/local/droidspaces/GuestArchive.kt)

1. **Bestehende Wege beibehalten.** Im Chroot steuert `ChrootManager` Start, Stopp, Ausführung und Sicherung über `chrootctl.sh`. Das Chroot liefert den Projektpfad. Die lokale Abbildkopie in `guestctl/image.go` bleibt für die Rückkehr auf demselben Gerät erhalten.
2. **Export.** In den Containeroptionen eines gestoppten Gasts eine Datei über den Android-Dateidialog anlegen. Gzip und XZ mit einstellbarer Kompression wie bei Linux anbieten. Den Speicherbedarf von XZ vorab anzeigen. `guestctl` prüft Sperre, PID, Revision und Mounts und liest das Rootfs in einem privaten Mount-Namespace. Geräteordner, laufzeitabhängige Inhalte und Freigaben auslassen.
3. **Transport.** Ein versioniertes TAR mit Profil, Verzeichnissen, Dateien, Links, Rechten und Prüfsumme über die Prozess-Pipes übertragen. Kompression und Zugriff auf die Dokumente liegen im App-Prozess. Keine temporäre unkomprimierte Archivkopie anlegen. Archive können Zugangsdaten enthalten.
4. **Import.** In der Containerliste ein eigenes AntiGem-Droidspaces-Archiv auswählen, Profil vorab anzeigen und neuen Namen sowie Abbildgröße bestätigen. Im neuen ext4-Abbild die Daten ohne Ausführen von Gastprogrammen wiederherstellen. Pfade, Eigentümer, Speicher, Inhalt und Abschluss prüfen. Die vorhandene Veröffentlichung unter Sperre darf kein Ziel ersetzen. Der neue Gast bleibt gestoppt und unprivilegiert. Aktuellen Projektordner nur für Entwicklungsgäste einbinden. Gerätebezogene Konfiguration, fremde Mounts und Ports bleiben draußen.
5. **Abnahme.** Beide Kompressionsformate, ungültige Archive, Abbruch, Namenskonflikte, Links, Benutzerrechte und ausgeschlossene Ordner prüfen. Wiederhergestellte Gäste nur mit isolierten Testdaten testen. Den Speicherwechsel und die Archivfunktion auch in Kombination prüfen.

### Gateway mit OpenWrt in Schritt 8

**Auf `main-dev` umgesetzt.** [Bedienung](antigem-container-und-pakete.md#openwrt-als-gateway) · [Gerätetest](antigem-teststand.md#openwrt-als-gateway) · [Prüfung der Router und Clients](../agy_ide_bridge/cmd/guestctl/gateway.go) · [Assistent](../app/src/main/java/ai/antigem/ui/components/GuestSetupWizard.kt) · [Gastprofil](../app/src/main/java/ai/antigem/data/local/droidspaces/RootfsCatalog.kt)

Die eingebettete Engine 7.6.0 sucht beim Stopp die Brücke in der gespeicherten Zuordnung der Clients. Der Helfer schützt deshalb die letzte Zuordnung, solange die Brücke existiert. Speichern und Zurückwechseln zum früheren Containertyp verwenden dieselbe Prüfung. Die Prüfung läuft unter der Sperre für den Containerbestand.

Der Router ist ein eigener, unprivilegierter Gast. Sein WAN verwendet das bestehende NAT von AntiGem. Nur ausdrücklich zugewiesene Gäste beziehen ihre Verbindung vom Router. Android, Termux, das Ubuntu-Chroot, die aktive IDE und bereits laufende Sitzungen behalten ihre Ziele. ChrootManager und ChrootSetup bleiben für Mounts und Befehle im Chroot zuständig.

1. Das [ARM64-Routerabbild von Droidspaces](https://github.com/Droidspaces/Droidspaces-rootfs-builder) im Katalog erkennen, Download und Profil im Installer gegenprüfen. Die vorhandene Extraktionsumgebung, procd-Anpassungen, UID-Verschiebung und atomare Veröffentlichung wiederverwenden. Der Router erhält weder Projektordner noch Android-Freigaben.
2. Im Root-Helfer den Profiltyp und die Zuordnung zwischen Router und Clients validieren. Jeder Router erhält ein separates LAN. Nur ein OpenWrt-Gast mit NAT ist als Ziel zulässig. Keine freie Wahl einer Android-Schnittstelle. Vor dem Start den Router und vor seinem Stopp laufende Clients unter der gemeinsamen Sperre prüfen.
3. Im Assistenten und im Editor die Routerwahl anbieten und die Startreihenfolge anzeigen. Die Routerverwaltung erhält eine eigene lokale Konsole, Ressourcen und Sicherungen. IDE, Agenten, sudo und Android-Pakete bleiben bei den Entwicklergästen.
4. Fehlerfälle, Wiederherstellung und Wechsel zu NAT automatisiert testen. Auf dem Gerät mit separaten Testgästen DHCP, DNS, Verbindung, Stoppfolge und Abbau prüfen. Ubuntu und Debian zuerst gemeinsam und danach an getrennten Routern betreiben. Anschließend die Testgäste entfernen. Die bestehende Android-Verbindung und vorhandene Gäste bleiben unverändert.

**Adressanzeige für mehrere Router.** Bei der manuellen Aktualisierung der Containeroptionen liest `GuestVitals` im bereits geprüften Gast die Adressen von WAN (`eth0`) und LAN (`eth1`) getrennt aus. Die Interface-Namen sind fest. Die Reihenfolge der Sammelanzeige der Engine ist dafür unerheblich. Bei Gateway-Clients ermittelt das normale Gastkonto die IPv4-Standardroute von `eth0`. Fehlende Adressen erscheinen als Strich. Die Zuordnung laufender Gäste sagt nichts über die Internetverbindung aus. Die Abfrage nutzt die vorhandene Sitzung und ändert die Routerkonfiguration nicht.

### NAT-Verbindung pro Gast

**Auf `standalone-dev` umgesetzt.** [Bedienung mit Beispielen](antigem-container-und-pakete.md#internetverbindung-auswählen) · [gemeinsamer Dialog](../app/src/main/java/ai/antigem/ui/components/GuestUplinkOptions.kt) · [Namensprüfung und Muster](../app/src/main/java/ai/antigem/data/local/droidspaces/GuestUplinks.kt) · [Android-Routen und Startprüfung](../agy_ide_bridge/cmd/guestctl/uplinks.go).

1. Im Assistenten und im Editor liegt die Auswahl unter **NAT und Ports**. Erst beim Öffnen oder Aktualisieren der Auswahl liest der Helfer die Standardrouten des Android-Hosts für IPv4 und IPv6. Er liefert nur Schnittstellennamen und Adressfamilien. Bei fehlender Verbindung oder einer unvollständigen Abfrage bleiben die manuelle Eingabe und der bisherige Entwurf nutzbar.
2. Die geordnete Liste `upstream_interfaces` bleibt beim Wechsel des Containertyps erhalten. Bei der Rückkehr zur vorherigen Kopie gilt deren Auswahl. Die App sendet zum Zurücksetzen eine ausdrückliche leere Liste. Im Gastprofil entfällt dann die Konfigurationszeile. Ein fehlendes Feld darf eine bestehende Auswahl nicht versehentlich löschen. Für externe Sonderformate sperrt der Helfer die Netzwerkbearbeitung. Unbekannte Einträge bleiben bei Änderungen anderer Felder erhalten.
3. Der eingebettete [Uplink-Code](https://github.com/kriz84/Droidspaces-OSS/blob/863eed3ccdefc265566d8d11c3dcd48bad86b9d0/src/net/route/uplink.c) versucht zuerst IPv4, bei aktivem IPv6-NAT anschließend IPv6. Bei einer manuellen Auswahl versucht er nur die gewählten Namen oder Muster. Bei leerer Liste übernimmt die Engine die Auswahl. Welches Gerät für einen Gast tatsächlich Daten überträgt, wird in `--json info` nicht gemeldet.
4. Die [Android-Routingregeln](https://github.com/kriz84/Droidspaces-OSS/blob/863eed3ccdefc265566d8d11c3dcd48bad86b9d0/src/net/route/policy.c) gelten für die gemeinsamen NAT-Präfixe. In AntiGem ist das bei IPv4 `172.29.0.0/16`. Der Helfer liest beim Start unter der Sperre die laufenden Gäste und vergleicht die Reihenfolge. Unvereinbare Listen liefern Status 58, auch bei Automatik neben einer festen Liste. Die Prüfung umfasst die von AntiGem gestarteten, verwalteten Gäste. Unterschiedliche Listen bei gleichzeitigem Betrieb erfordern getrennte Regeln in der Engine.
5. Zwei getrennte Testgäste auf dem S24 Ultra. Ein fehlender erster Eintrag mit `wlan?` an zweiter Stelle ergab `lookup wlan0`. Bei ausschließlich fehlendem Eintrag entfiel die Ausgangsregel. Die Rückkehr zur Automatik, Typwechsel und Rückkehr zur Kopie wurden geprüft. Für den zweiten gestoppten Gast wurde die Startprüfung mit verschiedenen Listen ausgeführt. Die persönlichen Funkverbindungen blieben unverändert. Ein Wechsel bei laufendem Gast durch realen Verbindungsabbruch und eine IPv6-Verbindung über Mobilfunk sind noch offen.

### Ressourcen eines Gasts

**Auf `standalone-dev` umgesetzt.** [Bedienung](antigem-container-und-pakete.md#ressourcengrenzen) · [gemeinsame Felder](../app/src/main/java/ai/antigem/ui/components/GuestResourceFields.kt) · [Eingabeprüfung](../app/src/main/java/ai/antigem/data/local/droidspaces/GuestResources.kt) · [Geräteprüfung und Konfiguration](../agy_ide_bridge/cmd/guestctl/resources.go).

| Schritt | Verhalten |
|---|---|
| Auswahl | Der Installer und die Containeroptionen teilen sich Eingabefelder und Prüfung. Die Übersichten zeigen die gewählten Grenzen. Bestehende Gäste ändern sich ausschließlich beim Speichern im gestoppten Zustand. |
| Gerät | Der Helfer ermittelt aktive Kernnummern und die verfügbaren Maximaltakte aus sysfs. Die Engine liefert die unterstützten Controller. Der Helfer prüft neue Angaben beim Speichern erneut. Für die CPU-Zeit gelten Schritte von einem halben Kern und eine Periode von 100 ms. Der Prozessgrenzwert zählt auch Threads. |
| Speichern | `cpuset_cpus` enthält eine kompakte Kernliste. Eine leere Auswahl hebt die Bindung auf. `allow_swap` gilt bei gesetztem RAM-Limit. Beim Entfernen des RAM-Limits entfällt die Wahl für Swap. Externe Sonderwerte bleiben beim Bearbeiten anderer Felder erhalten und sperren inkompatible Typwechsel. |
| Prüfen | `GuestVitals` vergleicht gemeldete Werte aus `--json info` mit den gespeicherten Werten. Unbekannte Werte gelten nicht als Widerspruch. Bei Gasttypwechsel, Rückkehr zur Kopie und Zurücksetzen wurden die erlaubten Kerne und Speichergrenzen im Testgast geprüft. Die globalen Android-Einstellungen bleiben unverändert. |
| Offener Gerätetest | Das S24 Ultra unterstützt die Kernauswahl und Swap mit RAM-Grenze. Für CPU-Zeit und Prozesslimit fehlen die Controller. Beide Fälle mit einem weiteren Kernel einschließlich erneuter Abfrage nach dem Start prüfen. |

### Installationsassistent

**Auf `standalone-dev` für Ubuntu und Debian umgesetzt.** [Bedienung](antigem-container-und-pakete.md#einen-weiteren-gast-erstellen) · [Oberfläche](../app/src/main/java/ai/antigem/ui/components/GuestSetupWizard.kt) · [Eingabeprüfung](../app/src/main/java/ai/antigem/data/local/droidspaces/GuestSetup.kt) · [Einrichtung abschließen](../agy_ide_bridge/cmd/guestctl/install.go).

Der Assistent verarbeitet den gewählten Katalogeintrag und übergibt die bestätigten Einstellungen an den Installer des Gastprofils. Vor der Installation werden Kernel, Projektquelle und belegte Namen erneut geprüft. Im privaten Arbeitsverzeichnis prüft `guestctl` dieselben Einstellungen wie beim Bearbeiten. Es prüft Adress- und Portkonflikte unter derselben Sperre wie der Editor und veröffentlicht den Gast in einem Schritt ohne Überschreiben. Fehler vor der Veröffentlichung führen zur Bereinigung des Arbeitsverzeichnisses.

Die fünf Bilder `DS_Container_erstellen_1.jpg` bis `DS_Container_erstellen_5.jpg` vom 20.12.2026 zeigen die Schritte **nach der Auswahl des Archivs**. Der vorhandene AntiGem-Katalog bleibt der Einstieg. Auf jeder Seite bleibt die Schaltfläche für den nächsten Schritt am unteren Rand erreichbar, auch bei geöffneter Tastatur. Zurück erhält die Eingaben. Schließen auf der ersten Seite führt zur bisherigen Katalogsuche zurück. [Referenz für die Navigation](https://github.com/kriz84/Droidspaces-OSS/blob/e7ccc295ac921849a316d877aafc070b511988ff/Android/app/src/main/java/com/droidspaces/app/ui/navigation/DroidspacesNavigation.kt).

| Ansicht | Aufgaben |
|---|---|
| 1 · [Container-Einrichtung](https://github.com/kriz84/Droidspaces-OSS/blob/e7ccc295ac921849a316d877aafc070b511988ff/Android/app/src/main/java/com/droidspaces/app/ui/screen/ContainerNameScreen.kt) | Quelle und System anzeigen, freien Namen vorschlagen und doppelte Namen ablehnen. Ein leerer Hostname übernimmt den jeweils aktuellen Containernamen. Einen selbst eingegebenen Hostnamen bei späteren Namensänderungen beibehalten. |
| 2 · [Containertyp](https://github.com/kriz84/Droidspaces-OSS/blob/e7ccc295ac921849a316d877aafc070b511988ff/Android/app/src/main/java/com/droidspaces/app/ui/screen/ContainerTypeScreen.kt) | Zwei antippbare Zeilen für unprivilegiert und privilegiert. Zur Auswahl passende Vorteile und Einschränkungen für Root, Freigaben und Gerätezugriff erklären. AntiGem startet mit der vereinbarten unprivilegierten Auswahl und NAT. Fehlende Voraussetzungen erklären und nie stillschweigend höhere Rechte vergeben. |
| 3 · Konfiguration | Netzwerk, Integration und Hardware, Ressourcen, Sicherheit und Systemstart sowie erweiterte Optionen gruppieren. Dieselben Regeln wie beim Bearbeiten eines Gasts verwenden. Einschränkungen von Kernel, Gastprofil oder AntiGem direkt am betroffenen Punkt erklären. |
| 4 · Speicher | Installationsort, Dateisystem und freien Speicher zeigen. Zwischen einem Verzeichnis und einem wachsenden ext4-Abbild mit einstellbarer Obergrenze wählen. Den Platzbedarf beim Anlegen von der maximalen Größe unterscheiden. Externe Installationsorte getrennt von Ordnerfreigaben prüfen. |
| 5 · Installationsübersicht | Archiv, Name, wirksamen Hostnamen, Typ, Netzwerk, Speicher, Zielpfad und geänderte Optionen zusammenfassen. Schreibbare Projektfreigabe und erreichbare Dienste sichtbar machen. Erst auf „Container installieren“ die Auswahl erneut prüfen, das Archiv herunterladen, seine Prüfsumme abgleichen und den Gast einrichten. |

**Prüfung des Ablaufs.** Einen Namen ändern, mit leerem und mit eigenem Hostnamen bis zur Übersicht gehen und zurückblättern. Nach einem Typwechsel alle abhängigen Einstellungen erneut prüfen. Abbruch darf weder eine Installation auslösen noch bestehende Container verändern. Bei einer eigenen Quelle bleibt die Vertrauensbestätigung verpflichtend.

**Verbleibende Unterschiede zur Vorlage.** Die Installation nutzt den internen Speicher. Für externe Systemverzeichnisse erst Dateisystem, Geräteverfügbarkeit beim Start, UID-Zuordnung, Mount-Lebensdauer und die Sicherung prüfen. Eigene Init-Programme, Boot-Optionen und GPU-Zugriff bleiben separate Aufgaben.

### Detailansichten des Assistenten

Die vier Ergänzungen vom 20.12.2026 betreffen Schritt 3 nach der Auswahl einer Distribution. Sie gelten für den gemeinsamen Assistenten und die spätere Bearbeitung. Die Bilder bleiben lokal. Die folgenden Verweise zeigen den zugehörigen Quellstand des Droidspaces-Entwicklungszweigs.

| Ansicht der Vorlage | Heute in AntiGem | Nächste Umsetzung und Abnahme |
|---|---|---|
| [Bind-Mount hinzufügen](https://github.com/kriz84/Droidspaces-OSS/blob/e7ccc295ac921849a316d877aafc070b511988ff/Android/app/src/main/java/com/droidspaces/app/ui/component/BindMountsPage.kt) | Schreibbare Projekte, schreibgeschützte Vorgaben und eigene lokale Ordner mit Gastziel, Schreibschutz, optionaler Besitzer-UID und Zugriffskontrolle. | Die Ordnerauswahl auf einer echten Speicherkarte prüfen. Für eine fehlende Quelle wurden die Startsperre und das Entfernen des Eintrags am Gerät getestet. |
| [NAT und Upstream-Schnittstellen](https://github.com/kriz84/Droidspaces-OSS/blob/e7ccc295ac921849a316d877aafc070b511988ff/Android/app/src/main/java/com/droidspaces/app/ui/component/NetworkSheets.kt) | [Automatik und Liste](#nat-verbindung-pro-gast) mit Priorität, Namen, Mustern und aktualisierbaren Android-Routen. Die Gastadresse folgt weiterhin `172.29.x.y`. | Echten WLAN-Wechsel mit einem einzelnen laufenden Gast und IPv6-Mobilfunk mit Zustimmung testen. Mehrere gleichzeitig aktive NAT-Gäste verwenden dieselbe Reihenfolge. |
| [NAT und Portweiterleitung](https://github.com/kriz84/Droidspaces-OSS/blob/e7ccc295ac921849a316d877aafc070b511988ff/Android/app/src/main/java/com/droidspaces/app/ui/component/NetworkSheets.kt) | [Einzelports und Bereiche](#portbereiche-und-ipv6-in-schritt-8) mit automatischem oder verschobenem Ziel, TCP und UDP über IPv4 und IPv6. | Eintrag pro Port für eine eindeutige Paarung. Externen Zugriff aus dem LAN und erneuten Start nach einem Kernelwechsel prüfen. |
| [Gateway und LAN](https://github.com/kriz84/Droidspaces-OSS/blob/e7ccc295ac921849a316d877aafc070b511988ff/Android/app/src/main/java/com/droidspaces/app/ui/component/NetworkModePage.kt) | [OpenWrt als Gateway](#gateway-mit-openwrt-in-schritt-8) mit festem LAN über `eth1` und automatisch erzeugter privater Brücke. Verbindungsprüfung, Stoppfolge und Schutz der letzten Zuordnung. | Mehrere LANs und Clients prüfen. Alternative Schnittstellen, LAN-Namen und manuelle Brücken bleiben offen. |

**Eigene Ordner seit 21.12.2026** · [Anleitung](antigem-container-und-pakete.md#eigene-bind-mounts) · [Editor](../app/src/main/java/ai/antigem/ui/components/GuestMounts.kt) · [Modell](../app/src/main/java/ai/antigem/data/local/droidspaces/GuestMount.kt) · [Helfer](../agy_ide_bridge/cmd/guestctl/mounts.go)

1. Assistent und Editor verwenden die Android-Ordnerwahl, `StoragePaths` und denselben Entwurf. Überschneidungen mit Vorgaben werden angekündigt. Neue Schreibrechte erfordern eine Bestätigung mit dem Gastnamen.
2. Der Helfer akzeptiert strukturierte Eingaben und prüft das Verzeichnis vor Veröffentlichung, beim Speichern und vor dem Start unter Sperre. Entfernte Quellen bleiben im Editor sichtbar. Die Engine sortiert die Einträge selbst und lässt beim Schreiben `:rw` sowie den Wert 0 in `:owner=0` weg. Beide Darstellungen lassen sich lesen.
3. Das Gastkonto prüft die tatsächliche Einbindung über das Ziel in `/proc/self/mountinfo`, berücksichtigt Leerzeichen und meldet die sichtbare Besitzer-UID. Auf dem Testgerät hat FUSE die Besitzerzuordnung abgelehnt. Die tatsächlichen Lese- und Schreibversuche als regulärer Benutzer waren entsprechend der gewählten Freigabe erfolgreich oder gesperrt.
4. Eine privilegierte Kopie verliert die Zuordnung für den Benutzernamensraum. Die vorherige Kopie bewahrt die Zuordnung. Der Bestätigungsdialog zeigt die betroffenen Schreibfreigaben. Der Ablauf wurde mit einem separaten Gast einschließlich Rückkehr und Aufräumen geprüft.

Für das OpenWrt-Beispiel auf den Installationsbildern nutzt die App jetzt ein eigenes Profil mit procd, ash und opkg. Die [lokale Routerkonsole](antigem-container-und-pakete.md#openwrt-als-gateway) ist vom Arbeitsbereich getrennt.

Die folgenden Abschnitte halten die bisherigen Entscheidungen und die Prüfungen pro Schritt fest. Der Vergleich unterscheidet die [Droidspaces-Konfiguration](https://github.com/kriz84/Droidspaces-OSS/blob/e7ccc295ac921849a316d877aafc070b511988ff/Android/app/src/main/java/com/droidspaces/app/ui/component/ContainerConfigForm.kt), die [Verwaltung eines vorhandenen Containers](https://github.com/kriz84/Droidspaces-OSS/blob/e7ccc295ac921849a316d877aafc070b511988ff/Documentation/resources/gallery/03-container-menu.png) und AntiGems eigene Chroot-Verwaltung. Die lokale Sicherung eines gestoppten Abbilds ersetzt weder einen portablen Export noch ein separates Backup des gemeinsamen Projektordners.

## Gemeinsame Verwaltung aus dem Terminal

**Umgesetzt auf `standalone-dev` am 17.12.2026.** [Bedienung und Bedeutung von „Use this“](antigem-container-und-pakete.md#use-this-und-manage-workspace-verstehen) · [gemeinsamer Dialog](../app/src/main/java/ai/antigem/ui/settings/WorkspaceManagerDialog.kt) · [Prüfung der Auswahl](../app/src/main/java/ai/antigem/data/local/WorkspaceSelection.kt) · [Teststand](antigem-teststand.md).

1. **Zuständigkeiten.** Das Sitzungsmenü öffnet einzelne Fenster. „Arbeitsumgebung verwalten“ soll dagegen die lokalen Installationen und die Container gemeinsam zeigen. Die vorhandenen Karten, der Chroot-Manager, der Installationsdialog und die Gastverwaltung bleiben die Stellen für Details, Sicherung und Pakete. Beim Anzeigen nur den Bestand abfragen. Die Chroot-Liste bleibt auch bei einem Engine-Fehler benutzbar.
2. **Lokaler Standard und aktive Arbeitsumgebung.** Die registrierten Chroots über ihren Pfad unterscheiden. Für den Gast den Namen und die Prozesskennung prüfen. Beim Trennen den bestehenden Dialog für offene Änderungen nutzen. Das Gastkonto, der lokale Standard und der Zustand „läuft“ haben unterschiedliche Bedeutungen.
3. **Wechsel.** Im Terminal neue oder gefundene Systeme zunächst registrieren. Die eigentliche Wahl eines anderen lokalen Standards braucht eine Bestätigung mit Pfad, Konto, Projektfreigabe und Folgen für laufende Sitzungen. Bei aktiver Gast- oder Remote-Verbindung keine lokale Umschaltung im Hintergrund. Vor dem Wechsel das Ziel erneut prüfen. Eine alte lokale Bridge kann dieselben Ports belegen. Ausschließlich nach bestätigtem Wechsel die bisherige Chroot-Bridge beenden und AntiGem mit der neuen Auswahl wieder öffnen.
4. **Prüfung.** Mehrere Installationen, gleiche Namen, Gastverbindung, veraltete Ziele und Abbruch mit Beispieldaten testen. Den produktiven Workspace, laufende Bridges und den Projektordner des Benutzers beim Test unverändert lassen. Anschließend wieder Schritt 6 verfolgen.

## Sitzungsmenü und nächster Ausbau

**Umgesetzt auf `standalone-dev` am 17.12.2026.** Die Punkte 1 bis 3 sind im [Sitzungsmenü](antigem-container-und-pakete.md#ein-fenster-im-anderen-ubuntu-öffnen) enthalten. Beide Einstiege verwenden [dieselbe Ansicht](../app/src/main/java/ai/antigem/ui/components/SessionDestinations.kt) und [dieselbe Zielauswahl](../app/src/main/java/ai/antigem/data/local/SessionTargets.kt). Die [Prüfergebnisse](antigem-teststand.md) unterscheiden Tests mit Beispielzielen von echten Shell-Starts auf dem Gerät.

1. **Ein einzelnes Fenster auswählen.** Das Menü neben dem Blitz und die Seitenleiste bieten dieselben Ziele an. Das aktuelle Arbeitsziel ist markiert. Der Benutzer kann ein neues Fenster im AntiGem-Chroot, im Gast oder im eingerichteten Termux öffnen. Ein eingerichteter SSH-Zugang bleibt erreichbar. Die Liste verwendet bekannte Ziele und benötigt beim Öffnen keinen Root-Aufruf.
2. **Start und Zuordnung.** Die gewählte Installation und das Konto an die neue PTY binden. Bestehende Tabs, die IDE, Run, Dateien, Chats und die Voreinstellungen bleiben beim Öffnen eines Tabs unverändert. Schnellbefehle müssen die Kennung des aufrufenden Fensters verwenden. Ein verschwundenes Ziel darf keinen Start in einem anderen System auslösen.
3. **Arbeitsumgebung verwalten.** Aus dem Terminal die Containerverwaltung öffnen. Die aktive Verbindung dort trennen oder erneut herstellen können. Beim Trennen aus jedem Einstieg vor ungespeicherten IDE-Änderungen warnen.
4. **Prüfung und Auslieferung.** Beide Richtungen zwischen Gast und Chroot, Termux, SSH, veraltete Ziele und die Zuordnung der Schnellbefehle prüfen. Englische und deutsche Texte, APK, Signatur und Sicherung kontrollieren. Die laufende App bleibt beim Test unangetastet.
5. **Weitere Reihenfolge.** Nach der Sitzungswahl folgen die Gastinstallation der Build-Tools in Schritt 6, der separate Dienst für den grafischen Agenten-Chat und die übrigen Verwaltungsoptionen. Ein in einem Chroot-Tab gestarteter Codex-Prozess arbeitet bis zum Beenden dort, auch bei aktivem Gast-Workspace.

## Gemeinsame Arbeitsumgebung nach der Gast-IDE

1. **Auswahl und Lebensdauer.** Die geprüfte Sitzung aus Schritt 5 ist das gemeinsame Ziel für die Arbeitsansichten. Ein Klick in der Gastverwaltung aktiviert sie. Anzeige mit Benutzer und Name, expliziter Rückwechsel, bei Verbindungsverlust keine Ausweichbefehle. Die Wahl gilt für diesen App-Prozess. Bereits geöffnete Shells, laufende Chats und explizite Systemaufträge bleiben ihrem Ursprungsziel zugeordnet.
2. **Dateien.** Den vorhandenen Dateimanager an dieselben Datei-, Projekt- und Editor-Clients binden. Merkliste, Verlauf, Dateiauswahl und Zwischenablage je Gast trennen. Die Freigabe des gesamten `~/projects` ist weiterhin schreibbar. Auch Änderungen im gemeinsamen `.git` sind von beiden Systemen aus sichtbar.
3. **Run und Builds.** Profile und Projektmerkmale im gewählten System lesen. Vorschläge, Arbeitsordner, Prüfdialog und Wiederholung müssen dasselbe Ziel verwenden. Gastaufträge über die private Verbindung vorbereiten und mit normaler UID, geprüfter PID und Freigabe in einer eigenen PTY starten. Kein Befehlstext und keine Variablenwerte in Android-Root-Argumenten. Das Chroot behält seinen eigenen SDK-Installer.
4. **Terminal und Agenten.** Das normale Plus folgt der Auswahl. Agentenzugriffe getrennt freigeben. Vorhandene Chats, Anmeldedaten, SSH-Schlüssel, Agenten-Hub und MCP-Server werden durch einen Wechsel nicht übertragen.
5. **Prüfung.** Gleichnamige Pfade, Dateiaustausch, Profilkonflikte, Abbruch, Neuverbindung, Rückwechsel und CLI-Exitcodes prüfen. Für schreibende Gerätetests ausschließlich einen separaten Ubuntu-Gast mit eigener Projektfreigabe verwenden und anschließend entfernen. ARM64-APK, Übersetzungen, Sicherung und Wiederherstellung kontrollieren. Weitere Änderungen auf `standalone-dev`.

## Vorgehen für die dauerhafte IDE-Verbindung und den Zweigwechsel

1. **Transport** · Die vorhandenen Datei-, Such- und Git-Routen in der Go-Bridge gemeinsam registrieren. Die Gastvariante nutzt HTTP/2 direkt über Ein- und Ausgabe von `droidspaces --stdin run` als normales Gastkonto. Keine TCP-Freigabe, keine Übernahme von SSH- oder MCP-Schlüsseln und kein Start des Hubs. Pro Verbindung einen neuen Schlüssel im privaten Datenstrom übermitteln.
2. **Zuordnung** · Vor dem Start Engine, Projektfreigabe, Konto und PID vergleichen. Die zur App gehörige Linux-Binary im Gast prüfen. Vor Freigabe der Oberfläche Version, UID, Arbeitsverzeichnis und eine zufällige Anfragekennung über die authentifizierte Verbindung prüfen. Nur die geprüfte Verbindung für die zugehörigen Clients zulassen.
3. **IDE** · Den vorhandenen Editor, Projektbaum, die Suche und die Git-Ansicht an die jeweilige Sitzung binden. Die Gastansicht hält eigene Tabs und Projekte. Keine Agenten-, Build- oder Dateiaufträge in der bisherigen Umgebung auslösen. Abbruch sichtbar machen, offene Änderungen beim Wiederverbinden erhalten und den Wechsel zurück bewusst auslösen.
4. **Prüfung** · Parallele Lesevorgänge, Bearbeiten und Speichern, Konflikte, Git-Status, falsche Zugangsdaten, Abbruch, Neuverbindung und Rückwechsel prüfen. Erst nach der IDE folgen die globale Umschaltung und die getrennten Berechtigungen für Agenten, Hub und Android-Dienste.
5. **Veröffentlichung** · Engine-Build, Sprachstand und Sicherung an die aktiven Zweige anpassen. Nur vollständig enthaltene Stände per Fast-forward nach `standalone` und `standalone-dev` übernehmen, beide Server prüfen, dann den abgesicherten App-Zweig `antigem-canary` entfernen. Die v3-Alpha und die Sprachzweige bleiben eigenständig.

## Stand der Gast-IDE

Das [Verbinden und Trennen](antigem-container-und-pakete.md#die-ide-mit-einem-gast-verbinden) ist pro laufendem AntiGem-Gast verfügbar. Die Einrichtung prüft die Freigabe, die Container-PID, das normale Gastkonto und systemd. Das Verbindungsziel bleibt für die ganze Lebensdauer der Sitzung fest. Das eigene Sprach-Repository behält seinen Zweig `antigem-canary`.

| Baustein | Zuständigkeit |
| --- | --- |
| [Go-Bridge](../agy_ide_bridge/main.go) | `--guest-ide` registriert die gemeinsamen IDE-Routen und prüft das Sitzungstoken. Die Verbindung endet mit dem Datenstrom. |
| [GuestBridge](../app/src/main/java/ai/antigem/data/local/droidspaces/GuestBridge.kt) und [GuestPipe](../app/src/main/java/ai/antigem/data/local/droidspaces/GuestPipe.kt) | Geprüfte Linux-Binary übertragen, UID und Version abgleichen, HTTP/2 über die Prozessleitungen führen und fremde Ziele ablehnen. |
| [GuestIde](../app/src/main/java/ai/antigem/data/local/droidspaces/GuestIde.kt) und [IdeWorkspace](../app/src/main/java/ai/antigem/data/daemon/IdeDaemonManager.kt) | Genau eine Gastverbindung, eigene Projektliste und Tabs. Eine neue Verbindung zum selben Prozessziel ersetzt den geschlossenen Kanal. |
| [IDE-Oberfläche](../app/src/main/java/ai/antigem/ui/ide/GuestIdeUi.kt) | Ziel und Verbindungsstatus anzeigen, Gastverzeichnisse öffnen und das Verwerfen ungespeicherter Änderungen bestätigen lassen. |

**Umgesetzt auf `standalone-dev`.** [Dateien, Run, neue Terminals und CLI-Agenten](antigem-container-und-pakete.md#die-gemeinsame-arbeitsumgebung-testen) folgen der ausdrücklich gewählten Gastverbindung. `WorkspaceSurface` trennt die Ansichten. `GuestRun` bereitet ein auf 256 KiB begrenztes Skript über die authentifizierte Verbindung vor. Das Gastkonto prüft die SHA-256-Summe vor Ausführung. Die Shell entfernt das Skript beim Start. Unbenutzte Dateien verfallen nach einer Minute oder beim Schließen der Bridge. Die Wiederholung prüft die ursprüngliche Sitzung.

**Schritt 6** hat jetzt eine [eigene Gastverwaltung für Build-Werkzeuge](antigem-container-und-pakete.md#build-werkzeuge). Der vollständige Test an einem Android-Projekt steht aus. Für eigene Gast-Chats bleiben Berechtigungen und Lebenszyklus des Agenten-Diensts getrennt zu planen. Hub, App-Anmeldung und bestehende Chats bleiben beim bisherigen System.

## Voriger Stand der Canary-Version Containers

- **Schritte 1 bis 4** · Eigener Daemon und zwei parallele Ubuntu-Gäste auf dem Gerät bestätigt. [Kataloge und Gastverwaltung](antigem-container-und-pakete.md) sind eingebaut. Die [beiden Boot-Module](antigem-droidspaces.md#optionaler-root-dienst) wurden nur verglichen. Die globale Umschaltung und ein Boot-Test ohne das Originalmodul bleiben offen.
- **Schritt 5** · Die Linux-Bridge hat im zweiten Gast als normaler Benutzer über eine private Standardeingabe geantwortet. Nächster Schritt ist der authentifizierte Dauerbetrieb samt Wiederverbindung und Rückkanälen vor der gemeinsamen Aktivierung.
- **Schritt 6** · Linux-Pakete, Entwicklung, Android und Docker sind in der Verwaltung je Installation gruppiert. Gast-APT mit Passwort wurde auf dem Gerät getestet. SDK, NDK, Flutter und React Native folgen im Gast nach der Verbindung aus Schritt 5.
- **Schritte 7 bis 9** · Weitere Freigaben, Datensicherung, Netzwerk, Ressourcen und Desktop pro Gast bleiben eigene Arbeitsschritte. Bestehende Chroot-Aktionen weiter an ihre Installation binden.

## Reihenfolge nach 2.0.9 Final

Die Containerkarte ist auf dem Gerät bestätigt. Das Abschlussziel bleibt eine gemeinsame aktive Umgebung für Terminal, IDE, Dateien, Agenten und Builds. Eine manuelle Diagnose und die Auswahl im Installationsdialog dürfen dieses Ziel nie ändern.

1. **Schritte 2 und 5 zuerst absichern.** Ein Ziel besteht aus Containername, aktueller PID und Gastkonto. Bei einer erneuten Auswahl Identität und Arbeitsbereich prüfen. Die Linux-Bridge der APK als normaler Benutzer über `--stdin run` im ausgewählten Gast prüfen. Der erste Test muss ohne Listener, Schlüsselübernahme oder Änderung der laufenden IDE funktionieren. Vor der globalen Umschaltung bleiben authentifizierte Dauerverbindung, Rückkanäle und Wiederanlauf zu testen.
2. **Schritte 3 und 4 auf mehrere Installationen erweitern.** Den [offiziellen Katalog](https://raw.githubusercontent.com/Droidspaces/Droidspaces-rootfs-builder/refs/heads/main/rootfs.json), den [Linux-Containers-Spiegel](https://raw.githubusercontent.com/Droidspaces/linuxcontainers-mirror/refs/heads/main/rootfs.json) und eigene benannte HTTPS-Quellen laden. Die [Anleitung im dev-Branch](https://github.com/ravindu644/Droidspaces-OSS/blob/236271139743997141a1cf079a6b6eff5b879152/Documentation/Usage-Android-App.md) beschreibt beide Quellen. Architektur, Größe, SHA-256 und das System im Archiv prüfen. Eindeutige Namen verwenden, bestehende Container unangetastet lassen und auch bei mehreren laufenden Systemen keine Ersatzumgebung wählen.
3. **Schritt 6 pro Installation bündeln.** [Pakete und Werkzeuge](antigem-container-und-pakete.md#pakete-und-werkzeuge) erhält einen gemeinsamen Einstieg mit expliziter Systemwahl. Die Verwaltung behält Mounts, Speicher, Sicherung, Benutzer, Prozesse und Reparatur.

| Gruppe | Geplante Inhalte |
| --- | --- |
| Linux | Grundlagen, Archive, Editoren, Git und SSH, Netzwerk, Diagnose, Paketlisten, verfügbare Aktualisierungen |
| Sprachen und Build | Python mit venv, Node.js, Go, Rust, Compiler, Make, Ninja und pkg-config |
| Android | SDK-Plattformen, Build-Tools, NDK, CMake, JDK, Gradle, adb, fastboot, Flutter und React Native mit vorhandener Versionsauswahl |
| Container | Docker-Client, Compose, optional Docker Engine oder Podman. Verfügbare Pakete, cgroups, Speicher- und Netzwerkunterstützung je Gast prüfen. Keinen Dienst automatisch starten und keine Rechte erweitern. |
| Desktop | X11, Tastaturdateien, XFCE, LXQt und Audio |

Die Paketliste, Diagnose und Ausführung verwenden dieselbe Installationskennung. Zuerst eine Vorschau mit Ziel und Paketnamen. Im Gast bleibt die Rechtevergabe an das normale Konto gebunden. Ein interaktives Terminal übernimmt bei Bedarf die Passwortabfrage von `sudo`. Kein Passwort im Formular, Log oder Befehlsargument und kein Wechsel in einen privilegierten Container bei Fehlern. Die Option „privilegiert“ betrifft die Isolation der Engine, nicht das Benutzerpasswort.

4. **Schritte 7 bis 9 mit der Verwaltung verbinden.** Mounts, Sicherung und Wiederherstellung, Netzwerk, Dienste und Ressourcen je Gast auf separaten Seiten prüfen. Keine Verwaltung eines anderen Gasts durch den Wechsel eines Tabs. Für Wiederherstellung und Löschtests nur entbehrliche Installationen verwenden.

## Bisheriger Ablauf nach dem Gerätetest der Canary Environments

Auf dem Telefon sind die beiden Build-Umgebungen jetzt getrennt sichtbar. Der Gast startet, aber die bisherige Installation sperrt das Passwort von `ubuntu` und erteilt keine sudo-Rechte. Die neue Verwaltung ergänzt die Schritte 2 und 4. Die übrigen Schritte behalten ihre Reihenfolge.

1. **Terminal und Verwaltung getrennt.** Das Sitzungsmenü öffnet eine weitere Shell im laufenden Gast. Bei einem fehlenden oder gestoppten Gast sowie unklarer Zuordnung öffnet sich die Verwaltung. Kein unbemerkter Start. Unter **Where agents run** zeigt die eigene Containerkarte den Laufstatus getrennt vom Agentenziel. [Schnellstart](../app/src/main/java/ai/antigem/data/local/droidspaces/GuestShortcut.kt) und [Containerkarte](../app/src/main/java/ai/antigem/ui/settings/DroidspacesRuntimeCard.kt) sind implementiert. Die Bedienprobe der neuen Oberfläche ist noch offen.
2. **Paketverwaltung vorbereitet.** Die [Passworteinrichtung](antigem-droidspaces.md#sudo-mit-eigenem-passwort-einrichten) öffnet auf ausdrückliche Auswahl ein separates Terminal. Erst bei erfolgreicher Eingabe nimmt der Gast das normale Konto in die Gruppe `sudo` auf. Das Root-Konto bleibt gesperrt. Die ursprüngliche Installation bleibt bis zur Einrichtung unverändert. Die echte Passwortvergabe und `sudo apt update` stehen als persönliche Bedienprobe aus.
3. **Gemeinsames Ziel.** Den Transport aus Schritt 5 vor der globalen Umschaltung aus Schritt 2 prüfen. Erst dann Agenten, Dateien und Werkzeuge auf den Gast umstellen.
4. **Freigaben und Sicherung.** Die Containerkarte wird auch der Einstieg zu den Schritten 7 und 8. Weitere Bind-Mounts mit Quelle, Gastziel und Lesemodus einzeln verwalten. Für ein Backup erst Dienste und offene Sitzungen prüfen. Gastabbild und Konfiguration getrennt von extern eingebundenen Daten wie `~/projects` sichern und die Wiederherstellung in einem Testgast prüfen.

## 1. Engine und Boot-Dienst

**Engine und Boot-Skript auf Android isoliert geprüft. Der echte Neustart mit dem Root-Manager steht aus.** [Build](../scripts/droidspaces/build.sh), [Änderungen an Droidspaces](../scripts/droidspaces/antigem.patch), [Android-Controller](../app/src/main/assets/droidspaces/control.sh), [Statusauswertung](../app/src/main/java/ai/antigem/data/local/droidspaces/Engine.kt) und [Terminaldialog](../app/src/main/java/ai/antigem/ui/components/DroidspacesDialog.kt) gehören zusammen. Canary enthält die statische Engine aus `Droidspaces-OSS/dev`, die passende BusyBox und Installationsskripte. Die App prüft die Dateien vor der Freigabe und bei jeder Statusabfrage. Das optionale Root-Modul `antigem_droidspaces` startet nach Bestätigung und manuellem Neustart ausschließlich den eigenen Dienst. Ein direkter Aufruf ist ohne Modul möglich.

**Prüfung.** Mit deinstallierter Droidspaces-App im Terminal den Status öffnen und die Engine einrichten. Versionsanzeige, Kernelmerkmale und den erkannten Quellpfad kontrollieren. Die Liste darf leer sein. Ubuntu-Chroot, laufende Tabs und Root-Module müssen unverändert bleiben.

## 2. Gemeinsames Laufzeitziel

**Gemeinsame Arbeitsansichten umgesetzt.** [LinuxRuntime](../app/src/main/java/ai/antigem/data/local/LinuxRuntime.kt) liefert die Kennungen für Termux, Ubuntu-Chroot, Remote-Verbindungen und Gast-Tabs. Die Aktivierung in der Containerverwaltung prüft UID, PID, Freigabe und Bridge. Das Öffnen eines einzelnen Gast-Tabs bleibt unabhängig davon möglich.

**Sitzungsanzeige.** Die Sitzungsansicht behält die Herkunft des Tabs neben einem dynamischen Titel. Der Eintrag für eine neue Sitzung nennt das Standardziel. In den Codex-Einstellungen ist das Ziel für Installation und Aktualisierung separat angegeben.

**Offen.** Eigene Gast-Chats mit expliziter Anmeldung, eigenem Verlauf und gesondertem Dienstzugriff. Bestehende Einstellungen und laufende Prozesse müssen beim Wechsel erhalten bleiben.

**Prüfung.** Frische Installation und bestehende Profile laden. Ziel wechseln, App erneut öffnen, während eines Wechsels einen Start abbrechen und die Kennungen bereits offener Tabs kontrollieren. Ein fehlender Gast darf keinen Befehl im falschen System auslösen.

## 3. Ubuntu einrichten und Projekte freigeben

**Mehrere Installationen auf Android geprüft.** [RootfsCatalog.kt](../app/src/main/java/ai/antigem/data/local/droidspaces/RootfsCatalog.kt) filtert nach ARM64 und bekanntem Systemprofil. [UbuntuGuest.kt](../app/src/main/java/ai/antigem/data/local/droidspaces/UbuntuGuest.kt) lädt das ausgewählte Archiv. [ubuntu.sh](../app/src/main/assets/droidspaces/ubuntu.sh) prüft Größe, SHA-256, System und Konto, bevor der neue Gast sichtbar wird. Das bestehende Ubuntu bleibt kompatibel. Am Gerät liefen zwei Ubuntu-Gäste mit systemd und NAT. Der zweite hatte für den Test eine separate Projektfreigabe.

**Abgleich mit Droidspaces.** Die Referenz für die Oberfläche ist `Droidspaces-OSS/dev` bei `e7ccc295`. Das geprüfte APK enthält die angepasste Engine bei `863eed3c`.

1. **Distributionsquellen umgesetzt.** Die beiden Standardquellen und eigene HTTPS-Kataloge sind verfügbar. Weitere Init-Systeme und Paketmanager benötigen eigene Installationsprofile und Gerätetests.
2. **Containeroptionen.** `util/ContainerConfigState.kt`, `ui/component/ContainerConfigForm.kt` und `ui/screen/SettingsScreen.kt` mit der eingebauten Engine abgleichen. Einstellungen für Netzwerk, DNS und Ports, Ordnerfreigaben, Speicher, CPU und Prozesslimits pro Gast anbieten. Optionen für Start, Init, Grafik, Ton und Gerätezugriff separat prüfen. Abhängigkeiten und nötige Neustarts vor dem Speichern anzeigen. Unprivilegierter Betrieb, NAT und Start bei Bedarf bleiben die Vorgaben. Bestehende Gastkonfigurationen bei einem Update erhalten.

**Schreibbarer Arbeitsbereich.** Das gesamte bisherige `~/projects` einbinden. Auf dem aktuellen Gerät ist die Quelle `/data/local/antigem/ubuntu-26.04/home/ubuntu/projects`. Die App ermittelt das ausgewählte Ubuntu, dessen Benutzernamen und die UID aus `ChrootManager.activeInstall`. Im Beispiel für Gastbenutzer `ubuntu` mit UID 1000 ergibt sich

```text
--bind=/data/local/antigem/ubuntu-26.04/home/ubuntu/projects:/home/ubuntu/projects:rw:owner=1000
```

Der Besitzer des Quellordners kann eine ganz andere UID haben. Die Besitzerzuordnung betrifft den Mount. Kein rekursives `chown`, kein pauschales `chmod` und keine Kopie des Projekts. Das übrige Home einschließlich `~/.ssh` bleibt privat. Gastprozesse können alle eingebundenen Projekte ändern und löschen. Eine Datensicherung muss den Arbeitsbereich getrennt vom Gastabbild erfassen. Eine Deinstallation des Gasts muss den Bind-Mount zuerst lösen.

**Prüfung.** Der Pfad muss kanonisch sein und dem bisherigen Benutzer gehören. Erst ein echter Test als normaler Gastbenutzer belegt den Schreibzugriff. Eine eindeutig benannte temporäre Datei unter `~/projects` anlegen, aus beiden Umgebungen lesen, den Eigentümer in Ubuntu prüfen, im Gast umbenennen und entfernen. Einen vorhandenen Unterordner außerhalb von `Android` ebenfalls prüfen. Bei fehlender Besitzerzuordnung kann Droidspaces auf einen einfachen Bind-Mount zurückfallen. Diesen Fall erkennen und bei fehlendem Schreibzugriff anhalten. Den privilegierten Modus niemals automatisch wählen.

## 4. Start, Stopp und Terminal

**Manuelle Steuerung implementiert.** [Droidspaces.kt](../app/src/main/java/ai/antigem/data/local/droidspaces/Droidspaces.kt) prüft den Arbeitsbereich, startet und stoppt auf ausdrückliche Anforderung und führt den Schreibtest mit dem Benutzer des jeweiligen Gasts aus. Der Gast startet mit NAT. Die Installationsauswahl für privilegierten Betrieb ist standardmäßig ausgeschaltet. Ein Tab behält seine eigene Sitzung. Start bei globaler Aktivierung und automatischer Wiederaufbau der Verbindung bleiben offen.

**Interaktiver Login.** Nach dem Benutzerwechsel prüft der Bash-Start das steuernde Terminal. Wenn es fehlt und `/usr/bin/script` verfügbar ist, erhält die Shell ein eigenes Pseudoterminal. Im laufenden Gast wurden die ursprüngliche Warnung und die Korrektur mit Jobsteuerung, Schnellbefehlen und Terminalgröße geprüft.

**Arbeitsumgebung.** Das Terminal-Plus und der Projektstart prüfen die gewählte Sitzung. Ein Fehler im Gast löst keinen Ersatzstart aus. Bereits gestartete Dienste überdauern das Schließen eines Tabs.

**Prüfung.** `cat /proc/1/comm`, `systemctl --failed`, `id`, `tty`, DNS, HTTPS, Strg+C, Größenänderung und mehrere Tabs prüfen. Veraltete PID und fehlende Benutzer müssen den Login stoppen.

## 5. IDE, Agenten und Bridge

**Editor, Git, Dateimanager, Run und Agenten im Gast-Terminal umgesetzt.** Die zur App passende Linux-Binary aus `agy_ide_bridge/` läuft unter dem normalen Gastkonto in einem temporären Verzeichnis. Die IDE prüft Version, UID, Arbeitsverzeichnis und eine zufällige Anfragekennung. HTTP/2 über `--stdin run` benötigt auch unter NAT keinen zusätzlichen Netzwerkport. Die Schlüssel bleiben bei ihrem ursprünglichen Konto. Für Agenten und Rückverbindungen sind in `LocalServerManager.kt` und den Agenten-Backends noch getrennte Berechtigungen und Lebenszyklen erforderlich. Hub, MCP und ADB bleiben getrennt.

**Prüfung.** Dasselbe Projekt im Terminal und im Editor öffnen. Datei ändern, Git-Status lesen und einen Agenten den Pfad und seine UID ausgeben lassen. Dienstabbruch, Wiederverbindung und Rückwechsel prüfen.

## 6. Build-Werkzeuge

### Gemeinsame Paketverwaltung in standalone-dev seit 18.12.2026

1. **Ziel wählen.** Der bisherige Eintrag für Android-Entwicklung wird zu „Pakete und Werkzeuge“. Er listet die registrierten AntiGem-Installationen und die verwalteten Droidspaces-Gäste. Ein angehaltener Gast braucht eine Startbestätigung. Termux behält seine Einrichtung, wenn es das lokale System ist. Die Auswahl verändert weder Linux-Standard noch Workspace oder Shells.
2. **Einmal anbieten.** Linux, Entwicklung, Android und Container bleiben getrennte Gruppen. Der Einstieg zur Versionsauswahl für JDK, SDK, NDK und CMake ist direkt beim Ziel sichtbar. Die alten Installationsschaltflächen in der Systemverwaltung entfallen. Die IDE verweist bei fehlenden Werkzeugen auf die zentrale Verwaltung. Die Ersteinrichtung eines neuen Systems und die Verwaltung von Agenten oder Plugins bleiben eigenständig.
3. **Ziel festhalten.** Für lokale Standardwerkzeuge bleibt die bekannte Einrichtung einschließlich Test-Builds erhalten. Andere Chroots verwenden ihren eigenen Pfad und Benutzer mit der gebündelten Einrichtung. Vor jeder Installation Identität und Bestand erneut prüfen. Kein Rückgriff auf das Standardsystem bei Fehlern.
4. **Debian und Ubuntu.** Das verwaltete Profil bestimmt Konto und Betriebssystemversion. Die Werkzeuge aus dem APT-Index des Ziels ermitteln. Die Gastinstallation bleibt an PID, Konto, Projektfreigabe und interaktives sudo gebunden.
5. **Nachweis.** Auswahl, Zielwechsel, Versionsprüfung und Abbruch testen. Die Debian-Einrichtung in einem separaten Gast mit eigener Freigabe prüfen und ihn entfernen. Die Oberfläche mit Testdaten separat prüfen, die fertige APK zur manuellen Installation bereitstellen.

**Getrennte Diagnose und Ausführung implementiert.** IDE und Run prüfen die Profile des ausgewählten Systems, lesen bekannte Projektdateien und führen Befehle als Gastkonto aus. Ein eigenes SDK im Gast bleibt Voraussetzung für Android-Builds. [BuildEnvironmentDialog.kt](../app/src/main/java/ai/antigem/ui/settings/BuildEnvironmentDialog.kt) bietet die lokale Umgebung und den Gast getrennt an. [AndroidToolInspector.kt](../app/src/main/java/ai/antigem/data/androiddev/AndroidToolInspector.kt) überträgt das Prüfskript über die Standardeingabe. Die Gastabfrage verwendet den laufenden Container und das verifizierte normale Konto. Eine fehlende Bridge blockiert die Shell-Prüfung nicht. Im Gast sind Installation, PATH-Änderungen und Projektzugriffe der IDE in dieser Ansicht noch gesperrt.

<a id="nächster-schritt-für-die-installation-im-gast"></a>

<a id="installation-im-ubuntu-gast"></a>

### Installation im Ubuntu- oder Debian-Gast

**In `standalone-dev` am 18.12.2026 umgesetzt.** [Gastverwaltung](../app/src/main/java/ai/antigem/ui/settings/GuestToolsDialog.kt) · [Prüfung und Ausführung](../app/src/main/java/ai/antigem/data/local/droidspaces/GuestTools.kt) · [Gerätetest](antigem-teststand.md).

1. [Pakete und Werkzeuge](../app/src/main/java/ai/antigem/ui/settings/PackageCenter.kt) wählt einen Gast oder eine lokale Installation. [PackageGuests](../app/src/main/java/ai/antigem/data/local/droidspaces/PackageGuests.kt) bindet Gast, PID, Konto und Freigabe an den Dialog. Ein Wechsel der Einstellungsansicht ändert den aktiven Workspace nicht. [ChrootTools](../app/src/main/java/ai/antigem/data/local/droidspaces/ChrootTools.kt) setzt einen registrierten Benutzer und den eigenen Pfad für weitere Chroots voraus.
2. Nur der Android-Angebotskatalog und der Auswahldialog sind gemeinsam. Der Dialog liest den Bestand und die verfügbaren JDKs aus dem Gast. Die Projektanalyse läuft nur über eine passende, verbundene Gast-Bridge. Vor der Bestätigung zeigt die App alle ausgewählten IDs, weitere Schritte, die zugehörigen Lizenztexte und den geschätzten Mindestbedarf einschließlich Reserve.
3. Der Gastauftrag prüft Auswahl, Benutzer, Gastprozess, Freigabe und Platz erneut. Die APK liefert die Skripte und ein Skript für die bestätigten Schritte. Die App überträgt das Archiv als normaler Benutzer. Nach der interaktiven sudo-Abfrage prüft die Einrichtung die begrenzte Kopie per SHA-256 in einem privaten Verzeichnis und entpackt sie dort. Eine Sperre in `/run` verhindert gleichzeitige Werkzeugeinrichtungen im selben Gast. In der Skriptschnittstelle wählt `ANTIGEM_RUNTIME=chroot` die direkte Linux-Installation innerhalb des laufenden Gastes.
4. Nach dem Schließen des privaten Terminals liest die App die Werkzeugliste erneut als normaler Benutzer. Im separaten Gast wurden Grundpakete, `adev`, `adev-new` sowie JDK 17 und 21 installiert. Die Gast-Bridge hat das Testprogramm mit Java 17 übersetzt und ausgeführt. Beide JDKs konnten die Klassendatei ausführen. Abbruch, falsches Passwort, beschädigtes Archiv und geänderte PID wurden am Gerät geprüft. Platzmangel und Lizenzprüfung wurden mit Testdaten geprüft.

**Noch zu prüfen und umzusetzen.** Nach ausdrücklicher Versions- und Lizenzauswahl ein kleines Android-Projekt mit SDK und Gradle-Wrapper bauen. Danach NDK/CMake, Flutter und React Native separat prüfen. Vor persistenten PATH-Änderungen den Profileditor und seine Schreibprüfung an das Gastkonto binden. Die Debian-Prüfung mit Java und APT ist im Teststand dokumentiert.

**Ausgangslage am 17.12.2026.** Dieselbe [Umgebungsprüfung](../app/src/main/assets/android-tools/inspect.sh) lief lesend in der Chroot-Shell und über `--user=ubuntu --stdin run` im bereits laufenden Gast. Vor und nach der Gastabfrage wurde die Prozesskennung geprüft. Der zweite Gast `debian-13` blieb unberührt.

| Prüfung | Lokaler Standard `ubuntu-26.04` | Gast `ubuntu-2404` |
| --- | --- | --- |
| System und Konto | Ubuntu 26.04.1 LTS, UID 10459 | Ubuntu 24.04.5 LTS, UID 1000, systemd |
| SDK-Ordner, Kommandozeilenwerkzeuge und `adev` | vorhanden | fehlen |
| Vom Prüfer gemeldete Werkzeugpakete | 8 | 0 |
| AAPT2 aus dem System | 2.19-debian | fehlt |

Für frische Systeme lädt **System vorbereiten und APT aktualisieren** den Paketindex und installiert die Grundpakete einschließlich `unzip`. Ohne Index kann die JDK-Liste leer sein.

## 7. Dateien und Android-Dienste

**Stand 21.12.2026.** [Freigaben](antigem-container-und-pakete.md#freigaben) lassen sich pro Gast auf einzelne Android-Ordner begrenzen, mit Gastziel und Schreibschutz einbinden oder entfernen. Die laufende Ansicht prüft die tatsächliche Einbindung und den Zugriff des normalen Linux-Benutzers. Im früheren Debian-Testgast waren die Android-Vorgaben schreibgeschützt. Im Ubuntu-Testgast konnte das normale Konto am 21.12.2026 in eine ausdrücklich beschreibbare Einzelfreigabe unter `Download` schreiben.

`AntiGemDocumentsProvider`, Dateizugriff der Bridge, `DeviceAccess`, REA und `X11DesktopManager` an die Zielkennung binden. Android-Ordner wie `/sdcard` standardmäßig über getrennte Freigaben zugänglich machen, soweit Android und die gewählte Isolation es erlauben. Den tatsächlich erlaubten FUSE-Zugriff pro Ordner anzeigen. Bei fehlendem Direktzugriff einen durch AntiGem vermittelten Dateitransfer anbieten. Projekte und Toolchains bleiben auf dem Linux-Dateisystem.

**Prüfung.** Lesen und Schreiben als normaler Benutzer einzeln testen. Für X11 den Socket, XKB, XFCE und LXQt mit den tatsächlichen Gastrechten prüfen.

### Desktop im Gast mit X11 oder Zygone

**Stand der Beta 4 am 22.12.2026.** Unter **Terminal → Linux Integrations → X11 Desktop** zeigt die [Statuskarte](../app/src/main/java/ai/antigem/ui/settings/terminal/X11DesktopPage.kt#L95-L108) das lokale Ziel an. Der [X11-Manager](../app/src/main/java/ai/antigem/data/x11/X11DesktopManager.kt#L465-L489) ermittelt es über [ChrootSetup](../app/src/main/java/ai/antigem/data/local/chroot/ChrootSetup.kt#L26-L30) und [LinuxRuntime](../app/src/main/java/ai/antigem/data/local/LinuxRuntime.kt#L32-L38). Installation, Reparatur und Start bleiben beim aktiven Ubuntu-Chroot oder bei AntiGems Termux-Umgebung. **Use as Workspace** verbindet die [Gast-IDE](../app/src/main/java/ai/antigem/data/local/droidspaces/GuestIde.kt#L59-L94) separat. Ist Ubuntu 26.04 das lokale Chroot und Ubuntu 24.04 der Gast-Workspace, installiert die X11-Seite XFCE in Ubuntu 26.04.

Im Ubuntu-Gast kann APT die Desktop-Pakete installieren. Für ein Bild auf dem Handy braucht die Sitzung zusätzlich eine Verbindung zu Android. Termux:X11 gehört zu Schritt 7. Der optionale Zygone-Versuch folgt erst nach Schritt 9.

1. **Termux:X11 zuerst.** Vor dem Installieren das Ziel mit System, Container und Konto anzeigen. Das Paketmenü für die Installation verwenden. Für Start und Stopp dieselbe Auswahl prüfen. Wird der Gast beendet oder ersetzt, den Auftrag abbrechen. Die bisherige [X11-Verbindung des Chroots](../app/src/main/java/ai/antigem/data/x11/X11DesktopManager.kt#L586-L655) bleibt unabhängig. Im Gast zuerst XFCE mit D-Bus, XKB und X11-Socket als normaler Benutzer prüfen, danach LXQt und Ton.
2. **Zygone optional erproben.** Der [Normalbetrieb](https://github.com/ravindu644/zygone/blob/b98039880302482a99e78fad23e1bc8f4e5c38b2/docs/ARCHITECTURE.md#how-it-works) lässt Android weiterlaufen. Ein eigener Dienst auf dem Handy zeigt das Bild über Android an, leitet Eingaben weiter und gibt Ton aus. Für denselben XFCE-Desktop dient [Xwayland](https://github.com/ravindu644/zygone/blob/b98039880302482a99e78fad23e1bc8f4e5c38b2/docs/desktops/xfce/README.md) als Übersetzer. Plasma unterstützt Wayland direkt. Pro Gast nur einen Desktop automatisch starten. Zygone ist bislang ein Vorschlag. Das [Root-Modul und die optionale Begleit-App](https://github.com/ravindu644/zygone/blob/b98039880302482a99e78fad23e1bc8f4e5c38b2/docs/INSTALL.md) sind keine Voraussetzung für den bisherigen X11-Weg.

**Vor einem Versuch mit Zygone**

- Die [vorgesehene Freigabe](https://github.com/ravindu644/zygone/blob/b98039880302482a99e78fad23e1bc8f4e5c38b2/docs/DESKTOPS.md#give-the-container-the-screen) verbindet ausschließlich `/data/local/zygone/guest` mit `/run/zygone`. Diese Systempfade liegen außerhalb der normalen [Ordnerauswahl](../app/src/main/java/ai/antigem/data/local/droidspaces/GuestMount.kt) und der [Prüfung im Root-Helfer](../agy_ide_bridge/cmd/guestctl/mounts.go#L47-L72). Einen gesonderten, abschaltbaren Mount für den gewählten Gast prüfen. Die allgemeinen Ordnerregeln beibehalten. Bei mehreren Gästen sicherstellen, dass nur der gewählte Gast die [Bildschirmsitzung](https://github.com/ravindu644/zygone/blob/b98039880302482a99e78fad23e1bc8f4e5c38b2/src/session/owner.c) erhält.
- Die [XFCE-Beispieldienste](https://github.com/ravindu644/zygone/blob/b98039880302482a99e78fad23e1bc8f4e5c38b2/docs/desktops/xfce/zygone-xfce.service) setzen das Root-Konto im Gast voraus. Sitzung, Laufzeitverzeichnis, D-Bus und Audio mit dem normalen Gastkonto in einem unprivilegierten systemd-Testgast prüfen. Die bisherige NAT-Verbindung erhalten.
- Erst nach ausdrücklicher Freigabe das Modul und den erforderlichen Neustart auf dem S24 Ultra erproben. Start, Ausblenden, Rückkehr mit der Leiser-Taste, erneutes Anzeigen derselben Sitzung, Touch, Tastatur, Ton und Aufräumen nach einem Abbruch prüfen. Den [aktiven Renderer](https://github.com/ravindu644/zygone/blob/b98039880302482a99e78fad23e1bc8f4e5c38b2/docs/GPU.md#who-draws-now) protokollieren. Ein sichtbarer Desktop mit `llvmpipe` belegt nur CPU-Rendering.
- **Takeover bleibt außerhalb dieses Tests.** Dabei [schließen sich Android-Apps und die Telefonfunktionen fallen vorübergehend aus](https://github.com/ravindu644/zygone/blob/b98039880302482a99e78fad23e1bc8f4e5c38b2/docs/TAKEOVER.md). Der [Start per Containername](https://github.com/ravindu644/zygone/blob/b98039880302482a99e78fad23e1bc8f4e5c38b2/src/target/container.c#L13-L22) verwendet zudem die Pfade der eigenständigen Droidspaces-Installation. [AntiGem verwaltet seine Engine separat](../agy_ide_bridge/cmd/guestctl/main.go#L22-L23).

## 8. Lebenszyklus und Sicherung

### Containeroptionen ab 19.12.2026

**Erster Funktionsumfang auf dem Gerät geprüft.** [Bedienung](antigem-container-und-pakete.md#containeroptionen) · [Oberfläche](../app/src/main/java/ai/antigem/ui/components/GuestOptionsDialog.kt) · [Laufende Messwerte](../app/src/main/java/ai/antigem/data/local/droidspaces/GuestVitals.kt) · [Lokaler Helfer](../agy_ide_bridge/cmd/guestctl)

1. In der Gastkarte für verwaltete Profile die Optionen öffnen. Dieselbe Auswahl gilt bei laufendem und gestopptem Linux. Die Paketverwaltung bleibt in „Pakete und Werkzeuge“. Das Chroot behält seinen eigenen Ablauf in `ChrootManager` und `chrootctl.sh`.
2. Unter Android die Installation, Projektherkunft, PID und Konfiguration prüfen. Kernelmerkmale bestimmen die verfügbaren Limits. Laufzeitdaten und Mountrechte getrennt von den gespeicherten Werten anzeigen. Der normale Gastbenutzer prüft den Zugriff.
3. Änderungen an Hostname, DNS, Speicherlimit und Freigaben nur im Stillstand zulassen. Einen gleichzeitigen Start verhindern. Die vorhandene Projektzuordnung und fremde Konfigurationsfelder bewahren. Isolation, Boot und NAT bleiben unverändert.
4. Für sparse Images eine lokale Sicherung und Wiederherstellung mit Integritätsprüfung umsetzen. Das Gastdateisystem getrennt von externen Freigaben und der Konfiguration sichern. Erst nach vollständiger Prüfung atomar ersetzen. Verzeichnisinstallationen erhalten keine Image-Aktionen.
5. In einem entbehrlichen Gast Konfiguration, Zugriffsrechte, Neustart, geänderte Testdatei, Rücksicherung und Fehlerfälle prüfen. Die echten Installationen bleiben unangetastet. Für die portable Sicherung gilt der [eigene Testablauf](#portable-sicherung-in-schritt-8).

### systemd-Dienste ab 20.12.2026

1. Nur für einen laufenden, verwalteten Gast mit passendem Konto und systemd als PID 1 den Eintrag in den Containeroptionen zeigen. Die Chroot-Pfade von `ChrootManager` und `chrootctl.sh` verwalten Mounts und Prozesse separat. Es gibt keinen Rückfall auf das Chroot.
2. Als normales Gastkonto installierte Dienstdateien mit geladenen Einheiten zusammenführen. Laufzustand und Autostart getrennt filtern. Die Detailansicht fragt nur ausgewählte Eigenschaften und Abhängigkeiten ab.
3. Änderungen und das Journal jeweils für einen einzelnen Dienst bestätigen. Profil, Projekte, Gast-PID, Konto, Dienst und Zustand erneut prüfen. Das Passwort ausschließlich im privaten Terminal des Gasts eingeben. Nach dem Schließen den Zustand neu einlesen.
4. Im separaten Debian-Testgast einen entbehrlichen Dienst für Start, Stopp, Neustart, Autostart, Protokoll und Abbruch verwenden. Die Oberfläche mit Testdaten auf einem virtuellen Bildschirm prüfen. Den Testgast und die Test-App anschließend entfernen.

### Containertyp wechseln

**Umgesetzt am 20.12.2026.** [Bedienung und Rückkehr](antigem-container-und-pakete.md#containertyp) · [Austausch und Sicherung](../agy_ide_bridge/cmd/guestctl/conversion.go) · [Konten und Dateieigentümer](../agy_ide_bridge/cmd/guestctl/account.go)

1. Wie in Droidspaces `dev` zwischen Containertyp und zusätzlichen privilegierten Optionen unterscheiden. Die Umstellung nur nach Namensbestätigung bei gestopptem, verwaltetem Image-Gast anbieten. Verzeichnisgäste, aktive Mounts und unerwartete Profile ausschließen. Chroot, Termux und das Root-Modul bleiben unverändert.
2. Den Gast sperren. Im privaten Bereich der Engine eine sparse Kopie erstellen und die Prüfsumme vergleichen. Nur diese Kopie im eigenen Mount-Namespace ohne Bind-Mounts einhängen. Keine Programme aus dem Gast ausführen.
3. Die UID/GID des AntiGem-Kontos und den Projekt-Bind an die Zielumgebung anpassen. UID 1000 mit Eigentümerabbildung im unprivilegierten Gast, Android-UID des Projektbesitzers im privilegierten Gast. Bei widersprüchlicher Belegung abbrechen. Die mitgelieferte BusyBox verschiebt die Namespace-IDs. Keine Eigentümer auf Android oder in `~/projects` ändern.
4. Abbild, Konfiguration und Projektmarker gemeinsam atomar austauschen. Das alte Verzeichnis samt vorhandener manueller Sicherung für die Rückkehr aufbewahren. Einen abgebrochenen Versuch getrennt vom aktiven Stand erkennen und nur nach Bestätigung bereinigen. Das System bleibt gestoppt.
5. In einem entbehrlichen Gast beide Richtungen, Rückkehr, falsche Bestätigung, Dateirechte, Symlinks und Schreibzugriff auf ein separates Testprojekt prüfen. Die echten Installationen bleiben unverändert.

### Netzwerk pro Gast

**Umgesetzt am 20.12.2026.** Unter [System und Netzwerk](antigem-container-und-pakete.md#netzwerkmodus) gibt es NAT, Offline und IPv6. Der Testgast hatte im Offline-Modus nur Loopback als aktive Schnittstelle. NAT funktionierte anschließend sowohl mit als auch ohne IPv6. Die Auswahl im Terminal zeigt die beiden Shell-Aktionen mit Systemname und Konto je Ziel. Sie verändert den Workspace nicht.

### Feste NAT-Adresse und Portweiterleitung

**Umgesetzt am 20.12.2026.** [NAT und Ports](antigem-container-und-pakete.md#nat-und-ports) unterstützt feste und automatisch vergebene IPv4-Adressen sowie bis zu 32 einzelne TCP- und UDP-Regeln pro Gast. Ein getrennter Ubuntu-Gast beantwortete am Gerät beide Protokolle über Loopback. Nach dem Stopp waren die Regeln entfernt und nach dem Leeren des Adressfelds vergab die Engine wieder eine Adresse.

1. In Schritt 8 die Netzwerkdaten im vorhandenen Root-Helfer lesen. Die Android-App zeigt die gespeicherte IPv4-Adresse des Gasts an. Ein leeres Feld überlässt die Vergabe beim nächsten Start der Engine. Ohne ausdrückliche Auswahl gibt es keine Weiterleitung.
2. Unter den Containeroptionen eine Seite für einzelne TCP- und UDP-Ports mit Telefonport und Gastport anlegen. Im laufenden Gast bleibt diese Seite lesbar. Vor einer Freigabe den Netzwerkeffekt erklären und den Gastnamen bestätigen lassen. Die bisherigen Wege für Chroot und Termux bleiben getrennt.
3. Die Engine verwendet in AntiGem 172.29.x.y mit x und y von 1 bis 254. Beim Speichern und Starten unter einer gemeinsamen Sperre die anderen Gastkonfigurationen sowie belegte lokale Ports prüfen. Regeln bleiben beim Typwechsel erhalten. Beim Rückweg die frühere Konfiguration berücksichtigen. Keine fremden Regeln überschreiben.
4. Die bisherige Engine 7.6.0 bei `863eed3c` und die lokal nachgezogene `dev` bei `e7ccc295` haben dieselbe Syntax. Der [Paketwechsel](#engine-stand-und-aktualisierung) bei laufendem Dienst ist seit dem 25.12. für den nächsten manuellen Neustart möglich.
5. In einem separaten Gast mit eigener Projektfreigabe feste Adresse, Konflikte, Weiterleitungen, Stopp und Rückkehr zur automatischen Vergabe prüfen. Die Engine kann geräteweit `route_localnet` aktiv lassen. Bei einem Gerätetest den Ausgangszustand erfassen und nach dem Aufräumen wiederherstellen, sofern keine weitere Weiterleitung aktiv ist.

### Portbereiche und IPv6 in Schritt 8

**Umgesetzt am 21.12.2026.** [Eingabe und Beispiele](antigem-container-und-pakete.md#nat-und-ports) gelten sowohl für den Assistenten als auch für die Optionen eines gestoppten Gasts. Bei einem getrennten Ubuntu-Gast auf dem S24 Ultra antworteten je drei Zielports für TCP und UDP über beide IP-Versionen. IPv4 erreichte den Gast über `127.0.0.1`, IPv6 über die Android-Seite der internen Bridge. Nach dem Stopp waren alle zwölf Regeln entfernt. [Teststand und Grenzen](antigem-teststand.md).

1. Die Engine 7.6.0 behält 32 Einträge pro Gast. Für eine eindeutige Paarung jedes Telefonports mit genau einem Gastport erzeugt AntiGem aus einem Bereich fortlaufende Einzelregeln. [Die Engine](https://github.com/kriz84/Droidspaces-OSS/blob/863eed3ccdefc265566d8d11c3dcd48bad86b9d0/src/net/ipt/portfwd.c#L257-L275) setzt bei nativen Bereichen keinen [DNAT-Basisport](https://man7.org/linux/man-pages/man8/iptables-extensions.8.html). Bestehende Fremdformate bleiben geschützt.
2. Im Assistenten und unter „NAT und Ports“ Protokoll und IP-Version getrennt wählen. Ein optionaler Endport legt die Breite fest. Ein leeres Ziel übernimmt die Handy-Ports. Erst die konkrete Zuordnung und freie Plätze anzeigen, dann beim Speichern neue Freigaben mit dem Gastnamen bestätigen.
3. IPv6 nur mit aktivierter Gastoption, IPv6-NAT und dem passenden Android-Filter anbieten. Bei der Übernahme und beim Start die Weiterleitungen gegen die anderen Gäste und die Android-Sockets prüfen. Die IPv6-Weiterleitung erreicht den Gast über eingehenden Verkehr an eine routbare Telefonadresse. IPv4 unterstützt zusätzlich 127.0.0.1.
4. Beide Konfigurationswege, Obergrenzen, Konflikte, Wechsel des Netzwerkmodus, den Rückweg zur Kopie und das Entfernen der Regeln testen. Auf dem Gerät nur entbehrliche Gäste mit eigener Projektfreigabe verwenden. Externe Erreichbarkeit getrennt von lokal nachgewiesenen Regeln ausweisen.

### Weitere Optionen der Droidspaces-App

Abgleich mit [Container settings](https://github.com/kriz84/Droidspaces-OSS/blob/e7ccc295ac921849a316d877aafc070b511988ff/Documentation/Features.md), den Bildern für [Netzwerk](https://github.com/kriz84/Droidspaces-OSS/blob/e7ccc295ac921849a316d877aafc070b511988ff/Documentation/resources/gallery/18-wizard-network.png) und [Ressourcen](https://github.com/kriz84/Droidspaces-OSS/blob/e7ccc295ac921849a316d877aafc070b511988ff/Documentation/resources/gallery/19-wizard-limits.png) sowie `droidspaces --json check` auf dem Testgerät. Die Tabelle erfasst Unterschiede. Ob eine Option sinnvoll ist, hängt von Kernel, Gasttyp und benötigten Zugriffsrechten ab.

| Gruppe | Weitere Funktionen im Referenzprojekt | Was vorher zu prüfen ist |
|---|---|---|
| NAT | [IPv6-Weiterleitungen und Portbereiche umgesetzt](#portbereiche-und-ipv6-in-schritt-8) | Zugriff von einem anderen Gerät im LAN und das Verhalten bei wechselnden IPv6-Adressen testen. |
| Gateway | [OpenWrt 24.10.7 als Router für Ubuntu und Debian](#gateway-mit-openwrt-in-schritt-8) | Gemeinsames LAN, getrennte Router, abweichendes LAN und lokales IPv6 geprüft. IPv6 ins Internet bleibt offen. |
| Macvlan | Eigene LAN-Adresse über eine kabelgebundene Schnittstelle | Der Kernelcheck auf dem Testgerät meldete `macvlan=0`. |
| Host | Gemeinsames Netzwerk mit Android | Nur bei privilegierten Gästen möglich. Ein Dienst kann direkt Android-Ports belegen. Änderungen am Netzwerk können die Verbindung des Handys beeinträchtigen. |
| Ressourcen | [Kernauswahl, RAM und Swap umgesetzt](#ressourcen-eines-gasts) | CPU-Zeit und Prozesslimit auf einem unterstützten Kernel praktisch prüfen. |
| Start und Prozesse | Eigene Umgebungsvariablen, Start beim Booten, temporäre Sitzung, benutzerdefiniertes Init-Programm | Die App startet standardmäßig bei Bedarf. Das Boot-Modul für die Engine ist davon getrennt. |
| Isolation und Kompatibilität | Verschachtelte Sandboxes, zusätzliche Privilegien, SELinux-Modus und cgroup-v1-Kompatibilität | Die bestehende Wahl des Containertyps deckt diese Schalter nicht ab. Auswirkungen auf andere Gäste und Android vor einer Übernahme gesondert bewerten. |
| Anzeige und Ton | Termux:X11, Anland, VirGL, PulseAudio, GPU und weitere Geräte | Zugriff und Lebensdauer der Sockets und Geräte für jeden Containertyp separat testen. |
| Speicher und Freigaben | Export, Import, Migration in beide Richtungen und Größenänderung | Große Installationen und Platzmangel auf einem separaten Testdatenträger prüfen. |

**Verbleibende Unterschiede zur Droidspaces-App und zur Chroot-Verwaltung**

| Bereich | Bisher verfügbar | Weiterer Prüfschritt |
|---|---|---|
| Gast verwalten | Konto, sudo, Terminal, IDE, Paketmenü, Stopp, Neustart, offene Terminalzahl | Aktive Jobs und Dienste vor dem Beenden einzeln erfassen. Abmeldung, Reparatur und Entfernen eines Gasts mit Bestandsschutz prüfen. |
| System | RAM-Limit, Swap, CPU-Kerne und je nach Kernel CPU-Zeit und Prozesslimit, Hostname, NAT mit eigenen DNS-Servern, Gast-IPv4, einzelne Ports und Bereiche für TCP/UDP über IPv4 und IPv6, Offline-Modus, IPv6 und Containertyp bei verwalteten Abbildern | Weitere Netzwerkmodi und Gerätetest auf einem Kernel mit CPU-Zeit und Prozesslimit. |
| Speicher | Nutzung, Freigaben, Abbildsicherung und Archive, Größenänderung und Migration mit Rückkehr | Debian und große Werkzeugbestände prüfen. Entfernen und Reparatur getrennt planen. |
| Laufendes System | IP, RAM, CPU, PID, Laufzeit, Prozessliste und [systemd-Dienste](antigem-container-und-pakete.md#systemd-dienste) mit Autostart, Protokollen und bestätigten Aktionen | X11 und Audio im passenden Namespace prüfen. |

Beim Beenden aktive Sitzungen, Builds und Dienste anzeigen. Gastzustand, App-Neustart und verwaiste Prozesse abgleichen. Abbildgröße, Ressourcenlimits und freien Speicher nachvollziehbar darstellen. Export, Sicherung und Wiederherstellung nur mit konsistentem Gastzustand durchführen. Beim Löschen die konkrete Installation bestätigen und fremde Mounts ausschließen.

**Prüfung.** Einen entbehrlichen Testgast stoppen, sichern und wiederherstellen. Der ursprüngliche Projektordner muss auch nach dem Entfernen dieses Gasts unverändert bestehen.

## 9. Diagnose und Abnahme

**Erste Diagnose implementiert.** Die App wertet den Rückgabewert von `requirements_met` und die einzelnen Merkmale der Engine aus. Eine vorhandene cgroup-v2-Hierarchie wird gesondert geprüft. Der tatsächliche Schreibzugriff wird nach dem Start separat getestet.

Die Einzelprüfungen der Engine um eine verständliche Übersicht für Root, Kernel, Namespaces, cgroups, Netzwerk, Speicher, Schreibzugriff und Dienstzustand ergänzen. Die UI unterscheidet fehlende Voraussetzungen, nicht geprüfte Funktionen und echte Betriebsergebnisse.

**Prüfung.** Auf Hardware mit und ohne passende Voraussetzungen prüfen. Die komplette Arbeitsfolge von der Gastinstallation bis zum Projektbuild testen. Termux und Ubuntu-Chroot anschließend erneut testen. Ergebnisse mit Revision und APK-Prüfsumme im [Teststand](antigem-teststand.md) festhalten.
