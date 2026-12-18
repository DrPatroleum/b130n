# Apki na Androida: Diety, Pogoda IMGW, Gdzie jestem i Bieganie

Kalkulator diet krajowych i zagranicznych z b130n w wersji na telefon.

Pobieranie: zakładka Releases, wydanie „Diety na Androida (najnowsza wersja)”, plik `Diety.apk`.
Przy pierwszej instalacji Android zapyta o zgodę na instalowanie aplikacji z przeglądarki lub menedżera plików.

Każdy push do `main`, który zmienia coś w `android/`, uruchamia testy i nowy build (GitHub Actions).
Kolejne wersje są podpisane tym samym kluczem (`keystore/diety.keystore`), więc instalują się na poprzednią.

Lokalnie: otwórz katalog `android/` w Android Studio albo `./gradlew assembleRelease`.

Stawki: dieta krajowa 45 zł (od 01.01.2023, można zmienić w apce), diety zagraniczne wg załącznika
do rozporządzenia MPiPS z 29.01.2013 r. w brzmieniu od 29.11.2022 r. (`Rates.kt`).

## Pogoda IMGW (moduł `pogoda/`)

Widget 4×2 na ekran główny: duży zegar, dzień tygodnia, pełna data i odliczanie do najbliższego wschodu
albo zachodu Słońca (tyka co sekundę), a niżej ikona pogody (dotknięcie odświeża dane), temperatura w °C
z odczuwalną i opis słowny: siła i kierunek wiatru, ciśnienie z tendencją (gdy rośnie albo spada),
wilgotność i opad. Dotknięcie reszty widgetu otwiera apkę.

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

Trendy i Słońce:
- tendencja ciśnienia z ostatnich 3 godzin (stałe, rośnie/spada, szybko, gwałtownie; progi 1, 3,5 i 6 hPa)
  na widgecie przy ciśnieniu, w apce także z liczbą,
- porównanie temperatury z wczoraj o tej samej porze (apka),
- wschód i zachód Słońca, długość dnia i jej zmiana względem wczoraj (apka); na widgecie odliczanie do
  najbliższego wschodu albo zachodu, tykające co sekundę. Liczone dla telefonu (w trybie lokalizacji),
  dla stacji albo dla Tarczyna, z dokładnością kilku minut.
Trendy wymagają historii pomiarów: tendencja ciśnienia pojawi się po ok. 3 godzinach, porównanie z wczoraj po dobie.

## Gdzie jestem (moduł `gdzie/`)

Prosta apka z trzema zakładkami. Wszystko działa tylko wtedy, gdy apka jest na ekranie (nic nie zbiera w tle).

Pozycja: współrzędne (dziesiętnie i w stopniach, minutach, sekundach) z dokładnością, wysokość n.p.m., prędkość
i kierunek jazdy, kompas wskazujący północ geograficzną (z poprawką o odchylenie magnetyczne w Twoim miejscu),
mapa OpenStreetMap (osmdroid, bez klucza API), przyciski Udostępnij (link do Google Maps), Kopiuj i Mapy
oraz przełącznik „Nie wygaszaj ekranu”.
Wysokość: na Androidzie 14+ z modelu geoidy wbudowanego w system, na starszych z GPS minus ok. 33 m
(przybliżona wysokość geoidy w Polsce).

Satelity: ile satelitów jest widocznych i używanych do pozycji, z podziałem na GPS, Galileo, GLONASS, BeiDou
i pozostałe, wykres nieba (gdzie dokładnie wiszą), siła sygnału każdego satelity i czy telefon łapie drugą
częstotliwość (L5/E5).

Sieć:
- komórkowa: operator, technologia (2G/3G/4G/5G), siła, jakość i zakłócenia sygnału z opisem słownym, pasmo
  i częstotliwość, numer stacji (eNB) i sektor, numer komórki, TAC/LAC, PCI, odległość od masztu z Timing Advance
  i lista sąsiednich komórek. Położenie komórki, do której jesteś podpięty, pokazuje się na mapie samo:
  apka pyta otwartą bazę beaconDB (bez klucza, `api.beacondb.net/v1/geolocate`, z wyłączonym przybliżaniem
  po obszarze i adresie IP), a gdy jej tam nie ma i wkleisz darmowy klucz z opencellid.org, także OpenCellID.
  Przy przełączeniu na inną stację mapa odświeża się sama,
- Wi-Fi: sieci w pobliżu z siłą sygnału, pasmem i kanałem, zabezpieczeniem i adresem BSSID,
- Bluetooth: urządzenia BLE i klasyczne w pobliżu z siłą sygnału, orientacyjną odległością, producentem
  (z identyfikatora firmy w ogłoszeniu BLE) i typem urządzenia.

Pobieranie: Releases, wydanie „Gdzie jestem na Androida (najnowsza wersja)”, plik `Gdzie.apk`.

Stacje i prognoza (od wersji 1.0.26):
- pomiary z najbliższej Ci stacji IMGW spośród wszystkich: synoptycznych (co godzinę) i automatycznych
  (`/api/data/meteo`, kilkaset stacji, co 10 minut). Wybierana jest najbliższa stacja z aktualną temperaturą.
  Pełna lista stacji automatycznych (~0,5 MB) jest pobierana przy otwarciu apki, po przemieszczeniu o ponad 2 km
  albo raz w tygodniu; w tle widget pobiera tylko jedną stację (`/api/data/meteo/id/{kod}`, ~1 KB),
- stacje automatyczne nie mierzą ciśnienia: bierzemy je z najbliższej stacji synoptycznej i podpisujemy w apce,
- temperatura przy gruncie tam, gdzie stacja ją mierzy (w apce),
- prognoza z Open-Meteo (bez klucza, do użytku niekomercyjnego, CC BY 4.0) dla Twojej lokalizacji:
  jutro (z przebiegiem co 3 godziny), 3 dni, 7 dni.

## Bieganie (moduł `bieganie/`)

Dziennik biegów zamiast Excela. Każdy bieg wpisuje się w osobne pola: data (domyślnie dziś), godziny, minuty,
sekundy, kilometry (z przecinkiem albo kropką) i kalorie aktywne z zegarka. Apka od razu pokazuje tempo.

Na górze rok (strzałki przełączają lata) i podsumowanie: kilometry, łączny czas, spalone kilogramy
(kcal / 7700, jak w arkuszu), liczba biegów, średni dystans, średnie tempo i suma kcal.
Niżej lista biegów z danego roku, od najnowszego; dotknięcie biegu otwiera edycję i usuwanie.
„Eksport CSV” udostępnia wszystkie biegi jako tekst (np. do maila albo na Dysk).

Przy pierwszym uruchomieniu apka wczytuje historię z `Bieganie.xlsx` (`assets/historia.csv`, arkusze 2024–2026).
Tamte biegi nie mają dat, więc na liście są jako „Bieg nr N”; datę można im dopisać w edycji.
Dane leżą tylko w telefonie (plik `biegi.json` w pamięci apki), bez internetu i bez uprawnień.

Pobieranie: Releases, wydanie „Bieganie na Androida (najnowsza wersja)”, plik `Bieganie.apk`.
