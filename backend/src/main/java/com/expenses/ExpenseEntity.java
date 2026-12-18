package com.expenses;

import java.math.BigDecimal;
import java.time.LocalDate;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "expenses")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class ExpenseEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 120)
    private String description;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private ExpenseController.Category category;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal amount;

    @Column(name = "spent_on", nullable = false)
    private LocalDate date;

    @Column(length = 120)
    private String merchant;

    @Column(name = "merchant_key", length = 160)
    private String merchantKey;

    @JdbcTypeCode(SqlTypes.JSON)
    private ReceiptDetails receipt;

    ExpenseEntity(ExpenseController.Entry entry) {
        update(entry);
    }

    ExpenseEntity(ExpenseController.Entry entry, String merchantKey, ReceiptDetails receipt) {
        this(entry);
        this.merchantKey = merchantKey;
        this.receipt = receipt;
    }

    void update(ExpenseController.Entry entry) {
        description = entry.description().strip();
        category = entry.category();
        amount = entry.amount();
        date = entry.date();
        if (entry.merchant() != null) merchant = entry.merchant().strip();
    }

    String merchantKey() {
        return merchantKey;
    }

    ExpenseController.Expense toResponse() {
        return new ExpenseController.Expense(id, description, category, amount, date, merchant, receipt);
    }
}
