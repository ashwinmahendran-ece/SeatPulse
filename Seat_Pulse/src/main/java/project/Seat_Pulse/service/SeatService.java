package project.Seat_Pulse.service;

import com.razorpay.RazorpayClient;
import com.razorpay.Refund;
import org.json.JSONObject;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.cache.CacheManager;
import jakarta.transaction.Transactional;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import project.Seat_Pulse.DTOs.*;
import project.Seat_Pulse.Entity.Event;
import project.Seat_Pulse.Entity.Seat;
import project.Seat_Pulse.Entity.User;
import project.Seat_Pulse.enums.EventStatus;
import project.Seat_Pulse.enums.SeatStatus;
import project.Seat_Pulse.repository.EventRepository;
import project.Seat_Pulse.repository.SeatRepository;
import project.Seat_Pulse.repository.UserRepository;
import org.springframework.data.redis.core.StringRedisTemplate;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

@Service
public class SeatService {

    @Value("${razorpay.key.id}")
    private String razorpayKeyId;

    @Value("${razorpay.key.secret}")
    private String razorpayKeySecret;

    private final SeatRepository seatRepo;
    private final UserRepository userRepo;
    private final NotificationProducer notificationProducer;
    private final SeatLockProducer seatLockProducer;
    private final CacheManager cacheManager;
    private final EventRepository eventRepository;
    private final StringRedisTemplate stringRedisTemplate;
    private static final String SEAT_MAP_CACHE_PREFIX = "SEAT_MAP:EVENT:";

    public SeatService(SeatRepository seatRepo, UserRepository userRepo, NotificationProducer notificationProducer, SeatLockProducer seatLockProducer, CacheManager cacheManager, EventRepository eventRepository, StringRedisTemplate stringRedisTemplate) {
        this.seatRepo = seatRepo;
        this.userRepo = userRepo;
        this.notificationProducer = notificationProducer;
        this.seatLockProducer = seatLockProducer;
        this.cacheManager = cacheManager;
        this.eventRepository = eventRepository;
        this.stringRedisTemplate = stringRedisTemplate;
    }

    @Transactional
    public void generateSeatsForEvent(Event event, int totalSeats) {
        List<Seat> seatsToSave = new ArrayList<>();

        for (int i = 1; i <= totalSeats; i++) {
            Seat seat = new Seat();
            seat.setSeatNo(String.valueOf((long) i));
            seat.setSeatCategory(i <= 10 ? "VIP" : "REGULAR");
            seat.setStatus(SeatStatus.AVAILABLE);
            seat.setEvent(event);
            seatsToSave.add(seat);
        }
        seatRepo.saveAll(seatsToSave);
    }

    @Transactional
    public SeatResponseDto lockedSeat(long seatId, long userId) {
        Seat seat = seatRepo.findById(seatId)
                .orElseThrow(() -> new RuntimeException("Seat not found"));
        if (seat.getEvent().getStatus() == EventStatus.CANCELLED) {
            throw new RuntimeException("This event has been cancelled. Seats cannot be locked.");
        }
        User user = userRepo.findById(userId)
                .orElseThrow(() -> new RuntimeException("User not found"));

        if (seat.getStatus() != SeatStatus.AVAILABLE) {
            throw new RuntimeException("Seat is locked by another user!!");
        }

        seat.setStatus(SeatStatus.LOCKED);
        seat.setLockedAt(LocalDateTime.now());
        seat.setLockedBy(user);
        seatRepo.save(seat);

        evictSeatMapCache(seat.getEvent().getEventId());
        seatLockProducer.startLockTimer(new SeatLockDto(seatId));

        return new SeatResponseDto(seat.getSeatId(), seat.getSeatNo(), seat.getSeatCategory(), seat.getStatus(), seat.getEvent().getEventId(), seat.getPrice(), seat.getEvent().getEventName(),seat.getOrderId());
    }

    @Transactional
    public SeatResponseDto bookSeat(long seatId, long userId,String orderId) {
        Seat seat = seatRepo.findById(seatId)
                .orElseThrow(() -> new RuntimeException("Seat not found"));

        if (seat.getEvent().getStatus() == EventStatus.CANCELLED) {
            throw new RuntimeException("This event has been cancelled. Booking is not allowed.");
        }
        if (seat.getStatus() != SeatStatus.LOCKED) {
            throw new RuntimeException("Seat must be locked before booking!");
        }
        if (seat.getLockedBy() == null || !seat.getLockedBy().getUserId().equals(userId)) {
            throw new RuntimeException("You cannot book a seat locked by someone else!");
        }

        seat.setStatus(SeatStatus.BOOKED);
        seat.setOrderId(orderId);
        seatRepo.save(seat);
        evictSeatMapCache(seat.getEvent().getEventId());

//        User user = seat.getLockedBy();
//        Event event = seat.getEvent();
//        NotificationMessageDto emailPayload = new NotificationMessageDto(user.getEmailId(), event.getEventName(), seat.getSeatNo());
//        notificationProducer.sendEmailTask(emailPayload);

        return new SeatResponseDto(seat.getSeatId(), seat.getSeatNo(), seat.getSeatCategory(), seat.getStatus(), seat.getEvent().getEventId(), seat.getPrice(),seat.getEvent().getEventName(),seat.getOrderId());
    }

    @Cacheable(value = "eventSeats", key = "#eventId")
    public List<SeatResponseDto> getSeats(long eventId){
        System.out.println("🗄️ [Database] Fetching seat map from MySQL for Event ID: " + eventId);
        List<Seat> getSeatsfromRepo = seatRepo.findByEvent_EventId(eventId);
        List<SeatResponseDto> seatDtos = new ArrayList<>();
        for(Seat seat : getSeatsfromRepo){
            String seatNoVal = seat.getSeatNo() != null ? seat.getSeatNo() : String.valueOf(0L);

            seatDtos.add(new SeatResponseDto(
                    seat.getSeatId(),
                    seatNoVal,
                    seat.getSeatCategory(),
                    seat.getStatus(),
                    eventId,
                    seat.getPrice(),
                    seat.getEvent().getEventName(),
                    seat.getOrderId()
            ));
        }
        return seatDtos;
    }

    public void evictSeatMapCache(Long eventId) {
        var cache = cacheManager.getCache("eventSeats");
        if (cache != null) {
            cache.evict(eventId);
            System.out.println("[Redis] Cleared seat map cache for Event ID: " + eventId);
        }
    }

    public List<BookingResponseDto> getUserBookings(Long userId) {
        User user = userRepo.findById(userId)
                .orElseThrow(() -> new RuntimeException("User not found"));

        List<Seat> userSeats = seatRepo.findByLockedBy_UserIdAndStatus(user.getUserId(), SeatStatus.BOOKED);
        return userSeats.stream().map(seat -> new BookingResponseDto(
                seat.getEvent().getEventId(), seat.getEvent().getEventName(),
                seat.getEvent().getEventStartTime(), seat.getSeatNo(),
                seat.getStatus().name(), seat.getSeatId(), seat.getEvent().getLocation(), seat.getEvent().getVenue(),
                seat.getOrderId(), seat.getPrice()
        )).toList();
    }

    public String cancelBooking(Long seatId, Long userId) {
        Seat seat = seatRepo.findById(seatId).orElseThrow(() -> new RuntimeException("Seat not found"));
        if (seat.getLockedBy() == null || !(seat.getLockedBy().getUserId().equals(userId))) {
            throw new RuntimeException("Unauthorized: You do not own this ticket!");
        }
        if (seat.getStatus() != SeatStatus.BOOKED) {
            throw new RuntimeException("Only confirmed bookings can be cancelled.");
        }

        long hoursUntilEvent = ChronoUnit.HOURS.between(LocalDateTime.now(), seat.getEvent().getEventStartTime());

        if (hoursUntilEvent >= 48) {
            try {
                RazorpayClient razorpay = new RazorpayClient(razorpayKeyId, razorpayKeySecret);
                JSONObject refundRequest = new JSONObject();
                if (seat.getPrice() == null) {
                    throw new IllegalStateException("Cannot refund seat with null price.");
                }
                long refundAmountInPaise = seat.getPrice()
                        .multiply(java.math.BigDecimal.valueOf(100))
                        .setScale(0, java.math.RoundingMode.HALF_UP)
                        .longValueExact();
                refundRequest.put("amount",refundAmountInPaise);
                Refund refund = razorpay.payments.refund(seat.getPaymentId(), refundRequest);
                System.out.println("Refund successful for Seat ID " + seatId + ". Refund ID: " + refund.get("id"));
            } catch (Exception e) {
                throw new RuntimeException("Failed to process Razorpay refund: " + e.getMessage());
            }
        } else {
            throw new RuntimeException("Cancellations are not permitted within 48 hours of the event start time.");
        }

        seat.setStatus(SeatStatus.AVAILABLE);
        seat.setLockedBy(null);
        seat.setLockedAt(null);
        seat.setOrderId(null);
        seat.setPaymentId(null);
        seatRepo.save(seat);
        evictSeatMapCache(seat.getEvent().getEventId());

        return "Ticket cancelled and refund initiated successfully";
    }

    @Transactional
    public void saveSeatsForEvent(Long eventId, List<SeatDto> seatDtos, String organizerEmail) {
        if (seatDtos == null || seatDtos.isEmpty() || seatDtos.size() > 20_000) {
            throw new IllegalArgumentException("Seat list must contain between 1 and 20000 seats.");
        }

        Event event = eventRepository.findById(eventId)
                .orElseThrow(() -> new RuntimeException("Event not found"));

        if (event.getOrganizer() == null || !event.getOrganizer().getEmailId().equals(organizerEmail)) {
            throw new org.springframework.security.access.AccessDeniedException("Not authorized to modify seats for this event.");
        }

        if (seatRepo.existsByEvent_EventIdAndStatusNot(eventId, SeatStatus.AVAILABLE)) {
            throw new IllegalStateException("Cannot replace seating plan while seats are locked, booked, or checked in.");
        }

        seatRepo.deleteByEvent(event);
        seatRepo.flush();

        List<Seat> customSeats = new ArrayList<>();
        long activeSeatCounter = 1;

        for (SeatDto dto : seatDtos) {
            Seat seat = new Seat();
            seat.setEvent(event);
            seat.setSeatCategory(dto.getCategory());
            seat.setPrice(dto.getPrice());
            seat.setStatus(SeatStatus.AVAILABLE);

            if ("BLOCKED".equalsIgnoreCase(dto.getCategory())) {
                seat.setSeatNo(null);
            } else {
                String seatNum = (dto.getSeatNo() != null)
                        ? dto.getSeatNo()
                        : String.valueOf(activeSeatCounter++);
                seat.setSeatNo(seatNum);
            }
            customSeats.add(seat);
        }

        seatRepo.saveAll(customSeats);
        evictSeatMapCache(eventId);
    }

    public SeatResponseDto getSeatById(Long seatId) {
        SeatResponseDto seatResponseDto = new SeatResponseDto();
        Seat seat = seatRepo.findById(seatId).orElseThrow(() -> new RuntimeException("Seat not found"));
        seatResponseDto.setSeatId(seat.getSeatId());
        seatResponseDto.setSeatNo(seat.getSeatNo());
        seatResponseDto.setSeatCategory(seat.getSeatCategory());
        seatResponseDto.setSeatStatus(seat.getStatus());
        seatResponseDto.setEventId(seat.getEvent().getEventId());
        seatResponseDto.setPrice(seat.getPrice());
        seatResponseDto.setEventName(seat.getEvent().getEventName());
        return seatResponseDto;
    }

    @Transactional
    public void confirmOrder(String orderId, String paymentId, long userId) {
        User user = userRepo.findById(userId)
                .orElseThrow(() -> new RuntimeException("User not found"));

        List<Seat> alreadyBookedForOrder = seatRepo.findByOrderId(orderId);
        if (!alreadyBookedForOrder.isEmpty()) {
            boolean allOwnedAndBooked = alreadyBookedForOrder.stream()
                    .allMatch(s -> s.getStatus() == SeatStatus.BOOKED
                            && s.getLockedBy() != null
                            && s.getLockedBy().getUserId().equals(userId));
            if (allOwnedAndBooked) {
                return;
            }
        }

        List<Seat> lockedSeats = seatRepo.findByLockedBy_UserIdAndStatus(userId, SeatStatus.LOCKED);
        if (lockedSeats.isEmpty()) {
            throw new IllegalStateException("No locked seats found to confirm for order " + orderId);
        }

        List<String> seatNumbers = new ArrayList<>();
        List<Long> seatIds = new ArrayList<>();
        String eventName = "SeatPulse Event";

        for (Seat seat : lockedSeats) {
            if (seat.getEvent().getStatus() == EventStatus.CANCELLED) {
                throw new IllegalStateException("This event has been cancelled. Order cannot be confirmed.");
            }
            seat.setStatus(SeatStatus.BOOKED);
            seat.setOrderId(orderId);
            seat.setPaymentId(paymentId);

            seatNumbers.add(String.valueOf(seat.getSeatNo()));
            seatIds.add(seat.getSeatId());
            eventName = seat.getEvent().getEventName();
        }

        seatRepo.saveAll(lockedSeats);
        lockedSeats.stream()
                .map(seat -> seat.getEvent().getEventId())
                .distinct()
                .forEach(this::evictSeatMapCache);

        BulkNotificationMessageDto bulkEmailMsg = new BulkNotificationMessageDto(
                user.getUserName(), user.getEmailId(), eventName, seatNumbers, seatIds, orderId
        );
        notificationProducer.sendBulkEmailTask(bulkEmailMsg);
    }

    @Transactional
    public int releaseHoldIfMatching(Long eventId, Long userId, List<Long> seatIds, String holdToken) {
        if (eventId == null || seatIds == null || seatIds.isEmpty()) {
            return 0;
        }
        int updated = seatRepo.releaseHoldIfMatching(eventId, userId, seatIds);
        if (updated > 0) {
            evictSeatMapCache(List.of(eventId));
        }
        return updated;
    }

    @Scheduled(fixedDelayString = "${seatpulse.holds.sweep-ms:60000}")
    @Transactional
    public void sweepExpiredHolds() {
        LocalDateTime cutoff = LocalDateTime.now().minusMinutes(10);
        List<Long> affectedEventIds = seatRepo.findEventIdsWithExpiredHolds(cutoff);
        if (affectedEventIds.isEmpty()) {
            return;
        }
        int released = seatRepo.releaseExpiredHoldsBefore(cutoff);
        if (released > 0) {
            evictSeatMapCache(affectedEventIds);
        }
    }

    private void evictSeatMapCache(List<Long> eventIds) {
        eventIds.stream()
                .filter(java.util.Objects::nonNull)
                .distinct()
                .forEach(this::evictSeatMapCache);
    }
}