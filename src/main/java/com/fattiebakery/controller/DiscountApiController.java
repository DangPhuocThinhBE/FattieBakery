package com.fattiebakery.controller;

import com.fattiebakery.exception.InvalidDiscountException;
import com.fattiebakery.service.DiscountCodeService;
import com.fattiebakery.service.DiscountResult;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;

/**
 * Preview endpoint used by the checkout page.
 * It contains NO discount rules: everything is delegated to DiscountCodeService.
 * The JSON response keys are unchanged, so the existing JavaScript keeps working.
 *
 * Note: orderAmount still comes from the client. That is acceptable for a preview only,
 * because the real order total and discount are recomputed on the server in createOrder.
 */
@RestController
@RequestMapping("/api/discount")
@RequiredArgsConstructor
public class DiscountApiController {

    private final DiscountCodeService discountCodeService;

    public record ApplyRequest(String code, BigDecimal orderAmount) {
    }

    @PostMapping("/apply")
    public ResponseEntity<Map<String, Object>> applyDiscount(@RequestBody ApplyRequest request) {
        if (request.orderAmount() == null || request.orderAmount().signum() < 0) {
            return ResponseEntity.ok(failure("Số tiền đơn hàng không hợp lệ."));
        }
        try {
            DiscountResult result = discountCodeService.preview(request.code(), request.orderAmount());

            Map<String, Object> body = new HashMap<>();
            body.put("success", true);
            body.put("message", "Áp dụng mã giảm giá thành công!");
            body.put("discountAmount", result.discountAmount());
            body.put("finalAmount", request.orderAmount().subtract(result.discountAmount()));
            return ResponseEntity.ok(body);
        } catch (InvalidDiscountException e) {
            return ResponseEntity.ok(failure(e.getMessage()));
        }
    }

    private static Map<String, Object> failure(String message) {
        Map<String, Object> body = new HashMap<>();
        body.put("success", false);
        body.put("message", message);
        return body;
    }
}
