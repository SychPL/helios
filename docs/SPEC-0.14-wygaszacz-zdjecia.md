# SPEC 0.14 - wygaszacz sterowany z HA, z pokazem zdjęć

Rozwinięcie [SPEC 0.13](SPEC-0.13-wygaszacz.md). Wygaszacz przestaje być funkcją nocną i lokalną: tryb, czasy
i progi przychodzą z Home Assistanta, a tłem może być pokaz slajdów z domowego magazynu zdjęć.

Stan: tryby, czasy i progi działają od wydania 0.14. Pokaz zdjęć jest w wydaniu 0.25 obu projektów; wcześniej opcja w HA
istniała, ale zegar jej nie obsługiwał. Różnice wobec planu opisuje punkt 8.

## 1. Co się zmienia wobec 0.13

| | 0.13 (jest) | 0.14 (cel) |
| --- | --- | --- |
| kiedy wchodzi | tylko po ciemku | `off`, `dark` (jak dziś) albo `always` |
| skąd konfiguracja | ustawienia zegara | Home Assistant |
| tło | czerń | czerń **albo** pokaz slajdów |
| zegar | szary na czerni | ten sam, a na zdjęciu z przyciemnieniem i cieniem |

Logika decyzji z 0.13 zostaje bez zmian - `ScreensaverPolicy` dostaje tylko nowe parametry i jeden nowy tryb.
Tryb `always` to ta sama maszyna stanów z pominiętym warunkiem ciemności; warunki "nic nie wymaga uwagi"
obowiązują dalej, bo panel z powiadomieniem ma być widoczny także w dzień.

## 2. Konfiguracja po stronie HA

Rozszerzamy ładunek `appearance` o blok `screensaver` i podnosimy wersję formatu. Dziś `Appearance.parse()`
przyjmuje dokładnie trzy pola i wersję 1 - to jest zmiana po obu stronach, w `ha-helios` i w zegarze.

```json
{
  "version": 2,
  "theme": "night_blue",
  "screensaver": {
    "mode": "dark",            // off | dark | always
    "idle_seconds": 60,        // >= 15, bo tyle wynosi gwarancja po dotknięciu
    "dark_enter": 3,           // luksy; ignorowane w trybie always
    "dark_exit": 8,
    "photos": false,           // pokaz slajdów przy świetle; domyślnie wyłączony
    "photo_seconds": 120,      // co ile zmienia się zdjęcie
    "photo_dim": 45            // przyciemnienie zdjęcia w procentach
  }
}
```

Zegar waliduje każdą wartość i przy błędnej wraca do domyślnej, zamiast odmówić całej konfiguracji: wygaszacz
to nie jest funkcja, dla której warto wyłączyć panel. Brak bloku `screensaver` znaczy `mode: dark` z wartościami
domyślnymi, czyli zachowanie 0.13.

## 3. Skąd zdjęcia

**Zegar nie rozmawia z magazynem zdjęć.** Cały ruch idzie przez `ha-helios`, dokładnie tak jak dzisiejsze tło
panelu: integracja pobiera obraz, kadruje go do 800x480 i serwuje pod własną ścieżką, a zegar tylko prosi o
kolejny. Powody są trzy i każdy z osobna wystarcza:

- poświadczenia do magazynu zostają w HA, nie w aplikacji na zegarze stojącym w sypialni,
- kadrowanie i skalowanie robi maszyna z zapasem mocy, a nie Lenovo z 1 GB RAM,
- wymiana magazynu (Immich na PhotoPrism, katalog na album) nie wymaga dotykania zegara.

Źródłem jest **media source Home Assistanta**, więc obsługujemy każdy magazyn, który ma integrację z HA -
**Immich** jako pierwszy sprawdzony, dalej PhotoPrism, Nextcloud czy zwykły katalog lokalny. W konfiguracji
integracji podaje się identyfikator albumu albo ścieżkę; `ha-helios` losuje z niej zdjęcia.

Nowa ścieżka: `GET /api/helios/screensaver/next?after=<id>` zwraca gotowy obraz 800x480 wraz z nagłówkiem
identyfikatora, żeby zegar mógł poprosić o kolejny i nie dostać tego samego dwa razy pod rząd.

## 4. Wygląd

**Ciemność zawsze wygrywa ze zdjęciami.** Poniżej progu `dark_enter` wygaszacz pokazuje czerń, niezależnie od
tego, czy pokaz jest włączony - w nocy w sypialni świecące zdjęcie jest gorsze od braku wygaszacza. Pokaz
działa wyłącznie przy świetle i tylko wtedy, gdy `photos: true`; domyślnie jest wyłączony, bo to funkcja, którą
ktoś świadomie włącza dla konkretnego pokoju, a nie zachowanie, które ma się pojawić samo po aktualizacji.

- **Tło czarne**: jak w 0.13, szara godzina, data pod spodem. Tak wygląda każda noc.
- **Tło ze zdjęciem** (dzień, `photos: true`): zdjęcie na całym ekranie, na nim przyciemnienie `photo_dim`, godzina biała z miękkim
  cieniem. Cień jest konieczny, bo jasny kadr zjada szary tekst; samo przyciemnienie nie wystarcza przy
  zdjęciach o wysokim kontraście.
- Zmiana zdjęcia to przenikanie w pół sekundy, nie cięcie - nocą nagła zmiana jasności budzi.
- Przy braku zdjęcia (brak sieci, pusty album, błąd) wygaszacz pokazuje czerń. Nigdy nie pokazuje błędu na
  pełnym ekranie: to ma być zegar, nie komunikat.

## 5. Pamięć i sieć

- W pamięci trzymamy najwyżej dwa obrazy: bieżący i ten, który właśnie przenika. Zegar ma 1 GB RAM, a panel
  już dziś trzyma tło i okładki.
- Zdjęcia pobieramy z wyprzedzeniem jednego, nie więcej. Przy `photo_seconds: 120` to jedno żądanie na dwie
  minuty - w domowej sieci bez znaczenia, ale przy pokazie co 10 s już nie, więc dolna granica to 15 s.
- Po wyjściu z wygaszacza zwalniamy obrazy. Panel i tak przerysuje swoje tło.

## 6. Kryteria odbioru

1. `mode: always` - wygaszacz wchodzi po `idle_seconds` także w oświetlonym pokoju.
2. `mode: dark` - zachowanie identyczne z 0.13.
3. `mode: off` - wygaszacz nie wchodzi nigdy, niezależnie od światła i ciszy.
4. Zmiana trybu w HA działa bez restartu zegara i bez ponownego parowania.
5. `photos: true` przy świetle - po wejściu widać zdjęcie, po `photo_seconds` zmienia się przenikaniem.
5a. `photos: true` po ciemku - czerń, żadnego zdjęcia; po zapaleniu światła pokaz rusza przy następnym wejściu.
6. Godzina pozostaje czytelna na jasnym zdjęciu (biel z cieniem na przyciemnieniu).
7. Brak sieci w trakcie pokazu: zostaje ostatnie zdjęcie, a po jego wygaśnięciu czerń; żadnego komunikatu.
8. Błędna konfiguracja (np. `idle_seconds: 2`, `dark_exit` mniejsze od `dark_enter`) - wygaszacz działa na
   wartościach domyślnych, panel bez zmian.
9. Zużycie pamięci po godzinie pokazu nie rośnie (dwa obrazy, nie sto).

## 7. Ryzyka i pytania otwarte

- **Prywatność.** Zegar stoi w sypialni i pokazuje losowe zdjęcia z rodzinnego albumu. Album wybiera człowiek
  w HA, ale warto to powiedzieć wprost w dokumentacji: co trafi do albumu, to pokaże się na ścianie.
- **Immich w HA.** Integracja `immich` jest w Home Assistancie jako media source; przed implementacją trzeba
  potwierdzić na ich instalacji (HA 2026.8.3), czy jest dostępna i jakie identyfikatory albumów wystawia.
- ~~Jasność nocą.~~ Rozstrzygnięte przez użytkownika: w ciemności zawsze czerń, pokaz tylko przy świetle i
  tylko po świadomym włączeniu. Ten sam próg `dark_enter`, który decyduje o wejściu w tryb `dark`, decyduje
  o tym, czy tłem jest czerń czy zdjęcie - jedna liczba, dwie role, nic więcej do strojenia.
- **Wypalenie.** Przy pokazie slajdów problem znika sam; przy czerni pozostaje jak w 0.13.

## 8. Jak działa pokaz w wydaniu 0.25

**Album.** Wybiera się go w opcjach zegara w HA: Ustawienia -> Urządzenia i usługi -> Helios -> Konfiguruj -> "Album ze
zdjęciami". Lista zawiera foldery i albumy znalezione w źródłach multimediów HA; identyfikator można też wpisać ręcznie.
Formularz pobiera próbnie jedno zdjęcie tą samą drogą, którą pójdzie zegar, i nie zapisze pokazu, który niczego by nie
pokazał: gdy zegar nocny nie jest ustawiony na "Po każdej chwili ciszy" (`always`), gdy brakuje albumu albo gdy album jest
pusty lub nie do odczytania.

**Prośba zegara.** `GET /api/helios/screensaver/next?w=800&h=480&after=<id>`. Zegar podaje rozmiar swojego ekranu, więc
kwadratowy panel dostaje kwadratowe zdjęcie. Identyfikator w nagłówku `X-Helios-Photo` jest skrótem: nazwy plików
i albumów nie wychodzą z HA. Zegar jest rozpoznawany po swoim użytkowniku HA, więc nie sięgnie po album innego zegara.

| Odpowiedź | Znaczenie | Zegar pyta ponownie |
| --- | --- | --- |
| 200 | gotowy JPEG | jedno zdjęcie naprzód |
| 404 z `X-Helios-Photo: none` | pokaz wyłączony, brak albumu albo nic w nim nie da się otworzyć | po 10 minutach |
| 503, zwykłe 404, błąd sieci | integracja albo magazyn chwilowo nie odpowiada, np. HA dopiero wstaje | po 30 sekundach |

**Kolejność** jest losowa, ale stała, więc album przechodzi w całości bez powtórek i wytrzymuje dodawanie i usuwanie zdjęć.
Zegar pamięta swoje miejsce do restartu aplikacji. Listę zdjęć integracja czyta ponownie co pół godziny, w tle. Pliku, którego
nie da się otworzyć, nie próbuje drugi raz. Magazyn, który nagle twierdzi, że album jest pusty, nie kasuje znanych zdjęć.

**Kadr.** Zdjęcie wypełnia ekran. Gdyby kadrowanie miało zabrać ponad jedną trzecią obrazu, zdjęcie jest pokazywane w całości
na własnym rozmytym tle. Dotyczy to głównie portretów, którym zwykły kadr 5:3 obciąłby głowy.

**Różnice wobec planu:**

- Kryterium 5a: po zapaleniu światła zdjęcia wracają same, bez czekania na następne wejście wygaszacza. Po zgaszeniu
  znikają od razu.
- Pokaz działa tylko w trybie `always`. W trybie `dark` zegar nocny pojawia się wyłącznie po ciemku, a wtedy ma być czarny.
- Zegar nocny włączony ręcznie z menu jest zawsze czarny.

**Ograniczenia.** Otwierane są formaty, które zna Pillow w HA: JPEG, PNG, WebP, AVIF, GIF, TIFF. HEIC z iPhone'a leżący
w zwykłym folderze jest pomijany. Album czytany jest z podfolderami, do 500 folderów i 5000 zdjęć. Obraz większy niż 24 mln
pikseli jest odrzucany, chyba że to JPEG, bo ten da się od razu wczytać w pomniejszeniu.

**Sprawdzenie.** Kryteria 5, 5a i 6, brak nowych zdjęć (z kryterium 7) i zwalnianie pamięci (kryterium 9) przeszły na emulatorze
800x480 ze zdjęciami kadrowanymi kodem integracji. Przy utracie całego połączenia z HA zegar nocny ustępuje panelowi z
komunikatem, tak jak przed 0.25, więc tej części kryterium 7 nie spełnia. Droga przez widok HA, której używa Immich, ma test z podstawionym magazynem; z prawdziwym
Immichem jej nie sprawdzono. Pokaz na fizycznym zegarze nie był jeszcze oglądany.
