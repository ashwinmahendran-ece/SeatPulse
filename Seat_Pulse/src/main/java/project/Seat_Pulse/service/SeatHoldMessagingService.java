package project.Seat_Pulse.service;

import org.springframework.amqp.core.*;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.context.annotation.Bean;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import project.Seat_Pulse.DTOs.SeatHoldExpiryMessage;

import java.util.HashMap;
import java.util.Map;

@Service
public class SeatHoldMessagingService {

    public static final String HOLD_WAIT_QUEUE = "seatpulse.hold.wait.q";
    public static final String HOLD_EXCHANGE = "seatpulse.hold.direct";
    public static final String HOLD_WAIT_ROUTING_KEY = "hold.wait";

    public static final String RELEASE_QUEUE = "seatpulse.hold.release.q";
    public static final String RELEASE_EXCHANGE = "seatpulse.hold.release.direct";
    public static final String RELEASE_ROUTING_KEY = "hold.release";

    public static final String DLQ_QUEUE = "seatpulse.hold.release.dlq";
    public static final String DLQ_EXCHANGE = "seatpulse.hold.dlq.direct";
    public static final String DLQ_ROUTING_KEY = "hold.release.dlq";

    private static final int HOLD_TTL_MS = 10 * 60 * 1000;

    private final RabbitTemplate rabbitTemplate;

    public SeatHoldMessagingService(RabbitTemplate rabbitTemplate) {
        this.rabbitTemplate = rabbitTemplate;
    }

    @Bean
    public DirectExchange holdExchange() {
        return new DirectExchange(HOLD_EXCHANGE, true, false);
    }

    @Bean
    public DirectExchange releaseExchange() {
        return new DirectExchange(RELEASE_EXCHANGE, true, false);
    }

    @Bean
    public DirectExchange holdDlqExchange() {
        return new DirectExchange(DLQ_EXCHANGE, true, false);
    }

    @Bean
    public Queue holdWaitQueue() {
        Map<String, Object> args = new HashMap<>();
        args.put("x-dead-letter-exchange", RELEASE_EXCHANGE);
        args.put("x-dead-letter-routing-key", RELEASE_ROUTING_KEY);
        args.put("x-message-ttl", HOLD_TTL_MS);
        return new Queue(HOLD_WAIT_QUEUE, true, false, false, args);
    }

    @Bean
    public Queue releaseQueue() {
        Map<String, Object> args = new HashMap<>();
        args.put("x-dead-letter-exchange", DLQ_EXCHANGE);
        args.put("x-dead-letter-routing-key", DLQ_ROUTING_KEY);
        return new Queue(RELEASE_QUEUE, true, false, false, args);
    }

    @Bean
    public Queue holdDlqQueue() {
        return new Queue(DLQ_QUEUE, true);
    }

    @Bean
    public Binding bindHoldWait(Queue holdWaitQueue, DirectExchange holdExchange) {
        return BindingBuilder.bind(holdWaitQueue).to(holdExchange).with(HOLD_WAIT_ROUTING_KEY);
    }

    @Bean
    public Binding bindRelease(Queue releaseQueue, DirectExchange releaseExchange) {
        return BindingBuilder.bind(releaseQueue).to(releaseExchange).with(RELEASE_ROUTING_KEY);
    }

    @Bean
    public Binding bindDlq(Queue holdDlqQueue, DirectExchange holdDlqExchange) {
        return BindingBuilder.bind(holdDlqQueue).to(holdDlqExchange).with(DLQ_ROUTING_KEY);
    }

    public void scheduleAfterCommit(SeatHoldExpiryMessage message) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    rabbitTemplate.convertAndSend(HOLD_EXCHANGE, HOLD_WAIT_ROUTING_KEY, message);
                }
            });
        } else {
            rabbitTemplate.convertAndSend(HOLD_EXCHANGE, HOLD_WAIT_ROUTING_KEY, message);
        }
    }
}