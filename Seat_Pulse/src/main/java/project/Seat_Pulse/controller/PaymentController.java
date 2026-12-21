package project.Seat_Pulse.controller;

import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import project.Seat_Pulse.DTOs.PaymentVerificationDto;
import project.Seat_Pulse.service.IdempotencyService;
import project.Seat_Pulse.service.PaymentService;
import project.Seat_Pulse.service.SeatService;
import project.Seat_Pulse.service.UserService;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/payment")
@CrossOrigin
public class PaymentController {

    private final PaymentService paymentService;
    private final SeatService seatService;
    private final UserService userService;
    private final IdempotencyService idempotencyService;

    public PaymentController(PaymentService paymentService,
                             SeatService seatService,
                             UserService userService,
                             IdempotencyService idempotencyService) {
        this.paymentService = paymentService;
        this.seatService = seatService;
        this.userService = userService;
        this.idempotencyService = idempotencyService;
    }

    @PostMapping("/create-order")
    public ResponseEntity<?> createOrder(
            @RequestParam List<Long> seatIds,
            @RequestParam Double amount,
            Authentication authentication) {
        Map<String, String> response = paymentService.createOrder(authentication.getName(), seatIds, amount);
        return ResponseEntity.ok(response);
    }

    @PostMapping("/verify")
    public ResponseEntity<?> verifyPayment(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody PaymentVerificationDto dto,
            Authentication authentication) {
        try {
            String caller = authentication.getName();
            String canonicalPayload = dto.getRazorpayOrderId() + ":"
                    + dto.getRazorpayPaymentId() + ":"
                    + dto.getRazorpaySignature();

            IdempotencyService.IdempotencyOutcome outcome = idempotencyService.executeJson(
                    caller,
                    "payment-verify",
                    idempotencyKey,
                    canonicalPayload,
                    () -> paymentService.verifyAndBindOrder(caller, dto)
            );

            return ResponseEntity.ok()
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("X-Idempotent-Replayed", String.valueOf(outcome.replayed()))
                    .body(outcome.responseJson());
        } catch (IdempotencyService.IdempotencyConflictException ex) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("message", ex.getMessage()));
        } catch (AccessDeniedException ex) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("message", ex.getMessage()));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(Map.of("message", ex.getMessage()));
        } catch (IllegalStateException ex) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("message", ex.getMessage()));
        }
    }
}