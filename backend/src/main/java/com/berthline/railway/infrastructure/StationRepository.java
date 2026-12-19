package com.berthline.railway.infrastructure;

import com.berthline.railway.domain.Station;
import jakarta.persistence.criteria.Predicate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

public interface StationRepository extends JpaRepository<Station, Long>, JpaSpecificationExecutor<Station> {

    boolean existsByCode(String code);

    Optional<Station> findByCode(String code);

    List<Station> findByCodeIn(Collection<String> codes);

    /** Matches the text anywhere in the code or name; both filters are optional. */
    static Specification<Station> matching(String query, Boolean active) {
        return (root, criteria, cb) -> {
            List<Predicate> conditions = new ArrayList<>();
            if (query != null && !query.isBlank()) {
                String pattern = LikeEscape.contains(query);
                conditions.add(cb.or(
                        cb.like(cb.lower(root.get("code")), pattern, '\\'),
                        cb.like(cb.lower(root.get("name")), pattern, '\\')));
            }
            if (active != null) {
                conditions.add(cb.equal(root.get("active"), active));
            }
            return cb.and(conditions.toArray(Predicate[]::new));
        };
    }
}
