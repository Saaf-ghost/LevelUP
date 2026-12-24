package com.boostup.config;

import com.boostup.model.Notification;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Connection;
import java.util.Arrays;
import java.util.stream.Collectors;

/**
 * Hibernate schema update does not refresh PostgreSQL check constraints when enum values change.
 * This keeps notifications.type in sync with Notification.NotificationType on every startup.
 */
@Component
public class NotificationTypeConstraintMigration implements ApplicationRunner {

    private static final Logger logger = LoggerFactory.getLogger(NotificationTypeConstraintMigration.class);

    private final DataSource dataSource;
    private final JdbcTemplate jdbcTemplate;

    public NotificationTypeConstraintMigration(DataSource dataSource, JdbcTemplate jdbcTemplate) {
        this.dataSource = dataSource;
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public void run(ApplicationArguments args) {
        try (Connection connection = dataSource.getConnection()) {
            String product = connection.getMetaData().getDatabaseProductName();
            if (product == null || !product.toLowerCase().contains("postgresql")) {
                return;
            }
        } catch (Exception ex) {
            logger.warn("Could not inspect database for notification type migration: {}", ex.getMessage());
            return;
        }

        String allowedValues = Arrays.stream(Notification.NotificationType.values())
                .map(type -> "'" + type.name() + "'")
                .collect(Collectors.joining(", "));
        try {
            jdbcTemplate.execute("ALTER TABLE notifications DROP CONSTRAINT IF EXISTS notifications_type_check");
            jdbcTemplate.execute("ALTER TABLE notifications ADD CONSTRAINT notifications_type_check CHECK (type IN ("
                    + allowedValues + "))");
            logger.info("Updated notifications.type constraint for {} notification types",
                    Notification.NotificationType.values().length);
        } catch (Exception ex) {
            logger.warn("Could not update notifications.type constraint: {}", ex.getMessage());
        }
    }
}
