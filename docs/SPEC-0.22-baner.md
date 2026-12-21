# SPEC 0.22 - baner z Home Assistant i kafelek obrazu (`image`)

Funkcja z wersji roboczej 0.22 weszła do wydania 0.24 obu projektów.
Ten dokument opisuje pierwotny zakres. Od 0.24 dotknięcie kafelka `camera.*`
otwiera również [podgląd MJPEG](ha-dashboard.md).

## Po co

Właściciel patrzy na zegar bardzo często i chce na nim zobaczyć, że ktoś przyszedł
(np. kurier): ostatnie ujęcie człowieka z wybranej kamery. Kamery idą przez Frigate,
który w HA wystawia dla każdej kamery encję `image.camera_<kamera>_person` - najlepsze
ujęcie ostatniej wykrytej osoby; stan encji to chwila wykrycia, a obrazek podaje
`/api/image_proxy/<encja>`.

Uzgodnione z właścicielem:

- Główna rzecz to **baner**, który wyskakuje nad dashboardem i może pokazać zdjęcie.
- Baner wywołuje **automatyzacja w HA** (akcja). O tym, *kiedy* baner ma się pojawić
  (np. nie w nocy, tylko dla jednej kamery), decyduje automatyzacja, nie zegar.
- Zwracanie uwagi jest **konfigurowalne**: mignięcie lampki i krótki dźwięk ("pim")
  można włączyć osobno.
- Domyślnie baner **budzi ekran** (także spod wygaszacza i nocnego zegara), z opcją
  "nie budź" dla banerów, które mogą poczekać.
- **Kafelek wyświetlający grafikę** wchodzi jako dodatek, nie zamiast banera.

Przy okazji odpowiada to częściowo na helios#6 (punkt 5, kamera): pokazujemy ujęcie,
nie strumień.

## Cele, poza zakresem, czego nie wolno

Cele:

1. Akcja `helios.show_banner` w HA, która pokazuje baner na wybranym zegarze.
2. Baner na zegarze: tytuł, opcjonalny tekst, opcjonalne zdjęcie z encji `image.*` albo
   `camera.*`, opcjonalne mignięcie lampki i dźwięk, czas wyświetlania, zamknięcie dotykiem.
3. Kafelek `image` na dashboardzie: ostatnie ujęcie z encji `image.*` albo `camera.*`
   z godziną ujęcia.

Poza zakresem (na później, jeśli będzie potrzeba):

- strumień wideo na żywo, powiększanie zdjęcia na cały ekran, przyciski akcji w banerze,
- encja `notify` dla zegara (natywne `notify.send_message`) - może dojść później jako
  cieńsza nakładka na ten sam mechanizm,
- odtwarzanie dowolnych plików dźwiękowych z HA (odtwarzacz w integracji nie ma `play_media`),
- historia banerów na zegarze.

Czego nie wolno (to byłaby porażka, nawet gdyby działało):

- baner pojawiający się bez wywołania z HA - zegar sam niczego nie wymyśla,
- baner, którego nie da się zamknąć albo który zostaje na ekranie na zawsze,
- zepsucie migania lampki z kafelka Uwagi (SPEC 0.20) albo mignięcia przy rozmowie z Nabu,
- token HA w logach, w diagnostyce albo w adresie zapisanym gdziekolwiek na zegarze,
- WebView albo nowa zależność do pokazania obrazka.

## 1. Akcja w Home Assistant: `helios.show_banner`

Rejestrowana przez ha-helios (`services.yaml` + tłumaczenia pl/en), widoczna w edytorze
automatyzacji z polami formularza.

| Pole | Typ (selektor) | Wymagane | Domyślnie | Zakres |
|---|---|---|---|---|
| `config_entry_id` | `config_entry` z integracji `helios` | tak | - | zegar, na którym pokazać |
| `title` | tekst | tak | - | 1-40 znaków |
| `message` | tekst | nie | brak | do 120 znaków |
| `image_entity` | encja z domen `image`, `camera` | nie | brak | - |
| `duration` | liczba (s) | nie | 60 | 5-3600 |
| `blink` | przełącznik | nie | wyłączony | - |
| `sound` | przełącznik | nie | wyłączony | - |
| `wake_screen` | przełącznik | nie | włączony | - |

- Jedno wywołanie = jeden zegar. Kilka zegarów to kilka wywołań w automatyzacji.
- Walidacja po stronie HA (schemat akcji): złe pole to błąd akcji, nic nie idzie do zegara.
- Zegar offline: akcja kończy się błędem `Helios is offline` (istniejące zachowanie
  `async_command`), niczego nie kolejkuje.
- Wynik zegara (pkt 2) przechodzi do HA jak przy innych komendach: `ok` albo błąd z kodem,
  który automatyzacja widzi (można go zignorować przez `continue_on_error`).

Przykład dla przypadku właściciela:

```yaml
triggers:
  - trigger: state
    entity_id: image.camera_front_person   # stan = chwila nowego ujęcia
    to: null   # tylko zmiana stanu; HA co 5 min zmienia atrybut access_token i bez tego baner wracałby co 5 min
conditions:
  - condition: time
    after: "07:00:00"
    before: "22:00:00"
actions:
  - action: helios.show_banner
    data:
      config_entry_id: <zegar w salonie>
      title: Ktoś przy drzwiach
      message: Kamera Front
      image_entity: image.camera_front_person
      blink: true
      sound: true
mode: single
```

## 2. Protokół: komenda `banner.show`

Nowa komenda na istniejącym kanale `command` (PROTOCOL.md, pkt 2). Zamknięta lista komend
w ha-helios (`PROTOCOL.md`) i w aplikacji (`HeliosDeviceClient.COMMANDS`) dostaje
`banner.show`:

```json
{ "type": "command", "request_id": "...", "command": "banner.show",
  "args": { "title": "Ktoś przy drzwiach", "message": "Kamera Front",
            "image_entity": "image.camera_front_person", "duration": 60,
            "blink": true, "sound": true, "wake_screen": true } }
```

- Aplikacja waliduje argumenty tak samo jak HA (te same zakresy); niezgodne to `invalid_args`.
- `banner.show` nie idzie przez wspólną kolejkę komend sprzętowych (`HeliosDeviceClient`:
  jeden wątek roboczy i zbiór zajętych zasobów `lamp`/`music`/`volume`). Ma własny zasób
  `banner`, nigdy nie odpowiada `busy` i jest przekazywany na wątek UI od razu, w kolejności
  przyjścia z kanału. Dzięki temu czekające `music.play` nie opóźnia banera, a z dwóch
  banerów przysłanych szybko po sobie wygrywa ten, który przyszedł później.
- Odpowiedź `ok` znaczy "baner przyjęty i pokazany albo czeka na obudzenie ekranu"
  (pkt 3.4). Nie czeka na pobranie zdjęcia - HA dostaje wynik w ciągu 10 s niezależnie
  od sieci.
- Panel Heliosa nie jest na wierzchu (otwarta inna aplikacja, ustawienia): `not_visible`.
  Baner nie jest wtedy zapamiętywany.
- Starszy zegar odpowiada na nieznaną komendę `unknown_command`; HA zamienia ten kod
  na komunikat, że zegar wymaga Heliosa 0.22. Numer `PROTOCOL` zostaje bez zmian.

## 3. Baner na zegarze

### 3.1 Wygląd

- Wysuwa się od góry nad dashboardem (i nad nocnym zegarem, jeśli budzi ekran), na całą
  szerokość ekranu. Dashboard pod spodem zostaje widoczny i nie przesuwa się.
- Baner jest nad **wszystkim** w aplikacji, także nad otwartymi panelami (roleta,
  klimat, szuflada Uwag, szczegóły, biblioteka muzyki, menu) i oknami potwierdzeń -
  każdy z nich to osobne okno `Dialog`, więc baner potrzebuje własnego okna na wierzchu,
  a nie widoku w `DashboardView`. Niczego nie zamyka: po zamknięciu banera otwarty panel
  jest dokładnie taki, jak był.
- Od wersji 0.24.1 w trybie dziecięcym baner pojawia się u dołu ekranu, żeby kłódka
  pozostała dostępna. Dotyk nie zamyka wtedy banera. Po odblokowaniu nadal aktywny
  baner wraca na górę i można go zamknąć.
- Bez zdjęcia: pasek z tytułem i tekstem, około 1/4 wysokości ekranu.
- Ze zdjęciem: wyższy, około 1/2 wysokości; zdjęcie po lewej (dopasowane w całości,
  bez przycinania - twarz kuriera nie może zostać ucięta), tytuł, tekst i godzina
  otrzymania po prawej.
- Kolory i fonty z bieżącego motywu (`Theme`), jak szuflada Uwag.
- Teksty pochodzą z HA i nie są tłumaczone (jak nazwy encji).

### 3.2 Zdjęcie

- Zegar pobiera je sam, raz, przy przyjęciu banera: `GET /api/image_proxy/<encja>` dla
  `image.*`, `GET /api/camera_proxy/<encja>` dla `camera.*`, z nagłówkiem
  `Authorization: Bearer` tokenu zegara. Token nigdy nie trafia do adresu ani do logów.
- Do czasu pobrania baner pokazuje miejsce na zdjęcie; gdy pobranie się nie uda
  (brak encji, brak uprawnień, timeout), baner zostaje z samym tekstem i w logu zdarzeń
  zegara jest wpis z kodem HTTP.
- Obraz jest skalowany przy dekodowaniu do rozmiaru miejsca w banerze (zegar ma mało
  pamięci); oryginał nie jest trzymany.

### 3.3 Czas i zamykanie

- Baner znika po `duration` sekundach od przyjęcia albo po stuknięciu w niego (stuknięcie
  zamyka, niczego nie wywołuje). Stuknięcie w baner nie przechodzi do kafelka pod spodem.
- Nowy baner, gdy poprzedni jeszcze wisi: zastępuje go i liczy swój czas od nowa
  (najnowszy wygrywa, bez kolejki).

### 3.4 Ekran, wygaszacz, nocny zegar

- `wake_screen: true`: przyjęcie banera działa jak dotyk (`wakePanel`) - zdejmuje
  wygaszacz/nocny zegar i podbija jasność.
- Każdy **widoczny** baner (w obu trybach) trzyma panel: dopóki jest na ekranie, wygaszacz
  ani nocny zegar nie wchodzą - niezależnie od opcji domu `notifications_block`. Ta opcja
  jest dla kafelków, które potrafią świecić całymi dniami; baner trwa najwyżej godzinę.
- `wake_screen: false`: ekran się nie budzi. Jeśli panel jest widoczny, baner pojawia
  się od razu; jeśli trwa wygaszacz, baner pokaże się, gdy ktoś obudzi ekran, o ile jego
  czas jeszcze nie minął (czas liczy się od przyjęcia, nie od pokazania).
- Rozmowa z Nabu albo pełny ekran muzyki: baner pojawia się nad nimi; nie przerywa
  rozmowy ani muzyki.

### 3.5 Lampka i dźwięk

- `blink` i `sound` działają od chwili przyjęcia banera, niezależnie od `wake_screen` -
  ten przełącznik dotyczy tylko ekranu. Cisza w nocy to sprawa automatyzacji (warunek albo
  `blink`/`sound` wyłączone), zgodnie z zasadą, że o zwracaniu uwagi decyduje HA.
- `blink: true`: lampka docka miga tym samym rytmem co przy Uwagach (0,8 s / 1,2 s)
  przez cały czas życia banera (także gdy czeka za wygaszaczem) i wraca do swojego stanu
  po jego zamknięciu albo wygaśnięciu. Lampka miga, gdy chce tego
  baner **albo** Uwagi; zamknięcie banera nie gasi migania Uwag i odwrotnie. Brak docka:
  miganie jest pomijane bez błędu.
- `sound: true`: jeden krótki sygnał "pim" przy przyjęciu banera, przez
  `ToneGenerator` na strumieniu muzyki (głośność urządzenia), jak sygnał przy rozmowie
  z Nabu. Nie powtarza się - także wtedy, gdy baner czekający za wygaszaczem (pkt 3.4)
  pokaże się później.

## 4. Kafelek `image`

```yaml
- id: kurier
  type: image
  column: 3
  row: 1
  width: 2
  height: 2
  entity: image.camera_front_person   # image.* albo camera.*
  title: Front                        # opcjonalnie
  refresh: 10                         # tylko camera.*: co ile sekund (5-3600, domyślnie 10)
```

- Wspólne pola karty jak w innych typach (`id`, pozycja, rozmiar, `title`, `visible_when`);
  rozmiar od 1x1 do całej siatki.
- `image.*`: obrazek pobierany przy starcie i ponownie przy każdej zmianie **stanu** encji
  (nowe ujęcie); zmiana samych atrybutów (HA odświeża `access_token` co 5 min) niczego
  nie pobiera. W rogu godzina ujęcia ze stanu encji: "teraz", "N min temu" do godziny,
  potem `HH:MM`, a dla ujęć sprzed dnia data.
- `camera.*`: obrazek co `refresh` sekund, tylko gdy panel jest widoczny i nie trwa
  wygaszacz; bez godziny ujęcia.
- Obraz wypełnia kafelek z przycięciem do środka (kafelek ma inne proporcje niż kamera;
  przy banerze nie przycinamy, bo tam liczy się cała scena).
- Brak danych (encja nie istnieje, `unavailable`, błąd pobrania): kafelek pokazuje
  ostatni poprawny obraz z dopiskiem `Brak danych`, a bez niego samą ikonę i `Brak danych`.
- Stuknięcie: bez akcji w tej wersji.
- Typ wymaga Heliosa 0.22.0; starsza aplikacja odrzuci dokument i zostanie przy
  ostatnim dobrym układzie (jak przy każdym nowym typie). Edytor ha-helios dodaje typ
  `image` z wyborem encji `image`/`camera`, a `CARD_MIN_APP` dostaje `image: '0.22.0'`.

## 5. Kolejność i sprawdzenie

Kolejność prac: najpierw baner (pkt 1-3, oba repozytoria), potem kafelek (pkt 4).
Oba wchodzą do 0.22.0.

Testy:

- ha-helios (pytest): schemat akcji (zakresy, wymagane pola, domeny encji), przekazanie
  komendy do koordynatora, błąd przy zegarze offline, rejestracja usługi.
- Aplikacja (testy jednostkowe jak `ScreensaverPolicy`/`AlertsModel`): walidacja argumentów
  `banner.show`, "najnowszy wygrywa", liczenie czasu od przyjęcia przy `wake_screen: false`,
  łączenie migania banera i Uwag.
- `schema.test.mjs`: walidacja kafelka `image` i minimalna wersja aplikacji.
- Na zegarze: automatyzacja z przykładu z prawdziwym Frigate - baner ze zdjęciem,
  mignięcie, "pim", zamknięcie stuknięciem, baner w nocy przy wygaszonym ekranie
  w obu trybach `wake_screen`, kafelek odświeżający się po nowym ujęciu.

## 6. Model zagrożeń

Zaufane: Home Assistant i jego administratorzy (automatyzacje wywołujące akcję),
kanał WebSocket zegara z jego tokenem, odpowiedzi `image_proxy`/`camera_proxy` z HA
zegara. Tekst banera i nazwa encji pochodzą z automatyzacji właściciela; walidujemy
długości i domenę encji (żeby zły formularz nie rozwalił układu ani nie wysłał zapytania
pod obcy adres - adres buduje zegar z własnego `url` HA i nazwy encji), ale nie bronimy się
przed złośliwym HA. Obraz z HA traktujemy jak artwork muzyki: dekodowany przez
`BitmapFactory` ze skalowaniem i limitem rozmiaru odpowiedzi; niepoprawny obraz = brak
zdjęcia, nie awaria. Głębsze utwardzanie (podpisy, sanitizacja treści obrazu,
ograniczanie częstotliwości wywołań akcji) jest poza zakresem tej wersji.

## 7. Rejestr odrzuconych uwag

- Code R1 (codex), uwaga do pkt 3.1: okno otwarte z wnętrza już otwartego panelu
  (np. potwierdzenie w szufladzie Uwag) może przykryć baner, bo nie zabiera aktywności
  fokusu, a tylko na tej zmianie baner wraca na wierzch. Przyjęte jako ograniczenie:
  użytkownik w tej chwili sam obsługuje panel, a stuknięcie w baner albo zamknięcie
  potwierdzenia przywraca widok; pełne rozwiązanie wymagałoby haków w każdym oknie.
- Code R6 (codex), uwaga do pkt 4: gdy stan `image.*` zmieni się w trakcie pobierania
  poprzedniego ujęcia, kafelek może przez chwilę pokazać starsze zdjęcie z czasem nowego.
  Przyjęte: zapamiętany klucz to stan sprzed zmiany, więc najbliższy tik (co sekundę)
  widzi nowszy stan i pobiera nowe ujęcie od razu - rozbieżność trwa sekundy, nie zostaje.
- Code R7 (codex), uwaga do pkt 3.5: zakończenie aktywności (Wstecz na panelu) gasi miganie
  trwającego banera. Przyjęte: to świadoma akcja przy zegarze, więc baner został zauważony
  (jak przy stuknięciu, które go zamyka); panel kończy się razem ze swoją sygnalizacją.
  Sam baner zostaje w pamięci procesu i wraca z miganiem, jeśli panel otworzy się przed
  końcem jego czasu. Inaczej niż przy przejściu do innej aplikacji (pkt 3.5, Code R2),
  gdzie panel tylko czeka w tle.

## Decyzje projektanta (do sprawdzenia przez właściciela)

Tych rzeczy właściciel nie przesądził; przyjęte tutaj i do zmiany jednym słowem:

1. Wybór zegara przez `config_entry_id` (stabilny, z listy w formularzu) zamiast `device_id`.
2. Domyślny czas banera 60 s, zakres 5 s - 1 h; brak trybu "do stuknięcia".
3. Najnowszy baner zastępuje poprzedni, bez kolejki.
4. Stuknięcie w baner tylko zamyka.
5. Zdjęcie w banerze w całości, w kafelku przycięte do środka.
6. Zegar sam pobiera zdjęcie (HA wysyła tylko nazwę encji).
7. Odpowiedź `not_visible`, gdy na wierzchu jest inna aplikacja.
8. Kafelek `image` obsługuje też `camera.*` z odświeżaniem co `refresh` sekund.
9. Baner nad wszystkim w aplikacji, łącznie z otwartymi panelami i potwierdzeniami
   (własne okno); niczego nie zamyka.
10. `blink` i `sound` działają od przyjęcia także przy `wake_screen: false`, czyli lampka
    może migać przy ciemnym ekranie; cisza w nocy to warunek w automatyzacji.
11. Widoczny baner zawsze trzyma panel przed wygaszaczem, niezależnie od `notifications_block`.

## Pozostawione wykonawcy

- Dokładne wymiary, animacja wysuwania, ikona miejsca na zdjęcie, wygląd "pim"
  (`TONE_PROP_BEEP` albo podobny krótki ton).
- Gdzie w kodzie żyje stan banera (`MainActivity` vs osobna klasa jak `AlertsDrawer`),
  byle logika czasu i łączenia migania była testowalna bez Androida.
- Treść tłumaczeń akcji w HA i wpisy w README/INSTALL oraz `ha-dashboard.md`.

## Changelog rund

- R1 (codex): `banner.show` poza wspólną kolejką komend i bez `busy` (pkt 2).
- Code R1 (codex): baner wraca nad panel otwarty po nim; baner przyjęty tuż przed pauzą
  nie ginie; spóźnione zdjęcie po zmianie encji kafelka jest odrzucane.
- Code R2 (codex): zdjęcia banera i kafelków na osobnych wątkach (nie czekają na siebie ani
  na inne zapytania); miganie banera trwa do jego końca także przy panelu w tle; nieudane
  zdjęcie zwija baner do samego tekstu.
- Code R3 (codex): godzina ujęcia zmienia się w datę o północy; baner (z miganiem i zdjęciem)
  przeżywa odtworzenie aktywności, np. zmianę języka w menu.
- Code R4 (codex): zdjęcie banera pobierane od razu, bez kolejki za zdjęciem starszego banera;
  kafelek bez danych pokazuje ikonę (`mdi:image` / `mdi:cctv`).
- Code R5 (codex): baner potwierdzony tuż przed odtworzeniem aktywności trafia do nowej;
  każde pobranie zdjęcia (kafelek, baner) na własnym wątku.
- Code R8 (codex): kafelki pobierają najwyżej dwa zdjęcia naraz (pamięć przy wielu kamerach),
  baner dalej bez kolejki; encja wracająca z `unavailable` pobiera zdjęcie od nowa, także
  dla tego samego ujęcia; porażka zdjęcia starszego banera nie zwija nowszego.
