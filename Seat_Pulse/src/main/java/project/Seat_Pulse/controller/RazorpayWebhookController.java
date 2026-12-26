package project.Seat_Pulse.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import project.Seat_Pulse.service.RazorpayWebhookService;
import java.util.Map;

@RestController
@RequestMapping("/api/webhooks")
public class RazorpayWebhookController {

    private final RazorpayWebhookService webhookService;
    private final ObjectMapper objectMapper;

    public RazorpayWebhookController(RazorpayWebhookService webhookService, ObjectMapper objectMapper) {
        this.webhookService = webhookService;
        this.objectMapper = objectMapper;
    }

    @PostMapping(value = "/razorpay", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String,String>> handleWebhook(
            @RequestBody byte[] rawBody,
            @RequestHeader(value = "X-Razorpay-Signature", required = false) String signature,
            @RequestHeader(value = "X-Razorpay-Event-Id", required = false) String eventId) {

        if (!webhookService.isSignatureValid(rawBody, signature)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("status", "invalid_signature"));
        }

        if (!webhookService.claimEventOnce(eventId)) {
            return ResponseEntity.ok(Map.of("status", "duplicate_ignored"));
        }

        try {
            JsonNode payload = objectMapper.readTree(rawBody);
            String event = payload.path("event").asText("");

            switch (event) {
                case "payment.captured" -> {
                    String orderId = payload.path("payload").path("payment").path("entity").path("order_id").asText("");
                    String paymentId = payload.path("payload").path("payment").path("entity").path("id").asText("");
                }
                case "refund.processed" -> {
                    String paymentId = payload.path("payload").path("refund").path("entity").path("payment_id").asText("");
                }
                default -> {
                }
            }

            return ResponseEntity.ok(Map.of("status", "accepted", "event", event));
        } catch (Exception ex) {
            webhookService.releaseEventClaim(eventId);
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(Map.of("status", "malformed_payload"));
        }


    }
}