package com.fattiebakery.service;

import com.fattiebakery.dto.DiscountForm;
import com.fattiebakery.exception.InvalidDiscountException;
import com.fattiebakery.model.DiscountCode;
import com.fattiebakery.model.DiscountType;
import com.fattiebakery.repository.DiscountCodeRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Optional;

import static com.fattiebakery.model.DiscountType.FIXED_AMOUNT;
import static com.fattiebakery.model.DiscountType.PERCENTAGE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Pure unit tests: no Spring, no database, no Docker. The repository is a mock and the clock is frozen,
 * so every rule can be tested instantly and deterministically.
 */
@ExtendWith(MockitoExtension.class)
class DiscountCodeServiceTest {

    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");
    /** "Now" is frozen at 15 Jun 2026, 12:00 Vietnam time. */
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 6, 15, 12, 0);
    private static final Clock CLOCK = Clock.fixed(NOW.atZone(VN).toInstant(), VN);
    private static final BigDecimal ORDER = new BigDecimal("250000");

    @Mock
    private DiscountCodeRepository repository;

    private DiscountCodeService service;

    @BeforeEach
    void setUp() {
        service = new DiscountCodeService(repository, CLOCK);
    }

    // ------------------------------------------------------------------ helpers

    private DiscountCode code(DiscountType type, String value) {
        DiscountCode dc = new DiscountCode();
        dc.setId(1L);
        dc.setCode("SALE");
        dc.setDiscountType(type);
        dc.setDiscountValue(new BigDecimal(value));
        return dc; // active = true and usage = 0 come from the entity's defaults
    }

    private void found(DiscountCode dc) {
        when(repository.findByCodeIgnoreCase("SALE")).thenReturn(Optional.of(dc));
    }

    private DiscountForm form(Long id, String code, DiscountType type, String value) {
        DiscountForm f = new DiscountForm();
        f.setId(id);
        f.setCode(code);
        f.setDiscountType(type);
        f.setDiscountValue(new BigDecimal(value));
        return f;
    }

    // ------------------------------------------------------------------ calculation

    @Test
    @DisplayName("10% of 250,000 is 25,000")
    void percentage() {
        found(code(PERCENTAGE, "10"));
        assertThat(service.preview("SALE", ORDER).discountAmount()).isEqualByComparingTo("25000");
    }

    @Test
    @DisplayName("percentage is rounded ONCE to whole dong (33,333 x 15% = 4,999.95 -> 5,000)")
    void percentageIsRounded() {
        found(code(PERCENTAGE, "15"));
        assertThat(service.preview("SALE", new BigDecimal("33333")).discountAmount()).isEqualByComparingTo("5000");
    }

    @Test
    @DisplayName("fixed amount takes exactly that much off")
    void fixedAmount() {
        found(code(FIXED_AMOUNT, "30000"));
        assertThat(service.preview("SALE", ORDER).discountAmount()).isEqualByComparingTo("30000");
    }

    @Test
    @DisplayName("a fixed discount can never exceed the order amount")
    void fixedAmountIsCappedAtTheOrderAmount() {
        found(code(FIXED_AMOUNT, "500000"));
        assertThat(service.preview("SALE", new BigDecimal("100000")).discountAmount()).isEqualByComparingTo("100000");
    }

    @Test
    @DisplayName("100% discount makes the order free but never negative")
    void fullPercentage() {
        found(code(PERCENTAGE, "100"));
        assertThat(service.preview("SALE", ORDER).discountAmount()).isEqualByComparingTo(ORDER);
    }

    // ------------------------------------------------------------------ validation

    @Test
    @DisplayName("unknown code is rejected")
    void unknownCode() {
        when(repository.findByCodeIgnoreCase("NOPE")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.preview("NOPE", ORDER))
                .isInstanceOf(InvalidDiscountException.class)
                .hasMessageContaining("không tồn tại");
    }

    @Test
    @DisplayName("blank or null code is rejected before touching the database")
    void blankCode() {
        assertThatThrownBy(() -> service.preview("   ", ORDER))
                .isInstanceOf(InvalidDiscountException.class).hasMessageContaining("Vui lòng nhập");
        assertThatThrownBy(() -> service.preview(null, ORDER))
                .isInstanceOf(InvalidDiscountException.class).hasMessageContaining("Vui lòng nhập");
    }

    @Test
    @DisplayName("input is trimmed and case-insensitive")
    void normalisesInput() {
        found(code(PERCENTAGE, "10"));
        assertThat(service.preview("  sale ", ORDER).discountAmount()).isEqualByComparingTo("25000");
    }

    @Test
    @DisplayName("a switched-off code is rejected")
    void inactive() {
        DiscountCode dc = code(PERCENTAGE, "10");
        dc.setActive(false);
        found(dc);
        assertThatThrownBy(() -> service.preview("SALE", ORDER))
                .isInstanceOf(InvalidDiscountException.class).hasMessageContaining("bị khóa");
    }

    @Test
    @DisplayName("not valid yet")
    void notStarted() {
        DiscountCode dc = code(PERCENTAGE, "10");
        dc.setStartDate(NOW.plusDays(1));
        found(dc);
        assertThatThrownBy(() -> service.preview("SALE", ORDER))
                .isInstanceOf(InvalidDiscountException.class).hasMessageContaining("chưa đến");
    }

    @Test
    @DisplayName("expired")
    void expired() {
        DiscountCode dc = code(PERCENTAGE, "10");
        dc.setEndDate(NOW.minusHours(1));
        found(dc);
        assertThatThrownBy(() -> service.preview("SALE", ORDER))
                .isInstanceOf(InvalidDiscountException.class).hasMessageContaining("hết hạn");
    }

    @Test
    @DisplayName("inside its validity window it works")
    void insideWindow() {
        DiscountCode dc = code(PERCENTAGE, "10");
        dc.setStartDate(NOW.minusDays(1));
        dc.setEndDate(NOW.plusDays(1));
        found(dc);
        assertThat(service.preview("SALE", ORDER).discountAmount()).isEqualByComparingTo("25000");
    }

    @Test
    @DisplayName("usage limit reached")
    void usedUp() {
        DiscountCode dc = code(PERCENTAGE, "10");
        dc.setMaxUsageCount(5);
        dc.setCurrentUsageCount(5);
        found(dc);
        assertThatThrownBy(() -> service.preview("SALE", ORDER))
                .isInstanceOf(InvalidDiscountException.class).hasMessageContaining("hết lượt");
    }

    @Test
    @DisplayName("order below the minimum amount")
    void belowMinimum() {
        DiscountCode dc = code(PERCENTAGE, "10");
        dc.setMinimumOrderAmount(new BigDecimal("300000"));
        found(dc);
        assertThatThrownBy(() -> service.preview("SALE", ORDER))
                .isInstanceOf(InvalidDiscountException.class).hasMessageContaining("tối thiểu");
    }

    @Test
    @DisplayName("order exactly at the minimum amount is accepted")
    void exactlyAtMinimum() {
        DiscountCode dc = code(PERCENTAGE, "10");
        dc.setMinimumOrderAmount(ORDER);
        found(dc);
        assertThat(service.preview("SALE", ORDER).discountAmount()).isEqualByComparingTo("25000");
    }

    @Test
    @DisplayName("a code configured with value 0 is refused instead of silently giving nothing")
    void misconfigured() {
        found(code(PERCENTAGE, "0"));
        assertThatThrownBy(() -> service.preview("SALE", ORDER))
                .isInstanceOf(InvalidDiscountException.class).hasMessageContaining("cấu hình không hợp lệ");
    }

    // ------------------------------------------------------------------ preview vs redeem

    @Test
    @DisplayName("preview never consumes a usage")
    void previewDoesNotConsume() {
        found(code(PERCENTAGE, "10"));
        service.preview("SALE", ORDER);
        verify(repository, never()).tryIncrementUsage(anyLong());
    }

    @Test
    @DisplayName("redeem consumes exactly one usage")
    void redeemConsumesOneUsage() {
        found(code(PERCENTAGE, "10"));
        when(repository.tryIncrementUsage(1L)).thenReturn(1);

        DiscountResult result = service.redeem("SALE", ORDER);

        assertThat(result.discountAmount()).isEqualByComparingTo("25000");
        verify(repository).tryIncrementUsage(1L);
    }

    @Test
    @DisplayName("redeem fails when someone else took the last usage in between (the atomic UPDATE returns 0)")
    void redeemLosesTheRace() {
        found(code(PERCENTAGE, "10"));
        when(repository.tryIncrementUsage(1L)).thenReturn(0);

        assertThatThrownBy(() -> service.redeem("SALE", ORDER))
                .isInstanceOf(InvalidDiscountException.class).hasMessageContaining("hết lượt");
    }

    @Test
    @DisplayName("redeem never consumes anything for an invalid code")
    void redeemInvalidCodeConsumesNothing() {
        DiscountCode dc = code(PERCENTAGE, "10");
        dc.setEndDate(NOW.minusDays(1));
        found(dc);

        assertThatThrownBy(() -> service.redeem("SALE", ORDER)).isInstanceOf(InvalidDiscountException.class);
        verify(repository, never()).tryIncrementUsage(anyLong());
    }

    // ------------------------------------------------------------------ admin

    @Test
    @DisplayName("a new code is saved trimmed and upper-case, with usage 0")
    void newCodeIsNormalised() {
        when(repository.existsByCodeIgnoreCase("SUMMER20")).thenReturn(false);
        when(repository.save(any(DiscountCode.class))).thenAnswer(inv -> inv.getArgument(0));

        DiscountCode saved = service.saveFromForm(form(null, "  summer20 ", PERCENTAGE, "20"));

        assertThat(saved.getCode()).isEqualTo("SUMMER20");
        assertThat(saved.getCurrentUsageCount()).isZero();
    }

    @Test
    @DisplayName("editing a code NEVER resets its usage count (the old admin bug)")
    void editKeepsUsageCount() {
        DiscountCode existing = code(PERCENTAGE, "10");
        existing.setCurrentUsageCount(7);
        existing.setMaxUsageCount(50);
        when(repository.findById(1L)).thenReturn(Optional.of(existing));
        when(repository.existsByCodeIgnoreCaseAndIdNot("SALE", 1L)).thenReturn(false);
        when(repository.save(any(DiscountCode.class))).thenAnswer(inv -> inv.getArgument(0));

        DiscountForm f = form(1L, "sale", PERCENTAGE, "25");
        f.setMaxUsageCount(50);
        DiscountCode saved = service.saveFromForm(f);

        assertThat(saved.getCurrentUsageCount()).isEqualTo(7);
        assertThat(saved.getDiscountValue()).isEqualByComparingTo("25");
    }

    @Test
    @DisplayName("duplicate code is rejected and nothing is saved")
    void duplicateCode() {
        when(repository.existsByCodeIgnoreCase("SALE")).thenReturn(true);

        assertThatThrownBy(() -> service.saveFromForm(form(null, "sale", PERCENTAGE, "10")))
                .isInstanceOf(InvalidDiscountException.class).hasMessageContaining("đã tồn tại");
        verify(repository, never()).save(any(DiscountCode.class));
    }

    @Test
    @DisplayName("percentage above 100 is rejected")
    void percentageAbove100() {
        assertThatThrownBy(() -> service.saveFromForm(form(null, "BIG", PERCENTAGE, "150")))
                .isInstanceOf(InvalidDiscountException.class).hasMessageContaining("100%");
    }

    @Test
    @DisplayName("end date must be after the start date")
    void endBeforeStart() {
        DiscountForm f = form(null, "DATES", PERCENTAGE, "10");
        f.setStartDate(NOW);
        f.setEndDate(NOW.minusDays(1));

        assertThatThrownBy(() -> service.saveFromForm(f))
                .isInstanceOf(InvalidDiscountException.class).hasMessageContaining("sau thời gian bắt đầu");
    }

    @Test
    @DisplayName("max usage cannot be set below what was already used")
    void maxBelowUsed() {
        DiscountCode existing = code(PERCENTAGE, "10");
        existing.setCurrentUsageCount(7);
        when(repository.findById(1L)).thenReturn(Optional.of(existing));

        DiscountForm f = form(1L, "SALE", PERCENTAGE, "10");
        f.setMaxUsageCount(5);

        assertThatThrownBy(() -> service.saveFromForm(f))
                .isInstanceOf(InvalidDiscountException.class).hasMessageContaining("7");
        verify(repository, never()).save(any(DiscountCode.class));
    }

    @Test
    @DisplayName("a code that was used cannot be deleted (orders reference it)")
    void deleteUsedCode() {
        DiscountCode existing = code(PERCENTAGE, "10");
        existing.setCurrentUsageCount(3);
        when(repository.findById(1L)).thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> service.delete(1L))
                .isInstanceOf(InvalidDiscountException.class).hasMessageContaining("không thể xóa");
        verify(repository, never()).delete(any(DiscountCode.class));
    }

    @Test
    @DisplayName("a code that was never used can be deleted")
    void deleteUnusedCode() {
        DiscountCode existing = code(PERCENTAGE, "10");
        when(repository.findById(1L)).thenReturn(Optional.of(existing));

        service.delete(1L);

        verify(repository).delete(existing);
    }

    @Test
    @DisplayName("toggle switches an active code off, and an inactive code on")
    void toggle() {
        DiscountCode dc = code(PERCENTAGE, "10");
        when(repository.findById(1L)).thenReturn(Optional.of(dc));

        assertThat(service.toggleActive(1L)).isFalse();
        assertThat(dc.getActive()).isFalse();

        assertThat(service.toggleActive(1L)).isTrue();
        assertThat(dc.getActive()).isTrue();
    }
}
