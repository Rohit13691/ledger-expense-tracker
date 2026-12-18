package com.expenses;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import com.expenses.ExpenseController.Category;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
class SubscriptionRepository {
    private final JdbcClient jdbc;

    enum Frequency {
        WEEKLY(2), FORTNIGHTLY(3), MONTHLY(5), YEARLY(5);

        final int tolerance;

        Frequency(int tolerance) {
            this.tolerance = tolerance;
        }

        LocalDate occurrence(LocalDate anchor, long index) {
            return switch (this) {
                case WEEKLY -> anchor.plusWeeks(index);
                case FORTNIGHTLY -> anchor.plusWeeks(index * 2);
                case MONTHLY -> anchor.plusMonths(index);
                case YEARLY -> anchor.plusYears(index);
            };
        }
    }

    record Subscription(long id, String merchant, String merchantKey, Category category, BigDecimal amount,
                        Frequency frequency, LocalDate firstRenewal) {}

    List<Subscription> list() {
        return jdbc.sql("SELECT * FROM subscriptions ORDER BY merchant, category, id")
            .query((row, index) -> new Subscription(row.getLong("id"), row.getString("merchant"),
                row.getString("merchant_key"), Category.valueOf(row.getString("category")), row.getBigDecimal("amount"),
                Frequency.valueOf(row.getString("cadence")), row.getObject("first_renewal", LocalDate.class))).list();
    }

    int create(Subscription row) {
        return parameters(jdbc.sql("""
            INSERT INTO subscriptions (merchant, merchant_key, category, amount, cadence, first_renewal)
            VALUES (:merchant, :key, :category, :amount, :frequency, :date)
            ON CONFLICT (merchant_key, category) DO NOTHING
            """), row).update();
    }

    int update(Subscription row) {
        return parameters(jdbc.sql("""
            UPDATE subscriptions SET merchant = :merchant, merchant_key = :key, category = :category,
                amount = :amount, cadence = :frequency, first_renewal = :date WHERE id = :id
            """), row).param("id", row.id()).update();
    }

    int delete(long id) {
        return jdbc.sql("DELETE FROM subscriptions WHERE id = :id").param("id", id).update();
    }

    private JdbcClient.StatementSpec parameters(JdbcClient.StatementSpec statement, Subscription row) {
        return statement.param("merchant", row.merchant()).param("key", row.merchantKey())
            .param("category", row.category().name()).param("amount", row.amount())
            .param("frequency", row.frequency().name()).param("date", row.firstRenewal());
    }
}
