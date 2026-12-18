package com.expenses;

import java.util.List;
import java.util.Optional;
import java.time.LocalDate;
import java.math.BigDecimal;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

interface ExpenseRepository extends JpaRepository<ExpenseEntity, Long> {
    List<ExpenseEntity> findAllByOrderByDateDescIdDesc();

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<ExpenseEntity> findForUpdateById(long id);

    List<ExpenseEntity> findByDateBetween(LocalDate start, LocalDate end);

    interface CategoryTotal {
        ExpenseController.Category getCategory();
        long getCount();
        BigDecimal getAmount();
    }

    @Query("SELECT e.category AS category, COUNT(e) AS count, SUM(e.amount) AS amount FROM ExpenseEntity e GROUP BY e.category")
    List<CategoryTotal> summarize();

    @Query("""
        SELECT e.category AS category, COUNT(e) AS count, SUM(e.amount) AS amount
        FROM ExpenseEntity e WHERE e.date >= :start AND e.date < :end GROUP BY e.category
        """)
    List<CategoryTotal> summarize(LocalDate start, LocalDate end);
}
