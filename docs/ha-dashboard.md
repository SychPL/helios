# Ekran Heliosa konfigurowany w Home Assistant

## Duży zegar, ikona i wykres dobowy (Helios 0.24)

[Gotowy układ](../ha/helios-clock-024.yaml) zawiera zegar 3×2, lampę i cztery
czujniki. Podmień identyfikatory encji, a w istniejącym pulpicie wklej tylko
sekcję `helios`. Zegar dobiera rozmiar cyfr do kafelka i stosuje systemowy
format 12- lub 24-godzinny niezależnie od języka aplikacji.

![Układ na emulatorze z przykładowymi danymi](images/helios-024.png)

W schemacie 6 kafelek `tile` ma opcjonalne pole `display`. Pomiń je, aby
zachować dotychczasowy wygląd. Przed użyciem nowych trybów zaktualizuj
wszystkie zegary wyświetlające ten sam pulpit.

```yaml
- id: lampa
  type: tile
  entity: light.lamp
  column: 4
  row: 2
  width: 1
  height: 1
  display: icon
  tap_action: { action: toggle }

- id: temperatura
  type: tile
  entity: sensor.temp
  column: 2
  row: 3
  width: 2
  height: 1
  display: trend
```

- `icon` wyświetla samą ikonę. Działa ta sama intencja i potwierdzenie co na
  zwykłym kafelku. W przykładzie dotknięcie przełącza lampę. Bez `tap_action`
  lampa otwiera okno szczegółów.
- `trend` wymaga liczbowej encji `sensor.*` bez pola `attribute`. Pokazuje
  bieżący odczyt i statystyki za 24 zakończone godziny z rejestratora HA.
  Luki w historii pozostają puste. Jeżeli HA nie udostępnia statystyk,
  zegar nadal wyświetla aktualną wartość.

## Karta Odczyty - kilka encji w jednym kafelku (Helios 0.19)

W edytorze Heliosa w HA wybierz **Odczyty (1–3 encje)**. Dodaj encje w
kolejności wyświetlania i opcjonalne krótkie nazwy. Jednostki pochodzą z HA;
karta pokazuje wartości na żywo i nie zmienia nastaw `number`/`input_number`.
Trzy odczyty mieszczą się w kafelku 1×1. Brak danych jednego odczytu nie ukrywa
pozostałych. Wymaga aktualizacji aplikacji do 0.19.0 i integracji do 0.17.0.

```yaml
- id: pomiary
  type: entities
  column: 1
  row: 3
  width: 1
  height: 1
  title: Pomiary
  entries:
    - { entity: sensor.salon_temperature, title: Temp. }
    - { entity: sensor.salon_humidity, title: Wilgotność }
    - { entity: sensor.house_power, title: Pobór }
```

Szczegóły i zachowanie offline: [SPEC 0.21](SPEC-0.21-readings-card.md).

Cały dashboard poniżej stałego górnego paska pochodzi z sekcji `helios` panelu **Helios** (`/helios-clock`). Menu zegara (przytrzymanie HELIOS) i pasek statusu są stałe i lokalne; YAML nie może ich zmienić. Pełny kontrakt, walidacja i zachowanie offline: [SPEC 0.5](SPEC-0.5-ha-configurable-dashboard.md).

## Gdzie zmieniać ustawienia

Otwórz [Helios w HA](http://<home-assistant>/helios-clock), wybierz edycję pulpitu, a następnie z menu ⋮ edytor konfiguracji tekstowej. Zmieniaj główną sekcję `helios`, pozostawiając `views` z kartą instrukcji. Panel wymaga zalogowania kontem administratora; zegar łączy się własnym tokenem. Zapis odświeża zegar bez restartu: stary układ pozostaje zamrożony, aż przyjdzie snapshot encji nowego układu.

Przykład całego dokumentu: [ha/helios-clock.yaml](../ha/helios-clock.yaml). Skrót:

```yaml
helios:
  version: 2
  grid: { columns: 4, rows: 3 }
  items:
    - { id: clock, type: clock, column: 1, row: 1, width: 2, height: 2, title: Dom }
    - { id: weather, type: weather, entity: weather.forecast_dom, column: 3, row: 1, width: 2, height: 1 }
    - id: garage
      type: garage
      entity: cover.brama_garazowa
      column: 3
      row: 3
      width: 2
      height: 1
      title: Brama otwarta
      visible_when: { entity: binary_sensor.helios_show_open_garage_evening, state: "on" }
      confirmation: { enabled: true, text: Zamknąć bramę garażową? }
```

## Reguły w skrócie

- Siatka 4×3; `column`/`row` od 1, `width`/`height` w komórkach; pola nie mogą się nakładać ani wychodzić poza siatkę. Ukryty element zostawia puste miejsce.
- Typy i akcje: `clock` (bez encji), `weather` (encja `weather.*`, opcjonalnie `temperature_entity: sensor.*`), `entity` (dowolna encja, opcjonalnie `attribute`), `light` (`light.*`, dotknięcie = `light.toggle`), `cover` (`cover.*`, panel ▲ ■ ▼ z procentem otwarcia z `current_position`), `garage` (`cover.*`, dotknięcie = `cover.close_cover`, potwierdzenie domyślnie włączone).
- `visible_when` ma dokładnie `entity` i `state`. Logikę (pora dnia, prognoza) licz w HA i wystaw jako `binary_sensor`/pomocnika. `unknown`, `unavailable` i brak encji ukrywają element; po utracie połączenia ostatnia widoczność zostaje zamrożona, a dane oznaczone jako nieaktualne.
- Ikony: `information`, `weather-rainy`, `lightbulb`, `window-shutter`, `garage-open`, `music`. `clock` i `weather` nie przyjmują `icon`.
- `version: 3` dodaje opcjonalny typ `music` (bez `entity`, `tap_action` i `confirmation`, najwyżej jeden): kafelek otwiera bibliotekę i pilota Music Assistant, a przy zdalnym graniu pokazuje nazwę gracza i tytuł. Pole `music_layout` jest niedozwolone. Podczas lokalnego grania uchwyt `♪` przy prawej krawędzi (w połowie wysokości, na kolumnie 4 wiersz 2) zasłania fragment tego kafelka.
- `version: 5` dodaje w typie `entity` opcjonalne pole `off_entity` (encja `light.*`, zwykle grupa świateł). Kafelek nadal pokazuje tekst swojej encji, ale daje się dotknąć: pyta „Zgasić światła?” i wysyła jedno `light.turn_off` na encję z `off_entity`. Potwierdzenie jest domyślnie włączone i można mu zmienić tekst przez `confirmation.text`; `tap_action.action` przyjmuje tu wyłącznie `lights_off`. Bez `off_entity` kafelek `entity` pozostaje nieklikalny.
- Limity: 12 elementów, `title` do 40 znaków, `confirmation.text` do 80 znaków.

## `version: 6` - strony, kafelek `tile`, intencje, ikony `mdi:`

Przykład całego dokumentu: [ha/helios-clock-v6.yaml](../ha/helios-clock-v6.yaml). Wymaga Heliosa 0.12; starszy zegar odrzuca dokument i zachowuje poprzedni układ. Skąd się wziął ten schemat i co świadomie zostało poza nim, opisuje [SPEC 0.15](SPEC-0.15-dashboard-cards.md).

- Korzeń to `version: 6` i `pages` (1-8 stron `{ id, title?, items }`), bez `grid` (siatka jest zawsze 4×3) i bez `items` w korzeniu. Każda strona ma własne 12 pól, własne nakładanie i własny jeden `music`; `id` elementów są unikalne w całym dokumencie. Zegar subskrybuje encje wszystkich stron. Dokument 2-5 to jedna niejawna strona `main`.
- `tile` - jeden kafelek dla encji dowolnej domeny: `entity`, opcjonalnie `title` (domyślnie `friendly_name` encji), `icon`, `attribute` (pokazuje atrybut zamiast stanu), `tap_action.action`, `confirmation`, `visible_when`. Stan w słowach po polsku (światła, rolety, zamki, czujniki binarne wg `device_class`), liczby z jednostką (`21,4 °C`).
- `tap_action.action` to **intencja**, nie nazwa usługi. Dozwolone zależą od domeny encji, a domyślna działa bez `tap_action`:

  | domena | dozwolone | domyślna |
  |---|---|---|
  | `light`, `switch`, `input_boolean`, `fan` | `none`, `details`, `toggle`, `turn_on`, `turn_off` | `details` |
  | `cover` | `none`, `details`, `controls`, `open`, `close`, `stop` | `controls` (panel ▲ ■ ▼) |
  | `lock` | `none`, `details`, `lock`, `unlock` | `details` |
  | `script`, `scene`, `input_button`, `button` | `none`, `details`, `activate` | `activate` |
  | pozostałe (`sensor`, `binary_sensor`, `climate`, ...) | `none`, `details` | `details` |

  `details` otwiera na zegarze okno z wartością encji i przyciskami dozwolonych intencji. `none` czyni kafelek nieklikalnym. Intencja spoza listy domeny odrzuca dokument (`Encja light.x nie obsługuje akcji open`). Zamek (`lock`, `unlock`) zawsze pyta przed wykonaniem; `confirmation.enabled: false` jest dla niego odrzucane.
- Ikony: `icon: mdi:<nazwa>` z katalogu Material Design Icons 7.4.47 wbudowanego w aplikację (te same nazwy, które podpowiada HA). Sześć starych nazw (`information`, `weather-rainy`, `lightbulb`, `window-shutter`, `garage-open`, `music`) nadal działa i oznacza tę samą ikonę `mdi:`. Kafelek `tile` bez `icon` dostaje ikonę domeny (żarówka, roleta, kłódka, oko...), a jeśli encja ma własny atrybut `icon`, pokazuje ten. Nieznana nazwa odrzuca dokument.
- Typy 2-5 (`clock`, `weather`, `entity`, `light`, `cover`, `garage`, `music`, `cover_group`) działają w dokumencie 6 bez zmian; `light`, `cover` i `garage` da się zapisać jako `tile` z intencją `toggle`, `controls` i `close`.

## Dziś i jutro w kafelku pogody (Helios 0.13)

Kafelek `weather` szerszy niż jedna komórka dzieli się na dwie połowy: po lewej dziś, po prawej jutro. Każda połowa to ikona warunku i temperatura; pod dzisiejszą jest prędkość wiatru, pod jutrzejszą nocne minimum (`↓ 8°`). Warunek pogodowy niesie ikona - ta sama, której używa Home Assistant - więc nie zajmuje już linii tekstu. Opis dla czytnika ekranu zachowuje warunek słowami.

Prognozy **nie trzeba konfigurować**: zegar sam prosi Home Assistanta o dobową prognozę encji z kafelka (`weather/subscribe_forecast`, typ `daily`) i wybiera rekord po dacie jutra, nie po pozycji na liście. Nie jest do tego potrzebna żadna encja pomocnicza ani pakiet YAML. Gdy HA odmówi albo nie ma prognozy, prawa połowa po prostu nie powstaje, a kafelek pokazuje samo dziś - wtedy pod temperaturą wraca też warunek słowami.

Kafelek jednokomórkowy zostaje bez zmian: ikona, temperatura i linia z warunkiem oraz wiatrem.

Pola `forecast_entity` i `forecast_when` działają jak dotąd, czyli nadal **razem** (SPEC 0.9): ustawione, zamieniają całą zawartość kafelka na prognozę, gdy encja trybu jest w podanym stanie. To osobne zachowanie od prawej połowy i nie jest potrzebne, żeby zobaczyć jutro.

Format `version: 1` z wersji 0.4 nie jest migrowany automatycznie. Po instalacji 0.5 zaktualizuj YAML w HA albo uruchom `python tools/publish_ha_dashboard.py --replace` (Python: `websocket-client`, `PyYAML`; kopia poprzedniej konfiguracji trafia do `.local/`). Zakładka `menu-zegara` z 0.4 nie jest już używana i można ją usunąć.

## Strony na zegarze (Helios 0.15)

Dokument `version: 6` może mieć do 8 stron (`pages`). Zegar pokazuje jedną naraz: **przesunięcie palcem w lewo** przechodzi na następną, **w prawo** na poprzednią (bez zawijania). Nad kartami, w pasku pod napisem HELIOS, pojawiają się wtedy kropki stron - tylko na czas dotyku, gasną około 1,5 s po puszczeniu palca i niczego nie zasłaniają. Kropek nie da się kliknąć. Po 2 minutach bez dotyku zegar wraca na pierwszą stronę (otwarte okno panelu wstrzymuje ten licznik). Stuknięcie w kafelek działa jak dotąd; ruch wyraźnie w bok zabiera gest kafelkowi, więc nie wywoła jego akcji.

Warunkowe kafelki (`visible_when`) i ostrzeżenia działają na wszystkich stronach, także tych niewidocznych. Prognoza jutra jest jedna: dla pierwszego szerokiego kafelka pogody w dokumencie; szeroki kafelek z inną encją pogody pokaże samo dziś.

## Kafelek energii `energy` (Helios 0.14)

Kafelek tylko do odczytu, pomyślany na jedną komórkę: w górnej linii `produkcja / pobór` (np. `1392 / 702 W`), a pod nią duży procent baterii. Bez `battery_entity` dużą wartością jest sama para `produkcja / pobór`. Każda liczba ma jednostkę swojej encji z Home Assistanta; brak odczytu to kreska.

```yaml
- id: energia
  type: energy
  column: 4
  row: 2
  width: 1
  height: 1
  entity: sensor.goodwe_pv_power                     # moc z PV (wymagane, sensor)
  load_entity: sensor.goodwe_house_consumption       # zużycie domu (wymagane, sensor)
  battery_entity: sensor.goodwe_battery_state_of_charge  # bateria w % (opcjonalnie, sensor)
```

Domyślny tytuł to `PV`, a ikona `mdi:solar-power`; obie da się zmienić polami `title` i `icon`. Typ wymaga `version: 6` i Heliosa 0.14 - starszy zegar odrzuci dokument z tym kafelkiem i zostanie przy ostatnim dobrym układzie, więc najpierw zaktualizuj zegary, które ten dokument czytają.

## Kafelek "Uwagi" `alerts` (Helios 0.17)

Wszystkie ostrzeżenia w jednym kafelku zamiast osobnego warunkowego kafelka na każde z nich (SPEC 0.20). Kafelek pokazuje liczbę aktywnych ostrzeżeń i kilka najnowszych; stuknięcie wysuwa z prawej listę wszystkich z godziną "Aktywne od". Gdy nic nie obowiązuje, w jego miejscu może stać inna karta (`empty`), więc miejsce na pulpicie nie stoi puste.

```yaml
- id: uwagi
  type: alerts
  column: 1
  row: 3
  width: 2            # 1x1, 1x2 albo 2x1
  height: 1
  title: Uwagi        # opcjonalnie, domyślnie "Uwagi"
  empty:              # opcjonalnie: karta w tym miejscu, gdy wszystko jest znane i nic nie obowiązuje
    type: energy      # energy, climate, weather, clock albo tile; bez id i pozycji - bierze je z kafelka
    entity: sensor.goodwe_pv_power
    load_entity: sensor.goodwe_house_consumption
  sources:            # od 1 do 12; kolejność rozstrzyga tylko remisy
    - title: Garaż otwarty
      entity: sensor.helios_garaz_uwaga               # tekst w drugiej linii listy
      icon: mdi:garage-open                           # opcjonalnie
      blink: true                                     # opcjonalnie (Helios 0.18): lampka docka miga, póki trwa
      when: {entity: binary_sensor.helios_garaz_uwaga_pokaz, state: 'on'}
    - title: Światła
      entity: sensor.helios_zapalone_swiatla
      when: {entity: binary_sensor.helios_zapalone_swiatla_pokaz, state: 'on'}
      off_entity: light.helios_swiatla_do_sprawdzenia # opcjonalnie: przycisk "Zgaś" w liście
    - title: Śmieci jutro
      entity: sensor.helios_smieci_jutro
      when: {entity: binary_sensor.helios_smieci_jutro_pokaz, state: 'on'}
      done_entity: input_button.helios_smieci_wyniesione     # opcjonalnie (Helios 0.17.1): przycisk "zrobione" w liście
      done_label: Wyniesione                           # napis na nim, do 12 znaków, domyślnie "Zrobione"
    - title: Wiking był
      entity: sensor.helios_wiking_godzina
      show_since: false                               # bez godziny "Aktywne od"
      when: {entity: binary_sensor.helios_wiking_godzina_pokaz, state: 'on'}
```

- Ostrzeżenie jest aktywne, gdy encja z `when` ma znany stan równy `state`. Brak encji, `unknown`, `unavailable` albo brak połączenia z HA to "brak danych": kafelek pokazuje wtedy `-` i `Brak danych` (albo stopkę `Brak danych: N` obok aktywnych), a karta `empty` się nie pojawia. Dwa źródła z tym samym warunkiem to błąd.
- Karta `empty` wchodzi po 2 s ciszy i znika natychmiast, gdy coś się pojawi. Bez `empty` kafelek pokazuje `0` i `Brak uwag`.
- Lista: najnowsze na górze, godzina z `last_changed` encji warunku (restart HA ją przesuwa). "Zgaś" (`off_entity`) albo przycisk "zrobione" (`done_entity`: `script`/`input_boolean` - włączenie, `input_button`/`button` - naciśnięcie; najwyżej jeden z nich na źródło) pyta o potwierdzenie, sprawdza przed wysłaniem, że ostrzeżenie nadal trwa i cel ma znany stan, i nie ponawia polecenia. Listę zamyka X, wstecz, przesunięcie w prawo albo 2 minuty bez dotyku.
- `blink: true` przy najważniejszych źródłach: lampka docka miga (0,8 s / 1,2 s), dopóki któreś z nich jest aktywne, i wraca potem do swojego stanu. Miganie nie jest stanem lampki - HA go nie widzi, a włączenie lub wyłączenie lampki w trakcie zmienia tylko stan, do którego wróci. Przycisk "Wycisz lampkę" w liście (Helios 0.18.1) wycisza obecne wystąpienie; nowe znów miga.
- Aktywne ostrzeżenie blokuje wygaszacz tak jak warunkowe kafelki, gdy zegar ma to włączone.

Typ wymaga `version: 6` i Heliosa 0.17 - starszy zegar odrzuci dokument z tym kafelkiem i zostanie przy ostatnim dobrym układzie.

## Skróty lokalne i Predbat (Helios 0.20)

Trzy dodatkowe karty wymagają `version: 6` i aplikacji Helios 0.20 lub nowszej.
Można je wybrać w edytorze dashboardu integracji `ha-helios` 0.21 lub dodać do
listy `items` w YAML:

```yaml
- { id: spotify, type: spotify, column: 1, row: 1, width: 1, height: 1 }
- { id: asystent, type: assistant, entity: sensor.helios_voice_state, column: 2, row: 1, width: 1, height: 1 }
- { id: predbat, type: predbat, entity: predbat.status, column: 3, row: 1, width: 1, height: 1 }
```

`spotify` otwiera wyłącznie zainstalowaną aplikację `com.spotify.music`; nie
przyjmuje nazwy pakietu z YAML. `assistant` uruchamia tę samą rozmowę Assist co
przycisk zegara; encja z domeny `sensor` służy tylko do pokazania stanu.
`predbat` przyjmuje encję z domeny `predbat` i pokazuje jej stan oraz bieżący
atrybut `detail`. Przyszły plan ładowania i eksportu nie jest częścią tej karty.
Zastąp przykładową encję głosu rzeczywistą encją swojego zegara.

## Plan dnia `day_plan` (Helios 0.21)

Karta tylko do odczytu pokazuje najbliższe pozostałe dziś wydarzenie z
wybranego kalendarza i najwyżej dwa otwarte zadania. Lista `todo` jest
opcjonalna; bez niej karta pokazuje tylko wydarzenie. Domyślnie zajmuje 2×2
pola, ale rozmiar można zmienić. Wymaga `version: 6` oraz edytora integracji
`ha-helios` 0.21 lub nowszego, jeżeli konfigurujesz ją wizualnie. Edytor
pokazuje minimalną wymaganą wersję aplikacji oraz wersje zegarów korzystających
z pulpitu i odmawia zapisu, jeśli którykolwiek jest za stary.

```yaml
- id: plan_dnia
  type: day_plan
  column: 1
  row: 1
  width: 2
  height: 2
  calendar_entity: calendar.dom
  todo_entity: todo.domowe_zadania  # opcjonalnie
```

Zegar pobiera dane przez swoje istniejące, uwierzytelnione połączenie z HA:
`calendar.get_events` od teraz do lokalnej północy oraz `todo.get_items` ze
stanem `needs_action`. Odświeżanie następuje co pięć minut; karta nie zapisuje
wydarzeń ani zadań. Brak uprawnień do wybranej encji daje „Brak danych” dla jej
części, bez ukrywania drugiego źródła.
Kontrakt odpowiedzi opisują dokumentacje HA: [kalendarz](https://www.home-assistant.io/actions/calendar.get_events/)
i [lista zadań](https://www.home-assistant.io/actions/todo.get_items/).

## Obraz `image` i baner z HA (Helios 0.22)

Kafelek pokazuje ostatnie ujęcie encji `image.*` (np. `image.camera_front_person`
z Frigate - ostatnia wykryta osoba) albo klatkę z `camera.*`. Zdjęcie wypełnia
kafelek z przycięciem do środka, na dole jest wiek ujęcia („teraz”, „N min temu”,
potem godzina). Szczegóły: [SPEC-0.22-baner.md](SPEC-0.22-baner.md).

```yaml
- id: kurier
  type: image
  column: 3
  row: 1
  width: 2
  height: 2
  entity: image.camera_front_person   # image.* albo camera.*
  title: Front                        # opcjonalnie, domyślnie bez tytułu
  refresh: 10                         # tylko camera.*: co ile sekund (5-3600, domyślnie 10)
```

- `image.*`: nowe zdjęcie przy każdej zmianie stanu encji (nowe ujęcie); zmiana samego
  atrybutu `access_token` niczego nie pobiera.
- `camera.*` odświeża klatkę co `refresh` sekund, gdy panel jest widoczny.
  Od 0.24 dotknięcie otwiera pełnoekranowy podgląd MJPEG przez HA (do
  5 klatek/s, maksymalnie 2 MiB na klatkę). Dotknij ekranu, aby zamknąć.
  Podgląd zamyka się też po minucie, po opuszczeniu aplikacji i po utracie
  połączenia z HA. Gdy dostępne jest tylko zdjęcie, pojawia się „Ostatni kadr”.
  Encja `image.*` pozostaje statycznym zdjęciem.
- Encja nieznana albo nieudane pobranie: ostatnie dobre zdjęcie zostaje, a pod nim
  `Brak danych`.

Typ wymaga Heliosa 0.22.0. Baner wyskakujący nad pulpitem wywołuje automatyzacja akcją
`helios.show_banner` z integracji ha-helios (tytuł, tekst, opcjonalne zdjęcie z encji
`image.*`/`camera.*`, czas, mignięcie lampki, krótki sygnał, budzenie ekranu).

## Sterowanie i bezpieczeństwo

Zegar wywołuje wyłącznie usługi przypisane w kodzie do intencji (`ActionPolicy`): `toggle`/`turn_on`/`turn_off` w domenach przełączalnych, `cover.open_cover`/`stop_cover`/`close_cover`, `lock.lock`/`unlock`, `script.turn_on`, `scene.turn_on`, `input_button.press`, `button.press` oraz `light.turn_off` dla `off_entity` (także w źródłach kafelka `alerts`) i `turn_on`/`press` dla `done_entity` źródła `alerts` - zawsze dla encji wpisanej w YAML. Nazwy usług, cele ani dane usług nie pochodzą z konfiguracji; konfiguracja może natomiast uruchomić jawnie wybrany `script`/`scene`, którego skutki należą do HA. Polecenie nie jest ponawiane ani kolejkowane offline; brak odpowiedzi HA w 10 s daje komunikat. Token na zegarze ma prawa użytkownika HA, więc użyj dedykowanego użytkownika bez uprawnień administratora.

Domyślny adres panelu to `helios-clock`. Inny adres można podać w konfiguracji parowania jako `dashboard_path`. Mikrofon i hasło wybudzające nie są sterowane tym YAML.

API sprawdzono w HA 2026.8.3: [konfiguracja Lovelace](https://github.com/home-assistant/core/blob/2026.8.3/homeassistant/components/lovelace/websocket.py), [powiadomienia o zapisie](https://github.com/home-assistant/core/blob/2026.8.3/homeassistant/components/lovelace/dashboard.py), [subskrypcje encji](https://github.com/home-assistant/core/blob/2026.8.3/homeassistant/components/websocket_api/commands.py).
