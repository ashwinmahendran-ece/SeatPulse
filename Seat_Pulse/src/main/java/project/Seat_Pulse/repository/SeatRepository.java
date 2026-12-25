package project.Seat_Pulse.repository;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import project.Seat_Pulse.Entity.Event;
import project.Seat_Pulse.Entity.Seat;
import project.Seat_Pulse.enums.SeatStatus;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface SeatRepository extends JpaRepository<Seat, Long> {

    List<Seat> findByEvent_EventId(Long eventId);

    List<Seat> findByEventEventIdAndStatus(Long eventId, SeatStatus status);

    @Modifying
    @Query("UPDATE Seat s SET s.status = :status, s.lockedBy = null, s.lockedAt = null WHERE s.event.eventId = :eventId")
    void cancelAllSeatsForEvent(@Param("eventId") Long eventId, @Param("status") SeatStatus status);

    @Modifying
    @Query("UPDATE Seat s SET s.status = :available, s.lockedBy = null, s.lockedAt = null WHERE s.seatId = :seatId AND s.status = :locked")
    int releaseSingleSeatLock(
            @Param("seatId") Long seatId,
            @Param("available") SeatStatus available,
            @Param("locked") SeatStatus locked
    );

    List<Seat> findByLockedBy_UserIdAndStatus(Long userId, SeatStatus status);

    @Query("SELECT COUNT(DISTINCT s.orderId) FROM Seat s WHERE s.status = 'BOOKED' AND s.orderId IS NOT NULL")
    long countBookedSeats();

    @Query("SELECT COALESCE(SUM(s.price), 0.0) FROM Seat s WHERE s.status = 'BOOKED'")
    double sumTotalRevenue();

    @Modifying
    @Query("DELETE FROM Seat s WHERE s.event = :event")
    void deleteByEvent(@Param("event") Event event);

    @Query("SELECT COUNT(s) FROM Seat s WHERE s.status = 'BOOKED' AND s.event.organizer.userId = :organizerId")
    long countBookingsByOrganizer(@Param("organizerId") Long organizerId);

    @Query("SELECT SUM(s.price) FROM Seat s WHERE s.status = 'BOOKED' AND s.event.organizer.userId = :organizerId")
    Double sumRevenueByOrganizer(@Param("organizerId") Long organizerId);

    @Query("SELECT COUNT(DISTINCT s.lockedBy.userId) FROM Seat s WHERE s.status = 'BOOKED' AND s.event.organizer.userId = :organizerId")
    long countUniqueCustomersByOrganizer(@Param("organizerId") Long organizerId);

    boolean existsByEvent_EventIdAndStatusNot(Long eventId, SeatStatus status);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            UPDATE Seat s
               SET s.status = 'AVAILABLE',
                   s.holdToken = NULL,
                   s.lockedByUserId = NULL,
                   s.holdExpiresAt = NULL,
                   s.version = s.version + 1
             WHERE s.event.id = :eventId
               AND s.id IN :seatIds
               AND s.status IN ('LOCKED', 'HELD')
               AND s.holdToken = :holdToken
               AND (:userId IS NULL OR s.lockedByUserId = :userId)
            """)
    int releaseHoldIfMatching(
            @Param("eventId") Long eventId,
            @Param("userId") Long userId,
            @Param("seatIds") List<Long> seatIds,
            @Param("holdToken") String holdToken
    );

    @Query("""
            SELECT DISTINCT s.event.id
              FROM Seat s
             WHERE s.status IN ('LOCKED', 'HELD')
               AND s.holdExpiresAt IS NOT NULL
               AND s.holdExpiresAt < :cutoff
            """)
    List<Long> findEventIdsWithExpiredHolds(@Param("cutoff") Instant cutoff);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            UPDATE Seat s
               SET s.status = 'AVAILABLE',
                   s.holdToken = NULL,
                   s.lockedByUserId = NULL,
                   s.holdExpiresAt = NULL,
                   s.version = s.version + 1
             WHERE s.status IN ('LOCKED', 'HELD')
               AND s.holdExpiresAt IS NOT NULL
               AND s.holdExpiresAt < :cutoff
            """)
    int releaseExpiredHoldsBefore(@Param("cutoff") Instant cutoff);
}