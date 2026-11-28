# Apki na Androida: Diety i Pogoda IMGW

Kalkulator diet krajowych i zagranicznych z b130n w wersji na telefon.

Pobieranie: zakładka Releases, wydanie „Diety na Androida (najnowsza wersja)”, plik `Diety.apk`.
Przy pierwszej instalacji Android zapyta o zgodę na instalowanie aplikacji z przeglądarki lub menedżera plików.

Każdy push do `main`, który zmienia coś w `android/`, uruchamia testy i nowy build (GitHub Actions).
Kolejne wersje są podpisane tym samym kluczem (`keystore/diety.keystore`), więc instalują się na poprzednią.

Lokalnie: otwórz katalog `android/` w Android Studio albo `./gradlew assembleRelease`.

Stawki: dieta krajowa 45 zł (od 01.01.2023, można zmienić w apce), diety zagraniczne wg załącznika
do rozporządzenia MPiPS z 29.01.2013 r. w brzmieniu od 29.11.2022 r. (`Rates.kt`).

## Pogoda IMGW (moduł `pogoda/`)

Widgety na ekran główny:

- mały (3×1): duży zegar z datą i rokiem, ikona pogody i temperatura,
- główny (od 4×2): duży zegar z dniem tygodnia i pełną datą, ikona pogody (dotknięcie odświeża), temperatura
  w °C z odczuwalną i opis słowny: siła i kierunek wiatru („łagodny wiatr ze wschodu”), ciśnienie („ciśnienie
  bardzo wysokie”), wilgotność i opad. Sam dopasowuje układ do rozmiaru: wyższy dokłada „Polska teraz” (najzimniej
  i najcieplej, jedno pod drugim), najwyższy także wykres temperatury z ostatniej doby. Jakość powietrza jest
  w apce, nie na widgecie,
- duży: ten sam widget co główny, domyślnie wysoki.

Ikona pogody wynika z danych IMGW: opad (deszcz, śnieg albo deszcz ze śniegiem zależnie od temperatury),
silny wiatr, silny mróz, upał, a poza tym dzień albo noc (wschód i zachód Słońca liczone dla stacji).
Stacje synoptyczne nie podają zachmurzenia, więc ikona nie odróżnia słońca od pochmurnego nieba.

Najbliższa stacja według lokalizacji (opcjonalnie, w ustawieniach apki): apka bierze przybliżoną lokalizację
telefonu i wybiera najbliższą stację synoptyczną z aktualnym pomiarem. Współrzędne stacji pochodzą z listy
stacji automatycznych IMGW (`/api/data/meteo`, pobierana raz w tygodniu). Bez zgody na lokalizację w tle stacja
zmienia się przy otwarciu apki, ze zgodą także w samym widgecie.

Dotknięcie widgetu otwiera apkę: Twoja stacja, wykresy temperatury, ciśnienia i opadu z ostatnich 24/48/72 h,
lista wszystkich stacji IMGW sortowana po temperaturze, opadzie, wietrze,
wilgotności, ciśnieniu albo nazwie (dotknięcie stacji ustawia ją w widgecie).

Domyślnie stacja Warszawa, do zmiany w apce.

Pobieranie: Releases, wydanie „Pogoda IMGW na Androida (najnowsza wersja)”, plik `Pogoda.apk`.

Dane:
- IMGW: `danepubliczne.imgw.pl/api/data/synop`. Pomiary są co pełną godzinę, widget pobiera
  je o xx:20, a jeśli nowego pomiaru jeszcze nie ma, ponawia po 20 minutach.
- GIOŚ (nowe API v1): `api.gios.gov.pl/pjp-api/v1/rest/station/findAll` i `/aqindex/getIndex/{id}`. Brany jest
  indeks z najbliższej stacji w promieniu 30 km od Tarczyna, która go ma.
- Historia do wykresów to pomiary Twojej stacji zapisywane przez apkę przy każdym odświeżeniu (72 h wstecz).
- Odczuwalna: wskaźnik chłodu wiatru (T ≤ 10°C, wiatr > 4,8 km/h) albo wskaźnik upału (T ≥ 27°C, wilgotność ≥ 40%).

Słowne opisy na widgecie:
- wiatr według średniej prędkości: bezwietrznie (< 1 km/h), bardzo słaby (< 6), słaby (< 12), łagodny (< 20),
  umiarkowany (< 29), dość silny (< 39), silny (< 50), bardzo silny (< 62), wichura (< 89), gwałtowna wichura,
- ciśnienie zredukowane do poziomu morza: bardzo niskie (< 990 hPa), niskie (< 1005), w normie (do 1020),
  wysokie (< 1035), bardzo wysokie.
