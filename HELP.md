# Komunikacja zdarzeniowa w systemie zamówień

## Cel ćwiczenia

Celem ćwiczenia jest poznanie komunikacji między usługami za pomocą zdarzeń.
Najpierw prześledzisz działający mechanizm rezerwacji towaru, a następnie wykorzystasz
ten przykład do obsługi anulowania zamówienia.

Po wykonaniu zadania powinieneś umieć wskazać nadawcę i odbiorcę zdarzenia oraz wyjaśnić,
jak odebrana wiadomość prowadzi do wykonania operacji biznesowej.

## Scenariusz biznesowy

Serwis `orders-service` przyjmuje zamówienia i przechowuje ich status.
Serwis `inventory-service` odpowiada za dostępność produktów i rezerwację towaru.
Informacje o zmianach przekazują sobie przez Apache Kafka.

Utworzenie zamówienia rozpoczyna następujący przepływ:

1. Serwis zamówień zapisuje zamówienie ze statusem `PENDING` i publikuje `OrderPlacedEvent`.
2. Serwis magazynowy odbiera zdarzenie i sprawdza dostępność produktu.
3. Jeżeli towar jest dostępny, zmniejsza jego stan i publikuje `StockReservedEvent`.
   W przeciwnym przypadku publikuje `StockRejectedEvent`.
4. Serwis zamówień odbiera wynik i ustawia status `CONFIRMED` albo `REJECTED`.

Odpowiedź na żądanie utworzenia zamówienia zawiera status `PENDING`.
Potwierdzenie rezerwacji następuje asynchronicznie, dlatego aktualny status należy odczytać
osobnym żądaniem.

## Przygotowanie środowiska w IntelliJ IDEA

Otwórz katalog projektu w IntelliJ IDEA jako projekt Gradle. Ustaw JDK 21 jako Project SDK
oraz Gradle JVM i poczekaj na zakończenie synchronizacji zależności.

W oknie **Gradle** uruchom kolejno:

1. `eureka-server → Tasks → application → bootLocal`.
2. `kafka-server → Tasks → application → bootLocal`.
3. Gdy broker będzie gotowy, uruchom `orders-service → Tasks → application → bootLocal`.
4. Uruchom `inventory-service → Tasks → application → bootLocal`.

Moduł `kafka-server` uruchamia lokalny broker KRaft w osobnym procesie. Port 8083
obsługuje [kontrolę stanu](http://127.0.0.1:8083/actuator/health) przez HTTP.
Kafka nasłuchuje na dynamicznym porcie, który broker zapisuje w `.local/kafka.properties`.
Oba mikroserwisy wczytują ten plik przy starcie i można je restartować niezależnie.
Po restarcie brokera powstaje nowy, pusty dziennik zdarzeń. Uruchom oba mikroserwisy
ponownie, aby wczytały nowy adres. W profilu `external` korzystają z zewnętrznej
Kafki pod adresem `KAFKA_BOOTSTRAP_SERVERS` (domyślnie `localhost:9092`).

Po zmianie kodu magazynu zatrzymaj i ponownie uruchom jego zadanie `bootLocal`.
Serwis zamówień powinien w tym czasie pozostać uruchomiony.
Po zakończeniu pracy zatrzymaj aplikacje w odwrotnej kolejności.

## Rejestr usług Eureka

Otwórz [panel Eureka](http://localhost:8761/). Po chwili powinny pojawić się
`ORDERS-SERVICE` na porcie 8081 i `INVENTORY-SERVICE` na porcie 8082 ze statusem `UP`.
Obie aplikacje rejestrują się pod nazwą `spring.application.name` i pobierają
listę instancji z rejestru. Zdarzenia biznesowe nadal przesyła Kafka.
Adres rejestru można zmienić w obu klientach przez zmienną środowiskową
`EUREKA_SERVER_URL` (domyślnie `http://127.0.0.1:8761/eureka/`).

W PowerShellu możesz też uruchomić cały zestaw poleceniem `.\scripts\start-lab.ps1`.
Skrypt `.\scripts\smoke-test.ps1` sprawdza rejestrację, połączenie HTTP oraz zdarzenia.
Opcja `-IncludeRestart` dodatkowo sprawdza restarty magazynu i zamówień przy działającym
brokerze. Polecenie `.\scripts\stop-lab.ps1` zatrzymuje wszystkie cztery procesy.

## Adresy Swagger UI

Po uruchomieniu aplikacji otwórz w przeglądarce dwie karty ze Swagger UI:

| Serwis | Adres |
| --- | --- |
| Zamówienia | [http://localhost:8081/swagger-ui/index.html](http://localhost:8081/swagger-ui/index.html) |
| Magazyn | [http://localhost:8082/swagger-ui/index.html](http://localhost:8082/swagger-ui/index.html) |

Swagger UI pozwala wywoływać endpointy i odczytywać ich odpowiedzi. Rozwiń wybraną operację,
kliknij **Try it out**, uzupełnij parametry i wybierz **Execute**.
Odpowiedź aplikacji pojawi się w części **Server response**, w polu **Response body**.

## Analiza działającego przykładu

Wykonaj następujące operacje w Swagger UI:

1. **Przygotuj produkt.** W karcie magazynu wybierz `PUT /inventory/{productId}`.
   W polu `productId` wpisz `BOOK-1`, a w treści żądania ustaw `{"availableQuantity": 10}`.
   Wykonaj żądanie i sprawdź, czy odpowiedź zawiera 10 dostępnych sztuk.
2. **Utwórz zamówienie.** W karcie zamówień wybierz `POST /orders` i wyślij
   `{"productId": "BOOK-1", "quantity": 2}`. Z odpowiedzi skopiuj wartość pola `id`.
   Będzie potrzebna do odczytu i anulowania tego zamówienia.
3. **Sprawdź wynik rezerwacji.** Wybierz `GET /orders/{id}` i wklej skopiowany identyfikator
   do pola `id`. Jeśli odpowiedź zawiera jeszcze status `PENDING`, ponownie kliknij
   **Execute** po chwili. Oczekiwany status to `CONFIRMED`.
4. **Sprawdź stan produktu.** W karcie magazynu wykonaj `GET /inventory/{productId}`
   dla `BOOK-1`. Po potwierdzeniu zamówienia powinno pozostać 8 sztuk.
5. **Odczytaj zapas przez serwis zamówień.** W karcie zamówień wywołaj
   `GET /orders/{id}/stock` z identyfikatorem zamówienia. Otrzymasz
   `{"productId":"BOOK-1","availableQuantity":8}`. Zmień stan w magazynie i ponów
   odczyt, aby zobaczyć aktualny zapas bez kolejnej rezerwacji.

### Jak działa odczyt przez Eurekę

Serwis zamówień odczytuje identyfikator produktu z zamówienia.
[InventoryHttpAdapter](orders-service/src/main/java/org/grek/orders/infrastructure/adapter/out/http/InventoryHttpAdapter.java)
wywołuje `GET http://inventory-service/inventory/{productId}`. Spring Cloud LoadBalancer
wybiera instancję z rejestru pobranego z Eureki. Żądanie HTTP trafia bezpośrednio
do magazynu. Przykład znajdziesz też w [requests/lab.http](requests/lab.http).

Gdy brakuje zamówienia lub produktu, odczyt zwraca `404`. Jeśli magazyn jest niedostępny
lub wpis w rejestrze jeszcze się nie odświeżył, otrzymasz `503`. Możesz nadal składać
zamówienia. Kafka przechowa zdarzenia do czasu powrotu magazynu.

### Obsługa zdarzeń

Następnie prześledź obsługę zdarzenia w kodzie:

| Miejsce | Rola w obsłudze zamówienia |
| --- | --- |
| [OrderEventsListener](inventory-service/src/main/java/org/grek/inventory/infrastructure/adapter/in/messaging/OrderEventsListener.java) | Odbiera `OrderPlacedEvent` i wywołuje operację rezerwacji. |
| [DefaultInventoryService.reserve](inventory-service/src/main/java/org/grek/inventory/application/DefaultInventoryService.java) | Pobiera produkt, wykonuje rezerwację, zapisuje zmianę i zleca publikację wyniku. |
| [StockItem.reserve](inventory-service/src/main/java/org/grek/inventory/domain/StockItem.java) | Sprawdza dostępność i zmniejsza liczbę dostępnych sztuk. |
| [KafkaReservationEventPublisher](inventory-service/src/main/java/org/grek/inventory/infrastructure/adapter/out/messaging/KafkaReservationEventPublisher.java) | Publikuje zdarzenie z wynikiem rezerwacji. |
| [InventoryEventsListener](orders-service/src/main/java/org/grek/orders/infrastructure/adapter/in/messaging/InventoryEventsListener.java) | Odbiera wynik w serwisie zamówień i zleca zmianę statusu. |

Zwróć uwagę na moment przekazania sterowania z listenera do serwisu aplikacyjnego.
Ten sam sposób współpracy wykorzystasz w zadaniu.

## Podział odpowiedzialności w kodzie

Projekt wykorzystuje architekturę heksagonalną. Podczas wykonywania zadania zachowaj
następujący podział:

| Warstwa | Odpowiedzialność |
| --- | --- |
| `domain` | Model i reguły biznesowe, np. zmiana dostępnej liczby sztuk w `StockItem`. |
| `application` | Przebieg operacji: pobranie produktu, wykonanie operacji domenowej i zapis wyniku. |
| `infrastructure/adapter/in` | Kontrolery HTTP i listenery Kafka wywołują operacje z `application/port/in`. |
| `infrastructure/adapter/out` | Adaptery implementują porty z `application/port/out`, aby zapisywać i odczytywać dane przez JPA oraz publikować zdarzenia przez Apache Kafka. |
| `infrastructure/config`, `infrastructure/messaging` | Konfiguracja aplikacji i tematów Kafka, formaty zdarzeń oraz kodowanie i odczyt wiadomości. |

Interfejs `InventoryService` jest portem wejściowym: listener wywołuje przez niego operację
aplikacji. Interfejs `StockRepository` jest portem wyjściowym: serwis aplikacyjny korzysta
z niego, aby odczytać i zapisać produkt.

Listener przekazuje dane ze zdarzenia do aplikacji. Reguły zmiany stanu produktu należą
do domeny, a zapis odbywa się przez repozytorium.

## Zadanie: obsługa anulowania zamówienia

Zaimplementuj zwrot towaru do magazynu po odebraniu `OrderCancelledEvent`.
Wykorzystaj obsługę `OrderPlacedEvent` jako wzór.

W serwisie zamówień przygotowano już endpoint `POST /orders/{id}/cancel`.
Dla potwierdzonego zamówienia zmienia on status na `CANCELLED` i publikuje zdarzenie
z identyfikatorem produktu oraz liczbą sztuk do zwrotu.

Serwis magazynowy odbiera to zdarzenie, ale obecnie jedynie zapisuje informację w logu.
Twoim zadaniem jest połączenie jego obsługi z operacją przywracającą dostępność towaru.

### Zakres implementacji

Uzupełnij dwa miejsca oznaczone w kodzie komentarzem `ZADANIE`:

1. **Metoda [DefaultInventoryService.returnStock](inventory-service/src/main/java/org/grek/inventory/application/DefaultInventoryService.java).**
   Pobierz produkt przez `StockRepository`, wykonaj przygotowaną operację domenową
   `StockItem.returnQuantity(quantity)` i zapisz zmieniony produkt.
   Jako punkt odniesienia wykorzystaj metodę `reserve` w tej samej klasie.

2. **Metoda [OrderEventsListener.onOrderCancelled](inventory-service/src/main/java/org/grek/inventory/infrastructure/adapter/in/messaging/OrderEventsListener.java).**
   Zastąp komunikat ćwiczenia wywołaniem `InventoryService.returnStock`.
   Przekaż identyfikator produktu i liczbę sztuk z odebranego `OrderCancelledEvent`.
   Wzoruj się na sposobie wywołania serwisu w `onOrderPlaced`.

Odczyt zdarzenia, jego walidacja oraz operacja domenowa zwrotu towaru są przygotowane.
Rozwiązanie powinno zachować podział odpowiedzialności między listenerem, serwisem
aplikacyjnym i domeną.

## Sprawdzenie rozwiązania

Po zmianie kodu uruchom ponownie magazyn w IntelliJ IDEA. W Swagger UI powtórz czynności
z części „Analiza działającego przykładu”: ustaw 10 sztuk produktu, utwórz nowe zamówienie
na 2 sztuki i poczekaj na status `CONFIRMED`.

Następnie w karcie zamówień wykonaj `POST /orders/{id}/cancel`, podając identyfikator
tego zamówienia. Odpowiedź powinna zawierać status `CANCELLED`.
W karcie magazynu odczytaj produkt przez `GET /inventory/{productId}`.
Jeśli zdarzenie nie zostało jeszcze obsłużone, powtórz odczyt po chwili.

Każdą kolejną próbę przeprowadź na nowym zamówieniu. Anulować można zamówienie
ze statusem `CONFIRMED`; próba anulowania zamówienia w innym stanie zwróci kod `409`.

| Etap | Status zamówienia | Dostępna liczba sztuk |
| --- | --- | --- |
| Przygotowanie produktu | — | 10 |
| Potwierdzenie zamówienia na 2 sztuki | `CONFIRMED` | 8 |
| Anulowanie zamówienia i obsługa zdarzenia | `CANCELLED` | 10 |

Rozwiązanie jest poprawne, gdy:

- anulowanie potwierdzonego zamówienia przywraca właściwą liczbę sztuk;
- dotychczasowy mechanizm rezerwacji nadal działa;
- listener deleguje operację do serwisu aplikacyjnego, a zmiana stanu produktu odbywa się w domenie.

Przed uzupełnieniem zadania ostatni odczyt pokaże 8 sztuk — odebrane anulowanie nie powoduje
jeszcze zwrotu towaru.

## Pytania do omówienia

1. Który serwis publikuje `OrderCancelledEvent`, a który na nie reaguje?
2. Dlaczego odpowiedź na utworzenie zamówienia nie zawiera jeszcze wyniku rezerwacji?
3. Jaką rolę pełni listener, a jaką serwis aplikacyjny podczas obsługi zdarzenia?
