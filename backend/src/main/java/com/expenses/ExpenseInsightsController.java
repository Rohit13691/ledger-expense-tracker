package com.expenses;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.Comparator;
import java.util.List;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/expenses/insights")
@RequiredArgsConstructor
class ExpenseInsightsController {
    private final ExpenseRepository expenses;
    private final GeminiExpenseReader gemini;

    record CategorySpending(ExpenseController.Category category, long transactions, BigDecimal amount) {}
    record Spending(String period, String scope, String currency, long transactions, BigDecimal total,
                    List<CategorySpending> categories) {}
    record Insights(String summary, List<String> suggestions) {}
    record Result(String source, String summary, List<String> suggestions) {}

    @PostMapping
    Result analyze(@RequestParam(required = false) YearMonth month,
                     @RequestParam(required = false) ExpenseController.Category category) {
        var totals = month == null
            ? expenses.summarize()
            : expenses.summarize(month.atDay(1), month.plusMonths(1).atDay(1));
        var categories = totals.stream()
            .filter(row -> category == null || category == row.getCategory())
            .map(row -> new CategorySpending(row.getCategory(), row.getCount(), row.getAmount()))
            .sorted(Comparator.comparing(CategorySpending::amount).reversed().thenComparing(CategorySpending::category))
            .toList();
        if (categories.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, "No expenses match these filters.");
        }

        long count = categories.stream().mapToLong(CategorySpending::transactions).sum();
        var total = categories.stream().map(CategorySpending::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        var spending = new Spending(month == null ? "All recorded dates" : month.toString(),
            category == null ? "All categories" : category.name(), "INR", count, total, categories);
        try {
            var insights = gemini.analyze(spending);
            return new Result("gemini", insights.summary(), insights.suggestions());
        } catch (ResponseStatusException unavailable) {
            if (unavailable.getStatusCode().value() != 429 && !unavailable.getStatusCode().is5xxServerError()) {
                throw unavailable;
            }
            return localInsights(spending);
        }
    }

    private Result localInsights(Spending spending) {
        var top = spending.categories().get(0);
        String total = "₹" + spending.total().toPlainString();
        String summary = spending.transactions() + " recorded " + (spending.transactions() == 1 ? "expense" : "expenses")
            + " totaling " + total + ".";
        if (spending.categories().size() > 1) {
            summary += " The largest category was " + top.category() + " (₹" + top.amount().toPlainString() + ").";
        }
        return new Result("local", summary, List.of(
            "Review " + top.category() + " first and look for purchases you could plan ahead or combine.",
            "Set a spending target for the next month and compare it with what you record."
        ));
    }

    @ExceptionHandler(ResponseStatusException.class)
    ProblemDetail insightsError(ResponseStatusException failure) {
        return failure.getBody();
    }
}
