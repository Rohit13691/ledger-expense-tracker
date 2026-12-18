package com.expenses;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;

import com.expenses.ExpenseController.Category;
import com.expenses.ExpenseController.Expense;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/expenses/review/duplicates")
@RequiredArgsConstructor
class ExpenseReviewController {
    private static final BigDecimal TOLERANCE = new BigDecimal("1.00");

    private final ExpenseRepository expenses;
    private final JdbcClient jdbc;

    private record PairIds(long first, long second) {}
    private record MatchKey(LocalDate date, String merchant) {
        static MatchKey from(Expense row) {
            String source = row.merchant() == null || row.merchant().isBlank() ? row.description() : row.merchant();
            return new MatchKey(row.date(), MerchantRuleRepository.key(source));
        }
    }
    record Entry(long id, LocalDate date, String merchant, String description, Category category, BigDecimal amount) {
        static Entry from(Expense row) {
            return new Entry(row.id(), row.date(), row.merchant(), row.description(), row.category(), row.amount());
        }
    }
    record Duplicate(Entry first, Entry second, BigDecimal difference) {}

    @GetMapping
    @Transactional(readOnly = true)
    List<Duplicate> duplicates() {
        var kept = jdbc.sql("SELECT first_id, second_id FROM kept_duplicate_pairs")
            .query((row, index) -> new PairIds(row.getLong(1), row.getLong(2))).stream()
            .collect(Collectors.toSet());
        var groups = expenses.findAllByOrderByDateDescIdDesc().stream().map(ExpenseEntity::toResponse)
            .collect(Collectors.groupingBy(MatchKey::from));
        var result = new ArrayList<Duplicate>();
        for (var group : groups.entrySet()) {
            if (group.getKey().merchant() == null) continue;
            var rows = group.getValue();
            rows.sort(Comparator.comparing(Expense::amount));
            for (int i = 0; i < rows.size(); i++) {
                var lower = rows.get(i);
                for (int j = i + 1; j < rows.size(); j++) {
                    var higher = rows.get(j);
                    var difference = higher.amount().subtract(lower.amount());
                    if (difference.compareTo(TOLERANCE) > 0) break;
                    var first = lower.id() < higher.id() ? lower : higher;
                    var second = lower.id() < higher.id() ? higher : lower;
                    if (!kept.contains(new PairIds(first.id(), second.id()))) {
                        result.add(new Duplicate(Entry.from(first), Entry.from(second), difference));
                    }
                }
            }
        }
        result.sort(Comparator.comparing((Duplicate pair) -> pair.first().date()).reversed()
            .thenComparing(Duplicate::difference).thenComparingLong(pair -> pair.first().id())
            .thenComparingLong(pair -> pair.second().id()));
        return result;
    }

    @PutMapping("/{firstId}/{secondId}/keep")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    void keepBoth(@PathVariable long firstId, @PathVariable long secondId) {
        if (firstId == secondId) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose two different expenses.");
        }
        var first = lockExpense(Math.min(firstId, secondId));
        var second = lockExpense(Math.max(firstId, secondId));
        var key = MatchKey.from(first);
        if (key.merchant() == null || !key.equals(MatchKey.from(second))
            || first.amount().subtract(second.amount()).abs().compareTo(TOLERANCE) > 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "These expenses no longer match.");
        }
        jdbc.sql("""
            INSERT INTO kept_duplicate_pairs (first_id, second_id) VALUES (:first, :second)
            ON CONFLICT DO NOTHING
            """).param("first", first.id()).param("second", second.id()).update();
    }

    private Expense lockExpense(long id) {
        return expenses.findForUpdateById(id).orElseThrow(() ->
            new ResponseStatusException(HttpStatus.NOT_FOUND, "An expense has already been removed.")).toResponse();
    }
}
