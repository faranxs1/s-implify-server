package com.simplify.service.common;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SimpleSheetReaderTest {

    @Test
    void readsCsvWithQuotesAndLooseHeaders() throws Exception {
        String csv = "﻿Local ID,Subject,Notes\n10517,MATH,\"Small group, fractions\"\n\n20966,RLA,\n";
        var file = new MockMultipartFile("file", "sessions.csv", "text/csv", csv.getBytes(StandardCharsets.UTF_8));
        List<SimpleSheetReader.SheetRow> rows = SimpleSheetReader.read(file);
        assertEquals(2, rows.size());
        assertEquals("10517", rows.get(0).get("local_id"));
        assertEquals("Small group, fractions", rows.get(0).get("Notes"));
        assertNull(rows.get(1).get("Notes"));
        assertEquals(4, rows.get(1).rowNumber());
    }

    @Test
    void parsesCommonDateFormats() {
        assertEquals(LocalDate.of(2026, 11, 24), SimpleSheetReader.parseDate("2026-11-24"));
        assertEquals(LocalDate.of(2026, 11, 4), SimpleSheetReader.parseDate("11/4/2026"));
        assertEquals(LocalDate.of(2026, 11, 4), SimpleSheetReader.parseDate("11/4/26"));
        assertThrows(IllegalArgumentException.class, () -> SimpleSheetReader.parseDate("next week"));
    }

    @Test
    void rejectsOtherFileTypes() {
        var file = new MockMultipartFile("file", "notes.txt", "text/plain", "x".getBytes());
        assertThrows(IllegalArgumentException.class, () -> SimpleSheetReader.read(file));
    }
}
