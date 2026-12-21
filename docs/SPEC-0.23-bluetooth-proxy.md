# SPEC 0.23 - zegar jako proxy Bluetooth dla Home Assistant

Status: zaimplementowane w obu repozytoriach (2026-11-11, gałęzie `feat/bt-proxy-0.23`), testy
automatyczne przechodzą, **na zegarze jeszcze nie uruchomione**. Wersje: Helios 0.23.0,
ha-helios 0.23.0. Punkty oznaczone "do sprawdzenia" czekają na pierwsze uruchomienie na sprzęcie.

## Po co

Zegar może udostępnić Home Assistant dodatkowy skaner BLE i połączenia GATT.
Przykładowy scenariusz to czujnik, który rozgłasza swoją obecność, ale do przekazania
danych potrzebuje połączenia z odbiornikiem w tym samym pomieszczeniu.

"Pełne proxy" znaczy tu: HA widzi zegar jako zdalny adapter Bluetooth z wolnymi slotami
połączeń, a dowolna integracja Bluetooth w HA działa przez niego bez żadnej zmiany w swoim
kodzie.

## Cele, poza zakresem, czego nie wolno

Cele:

1. Zegar przekazuje do HA rozgłoszenia BLE (surowe bajty, RSSI) - zegar pojawia się
   w HA jako skaner Bluetooth przypisany do urządzenia Helios.
2. HA zestawia przez zegar połączenia GATT: połączenie, lista usług, odczyt, zapis,
   powiadomienia i potwierdzenia (notify / indicate), deskryptory, rozłączenie.
3. Sprawdzian końcowy: integracja `sanitas_bpm` odczytuje pomiar przez zegar, bez zmian
   w jej kodzie.
4. Proxy da się wyłączyć w opcjach integracji dla każdego zegara osobno.

Poza zakresem (na później, jeśli będzie potrzeba):

- parowanie i szyfrowane połączenia (bonding, PIN) - ciśnieniomierz ich nie wymaga,
- Bluetooth Classic,
- rozgłaszanie przez zegar (iBeacon, obecność),
- lokalizacja pomieszczeń na podstawie RSSI (Bermuda itp. dostanie dane i tak, ale nie
  jest to cel ani sprawdzian),
- interfejs proxy na samym zegarze poza jedną linią stanu w menu.

Czego nie wolno (to byłaby porażka, nawet gdyby działało):

- pogorszyć głosu, muzyki (Sendspin) ani płynności pulpitu - skanowanie i Wi-Fi dzielą
  jedno radio,
- przyjmować zleceń Bluetooth spoza aktywnej subskrypcji `helios/connect`,
- trzymać połączenie GATT po zerwaniu kanału z HA (osierocone połączenie blokuje
  urządzenie dla wszystkich),
- wysyłać rozgłoszeń, gdy proxy jest wyłączone w opcjach.

## 1. Strona Home Assistant

### 1.1 Skaner

Integracja rejestruje dla każdego zegara z możliwością `bluetooth` obiekt dziedziczący
z `habluetooth.BaseHaRemoteScanner` przez `bluetooth.async_register_scanner(...)`
z `source_domain`, `source_config_entry_id`, `source_device_id` i liczbą slotów połączeń
(pkt 3.3). Rozgłoszenia trafiają do `_async_on_raw_advertisement(address, rssi, raw,
details, monotonic_time)`.

`source` skanera musi być stały i mieć postać adresu MAC. Android nie podaje aplikacji
własnego adresu Bluetooth, więc `source` to adres lokalnie administrowany wyliczony
z `installation_id` (SHA-256, pierwsze 6 bajtów, bit "locally administered" ustawiony).

Skaner powstaje przy pierwszym połączeniu zegara, który zgłosił możliwość `bluetooth`, o ile
proxy jest włączone w opcjach, a komponent `bluetooth` działa w HA (`after_dependencies`). Rozłączenie zegara nie wyrejestrowuje skanera (HA sam
uzna go za nieaktywny po braku rozgłoszeń) - wyrejestrowanie następuje przy wyładowaniu
wpisu albo wyłączeniu opcji.

### 1.2 Klient GATT

Połączenia obsługuje klasa dziedzicząca z `bleak.backends.client.BaseBleakClient`,
podana w `HaBluetoothConnector(client=..., source=..., can_connect=...)`. Implementuje:
`connect`, `disconnect`, `is_connected`, `mtu_size`, usługi (`BleakGATTServiceCollection`),
`read_gatt_char`, `write_gatt_char` (z odpowiedzią i bez), `read_gatt_descriptor`,
`write_gatt_descriptor`, `start_notify`, `stop_notify`. `pair` i `unpair` zgłaszają
`NotImplementedError` z jasnym komunikatem.

`can_connect` zwraca prawdę, gdy zegar jest połączony z HA i ma wolny slot.

Kod: `custom_components/helios/bt_proxy.py`. Napisane i przetestowane z bleak 3.0.2
i habluetooth 7.0.0; konstruktory `BleakGATTService` / `BleakGATTCharacteristic` zmieniały się
między wersjami bleak, więc przy dużej aktualizacji HA to pierwsze miejsce do sprawdzenia.

### 1.3 Opcje

Jedno pole w opcjach wpisu: **Proxy Bluetooth** (domyślnie włączone dla zegarów, które
zgłaszają możliwość). Zmiana wysyła zegarowi zdarzenie `connection` z nową wartością
i rejestruje albo wyrejestrowuje skaner.

## 2. Protokół

Wszystko idzie istniejącym kanałem `helios/*`. Numer protokołu zostaje 2; nowe komunikaty
są bramkowane możliwością `bluetooth` w `helios/connect`. Bajty wszędzie jako base64.

### 2.1 Zegar do HA

- `helios/bt/adv` - paczka rozgłoszeń: `{"adv": [[adres, rssi, raw, wiek_ms], ...]}`.
  Zegar zbiera rozgłoszenia i wysyła paczkę co 1 s (albo wcześniej, gdy paczka ma 50
  pozycji). W paczce zostaje tylko najnowsze rozgłoszenie danego adresu. `wiek_ms` to czas
  od odbioru do wysłania - HA odejmuje go od własnego zegara monotonicznego. Typu adresu
  (publiczny / losowy) nie przesyłamy: Android 10 nie podaje go aplikacji, a przy łączeniu
  bierze go z własnej pamięci skanowania.
- `helios/bt/event` - zdarzenie połączenia: `{"conn": id, "event": "notify", "handle": h,
  "data": ...}` albo `{"conn": id, "event": "disconnected"}`.
- `helios/result` dostaje opcjonalne pole `data` (obiekt) na wyniki odczytów i drzewo usług.

### 2.2 HA do zegara (zdarzenie `command`, jak dotąd)

| Komenda | Argumenty | Wynik w `data` |
| --- | --- | --- |
| `bt.connect` | `address`, `timeout_ms`, `attempt` | `conn`, `mtu`, `services` (drzewo: uuid, handle, właściwości, deskryptory) |
| `bt.disconnect` | `conn` albo `address` + `attempt` | - |
| `bt.read` | `conn`, `handle` | `data` |
| `bt.write` | `conn`, `handle`, `data`, `response` | - |
| `bt.read_descriptor` | `conn`, `handle` | `data` |
| `bt.write_descriptor` | `conn`, `handle`, `data` | - |
| `bt.notify` | `conn`, `handle`, `enable` | - |

`bt.disconnect` z `address` zamiast `conn` porzuca połączenie, którego numeru HA nie poznał
(anulowane albo nieodpowiedziane `bt.connect`) - także takie, które jeszcze się zestawia.
`attempt` to losowy numer próby nadany przez HA: porzucenie zamyka tylko tę próbę, a nie nowsze
połączenie z tym samym adresem, które w międzyczasie zestawiła inna integracja.
Operacja, która nie dostała odpowiedzi w 10 s, zamyka całe połączenie: spóźniona odpowiedź
Androida trafiłaby inaczej do następnej operacji.

`handle` to numer nadany przez zegar przy `bt.connect` (indeks w drzewie), bo Android
nie udostępnia prawdziwych uchwytów ATT. `bt.notify` sam zapisuje deskryptor CCCD
(powiadomienie albo potwierdzenie, zależnie od właściwości charakterystyki).

Komendy `bt.*` nie przechodzą przez wspólną kolejkę sprzętu ani mechanizm `busy` (lampka,
głośność): każde połączenie ma własną kolejkę operacji wykonywanych po kolei, bo Android
obsługuje jedną operację GATT naraz na połączenie. Limit czasu: 10 s na operację, dla
`bt.connect` wartość z `timeout_ms` (najwyżej 30 s). Integracja czeka na wynik o 2 s
dłużej niż zegar, żeby błąd przyszedł z zegara, a nie z limitu po stronie HA.

## 3. Strona zegara

### 3.1 Uprawnienia

Manifest: `BLUETOOTH`, `BLUETOOTH_ADMIN`, `ACCESS_FINE_LOCATION`. Na Androidzie 10 skan
BLE wymaga przyznanej lokalizacji i włączonej usługi lokalizacji; same połączenia GATT
uprawnienia lokalizacji nie potrzebują. Helios prosi o lokalizację systemowym oknem zgody
(tak jak o mikrofon), dopiero gdy mikrofon jest już przyznany - Android odrzuca drugą
prośbę złożoną w trakcie pierwszej. Zapas: `adb shell pm grant pl.mateusz.helios
android.permission.ACCESS_FINE_LOCATION`. Wyłączony adapter Bluetooth Helios włącza sam.

Możliwość `bluetooth` zegar zgłasza, gdy ma sprzęt BLE - niezależnie od uprawnienia. Bez
uprawnienia po prostu nie skanuje, a zaczyna od razu po jego przyznaniu.

Do sprawdzenia na zegarze: czy okno zgody na lokalizację się pokazuje, czy usługa
lokalizacji jest włączona (jeśli nie: `adb shell settings put secure location_mode 3`),
czy uprawnienie przeżywa aktualizację aplikacji.

### 3.2 Skanowanie

`BluetoothLeScanner` bez filtrów, `SCAN_MODE_LOW_LATENCY`, surowe bajty z `ScanRecord.getBytes()`
(Android skanuje aktywnie, odpowiedź na skan jest już doklejona). Skan działa, gdy kanał
z HA jest aktywny i proxy włączone; zatrzymuje się przy zerwaniu kanału.

Znane ograniczenia Androida, do sprawdzenia w etapie 0:

- skan bez filtrów jest wstrzymywany przy wyłączonym ekranie - trzeba potwierdzić, że
  wygaszacz i nocny zegar Heliosa liczą się jako ekran włączony,
- najwyżej 5 uruchomień skanu na 30 s - po zerwaniu kanału wznawiać nie częściej niż co 10 s,
- skan o dużej aktywności może zakłócać Wi-Fi 2,4 GHz (głos, Sendspin). Jeśli pomiar
  w etapie 0 pokaże przerwy w dźwięku, tryb schodzi do `SCAN_MODE_BALANCED`.

### 3.3 Połączenia

Najwyżej 3 jednoczesne połączenia (sloty zgłaszane do HA). `connectGatt(autoConnect=false,
TRANSPORT_LE)`, po połączeniu żądanie MTU 517 i `discoverServices`. Każde połączenie należy
do generacji subskrypcji, która je zleciła: zerwanie kanału, `replaced` albo `removed`
zamyka wszystkie połączenia. Limitu bezczynności nie ma: urządzenie, które czeka
podłączone na naciśnięcie przycisku, jest poprawnym przypadkiem, a osierocenie po stronie
HA wykrywa sam komponent `bluetooth`.

Klasa `BluetoothProxy` obok `HeliosDeviceClient`; `HeliosDeviceClient` tylko rozpoznaje
komendy `bt.*` i oddaje je proxy, a proxy dostaje od niego funkcję wysyłki. Stan proxy
widać w diagnostyce (zdarzenie `bluetooth`); linii w menu zegara nie ma.

## 4. Kolejność i sprawdzenie

Etapy, każdy kończy się działającą i sprawdzoną całością:

0. **Sonda na zegarze** - punkty "do sprawdzenia"
   z 3.1 i 3.2 sprawdza pierwsze uruchomienie gotowej wersji.
1. **Skaner**: rozgłoszenia w HA. Sprawdzenie: zegar na liście skanerów Bluetooth w HA,
   ciśnieniomierz widoczny z RSSI, głos i muzyka bez przerw przez 10 minut skanowania.
2. **Połączenia GATT**. Sprawdzenie: `sanitas_bpm` odczytuje pomiar przez zegar; po
   zerwaniu Wi-Fi zegara w trakcie połączenia ciśnieniomierz daje się połączyć ponownie
   w ciągu minuty.

Testy automatyczne: po stronie HA kodowanie i dekodowanie komunikatów, klient GATT na
atrapie kanału, bramkowanie możliwością i opcją; po stronie zegara walidacja komend `bt.*`
i kolejka operacji (bez sprzętu).

## 5. Model zagrożeń

- Kanał jest uwierzytelniony tokenem użytkownika systemowego zegara. Zegar, który został
  przejęty, mógłby podsyłać HA fałszywe rozgłoszenia (np. podszyć się pod czujnik
  temperatury). To samo ryzyko niesie każdy proxy ESPHome; nie łagodzimy go dodatkowo,
  odnotowujemy.
- HA może przez zegar pisać do dowolnego urządzenia BLE w zasięgu. Zlecenia przyjmujemy
  tylko z aktywnej subskrypcji, a ta należy do integracji w HA - kto ma administratora HA,
  ten i tak ma dostęp do wszystkich adapterów.
- Rozgłoszenia sąsiadów trafiają do HA (adresy, nazwy urządzeń). Zostają w HA, integracja
  nie zapisuje ich poza tym, co robi sam komponent `bluetooth`. Opcja wyłączenia proxy
  jest odpowiedzią dla tych, którym to przeszkadza.
- Wejście z zegara (base64, adresy, rozmiary paczek) jest walidowane po stronie HA:
  paczka najwyżej 200 pozycji, rozgłoszenie najwyżej 62 bajty, adres w postaci MAC.

## Decyzje projektanta (do sprawdzenia przez właściciela)

1. Własny protokół na kanale `helios/*`, a nie serwer natywnego API ESPHome w aplikacji.
   Powód: kanał, uwierzytelnienie i cykl życia już istnieją; API ESPHome to protobuf,
   szyfrowanie Noise i osobny port nasłuchujący na zegarze.
2. Parowanie (bonding) poza zakresem 0.23.
3. Proxy domyślnie włączone.
4. 3 sloty połączeń.
5. Drzewo usług wraca w odpowiedzi na `bt.connect` - jedna wymiana zamiast dwóch.

## Pozostawione wykonawcy

Nic - zaimplementowane. Otwarte pozostaje tylko sprawdzenie na sprzęcie (pkt 4).
