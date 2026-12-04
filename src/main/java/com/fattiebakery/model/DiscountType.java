package com.fattiebakery.model;

/**
 * Discount kinds. Names MUST match the values already stored in the
 * discount_codes.discount_type column and the <option value="..."> in
 * admin/discounts.html.
 */
public enum DiscountType {
    PERCENTAGE,
    FIXED_AMOUNT
}
