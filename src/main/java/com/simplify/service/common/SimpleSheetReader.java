package com.simplify.service.common;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.springframework.web.multipart.MultipartFile;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Reads the first sheet of an .xlsx file, or a .csv file, into rows keyed by header.
 * Headers are matched loosely: case, spaces, dashes and underscores are ignored
 * ("Local ID", "local_id" and "LocalId" are the same column).
 */
public final class SimpleSheetReader {

    public static final int MAX_ROWS = 50_000;

    private SimpleSheetReader() {
    }

    /** A data row with its spreadsheet row number (for error messages). */
    public record SheetRow(int rowNumber, Map<String, String> values) {
        public String get(String... names) {
            for (String n : names) {
                String v = values.get(key(n));
                if (v != null && !v.isBlank()) {
                    return v.trim();
                }
            }
            return null;
        }
    }

    public static String key(String header) {
        return header == null ? "" : header.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9%]", "");
    }

    public static List<SheetRow> read(MultipartFile file) throws IOException {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("File is empty");
        }
        String name = file.getOriginalFilename() == null ? "" : file.getOriginalFilename().toLowerCase(Locale.ROOT);
        try (InputStream in = file.getInputStream()) {
            if (name.endsWith(".csv")) {
                return readCsv(in);
            }
            if (name.endsWith(".xlsx") || name.endsWith(".xls")) {
                return readWorkbook(in);
            }
        }
        throw new IllegalArgumentException("Upload an .xlsx or .csv file");
    }

    private static List<SheetRow> readWorkbook(InputStream in) throws IOException {
        DataFormatter fmt = new DataFormatter(Locale.US);
        List<SheetRow> out = new ArrayList<>();
        try (Workbook wb = WorkbookFactory.create(in)) {
            Sheet sheet = wb.getSheetAt(0);
            List<String> headers = null;
            for (Row row : sheet) {
                List<String> cells = new ArrayList<>();
                int last = Math.max(row.getLastCellNum(), 0);
                for (int c = 0; c < last; c++) {
                    Cell cell = row.getCell(c);
                    cells.add(cell == null ? "" : cellText(cell, fmt));
                }
                if (headers == null) {
                    if (cells.stream().anyMatch(s -> !s.isBlank())) {
                        headers = cells.stream().map(SimpleSheetReader::key).toList();
                    }
                    continue;
                }
                addRow(out, headers, cells, row.getRowNum() + 1);
            }
        }
        return out;
    }

    private static String cellText(Cell cell, DataFormatter fmt) {
        try {
            if (cell.getCellType() == org.apache.poi.ss.usermodel.CellType.NUMERIC && DateUtil.isCellDateFormatted(cell)) {
                return cell.getDateCellValue().toInstant().atZone(ZoneId.systemDefault()).toLocalDate().toString();
            }
        } catch (IllegalStateException ignored) {
            // fall through to formatted text
        }
        return fmt.formatCellValue(cell).trim();
    }

    private static List<SheetRow> readCsv(InputStream in) throws IOException {
        List<SheetRow> out = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            List<String> headers = null;
            String line;
            int n = 0;
            while ((line = r.readLine()) != null) {
                n++;
                if (n == 1 && line.startsWith("﻿")) {
                    line = line.substring(1);
                }
                List<String> cells = splitCsv(line);
                if (headers == null) {
                    if (cells.stream().anyMatch(s -> !s.isBlank())) {
                        headers = cells.stream().map(SimpleSheetReader::key).toList();
                    }
                    continue;
                }
                addRow(out, headers, cells, n);
            }
        }
        return out;
    }

    private static void addRow(List<SheetRow> out, List<String> headers, List<String> cells, int rowNumber) {
        if (cells.stream().allMatch(String::isBlank)) {
            return;
        }
        if (out.size() >= MAX_ROWS) {
            throw new IllegalArgumentException("File has more than " + MAX_ROWS + " rows");
        }
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i < headers.size(); i++) {
            if (!headers.get(i).isEmpty()) {
                m.put(headers.get(i), i < cells.size() ? cells.get(i).trim() : "");
            }
        }
        out.add(new SheetRow(rowNumber, m));
    }

    /** Splits one CSV line, honouring double quotes. */
    static List<String> splitCsv(String line) {
        List<String> cells = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (quoted) {
                if (ch == '"' && i + 1 < line.length() && line.charAt(i + 1) == '"') {
                    cur.append('"');
                    i++;
                } else if (ch == '"') {
                    quoted = false;
                } else {
                    cur.append(ch);
                }
            } else if (ch == '"') {
                quoted = true;
            } else if (ch == ',') {
                cells.add(cur.toString());
                cur.setLength(0);
            } else {
                cur.append(ch);
            }
        }
        cells.add(cur.toString());
        return cells;
    }

    /** Accepts 2026-11-24, 11/24/2026 and 11/24/26. */
    public static LocalDate parseDate(String s) {
        if (s == null || s.isBlank()) {
            return null;
        }
        String t = s.trim();
        if (t.matches("\\d{4}-\\d{1,2}-\\d{1,2}.*")) {
            String[] p = t.substring(0, Math.min(t.length(), 10)).split("-");
            return LocalDate.of(Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2].replaceAll("\\D.*", "")));
        }
        if (t.matches("\\d{1,2}/\\d{1,2}/\\d{2,4}")) {
            String[] p = t.split("/");
            int y = Integer.parseInt(p[2]);
            return LocalDate.of(y < 100 ? 2000 + y : y, Integer.parseInt(p[0]), Integer.parseInt(p[1]));
        }
        throw new IllegalArgumentException("Date not recognised: " + s);
    }
}
