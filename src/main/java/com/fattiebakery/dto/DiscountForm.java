package com.fattiebakery.dto;

import com.fattiebakery.model.DiscountType;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import lombok.Data;
import org.springframework.format.annotation.DateTimeFormat;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * What the admin form is ALLOWED to send. Deliberately has no currentUsageCount:
 * the browser must never be able to set (or reset) how many times a code was used.
 * Field-level rules live here (Bean Validation); business rules live in DiscountCodeService.
 */
@Data
public class DiscountForm {

    private Long id;

    @NotBlank(message = "Vui lòng nhập mã ưu đãi.")
    @Pattern(regexp = "^[A-Za-z0-9_-]{3,50}$",
            message = "Mã gồm 3-50 ký tự: chữ, số, '-' hoặc '_' (không có khoảng trắng).")
    private String code;

    @NotNull(message = "Vui lòng chọn loại ưu đãi.")
    private DiscountType discountType;

    @NotNull(message = "Vui lòng nhập giá trị ưu đãi.")
    @DecimalMin(value = "0.01", message = "Giá trị ưu đãi phải lớn hơn 0.")
    private BigDecimal discountValue;

    @DecimalMin(value = "0", message = "Đơn tối thiểu không được âm.")
    private BigDecimal minimumOrderAmount;

    @Min(value = 1, message = "Số lượt tối đa phải từ 1 trở lên.")
    private Integer maxUsageCount;

    @DateTimeFormat(pattern = "yyyy-MM-dd'T'HH:mm")
    private LocalDateTime startDate;

    @DateTimeFormat(pattern = "yyyy-MM-dd'T'HH:mm")
    private LocalDateTime endDate;

    private boolean active = true;
}
