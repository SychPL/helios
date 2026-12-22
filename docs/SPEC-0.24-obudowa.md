# SPEC 0.24 - obudowa zegara: stuknięcie i wyłącznik mikrofonu

Funkcje wydania 0.25 obu projektów. Mechanizm odczytano z firmware'u OTA 627 i sprawdzono na emulatorze
z atrapą usług fabrycznych. **Na fizycznym zegarze jeszcze go nie potwierdzono** - jak to zrobić, opisuje punkt 6.

## 1. Po co

W nocy najbliższym przyciskiem jest obudowa zegara, a nie ekran. Firmware wykrywa stuknięcie w obudowę i rozsyła je
aplikacjom, a Helios dotąd tego nie używał.

Druga rzecz to fizyczny wyłącznik mikrofonu. Wycisza mikrofon każdej aplikacji i żadnej o tym nie mówi, więc
Helios "słuchał" ciszy, a użytkownik widział tylko brak reakcji.

## 2. Co daje firmware

Oba sygnały docierają do zwykłej aplikacji: bez roota, bez uprawnień, bez usług Google.

| Sygnał | Droga | Co niesie |
| --- | --- | --- |
| stuknięcie | akcelerometr mc3410 (przerwanie any-motion, próg stały w sterowniku) -> klawisz 249 -> `PhoneWindowManager` -> broadcast `com.tonly.KEYCODE_TAP` | samo zdarzenie, pół sekundy po fakcie |
| wyłącznik mikrofonu | GPIO -> eksportowana usługa `com.google.assistant.oemapp/.ScoriaAssistantOemService`, deskryptor `com.google.assistant.IAssistantOemService`, transakcja 6 | `IMicMuteStateListener`, kod 1: 0 = wyciszony, 1 = włączony; pierwszy odczyt przychodzi od razu po rejestracji |

Ograniczenia, których Helios nie obejdzie:

- To ruch, a nie kliknięcie. Telefon odłożony na dock, przesunięcie zegara albo głośny bas mogą zadziałać tak samo.
- Sterownik wycisza przerwanie na 500 ms, więc podwójnego stuknięcia nie da się odróżnić.
- Próg czułości jest stałą w sterowniku, zmienić go może tylko root.
- W jądrze jest drugi sterownik akcelerometru, mir3da, który o stuknięciu niczego nie zgłasza. Zegar z tym układem
  nigdy nie wyśle stuknięcia. Encja w HA pozostanie wtedy w stanie `unknown`.
- Nie wolno rejestrować w Heliosie surowego `TYPE_ACCELEROMETER`: jego wyrejestrowanie usypia mc3410 i prawdopodobnie
  wyłącza stuknięcie do restartu zegara.

## 3. Co robi stuknięcie

Każde stuknięcie idzie najpierw do Home Assistant jako zdarzenie (pkt 5). O resztę pyta `CasingTap.decide`:

1. **Coś woła o uwagę** (widoczny baner albo migająca lampka ostrzeżenia) - stuknięcie wycisza: baner znika, lampka
   przestaje migać. Nowe ostrzeżenie zamiga znowu, tak jak po "Wycisz lampkę" na liście. Baner czekający za zegarem
   nocnym bez migania lampki zostaje, bo nikt go jeszcze nie widział.
2. **Widać zegar nocny i jest ciemno** (albo zegar nocny włączono ręcznie) - lampka docka zapala się na poziomie
   z menu, następne stuknięcie ją gasi. Panel się nie budzi.
3. W każdej innej sytuacji zegar sam nie robi nic.

Zasada doboru: na stuknięciu wolno powiesić tylko to, co jest nieszkodliwe i co cofa następne stuknięcie. Nigdy zamek,
brama ani potwierdzenie. To samo warto zachować w automatyzacjach.

**Lampka i czujnik światła.** Lampka świeci na czujnik samego zegara, więc bez osłony zapalenie jej budziłoby panel.
`ScreensaverPolicy.lampOn()` trzyma zegar nocny i ostatnie rozpoznanie "ciemno", dopóki lampka świeci, i jeszcze 3 s po
zgaszeniu. Dotyk ekranu, hasło i ostrzeżenie budzą panel jak zawsze.

**Limit.** Stuknięcie bywa przypadkowe, więc lampka zapalona w ten sposób gaśnie sama po 10 minutach. Polecenie
z HA albo z menu znosi ten limit: skoro ktoś poprosił o lampkę wprost, ma świecić.

**Tryb dziecięcy** blokuje stuknięcie całkowicie, także zdarzenie w HA. Gdy na wierzchu jest inna aplikacja, stuknięcie
trafia tylko do HA.

## 4. Wyłącznik mikrofonu

- Menu, wiersz mikrofonu: podpis "Wyłączony przełącznikiem na obudowie".
- Ręczne rozpoczęcie rozmowy pokazuje ten sam powód i mimo to zaczyna słuchać. Wystarczy przesunąć wyłącznik i mówić.
- HA dostaje `binary_sensor` "Mikrofon wyłączony przełącznikiem". Ustawienie mikrofonu w Heliosie to osobna sprawa
  i ten czujnik go nie pokazuje.
- Brak usługi, obcy firmware albo brak odpowiedzi znaczą "nie wiadomo" (`null`, w HA `unavailable`), nigdy "wyciszony".

## 5. Kontrakt z Home Assistant

- Zegar zgłasza możliwość `tap` w `helios/connect`.
- Stuknięcie: `{"type": "helios/event", "event": "tap"}`. Bez kolejki i bez ponowień: przy zerwanym kanale przepada.
  Integracja starsza niż 0.25 odpowiada `unknown_command`, co niczego nie psuje.
- W HA powstaje `event` "Stuknięcie w obudowę" o klasie `button` i typie `single_press`, standardowym od HA 2026.12.
- Telemetria `helios/state` ma pole `mic_muted`: `true`, `false` albo `null`.

## 6. Sprawdzenie

Na emulatorze 800x480, z atrapą usług zbudowaną z fabrycznych interfejsów AIDL i z zastępczym HA:

- wyłącznik jest znany od startu, jego zmiana dociera do HA i do menu,
- stuknięcie przy świetle to samo zdarzenie, bez skutków na zegarze,
- stuknięcie ucisza migającą lampkę,
- w nocy zapala lampkę, a jej światło (30 lx na czujniku) nie budzi panelu; drugie stuknięcie gasi ją i noc trwa dalej,
- HA usłyszał każde stuknięcie.

Na fizycznym zegarze, bez ADB: po aktualizacji obu części otwórz w HA encję "Stuknięcie w obudowę" i stuknij kilka razy
w górę obudowy. Każde stuknięcie powinno zmienić godzinę ostatniego zdarzenia. Potem odłóż telefon na dock i puść
głośną muzykę, żeby zobaczyć, ile jest fałszywych. Z włączonym ADB to samo pokazuje `adb logcat | grep KEYCODE_TAP`.
Jeśli encja zostaje w `unknown`, zegar ma prawdopodobnie drugi akcelerometr.

Wyłącznik mikrofonu: przesuń go i sprawdź, czy czujnik w HA zmienia stan we właściwą stronę.

## 7. Poza zakresem

- Klawisze głośności (`com.tonly.KEYCODE_VOLUME_UP` / `_DOWN` idą tą samą drogą) - działają w systemie, nie ma powodu ich przejmować.
- Podwójne stuknięcie, czułość, kierunek - sprzęt ich nie daje.
- Osobne ustawienie wyłączające stuknięcie. Dodać, gdy ktoś zgłosi, że fałszywe mu przeszkadzają.
