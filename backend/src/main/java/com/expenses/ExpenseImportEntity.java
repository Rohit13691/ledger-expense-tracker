package com.expenses;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "expense_imports")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class ExpenseImportEntity {
    @Id
    @Column(name = "file_hash", length = 64)
    private String fileHash;

    @Column(nullable = false, columnDefinition = "text")
    private String report;

    String report() {
        return report;
    }

    void updateReport(String report) {
        this.report = report;
    }
}
