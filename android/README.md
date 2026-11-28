# Diety (Android)

Kalkulator diet krajowych i zagranicznych z b130n w wersji na telefon.

Pobieranie: zakładka Releases, wydanie „Diety na Androida (najnowsza wersja)”, plik `Diety.apk`.
Przy pierwszej instalacji Android zapyta o zgodę na instalowanie aplikacji z przeglądarki lub menedżera plików.

Każdy push do `main`, który zmienia coś w `android/`, uruchamia testy i nowy build (GitHub Actions).
Kolejne wersje są podpisane tym samym kluczem (`keystore/diety.keystore`), więc instalują się na poprzednią.

Lokalnie: otwórz katalog `android/` w Android Studio albo `./gradlew assembleRelease`.

Stawki: dieta krajowa 45 zł (od 01.01.2023, można zmienić w apce), diety zagraniczne wg załącznika
do rozporządzenia MPiPS z 29.01.2013 r. w brzmieniu od 29.11.2022 r. (`Rates.kt`).
