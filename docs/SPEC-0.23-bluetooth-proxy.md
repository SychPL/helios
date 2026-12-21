# SPEC 0.23 - zegar jako proxy Bluetooth dla Home Assistant

Funkcja z wersji roboczej 0.23 jest częścią publicznego wydania 0.24 obu projektów.
Wyniki weryfikacji na sprzęcie i ograniczenia opisuje punkt 4.

## Po co

Zegar może udostępnić Home Assistant dodatkowy skaner BLE i połączenia GATT.
Przykładowy scenariusz to czujnik, który rozgłasza swoją obecność, ale do przekazania
danych potrzebuje połączenia z odbiornikiem w tym samym pomieszczeniu.

HA widzi zegar jako zdalny adapter Bluetooth z wolnymi slotami połączeń.
Integracje korzystające z mechanizmu Bluetooth w HA mogą użyć go bez własnego
protokołu komunikacji z zegarem.

## Cele, poza zakresem, czego nie wolno

Cele:

1. Zegar przekazuje do HA rozgłoszenia BLE (surowe bajty, RSSI) - zegar pojawia się
   w HA jako skaner Bluetooth przypisany do urządzenia Helios.
2. HA zestawia przez zegar połączenia GATT: połączenie, lista usług, odczyt, zapis,
   powiadomienia i potwierdzenia (notify / indicate), deskryptory, rozłączenie.
3. Integracja korzystająca z Bluetooth w HA może odczytać charakterystykę
   przez zegar bez zmian w swoim kodzie.
4. Proxy da się wyłączyć w opcjach integracji dla każdego zegara osobno.

Poza zakresem (na później, jeśli będzie potrzeba):

- urządzenia wymagające parowania (bonding, PIN),
- Bluetooth Classic,
- rozgłaszanie przez zegar (iBeacon, obecność),
- lokalizacja pomieszczeń na podstawie RSSI (Bermuda itp. dostanie dane i tak, ale nie
  jest to cel ani sprawdzian),
- konfigurowanie poszczególnych urządzeń BLE na zegarze.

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
  Zegar wysyła rozgłoszenia co 1 s w paczkach po najwyżej 50 pozycji. W paczce zostaje tylko najnowsze rozgłoszenie danego adresu. `wiek_ms` to czas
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

### 3.1 Uprawnienia i zgoda

Android 10 wymaga dostępu do lokalizacji dla skanów BLE. Helios prosi o
`ACCESS_COARSE_LOCATION` i `ACCESS_FINE_LOCATION` dopiero po uzgodnieniu
proxy z HA. Nie pobiera współrzędnych. Zgoda na mikrofon jest niezależna.
Po odmowie użytkownik może wrócić do ustawień z pozycji Bluetooth w menu.
Aplikacja nie włącza samodzielnie radia ani lokalizacji. Sprawdza te
ustawienia co 15 s również wtedy, gdy nie odbiera pakietów.

### 3.2 Skanowanie

Skan działa w usłudze aplikacji w trybie `SCAN_MODE_BALANCED`. Odstęp
między startami wynosi co najmniej 10 s. Przy zestawianiu połączenia
GATT aplikacja może wstrzymać skan na maksymalnie 15 s, po co najmniej
10 s skanowania. Kolejne identyczne rozgłoszenia tego samego urządzenia
są pomijane przez 3 s. Zamknięcie kanału i wyłączenie proxy zatrzymują skan.

Na zegarze z Androidem 10 po 30 minutach ciągłego skanowania system
[przełączał skan w tryb pasywny](https://android.googlesource.com/platform/packages/apps/Bluetooth/+/refs/heads/android10-dev/src/com/android/bluetooth/gatt/ScanManager.java#741).
Aplikacja nie otrzymywała błędu, a do HA przestawały docierać pakiety.
Od wersji 0.24.1 Helios odnawia skan przy pierwszym sprawdzeniu po
25 minutach jego pracy. Najpierw wysyła końcówkę bufora. Zachowuje
subskrypcję HA, pamięć duplikatów i połączenia GATT. Nadal sprawdza
zgodę użytkownika, stan radia, lokalizację i przerwy wymagane przez GATT.

W menu **HELIOS → Łączność** pod stanem skanera widać czas od ostatniego
lokalnie odebranego pakietu BLE. Po starcie skanu do pierwszego pakietu
widoczny jest komunikat o oczekiwaniu. Licznik w panelu HA dotyczy pakietów,
które dotarły do integracji po grupowaniu i odfiltrowaniu duplikatów.

### 3.3 Połączenia

Zegar oferuje trzy sloty GATT. Po połączeniu wywołuje `discoverServices`
bez żądania zwiększenia MTU. Początkowa wartość to 23, a zmianę zgłoszoną
przez Androida uwzględnia `onMtuChanged`. Utrata kanału kończy wszystkie
połączenia. Wyniki starej sesji nie trafiają do nowej.

## 4. Sprawdzenie

W wersji 0.24 potwierdzono na Lenovo Smart Clock 2 z Androidem 10 i HA
2026.12.2 rejestrację zdalnego skanera, przyrost licznika odebranych
pakietów i powrót skanowania po restarcie HA. W panelu widać stan proxy,
liczbę pakietów, czas od ostatniego pakietu i zajętość slotów.
Panel nie pokazuje adresów ani treści rozgłoszeń.

Testy automatyczne obejmują obsługę GATT i utratę sesji. Zgodność z konkretnym
urządzeniem należy potwierdzić oddzielnie. Sam przyrost licznika rozgłoszeń
nie potwierdza odczytu charakterystyki.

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

## Decyzje projektowe

1. Własny protokół na kanale `helios/*`, a nie serwer natywnego API ESPHome w aplikacji.
   Powód: kanał, uwierzytelnienie i cykl życia już istnieją; API ESPHome to protobuf,
   szyfrowanie Noise i osobny port nasłuchujący na zegarze.
2. Parowanie (bonding) poza zakresem 0.23.
3. Proxy domyślnie włączone.
4. 3 sloty połączeń.
5. Drzewo usług wraca w odpowiedzi na `bt.connect` - jedna wymiana zamiast dwóch.

## Ograniczenia

Brak obsługi Bluetooth Classic, parowania i rozgłaszania przez zegar.
