package com.expenses;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

import com.expenses.ExpenseController.Category;
import com.expenses.ExpenseController.Expense;
import com.expenses.SubscriptionRepository.Subscription;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
class ExpensePlanningService {
    private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(2);
    private static final BigDecimal MIN_SPIKE = new BigDecimal("100.00");
    private static final BigDecimal NEAR_BUDGET = new BigDecimal("0.80");

    private final ExpenseRepository expenses;
    private final CategoryBudgetRepository budgets;
    private final SubscriptionRepository subscriptions;

    record Evidence(long id, LocalDate date, String description, BigDecimal amount) {
        static Evidence from(Expense expense) {
            return new Evidence(expense.id(), expense.date(), expense.description(), expense.amount());
        }
    }

    enum Cadence {
        WEEKLY(7, 2), FORTNIGHTLY(14, 3), MONTHLY(30, 5);

        private final int days;
        private final int tolerance;

        Cadence(int days, int tolerance) {
            this.days = days;
            this.tolerance = tolerance;
        }

        boolean matches(long interval) {
            return Math.abs(interval - days) <= tolerance;
        }

        LocalDate next(LocalDate date) {
            return this == MONTHLY ? date.plusMonths(1) : date.plusDays(days);
        }
    }

    record Recurring(String merchant, String merchantKey, Category category, Cadence cadence, boolean possibleSubscription,
                     BigDecimal amount, LocalDate nextDate, BigDecimal previousAmount, boolean priceIncrease,
                     List<Evidence> evidence) {}
    record Anomaly(Evidence expense, Category category, String comparedBy, BigDecimal median, int sampleSize,
                   List<Evidence> evidence) {}
    record CategoryPlan(Category category, BigDecimal spent, BigDecimal budget, BigDecimal remaining,
                        BigDecimal forecast, BigDecimal recurringDue, String status) {}
    record Plan(YearMonth month, LocalDate asOf, String period, List<CategoryPlan> categories,
                List<Recurring> recurring, List<Anomaly> anomalies, List<Renewal> renewals,
                List<Subscription> subscriptions) {}
    record Renewal(long subscriptionId, String merchant, Category category, BigDecimal amount,
                   LocalDate date, Long expenseId) {}
    private record RenewalMatch(LocalDate date, Expense expense, long dayDifference) {}
    private record MerchantCategory(String merchantKey, Category category) {}

    @Transactional(readOnly = true)
    Plan plan(YearMonth month) {
        LocalDate today = LocalDate.now();
        YearMonth current = YearMonth.from(today);
        var tracked = subscriptions.list();
        if (month.isAfter(current)) {
            var renewals = renewals(month, tracked, renewalCharges(month.atDay(1).minusDays(5), today));
            return new Plan(month, today, "future",
                categoryPlans(month, List.of(), List.of(), List.of(), tracked, renewals, null, false),
                List.of(), List.of(), renewals, tracked);
        }
        boolean active = month.equals(current);
        LocalDate asOf = active ? today : month.atEndOfMonth();
        LocalDate start = month.atDay(1);
        List<Expense> history = expenses.findByDateBetween(start.minusMonths(6), asOf).stream()
            .map(ExpenseEntity::toResponse)
            .sorted(Comparator.comparing(Expense::date).thenComparingLong(Expense::id))
            .toList();
        List<Expense> inMonth = history.stream().filter(row -> !row.date().isBefore(start)).toList();
        List<Recurring> recurring = recurring(history, asOf, month);
        var recordedThrough = month.atEndOfMonth().plusDays(5);
        if (today.isBefore(recordedThrough)) recordedThrough = today;
        var renewalHistory = new ArrayList<>(history);
        renewalHistory.addAll(renewalCharges(asOf.plusDays(1), recordedThrough));
        var renewals = renewals(month, tracked, renewalHistory);
        return new Plan(month, asOf, active ? "current" : "past",
            categoryPlans(month, inMonth, history, recurring, tracked, renewals, asOf, active),
            recurring, anomalies(history, inMonth), renewals, tracked);
    }

    private List<Expense> renewalCharges(LocalDate start, LocalDate end) {
        return end.isBefore(start) ? List.of()
            : expenses.findByDateBetween(start, end).stream().map(ExpenseEntity::toResponse).toList();
    }

    private List<CategoryPlan> categoryPlans(YearMonth month, List<Expense> entries, List<Expense> history, List<Recurring> recurring,
                                             List<Subscription> tracked, List<Renewal> renewals, LocalDate asOf, boolean active) {
        var limits = new EnumMap<Category, BigDecimal>(Category.class);
        budgets.findByMonth(month.atDay(1)).forEach(budget -> limits.put(budget.getCategory(), budget.getAmount()));

        var recurringIds = recurring.stream().flatMap(series -> series.evidence().stream()).map(Evidence::id)
            .collect(Collectors.toSet());
        var recurringMerchants = recurring.stream()
            .map(series -> new MerchantCategory(series.merchantKey(), series.category()))
            .collect(Collectors.toSet());
        var trackedByMerchant = tracked.stream().collect(Collectors.toMap(
            row -> new MerchantCategory(row.merchantKey(), row.category()), row -> row));
        var untrackedRecurring = recurring.stream().filter(row ->
            !trackedByMerchant.containsKey(new MerchantCategory(row.merchantKey(), row.category()))).toList();
        var prior = history.stream().filter(row -> row.date().isBefore(month.atDay(1))
            && !row.date().isBefore(month.minusMonths(3).atDay(1))).toList();
        int historicalDays = prior.stream().map(row -> YearMonth.from(row.date())).distinct()
            .mapToInt(YearMonth::lengthOfMonth).sum();
        var result = new ArrayList<CategoryPlan>();
        for (Category category : Category.values()) {
            var rows = entries.stream().filter(entry -> entry.category() == category).toList();
            BigDecimal spent = sum(rows);
            BigDecimal limit = limits.get(category);
            BigDecimal due = renewals.stream()
                .filter(row -> row.category() == category && row.expenseId() == null
                    && (asOf == null || active && !row.date().isBefore(asOf)))
                .map(Renewal::amount).reduce(ZERO, BigDecimal::add);
            BigDecimal forecast = asOf == null ? null : spent;
            if (active) {
                due = due.add(recurringDue(untrackedRecurring, category, month));
                forecast = spent.add(due);
                var other = rows.stream().filter(row -> !recurringIds.contains(row.id())
                    && !tracksCharge(trackedByMerchant, row)).toList();
                int days = asOf.getDayOfMonth();
                int remainingDays = month.lengthOfMonth() - days;
                if (remainingDays > 0) {
                    var previous = prior.stream().filter(row -> row.category() == category
                        && !recurringMerchants.contains(new MerchantCategory(merchantKey(row), category))
                        && !tracksCharge(trackedByMerchant, row)).toList();
                    if (days >= 7 && !other.isEmpty()) {
                        forecast = spent.add(due).add(project(sum(other), days, remainingDays));
                    } else if (!previous.isEmpty()) {
                        forecast = spent.add(due).add(project(sum(previous), historicalDays, remainingDays));
                    } else {
                        forecast = due.signum() > 0 || !rows.isEmpty() && other.isEmpty() ? spent.add(due) : null;
                    }
                }
            }
            result.add(new CategoryPlan(category, spent, limit, limit == null ? null : limit.subtract(spent),
                forecast, due, budgetStatus(spent, limit, forecast)));
        }
        return List.copyOf(result);
    }

    private static boolean tracksCharge(Map<MerchantCategory, Subscription> tracked, Expense row) {
        var subscription = tracked.get(new MerchantCategory(merchantKey(row), row.category()));
        return subscription != null && row.amount().subtract(subscription.amount()).abs().compareTo(BigDecimal.ONE) <= 0;
    }

    private static List<Renewal> renewals(YearMonth month, List<Subscription> tracked, List<Expense> history) {
        var result = new ArrayList<Renewal>();
        var chargesByMerchant = history.stream().collect(Collectors.groupingBy(
            row -> new MerchantCategory(merchantKey(row), row.category())));
        for (var subscription : tracked) {
            var dates = occurrences(subscription, month);
            var charges = chargesByMerchant.getOrDefault(
                new MerchantCategory(subscription.merchantKey(), subscription.category()), List.of());
            var candidates = new ArrayList<RenewalMatch>();
            for (var date : dates) {
                for (var charge : charges) {
                    long distance = Math.abs(ChronoUnit.DAYS.between(date, charge.date()));
                    if (distance <= subscription.frequency().tolerance
                        && charge.amount().subtract(subscription.amount()).abs().compareTo(BigDecimal.ONE) <= 0) {
                        candidates.add(new RenewalMatch(date, charge, distance));
                    }
                }
            }
            candidates.sort(Comparator.comparingLong(RenewalMatch::dayDifference).thenComparing(RenewalMatch::date)
                .thenComparingLong(match -> match.expense().id()));
            var matchedDates = new HashMap<LocalDate, Long>();
            var matchedCharges = new HashSet<Long>();
            for (var candidate : candidates) {
                if (!matchedDates.containsKey(candidate.date()) && matchedCharges.add(candidate.expense().id())) {
                    matchedDates.put(candidate.date(), candidate.expense().id());
                }
            }
            for (var date : dates) {
                if (YearMonth.from(date).equals(month)) {
                    result.add(new Renewal(subscription.id(), subscription.merchant(), subscription.category(),
                        subscription.amount(), date, matchedDates.get(date)));
                }
            }
        }
        result.sort(Comparator.comparing(Renewal::date).thenComparing(Renewal::merchant));
        return List.copyOf(result);
    }

    private static List<LocalDate> occurrences(Subscription subscription, YearMonth month) {
        var start = month.atDay(1).minusDays(5);
        var end = month.atEndOfMonth().plusDays(5);
        var anchor = subscription.firstRenewal();
        long roughIndex = switch (subscription.frequency()) {
            case WEEKLY -> ChronoUnit.WEEKS.between(anchor, start);
            case FORTNIGHTLY -> ChronoUnit.WEEKS.between(anchor, start) / 2;
            case MONTHLY -> ChronoUnit.MONTHS.between(anchor, start);
            case YEARLY -> ChronoUnit.YEARS.between(anchor, start);
        };
        var dates = new ArrayList<LocalDate>();
        for (long index = Math.max(0, roughIndex); ; index++) {
            var date = subscription.frequency().occurrence(anchor, index);
            if (date.isAfter(end)) break;
            if (!date.isBefore(start)) dates.add(date);
        }
        return dates;
    }

    private static BigDecimal recurringDue(List<Recurring> recurring, Category category, YearMonth month) {
        BigDecimal due = ZERO;
        for (var series : recurring) {
            if (series.category() != category) continue;
            LocalDate next = series.nextDate();
            while (next.isBefore(month.atDay(1))) next = series.cadence().next(next);
            while (YearMonth.from(next).equals(month)) {
                due = due.add(series.amount());
                next = series.cadence().next(next);
            }
        }
        return due;
    }

    private static BigDecimal project(BigDecimal amount, int observedDays, int remainingDays) {
        return amount.multiply(BigDecimal.valueOf(remainingDays))
            .divide(BigDecimal.valueOf(observedDays), 2, RoundingMode.HALF_UP);
    }

    private static String budgetStatus(BigDecimal spent, BigDecimal budget, BigDecimal forecast) {
        if (budget == null) return "no-budget";
        if (spent.compareTo(budget) > 0) return "over";
        if (spent.compareTo(budget) == 0) return "at-limit";
        if (forecast != null && forecast.compareTo(budget) > 0) return "forecast-over";
        if (spent.compareTo(budget.multiply(NEAR_BUDGET)) >= 0) return "near";
        return "within";
    }

    private static List<Recurring> recurring(List<Expense> history, LocalDate asOf, YearMonth month) {
        Map<MerchantCategory, List<Expense>> groups = history.stream()
            .filter(row -> merchantKey(row) != null)
            .collect(Collectors.groupingBy(row -> new MerchantCategory(merchantKey(row), row.category())));
        var recurring = new ArrayList<Recurring>();
        for (var rows : groups.values()) {
            if (rows.size() < 3) continue;
            // Keep the latest five observations to adapt when billing schedules change.
            var sample = rows.subList(Math.max(0, rows.size() - 5), rows.size());
            Expense last = sample.get(sample.size() - 1);
            Expense previous = sample.get(sample.size() - 2);
            Cadence cycle = cadence(sample);
            if (cycle == null) continue;
            LocalDate next = cycle.next(last.date());
            if (next.plusDays(cycle.tolerance).isBefore(asOf)) continue;
            boolean increased = YearMonth.from(last.date()).equals(month)
                && last.amount().subtract(previous.amount()).compareTo(BigDecimal.ONE) >= 0
                && last.amount().compareTo(previous.amount().multiply(new BigDecimal("1.05"))) >= 0;
            recurring.add(new Recurring(merchantLabel(last), merchantKey(last), last.category(), cycle,
                possibleSubscription(last, sample), last.amount(), next, previous.amount(), increased,
                sample.stream().map(Evidence::from).toList()));
        }
        recurring.sort(Comparator.comparing(Recurring::nextDate).thenComparing(Recurring::merchant));
        return List.copyOf(recurring);
    }

    private static Cadence cadence(List<Expense> rows) {
        var intervals = new ArrayList<Long>();
        for (int i = 1; i < rows.size(); i++) {
            intervals.add(ChronoUnit.DAYS.between(rows.get(i - 1).date(), rows.get(i).date()));
        }
        long latest = intervals.get(intervals.size() - 1);
        for (Cadence cycle : Cadence.values()) {
            long matching = intervals.stream().filter(cycle::matches).count();
            if (cycle.matches(latest) && matching >= 2 && matching * 4 >= intervals.size() * 3) return cycle;
        }
        return null;
    }

    private static boolean possibleSubscription(Expense last, List<Expense> sample) {
        boolean nameSuggestsSubscription = sample.stream().anyMatch(row -> row.description().toLowerCase(Locale.ROOT)
            .matches(".*\\b(subscription|membership|renewal|streaming)\\b.*"));
        return nameSuggestsSubscription || last.category() == Category.Entertainment;
    }

    private static List<Anomaly> anomalies(List<Expense> history, List<Expense> entries) {
        var result = new ArrayList<Anomaly>();
        for (var entry : entries) {
            LocalDate since = entry.date().minusDays(90);
            var prior = history.stream().filter(row -> row.date().isBefore(entry.date()) && !row.date().isBefore(since)).toList();
            String key = merchantKey(entry);
            var reference = key == null ? List.<Expense>of() : prior.stream()
                .filter(row -> Objects.equals(key, merchantKey(row))).toList();
            String comparedBy = "merchant";
            if (reference.size() < 3) {
                comparedBy = "category";
                reference = prior.stream().filter(row -> row.category() == entry.category()).toList();
            }
            if (reference.size() < 3) continue;
            BigDecimal typical = median(reference.stream().map(Expense::amount).toList());
            BigDecimal deviation = median(reference.stream().map(row -> row.amount().subtract(typical).abs()).toList());
            BigDecimal difference = entry.amount().subtract(typical);
            if (difference.compareTo(MIN_SPIKE) >= 0
                && entry.amount().compareTo(typical.multiply(new BigDecimal("1.50"))) > 0
                && difference.compareTo(deviation.multiply(BigDecimal.valueOf(3))) > 0) {
                var evidence = reference.subList(Math.max(0, reference.size() - 5), reference.size());
                result.add(new Anomaly(Evidence.from(entry), entry.category(), comparedBy, typical, reference.size(),
                    evidence.stream().map(Evidence::from).toList()));
            }
        }
        result.sort(Comparator.comparing((Anomaly a) -> a.expense().date()).reversed()
            .thenComparing(a -> a.expense().id(), Comparator.reverseOrder()));
        return List.copyOf(result);
    }

    private static BigDecimal sum(List<Expense> rows) {
        return rows.stream().map(Expense::amount).reduce(ZERO, BigDecimal::add);
    }

    private static BigDecimal median(List<BigDecimal> values) {
        var sorted = values.stream().sorted().toList();
        int middle = sorted.size() / 2;
        return sorted.size() % 2 == 0
            ? sorted.get(middle - 1).add(sorted.get(middle)).divide(BigDecimal.valueOf(2))
            : sorted.get(middle);
    }

    private static String merchantKey(Expense row) {
        return MerchantRuleRepository.key(merchantLabel(row));
    }

    private static String merchantLabel(Expense row) {
        return row.merchant() == null || row.merchant().isBlank() ? row.description() : row.merchant();
    }
}
