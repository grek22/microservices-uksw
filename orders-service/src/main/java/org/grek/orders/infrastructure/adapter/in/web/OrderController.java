package org.grek.orders.infrastructure.adapter.in.web;

import jakarta.validation.Valid;
import java.net.URI;
import java.util.NoSuchElementException;
import java.util.UUID;
import org.grek.orders.application.OrderPublicationException;
import org.grek.orders.application.InventoryUnavailableException;
import org.grek.orders.application.ProductStock;
import org.grek.orders.application.port.in.OrderService;
import org.grek.orders.domain.OrderStateException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;

@RestController
@RequestMapping("/orders")
@Tag(name = "Zamówienia", description = "Tworzenie zamówień, odczyt statusu i anulowanie")
public class OrderController {
    private final OrderService orders;

    public OrderController(OrderService orders) { this.orders = orders; }

    @PostMapping
    @Operation(summary = "Utwórz zamówienie", description = "Zapisuje zamówienie i publikuje OrderPlacedEvent. "
            + "Odpowiedź zawiera PENDING. Skopiuj pole id, aby odczytać wynik rezerwacji lub anulować zamówienie.")
    @ApiResponse(responseCode = "201", description = "Utworzono zamówienie oczekujące na wynik rezerwacji")
    public ResponseEntity<OrderResponse> place(@Valid @RequestBody CreateOrderRequest request) {
        OrderResponse order = OrderResponse.from(orders.place(request.productId(), request.quantity()));
        return ResponseEntity.created(URI.create("/orders/" + order.id())).body(order);
    }

    @GetMapping("/{id}")
    @Operation(summary = "Odczytaj status zamówienia", description = "Po obsłudze zdarzeń status zmienia się "
            + "z PENDING na CONFIRMED lub REJECTED. W razie potrzeby wykonaj odczyt ponownie.")
    public OrderResponse find(
            @Parameter(description = "Identyfikator skopiowany z odpowiedzi POST /orders") @PathVariable UUID id) {
        return OrderResponse.from(orders.find(id));
    }

    @GetMapping("/{id}/stock")
    @Operation(summary = "Sprawdź aktualny zapas produktu z zamówienia",
            description = "Odczytuje stan przez HTTP z inventory-service wykrytego w Eurece. Nie rezerwuje towaru.")
    @ApiResponse(responseCode = "200", description = "Aktualny stan magazynowy")
    @ApiResponse(responseCode = "404", description = "Nie znaleziono zamówienia lub produktu")
    @ApiResponse(responseCode = "503", description = "Magazyn jest niedostępny")
    public ProductStock currentStock(@PathVariable UUID id) {
        return orders.currentStock(id);
    }

    @PostMapping("/{id}/cancel")
    @Operation(summary = "Anuluj potwierdzone zamówienie", description = "Zmienia status na CANCELLED "
            + "i publikuje OrderCancelledEvent. Obsługa zwrotu towaru w magazynie jest zadaniem do wykonania.")
    @ApiResponse(responseCode = "200", description = "Anulowano zamówienie i opublikowano zdarzenie")
    @ApiResponse(responseCode = "409", description = "Zamówienie nie ma statusu CONFIRMED")
    public OrderResponse cancel(
            @Parameter(description = "Identyfikator potwierdzonego zamówienia") @PathVariable UUID id) {
        return OrderResponse.from(orders.cancel(id));
    }

    @ExceptionHandler(NoSuchElementException.class)
    public ProblemDetail notFound(NoSuchElementException failure) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, failure.getMessage());
    }

    @ExceptionHandler(InventoryUnavailableException.class)
    public ProblemDetail inventoryUnavailable(InventoryUnavailableException failure) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, failure.getMessage());
    }

    @ExceptionHandler(OrderStateException.class)
    public ProblemDetail invalidState(OrderStateException failure) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, failure.getMessage());
    }

    @ExceptionHandler(OrderPublicationException.class)
    public ResponseEntity<ProblemDetail> publicationFailed(OrderPublicationException failure) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE,
                "Order saved, but event publication was not confirmed. Check the order before retrying POST.");
        problem.setProperty("orderId", failure.getOrderId());
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .location(URI.create("/orders/" + failure.getOrderId())).body(problem);
    }
}
