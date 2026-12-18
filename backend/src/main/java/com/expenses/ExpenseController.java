package com.expenses;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;

import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/expenses")
@RequiredArgsConstructor
public class ExpenseController {
    private final ExpenseRepository expenses;
    private final MerchantRuleRepository merchants;

    public enum Category {
        Food, Transport, Shopping, Bills, Health, Entertainment, Other
    }

    public record Entry(
        @NotBlank @Size(max = 120) String description,
        @NotNull Category category,
        @NotNull @DecimalMin("0.01") @Digits(integer = 10, fraction = 2) BigDecimal amount,
        @NotNull LocalDate date,
        @Size(max = 120) String merchant
    ) {
        Entry(String description, Category category, BigDecimal amount, LocalDate date) {
            this(description, category, amount, date, null);
        }
    }

    public record Expense(long id, String description, Category category, BigDecimal amount, LocalDate date,
                          String merchant, ReceiptDetails receipt) {}

    @GetMapping
    public List<Expense> list() {
        return expenses.findAllByOrderByDateDescIdDesc().stream().map(ExpenseEntity::toResponse).toList();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public void create(@Valid @RequestBody Entry entry) {
        expenses.save(new ExpenseEntity(entry));
    }

    @PutMapping("/{id}")
    @Transactional
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void update(@PathVariable long id, @Valid @RequestBody Entry entry) {
        var expense = requireExpense(id);
        var previous = expense.toResponse();
        expense.update(entry);
        String merchant = expense.toResponse().merchant();
        if (merchant != null && !merchant.isBlank()
            && (previous.category() != entry.category() || !java.util.Objects.equals(previous.merchant(), merchant))) {
            merchants.remember(expense.merchantKey(), merchant, entry.category());
        }
    }

    @DeleteMapping("/{id}")
    @Transactional
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable long id) {
        expenses.delete(requireExpense(id));
    }

    private ExpenseEntity requireExpense(long id) {
        return expenses.findForUpdateById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }
}
