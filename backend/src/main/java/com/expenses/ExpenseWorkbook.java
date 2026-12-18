package com.expenses;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import tools.jackson.databind.ObjectMapper;
import org.apache.poi.ss.usermodel.*;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

final class ExpenseWorkbook {
    private ExpenseWorkbook() {}

    record SheetData(String name, List<List<String>> rows) {}
    record Data(List<ExpenseImportController.Candidate> entries, String text) {}

    static Data read(byte[] bytes, ObjectMapper json) {
        try (Workbook workbook = WorkbookFactory.create(new ByteArrayInputStream(bytes))) {
            var sheets = new ArrayList<SheetData>();
            var entries = new ArrayList<ExpenseImportController.Candidate>();
            var format = new DataFormatter(Locale.ROOT);
            format.setUseCachedValuesForFormulaCells(true);
            boolean standardHeaders = true;
            int rowCount = 0;
            int characters = 0;

            for (Sheet sheet : workbook) {
                var rows = new ArrayList<List<String>>();
                for (Row row : sheet) {
                    if (++rowCount > 500 || row.getLastCellNum() > 40) {
                        throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE,
                            "Split Excel files into at most 500 rows and 40 columns per upload.");
                    }
                    var values = new ArrayList<String>();
                    for (int column = 0; column < row.getLastCellNum(); column++) {
                        Cell cell = row.getCell(column);
                        String value = format.formatCellValue(cell).strip();
                        if (cell != null && (cell.getCellType() == CellType.NUMERIC
                            || (cell.getCellType() == CellType.FORMULA && cell.getCachedFormulaResultType() == CellType.NUMERIC))) {
                            if (DateUtil.isCellDateFormatted(cell)) {
                                value = cell.getLocalDateTimeCellValue().toLocalDate().toString();
                            } else if (!value.contains("₹")) {
                                value = BigDecimal.valueOf(cell.getNumericCellValue()).stripTrailingZeros().toPlainString();
                            }
                        }
                        characters += value.length();
                        values.add(value);
                    }
                    if (characters > 100_000) {
                        throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "Split this Excel file into smaller uploads.");
                    }
                    if (values.stream().anyMatch(value -> !value.isBlank())) {
                        rows.add(values);
                    }
                }
                if (rows.isEmpty()) continue;
                sheets.add(new SheetData(sheet.getSheetName(), rows));
                List<String> headers = rows.get(0).stream().map(value -> value.toLowerCase(Locale.ROOT)).toList();
                int description = headers.indexOf("description");
                int amount = headers.indexOf("amount");
                int date = headers.indexOf("date");
                int currency = headers.indexOf("currency");
                int category = headers.indexOf("category");
                int merchant = headers.indexOf("merchant");
                if (description < 0 || amount < 0 || date < 0 || currency < 0) {
                    standardHeaders = false;
                    continue;
                }
                for (List<String> row : rows.subList(1, rows.size())) {
                    entries.add(new ExpenseImportController.Candidate(valueAt(row, description),
                        valueAt(row, category), valueAt(row, amount), valueAt(row, date), valueAt(row, currency), "",
                        valueAt(row, merchant), null, null, null, null, null));
                }
            }
            return standardHeaders ? new Data(entries, null) : new Data(List.of(), json.writeValueAsString(sheets));
        } catch (IOException | IllegalArgumentException | org.apache.poi.EncryptedDocumentException failure) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Excel file is unreadable or password-protected.");
        }
    }

    private static String valueAt(List<String> row, int index) {
        return index >= 0 && index < row.size() ? row.get(index) : "";
    }
}
