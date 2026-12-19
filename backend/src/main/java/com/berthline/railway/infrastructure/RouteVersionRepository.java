package com.berthline.railway.infrastructure;

import com.berthline.railway.domain.RouteVersion;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface RouteVersionRepository extends JpaRepository<RouteVersion, Long> {

    /** Loads the version with its stops and their stations in one query. */
    @Query("""
            select distinct v from RouteVersion v
            left join fetch v.stops s
            left join fetch s.station
            where v.id = :id""")
    Optional<RouteVersion> findWithStops(Long id);

    List<RouteVersion> findByTrainIdOrderByVersionNoDesc(Long trainId);

    @Query("select coalesce(max(v.versionNo), 0) from RouteVersion v where v.trainId = :trainId")
    int maxVersionNo(Long trainId);
}
