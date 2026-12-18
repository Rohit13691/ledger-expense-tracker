package com.expenses;

import java.math.BigDecimal;
import java.time.LocalDate;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "category_budgets")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class CategoryBudget {
    @Id
    private String id;

    @Column(name = "budget_month", nullable = false)
    private LocalDate month;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private ExpenseController.Category category;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal amount;
}
