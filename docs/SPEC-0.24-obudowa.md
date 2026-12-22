# SPEC 0.24 - obudowa zegara: stuknięcia i wyłącznik mikrofonu

Funkcje wydania 0.25 obu projektów. Sprawdzone 2026-12-22 na Lenovo Smart Clock 2 z OTA 627; wyniki są w punkcie 6.

## 1. Po co

W nocy najbliższym przyciskiem jest obudowa zegara, a nie ekran. Stuknięcie ma działać po omacku: na zegarze jako
nocne światło i wyciszenie ostrzeżenia, a w Home Assistant jako przycisk do własnych automatyzacji, na przykład "dwa
stuknięcia gaszą światło w pokoju".

Druga rzecz to fizyczny wyłącznik mikrofonu. Wycisza mikrofon każdej aplikacji i żadnej o tym nie mówi, więc
Helios "słuchał" ciszy, a użytkownik widział tylko brak reakcji.

## 2. Jak zegar wyczuwa stuknięcie

Helios sam liczy stuknięcia z surowego akcelerometru (`Knock`, 100 odczytów na sekundę), tylko gdy jest na ekranie.

Stuknięcie to skok od spokoju (poniżej 0,2 g) do co najmniej 0,6 g w jednym odczycie. Następne liczy się najwcześniej po
0,12 s, gdy obudowa zdąży się uspokoić. Seria kończy się po 0,5 s ciszy i dopiero wtedy wiadomo, ile ich było.

Progi pochodzą z nagrania na prawdziwym zegarze (`app/src/test/resources/knocks.txt`, odtwarza je `KnockTest`):

| Zdarzenie | Siła | Wynik |
| --- | --- | --- |
| lekkie stuknięcie palcem w górę obudowy | 0,8-5 g | liczone raz |
| mocne uderzenie | ponad 8 g, dzwoni do 0,4 s | liczone raz |
| kubek odstawiony obok, stukanie w biurko | do 0,3 g | nic |
| dotknięcie ekranu | do 0,9 g | wykluczone przez sam dotyk |
| telefon odłożony na dock | 1-2 g, narasta wolniej | zwykle nic, czasem jedno |

Dotyk, klawisz głośności (broadcast `com.tonly.KEYCODE_VOLUME_UP` / `_DOWN`) albo przesunięcie wyłącznika mikrofonu do 0,6 s przed
serią lub w jej trakcie unieważnia ją. Pod
otwartym menu i w trybie dziecięcym stuknięcia nie są liczone wcale, także dla HA.

**Dlaczego nie fabryczne stuknięcie.** Firmware ma własne: przerwanie akcelerometru, klawisz 249 i broadcast
`com.tonly.KEYCODE_TAP`, dostępny bez uprawnień. Odpadło po próbie na zegarze: próg 2,3 g jest wpisany w sterownik, więc
lekkie stuknięcia palcem go nie przekraczają (0 z 10), jedno uderzenie potrafi dać dwa zdarzenia, a podwójnego nie da się odróżnić.

**Koszt.** Około 12% jednego rdzenia, czyli 3% procesora zegara.

## 3. Co robi stuknięcie na zegarze

Każda seria idzie najpierw do Home Assistant (pkt 5). O resztę pyta `CasingTap.decide`:

1. **Coś woła o uwagę** (widoczny baner albo migająca lampka ostrzeżenia) - stuknięcie wycisza: baner znika, lampka
   przestaje migać. Nowe ostrzeżenie zamiga znowu, tak jak po "Wycisz lampkę" na liście. Baner czekający za zegarem
   nocnym bez migania lampki zostaje, bo nikt go jeszcze nie widział.
2. **Jedno stuknięcie, widać zegar nocny i jest ciemno** (albo zegar nocny włączono ręcznie) - ekran staje się nocnym
   światłem: ciepły bursztyn z godziną. Następne stuknięcie albo 10 minut go gasi.
3. W każdej innej sytuacji, także przy dwóch i więcej stuknięciach, zegar sam nie robi nic. To miejsce na automatyzacje.

**Dlaczego ekran, a nie lampka docka.** Lampka była pierwszym pomysłem i została zbudowana. Na prawdziwym zegarze stuknięcie
zrywa styki USB docka. Usługa fabryczna gubi wtedy polecenia bez błędu i odzyskuje dock po około 6 s, więc lampka zapalała się
z opóźnieniem albo wcale, a zapalonej nie dało się zgasić. Nie wracać do tego bez innego sprzętu.

**Światło i czujnik.** Ekran świeci na czujnik samego zegara. `ScreensaverPolicy` trzyma więc zegar nocny i ostatnie rozpoznanie
"ciemno", dopóki ekran świeci, i jeszcze 3 s po zgaszeniu. Dotyk, hasło i nowe ostrzeżenie budzą panel jak zawsze.

**Telefon.** Gdy ładowanie zacznie się do 10 s po stuknięciu, uznajemy, że stuknął odkładany telefon, i cofamy jego skutek.

Zasada doboru: na stuknięciu wolno powiesić tylko to, co jest nieszkodliwe i co cofa następne stuknięcie. Nigdy zamek,
brama ani potwierdzenie. To samo warto zachować w automatyzacjach.

## 4. Wyłącznik mikrofonu

Stan pochodzi z eksportowanej usługi `com.google.assistant.oemapp/.ScoriaAssistantOemService` (transakcja 6, wywołanie
zwrotne z kodem 1: 0 = wyciszony, 1 = włączony). Pierwszy odczyt przychodzi od razu po rejestracji.

- Menu, wiersz mikrofonu: podpis "Wyłączony przełącznikiem na obudowie".
- Ręczne rozpoczęcie rozmowy pokazuje ten sam powód i mimo to zaczyna słuchać. Wystarczy przesunąć wyłącznik i mówić.
- HA dostaje `binary_sensor` "Mikrofon wyłączony przełącznikiem". Ustawienie mikrofonu w Heliosie to osobna sprawa
  i ten czujnik go nie pokazuje.
- Brak usługi, obcy firmware albo brak odpowiedzi znaczą "nie wiadomo" (`null`, w HA `unavailable`), nigdy "wyciszony".

## 5. Kontrakt z Home Assistant

- Zegar zgłasza możliwość `tap` w `helios/connect`.
- Seria: `{"type": "helios/event", "event": "tap", "count": 2}`. Bez kolejki i bez ponowień: przy zerwanym kanale przepada.
  Integracja starsza niż 0.25 odpowiada `unknown_command`, co niczego nie psuje.
- W HA powstaje `event` "Stuknięcie w obudowę" o klasie `button`: `single_press` albo `multi_press` z atrybutem
  `press_count`. To typy standardowe od HA 2026.12.
- Telemetria `helios/state` ma pole `mic_muted`: `true`, `false` albo `null`.

## 6. Sprawdzenie na zegarze (2026-12-22)

- Nagranie wzorcowe: 5 lekkich i 5 mocnych stuknięć, 5 dotknięć ekranu, telefon na docku, kubek i biurko. Wynik z tabeli w pkt 2
  zachodzi w każdej fazie próbkowania 100 Hz.
- Próba w ciemno: 3 pojedyncze, 3 podwójne i 2 potrójne rozpoznane bezbłędnie. Dwie sekundy później zegar policzył jeszcze
  jedną parę. W zapisie to dwa prawdziwe wstrząsy (1,6 g i 5 g), najpewniej poprawianie zegara na docku.
- Klawisze głośności: z sześciu wciśnięć jedno dało pojedyncze stuknięcie, bo palec dotknął obudowy 0,8 s przed klawiszem.
- Nocne światło włącza się i gaśnie od stuknięcia, "puk-puk" go nie rusza, odłożenie telefonu nie dało fałszywego stuknięcia.
- Wyłącznik mikrofonu: kierunek stanu zgadza się z tym, co pokazuje fabryczny Asystent.

Zostaje do obejrzenia w codziennym użyciu: liczba przypadkowych stuknięć, głośna muzyka z głośnika zegara i drugi model
akcelerometru (mir3da), który ma sterownik w jądrze. Dziennik zdarzeń zegara zapisuje każdą serię jako `casing_tap`.

## 7. Poza zakresem

- Klawisze głośności - działają w systemie, nie ma powodu ich przejmować.
- Ustawienie czułości i wyłączenie stuknięć. Dodać, gdy ktoś zgłosi, że mu ich brakuje.
