package com.fattiebakery.service;

import com.fattiebakery.model.DiscountCode;

import java.math.BigDecimal;

/**
 * Result of validating a code against an order amount.
 * createOrder needs BOTH the amount and the entity (to link it to the Order).
 */
public record DiscountResult(DiscountCode code, BigDecimal discountAmount) {
}
