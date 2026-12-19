package com.berthline.fleet.infrastructure;

import com.berthline.fleet.domain.CoachLayout;
import com.berthline.fleet.domain.FleetStatus;
import com.berthline.fleet.domain.TravelClass;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface CoachLayoutRepository extends JpaRepository<CoachLayout, Long> {

    boolean existsByCode(String code);

    Optional<CoachLayout> findByCode(String code);

    @Query("select distinct l from CoachLayout l left join fetch l.seats where l.id = :id")
    Optional<CoachLayout> findWithSeats(Long id);

    List<CoachLayout> findByIdIn(Collection<Long> ids);

    @Query("""
            select l from CoachLayout l
            where (:travelClass is null or l.travelClass = :travelClass)
              and (:status is null or l.status = :status)
            order by l.travelClass, l.code""")
    List<CoachLayout> search(TravelClass travelClass, FleetStatus status);
}
