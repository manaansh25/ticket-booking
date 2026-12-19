package com.berthline.railway.infrastructure;

import com.berthline.railway.domain.Train;
import jakarta.persistence.LockModeType;
import jakarta.persistence.criteria.Predicate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface TrainRepository extends JpaRepository<Train, Long>, JpaSpecificationExecutor<Train> {

    boolean existsByNumber(String number);

    Optional<Train> findByNumber(String number);

    /** Serialises work on one train, e.g. numbering its next timetable version. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from Train t where t.id = :id")
    Optional<Train> findByIdForUpdate(Long id);

    /** Matches the text anywhere in the number or name; both filters are optional. */
    static Specification<Train> matching(String query, Boolean active) {
        return (root, criteria, cb) -> {
            List<Predicate> conditions = new ArrayList<>();
            if (query != null && !query.isBlank()) {
                String pattern = LikeEscape.contains(query);
                conditions.add(cb.or(
                        cb.like(cb.lower(root.get("number")), pattern, '\\'),
                        cb.like(cb.lower(root.get("name")), pattern, '\\')));
            }
            if (active != null) {
                conditions.add(cb.equal(root.get("active"), active));
            }
            return cb.and(conditions.toArray(Predicate[]::new));
        };
    }
}
