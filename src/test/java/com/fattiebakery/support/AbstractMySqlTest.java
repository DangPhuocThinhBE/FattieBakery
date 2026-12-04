package com.fattiebakery.support;

import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Starts a throw-away MySQL 8 in Docker and points Spring at it.
 * - The same engine family as production (MySQL/TiDB), so locking and SQL behave for real. H2 would not.
 * - Dynamic properties have the HIGHEST priority, so these tests can never touch your real database.
 * - Without Docker the tests are SKIPPED (not failed).
 */
@Testcontainers(disabledWithoutDocker = true)
public abstract class AbstractMySqlTest {

    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.0");

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", MYSQL::getJdbcUrl);
        registry.add("spring.datasource.username", MYSQL::getUsername);
        registry.add("spring.datasource.password", MYSQL::getPassword);
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "create-drop");
    }
}
