package com.fattiebakery.controller;

import com.fattiebakery.exception.InvalidDiscountException;
import com.fattiebakery.exception.OrderException;
import com.fattiebakery.model.CartItem;
import com.fattiebakery.model.Order;
import com.fattiebakery.model.User;
import com.fattiebakery.service.CartService;
import com.fattiebakery.service.DiscountCodeService;
import com.fattiebakery.service.OrderService;
import com.fattiebakery.service.UserService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.math.BigDecimal;
import java.security.Principal;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

@Slf4j
@Controller
@RequestMapping("/checkout")
@RequiredArgsConstructor
public class CheckoutController {

    private final CartService cartService;
    private final OrderService orderService;
    private final UserService userService;
    private final DiscountCodeService discountCodeService;

    @GetMapping
    public String checkoutPage(Model model,
                               Principal principal,
                               @RequestParam(required = false) String itemIds,
                               @RequestParam(required = false) String coupon) {

        User user = resolveUser(principal);
        if (user == null) return "redirect:/login";

        // Only cart lines that were selected AND belong to this user (ownership checked in the query).
        List<Long> ids = parseIds(itemIds);
        List<CartItem> cartItems = cartService.getSelectedCartItems(user, ids);
        if (cartItems.isEmpty()) return "redirect:/cart";

        BigDecimal total = cartService.getCartTotal(cartItems);
        BigDecimal discountAmount = BigDecimal.ZERO;
        String appliedCoupon = null;

        if (coupon != null && !coupon.isBlank()) {
            try {
                discountAmount = discountCodeService.preview(coupon, total).discountAmount();
                appliedCoupon = coupon.trim();
            } catch (InvalidDiscountException e) {
                // Tell the customer WHY instead of silently charging the full price.
                model.addAttribute("couponError", e.getMessage());
            }
        }

        model.addAttribute("cartItems", cartItems);
        model.addAttribute("itemIds", joinIds(ids));
        model.addAttribute("total", total);
        model.addAttribute("discountAmount", discountAmount);
        model.addAttribute("appliedCoupon", appliedCoupon);
        model.addAttribute("user", user);
        return "user/checkout";
    }

    @PostMapping("/place-order")
    public String placeOrder(@RequestParam String customerName,
                             @RequestParam String customerPhone,
                             @RequestParam String customerEmail,
                             @RequestParam String shippingAddress,
                             @RequestParam(required = false) String discountCode,
                             @RequestParam String paymentMethod,
                             @RequestParam(required = false) String notes,
                             @RequestParam(required = false) String itemIds,
                             Principal principal,
                             RedirectAttributes ra) {

        User user = resolveUser(principal);
        if (user == null) return "redirect:/login";

        List<Long> ids = parseIds(itemIds);
        if (ids.isEmpty()) {
            ra.addFlashAttribute("error", "Vui lòng chọn sản phẩm cần đặt hàng.");
            return "redirect:/cart";
        }

        Order.PaymentMethod method;
        try {
            method = Order.PaymentMethod.valueOf(paymentMethod);
        } catch (IllegalArgumentException e) {
            return backToCheckout(ra, ids, discountCode, "Phương thức thanh toán không hợp lệ.");
        }

        try {
            Order order = orderService.createOrder(
                    user, ids, customerName, customerEmail, customerPhone,
                    shippingAddress, discountCode, method, notes);

            ra.addFlashAttribute("success", "Đặt hàng thành công! 🎉");
            return "redirect:/orders/" + order.getOrderCode();

        } catch (InvalidDiscountException e) {
            // Bad code: drop it from the redirect so the page shows the full price plus the reason.
            return backToCheckout(ra, ids, null, e.getMessage());
        } catch (OrderException e) {
            return backToCheckout(ra, ids, discountCode, e.getMessage());
        } catch (Exception e) {
            // Unexpected: log the details, show nothing technical to the customer.
            log.error("Place order failed for user id={}", user.getId(), e);
            return backToCheckout(ra, ids, discountCode, "Đã có lỗi xảy ra khi đặt hàng, vui lòng thử lại.");
        }
    }

    // ============================== helpers ==============================

    private String backToCheckout(RedirectAttributes ra, List<Long> ids, String coupon, String message) {
        ra.addFlashAttribute("error", message);
        ra.addAttribute("itemIds", joinIds(ids));          // becomes ?itemIds=... on the redirect
        if (coupon != null && !coupon.isBlank()) {
            ra.addAttribute("coupon", coupon.trim());
        }
        return "redirect:/checkout";
    }

    /**
     * Google/GitHub login: principal.getName() is the EMAIL, form login: it is the USERNAME.
     * So try username first, then email.
     */
    private User resolveUser(Principal principal) {
        if (principal == null) return null;
        String name = principal.getName();
        return userService.findByUsername(name)
                .or(() -> userService.findByEmail(name))
                .orElse(null);
    }

    /** "5,7,x,8" -> [5, 7, 8]; never throws on malformed input. */
    private static List<Long> parseIds(String itemIds) {
        if (itemIds == null || itemIds.isBlank()) return List.of();
        return Arrays.stream(itemIds.split(","))
                .map(String::trim)
                .filter(s -> s.matches("\\d{1,18}"))
                .map(Long::valueOf)
                .distinct()
                .toList();
    }

    private static String joinIds(List<Long> ids) {
        return ids.stream().map(String::valueOf).collect(Collectors.joining(","));
    }
}
