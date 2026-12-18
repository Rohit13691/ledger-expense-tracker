package com.expenses;

import java.math.BigDecimal;
import java.time.YearMonth;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/expenses/planning")
@RequiredArgsConstructor
class ExpensePlanningController {
    private final ExpensePlanningService planning;
    private final CategoryBudgetRepository budgets;

    record Budget(
        @NotNull @DecimalMin("0.01") @Digits(integer = 10, fraction = 2) BigDecimal amount
    ) {}

    @GetMapping
    ExpensePlanningService.Plan plan(@RequestParam YearMonth month) {
        checkMonth(month);
        return planning.plan(month);
    }

    @PutMapping("/{month}/budgets/{category}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    void setBudget(@PathVariable YearMonth month, @PathVariable ExpenseController.Category category,
                   @Valid @RequestBody Budget budget) {
        checkMonth(month);
        budgets.setBudget(key(month, category), month.atDay(1), category.name(), budget.amount());
    }

    @DeleteMapping("/{month}/budgets/{category}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    void clearBudget(@PathVariable YearMonth month, @PathVariable ExpenseController.Category category) {
        checkMonth(month);
        budgets.clearBudget(key(month, category));
    }

    private static String key(YearMonth month, ExpenseController.Category category) {
        return month + "/" + category.name();
    }

    private static void checkMonth(YearMonth month) {
        if (month.getYear() < 1 || month.getYear() > 9999) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Select a valid month.");
        }
    }
}
