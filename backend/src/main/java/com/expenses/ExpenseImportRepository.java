package com.expenses;

import java.util.Optional;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface ExpenseImportRepository extends JpaRepository<ExpenseImportEntity, String> {
    @Query(value = "SELECT 1 FROM pg_advisory_xact_lock(61053641)", nativeQuery = true)
    int lockUploads();

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<ExpenseImportEntity> findForUpdateByFileHash(String fileHash);

    @Modifying
    @Query(value = """
        INSERT INTO expense_imports (file_hash, report)
        VALUES (:hash, :report)
        ON CONFLICT (file_hash) DO NOTHING
        """, nativeQuery = true)
    int insertIfAbsent(@Param("hash") String hash, @Param("report") String report);
}
