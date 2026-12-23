# Mehrere Linux-Container und Pakete in AntiGem

23.12.2026 · `main-dev` auf Basis von V3 Beta 4 · [Gerätetest](antigem-teststand.md) · [Roadmap](antigem-droidspaces-plan.md)

- [Umstieg auf V3 und neue Branches](antigem-v3-migration.md)

**Dein vorhandenes Ubuntu bleibt erhalten.** Unter **Where agents run → Droidspaces-Engine** hat jeder Gast eine eigene Zeile. Der Name ist entscheidend, denn zwei Instanzen derselben Ubuntu-Version können gleichzeitig laufen. Die App benötigt die separate Droidspaces-APK nicht.

## Containeroptionen

Unter **Where agents run → Droidspaces-Engine** den Namen antippen und **Containeroptionen** öffnen. Das funktioniert auch im Stillstand. Es öffnet weder eine Shell noch ändert es den Workspace. Für die Bedienung muss das AntiGem-Linux ausgewählt sein, dessen Projektordner bei der Einrichtung zugeordnet wurde. Auch das erste Canary-Ubuntu mit dem Namen `ubuntu-2404` wird erkannt.

| Ich möchte … | So geht es |
|---|---|
| die aktuelle Auslastung sehen | Beim laufenden Gast zeigt die Übersicht PID, systemd-Zustand, Laufzeit, IPv4, RAM, wirksames RAM-Limit, CPU und freien Platz im Gast. Der runde Pfeil fragt den aktuellen Stand erneut ab. |
| sehen, was im Gast läuft | Unter **[Prozesse](#programme-im-gast-finden)** nach dem Programmnamen oder der PID im Gast suchen. Auch nach einem Neustart von AntiGem kannst du prüfen, ob ein Programm im laufenden Gast noch aktiv ist. |
| einen Dienst steuern | Im laufenden Gast **[systemd-Dienste](#systemd-dienste)** öffnen. Ein einzelner Dienst lässt sich unabhängig vom Container starten oder stoppen. |
| die Konfiguration des Containers ändern | Arbeit speichern, einen verbundenen IDE-Workspace trennen, zurück zur Gastkarte und [den Stopp prüfen](#vor-dem-stopp-oder-neustart). Ein Stopp beendet auch laufende Dienste und Builds. **Container neu starten** verbindet Stopp und manuellen Start. |
| den Containertyp wechseln | **[Containertyp](#containertyp)** öffnen. Auf einem unterstützten Image-Gast lässt sich eine geprüfte Kopie umstellen und zum Original zurückkehren. |
| den Rechnernamen oder DNS ändern | **System und Netzwerk** öffnen. Der Hostname ändert den Namen in Linux. Der Container behält seine Kennung. Für DNS bei NAT bis zu drei IPv4-Adressen durch Kommas trennen oder das Feld für die Vorgabe der Engine leeren. |
| den Gast offline verwenden | Unter **System und Netzwerk → [Netzwerkmodus](#netzwerkmodus)** auf Offline umstellen. |
| einen Gast über OpenWrt verbinden | [Router erstellen](#openwrt-als-gateway) und beim Client **Gateway · OpenWrt** wählen. |
| die Internetverbindung wählen, eine Gastadresse festlegen oder einen Dienst freigeben | **[NAT und Ports](#nat-und-ports)** öffnen. Die Übersicht zeigt die IPv4-Adresse, bei manueller Auswahl die erste Schnittstelle und die Zahl der Weiterleitungen. |
| CPU-Kerne, RAM und Swap festlegen | **[Ressourcengrenzen](#ressourcengrenzen)** öffnen. Beim laufenden Gast hier auch die tatsächlich gemeldeten Grenzen prüfen. |
| einen Handyordner einbinden | Unter **Freigaben → [Eigene Bind-Mounts](#eigene-bind-mounts)** eine lokale Quelle und ein Gastziel wählen. |
| den Gast auf ein anderes Gerät mitnehmen | [Archiv exportieren und importieren](#portable-droidspaces-sicherung). Die gemeinsamen Projekte separat sichern. |
| Werkzeuge installieren | **Einstellungen → Pakete und Werkzeuge** öffnen und das gewünschte System wählen. Die Gastkarte enthält einen Hinweis auf diese gemeinsame Auswahl. |

### Programme im Gast finden

Ab der nächsten Dev-APK unter **Where agents run → Droidspaces-Engine → Gast → Containeroptionen → Prozesse**. Die Ansicht ist für laufende Ubuntu-, Debian- und OpenWrt-Gäste vorgesehen. Sie öffnet keine Shell. Du kannst direkt nach `codex`, `java`, `dnsmasq` oder einer Nummer suchen. Die Suche läuft auf dem Handy in der geladenen Liste. **Aktualisieren** liest die Prozesse erneut. Es gibt keine laufende Abfrage im Hintergrund.

- Die Nummern in der Liste gelten innerhalb des Gasts. PID 1 ist dort das Init-Programm, üblicherweise `systemd` oder `procd`. Die Gastkarte zeigt die PID dieses Prozesses aus Sicht von Android. Für den Vergleich mit `ps -e -o pid,comm` im Ubuntu-Terminal nimm die Liste.
- Ein weiterlaufender Prozess kann auch ohne AntiGem-Tab sichtbar sein. Ein Suchtreffer stellt kein geschlossenes Terminal wieder her. Mehrere Programme können denselben kurzen Namen haben. Ein Skript erscheint oft unter dem Namen seines Interpreters.
- Die Ansicht zeigt PID 1 und bis zu 1.024 weitere Prozesse. Wenn der Zugriff oder die Anzahl die Liste einschränkt, erscheint ein Hinweis. Bei fehlendem Direktzugriff können die Containeroptionen auf die ältere Momentaufnahme aus dem Linux-Konto zurückgreifen, sofern sie verfügbar ist. Sie zeigt bis zu 100 Einträge vom Öffnen der Optionen. Im Stoppdialog wird diese ältere Liste nie für eine Bestätigung verwendet.

### Vor dem Stopp oder Neustart

Die **Storage-APK** zeigt Gastname, PID und Terminalanzahl. Eine verbundene Gast-IDE musst du zuerst trennen. Die folgenden Erweiterungen sind im Quellcode auf `main-dev` nach dieser APK enthalten.

1. Öffne auf der Gastkarte **Container stoppen** oder **Container neu starten**. Prüfe Gastname und PID. AntiGem zeigt die noch offenen Terminals und benennt die über das IDE-Menü gestarteten Agenten. Darunter erscheinen laufende Run-Aufträge, Paket- und Werkzeuginstallationen, Dienstaktionen und die Kennworteinrichtung. Lass Installationen fertiglaufen.
2. Unter Ubuntu und Debian kannst du **Laufende systemd-Dienste anzeigen** antippen. Die Liste zeigt die zum Zeitpunkt der Abfrage laufenden Systemdienste. Öffne sie für eine neue Abfrage erneut. Bei OpenWrt gilt weiterhin der Schutz für laufende Router-Clients.
3. Unter **Prozesse** erscheint dieselbe Suche wie in den Containeroptionen. Ein Terminal kann mehrere Prozesse enthalten. Die Zahlen beider Ansichten lassen sich daher nicht addieren.
4. Bei aktiven Sitzungen, Programmen neben PID 1 oder einer unvollständigen Liste musst du das Beenden ausdrücklich bestätigen. **Aktualisieren** und Änderungen an den AntiGem-Aufgaben setzen das Häkchen zurück. Falls die Identität des Gasts oder eine führende Aufgabe gewechselt hat, bricht AntiGem vor dem Stopp ab. Prüfe dann die neue Liste. Mit **Abbrechen** bleibt alles geöffnet.

**Grenzen der Anzeige.** Ein von Hand gestartetes `codex` kann in der Prozessliste stehen, auch wenn AntiGem den Tab nur als Terminal kennt. Der Helfer liest keine Befehlszeilen oder Umgebungsvariablen. Kurzlebige Unterprozesse können sich während der Prüfung ändern. Ein Stopp beendet alle Programme in diesem Gast, einschließlich derer, die im Dialog fehlen.

### Ressourcengrenzen

**Neuer Gast** → Im Assistenten auf Seite 3 unter **Ressourcengrenzen** die Zeile **RAM · CPU · Swap** antippen. Vor der Installation die Zusammenfassung auf Seite 5 prüfen.

**Bestehender Gast** → Arbeit sichern, Gast stoppen, **Containeroptionen → Ressourcengrenzen** öffnen. Nach dem Speichern die Änderungen bestätigen und den Gast starten. Bei einem laufenden Gast zeigt dieselbe Seite die wirksamen und die gespeicherten Grenzen. Den runden Pfeil zur Aktualisierung verwenden.

| Einstellung | Wirkung im gewählten Gast |
|---|---|
| RAM | 256 bis 65536 MiB. Leer bedeutet keine eigene Obergrenze. Das Handy stellt weiterhin nur den tatsächlich verfügbaren Speicher bereit. Zu wenig RAM kann größere Gradle-Builds abbrechen. |
| Swap | Bei unterstütztem Kernel und gesetztem RAM-Limit lässt sich vorhandener Swap des Handys zusätzlich erlauben. Die Einstellung erzeugt keinen neuen Swap. Beim Leeren des RAM-Felds entfällt die Wahl für diesen Gast. |
| CPU-Kerne | Auf die erlaubten Kerne tippen. Die angegebenen MHz sind die Maximaltakte, die das Gerät meldet. Bei **Auswahl aufheben** verteilt Android die Arbeit wieder automatisch, auch auf später aktivierte Kerne. |
| CPU-Zeit | Wenn verfügbar, legen Plus und Minus die gesamte Rechenzeit in Schritten von einem halben Kern fest. `1,5 CPU` entspricht insgesamt dem Zeitbudget von anderthalb Kernen. Welche Kerne verwendet werden dürfen, entscheidet die Kernauswahl. |
| Prozess- und Threadlimit | Wenn verfügbar, 16 bis 4194304 oder leer für unbegrenzt. Auch die Threads von systemd, der IDE und des Compilers zählen. Eine zu niedrige Grenze kann den Start verhindern. |

**Beispiel für das S24 Ultra.** Mit den Kernen 0, 1 und 3 lautet die kompakte Anzeige `0-1,3`. Mit 1024 MiB RAM-Limit und ausgeschaltetem Swap meldete der Testgast 1 GiB und keinen zusätzlichen Swap. Bei der Auswahl 2, 4 und 5 blieb die Anzeige `2,4-5` auch nach dem Wechsel des Containertyps erhalten. CPU-Zeit und Prozessanzahl lassen sich auf dem getesteten Kernel nicht begrenzen.

Zum Gegencheck in der Shell **dieses Gasts** ausführen.

```sh
grep '^Cpus_allowed_list:' /proc/1/status /proc/self/status
cat /sys/fs/cgroup/memory.max /sys/fs/cgroup/memory.swap.max
```

Die letzten beiden Dateien gelten für die cgroup-v2-Speicherverwaltung auf dem Testgerät. Die Werte sind Bytes. `max` bedeutet keine Grenze an dieser Stelle. Die tatsächlich nutzbare Swap-Menge hängt weiterhin von Android ab. Zum Zurücksetzen den Gast stoppen, die Kernauswahl aufheben, das RAM-Feld leeren, etwaige weitere Grenzen entfernen und speichern.

### Containertyp

**Ein sudo-Passwort und der Containertyp haben verschiedene Aufgaben.** Für Paketinstallationen oder Dienste reicht in der Regel `sudo` im unprivilegierten Gast. Die Umstellung betrifft den ganzen Gast, einschließlich aller darin laufenden Programme. Für den normalen Betrieb empfehlen wir den unprivilegierten Typ.

| Typ | Linux-Konto und Projektzugriff |
|---|---|
| Unprivilegiert | Der Gast verwendet einen eigenen Benutzer-Namespace. Das verwaltete Konto hat UID 1000. Der Mount bildet den Android-Eigentümer von `~/projects` auf dieses Konto ab. |
| Privilegiert | Der Gast teilt den UID-Bereich mit Android. Gast-Root hat mehr Zugriff auf das Gerät. Nur für vertrauenswürdige Systeme verwenden. Das verwaltete Konto erhält die UID des Projektbesitzers, auf dem Testgerät 10459. Die zusätzlichen Einstellungen für Hardware, SELinux oder den Host-Netzwerkstack bleiben ausgeschaltet. |

1. Wichtige Daten extern sichern. Arbeit speichern, IDE-Verbindung trennen und den gewünschten Gast stoppen. In **Containeroptionen → Containertyp** das Ziel und den verfügbaren Platz prüfen. Der Wechsel ist für verwaltete ext4-Abbilder mit passender Kontozuordnung und unterstütztem Kernel verfügbar. Verzeichnisgäste bleiben unverändert.
2. **Auf privilegiert umstellen** oder **Auf unprivilegiert umstellen** antippen. Den Gastnamen exakt eingeben. AntiGem benötigt zusätzlich ungefähr den belegten Platz des Abbilds und prüft auf mindestens 512 MiB Reserve. Das Telefon während der Umstellung eingeschaltet lassen.
3. AntiGem prüft eine Kopie des gestoppten Abbilds. Nur diese Kopie wird ohne externe Freigaben eingehängt. Dort passt AntiGem die Konto- und Gruppen-IDs an. Eine bereits belegte Ziel-ID oder eine mehrdeutige Rechtezuordnung kann den Wechsel verhindern. Programme mit fest hinterlegten numerischen IDs nach dem Wechsel überprüfen.
4. Nach Erfolg den Gast selbst starten. Mit `id`, `cat /proc/1/comm`, dem Schreibtest für Projekte und dem IDE-Test prüfen. Eine neue Shell öffnen. Dateien in `~/projects` bleiben gemeinsam und behalten ihren Android-Eigentümer.
5. Unter **Containertyp** bleibt das Original mit seiner Konfiguration und einer eventuell schon vorhandenen lokalen Sicherung verfügbar. **Zum Original zurückkehren** prüft die gespeicherte Prüfsumme und stellt den vorigen Stand wieder aktiv. Änderungen innerhalb der umgestellten Installation sind danach nicht mehr verfügbar. Projekte und andere externe Freigaben behalten ihren aktuellen Stand.
6. Erst nach erfolgreicher Prüfung **Vorige Kopie löschen** oder nach der Rückkehr **Arbeitskopie löschen** wählen. Das entfernt auch eine eventuell darin enthaltene lokale Sicherung. Ein weiterer Typwechsel ist erst möglich, wenn dieser Platz frei ist. Wenn AntiGem nach einem Abbruch eine ungenutzte Arbeitskopie meldet, zuerst den aktiven Stand prüfen und dann die Arbeitskopie bei gestopptem Gast entfernen.

### Netzwerkmodus

Unter **Containeroptionen → System und Netzwerk** ist die Ansicht im laufenden Gast schreibgeschützt. Für Änderungen den Gast stoppen, Modus wählen, die Zusammenfassung beim Speichern prüfen und den Gast starten. Der Typ und die Freigaben bleiben erhalten.

| Einstellung | Verhalten nach dem Gaststart |
|---|---|
| NAT | Standard für neue Gäste. Eigener Netzwerkstack mit privater Adresse und Verbindung über Android. Die Gastadresse kann sich nach der Rückkehr aus dem Offline-Modus ändern. |
| Gateway · OpenWrt | Der gewählte Router liefert Adresse und DNS. Nur diesem Router zugeordnete Clients teilen sein LAN. |
| Offline | Nur Loopback. Das lokale Terminal und die Projektfreigabe bleiben nutzbar. Es gibt keine externen Verbindungen aus dem Gast. Downloads, LAN-Zugriffe und externe Paketquellen sind damit nicht verfügbar. |
| IPv6 im Gast aktivieren | Steuert IPv6 im Netzwerk-Namespace des Gasts. Unter NAT ist die Option von der IPv6-NAT-Unterstützung der Engine abhängig. |

In der Gast-Shell zeigen `ip -brief addr`, `ip route` und `ip -6 route show default` die tatsächliche Konfiguration. Im Offline-Modus können zusätzliche virtuelle Interfaces mit dem Zustand `DOWN` erscheinen. Andere Apps und Systeme mit Zugriff auf die gemeinsamen Projekte behalten ihre eigenen Netzwerkverbindungen.

### OpenWrt als Gateway

**Was du damit bekommst.** Dein Handy betreibt einen virtuellen Router. Ein zugewiesener Ubuntu- oder Debian-Gast nutzt ihn als Standardgateway. Das Handy selbst, der Hotspot und die Internetverbindung anderer Android-Apps behalten ihre bisherigen Einstellungen. Auch die Auswahl der Arbeitsumgebung bleibt bestehen.

1. **Router anlegen.** Unter **Wo Agenten laufen → Droidspaces → Container erstellen** nach `OpenWrt` suchen. Den Eintrag **OpenWrt 24.10 - Minimal (iptables-legacy)** aus dem Droidspaces-Katalog wählen. Dahinter steckt das [ARM64-Abbild 24.10.7 von Droidspaces](https://github.com/Droidspaces/Droidspaces-rootfs-builder/releases/tag/v20261220-041516). Wenn der Katalog das Abbild nicht mehr aufführt, zeigt AntiGem es als **OpenWrt 24.10.7 · fw3** an. Den vorgeschlagenen Namen `openwrt-2410` oder einen freien Namen verwenden. Der Assistent schlägt ein mitwachsendes ext4-Abbild mit 4 GiB Obergrenze vor. Nach der Installation bleibt der Router gestoppt.
2. **Client zuweisen.** Arbeit im gewünschten Ubuntu- oder Debian-Gast sichern, diesen stoppen und **Containeroptionen → System und Netzwerk → Gateway · OpenWrt** wählen. Bei mehreren Routern den gewünschten Namen antippen und speichern. Für neue Gäste ist dieselbe Auswahl auf Seite 3 des Assistenten verfügbar. Ist die Wahl gesperrt, zuerst unter **NAT und Ports** die Portregeln entfernen, die Internetverbindung auf automatisch zurücksetzen und diese Änderungen speichern. Eigene DNS-Einträge und die bisherige NAT-Adresse des Clients entfallen beim Wechsel.
3. **Starten.** Zuerst OpenWrt starten und auf `procd` warten. Danach den Client starten. Solange der Router fehlt, verweigert AntiGem den Clientstart. Ein Ausfall löst keinen automatischen Wechsel zu direktem NAT aus.
4. **Verbindung prüfen.** Unter **Containeroptionen** auf **Aktualisieren** tippen. Ab dem nächsten Build nach Beta 4 zeigt der Router WAN und LAN getrennt an. Beim Client muss die Gateway-Adresse zur LAN-Adresse des Routers passen. Nach dem Start kann die Vergabe durch DHCP einige Sekunden dauern. Bei einem Strich erneut aktualisieren. Die Liste der laufenden Gäste zeigt die Zuordnung auch während eines Verbindungsabbruchs. In der **OpenWrt-Konsole** zeigen `ubus call system board`, `ip -4 route` und `cat /tmp/dhcp.leases` das System, die Routen und die vergebenen Adressen. Im Client zeigt `ip -4 route show default` das aktuelle Gateway. Für einen externen Test eignet sich `curl -4I https://example.org`, falls curl installiert ist.
5. **Beenden oder zurück zu NAT.** Zuerst alle verbundenen Clients stoppen, dann den Router. Erst danach beim gewünschten Client wieder **NAT** wählen und speichern. Frühere eigene DNS-Einträge, feste Adressen und Weiterleitungen bei Bedarf neu setzen. AntiGem schützt die letzte Zuordnung, bis die Engine die zugehörige Brücke beim Routerstopp entfernt hat.

**Netzwerk.** OpenWrt nutzt Android-NAT als WAN über `eth0`. Der erste Client verbindet das LAN `lan` über `eth1`. Die private Brücke heißt `ag-lan-` gefolgt von acht aus dem Routernamen abgeleiteten Zeichen. OpenWrt übernimmt DHCP und DNS. Die LAN-Adresse ist standardmäßig `192.168.41.1/24`. Gäste im selben LAN können miteinander kommunizieren. Jeder Router erhält ein eigenes LAN, auch wenn beide dieselbe Standardadresse nutzen. Weder WLAN noch USB werden in dieses LAN eingebunden. Für den ersten Versuch die Vorgaben für die Schnittstellen und das LAN beibehalten. [Im Gerätetest](antigem-teststand.md#openwrt-als-gateway) funktionierten IPv4 und IPv6 innerhalb des LANs sowie IPv4 ins Internet. Für externes IPv6 braucht bereits das Handy eine funktionierende IPv6-Verbindung über den gewählten Internetzugang.

**Zugriff.** Jeder Router läuft unprivilegiert. Die lokale Konsole öffnet `ash` als Root im Benutzer-Namespace des Routers. Zum Verwalten dienen `uci` und `opkg`. Beim Schließen der Konsole läuft OpenWrt weiter. Das Root-Passwort ist gesperrt. SSH und Weboberfläche starten standardmäßig nicht. Das Droidspaces-Abbild kann bei eingeschränktem `mknod` die zusätzliche Dienstisolierung über `ujail` abschalten. Der Router erhält keine Android-Ordner, Projekte oder Portweiterleitungen. Er steht weder als Agentenziel noch als IDE- oder Build-Umgebung zur Auswahl. Vor Änderungen im Gast empfiehlt sich eine lokale Sicherung des gestoppten Abbilds.

### NAT und Ports

Unter **Where agents run → Droidspaces-Engine → Gast → Containeroptionen → NAT und Ports** siehst du die gespeicherte Adresse, die [Internetverbindung](#internetverbindung-auswählen) und die Regeln. Beim laufenden Gast ist die Seite schreibgeschützt. Für Änderungen zuerst deine Arbeit sichern, den Gast stoppen und prüfen, ob unter **System und Netzwerk** der Modus NAT gewählt ist.

1. **Adresse wählen.** Die Engine speichert auch automatisch vergebene Adressen. Du kannst den angezeigten Wert behalten, eine freie Adresse wie `172.29.2.15` eintragen oder das Feld mit dem Kreuz leeren. Bei einem leeren Feld schlägt die Engine beim nächsten Start selbst eine Adresse vor und speichert sie. Das kann dieselbe sein wie zuvor. Der AntiGem-Build verwendet `172.29.x.y`, beide letzten Zahlen müssen jeweils zwischen 1 und 254 liegen.
2. **Dienst auswählen.** Tippe auf **Weiterleitung hinzufügen**. Wähle **IPv4** oder **IPv6** und dann **TCP** oder **UDP**. Für einen Webserver mit IPv4 wählst du zum Beispiel TCP, am Handy `8080` und im Gast `80`. Die Weiterleitung startet keinen Webserver.
3. **Bei Bedarf mehrere Ports zuordnen.** Aktiviere **Portbereich**. Trage unter **Von** und **Bis** die beiden Handy-Ports ein. Das erste Ziel im Gast genügt. Bleibt das Zielfeld leer, übernimmt AntiGem dieselben Portnummern. Prüfe die Vorschau, bevor du den Eintrag hinzufügst.
4. **Speichern und starten.** Prüfe, welche Regeln wegfallen (−) oder hinzukommen (+). Bestätige neue Freigaben mit dem exakten Gastnamen. Erst der nächste Gaststart aktiviert die gespeicherten Regeln. Bei einem IPv4-Webserver auf der Gastadresse öffnest du am Handy `http://127.0.0.1:8080`.

| Eingabe am Handy | Erstes Ziel im Gast | Ergebnis | Belegte Plätze |
|---|---|---|---|
| TCP · IPv4 · 8080 | 80 | 8080 → 80 | 1 |
| UDP · IPv6 · 9000–9002 | leer | 9000 → 9000, 9001 → 9001, 9002 → 9002 | 3 |
| TCP · IPv6 · 8080–8082 | 80 | 8080 → 80, 8081 → 81, 8082 → 82 | 3 |

**Bearbeiten und entfernen.** Direkt aufeinanderfolgende Paare mit demselben Protokoll und derselben IP-Version erscheinen zusammen, wenn beide Portnummern jeweils um eins steigen. Das gilt auch für früher einzeln eingetragene Regeln. Der Stift und der Papierkorb betreffen die ganze angezeigte Zeile. Möchtest du nur den mittleren Port freigeben, ändere die Zeile in einen Einzelport. Möchtest du nur den mittleren entfernen, trage die beiden verbleibenden Teile getrennt ein. Prüfe die Änderungen vor dem Speichern. Für den Offline-Modus zuerst alle Weiterleitungen entfernen, die automatische Internetverbindung auswählen und speichern.

#### IPv6 und Erreichbarkeit

Unter **System und Netzwerk** muss **IPv6 im Gast aktivieren** eingeschaltet sein. Im Installationsassistenten findest du die Einstellung unter **Konfiguration**. AntiGem prüft zusätzlich die IPv6-NAT-Unterstützung der Engine, `ip6tables` und die Android-Filter `addrtype`, `DNAT` und `MASQUERADE`. Fehlen sie etwa nach einem Kernelwechsel, bleiben die Einträge sichtbar. Entferne alle IPv6-Regeln oder stelle die Unterstützung wieder her. Auch vor dem Abschalten von IPv6 müssen die zugehörigen Regeln weg.

- **IPv4** unterstützt zusätzlich den Zugriff vom Handy über `127.0.0.1`. Die Engine schaltet dafür `net.ipv4.conf.all.route_localnet` ein. Nach dem Gaststopp entfernt sie die Portregeln. Der geräteweite Schalter kann aktiv bleiben, weil auch andere Dienste ihn benutzen können.
- **IPv6** verwendet eingehende Pakete an eine erreichbare IPv6-Adresse des Handys. Der Gast braucht eine IPv6-Adresse und einen Dienst, der dort lauscht. Teste von einem zweiten Gerät aus, etwa im selben WLAN. Für einen Webserver mit Port 8080 lautet die Form `http://[IPv6-Adresse-des-Handys]:8080/`. Die Engine hat für `::1` keine lokale Weiterleitung.
- **Zugriff von außen.** Andere Geräte können freigegebene Dienste erreichen, soweit Routing und Firewall das zulassen. Die Auswahl der ausgehenden Internetverbindung begrenzt den eingehenden Zugriff nicht auf dieses Netz. Gib nur dafür vorgesehene und abgesicherte Dienste frei.

#### Grenzen und Konflikte

Jeder Gast hat **32 Plätze** für alle Weiterleitungen zusammen. Die Grenzen sind 1 und 65535. Jeder weitergeleitete Port belegt einen Platz pro Protokoll und IP-Version. AntiGem speichert [eindeutige Einzelpaare](antigem-droidspaces-plan.md#portbereiche-und-ipv6-in-schritt-8). So landet auch bei verschobenen Bereichen jeder Port auf genau seinem Ziel.

Innerhalb derselben Kombination aus IP-Version und Protokoll darf weder der Handy-Port noch der Gast-Port doppelt vorkommen. Verschiedene Gäste dürfen denselben Gast-Port verwenden. AntiGem prüft beim Speichern der Netzänderung und beim Start andere verwaltete Gäste einschließlich gestoppter Gäste sowie die belegten Android-Ports. Ein IPv6-Socket kann auch IPv4 annehmen und deshalb eine IPv4-Freigabe blockieren. Android-Apps können Ports nach der Prüfung neu belegen. Fremde Firewallregeln und die tatsächliche Erreichbarkeit über das LAN sind separat zu prüfen.

Bei einer Rückkehr zum ursprünglichen Containertyp gelten die ursprünglichen Einstellungen samt Portregeln. Prüfe deshalb auch dann die Bestätigung. Hat ein anderes Werkzeug bereits kompakte Bereichsregeln wie `8000-8099:80-179/tcp` direkt in der Engine gespeichert, lässt AntiGem diese unverändert. Sie können die Bearbeitung des Netzwerks und die Prüfung vor dem Start blockieren.

#### Internetverbindung auswählen

Die **Gastadresse** bestimmt, unter welcher privaten Adresse der Gast erreichbar ist. Die **Internetverbindung** legt fest, welche Schnittstellen des Handys die Engine für ausgehenden Verkehr berücksichtigen soll. Beide Einstellungen haben eine eigene Automatik.

1. Im Assistenten auf Seite 3 **Konfiguration → NAT und Ports** aufklappen. Für ein bestehendes System den Gast stoppen und **Containeroptionen → NAT und Ports** öffnen.
2. Unter **Internetverbindung** auf **Schnittstellen auswählen** tippen. AntiGem fragt die Standardrouten des Handys ab. Neben jedem Namen steht, ob Android gerade eine IPv4- oder IPv6-Route meldet. Der Pfeil zum Aktualisieren liest die Routen neu und behält deine Auswahl.
3. Für WLAN auf `wlan0` tippen, sofern dieses Gerät deine WLAN-Verbindung verwendet. Optional unter **Name oder Muster** eine weitere Schnittstelle eintragen und **Hinzufügen** wählen. Die Pfeile verschieben sie in der Reihenfolge. Das Kreuz entfernt einen Eintrag. **Automatisch auswählen** leert die Liste.
4. Mit **Fertig** in den Entwurf übernehmen. Im bestehenden Gast **Speichern** und die Reihenfolge bestätigen. Im Assistenten die Installationsübersicht auf Seite 5 prüfen. Die gespeicherte Auswahl wirkt beim nächsten Start.
5. Beim laufenden Gast zeigt **Schnittstellen anzeigen** die gespeicherte Reihenfolge und die gerade gemeldeten Routen. Dort kannst du auch neu abfragen. Die Engine meldet in ihrem Status keine aktive Ausgangsschnittstelle. Eine Standardroute allein belegt keinen Internetzugriff.

| Auswahl | Was passiert |
|---|---|
| Leere Liste | Die Engine bestimmt die Verbindung automatisch. Das ist die Voreinstellung. |
| `wlan0` | Nur diese Schnittstelle ist ausgewählt. Wenn die Engine sie nicht verwenden kann, wählt sie keine andere. Für einen Gast ganz ohne externe Verbindung verwende **Offline**. |
| `wlan0 → eth0` | Die Engine versucht bei IPv4 zunächst WLAN, dann Ethernet. Kann sie keine IPv4-Route verwenden und ist IPv6-NAT aktiv, probiert sie dieselbe Reihenfolge für IPv6. Eine passende IPv4-Route kann dadurch vor einer weiter oben stehenden reinen IPv6-Route zum Zug kommen. |
| `wlan?` | `?` passt auf ein einzelnes Zeichen, etwa die Ziffer in `wlan0`. `*` steht für beliebig viele Zeichen. So kann `rmnet*` mehrere Mobilfunkschnittstellen erfassen. Darunter können Anschlüsse für interne Mobilfunkdienste sein. Eine Auswahl kann mobile Daten verbrauchen. |

**Bei fehlender Schnittstelle.** Ein vorübergehend fehlender Name bleibt gespeichert. Du kannst ihn per Hand eintragen, auch wenn gerade kein Kabel steckt. Die App akzeptiert bis zu 32 verschiedene Einträge mit je 1 bis 15 Zeichen aus `A–Z a–z 0–9 _ . - * ?`. Einträge sind groß- und kleinschreibungsabhängig. `.` und `..` sind ungültig. Eine leere manuelle Liste schaltet zurück auf Automatik. Für **Offline** zuerst die Automatik wählen und alle Portweiterleitungen entfernen. Bei einem vorhandenen Gast die Änderung zuerst speichern.

**Mehrere NAT-Gäste.** Die Android-Regeln der eingebetteten Engine beziehen sich auf das gemeinsame Gastnetz. Du kannst für gestoppte Gäste verschiedene Listen speichern. Wenn zwei NAT-Gäste gleichzeitig laufen sollen, verwende für beide die Automatik oder dieselben Einträge in derselben Reihenfolge. Andernfalls meldet AntiGem vor dem Start des zweiten Gasts einen Konflikt. Offline-Gäste nehmen an dieser Prüfung nicht teil. Ein Wechsel des Containertyps übernimmt die Liste. Eine Rückkehr zur vorherigen Kopie bringt deren frühere Auswahl zurück.

[Technik, Geräteprüfung und Grenzen](antigem-droidspaces-plan.md#nat-verbindung-pro-gast)

### systemd-Dienste

1. Unter **Where agents run → Droidspaces-Engine → Gast → Containeroptionen → systemd-Dienste** das Ziel oben prüfen. Die Anzeige nennt Linux-Konto, Gast und PID. Der Eintrag erscheint bei laufenden, verwalteten systemd-Gästen mit passendem Konto und zugeordnetem Projektordner. Der aktuelle IDE-Workspace spielt dabei keine Rolle.
2. Einen Namen wie `ssh` oder einen Teil der Beschreibung suchen. Die Zahlen in der waagerecht verschiebbaren Filterleiste beziehen sich auf die Suche. Installierte und geladene Dienste erscheinen gemeinsam. Für noch nicht geladene Dienste liefert die Liste oft nur den Namen. Vorlagen wie `getty@.service` erfordern eine konkrete Instanz.
3. Den Dienst antippen. Die Detailansicht fragt den aktuellen Zustand, die Dienstdatei, letzte Ergebnisse, Abhängigkeiten und, soweit verfügbar, PID und RAM ab. Die Übersicht und die Details laufen ohne Passwort. Der runde Pfeil fragt den aktuellen Stand erneut ab.
4. Die gewünschte Aktion antippen, Ziel und Auswirkungen prüfen und **Privates Terminal öffnen** wählen. Das sudo-Passwort des Linux-Kontos im Gast eingeben. Bei Bedarf vorher auf der Gastkarte einrichten. Nach dem Schließen des Terminals liest AntiGem den Zustand neu ein. Abbrechen kann einen bereits von systemd angenommenen Auftrag nicht zurücknehmen.

| Aktion | Was passiert |
|---|---|
| Starten, stoppen oder neu starten | Ändert den laufenden Dienst. Ein Stopp kann Verbindungen oder andere Dienste unterbrechen. Die Einstellung für den Autostart bleibt erhalten. |
| Konfiguration neu laden | Erscheint bei einem laufenden Dienst, der diese Aktion unterstützt. |
| Autostart aktivieren oder deaktivieren | Gilt für den Start des Gasts. Ein laufender Dienst läuft beim Deaktivieren weiter. Abhängigkeiten, Timer oder Sockets können einen Dienst auch ohne Autostart aktivieren. |
| Fehlerstatus zurücksetzen | Löscht die Fehlermarkierung und setzt den Neustartzähler zurück. Die Fehlerursache muss gegebenenfalls separat behoben werden. |
| Dienst sperren oder Sperre aufheben | Eine Sperre verhindert auch Starts durch andere Dienste. AntiGem bietet das Sperren nur bei gestoppten oder fehlgeschlagenen, deaktivierten oder statischen Systemdiensten an. Eigene Dienstdateien unter `/etc` bleiben erhalten. |
| Protokoll anzeigen | Zeigt die letzten 25, 100 oder 250 Zeilen des Dienstes seit dem letzten Gaststart. Protokolle können vertrauliche Informationen enthalten. Das Terminal erscheint weder in der Sitzungsliste noch als Agentenwerkzeug. |

Ein bereits laufender Dienst mit dem Zustand `active / exited` hat seine Aufgabe häufig schon abgeschlossen. Der Filter für laufende Dienste zählt nur `active / running`. Der Filter **Statisch** umfasst auch indirekt aktivierte, generierte und temporäre Dienste ohne gewöhnlichen Autostartschalter.

### Freigaben

Das gesamte `~/projects` bleibt an das bei der Einrichtung gewählte AntiGem-Linux gebunden. Wer im Gast dort Dateien löscht, löscht sie auch im Chroot. Die angezeigte Quelle und das Ziel `/home/ubuntu/projects` oder `/home/debian/projects` helfen beim Vergleich.

**Android-Vorgaben.** Für Lesezugriff auf den gemeinsamen Speicher `/sdcard` auswählen. Für einzelne Ordner die gewünschten Häkchen setzen. Für **Download** ist das Ziel zum Beispiel `/mnt/Download`. Die erste Einzelauswahl entfernt das Häkchen bei `/sdcard`. Die vorgegebenen Freigaben bleiben schreibgeschützt.

#### Eigene Bind-Mounts

**Beispiel.** Der Gast soll nur den Ordner `Download/My Music` lesen. Alle Dateien bleiben am bisherigen Speicherort auf dem Handy.

1. Im **Installationsassistenten → Konfiguration → Freigaben** die Projektzeile aufklappen. Für ein bestehendes System den Gast stoppen und **Containeroptionen → Freigaben** öffnen.
2. Unter **Eigene Bind-Mounts → Ordner hinzufügen** den Ordner mit der Android-Auswahl suchen oder `/sdcard/Download/My Music` eingeben. AntiGem zeigt den vollständigen Android-Pfad `/storage/emulated/0/Download/My Music` an. Eine Cloud-Adresse ist kein lokaler Ordner.
3. Als Gastziel zum Beispiel `/mnt/music` wählen. Vorhandene Inhalte dort sind während der Einbindung verdeckt. **Schreibgeschützt** aktiviert lassen. Vor dem Hinzufügen prüfen, welche Häkchen diese Auswahl ersetzt. Bei einem Unterordner von Download entfällt eine gleichzeitig ausgewählte Freigabe für ganz `/sdcard` oder `/mnt/Download`. Andere Ziele wie `/mnt/Pictures` bleiben erhalten.
4. **Hinzufügen** speichert zunächst nur den Entwurf. In den Containeroptionen **Speichern** wählen und die Änderungen prüfen. Im Assistenten stehen sie auf Seite 5. Für neue oder geänderte beschreibbare Einträge den Gastnamen eintippen. Der Gast darf bei Schreibzugriff die Originaldateien ändern und löschen.
5. Gast starten und **Freigaben** erneut öffnen. Die App prüft Einhängepunkt, sichtbare Besitzer-UID und die Rechte des normalen Gastkontos. Mit `ls -ldn "/mnt/music"` kannst du die UID in der Shell vergleichen. Die Anzeige allein garantiert keinen Schreibzugriff auf jede Datei.
6. Zum Bearbeiten oder Trennen den Gast wieder stoppen. **Freigabe entfernen** und **Speichern** wählen. Die Quelldateien bleiben erhalten. Eine zuvor ersetzte umfassendere Vorgabe wird nicht automatisch wieder aktiviert.

**Besitzer zuordnen.** Bei einem unprivilegierten Gast und passender Kernelunterstützung kannst du eine Gast-UID von 0 bis 65535 anfordern. Für den normalen Benutzer ist es meistens 1000. Die Option verändert den Besitzer auf dem Handy nicht. Beim Wechsel zu privilegiert entfallen solche Zuordnungen. Die Rückkehr zur vorherigen Kopie stellt die darin gespeicherten Zuordnungen wieder her.

Beim Gerätetest unter Android blieb die sichtbare UID im unprivilegierten Gast für den FUSE-Ordner bei 65534. Der normale Benutzer konnte im beschreibbaren Ordner trotzdem eine Datei anlegen. Beim schreibgeschützten Ordner verweigerte der Kernel den Schreibversuch. Prüfe deshalb den **Zugriff** und die UID getrennt. Android kann beide weiter einschränken.

**Grenzen.** Bis zu 16 eigene Einträge mit zusammen 1400 Byte für Pfade und Optionen. Die Quellen müssen vorhandene lokale Unterordner im gemeinsamen Hauptspeicher oder auf einer Speicherkarte mit einer Kennung wie `ABCD-1234` sein. Außer `Android/media` bleiben die Unterordner von `Android` für eigene Einträge gesperrt. Ziele liegen unter `/mnt`, `/media` oder `/srv`. Verschachtelte Freigaben, symbolische Links im Quellpfad, relative Pfade, Kommas, Doppelpunkte und Steuerzeichen sind ausgeschlossen. Fehlt vor dem Start eine Quelle, Speicher wieder verbinden oder die Freigabe im gestoppten Gast ändern. Lokale Abbildsicherungen enthalten keine extern eingebundenen Dateien.

### Gastspeicher ändern

Unter **Wo Agenten laufen → Droidspaces → Gast → Containeroptionen → Speicher und Sicherungen** kannst du ein vorhandenes Ubuntu, Debian oder OpenWrt vergrößern, verkleinern oder in ein Verzeichnis verschieben. Der Gast behält seinen Namen, sein Konto, seinen Containertyp, seine Netzwerkkonfiguration und seine Freigaben.

1. Sichere wichtige Dateien und den gemeinsamen Projektordner separat. Beende die Arbeit im Gast, trenne gegebenenfalls die IDE und stoppe den Gast.
2. Tippe auf **Gastspeicher ändern**. Für ein ext4-Abbild gib eine ganze Zahl von 4 bis 512 GiB ein. Für einen Wechsel vom Abbild ins Verzeichnis aktiviere **Verzeichnis ohne Abbild**. Von dort kannst du später wieder ein Abbild erstellen.
3. Überprüfe das Ziel, gib den Namen des Gasts exakt ein und wähle **Kopieren und wechseln**. Lass AntiGem bis zur Abschlussmeldung geöffnet. Das Kopieren und erneute Lesen kann bei großen Systemen einige Zeit dauern.
4. Starte den Gast und prüfe deine Werkzeuge, Konten und Projekte. Die Ausgabe von `df -h /` zeigt den Platz des eingebundenen Dateisystems. Ein ext4-Abbild braucht selbst etwas Platz für die Verwaltung. Bei einem Verzeichnis gilt der freie Speicher des Telefons.
5. Wenn alles stimmt, stoppe den Gast und wähle **Vorige Kopie löschen**. Möchtest du zurück, wähle **Zum Original zurückkehren**. Diese Aktion aktiviert den früheren Stand samt Einstellungen und lokaler Abbildsicherung. Spätere Änderungen im Gast sind dann nicht mehr aktiv. Geteilte Projektdateien bleiben auf dem neuesten Stand. Nach der Prüfung kannst du die übrig gebliebene Arbeitskopie löschen.

**Platzbedarf.** Beispiel für 64 auf 32 GiB. Das neue Dateisystem muss alle Dateien und Metadaten aufnehmen können. Die angezeigte Belegung des bisherigen Abbilds liefert nur einen Anhaltspunkt. AntiGem erstellt ein neues, mit seinen Daten wachsendes Abbild, prüft während des Kopierens auf 512 MiB freien Platz im Telefonspeicher und vergleicht den fertigen Inhalt mit der Quelle. Bei Platzmangel bleibt das Original ausgewählt. Prüfe vor dem nächsten Versuch, ob eine ungenutzte Arbeitskopie Platz belegt.

**Rückkehrplatz.** Der Speicherwechsel und der [Wechsel des Containertyps](#containertyp) verwenden denselben Platz für die frühere Installation. Solange er belegt ist, bleibt der nächste Wechsel gesperrt. Eine vorhandene lokale Abbildsicherung bleibt beim Original und wird mit ihm gelöscht. Für eine unabhängige Kopie vorher ein [Archiv exportieren](#portable-droidspaces-sicherung).

**Verzeichnisbetrieb.** Wie bei der Installation erhält die Gruppe des abgebildeten Root-Kontos bei einem unprivilegierten Verzeichnisgast das Recht, die Engine-Verzeichnisse zu durchqueren. Die Gruppe darf deren Inhalt weder auflisten noch ändern. Eine lokale Abbildsicherung und ein Wechsel des Containertyps erfordern ein ext4-Abbild. Der Export in eine Archivdatei funktioniert auch aus einem Verzeichnis.

### Sicherung und Wiederherstellung

**Jeder Image-Gast hat einen lokalen Sicherungsplatz.** Das Abbild enthält die Linux-Konten, private Daten, installierte Programme und alle Dateien innerhalb des Gastdateisystems. Die Konfiguration und extern eingebundene Ordner wie `~/projects` und `/sdcard` bleiben beim Wiederherstellen auf ihrem aktuellen Stand. Sichere Projekte zusätzlich. Die lokale Kopie kann bei einem Verlust des Handys oder des gesamten Gastverzeichnisses ebenfalls verloren gehen.

1. Den Gast stoppen und **Containeroptionen → Speicher und Sicherungen → Sicherung und Wiederherstellung** öffnen. Der belegte Platz auf dem Handy kann viel kleiner als die maximal mögliche Abbildgröße sein. Für den Vorgang braucht es Platz für eine weitere Kopie.
2. **Sicherung erstellen** wählen, bestätigen und die App geöffnet lassen. Erst nach der Prüfung erscheinen Datum und Größe. Für das Ersetzen einer vorhandenen Sicherung den exakten Containernamen eintippen.
3. Zum Zurücksetzen **Linux wiederherstellen** wählen. Dabei gehen nach der Sicherung im Gast entstandene Änderungen verloren. Namen eingeben, bestätigen und erst nach Erfolg wieder starten. Die Sicherung bleibt erhalten.
4. **Sicherung löschen** entfernt nach Namensbestätigung nur die lokale Kopie. Der Container bleibt bestehen.

Der Helfer aus der APK arbeitet im privaten Gastverzeichnis. Er sperrt den Start in AntiGem, prüft Zustand und Abbild vor dem Austausch erneut und kopiert nur belegte Bereiche. Die Kopie `.antigem-rootfs.v1` enthält am Ende eine Prüfsumme. Sie ist für die Wiederherstellung desselben Gasts vorgesehen und enthält sensible Daten. Verzeichnisinstallationen erhalten keine Abbildaktionen. Für den Wechsel auf ein anderes Gerät gibt es eine eigene Archivfunktion.

### Portable Droidspaces-Sicherung

Die lokale Kopie bleibt für das Zurücksetzen desselben Gasts erhalten. Eine Archivdatei lässt sich unter einem neuen Namen auf demselben Gerät einlesen. Das Format ist auch für die Übertragung auf ein anderes kompatibles ARM64-Gerät mit der AntiGem-Engine vorgesehen. Dieser Gerätewechsel steht als Test noch aus.

1. Speichere deine Arbeit, trenne bei Bedarf den IDE-Workspace und stoppe den Gast.
2. Öffne **Containeroptionen → Speicher und Sicherungen → Archiv exportieren**.
3. Wähle das Dateiformat und die Stufe. Tippe auf **Speicherort auswählen** und halte AntiGem bis zur Abschlussmeldung geöffnet. Das Ziel muss große Dateien unterstützen.
4. Sichere **`~/projects` separat**. Die Sicherung enthält Linux-Dateien, Konten, private Home-Verzeichnisse und installierte Werkzeuge. Android-Ordner, die Inhalte von Freigaben, die lokale Abbildkopie sowie virtuelle Verzeichnisse wie `/proc` und `/sys` bleiben draußen.

| Format | Voreinstellung | Wofür eignet es sich? |
|---|---|---|
| `.tar.gz` | Stufe 6 | Regelmäßige Sicherungen. Für einen schnelleren Export eine niedrigere Stufe wählen. |
| `.tar.xz` | Stufe 3 | Wenn eine kleinere Datei wichtig ist. Hohe Stufen kosten Zeit und RAM. Die Schätzung gilt für den Kompressor allein. Reicht der Speicher der App nicht aus, bleibt der Export auf dieser Stufe gesperrt. |

Der Regler reicht bei beiden Formaten von 1 bis 9. Während der Übertragung kannst du mit **Abbrechen** aussteigen. Beim abschließenden Speichern ist der Abbruch gesperrt. Die App komprimiert während des Lesens. Sie braucht keine vollständige unkomprimierte Zwischenkopie.

**Das Archiv ist unverschlüsselt.** Es kann private SSH-Schlüssel, Zugangsdaten, Anwendungsdaten und Rechnerkennungen enthalten. Bewahre es geschützt auf. Die eingebaute SHA-256-Prüfung kann Beschädigungen erkennen. Sie bestätigt keine vertrauenswürdige Herkunft.

**Wiederherstellen**

1. Unter **Where agents run** oder **Manage Workspace** auf der Droidspaces-Karte **Archiv importieren** wählen. Das geht auch ohne bereits installierten Gast. Für Ubuntu und Debian muss ein verwendbarer lokaler Projektordner eingerichtet sein.
2. Ein mit dieser AntiGem-Droidspaces-Funktion erzeugtes Archiv auswählen. Das Dateiformat erkennt die App am Inhalt. Chroot-Sicherungen, Katalogabbilder und Exporte der separaten Droidspaces-App besitzen einen anderen Aufbau.
3. Profil, neuen Namen und Abbildgröße prüfen. Eine vorhandene Installation bleibt erhalten. Bei einem Konflikt schlägt AntiGem einen freien Namen vor. Das neue mitwachsende ext4-Abbild darf 4 bis 512 GiB groß sein. Auf dem Handy muss Platz für die entpackten Daten und eine Reserve von 512 MiB bleiben.
4. Bei vertrauter Quelle das Häkchen setzen und **Als neuen Container importieren** wählen. Erst nach vollständiger Prüfung erscheint der neue Gast. Er bleibt **gestoppt und unprivilegiert**. Bei einer privilegierten Quelle prüft der Helfer die Zuordnung der Konten und bricht bei Konflikten ab.
5. Vor dem ersten Start die Einstellungen prüfen. Die Kopie erhält NAT und einen neuen Containernamen. Zusätzliche Freigaben, Portregeln und Gateway-Zuordnungen werden nicht übernommen. Ubuntu und Debian bekommen beim Start Schreibzugriff auf den im Dialog angezeigten Projektordner des Zielgeräts. OpenWrt erhält keinen Projektordner. Eigene Einstellungen **innerhalb** von OpenWrt gehören zum Dateisystem und bleiben erhalten.

[Gerätetests und offene Prüfungen](antigem-teststand.md#portable-droidspaces-sicherung)

## Einen weiteren Gast erstellen

**Vor dem ersten Start die Projekte sichern.** Ein neuer Ubuntu- oder Debian-Gast kann das gesamte `~/projects` des ausgewählten Ubuntu-Chroot lesen, ändern und löschen. Die Linux-Systeme haben eigene Benutzer, Systemdateien und Paketdatenbanken. Ihre gemeinsamen Projekte liegen außerhalb des Abbilds.

Für den Router gilt die [eigene Anleitung](#openwrt-als-gateway). Für Ubuntu und Debian unter **Wo Agenten laufen → Droidspaces → Container erstellen** nach Systemversion oder Quelle suchen. Bei einem Ausfall bleiben Ergebnisse anderer Quellen auswählbar. Bei Problemen mit dem Network Interceptor helfen die [Netzwerkhinweise](antigem-droidspaces.md#wenn-die-distributionsliste-nicht-lädt). Zum Ausprobieren bei **Linux Containers** nach **Ubuntu noble** suchen oder im Droidspaces-Katalog **Ubuntu 24.04 Minimal** wählen. Nach der Archivauswahl öffnet sich derselbe Assistent für alle unterstützten Ubuntu- und Debian-Versionen.

1. **Container einrichten.** AntiGem schlägt einen freien Namen vor. Für einen eigenen Namen wie `ubuntu-build` mit einem Kleinbuchstaben beginnen, nur Kleinbuchstaben, Zahlen und innere Bindestriche verwenden und maximal 32 Zeichen eingeben. Ein leerer Hostname übernimmt auch bei Änderungen den Containernamen. Ein eigener Hostname wie `studio` bleibt davon unabhängig. Unter **URL · SHA-256** stehen Adresse und erwartete Prüfsumme. Eine eigene Quelle verlangt eine ausdrückliche Vertrauensbestätigung.
2. **Containertyp.** Für den üblichen Betrieb **Unprivilegiert** beibehalten. Die Erläuterungen ändern sich mit der Auswahl. Ist die Benutzerzuordnung nicht verfügbar, erklärt die Seite die Einschränkung. Privilegiert muss ausdrücklich gewählt werden. Für `sudo` ist dieser Wechsel nicht erforderlich.
3. **Konfiguration.** NAT ist voreingestellt. Für einen bereits angelegten Router [Gateway · OpenWrt](#openwrt-als-gateway) wählen. Für ein System ohne externe Verbindung **Offline** wählen. Bei NAT stehen DNS, IPv6 sowie unter **NAT und Ports** die [Schnittstellenauswahl](#internetverbindung-auswählen), eine feste Adresse und Portweiterleitungen zur Verfügung. Beim Wechsel zu Offline entfallen die eigene Adresse und DNS. Vorher alle Portregeln entfernen und die automatische Internetverbindung wählen. Die Karte unter **Freigaben** zeigt die Projektquelle, die Android-Vorgaben und [eigene Ordner](#eigene-bind-mounts). Unter **[Ressourcengrenzen](#ressourcengrenzen)** RAM, Swap und CPU-Kerne für diesen Gast auswählen oder bei den Vorgaben belassen. Die App zeigt nur Optionen an, die der Installer unterstützt, und erklärt weitere Einschränkungen.
4. **Speicher.** Zielpfad und freien Platz prüfen. Das wachsende ext4-Abbild hat standardmäßig 64 GiB als Obergrenze. Ein eigener Wert von 4 bis 512 GiB ist möglich. Der tatsächliche Platzbedarf wächst mit den Daten. Bei vollem Handyspeicher kann der Gast auch unterhalb seiner Obergrenze keine weiteren Daten schreiben. Für ein Verzeichnis den Schalter ausschalten. Der Containertyp lässt sich später nur bei einem geeigneten Abbild wechseln. Externe Installationsorte auf SD-Karten oder USB sind noch nicht verfügbar.
5. **Installationsübersicht.** Archiv, Hostname, Typ, Ressourcen, Ordner, Netzwerk und Zielverzeichnis prüfen. Bei Portweiterleitungen die [Erreichbarkeit](#nat-und-ports) beachten und den Containernamen zur Bestätigung eingeben. Der Zurück-Pfeil lässt die Eingaben bestehen. Das Schließen auf Seite 1 führt zur Katalogsuche zurück. Erst die letzte Schaltfläche startet den Download.

Nach der Prüfung und Einrichtung bleibt der neue Gast gestoppt. Aus seiner Zeile heraus starten. Den Schreibzugriff auf Projekte und die **IDE-Bridge in diesem Container** mit den entsprechenden Schaltflächen testen. Änderungen am aktiven Workspace sind dafür nicht erforderlich.

### Woher kommen die Abbilder?

Die [Droidspaces-Anleitung im dev-Zweig](https://github.com/ravindu644/Droidspaces-OSS/blob/236271139743997141a1cf079a6b6eff5b879152/Documentation/Usage-Android-App.md#L58-L62) nennt die beiden vorinstallierten Quellen.

| Quelle | Adresse |
| --- | --- |
| Droidspaces | <https://raw.githubusercontent.com/Droidspaces/Droidspaces-rootfs-builder/refs/heads/main/rootfs.json> |
| Linux Containers | <https://raw.githubusercontent.com/Droidspaces/linuxcontainers-mirror/refs/heads/main/rootfs.json> |

Eigene Kataloge im gleichen JSON-Format mit Name und HTTPS-Adresse hinzufügen. Sie bleiben auf dem Gerät gespeichert und lassen sich wieder aus der Liste entfernen. Das Entfernen einer Quelle lässt bereits installierte Systeme unverändert. Nur vertrauenswürdige Herausgeber auswählen. Die Prüfsumme belegt die Übereinstimmung mit dem Katalog. Dessen Herausgeber kann sowohl das Archiv als auch die Prüfsumme austauschen.

Die App filtert nach ARM64 und unterstützt aktuell **Ubuntu 22.04, 24.04, 26.04, Debian 12, 13 und OpenWrt 24.10.7**. Den Filter **Nur unterstützte Abbilder** ausschalten, um weitere Distributionen samt Grund der Sperre zu sehen. Für Ubuntu und Debian prüft AntiGem Dateigröße bis 2 GiB, SHA-256 und nach dem Entpacken Systemversion, Konto, systemd und benötigte Werkzeuge. Für OpenWrt sind die offizielle Downloadadresse, Größe und SHA-256 im Profil hinterlegt. Dieses Abbild bleibt auch bei einem Katalogwechsel auswählbar, solange der Download verfügbar ist. Der Installer prüft zusätzlich die Systemversion, procd, die LAN-Konfiguration und die Android-Anpassungen. Fehler brechen die Einrichtung ab, bevor der Container in der Liste erscheint.

## Sicher das richtige System treffen

### „Use this“ und „Manage workspace“ verstehen

Auf dem Testgerät steht `ubuntu-26.04` unter **Where agents run → Ubuntu chroot**. Die beiden Einträge `ubuntu-2404` und `debian-13` gehören zur **Droidspaces engine**. Ein grünes „Running“ bedeutet, dass das System läuft. Für die Auswahl sind zwei weitere Angaben wichtig.

| Anzeige | Was sie bedeutet |
| --- | --- |
| **Phone default** / **Lokaler Standard** | Das Ubuntu, das AntiGem dauerhaft für die lokale Bridge, die lokalen Agentendienste und das normale Terminal auswählt. Unter „Where agents run“ steht dort „in use“. |
| **Active workspace** / **Aktive Arbeitsumgebung** | Das aktuelle Ziel für IDE, Dateien, Run und das Standardterminal. Bei verbundenem Gast trägt dieser die Markierung. Das bisherige Chroot bleibt als lokaler Standard gespeichert. |

Im Terminal auf das Sitzungssymbol neben dem Blitz tippen und **Manage workspace** (auf Deutsch **Arbeitsumgebung verwalten**) öffnen. Die Übersicht enthält beide Listen. Über **Manage** kommst du in die jeweilige Verwaltung. Das Antippen einer Zeile allein ändert keine Zuordnung.

| Dein Ziel | Dein Weg |
| --- | --- |
| Den Gast verlassen und im bisherigen Chroot weiterarbeiten | Oben **Disconnect / Trennen** wählen und die Rückfrage bestätigen. Offene Gast-Terminals und der Container laufen weiter. |
| Ein anderes registriertes Chroot als Standard verwenden | Nach dem Trennen beim gewünschten Chroot **Als lokalen Standard festlegen** wählen, Pfad und Konto prüfen. Bei einem aktiven PC oder Server zuerst unter **Where agents run** zum Telefon zurückkehren. |
| Ein weiteres Chroot finden oder installieren | Im neuen Terminaldialog **Install another / find existing** öffnen. **Zur Liste hinzufügen** registriert ein gefundenes AntiGem-System. Eine Neuinstallation aus diesem Dialog lässt den bisherigen Standard ebenfalls bestehen. Du kannst anschließend den Wechsel prüfen oder abbrechen. |
| Einmalig mit einem anderen System arbeiten | Unter **Neue Sitzung** das gewünschte System wählen. Die Verwaltungsseite eines Chroots hat außerdem einen eigenen Terminalknopf für genau diese Installation. |
| Einen Gast auswählen | Beim Gast **Manage** öffnen, den Gast bei Bedarf starten und beim eingerichteten Benutzer **Als Arbeitsumgebung verwenden** wählen. |

**Warum steht auf der alten Seite „Use this“?** In **Where agents run → Ubuntu chroot → Install another / find existing** übernimmt „Use this“ eine gefundene Installation mit AntiGem-Manifest direkt als lokalen Standard. Dazu speichert AntiGem unter anderem den Pfad und das Benutzerkonto und bietet an, die App neu zu öffnen. Ist bereits „in use“ beim gewünschten Ubuntu zu sehen, brauchst du diesen Schritt nicht. Bei mehreren registrierten Installationen gibt es dort auch Auswahlkreise für den Pfad. Ein dort ausgewählter Pfad wird für die Bridge beim Neustart wirksam. Eine aktive DS-Verbindung vorher trennen. „Adopt“ ist eine gesonderte Übernahme eines fremden oder älteren Linux-Systems, bei der AntiGem Prozesse anhalten und das Konto anpassen kann.

**Vor „Wechseln und neu öffnen“** die Arbeit in allen Fenstern sichern. Diese Bestätigung prüft die gewählte Installation erneut, beendet bei einem Chroot-Wechsel die bisherige lokale Bridge und öffnet AntiGem neu. Laufende Agenten und Terminals können enden. Bei ungespeicherten IDE-Änderungen ist die Bestätigung gesperrt. Abbrechen behält den bisherigen Standard. Ein gerade hinzugefügtes Ubuntu bleibt in der Liste.

**Der Projektordner bleibt beim ursprünglichen Chroot.** Die vorhandenen Container verwenden den beim Einrichten gespeicherten Pfad und Eigentümer von `~/projects`. Beim Wechsel auf ein zweites Chroot kopiert AntiGem weder Projekte noch Build-Tools. Bei einer abweichenden Freigabe kann die Gastprüfung fehlschlagen. Dann das ursprüngliche Ubuntu wieder als lokalen Standard wählen. Für einen zweiten Terminal-Tab reicht die einzelne Fensterauswahl.

### Ein Fenster im anderen Ubuntu öffnen

Auf `main-dev` im Terminal neben dem Blitz auf das Sitzungssymbol tippen. Dieselben Ziele stehen in der Seitenleiste. **Der Stern markiert die Arbeitsumgebung.** Das normale Plus in der Seitenleiste öffnet das Standardterminal. Bei aktivem Gast ist das eine weitere Shell im Gast.

| Was möchtest du tun? | So geht es |
| --- | --- |
| Trotz aktivem Gast zweimal ins bisherige Ubuntu wechseln | Unter **Neue Sitzung → Neue Chroot-Shell** das gewünschte Ubuntu am Namen und Konto erkennen. Die Zeile oder das Plus antippen. Für ein weiteres Fenster denselben Schritt wiederholen. |
| Eine einzelne Shell im Gast starten | **Neue Droidspaces-Shell** antippen. Bei bekanntem Ziel stehen Gastname und Konto in der zweiten Zeile. |
| Zu einem laufenden Codex zurückkehren | Unter **Offene Sitzungen** das vorhandene Fenster wählen. Am Präfix **DS** oder **Chroot** erkennst du das System auch bei geändertem Fenstertitel. |
| Die Arbeitsumgebung wechseln | **Arbeitsumgebung verwalten → Trennen** wählen und die Rückfrage bestätigen. Ungespeicherte Änderungen vorher sichern. Der Container und seine offenen Terminals laufen weiter. Bei Bedarf einen anderen Gast auswählen und **Als Arbeitsumgebung verwenden** antippen. |

Ein einzelnes Fenster ändert weder IDE, Dateien und Run noch andere Terminals. Die Schnellbefehle einer lokalen Shell gehören zu ihrem System. Die automatische Git-Auswahl im Terminal erfordert eine passende IDE-Verbindung und steht in Gast-Tabs noch aus.

Termux lässt sich bei eingerichteter Shell direkt öffnen, durch langes Drücken mit Bash. Ein fehlendes Termux ist ausgegraut. Der Eintrag **SSH** erscheint bei aktivierter SSH-Shell. Das Öffnen des Menüs startet keinen Container und führt keinen Kerneltest aus.

Als Gastziele erscheinen der aktive Workspace und gegebenenfalls ein anderer bekannter Gast. Dafür bevorzugt AntiGem den aktuellen Gast-Tab, dann den zuletzt bestätigten Gast. Ist das Ziel mehrdeutig oder der Gast inzwischen neu gestartet, den aktuellen Prozess in der Verwaltung auswählen. So überprüfst du direkt in jedem Fenster, welches Ubuntu läuft.

```sh
hostname
cat /etc/os-release
cat /proc/1/comm
id
```

Der zweite Ubuntu-Gast im Gerätetest meldete den vergebenen Namen, Ubuntu 24.04.5, `systemd` und UID 1000. Das bisherige Chroot meldet auf diesem Gerät Ubuntu 26.04, `init` und die Android-App-UID. Die **Build-Umgebungen** des ausgewählten Containers werden dort direkt ausgelesen. In einem frischen Gast können `ANDROID_HOME` und `JAVA_HOME` deshalb leer sein.

## Pakete und Werkzeuge

Öffne **Einstellungen → Pakete und Werkzeuge** oder **Settings → Packages and tools**. Dieser Eintrag ersetzt „Android Development“. Wähle zuerst ein Ziel. Die Auswahl gilt für diese Ansicht. Sie ändert weder deinen Standard noch den IDE-Workspace oder eine laufende Shell.

- **AntiGem Linux** listet registrierte Installationen mit Benutzer und Pfad. Der Zusatz „Lokaler Standard“ markiert die lokale Standardumgebung. Bei Termux als Standard gibt es einen eigenen PRoot-Einstieg.
- **Droidspaces** zeigt Name, Distribution und Status. Ein laufender Gast hat eine PID. Für einen angehaltenen Gast fragt die App vor dem Start nach. Er läuft nach dem Schließen des Menüs weiter. Die Schaltfläche zum Aktualisieren liest die Liste neu ein.
- **Ziel wechseln.** Schließe die Paketansicht und tippe ein anderes System an. Eine unbestätigte Paketauswahl wird verworfen. Bei geänderter PID, anderem Konto oder abweichender Projektfreigabe musst du das Ziel erneut prüfen.

| Bereich | Was du dort findest |
| --- | --- |
| [Build-Werkzeuge](#build-werkzeuge) oben | SDK-Plattformen, Build-Tools, NDK, CMake, JDK und die Einrichtung für Flutter und Node.js |
| Linux | Grundlagen, Git und SSH, Archive, Dateiverwaltung, Netzwerkdiagnose, eigene APT-Paketnamen und Updates |
| Entwicklung | Compiler, Python, Node.js, Go, Rust, Clang und Ninja. Beim lokalen Standard zusätzlich die Einrichtung von REA |
| ADB · USB | Pakete der Distribution für adb, fastboot und USB |
| Docker | Docker Engine, Compose und Podman mit Hilfsprogrammen |

Die Auswahl bleibt beim Wechsel der Gruppen erhalten. Vor dem Start die zusammengefasste Liste prüfen. Paketquellen und Versionen hängen vom jeweiligen System ab. Die App kann Pakete zur Installation anfordern. Für laufende Containerdienste im Gast müssen auch Kernel, cgroups, Speicher- und Netzwerktreiber passen. Paketskripte können Dienste starten. Die Auswahl ändert die Isolationsstufe des Gasts nicht.

Im Gast **sudo-Passwort einrichten** öffnen und das eigene Passwort dort zweimal eingeben. Es gibt kein allgemeines AntiGem-Passwort. Bei einer Paketaktion öffnet AntiGem ein separates Terminal für `sudo` und APT. Passwort nur dort eingeben. Die App speichert es nicht. Gast-APT verweigert Paketentfernungen und verwendet keine automatische Zustimmung. Bei einer einzelnen Installation kann APT selbst ohne weitere Rückfrage fortfahren. Der privilegierte Modus ändert die Isolation gegenüber Android. Auch in diesem Modus bleibt die Paketverwaltung an das Gastkonto gebunden.

**Check the tools** liegt bei den Build-Werkzeugen des lokalen Standards. Dort bleiben auch Projektprüfung und Test-APKs. Für ein anderes registriertes Ubuntu kann die Prüfung der Werkzeuge diese Chroot starten. Sie verwendet den eigenen Linux-Benutzer und die gebündelten Skripte. Bei einer Altinstallation ohne bekannte Benutzerkennung muss die Verwaltung zuerst das System erkennen. Eine Gast-IDE ist für die Versionsauswahl entbehrlich. Sie liefert zusätzliche Angaben aus dem geöffneten Projekt.

**Verwaltung und Installation.** Passwort, Freigaben und Containerverwaltung bleiben unter „Where agents run“. ADB Connect übernimmt weiterhin das Koppeln, die REA-Seite verwaltet Agentenzugriff und Werkzeuggruppen. REA und die Reparatur der Telefon-ADB-Verbindung sind an den lokalen Standard gebunden. Bei Termux stehen die REA- und ADB-Einrichtung direkt unter der Zielzeile. Im Servermodus bietet die Paketverwaltung nur den Bereich **Server · ADB** an. Die Ersteinrichtung neuer Systeme, Agenten, Plugins und der Desktop behalten ihre eigenen Abläufe.

## Die IDE mit einem Gast verbinden

1. **Where agents run → Droidspaces-Engine** öffnen und den gewünschten laufenden Container antippen. Das normale Konto des Systems auswählen, etwa `ubuntu`. Bei einem bereits eingerichteten, passenden Gast ist keine Neuinstallation nötig.
2. **Als Arbeitsumgebung verwenden** wählen. Im vorigen Build auf `standalone` heißt die Schaltfläche **IDE mit diesem Container verbinden** und betrifft dort nur die IDE. AntiGem prüft den Schreibzugriff mit einer temporären Datei in der Projektfreigabe. Die separate Schaltfläche für den kurzen Bridge-Test prüft die Verbindung einmalig.
3. Nach der Erfolgsmeldung zur IDE wechseln. In der Kopfzeile muss zum Beispiel **DS · ubuntu@ubuntu-2404** stehen. Die Projektliste und die offenen Tabs gehören zu diesem Gast. Die bisherigen Editor-Tabs bleiben beim Wechsel erhalten.
4. Über **Projekte** einen Ordner unter `/home/ubuntu/projects` oder eine Datei auswählen. Für einen ersten Versuch einen eigenen Testordner verwenden. Die IDE kann dort Dateien bearbeiten, suchen und den Git-Status lesen. Änderungen in der gemeinsamen Projektfreigabe sind auch im Chroot sichtbar.
5. Über das Terminalsymbol eine Shell für das Gastprojekt öffnen. Mit `pwd`, `id -u` und `cat /proc/1/comm` Projekt, Benutzer und Init-System prüfen. Für ein unprivilegiertes Standard-Ubuntu sind UID 1000 und `systemd` zu erwarten.
6. Im Gast setzt die Git-Ansicht ein installiertes `git` voraus. Ein Push verwendet die Git- und SSH-Konfiguration des Gastkontos. AntiGem kopiert keine privaten Schlüssel aus dem Chroot. Mit `git remote -v` im Projekt das Ziel prüfen.
7. Vor dem Wechsel alle Dateien speichern. Das **×** neben dem Gastnamen trennt die Arbeitsumgebung nach Bestätigung und zeigt die vorherige Umgebung wieder an. Der Container läuft weiter. Bei offenen Änderungen warnt die App vor dem Verwerfen.

**Falls die Verbindung abbricht**, bleiben die Tabs im laufenden App-Prozess erhalten. Bei unveränderter Container-PID und Freigabe **Neu verbinden** wählen. Nach einem Neustart des Containers offene Entwürfe zuerst an einen sicheren Ort kopieren. Dann die alte Verbindung schließen und aus der Containerverwaltung neu verbinden. Beim Beenden der App können ungespeicherte Entwürfe verloren gehen.

## Was die beiden Ubuntu-Systeme teilen

Ubuntu 26.04 im Chroot und Ubuntu 24.04 in Droidspaces haben eigene Systemdateien, Benutzerkonten, installierte Programme und Home-Verzeichnisse. Beide nutzen den Android-Kernel. Der Container kann durch seine getrennten Namespaces ein eigenes `systemd` als Prozess 1 starten.

Das gesamte `~/projects` des ausgewählten Chroots ist bei dieser Einrichtung im Gast **schreibbar eingebunden**. Ein Bind-Mount macht dieselben Dateien unter einem weiteren Pfad zugänglich. Die Zuordnung der Benutzer-IDs erlaubt dem normalen Gastkonto den Zugriff. Speichern, Löschen, `git switch`, `git add` und Änderungen unter `.git` wirken sofort auf beide Ansichten. Auch lokale Build-Ergebnisse und `local.properties` liegen häufig dort. Vor einem Branchwechsel in der jeweils anderen IDE speichern. Für ein unabhängiges Experiment einen eigenen Checkout oder Git-Worktree anlegen.

| Pfad | Verhalten |
| --- | --- |
| `~/projects/Android/antigem` | Ein gemeinsamer Projektordner. Die Versionsverwaltung sieht dieselben lokalen Änderungen. |
| `<Projekt>/.antigem/run.json` | Gemeinsame Befehle. Die gewählte Umgebung führt sie mit ihren eigenen Programmen aus. |
| `~/.antigem/global-run.json` | Im Gast die persönlichen Run-Profile dieses Gastkontos. |
| `~/.ssh`, `~/.codex`, `~/.gradle`, `/opt/antigem` | Getrennt, solange keine weitere Freigabe dafür eingerichtet wurde. |

Die folgenden Prüfungen in beiden Shells lesen nur Daten. Stimmen Gerät und Inode eines Projektordners überein, sehen beide Shells dort denselben Ordner.

```sh
hostname
cat /proc/1/comm
id -u
stat -Lc '%d:%i %n' ~/projects ~/projects/Android/antigem
```

### Den Suchpfad prüfen

`PATH` enthält durch Doppelpunkte getrennte Verzeichnisse. `cat $PATH` versucht diesen ganzen Text als Dateinamen zu öffnen. `printenv PATH` zeigt den Wert. Die erste Zeile unten zeigt alle Verzeichnisse einzeln. Der zweite Befehl meldet nur fehlende Verzeichnisse.

```sh
printf '%s\n' "$PATH" | tr ':' '\n'
printf '%s\n' "$PATH" | tr ':' '\n' | while IFS= read -r dir
do
    [ -z "$dir" ] || [ -d "$dir" ] || printf 'Fehlt %s\n' "$dir"
done
```

Im geprüften Ubuntu-24.04-Gast kam `/snap/bin` aus `/etc/environment`. Dieser Ordner fehlte. Bei der Programmsuche geht die Shell zum nächsten Eintrag weiter. Dafür braucht man weder Snap noch ein leeres Verzeichnis anzulegen.

## Die gemeinsame Arbeitsumgebung testen

1. Im Entwicklungsbuild den Gast aktivieren. **Dateien**, **IDE** und **Run** zeigen dieselbe DS-Kopfzeile. Verlauf, Favoriten und Ordnerauswahl sind pro Gast und Konto getrennt. Beim Wechsel die Zwischenablage für Dateivorgänge neu befüllen.
2. Unter **Dateien** einen Testordner im Projektverzeichnis öffnen und in der IDE als Projekt auswählen. Über das Terminalsymbol öffnet sich die Shell im Projekt. Das normale **+** startet im Home-Verzeichnis desselben Kontos. Offene Tabs behalten ihr ursprüngliches Ziel.
3. In der IDE **Run** öffnen. Einen Befehl `pwd && id -u && cat /proc/1/comm` anlegen und starten. Die Ausgabe muss das Gastprojekt, `1000` und `systemd` enthalten. Über **Run** lassen sich auch vorherige Aufträge anzeigen und stoppen. Ein Auftrag kann nur in seiner ursprünglichen Arbeitsumgebung erneut gestartet werden.
4. Über **Agenten** in der IDE ein im Gast installiertes Programm wählen. Die Schaltfläche wird nach der Projektauswahl aktiv. `command -v codex` im Gast zeigt, ob dort Codex gefunden wird. Wenn ein Programm fehlt, bleibt eine Shell im Gast verfügbar. Für die App-Chats laufen die bisherigen Dienste weiter. Die Anmeldung im Gast erfolgt separat.
5. Die Auswahl gilt bis zum Trennen oder zum Ende des App-Prozesses. Mit **×** in einer der drei Kopfzeilen oder über **Arbeitsumgebung verwalten → Trennen** im Sitzungsmenü zurückwechseln. Bei offenen Änderungen erscheint eine Rückfrage. Bereits gestartete Prozesse behalten ihr Ziel.

### Wo arbeitet Codex?

Startest du `codex` im Chroot, laufen seine normalen Shell-Befehle dort, auch wenn der Stern im Sitzungsmenü beim Gast steht. Startest du ihn im Gast, findet er die Programme des Gasts. Durch die schreibbare Einbindung von `~/projects` können beide dieselben Dateien ändern. Ein Branchwechsel oder das Löschen einer Datei ist damit sofort in beiden Fenstern sichtbar. Die installierten Programme unter `/opt/antigem` gehören dagegen zum jeweiligen System.

| Wo du Codex öffnest | Wo der Befehl ausgeführt wird |
| --- | --- |
| In der Gast-IDE über **Agenten → codex** | Im gewählten Container, in einer neuen interaktiven Shell im Projektordner. Entspricht dem Aufruf von `codex` im dortigen Terminal. |
| In einem bereits geöffneten Terminal | Im ursprünglichen System dieses Fensters, auch nach einem Wechsel der Arbeitsumgebung. |
| Im eingebauten AntiGem-Chat | Beim Dienst, mit dem dieser Chat verbunden ist. Ein Chat im bisherigen Ubuntu bleibt dort. Eine eigene Gastverbindung für den Chat steht noch aus. |

Zum Vergleichen kannst du Codex in jedem Fenster bitten, `pwd`, `cat /etc/os-release`, `cat /proc/1/comm`, `id -u` und `command -v java` auszuführen. Auf dem Testgerät haben beide Ubuntu-Systeme denselben Projektpfad. Nur der Gast meldet `systemd` und UID 1000. Ein Gespräch wird durch den Start aus der Gast-IDE weder verschoben noch fortgesetzt.

### Build-Werkzeuge

**Einstellungen → Pakete und Werkzeuge → System auswählen → Build-Werkzeuge · SDK, NDK, CMake, JDK**. Der große Knopf steht direkt unter der Zielzeile. Nach der Einrichtung einen zuvor blockierten Build selbst erneut starten.

1. Im Gast zuerst über dessen Verwaltung das **sudo-Passwort** für das angezeigte Konto einrichten. Bei Ubuntu heißt es `ubuntu`, bei Debian `debian`.
2. Bei einem frischen Gast **System vorbereiten und APT aktualisieren** wählen. Die Grundpakete enthalten unter anderem Git, Python, zip und unzip. Der aktualisierte Paketindex liefert die JDK-Versionen. Nach dem Abschluss das private Terminal schließen. Die App prüft die Werkzeuge noch einmal als Gastbenutzer.
3. **Build-Werkzeuge und Versionen** öffnen. Bei Bedarf den Android-Katalog laden. Für ein leeres SDK die angebotenen Kommandozeilenwerkzeuge und ein passendes JDK ab 17 mit auswählen. Die Projektvorgaben bestimmen die Plattform, Build-Tools und gegebenenfalls NDK und CMake. Mehrere Versionen sind möglich. Eine verbundene Gast-IDE liefert nur die Anforderungen des eigenen Projekts.
4. **Installation prüfen** zeigt Pakete, Abhängigkeiten, Speicher und Lizenzen. Nach **Auswahl installieren** das Passwort ausschließlich bei der sudo-Abfrage eingeben. Die Werkzeugeinrichtung installiert ihre APT-Abhängigkeiten nach der Bestätigung automatisch. Das Terminal bis zum Ende geöffnet lassen. Bei einer geänderten Prozesskennung, einem anderen Konto oder einer geänderten Freigabe den Gast erneut öffnen und die Auswahl prüfen.
5. In einem neuen Gast-Tab mit `command -v javac`, `java -version`, `command -v adev` und `printf '%s\n' "$ANDROID_HOME"` prüfen. OpenJDK liegt unter `/usr/lib/jvm`. Das SDK liegt im Gast unter `/opt/antigem/android-sdk`. Ein vorhandenes `adev` benötigt für Builds zusätzlich das SDK. Das gemeinsam genutzte `~/projects` enthält den Quellcode. Ein absoluter Pfad in `local.properties` kann nur in einem der Systeme gültig sein.

**Warum Debian eigene Prüfungen braucht.** Beide Systeme verwenden APT. Die App prüft die Distributionskennung und Version in `/etc/os-release` sowie das Konto passend zum installierten Profil. Für Docker Compose heißt das Paket in der Debian-Auswahl `docker-compose`, in der Ubuntu-Auswahl `docker-compose-v2`. Die lokale APT-Liste liefert die angebotenen JDK-Versionen. Im Test mit Debian 13 waren es Java 21 und 25. Die ARM64-Anpassung für NDK 27, 28 und 29 verlangt Clang, LLD und LLVM in Version 18, 19 beziehungsweise 21. Fehlt das passende Pakettrio, bleibt die Version unter den nicht unterstützten Einträgen mit Begründung sichtbar. Aktualisiere bei veraltetem Index zuerst APT. Eine andere NDK-Version wird nie automatisch als Ersatz gewählt.

**Optionale Werkzeuge.** Node.js lädt nvm nach. Flutter verwendet den Stable-Kanal und benötigt Java und die SDK-Kommandozeilenwerkzeuge. Die zusätzliche Unterstützung für Release-Builds erfordert Flutter. Die Gastansicht der Build-Umgebung ist weiterhin nur zum Lesen gedacht. Der Editor für dauerhafte PATH-Änderungen bleibt beim lokalen System.

Die HTML-Vorschau, die direkte Einbindung der App-Chats und weitere Optionen für Mounts, Sicherungen, Netzwerk, Ressourcen und Desktop sind im [Neun-Schritte-Plan](antigem-droidspaces-plan.md) eingeordnet.
