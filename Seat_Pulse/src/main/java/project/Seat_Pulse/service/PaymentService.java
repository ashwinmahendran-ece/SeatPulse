package project.Seat_Pulse.service;

import com.razorpay.Order;
import com.razorpay.RazorpayClient;
import com.razorpay.RazorpayException;
import com.razorpay.Utils;
import org.json.JSONObject;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import project.Seat_Pulse.DTOs.PaymentVerificationDto;
import project.Seat_Pulse.Entity.User;
import project.Seat_Pulse.repository.UserRepository;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

@Service
public class PaymentService {

    private static final String ORDER_BIND_PREFIX = "RAZORPAY_ORDER:";
    private static final String VERIFIED_ORDER_PREFIX = "RAZORPAY_VERIFIED:";
    private static final long ORDER_TTL_MINUTES = 30;

    private final StringRedisTemplate redisTemplate;
    private final SeatService seatService;
    private final UserRepository userRepository;
    private final String keyId;
    private final String keySecret;

    public PaymentService(
            StringRedisTemplate redisTemplate,
            SeatService seatService,
            UserRepository userRepository,
            @Value("${razorpay.key.id}") String keyId,
            @Value("${razorpay.key.secret}") String keySecret) {
        this.redisTemplate = redisTemplate;
        this.seatService = seatService;
        this.userRepository = userRepository;
        this.keyId = keyId;
        this.keySecret = keySecret;
    }

    public Map<String, String> createOrder(String callerEmail, List<Long> seatIds, Double amountRupees) {
        if (callerEmail == null || callerEmail.isBlank()) {
            throw new AccessDeniedException("Authenticated user email is required.");
        }
        if (seatIds == null || seatIds.isEmpty()) {
            throw new IllegalArgumentException("At least one seatId is required.");
        }
        if (amountRupees == null || amountRupees <= 0) {
            throw new IllegalArgumentException("Amount must be positive.");
        }

        String normalizedEmail = callerEmail.trim().toLowerCase();
        long amountInPaise = BigDecimal.valueOf(amountRupees)
                .movePointRight(2)
                .longValueExact();

        try {
            RazorpayClient razorpay = new RazorpayClient(keyId, keySecret);

            JSONObject orderRequest = new JSONObject();
            orderRequest.put("amount", amountInPaise);
            orderRequest.put("currency", "INR");
            orderRequest.put("receipt", "txn_" + UUID.randomUUID());

            Order order = razorpay.orders.create(orderRequest);
            String orderId = order.get("id");

            String bindKey = ORDER_BIND_PREFIX + orderId;
            redisTemplate.opsForValue().set(
                    bindKey,
                    normalizedEmail + "|" + amountInPaise,
                    ORDER_TTL_MINUTES,
                    TimeUnit.MINUTES
            );

            return Map.of("orderId", orderId);
        } catch (RazorpayException ex) {
            throw new IllegalStateException("Failed to create Razorpay order.", ex);
        }
    }

    public Map<String, Object> verifyAndBindOrder(String callerEmail, PaymentVerificationDto dto) {
        if (callerEmail == null || callerEmail.isBlank()) {
            throw new AccessDeniedException("Authenticated user email is required.");
        }

        String normalizedEmail = callerEmail.trim().toLowerCase();
        String orderId = dto.getRazorpayOrderId();
        String paymentId = dto.getRazorpayPaymentId();
        String signature = dto.getRazorpaySignature();

        String verifiedKey = VERIFIED_ORDER_PREFIX + orderId;
        String existingOwner = redisTemplate.opsForValue().get(verifiedKey);
        if (existingOwner != null) {
            if (!existingOwner.equals(normalizedEmail)) {
                throw new AccessDeniedException("Order is already bound to another user.");
            }
            return Map.of(
                    "status", "ALREADY_VERIFIED",
                    "orderId", orderId,
                    "paymentId", paymentId
            );
        }

        String boundRecord = redisTemplate.opsForValue().get(ORDER_BIND_PREFIX + orderId);
        User user = userRepository.findFirstByEmailIdIgnoreCase(normalizedEmail)
                .orElseThrow(() -> new IllegalStateException("User not found for verified order: " + normalizedEmail));
        seatService.confirmOrder(orderId, paymentId, user.getUserId());
        if (boundRecord == null) {
            throw new IllegalArgumentException("Unknown or expired Razorpay order.");
        }

        String[] parts = boundRecord.split("\\|", 2);
        if (parts.length != 2 || !parts[0].equals(normalizedEmail)) {
            throw new AccessDeniedException("Order does not belong to the authenticated user.");
        }
        long expectedPaise = Long.parseLong(parts[1]);

        try {
            JSONObject options = new JSONObject();
            options.put("razorpay_order_id", orderId);
            options.put("razorpay_payment_id", paymentId);
            options.put("razorpay_signature", signature);

            boolean validSignature = Utils.verifyPaymentSignature(options, keySecret);
            if (!validSignature) {
                throw new IllegalArgumentException("Invalid Razorpay payment signature.");
            }

            RazorpayClient razorpay = new RazorpayClient(keyId, keySecret);
            Order remoteOrder = razorpay.orders.fetch(orderId);
            long remoteAmountPaise = ((Number) remoteOrder.get("amount")).longValue();
            String remoteCurrency = String.valueOf(remoteOrder.get("currency"));

            if (!"INR".equals(remoteCurrency) || remoteAmountPaise != expectedPaise) {
                throw new IllegalStateException("Razorpay order amount or currency mismatch.");
            }

            redisTemplate.opsForValue().set(verifiedKey, normalizedEmail, 24, TimeUnit.HOURS);

            return Map.of(
                    "status", "VERIFIED",
                    "orderId", orderId,
                    "paymentId", paymentId
            );
        } catch (RazorpayException ex) {
            throw new IllegalStateException("Unable to verify order with Razorpay.", ex);
        }
    }
}