package com.expenses;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "merchant_rules")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class MerchantRule {
    @Id
    @Column(name = "merchant_key", length = 160)
    private String key;

    @Column(nullable = false, length = 120)
    private String merchant;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private ExpenseController.Category category;
}
