package com.expenses;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

import com.expenses.ExpenseController.Category;
import com.expenses.ExpenseController.Expense;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/expenses/questions")
@RequiredArgsConstructor
class ExpenseQuestionController {
    private static final int EVIDENCE_LIMIT = 50;
    private static final String MONTH = "(this month|last month|[a-z]+ [0-9]{4}|[0-9]{4}-[0-9]{2})";
    private static final String CATEGORY = "(food|transport|shopping|bills|health|entertainment|other)";
    private static final Pattern TOTAL_QUESTION = Pattern.compile("how much did i spend(?: on " + CATEGORY + ")? (?:in )?" + MONTH);
    private static final Pattern COMPARE_QUESTION = Pattern.compile("compare " + MONTH + " spending with " + MONTH + "(?: spending)?");
    private static final Pattern BUDGET_QUESTION = Pattern.compile("why did i go over my " + CATEGORY + " budget (?:in )?" + MONTH);
    private static final Pattern ADVICE_QUESTION = Pattern.compile(
        "(?:how (?:can|could|should|do) i )?(?:manage|reduce|cut(?: down)?|control|lower|budget)"
            + " (?:(?:my )?spending (?:on|in|for) " + CATEGORY + "|(?:my )?" + CATEGORY + " spending)"
            + "(?: " + MONTH + ")?");
    private static final Pattern GREETING = Pattern.compile("hi|hello|hey|good (?:morning|afternoon|evening)");
    private static final Pattern HELP = Pattern.compile("help|what can you do|how can you help(?: me)?|who are you");
    private static final Pattern THANKS = Pattern.compile("thanks|thank you|thanks ledger|thank you ledger");
    private static final String HELP_MESSAGE = "I can help you understand your recorded spending. Ask how much you spent, "
        + "compare two months, find a large purchase, or check a category budget.";
    private static final Comparator<Expense> LARGEST_FIRST = Comparator.comparing(Expense::amount)
        .thenComparing(Expense::date).thenComparingLong(Expense::id).reversed();

    private final ExpenseRepository expenses;
    private final GeminiExpenseReader gemini;
    private final ExpensePlanningService planning;
    private final SpendingScenarioController simulator;

    enum Operation { TOTAL, COUNT, LARGEST, LIST, COMPARE, BUDGET, ADVICE, SIMULATE, CLARIFY }
    record Question(@NotBlank @Size(max = 400) String question) {}
    record Period(LocalDate start, LocalDate end) {
        boolean valid() {
            return start != null && end != null && start.getYear() >= 1 && end.getYear() <= 9999
                && !end.isBefore(start) && end.isBefore(start.plusDays(366));
        }
    }
    record Intent(Operation operation, Period period, Period baseline, Category category,
                  List<String> includes, List<String> excludes, SpendingScenarioController.Scenario scenario) {
        Intent(Operation operation, Period period, Period baseline, Category category, List<String> includes, List<String> excludes) {
            this(operation, period, baseline, category, includes, excludes, null);
        }
    }
    record Evidence(long id, LocalDate date, Category category, String description, String merchant, BigDecimal amount) {}
    record Result(Period period, BigDecimal total, int count, Map<Category, BigDecimal> categories,
                  List<Evidence> evidence) {}
    record Answer(Intent filters, Result current, Result baseline, ExpensePlanningService.CategoryPlan budget, String message,
                  SpendingScenarioController.Result scenario) {
        static Answer reply(String message) {
            return new Answer(null, null, null, null, message, null);
        }
    }

    @PostMapping
    Answer ask(@Valid @RequestBody Question question) {
        String text = question.question().strip();
        String greeting = conversationalReply(text);
        if (greeting != null) return Answer.reply(greeting);

        var today = LocalDate.now();
        var scenario = SpendingScenarioController.parse(text);
        if (scenario != null) return scenarioAnswer(scenario, today);
        var local = localIntent(text, today);
        String normalized = text.toLowerCase(Locale.ROOT);
        if (local == null && !normalized.startsWith("what if") && !normalized.startsWith("how much would i save") && isSpendingGuidance(normalized)) {
            return spendingGuidance(today);
        }
        var intent = local != null ? local : gemini.interpret(text, today);
        if (intent == null || intent.operation() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Gemini returned an unreadable question. Try again.");
        }
        if (intent.operation() == Operation.SIMULATE) return scenarioAnswer(intent.scenario(), today);
        if (intent.operation() == Operation.ADVICE && intent.category() == null) return spendingGuidance(today);
        if (intent.operation() == Operation.CLARIFY) {
            return Answer.reply(HELP_MESSAGE + " Try “How much did I spend on Food this month?”");
        }
        if (intent.period() == null || !intent.period().valid()
            || !validTerms(intent.includes()) || !validTerms(intent.excludes())
            || intent.operation() == Operation.COMPARE && (intent.baseline() == null || !intent.baseline().valid())) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT,
                "Try a spending total, count, largest expense, period comparison, or category budget question with a date range up to 366 days.");
        }
        if (intent.operation() == Operation.BUDGET || intent.operation() == Operation.ADVICE) {
            var month = YearMonth.from(intent.period().start());
            if (month.getYear() < 2 || intent.category() == null || !intent.period().start().equals(month.atDay(1))
                || !intent.period().end().equals(month.atEndOfMonth())
                || !intent.includes().isEmpty() || !intent.excludes().isEmpty()) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, "Ask about one category budget for one calendar month.");
            }
            var plan = planning.plan(month);
            var budget = plan.categories().stream().filter(row -> row.category() == intent.category()).findFirst().orElseThrow();
            var current = summarize(intent, new Period(month.atDay(1), month.atEndOfMonth()), plan.asOf());
            return new Answer(intent, current, null, budget, null, null);
        }
        var current = summarize(intent, intent.period(), intent.period().end());
        var baseline = intent.operation() == Operation.COMPARE
            ? summarize(intent, intent.baseline(), intent.baseline().end()) : null;
        return new Answer(intent, current, baseline, null, null, null);
    }

    private static boolean isSpendingGuidance(String text) {
        return text.matches(".*\\b(reduce|cut|lower|control|manage|save|overspend|afford|skip)\\w*\\b.*")
            && text.matches(".*\\b(spend\\w*|expens\\w*|expans\\w*|purchase\\w*|buy\\w*|budget\\w*|money|cost\\w*)\\b.*");
    }

    private Answer spendingGuidance(LocalDate today) {
        var period = new Period(today.withDayOfMonth(1), today);
        var filters = new Intent(Operation.ADVICE, period, null, null, List.of(), List.of());
        var spending = summarize(filters, period, today);
        String explanation = null;
        if (spending.count() > 0) {
            var totals = expenses.summarize(period.start(), period.end().plusDays(1)).stream()
                .map(row -> new ExpenseInsightsController.CategorySpending(row.getCategory(), row.getCount(), row.getAmount()))
                .toList();
            try {
                var analysis = gemini.analyze(new ExpenseInsightsController.Spending(
                    period.start() + " to " + period.end(), "All categories", "INR", spending.count(), spending.total(), totals));
                explanation = analysis.summary() + " " + String.join(" ", analysis.suggestions());
            } catch (ResponseStatusException unavailable) {
                if (unavailable.getStatusCode().value() != 429 && !unavailable.getStatusCode().is5xxServerError()) throw unavailable;
            }
        }
        return new Answer(filters, spending, null, null, explanation, null);
    }

    private Answer scenarioAnswer(SpendingScenarioController.Scenario scenario, LocalDate today) {
        return new Answer(null, null, null, null, null, simulator.calculate(scenario, today));
    }

    private static String conversationalReply(String question) {
        String text = question.toLowerCase(Locale.ROOT).replaceFirst("[.!?]+$", "").stripTrailing();
        if (GREETING.matcher(text).matches()) {
            return "Hi! I'm here to help with your spending. Try asking “How much did I spend this month?”";
        }
        if (HELP.matcher(text).matches()) return HELP_MESSAGE;
        if (THANKS.matcher(text).matches()) return "You're welcome! Ask me anytime about your expenses or budgets.";
        return null;
    }

    private Result summarize(Intent intent, Period period, LocalDate asOf) {
        LocalDate end = asOf.isBefore(period.end()) ? asOf : period.end();
        var matching = end.isBefore(period.start()) ? List.<Expense>of()
            : expenses.findByDateBetween(period.start(), end).stream().map(ExpenseEntity::toResponse)
                .filter(row -> matches(intent, row)).sorted(LARGEST_FIRST).toList();
        var total = matching.stream().map(Expense::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        var categories = new EnumMap<Category, BigDecimal>(Category.class);
        matching.forEach(row -> categories.merge(row.category(), row.amount(), BigDecimal::add));
        var evidence = matching.stream().limit(intent.operation() == Operation.LARGEST ? 1 : EVIDENCE_LIMIT)
            .map(row -> new Evidence(row.id(), row.date(), row.category(), row.description(), row.merchant(), row.amount()))
            .toList();
        return new Result(period, total, matching.size(), categories, evidence);
    }

    private static boolean matches(Intent intent, Expense row) {
        if (intent.category() != null && row.category() != intent.category()) return false;
        String text = (row.description() + " " + (row.merchant() == null ? "" : row.merchant())).toLowerCase(Locale.ROOT);
        return (intent.includes().isEmpty() || intent.includes().stream().anyMatch(term -> contains(text, term)))
            && intent.excludes().stream().noneMatch(term -> contains(text, term));
    }

    private static boolean contains(String text, String term) {
        return text.contains(term.strip().toLowerCase(Locale.ROOT));
    }

    private static boolean validTerms(List<String> terms) {
        return terms != null && terms.size() <= 12
            && terms.stream().allMatch(term -> term != null && !term.isBlank() && term.length() <= 60);
    }

    private static Intent localIntent(String question, LocalDate today) {
        String text = question.strip().toLowerCase(Locale.ROOT).replaceFirst("[?]$", "");
        var total = TOTAL_QUESTION.matcher(text);
        var compare = COMPARE_QUESTION.matcher(text);
        var budget = BUDGET_QUESTION.matcher(text);
        var advice = ADVICE_QUESTION.matcher(text);
        try {
            if (total.matches()) {
                return new Intent(Operation.TOTAL, monthPeriod(total.group(2), today, false),
                    null, category(total.group(1)), List.of(), List.of());
            }
            if (compare.matches()) {
                return new Intent(Operation.COMPARE, monthPeriod(compare.group(1), today, false),
                    monthPeriod(compare.group(2), today, false), null, List.of(), List.of());
            }
            if (budget.matches()) {
                return new Intent(Operation.BUDGET, monthPeriod(budget.group(2), today, true),
                    null, category(budget.group(1)), List.of(), List.of());
            }
            if (advice.matches()) {
                String month = advice.group(3) == null ? "this month" : advice.group(3);
                String name = advice.group(1) == null ? advice.group(2) : advice.group(1);
                return new Intent(Operation.ADVICE, monthPeriod(month, today, true),
                    null, category(name), List.of(), List.of());
            }
        } catch (java.time.DateTimeException ignored) {
            // Let Gemini interpret alternate date spellings.
        }
        return null;
    }

    private static Category category(String name) {
        return name == null ? null : Category.valueOf(Character.toUpperCase(name.charAt(0)) + name.substring(1));
    }

    private static Period monthPeriod(String text, LocalDate today, boolean fullMonth) {
        var current = YearMonth.from(today);
        var month = switch (text) {
            case "this month" -> current;
            case "last month" -> current.minusMonths(1);
            default -> Character.isDigit(text.charAt(0)) ? YearMonth.parse(text)
                : YearMonth.parse(Character.toUpperCase(text.charAt(0)) + text.substring(1),
                    DateTimeFormatter.ofPattern("MMMM uuuu", Locale.ENGLISH));
        };
        return new Period(month.atDay(1), !fullMonth && text.equals("this month") ? today : month.atEndOfMonth());
    }

    @ExceptionHandler(ResponseStatusException.class)
    ProblemDetail questionError(ResponseStatusException failure) {
        return failure.getBody();
    }
}
