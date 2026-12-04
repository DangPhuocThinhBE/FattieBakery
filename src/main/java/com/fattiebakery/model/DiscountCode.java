package com.fattiebakery.model;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.DynamicUpdate;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Locale;

/**
 * @DynamicUpdate: Hibernate only writes the columns that actually changed.
 * Without it, an admin edit would also write back currentUsageCount as it was when the
 * admin's transaction loaded the row, silently erasing a checkout that happened in between.
 */
@Entity
@DynamicUpdate
@Table(
        name = "discount_codes",
        uniqueConstraints = @UniqueConstraint(name = "uq_discount_code", columnNames = "code")
)
@Data
@NoArgsConstructor
@AllArgsConstructor
public class DiscountCode {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Always stored trimmed + UPPER CASE (see normalize()). */
    @Column(nullable = false)
    private String code;

    @Enumerated(EnumType.STRING)
    @Column(name = "discount_type", nullable = false)
    private DiscountType discountType;

    @Column(name = "discount_value", nullable = false)
    private BigDecimal discountValue;

    @Column(name = "minimum_order_amount")
    private BigDecimal minimumOrderAmount;

    /** null = unlimited. */
    @Column(name = "max_usage_count")
    private Integer maxUsageCount;

    @Column(name = "current_usage_count", nullable = false)
    private Integer currentUsageCount = 0;

    private LocalDateTime startDate;

    private LocalDateTime endDate;

    private Boolean active = true;

    @PrePersist
    @PreUpdate
    void normalize() {
        if (code != null) {
            code = code.trim().toUpperCase(Locale.ROOT);
        }
        if (currentUsageCount == null) {
            currentUsageCount = 0;
        }
        if (active == null) {
            active = true;
        }
    }
}
