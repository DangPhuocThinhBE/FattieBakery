package com.fattiebakery.repository;

import com.fattiebakery.model.DiscountCode;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface DiscountCodeRepository extends JpaRepository<DiscountCode, Long> {

    Optional<DiscountCode> findByCodeIgnoreCase(String code);

    /** Friendly duplicate check for the admin form (the DB unique constraint is the real guarantee). */
    boolean existsByCodeIgnoreCase(String code);

    boolean existsByCodeIgnoreCaseAndIdNot(String code, Long id);

    /**
     * Atomic "check-and-increment" in ONE SQL statement.
     * The database checks the limit and bumps the counter while holding the row lock,
     * so two concurrent checkouts can never both take the last slot.
     *
     * @return 1 if a slot was taken, 0 if the code is used up / inactive / missing.
     *
     * Note: no clearAutomatically on purpose. Clearing the persistence context would detach
     * every other entity loaded in the same transaction (Product, User...).
     * Consequence: the DiscountCode instance already in memory has a STALE usage count;
     * never read currentUsageCount from it after calling this method.
     */
    @Modifying(flushAutomatically = true)
    @Query("""
            UPDATE DiscountCode d
               SET d.currentUsageCount = d.currentUsageCount + 1
             WHERE d.id = :id
               AND (d.active IS NULL OR d.active = true)
               AND (d.maxUsageCount IS NULL OR d.currentUsageCount < d.maxUsageCount)
            """)
    int tryIncrementUsage(@Param("id") Long id);
}
