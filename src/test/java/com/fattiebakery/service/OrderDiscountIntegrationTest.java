package com.fattiebakery.service;

import com.fattiebakery.config.ClockConfig;
import com.fattiebakery.exception.InvalidDiscountException;
import com.fattiebakery.exception.OrderException;
import com.fattiebakery.model.CartItem;
import com.fattiebakery.model.DiscountCode;
import com.fattiebakery.model.DiscountType;
import com.fattiebakery.model.Order;
import com.fattiebakery.model.Product;
import com.fattiebakery.model.User;
import com.fattiebakery.repository.CartItemRepository;
import com.fattiebakery.repository.DiscountCodeRepository;
import com.fattiebakery.repository.OrderRepository;
import com.fattiebakery.repository.ProductRepository;
import com.fattiebakery.repository.UserRepository;
import com.fattiebakery.support.AbstractMySqlTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * End-to-end tests of OrderService.createOrder + DiscountCodeService against a real MySQL.
 * Real commits (NOT_SUPPORTED): rollback and concurrency can only be proven with real transactions.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Testcontainers(disabledWithoutDocker = true)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import({OrderService.class, CartService.class, DiscountCodeService.class, ClockConfig.class})
class OrderDiscountIntegrationTest extends AbstractMySqlTest {

    @Autowired private OrderService orderService;
    @Autowired private UserRepository userRepository;
    @Autowired private ProductRepository productRepository;
    @Autowired private CartItemRepository cartItemRepository;
    @Autowired private DiscountCodeRepository discountCodeRepository;
    @Autowired private OrderRepository orderRepository;

    /** Children first, parents last (foreign keys). */
    @AfterEach
    void cleanUp() {
        orderRepository.deleteAll();
        cartItemRepository.deleteAll();
        productRepository.deleteAll();
        discountCodeRepository.deleteAll();
        userRepository.deleteAll();
    }

    // ------------------------------------------------------------------ fixtures

    private User newUser(String name) {
        User u = new User();
        u.setUsername(name);
        u.setEmail(name + "@test.local");
        u.setPassword("not-a-real-hash");
        return userRepository.save(u);
    }

    private Product newProduct(String name, String price, int stock) {
        Product p = new Product();
        p.setName(name);
        p.setPrice(new BigDecimal(price));
        p.setStockQuantity(stock);
        p.setSoldCount(0);
        return productRepository.save(p);
    }

    private CartItem addToCart(User user, Product product, int quantity) {
        CartItem item = new CartItem();
        item.setUser(user);
        item.setProduct(product);
        item.setQuantity(quantity);
        return cartItemRepository.save(item);
    }

    private DiscountCode newCode(String code, DiscountType type, String value, Integer maxUsage) {
        DiscountCode dc = new DiscountCode();
        dc.setCode(code);
        dc.setDiscountType(type);
        dc.setDiscountValue(new BigDecimal(value));
        dc.setMaxUsageCount(maxUsage);
        return discountCodeRepository.save(dc);
    }

    private Order place(User user, List<Long> cartItemIds, String code) {
        return orderService.createOrder(user, cartItemIds, "Tester", user.getEmail(),
                "0900000000", "1 Test Street", code, Order.PaymentMethod.COD, null);
    }

    private int usageOf(DiscountCode code) {
        return discountCodeRepository.findById(code.getId()).orElseThrow().getCurrentUsageCount();
    }

    private int stockOf(Product product) {
        return productRepository.findById(product.getId()).orElseThrow().getStockQuantity();
    }

    // ------------------------------------------------------------------ tests

    @Test
    @DisplayName("a valid code is applied to the order, consumes one usage, and the ordered line leaves the cart")
    void appliesTheDiscount() {
        DiscountCode code = newCode("TEN", DiscountType.PERCENTAGE, "10", 5);
        User user = newUser("dave");
        Product cake = newProduct("Cake", "100000", 10);
        CartItem item = addToCart(user, cake, 2);                       // 200,000

        Order order = place(user, List.of(item.getId()), "ten");        // lower case on purpose

        assertThat(order.getTotalAmount()).isEqualByComparingTo("200000");
        assertThat(order.getDiscountAmount()).isEqualByComparingTo("20000");
        assertThat(order.getFinalAmount()).isEqualByComparingTo("180000");
        assertThat(order.getDiscountCode().getId()).isEqualTo(code.getId());
        assertThat(usageOf(code)).isEqualTo(1);
        assertThat(cartItemRepository.findById(item.getId())).isEmpty();
        assertThat(stockOf(cake)).isEqualTo(8);
    }

    @Test
    @DisplayName("without a code the customer pays the full price and no usage is consumed")
    void noCodeFullPrice() {
        DiscountCode untouched = newCode("UNUSED", DiscountType.PERCENTAGE, "10", 5);
        User user = newUser("erin");
        CartItem item = addToCart(user, newProduct("Cake", "100000", 10), 1);

        Order order = place(user, List.of(item.getId()), null);

        assertThat(order.getDiscountAmount()).isEqualByComparingTo("0");
        assertThat(order.getFinalAmount()).isEqualByComparingTo("100000");
        assertThat(order.getDiscountCode()).isNull();
        assertThat(usageOf(untouched)).isZero();
    }

    @Test
    @DisplayName("only the ordered cart lines are removed, the others stay in the cart")
    void onlyOrderedLinesLeaveTheCart() {
        User user = newUser("frank");
        CartItem ordered = addToCart(user, newProduct("Cake", "100000", 10), 1);
        CartItem kept = addToCart(user, newProduct("Tea", "50000", 10), 1);

        place(user, List.of(ordered.getId()), null);

        assertThat(cartItemRepository.findById(ordered.getId())).isEmpty();
        assertThat(cartItemRepository.findById(kept.getId())).isPresent();
    }

    @Test
    @DisplayName("an invalid code rejects the whole order and leaves everything untouched")
    void invalidCodeChangesNothing() {
        User user = newUser("gina");
        Product cake = newProduct("Cake", "100000", 10);
        CartItem item = addToCart(user, cake, 1);

        assertThatThrownBy(() -> place(user, List.of(item.getId()), "DOES-NOT-EXIST"))
                .isInstanceOf(InvalidDiscountException.class);

        assertThat(orderRepository.count()).isZero();
        assertThat(cartItemRepository.findById(item.getId())).isPresent();
        assertThat(stockOf(cake)).isEqualTo(10);
    }

    @Test
    @DisplayName("ROLLBACK: not enough stock after the code was consumed -> the usage is given back")
    void insufficientStockRollsBackTheConsumedUsage() {
        DiscountCode code = newCode("ROLLBACK10", DiscountType.PERCENTAGE, "10", 5);
        User user = newUser("carol");
        Product scarce = newProduct("Last Cake", "100000", 1);
        CartItem item = addToCart(user, scarce, 3);                     // wants 3, only 1 in stock

        assertThatThrownBy(() -> place(user, List.of(item.getId()), "ROLLBACK10"))
                .isInstanceOf(OrderException.class)
                .hasMessageContaining("không đủ hàng");

        assertThat(usageOf(code)).isZero();                             // the usage was rolled back
        assertThat(stockOf(scarce)).isEqualTo(1);
        assertThat(cartItemRepository.findById(item.getId())).isPresent();
        assertThat(orderRepository.count()).isZero();
    }

    @Test
    @DisplayName("a customer cannot order another customer's cart lines")
    void cannotOrderSomeoneElsesCart() {
        User owner = newUser("owner");
        User intruder = newUser("intruder");
        CartItem ownersItem = addToCart(owner, newProduct("Cake", "50000", 5), 1);

        assertThatThrownBy(() -> place(intruder, List.of(ownersItem.getId()), null))
                .isInstanceOf(OrderException.class);

        assertThat(cartItemRepository.findById(ownersItem.getId())).isPresent();
        assertThat(orderRepository.count()).isZero();
    }

    @Test
    @DisplayName("RACE: two customers order at the same instant with the LAST usage -> exactly one order succeeds")
    void twoCustomersRaceForTheLastUsage() throws Exception {
        DiscountCode code = newCode("LASTONE", DiscountType.PERCENTAGE, "10", 1);
        User alice = newUser("alice");
        User bob = newUser("bob");
        CartItem aliceItem = addToCart(alice, newProduct("Cake A", "100000", 10), 1);
        CartItem bobItem = addToCart(bob, newProduct("Cake B", "100000", 10), 1);

        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        Future<Object> a = pool.submit(() -> attempt(go, alice, aliceItem, "LASTONE"));
        Future<Object> b = pool.submit(() -> attempt(go, bob, bobItem, "LASTONE"));
        go.countDown();

        List<Object> outcomes = List.of(a.get(30, TimeUnit.SECONDS), b.get(30, TimeUnit.SECONDS));
        pool.shutdown();

        assertThat(outcomes).filteredOn(o -> o instanceof Order).hasSize(1);
        assertThat(outcomes).filteredOn(o -> o instanceof InvalidDiscountException).hasSize(1);
        assertThat(usageOf(code)).isEqualTo(1);
        assertThat(orderRepository.count()).isEqualTo(1);
    }

    /** Returns the Order on success or the InvalidDiscountException on a lost race; anything else fails the test. */
    private Object attempt(CountDownLatch go, User user, CartItem item, String code) throws InterruptedException {
        go.await();
        try {
            return place(user, List.of(item.getId()), code);
        } catch (InvalidDiscountException lostTheRace) {
            return lostTheRace;
        }
    }
}
