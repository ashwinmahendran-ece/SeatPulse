package project.Seat_Pulse.controller;

import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import project.Seat_Pulse.DTOs.PaymentVerificationDto;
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

    // Legacy constructor kept commented for reference:
    // public PaymentController(SeatService seatService, UserService userService) {
    //     this.seatService = seatService;
    //     this.userService = userService;
    // }

    public PaymentController(PaymentService paymentService, SeatService seatService, UserService userService) {
        this.paymentService = paymentService;
        this.seatService = seatService;
        this.userService = userService;
    }

    // Legacy inline createOrder kept commented for reference:
    // @PostMapping("/create-order")
    // public Map<String, String> createOrder(@RequestParam List<Long> seatIds, @RequestParam Double amount) throws Exception { ... }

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
            @Valid @RequestBody PaymentVerificationDto dto,
            Authentication authentication) {
        try {
            Map<String, Object> result = paymentService.verifyAndBindOrder(authentication.getName(), dto);
            return ResponseEntity.ok(result);
        } catch (org.springframework.security.access.AccessDeniedException ex) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("message", ex.getMessage()));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(Map.of("message", ex.getMessage()));
        } catch (IllegalStateException ex) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("message", ex.getMessage()));
        }
    }
}