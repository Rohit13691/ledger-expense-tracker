package com.expenses;

import java.io.IOException;
import java.math.BigDecimal;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import jakarta.validation.Validator;
import jakarta.validation.Valid;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.apache.poi.poifs.filesystem.FileMagic;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/expenses/import")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class ExpenseImportController {
    record Candidate(String description, String category, String amount, String date, String currency, String issue,
                     String merchant, String normalizedMerchant, String tax, String documentType,
                     Integer categoryConfidence, List<ReceiptDetails.LineItem> lineItems) {
        Candidate(String description, String category, String amount, String date, String currency, String issue) {
            this(description, category, amount, date, currency, issue, null, null, null, null, null, null);
        }

        Candidate categorize(String name, ExpenseController.Category category, Integer confidence) {
            return new Candidate(description, category.name(), amount, date, currency, issue, merchant, name,
                tax, documentType, confidence, lineItems);
        }

        String merchantKey() {
            return MerchantRuleRepository.key(merchant == null || merchant.isBlank() ? description : merchant);
        }
    }
    record Review(int id, Candidate expense, String reason, ExpenseController.Expense match) {
        Review(int id, Candidate expense, String reason) {
            this(id, expense, reason, null);
        }
    }
    record Report(String fileId, int imported, boolean duplicate, List<Review> review) {}

    private final ExpenseImportRepository imports;
    private final TransactionTemplate transaction;
    private final ExpenseRepository expenses;
    private final GeminiExpenseReader gemini;
    private final Validator validator;
    private final ObjectMapper json;
    private final MerchantRuleRepository merchants;

    @PostMapping(consumes = "multipart/form-data")
    Report upload(@RequestParam("file") MultipartFile file) throws IOException, NoSuchAlgorithmException {
        if (file.isEmpty()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a non-empty file.");

        byte[] bytes = file.getBytes();
        String mime = fileType(file.getOriginalFilename(), bytes);
        String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        Report duplicate = previousReport(hash);
        if (duplicate != null) return duplicate;

        List<Candidate> candidates;
        if (mime.equals("excel")) {
            var workbook = ExpenseWorkbook.read(bytes, json);
            candidates = workbook.text() == null ? workbook.entries() : gemini.read(null, null, workbook.text());
        } else if (mime.equals("message/rfc822")) {
            candidates = gemini.readEmail(EmailReceipt.read(bytes));
        } else {
            candidates = gemini.read(bytes, mime, null);
        }
        if (candidates == null || candidates.size() > 500 || candidates.stream().anyMatch(java.util.Objects::isNull)) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT,
                "The file could not be processed as one import. Try splitting it into smaller files.");
        }

        if (candidates.isEmpty()) return new Report(hash, 0, false, List.of());
        return transaction.execute(status -> saveImport(hash, candidates));
    }

    private Report saveImport(String hash, List<Candidate> candidates) {
        imports.lockUploads();
        Report duplicate = previousReport(hash);
        if (duplicate != null) return duplicate;
        int accepted = 0;
        var review = new ArrayList<Review>();
        for (int index = 0; index < candidates.size(); index++) {
            Candidate candidate = candidates.get(index);
            String merchantKey = candidate.merchantKey();
            String name = ReceiptDetails.cleanText(candidate.normalizedMerchant(), 120);
            if (name == null) name = ReceiptDetails.cleanText(candidate.merchant(), 120);
            String normalizedKey = MerchantRuleRepository.key(name);
            var rule = merchantKey == null ? null : merchants.findById(merchantKey).orElse(null);
            if (rule == null && normalizedKey != null && !normalizedKey.equals(merchantKey)) {
                rule = merchants.findById(normalizedKey).orElse(null);
            }
            var category = category(candidate.category());
            candidate = rule == null ? candidate.categorize(name, category, candidate.categoryConfidence())
                : candidate.categorize(rule.getMerchant(), rule.getCategory(), null);
            if (candidate.issue() != null && !candidate.issue().isBlank()) {
                review.add(new Review(index, candidate, candidate.issue()));
                continue;
            }
            if (!"INR".equalsIgnoreCase(candidate.currency()) && !"₹".equals(candidate.currency())) {
                review.add(new Review(index, candidate, "Confirm the currency and enter the INR amount before saving."));
                continue;
            }
            ExpenseController.Entry entry = toEntry(candidate);
            if (entry == null || !validator.validate(entry).isEmpty()) {
                review.add(new Review(index, candidate, "Check the description, date, and positive amount."));
                continue;
            }
            var receipt = ReceiptDetails.from(candidate);
            Review match = findMatch(index, candidate, entry, receipt);
            if (match != null) {
                review.add(match);
                continue;
            }
            if (candidate.categoryConfidence() != null && candidate.categoryConfidence() < 65) {
                review.add(new Review(index, candidate, "Confirm the suggested category."));
                continue;
            }
            expenses.save(new ExpenseEntity(entry, merchantKey, receipt));
            accepted++;
        }

        var report = new Report(hash, accepted, false, review);
        if (imports.insertIfAbsent(hash, json.writeValueAsString(report)) == 0) {
            throw new IllegalStateException("Import was recorded while saving expenses");
        }
        return report;
    }

    private Review findMatch(int index, Candidate candidate, ExpenseController.Entry entry, ReceiptDetails receipt) {
        String key = MerchantRuleRepository.key(entry.merchant() == null ? entry.description() : entry.merchant());
        if (key == null) return null;
        boolean isReceipt = receipt != null && receipt.isReceipt();
        Review differentAmount = null;
        for (var recent : expenses.findByDateBetween(entry.date().minusDays(2), entry.date().plusDays(2))) {
            var existing = recent.toResponse();
            String existingKey = MerchantRuleRepository.key(
                existing.merchant() == null || existing.merchant().isBlank() ? existing.description() : existing.merchant());
            if (!key.equals(existingKey)) continue;
            boolean sameDate = entry.date().equals(existing.date());
            boolean mixedSources = isReceipt != (existing.receipt() != null && existing.receipt().isReceipt());
            if (entry.amount().compareTo(existing.amount()) == 0 && (sameDate || mixedSources)) {
                return new Review(index, candidate, "Possible duplicate of an existing expense.", existing);
            }
            if (sameDate && mixedSources) {
                differentAmount = new Review(index, candidate, "The receipt and recorded expense have different amounts.", existing);
            }
        }
        return differentAmount;
    }

    @PostMapping("/{fileId}/review/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void resolve(@PathVariable String fileId, @PathVariable int id,
                 @Valid @RequestBody ExpenseController.Entry entry) {
        finishReview(fileId, id, entry);
    }

    @DeleteMapping("/{fileId}/review/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void skip(@PathVariable String fileId, @PathVariable int id) {
        finishReview(fileId, id, null);
    }

    private void finishReview(String fileId, int id, ExpenseController.Entry entry) {
        transaction.executeWithoutResult(status -> {
            var stored = imports.findForUpdateByFileHash(fileId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Import not found."));
            Report report = readReport(stored);
            var selected = report.review().stream().filter(row -> row.id() == id).findFirst().orElse(null);
            if (selected == null) return;
            var outstanding = report.review().stream().filter(row -> row.id() != id).toList();
            if (entry != null) {
                var candidate = selected.expense();
                String rawKey = candidate.merchantKey();
                expenses.save(new ExpenseEntity(entry, rawKey, ReceiptDetails.from(candidate)));
                if (entry.merchant() != null && !entry.merchant().isBlank()) {
                    merchants.remember(rawKey, entry.merchant().strip(), entry.category());
                }
            }
            try {
                String updated = json.writeValueAsString(new Report(fileId, report.imported(), false, outstanding));
                stored.updateReport(updated);
            } catch (JacksonException failure) {
                throw new IllegalStateException("Could not update the import report", failure);
            }
        });
    }

    private Report previousReport(String hash) {
        return imports.findById(hash)
            .map(stored -> new Report(hash, 0, true, readReport(stored).review()))
            .orElse(null);
    }

    private Report readReport(ExpenseImportEntity stored) {
        try {
            return json.readValue(stored.report(), Report.class);
        } catch (JacksonException failure) {
            throw new IllegalStateException("Stored expense import report is unreadable", failure);
        }
    }

    private ExpenseController.Entry toEntry(Candidate candidate) {
        if (candidate.amount() == null || candidate.date() == null) return null;
        try {
            String amount = candidate.amount().strip().replaceFirst("^₹\\s*", "");
            if (amount.matches("[0-9]{1,3}(,[0-9]{3})+(\\.[0-9]{1,2})?")
                || amount.matches("[0-9]{1,2}(,[0-9]{2})*,[0-9]{3}(\\.[0-9]{1,2})?")) {
                amount = amount.replace(",", "");
            }
            if (!amount.matches("[0-9]{1,10}(\\.[0-9]{1,2})?")) return null;
            return new ExpenseController.Entry(candidate.description(), category(candidate.category()), new BigDecimal(amount),
                LocalDate.parse(candidate.date()), candidate.normalizedMerchant());
        } catch (java.time.DateTimeException invalidDate) {
            return null;
        }
    }

    private ExpenseController.Category category(String name) {
        for (var choice : ExpenseController.Category.values()) {
            if (choice.name().equalsIgnoreCase(name)) return choice;
        }
        return ExpenseController.Category.Other;
    }

    private String fileType(String filename, byte[] bytes) throws IOException {
        String name = filename == null ? "" : filename.toLowerCase(Locale.ROOT);
        if (name.endsWith(".eml")) return "message/rfc822";
        FileMagic magic = FileMagic.valueOf(bytes);
        if ((name.endsWith(".xlsx") && magic == FileMagic.OOXML)
            || (name.endsWith(".xls") && magic == FileMagic.OLE2)) return "excel";
        if (name.endsWith(".pdf") && magic == FileMagic.PDF) return "application/pdf";
        if (name.endsWith(".png") && magic == FileMagic.PNG) return "image/png";
        if ((name.endsWith(".jpg") || name.endsWith(".jpeg")) && magic == FileMagic.JPEG) return "image/jpeg";
        if (name.endsWith(".webp") && EmailReceipt.isWebp(bytes)) return "image/webp";
        throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE,
            "Upload a valid PDF, PNG, JPEG, WebP, XLS, XLSX, or EML file.");
    }

    @ExceptionHandler(ResponseStatusException.class)
    ProblemDetail importError(ResponseStatusException failure) {
        return failure.getBody();
    }
}
