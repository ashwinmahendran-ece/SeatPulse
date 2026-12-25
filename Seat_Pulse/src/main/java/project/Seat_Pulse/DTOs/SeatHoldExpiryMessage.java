package project.Seat_Pulse.DTOs;

import java.util.List;

public record SeatHoldExpiryMessage(
        String holdToken,
        Long eventId,
        Long userId,
        List<Long> seatIds,
        long lockedAtEpochMs
) {}