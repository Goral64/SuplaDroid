# SuplaDroid

[English version](README.en.md)

Własny serwer SUPLA (Cloud, supla-server i baza danych) na starym telefonie z Androidem. Bez roota, bez
Dockera, bez kupowania Raspberry Pi. Telefon leży w szufladzie, więc niech się przyda.

**To wersja testowa.** Są dwie drogi: zwykła aplikacja do zainstalowania z pliku APK (nowa, bez
żadnych poleceń) albo wersja w Termuksie, od której zaczynałem. Chcę sprawdzić, jak to chodzi na różnych
telefonach, dlatego szukam chętnych do testów.

## Aplikacja (APK)

1. Na telefonie pobierz [SuplaDroid-0.5.0.apk](https://github.com/Goral64/SuplaDroid/releases/download/v0.5.0/SuplaDroid-0.5.0.apk).
2. Otwórz pobrany plik. Android zapyta, czy pozwolić przeglądarce instalować aplikacje. Zezwól i wróć do
   instalacji. Jeśli pojawi się ostrzeżenie Play Protect, wybierz „Zainstaluj mimo to”. Komunikat, że
   aplikacja nie jest zgodna z telefonem, oznacza Androida starszego niż 7: na takim telefonie SuplaDroid nie ruszy.
   Nie zadziała też na 32-bitowym Androidzie (częsty w telewizorach) ani na komputerze (Windows,
   emulatory), choć sama aplikacja się tam zainstaluje: programy serwera są tylko na 64-bitowy ARM.
3. Uruchom SuplaDroid. Pierwszy ekran pokazuje, czy telefon się nada (Android, RAM i wolne miejsce). Dalej podajesz
   e-mail i hasło do konta, zezwalasz na pracę w tle i aplikacja zakłada serwer. Trwa to 1–3 minuty.
4. Na końcu zobaczysz adres telefonu i Clouda, np. `http://192.168.1.50:8080`. Otwórz go w przeglądarce
   na komputerze i zaloguj się.

Serwer sam startuje po restarcie telefonu. O nowej wersji aplikacja powie sama i pobierze ją jednym
przyciskiem, dane zostają. „Otwórz” przy adresie Clouda otwiera go w przeglądarce na telefonie, a w menu „Więcej” są nowe hasło do konta, kopia zapasowa, ładowarka w gniazdku, dziennik (także wszystkie dzienniki serwera w jednym pliku do wysłania i zgłoszenie problemu), raporty i ręczne sprawdzenie aktualizacji.
Odinstalowanie aplikacji usuwa wszystko, razem z bazą.

W Cloudzie pojawia się też urządzenie „SuplaDroid (host)”, czyli sam telefon: poziom baterii, ładowanie,
temperatura baterii i wolne miejsce. Gdy w telefonie zostaje mniej niż 1 GB (albo 5% pamięci), aplikacja
pokazuje powiadomienie, bo bez miejsca baza danych przestaje zapisywać.

Telefon pracuje całą dobę na ładowarce, a bateria trzymana ciągle na 100% szybciej się zużywa i puchnie.
Jeśli ładowarka jest w gniazdku SUPLA połączonym z tym serwerem, wybierz je w menu „Więcej” → „Ładowarka
w gniazdku SUPLA”. SuplaDroid wyłącza gniazdko przy 80% baterii i włącza przy 40%. Wyłącza je zawsze
tylko na godzinę i co 20 minut przedłuża to, dopóki bateria nie spadnie, a gniazdko odlicza ten czas samo.
Gdy zatrzymasz serwer, ładowarka włącza się od razu. Gdy telefon albo serwer padnie, gniazdko samo włączy
ładowarkę najpóźniej po godzinie, nawet po zaniku prądu w międzyczasie. Telefon czasem nie łapie ładowania, gdy ładowarka dostaje prąd z już wpiętym kablem. Jeśli pół godziny po włączeniu gniazdka bateria nie przybywa, SuplaDroid wyłącza je na 10 sekund, najwyżej trzy razy, a potem pokazuje powiadomienie. W ustawieniach gniazdka ustaw stan po włączeniu zasilania na włączony. Sprawdzone na Zamel
SGW-01; gniazdka z GUI-Generic i SuplaDeviceGUI powinny działać tak samo.

W menu „Więcej” jest przycisk „Zrób kopię zapasową”: baza, hasła i ustawienia w jednym pliku,
który zapisujesz gdzie chcesz (Pobrane, dysk Google). Na nowym telefonie, albo po ponownej instalacji,
w kroku z kontem wybierasz „Przywróć z kopii” i wszystko wraca: konto, urządzenia, harmonogramy.
Urządzenia łączą się same, jeśli nowy telefon ma ten sam adres IP. Kopię trzymaj w bezpiecznym miejscu,
bo są w niej hasła.

Na działającym serwerze kopię przywracasz przyciskiem „Przywróć z pliku” w menu „Więcej”. Zastępuje ona
wszystko, co jest na serwerze. Przed przywróceniem aplikacja sama zapisuje obecny stan i wraca do niego,
jeśli przywracanie się nie uda.

Serwerem można też zarządzać z przeglądarki na komputerze. W menu „Więcej” włączasz „Panel w przeglądarce”
i otwierasz podany adres, np. `http://192.168.1.50:8081`. Logujesz się tym samym kontem co do Clouda.
W panelu widać nazwę telefonu, stan usług, baterię, wolne miejsce oraz ile pamięci i procesora zajmuje SuplaDroid, można pobrać kopię zapasową na komputer, wgrać kopię z komputera
na telefon (przywracasz ją potem w aplikacji, przyciskiem w ramce na ekranie stanu), przejrzeć dzienniki
(SuplaDroid, serwer SUPLA, Cloud, baza danych i inne) i pobrać je bez adresów e-mail, np. na forum, oraz uruchomić usługi ponownie. Panel jest domyślnie wyłączony. Włączaj go tylko w domowej sieci, bo telefon
otwiera port w każdym Wi-Fi, do którego się podłączy. Po 5 złych hasłach panel blokuje adres na kwadrans.

Tak samo przywrócisz SUPLA Cloud z pełnej kopii [SuplaOS](https://github.com/Goral64/SuplaOS), jeśli
była zrobiona bez hasła. Tędy da się też przenieść konto z publicznego SUPLA Cloud: SuplaOS przejmuje
je razem z historią, a jego kopię wczytujesz na telefonie. Przed zrobieniem kopii urządzenia muszą się
połączyć z SuplaOS, a przenoszenie trzeba tam zakończyć. SUPLA Scripts na telefon nie przechodzi.

Przejście z Termuksa na aplikację:

1. W Termuksie zaktualizuj SuplaDroid (polecenie z instalacji niżej) i wpisz `suplad backup`.
2. Zatrzymaj serwer w Termuksie: `suplad stop`, a jeśli używasz Termux:Boot, także
   `rm ~/.termux/boot/supladroid`. Obie wersje używają tych samych portów, więc naraz nie zadziałają.
3. Zainstaluj aplikację i w kroku z kontem wybierz „Przywróć z kopii”. W oknie wyboru pliku jest pozycja
   Termux, a w niej plik `supladroid-….tar.gz`.

Gdy wszystko działa, Termux można odinstalować.

Sprawdzone na Galaxy A5 2017 (Android 8), Galaxy A50 (Android 11) i Galaxy A54 (Android 17).

Dalej opisuję wersję w Termuksie. Rozdziały o urządzeniach, aplikacji SUPLA i ograniczeniach dotyczą obu.

## Co jest w środku

- SUPLA Cloud (oficjalne wydanie z GitHuba SUPLA; aplikacja ma go w środku, wersja w Termuksie pobiera
  go przy instalacji),
- supla-server i supla-scheduler z [supla-core](https://github.com/SUPLA/supla-core), skompilowane pod
  Androida, z kilkoma drobnymi poprawkami (w [`packages/supla-core`](packages/supla-core); jedna dodaje
  polecenie „wyłącz na czas” dla włączników, potrzebne do sterowania ładowarką),
- MariaDB 11.8, PHP, nginx z repozytorium Termuksa (w aplikacji skompilowane tak samo).

Na telefonie działa to tak samo jak instalacja z
[supla-docker](https://github.com/SUPLA/supla-docker): logujesz się do Clouda przez przeglądarkę, dodajesz
urządzenia, w aplikacji SUPLA wpisujesz adres swojego serwera.

## Wymagania

Aplikacja sama sprawdza telefon na pierwszym ekranie. Dla wersji w Termuksie:

- Android 7 lub nowszy, w wersji **64-bitowej** (arm64-v8a). Sam 64-bitowy procesor nie wystarczy: sporo
  tańszych telefonów ma na nim 32-bitowego Androida i wtedy SuplaDroid nie ruszy.
- Co najmniej 2 GB RAM. Sam serwer zajmuje około 300 MB.
- Około 2 GB wolnego miejsca (sam Termux z serwerem zajmuje około 1,6 GB).
- Wi-Fi w tej samej sieci co urządzenia SUPLA. Najlepiej ustaw w routerze stały adres IP dla telefonu.
- Ładowarka. Telefon ma działać cały czas.

Najprościej sprawdzić telefon skryptem. Zainstaluj Termux (punkt 1 niżej) i wklej:

```
curl -fsSL https://github.com/Goral64/SuplaDroid/releases/latest/download/check.sh | bash
```

Skrypt niczego nie instaluje ani nie zmienia. Sprawdza Androida, RAM, miejsce i Wi-Fi i na końcu mówi, czy
telefon się nada. Ostrzega też przed tym, czego jeszcze nie sprawdziłem: Android 12 i nowsze potrafią
ubijać procesy w tle, a telefony Xiaomi, Huawei i kilku innych marek usypiają aplikacje szczególnie
chętnie. Jeśli Termux w wersji arm64-v8a w ogóle nie chce się zainstalować, telefon ma 32-bitowego
Androida i odpada.

Sprawdzone na Galaxy A5 2017 (Android 8, 3 GB RAM) i Galaxy A50 (Android 11, 4 GB RAM).

## Instalacja

1. Zainstaluj **Termux** z GitHuba. Wersja ze Sklepu Play nie nadaje się. Jeśli ją masz, najpierw ją
   odinstaluj.
   - Na telefonie otwórz w przeglądarce [github.com/termux/termux-app/releases](https://github.com/termux/termux-app/releases).
   - Przy najnowszej wersji rozwiń „Assets” i pobierz plik kończący się na `arm64-v8a.apk`, np.
     `termux-app_v0.118.3+github-debug_arm64-v8a.apk`.
   - Otwórz pobrany plik. Android zapyta, czy pozwolić przeglądarce instalować aplikacje. Zezwól i wróć do
     instalacji. Jeśli pojawi się ostrzeżenie Play Protect, wybierz „Zainstaluj mimo to”.
   - Uruchom Termux i poczekaj, aż skończy się przygotowywać (pojawi się znak `$`).

   Termux jest też w [F-Droid](https://f-droid.org/packages/com.termux/), jeśli wolisz tę drogę.
2. W ustawieniach Androida wyłącz optymalizację baterii dla Termuksa (Aplikacje → Termux → Bateria → bez
   ograniczeń). Inaczej telefon uśpi serwer.
3. Otwórz Termux i wklej:

   ```
   curl -fsSL https://github.com/Goral64/SuplaDroid/releases/latest/download/install.sh | bash
   ```

   Instalator ściągnie paczki, zapyta o e-mail i hasło do konta SUPLA i uruchomi wszystko. Trwa to 5–10
   minut, zależnie od telefonu i internetu.
4. Na końcu zobaczysz adres Clouda, np. `http://192.168.1.50:8080`. Otwórz go w przeglądarce na komputerze
   i zaloguj się.

Jeśli w Termuksie masz już własną bazę MariaDB z danymi, instalator przerwie pracę i nic nie zmieni.
SuplaDroid potrzebuje MariaDB 11.8, bo z wersją 13 z Termuksa nie działają migracje Clouda.

## Urządzenia i aplikacja

- W urządzeniu (np. GUI-Generic) jako serwer wpisz adres IP telefonu i e-mail konta. Serwer ma
  samopodpisany certyfikat, więc jeśli urządzenie sprawdza certyfikat serwera, trzeba to wyłączyć.
- Rejestracja nowych urządzeń jest włączona przez 7 dni od założenia konta. Potem włączasz ją w Cloudzie
  jak zwykle.
- W aplikacji SUPLA: ustawienia konta → zaawansowane → adres serwera = adres IP telefonu.

## Sterowanie

W Termuksie:

```
suplad status      # co działa
suplad info        # adresy i konto
suplad stop        # zatrzymaj
suplad start       # uruchom
suplad logs        # ostatnie wpisy z logu supla-server
suplad logs stats  # pomiary zapisywane co godzinę (procesor, pamięć, usługi, bateria)
suplad logs pack   # wszystkie dzienniki w jednym pliku, bez adresów e-mail
suplad issue "opis" [nick]   # zgłoszenie problemu z dziennikami, w odpowiedzi kod na forum
suplad backup      # kopia bazy i ustawień do jednego pliku
suplad restore P   # przywróć z kopii (SuplaDroid albo SuplaOS bez hasła)
suplad password    # nowe hasło do konta, gdy zapomnisz starego
suplad charger N   # ładowarka w gniazdku o ID kanału N (suplad charger list - lista, off - wyłącz)
suplad panel on    # panel w przeglądarce na porcie 8081 (off - wyłącz)
suplad boot        # uruchamiaj po restarcie telefonu (potrzebna aplikacja Termux:Boot)
suplad uninstall   # usuń bazę i ustawienia
```

Termux musi zostać uruchomiony (w powiadomieniach widać „Termux”). Usługi pilnuje mały nadzorca: jeśli
coś padnie, podnosi to w ciągu minuty. Gdy telefon dostanie inny adres IP, SuplaDroid sam poprawia
ustawienia, ale urządzenia i aplikację trzeba wtedy przestawić ręcznie, więc lepiej mieć stały adres.

## Uruchamianie po restarcie telefonu

1. Zainstaluj aplikację **Termux:Boot** z [GitHuba](https://github.com/termux/termux-boot/releases) (plik
   `termux-boot-app_..._github.debug.apk`), tak samo jak Termuksa. Musi pochodzić z tego samego źródła co
   Termux: oba z GitHuba albo oba z F-Droid.
2. Otwórz Termux:Boot raz.
3. Wyłącz optymalizację baterii także dla Termux:Boot (Aplikacje → Termux:Boot → Bateria → bez
   ograniczeń). Bez tego nowsze Androidy wstrzymują go po restarcie i serwer nie wstaje.
4. W Termuksie wpisz `suplad boot`.

Po restarcie serwer startuje sam po 2–4 minutach. W powiadomieniach pojawia się wtedy „Termux”.

## Raporty

Aplikacja może raz dziennie wysyłać krótki, anonimowy raport. Jest to domyślnie wyłączone: zaznaczasz to
w kreatorze albo później w menu „Więcej”, a przycisk „Pokaż, co wysyłam” pokazuje dokładnie ten tekst,
który pójdzie. Raporty pomagają mi zobaczyć, na jakich telefonach SuplaDroid działa i gdzie się sypie.

W raporcie jest: losowy numer instalacji (żeby odróżnić telefony, nie ludzi), wersja aplikacji i Clouda,
producent i model telefonu, wersja Androida, RAM, wolne miejsce, zgoda na pracę w tle, które usługi
działają, od ilu godzin i co uruchomiło serwer (np. przycisk, restart telefonu albo sam Android po zamknięciu
aplikacji), liczba urządzeń, kanałów i aplikacji klienckich. Gdy zakładanie serwera się nie
uda, dochodzi etap i ostatnie linie dziennika, z wyciętymi adresami IP i e-mailami. Po aktualizacji
aplikacja wysyła jeszcze jeden raport: z jakiej wersji, czy serwer wstał sam i po ilu minutach.

Nigdy nie ma w nim e-maila, haseł, adresów IP, nazw urządzeń ani ich identyfikatorów. Raporty trafiają
na mój serwer (`supladroid.goral64.pl`), odbiornik nie zapisuje adresów nadawców i kasuje raporty starsze
niż rok. Jego kod jest w [`server/reports`](server/reports).

## Zgłoszenie problemu

Gdy coś nie działa, w aplikacji (menu „Więcej”, sekcja „Dziennik”) i w panelu jest „Zgłoś problem”.
Opisujesz, co się dzieje, możesz podać nick z forum, a opis razem ze wszystkimi dziennikami serwera idzie
do mnie. Dostajesz kod w rodzaju `SDR-4F2K`, który wklejasz w [wątku na forum SUPLA](https://forum.supla.org/viewtopic.php?t=19243),
tam odpowiadam. W Termuksie to samo robi `suplad issue "opis" [nick]`.

Zgłoszenie wysyłasz tylko sam, przyciskiem. Z dzienników wycinam adresy e-mail, zostają w nich za to nazwy
i identyfikatory urządzeń oraz adresy z sieci domowej, bo bez nich trudno coś znaleźć. Zgłoszenia leżą na
moim serwerze (`supladroid-issues.goral64.pl`, ten sam odbiornik co raporty) i są kasowane po 90 dniach. Jeśli chcesz, żeby zniknęło wcześniej, napisz
na forum z jego kodem.

## Ograniczenia

- Cloud działa po HTTP (bez szyfrowania) i tylko w sieci lokalnej. Nie wystawiaj go do internetu.
- Kopie zapasowe robisz ręcznie, nie ma jeszcze automatycznych.
- Brak MQTT, powiadomień e-mail i integracji z Google/Alexa (wymagają usług SUPLA i dostępu z zewnątrz).
- Na razie to zabawa dla chętnych. Nie opieraj na tym ważnych rzeczy w domu.

## Testy i uwagi

Najbardziej przydadzą mi się informacje:

- jaki telefon, który Android, ile RAM,
- czy instalacja przeszła, a jeśli nie, na czym stanęła (wynik `suplad logs` i `suplad status`),
- czy serwer działa po kilku dniach, czy Android go nie ubija, jak z temperaturą i baterią (wynik
  `suplad logs stats`).

Zgłoszenia przez [Issues](https://github.com/Goral64/SuplaDroid/issues) albo w [wątku na forum SUPLA](https://forum.supla.org/viewtopic.php?t=19243).

## Budowanie paczek

Paczki `.deb` buduję w Dockerze narzędziami [termux-packages](https://github.com/termux/termux-packages):

```
scripts/build-packages.sh
```

Przepisy są w `packages/`: MariaDB 11.8, libpqxx, supla-core (z kilkoma małymi łatkami pod Androida)
i sama paczka `supladroid` ze skryptem `suplad`. Przepis na MariaDB to przerobiony przepis z
termux-packages, cofnięty do wersji 11.8.

## Wsparcie

Jeśli projekt Ci się przydał, możesz [postawić mi kawę](https://buycoffee.to/goral64).

## Licencja

GPL-3.0, patrz [LICENSE](LICENSE). SUPLA Cloud i supla-core mają własne licencje (GPL-2.0 lub nowsza).
SuplaDroid nie jest projektem firmy SUPLA (AC SOFTWARE).
