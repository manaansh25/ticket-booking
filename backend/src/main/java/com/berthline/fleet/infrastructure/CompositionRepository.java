package com.berthline.fleet.infrastructure;

import com.berthline.fleet.domain.Composition;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface CompositionRepository extends JpaRepository<Composition, Long> {

    @Query("""
            select distinct c from Composition c
            left join fetch c.coaches k
            left join fetch k.layout
            where c.id = :id""")
    Optional<Composition> findWithCoaches(Long id);

    List<Composition> findByTrainIdOrderByVersionNoDesc(Long trainId);

    @Query("select distinct c.trainId from Composition c")
    List<Long> trainIdsWithCompositions();

    @Query("select coalesce(max(c.versionNo), 0) from Composition c where c.trainId = :trainId")
    int maxVersionNo(Long trainId);

    /** True when any composition uses the layout; such a layout may not be deleted. */
    @Query("select count(k) > 0 from CompositionCoach k where k.layout.id = :layoutId")
    boolean layoutInUse(Long layoutId);
}
