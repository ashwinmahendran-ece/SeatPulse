package project.Seat_Pulse.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import project.Seat_Pulse.DTOs.SeatHoldExpiryMessage;

@Component
public class SeatHoldExpiryListener {

    private static final Logger log = LoggerFactory.getLogger(SeatHoldExpiryListener.class);
    private static final String SEAT_MAP_CACHE_PREFIX = "SEAT_MAP:EVENT:";

    private final SeatService seatService;
    private final StringRedisTemplate redisTemplate;

    public SeatHoldExpiryListener(SeatService seatService, StringRedisTemplate redisTemplate) {
        this.seatService = seatService;
        this.redisTemplate = redisTemplate;
    }

    @RabbitListener(queues = SeatHoldMessagingService.RELEASE_QUEUE)
    @Transactional
    public void onHoldExpired(SeatHoldExpiryMessage message) {
        if (message == null || message.holdToken() == null || message.seatIds() == null || message.seatIds().isEmpty()) {
            throw new AmqpRejectAndDontRequeueException("Malformed SeatHoldExpiryMessage; routing to DLQ.");
        }

        int released = seatService.releaseHoldIfMatching(
                message.eventId(),
                message.userId(),
                message.seatIds(),
                message.holdToken()
        );

        if (released > 0 && message.eventId() != null) {
            redisTemplate.delete(SEAT_MAP_CACHE_PREFIX + message.eventId());
        }
        log.info("Processed hold expiry token={} eventId={} releasedSeats={}",
                message.holdToken(), message.eventId(), released);
    }
}