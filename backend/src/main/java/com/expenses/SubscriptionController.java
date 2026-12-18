package com.expenses;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import com.expenses.ExpenseController.Category;
import com.expenses.SubscriptionRepository.Frequency;
import com.expenses.SubscriptionRepository.Subscription;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/expenses/subscriptions")
@RequiredArgsConstructor
class SubscriptionController {
    private final SubscriptionRepository subscriptions;

    record Entry(@NotBlank @Size(max = 120) String merchant, @NotNull Category category,
                 @NotNull @DecimalMin("0.01") @Digits(integer = 10, fraction = 2) BigDecimal amount,
                 @NotNull Frequency frequency, @NotNull LocalDate firstRenewal) {
        Subscription subscription(long id) {
            String key = MerchantRuleRepository.key(merchant);
            if (key == null || firstRenewal.getYear() < 1900 || firstRenewal.getYear() > 9999) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter a merchant and a valid renewal date.");
            }
            return new Subscription(id, merchant.strip(), key, category, amount, frequency, firstRenewal);
        }
    }

    @GetMapping
    List<Subscription> list() {
        return subscriptions.list();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    void create(@Valid @RequestBody Entry entry) {
        if (subscriptions.create(entry.subscription(0)) == 0) throw alreadyTracked();
    }

    @PutMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void update(@PathVariable long id, @Valid @RequestBody Entry entry) {
        try {
            if (subscriptions.update(entry.subscription(id)) == 0) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Subscription already removed.");
            }
        } catch (DuplicateKeyException conflict) {
            throw alreadyTracked();
        }
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@PathVariable long id) {
        subscriptions.delete(id);
    }

    private static ResponseStatusException alreadyTracked() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "This merchant is already tracked in this category.");
    }

    @ExceptionHandler(ResponseStatusException.class)
    ProblemDetail error(ResponseStatusException failure) {
        return failure.getBody();
    }
}
