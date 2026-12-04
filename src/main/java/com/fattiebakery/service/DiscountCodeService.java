package com.fattiebakery.service;

import com.fattiebakery.dto.DiscountForm;
import com.fattiebakery.exception.InvalidDiscountException;
import com.fattiebakery.model.DiscountCode;
import com.fattiebakery.model.DiscountType;
import com.fattiebakery.repository.DiscountCodeRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.NumberFormat;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;

/**
 * Single source of truth for discount rules.
 * - preview(): validate + calculate, changes nothing (used by the UI while the customer is typing).
 * - redeem():  validate + calculate + consume one usage, must run inside the order transaction.
 * - admin methods: create / edit / toggle / delete codes.
 */
@Service
@RequiredArgsConstructor
public class DiscountCodeService {

    private final DiscountCodeRepository discountCodeRepository;
    private final Clock clock;

    // ================================ Admin ================================

    @Transactional(readOnly = true)
    public List<DiscountCode> getAllDiscountCodes() {
        return discountCodeRepository.findAll(Sort.by(Sort.Direction.DESC, "id"));
    }

    @Transactional(readOnly = true)
    public DiscountCode getById(Long id) {
        return discountCodeRepository.findById(id)
                .orElseThrow(() -> new InvalidDiscountException("Không tìm thấy mã ưu đãi."));
    }

    /**
     * Create or edit. For an edit we LOAD the existing row and copy only the fields the admin
     * is allowed to change, so usage count (and anything else not on the form) is never touched.
     */
    @Transactional
    public DiscountCode saveFromForm(DiscountForm form) {
        String code = normalize(form.getCode());
        validateBusinessRules(form, code);

        DiscountCode dc;
        if (form.getId() == null) {
            dc = new DiscountCode();
        } else {
            dc = getById(form.getId());
            int used = usedCount(dc);
            if (form.getMaxUsageCount() != null && form.getMaxUsageCount() < used) {
                throw new InvalidDiscountException("Số lượt tối đa (" + form.getMaxUsageCount()
                        + ") không được nhỏ hơn số lượt đã dùng (" + used + ").");
            }
        }

        dc.setCode(code);
        dc.setDiscountType(form.getDiscountType());
        dc.setDiscountValue(form.getDiscountValue());
        dc.setMinimumOrderAmount(form.getMinimumOrderAmount());
        dc.setMaxUsageCount(form.getMaxUsageCount());
        dc.setStartDate(form.getStartDate());
        dc.setEndDate(form.getEndDate());
        dc.setActive(form.isActive());
        return discountCodeRepository.save(dc);
    }

    /** @return the new state (true = active). */
    @Transactional
    public boolean toggleActive(Long id) {
        DiscountCode dc = getById(id);
        boolean wasActive = !Boolean.FALSE.equals(dc.getActive());
        dc.setActive(!wasActive);
        discountCodeRepository.save(dc);
        return !wasActive;
    }

    /** A code that was ever used is referenced by orders, so it can only be switched off, not deleted. */
    @Transactional
    public void delete(Long id) {
        DiscountCode dc = getById(id);
        if (usedCount(dc) > 0) {
            throw new InvalidDiscountException(
                    "Mã đã được sử dụng nên không thể xóa. Hãy tắt mã thay vì xóa.");
        }
        discountCodeRepository.delete(dc);
    }

    private void validateBusinessRules(DiscountForm f, String code) {
        if (f.getDiscountType() == null || f.getDiscountValue() == null) {
            throw new InvalidDiscountException("Thiếu loại hoặc giá trị ưu đãi.");
        }
        boolean taken = (f.getId() == null)
                ? discountCodeRepository.existsByCodeIgnoreCase(code)
                : discountCodeRepository.existsByCodeIgnoreCaseAndIdNot(code, f.getId());
        if (taken) {
            throw new InvalidDiscountException("Mã " + code + " đã tồn tại.");
        }
        if (f.getDiscountType() == DiscountType.PERCENTAGE
                && f.getDiscountValue().compareTo(BigDecimal.valueOf(100)) > 0) {
            throw new InvalidDiscountException("Giảm theo phần trăm không được vượt quá 100%.");
        }
        if (f.getStartDate() != null && f.getEndDate() != null && !f.getEndDate().isAfter(f.getStartDate())) {
            throw new InvalidDiscountException("Thời gian kết thúc phải sau thời gian bắt đầu.");
        }
    }

    // ============================== Customer flow ==============================

    /** Validate and calculate only. Does NOT consume a usage. */
    @Transactional(readOnly = true)
    public DiscountResult preview(String rawCode, BigDecimal orderAmount) {
        DiscountCode dc = findValidCode(rawCode, orderAmount);
        return new DiscountResult(dc, calculateDiscount(dc, orderAmount));
    }

    /**
     * Validate, calculate and consume one usage.
     * MANDATORY = must be called from inside an existing transaction (createOrder's),
     * otherwise the usage could be consumed without an order being saved.
     *
     * @throws InvalidDiscountException if the code cannot be used (message is user-facing)
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public DiscountResult redeem(String rawCode, BigDecimal orderAmount) {
        DiscountCode dc = findValidCode(rawCode, orderAmount);
        BigDecimal discountAmount = calculateDiscount(dc, orderAmount);

        // The validation above is only a fast, friendly check (it can be stale under concurrency).
        // THIS statement is the one that really guarantees the limit.
        if (discountCodeRepository.tryIncrementUsage(dc.getId()) == 0) {
            throw new InvalidDiscountException("Mã giảm giá đã hết lượt sử dụng.");
        }
        return new DiscountResult(dc, discountAmount);
    }

    // ================================ Internals ================================

    private DiscountCode findValidCode(String rawCode, BigDecimal orderAmount) {
        String code = normalize(rawCode);
        if (code.isEmpty()) {
            throw new InvalidDiscountException("Vui lòng nhập mã giảm giá.");
        }

        DiscountCode dc = discountCodeRepository.findByCodeIgnoreCase(code)
                .orElseThrow(() -> new InvalidDiscountException("Mã giảm giá không tồn tại."));

        if (dc.getDiscountType() == null || dc.getDiscountValue() == null || dc.getDiscountValue().signum() <= 0) {
            throw new InvalidDiscountException("Mã giảm giá được cấu hình không hợp lệ.");
        }
        if (Boolean.FALSE.equals(dc.getActive())) {
            throw new InvalidDiscountException("Mã giảm giá đã bị khóa.");
        }

        LocalDateTime now = LocalDateTime.now(clock);
        if (dc.getStartDate() != null && now.isBefore(dc.getStartDate())) {
            throw new InvalidDiscountException("Mã giảm giá chưa đến thời gian áp dụng.");
        }
        if (dc.getEndDate() != null && now.isAfter(dc.getEndDate())) {
            throw new InvalidDiscountException("Mã giảm giá đã hết hạn.");
        }

        if (dc.getMaxUsageCount() != null && usedCount(dc) >= dc.getMaxUsageCount()) {
            throw new InvalidDiscountException("Mã giảm giá đã hết lượt sử dụng.");
        }

        if (dc.getMinimumOrderAmount() != null && orderAmount.compareTo(dc.getMinimumOrderAmount()) < 0) {
            throw new InvalidDiscountException(
                    "Đơn hàng tối thiểu " + formatVnd(dc.getMinimumOrderAmount()) + " để dùng mã này.");
        }
        return dc;
    }

    /** Rounds once, to whole VND, and never lets the discount exceed the order amount. */
    private BigDecimal calculateDiscount(DiscountCode dc, BigDecimal orderAmount) {
        BigDecimal discount = switch (dc.getDiscountType()) {
            case PERCENTAGE -> orderAmount.multiply(dc.getDiscountValue())
                    .divide(BigDecimal.valueOf(100), 0, RoundingMode.HALF_UP);
            case FIXED_AMOUNT -> dc.getDiscountValue().setScale(0, RoundingMode.HALF_UP);
        };
        return discount.min(orderAmount).max(BigDecimal.ZERO);
    }

    private static int usedCount(DiscountCode dc) {
        return dc.getCurrentUsageCount() == null ? 0 : dc.getCurrentUsageCount();
    }

    private static String normalize(String rawCode) {
        return rawCode == null ? "" : rawCode.trim().toUpperCase(Locale.ROOT);
    }

    private static String formatVnd(BigDecimal amount) {
        return NumberFormat.getInstance(Locale.forLanguageTag("vi-VN")).format(amount) + "đ";
    }
}
