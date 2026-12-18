package com.expenses;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

import com.expenses.ExpenseController.Category;
import com.expenses.ExpenseController.Expense;
import com.expenses.SubscriptionRepository.Subscription;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/expenses/scenarios")
@RequiredArgsConstructor
class SpendingScenarioController {
    private static final BigDecimal ZERO = new BigDecimal("0.00");
    private static final BigDecimal DAYS_IN_YEAR = BigDecimal.valueOf(365);
    private static final BigDecimal MONTHS_IN_YEAR = BigDecimal.valueOf(12);
    private static final List<String> DELIVERY_TERMS = List.of("delivery", "swiggy", "zomato");
    private static final Pattern CUT_CATEGORY = Pattern.compile(
        "(?:what if i |how much would i save if i )(?:cut|reduce) (?:my )?(food|transport|shopping|bills|health|entertainment|other)(?: spending)? by (\\d{1,3})\\s*%");
    private static final Pattern CUT_DELIVERY = Pattern.compile(
        "(?:what if i |how much would i save if i )(?:cut|limit|reduce) (?:food )?delivery(?: orders)? to (once|twice|\\d{1,3})(?: orders?)? (?:a|per) week");
    private static final Pattern CANCEL = Pattern.compile("(?:what if i |how much would i save if i )cancel (?:my )?(.+?)(?: subscription)?");
    private static final Pattern COMBINATION = Pattern.compile(" and cancel (?:my )?(.+?)(?: subscription)?$");

    private final ExpenseRepository expenses;
    private final SubscriptionRepository subscriptions;
    private final GeminiExpenseReader gemini;

    record Scenario(Category category, @Min(0) @Max(100) Integer reductionPercent,
                    @Min(0) @Max(100) Integer deliveryOrdersPerWeek,
                    Long subscriptionId, @Size(max = 120) String subscriptionMerchant) {}
    record Evidence(long id, LocalDate date, String description, BigDecimal amount) {}
    record Result(LocalDate start, LocalDate end, int observedDays, String spendingScope, int matchedExpenses,
                  BigDecimal spendingBaseline, BigDecimal spendingAfter, Integer reductionPercent,
                  Integer deliveryOrdersPerWeek, BigDecimal averageDeliveryCost, String subscriptionMerchant,
                  BigDecimal subscriptionSavings, BigDecimal monthlySavings, List<Evidence> evidence, String aiAnalysis) {}

    @PostMapping
    Result simulate(@Valid @RequestBody Scenario scenario) {
        return calculate(scenario, LocalDate.now());
    }

    Result calculate(Scenario scenario, LocalDate today) {
        if (scenario == null) throw invalid("Choose a spending change or a tracked subscription.");
        var percent = scenario.reductionPercent();
        var cap = scenario.deliveryOrdersPerWeek();
        boolean cancellation = scenario.subscriptionId() != null || scenario.subscriptionMerchant() != null;
        if (percent == null && cap == null && !cancellation) throw invalid("Choose a spending change or a tracked subscription.");
        if ((scenario.category() != null) != (percent != null)
            || percent != null && (percent < 0 || percent > 100 || cap != null)
            || cap != null && (cap < 0 || cap > 100)
            || scenario.subscriptionId() != null && scenario.subscriptionMerchant() != null) {
            throw invalid("Choose one category reduction or delivery limit, and optionally one subscription.");
        }

        var cancelled = cancellation ? findSubscription(scenario) : null;
        String scope = percent != null ? scenario.category().name() : cap != null ? "Food delivery" : null;
        var cutoff = today.minusDays(89);
        var history = scope == null ? List.<Expense>of()
            : expenses.findByDateBetween(cutoff, today).stream().map(ExpenseEntity::toResponse).toList();
        var start = history.stream().map(Expense::date).min(LocalDate::compareTo).orElse(cutoff);
        int days = history.isEmpty() ? 0 : (int) ChronoUnit.DAYS.between(start, today) + 1;
        var matching = history.stream().filter(row -> !isCancelledCharge(row, cancelled))
            .filter(row -> percent != null ? row.category() == scenario.category() : isDelivery(row))
            .sorted(java.util.Comparator.comparing(Expense::date).reversed().thenComparingLong(Expense::id)).toList();
        var total = matching.stream().map(Expense::amount).reduce(ZERO, BigDecimal::add);
        var baseline = days == 0 ? ZERO : total.multiply(DAYS_IN_YEAR)
            .divide(MONTHS_IN_YEAR.multiply(BigDecimal.valueOf(days)), 2, RoundingMode.HALF_UP);
        var average = cap == null || matching.isEmpty() ? null
            : total.divide(BigDecimal.valueOf(matching.size()), 2, RoundingMode.HALF_UP);
        var after = baseline;
        if (percent != null) {
            after = baseline.multiply(BigDecimal.valueOf(100 - percent)).movePointLeft(2).setScale(2, RoundingMode.HALF_UP);
        } else if (average != null) {
            after = total.multiply(BigDecimal.valueOf(cap)).multiply(DAYS_IN_YEAR)
                .divide(BigDecimal.valueOf(84L * matching.size()), 2, RoundingMode.HALF_UP).min(baseline);
        }
        var subscriptionSavings = monthlySubscription(cancelled);
        var evidence = matching.stream().limit(12)
            .map(row -> new Evidence(row.id(), row.date(), row.description(), row.amount())).toList();
        var analysis = gemini.analyzeScenario(scope, matching.size(), days, baseline, after, subscriptionSavings);
        return new Result(start, today, days, scope, matching.size(), baseline, after, percent, cap, average,
            cancelled == null ? null : cancelled.merchant(), subscriptionSavings,
            baseline.subtract(after).add(subscriptionSavings), evidence, analysis);
    }

    private Subscription findSubscription(Scenario scenario) {
        String key = MerchantRuleRepository.key(scenario.subscriptionMerchant());
        var matches = subscriptions.list().stream().filter(row -> scenario.subscriptionId() != null
            ? row.id() == scenario.subscriptionId() : row.merchantKey().equals(key)).toList();
        if (matches.size() != 1) throw invalid("Choose the exact subscription from the simulator’s list.");
        return matches.get(0);
    }

    private static boolean isCancelledCharge(Expense row, Subscription cancelled) {
        if (cancelled == null || row.category() != cancelled.category()) return false;
        String name = row.merchant() == null || row.merchant().isBlank() ? row.description() : row.merchant();
        return Objects.equals(MerchantRuleRepository.key(name), cancelled.merchantKey())
            && row.amount().subtract(cancelled.amount()).abs().compareTo(BigDecimal.ONE) <= 0;
    }

    private static boolean isDelivery(Expense row) {
        if (row.category() != Category.Food) return false;
        String description = (row.description() + " " + Objects.toString(row.merchant(), "")).toLowerCase(Locale.ROOT);
        return DELIVERY_TERMS.stream().anyMatch(description::contains);
    }

    private static BigDecimal monthlySubscription(Subscription row) {
        if (row == null) return ZERO;
        return switch (row.frequency()) {
            case WEEKLY -> row.amount().multiply(DAYS_IN_YEAR).divide(BigDecimal.valueOf(84), 2, RoundingMode.HALF_UP);
            case FORTNIGHTLY -> row.amount().multiply(DAYS_IN_YEAR).divide(BigDecimal.valueOf(168), 2, RoundingMode.HALF_UP);
            case MONTHLY -> row.amount();
            case YEARLY -> row.amount().divide(MONTHS_IN_YEAR, 2, RoundingMode.HALF_UP);
        };
    }

    static Scenario parse(String question) {
        String text = question.toLowerCase(Locale.ROOT).replaceFirst("[?]$", "").strip();
        var combination = COMBINATION.matcher(text);
        String merchant = combination.find() ? combination.group(1) : null;
        if (merchant != null) text = text.substring(0, combination.start());
        var category = CUT_CATEGORY.matcher(text);
        if (category.matches()) {
            String name = category.group(1);
            return new Scenario(Category.valueOf(Character.toUpperCase(name.charAt(0)) + name.substring(1)),
                Integer.valueOf(category.group(2)), null, null, merchant);
        }
        var delivery = CUT_DELIVERY.matcher(text);
        if (delivery.matches()) {
            int cap = switch (delivery.group(1)) {
                case "once" -> 1;
                case "twice" -> 2;
                default -> Integer.parseInt(delivery.group(1));
            };
            return new Scenario(null, null, cap, null, merchant);
        }
        var cancellation = CANCEL.matcher(text);
        if (merchant == null && cancellation.matches()) return new Scenario(null, null, null, null, cancellation.group(1));
        return null;
    }

    private static ResponseStatusException invalid(String reason) {
        return new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, reason);
    }

    @ExceptionHandler(ResponseStatusException.class)
    ProblemDetail scenarioError(ResponseStatusException failure) {
        return failure.getBody();
    }
}
