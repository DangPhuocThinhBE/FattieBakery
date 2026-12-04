package com.fattiebakery.repository;

import com.fattiebakery.model.DiscountCode;
import com.fattiebakery.model.DiscountType;
import com.fattiebakery.support.AbstractMySqlTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Proves the atomic UPDATE really behaves under concurrency, on a real MySQL.
 * NOT_SUPPORTED: @DataJpaTest normally wraps each test in a transaction that is rolled back.
 * Here we need REAL commits, because the whole point is how separate transactions interact.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Testcontainers(disabledWithoutDocker = true)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class DiscountCodeRepositoryIntegrationTest extends AbstractMySqlTest {

    @Autowired
    private DiscountCodeRepository repository;

    @Autowired
    private PlatformTransactionManager txManager;

    @AfterEach
    void cleanUp() {
        repository.deleteAll();
    }

    // ------------------------------------------------------------------ helpers

    private DiscountCode saved(String code, Integer maxUsage, boolean active) {
        DiscountCode dc = new DiscountCode();
        dc.setCode(code);
        dc.setDiscountType(DiscountType.PERCENTAGE);
        dc.setDiscountValue(BigDecimal.TEN);
        dc.setMaxUsageCount(maxUsage);
        dc.setActive(active);
        return repository.save(dc);
    }

    /** Each call is its own transaction, exactly like one customer's checkout. */
    private int tryIncrement(Long id) {
        Integer updated = new TransactionTemplate(txManager).execute(status -> repository.tryIncrementUsage(id));
        return updated == null ? 0 : updated;
    }

    private int usageOf(Long id) {
        return repository.findById(id).orElseThrow().getCurrentUsageCount();
    }

    // ------------------------------------------------------------------ tests

    @Test
    @DisplayName("stops handing out usages once the limit is reached")
    void stopsAtTheLimit() {
        Long id = saved("LIMIT2", 2, true).getId();

        assertThat(tryIncrement(id)).isEqualTo(1);
        assertThat(tryIncrement(id)).isEqualTo(1);
        assertThat(tryIncrement(id)).isZero();
        assertThat(usageOf(id)).isEqualTo(2);
    }

    @Test
    @DisplayName("a code without a limit keeps counting")
    void unlimited() {
        Long id = saved("FREEFORALL", null, true).getId();

        assertThat(tryIncrement(id)).isEqualTo(1);
        assertThat(tryIncrement(id)).isEqualTo(1);
        assertThat(tryIncrement(id)).isEqualTo(1);
        assertThat(usageOf(id)).isEqualTo(3);
    }

    @Test
    @DisplayName("a switched-off code hands out nothing")
    void inactiveCode() {
        Long id = saved("OFF", 10, false).getId();

        assertThat(tryIncrement(id)).isZero();
        assertThat(usageOf(id)).isZero();
    }

    @Test
    @DisplayName("25 customers fight for 5 usages: exactly 5 win, the counter never overshoots")
    void concurrentRedemptionsNeverExceedTheLimit() throws Exception {
        Long id = saved("RACE5", 5, true).getId();

        int threads = 25;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch go = new CountDownLatch(1);

        List<Future<Integer>> futures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            futures.add(pool.submit(() -> {
                ready.countDown();
                go.await();               // everybody starts at the same instant
                return tryIncrement(id);
            }));
        }
        ready.await();
        go.countDown();

        int winners = 0;
        for (Future<Integer> f : futures) {
            winners += f.get(30, TimeUnit.SECONDS);
        }
        pool.shutdown();

        assertThat(winners).isEqualTo(5);
        assertThat(usageOf(id)).isEqualTo(5);
    }

    @Test
    @DisplayName("duplicate check is case-insensitive and ignores the row being edited")
    void existsChecks() {
        Long id = saved("WELCOME10", null, true).getId();

        assertThat(repository.existsByCodeIgnoreCase("welcome10")).isTrue();
        assertThat(repository.existsByCodeIgnoreCase("OTHER")).isFalse();
        assertThat(repository.existsByCodeIgnoreCaseAndIdNot("welcome10", id)).isFalse();
        assertThat(repository.existsByCodeIgnoreCaseAndIdNot("welcome10", id + 1)).isTrue();
    }

    @Test
    @DisplayName("the database itself refuses two codes with the same name (last line of defence)")
    void uniqueConstraint() {
        saved("SAMENAME", null, true);

        assertThatThrownBy(() -> saved("samename", null, true))   // normalised to SAMENAME on save
                .isInstanceOf(DataIntegrityViolationException.class);
    }
}
