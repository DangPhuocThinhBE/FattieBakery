package com.fattiebakery.exception;

/**
 * A business rule prevented the order from being placed (empty selection, out of stock...).
 * The message is user-facing (Vietnamese) and safe to show on the page.
 * Unchecked on purpose, so Spring rolls the whole order transaction back.
 */
public class OrderException extends RuntimeException {

    public OrderException(String message) {
        super(message);
    }
}
