package com.expenses;

import java.util.List;
import java.util.Locale;
import java.util.Objects;

record ReceiptDetails(String documentType, String currency, String originalTotal, String tax,
                      List<LineItem> lineItems, Integer categoryConfidence) {
    record LineItem(String description, String quantity, String total) {
        LineItem clean() {
            return new LineItem(cleanText(description, 200), cleanText(quantity, 24), cleanText(total, 32));
        }
    }

    static ReceiptDetails from(ExpenseImportController.Candidate row) {
        if (row.documentType() == null && row.lineItems() == null && row.tax() == null
            && row.categoryConfidence() == null) return null;
        var items = row.lineItems() == null ? List.<LineItem>of() : row.lineItems().stream()
            .filter(Objects::nonNull).map(LineItem::clean).filter(item -> item.description() != null).limit(100).toList();
        String kind = cleanText(row.documentType(), 20);
        if (kind != null) kind = kind.toLowerCase(Locale.ROOT);
        Integer confidence = row.categoryConfidence();
        if (confidence != null && (confidence < 0 || confidence > 100)) confidence = null;
        return new ReceiptDetails(kind, cleanText(row.currency(), 8), cleanText(row.amount(), 32),
            cleanText(row.tax(), 32), items, confidence);
    }

    boolean isReceipt() {
        return "receipt".equals(documentType) || "invoice".equals(documentType);
    }

    static String cleanText(String value, int limit) {
        if (value == null || value.isBlank()) return null;
        String cleaned = value.strip();
        return cleaned.length() <= limit ? cleaned : cleaned.substring(0, limit);
    }
}
