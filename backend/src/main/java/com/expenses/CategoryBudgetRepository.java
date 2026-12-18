package com.expenses;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

interface CategoryBudgetRepository extends JpaRepository<CategoryBudget, String> {
    List<CategoryBudget> findByMonth(LocalDate month);

    @Modifying
    @Query(value = """
        INSERT INTO category_budgets (id, budget_month, category, amount)
        VALUES (:id, :month, :category, :amount)
        ON CONFLICT (id) DO UPDATE SET amount = EXCLUDED.amount
        """, nativeQuery = true)
    void setBudget(String id, LocalDate month, String category, BigDecimal amount);

    @Modifying
    @Query("DELETE FROM CategoryBudget b WHERE b.id = :id")
    void clearBudget(String id);
}
