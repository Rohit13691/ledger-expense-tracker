package com.expenses;

import java.text.Normalizer;
import java.util.Locale;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

interface MerchantRuleRepository extends JpaRepository<MerchantRule, String> {
    @Modifying
    @Query(value = """
        INSERT INTO merchant_rules (merchant_key, merchant, category) VALUES (:key, :name, :category)
        ON CONFLICT (merchant_key) DO UPDATE SET merchant = EXCLUDED.merchant, category = EXCLUDED.category
        """, nativeQuery = true)
    void upsert(String key, String name, String category);

    default void remember(String originalKey, String name, ExpenseController.Category category) {
        String canonicalKey = key(name);
        if (canonicalKey == null) return;
        // Use the same lock order when concurrent corrections share an alias.
        if (originalKey != null && originalKey.compareTo(canonicalKey) < 0) {
            upsert(originalKey, name, category.name());
        }
        upsert(canonicalKey, name, category.name());
        if (originalKey != null && originalKey.compareTo(canonicalKey) > 0) {
            upsert(originalKey, name, category.name());
        }
    }

    static String key(String merchant) {
        if (merchant == null) return null;
        String normalized = Normalizer.normalize(merchant, Normalizer.Form.NFKC).strip().toLowerCase(Locale.ROOT)
            .replaceFirst("(?:\\.(?:com|in|net)|\\*(?:us|in|uk))$", "")
            .replaceAll("[^\\p{L}\\p{N}]", "");
        return ReceiptDetails.cleanText(normalized, 160);
    }
}
