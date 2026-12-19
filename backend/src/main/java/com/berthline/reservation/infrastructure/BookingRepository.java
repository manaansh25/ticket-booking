package com.berthline.reservation.infrastructure;

import com.berthline.reservation.domain.Booking;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface BookingRepository extends JpaRepository<Booking, Long> {

    @EntityGraph(attributePaths = "passengers")
    Optional<Booking> findByPublicRef(UUID publicRef);

    /** Locks the booking row: every status change starts here, so changes to one booking take turns. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select b from Booking b where b.publicRef = :ref")
    Optional<Booking> findByPublicRefForUpdate(UUID ref);

    /** Locks the booking row by id (same lock as above). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select b from Booking b where b.id = :id")
    Optional<Booking> findByIdForUpdate(Long id);

    /**
     * Bookings whose hold time has passed, oldest first, locked for update. SKIP LOCKED: a booking that
     * another transaction is working on (being confirmed, or swept by another instance) is left to it.
     */
    @Query(value = """
            SELECT * FROM booking
            WHERE status IN ('LOCKED', 'PAYMENT_PENDING') AND hold_expires_at <= clock_timestamp()
            ORDER BY hold_expires_at
            LIMIT :limit
            FOR UPDATE SKIP LOCKED""", nativeQuery = true)
    List<Booking> lockLapsed(int limit);

    @Query("select b from Booking b where b.userId = :userId order by b.createdAt desc, b.id desc")
    Page<Booking> findMine(Long userId, Pageable pageable);

    /** Which class/quota row to lock before the booking itself, read without loading (or locking) the booking. */
    interface ClassKey {
        Long getUserId();

        Long getRunId();

        String getTravelClass();

        String getQuota();
    }

    @Query("""
            select b.userId as userId, b.runId as runId, b.travelClass as travelClass, b.quota as quota
            from Booking b where b.publicRef = :ref""")
    Optional<ClassKey> findClassKey(UUID ref);

    @EntityGraph(attributePaths = "passengers")
    Optional<Booking> findByPnr(String pnr);
}
