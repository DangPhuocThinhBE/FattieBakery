package com.fattiebakery.service;

import com.fattiebakery.exception.OrderException;
import com.fattiebakery.model.*;
import com.fattiebakery.repository.OrderRepository;
import com.fattiebakery.repository.ProductRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.*;

@Service
@Transactional
public class OrderService {

    private final OrderRepository orderRepository;
    private final ProductRepository productRepository;
    private final CartService cartService;
    private final DiscountCodeService discountCodeService;

    public OrderService(OrderRepository orderRepository,
                        ProductRepository productRepository,
                        CartService cartService,
                        DiscountCodeService discountCodeService) {
        this.orderRepository = orderRepository;
        this.productRepository = productRepository;
        this.cartService = cartService;
        this.discountCodeService = discountCodeService;
    }

    // ==================== PLACE ORDER ====================

    /**
     * Everything below runs in ONE transaction: stock, discount usage, the order itself and
     * the removal of the ordered cart lines either all succeed or all roll back.
     *
     * The browser only tells us WHICH cart lines (ids) and WHICH code. Prices, totals and the
     * discount are always recomputed here from the database.
     */
    public Order createOrder(User user, List<Long> cartItemIds,
                             String customerName, String customerEmail, String customerPhone,
                             String shippingAddress, String discountCodeStr,
                             Order.PaymentMethod paymentMethod, String notes) {

        // 1. Load the selected lines from the DB, only the ones that belong to this user.
        List<CartItem> cartItems = cartService.getSelectedCartItems(user, cartItemIds);
        if (cartItems.isEmpty()) {
            throw new OrderException("Không tìm thấy sản phẩm nào trong giỏ hàng để đặt.");
        }

        // 2. Total from current DB prices.
        BigDecimal totalAmount = cartService.getCartTotal(cartItems);

        // 3. Discount: validated and consumed atomically (throws InvalidDiscountException).
        BigDecimal discountAmount = BigDecimal.ZERO;
        DiscountCode appliedCode = null;
        if (discountCodeStr != null && !discountCodeStr.isBlank()) {
            DiscountResult result = discountCodeService.redeem(discountCodeStr, totalAmount);
            discountAmount = result.discountAmount();
            appliedCode = result.code();
        }
        BigDecimal finalAmount = totalAmount.subtract(discountAmount);

        // 4. Build the order.
        Order order = new Order();
        order.setOrderCode("FT" + System.currentTimeMillis());
        order.setUser(user);
        order.setCustomerName(customerName);
        order.setCustomerEmail(customerEmail);
        order.setCustomerPhone(customerPhone);
        order.setShippingAddress(shippingAddress);
        order.setTotalAmount(totalAmount);
        order.setDiscountAmount(discountAmount);
        order.setDiscountCode(appliedCode);
        order.setFinalAmount(finalAmount);
        order.setStatus(Order.OrderStatus.PENDING);
        order.setPaymentMethod(paymentMethod);
        order.setNotes(notes);
        order.setCreatedAt(LocalDateTime.now());
        order.setUpdatedAt(LocalDateTime.now());

        // 5. Order lines + stock (stock handling is reworked in the next phase).
        List<OrderItem> items = new ArrayList<>();
        for (CartItem ci : cartItems) {
            Product p = ci.getProduct();
            if (p.getStockQuantity() < ci.getQuantity()) {
                // Rolls back everything above, including the consumed discount usage.
                throw new OrderException("Sản phẩm " + p.getName() + " không đủ hàng!");
            }

            p.setStockQuantity(p.getStockQuantity() - ci.getQuantity());
            p.setSoldCount(p.getSoldCount() + ci.getQuantity());
            productRepository.save(p);

            OrderItem oi = new OrderItem();
            oi.setOrder(order);
            oi.setProduct(p);
            oi.setProductName(p.getName());
            oi.setQuantity(ci.getQuantity());
            oi.setProductPrice(p.getPrice());
            oi.setSubtotal(p.getPrice().multiply(BigDecimal.valueOf(ci.getQuantity())));
            items.add(oi);
        }
        order.setOrderItems(items);
        Order saved = orderRepository.save(order);

        // 6. Remove only the ordered lines, in the same transaction as the order.
        cartService.removeItems(cartItems);
        return saved;
    }

    // ==================== ADMIN & DASHBOARD (unchanged) ====================

    public Page<Order> adminSearchOrders(String keyword, String statusStr, int page, int size) {
        Pageable pageable = PageRequest.of(page, size);
        Order.OrderStatus status = null;
        if (statusStr != null && !statusStr.trim().isEmpty()) {
            try {
                status = Order.OrderStatus.valueOf(statusStr.trim());
            } catch (Exception ignored) {}
        }
        return orderRepository.searchOrders(status, keyword, pageable);
    }

    public Map<String, Object> getDashboardStats() {
        Map<String, Object> stats = new HashMap<>();
        stats.put("totalOrders", orderRepository.count());
        stats.put("pendingOrders", orderRepository.countByStatus(Order.OrderStatus.PENDING));
        stats.put("monthRevenue", orderRepository.getTotalRevenue());
        return stats;
    }

    public void updateOrderStatus(Long id, Order.OrderStatus orderStatus) {
        Order order = orderRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy đơn hàng ID: " + id));
        order.setStatus(orderStatus);
        orderRepository.save(order);
    }

    public Order save(Order order) {
        return orderRepository.save(order);
    }

    public Optional<Order> findById(Long id) {
        return orderRepository.findById(id);
    }

    public Optional<Order> findByOrderCode(String orderCode) {
        return orderRepository.findByOrderCode(orderCode);
    }

    public List<Order> getUserOrders(Long userId) {
        return orderRepository.findByUserIdOrderByCreatedAtDesc(userId);
    }

    public double[] getMonthlyRevenueData() {
        List<Object[]> rawData = orderRepository.getMonthlyRevenueRaw();
        double[] revenueData = new double[12];
        for (Object[] row : rawData) {
            int month = ((Number) row[0]).intValue();
            double amount = ((BigDecimal) row[1]).doubleValue();
            if (month >= 1 && month <= 12) {
                revenueData[month - 1] = amount;
            }
        }
        return revenueData;
    }

    public Map<String, Object> getStatisticsByDateRange(LocalDate startDate, LocalDate endDate) {
        Map<String, Object> stats = new HashMap<>();

        if (startDate == null) startDate = LocalDate.now().minusDays(30);
        if (endDate == null) endDate = LocalDate.now();

        LocalDateTime startDateTime = startDate.atStartOfDay();
        LocalDateTime endDateTime = endDate.atTime(LocalTime.MAX);

        BigDecimal totalRevenue = orderRepository.getRevenueBetween(startDateTime, endDateTime);
        List<Object[]> dailyData = orderRepository.getDailyStatisticsRaw(startDateTime, endDateTime);

        stats.put("startDate", startDate);
        stats.put("endDate", endDate);
        stats.put("totalRevenue", totalRevenue != null ? totalRevenue : BigDecimal.ZERO);
        stats.put("dailyList", dailyData);

        return stats;
    }
}
