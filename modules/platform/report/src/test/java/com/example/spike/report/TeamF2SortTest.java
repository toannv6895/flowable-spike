package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import com.example.spike.report.domain.ReportGroupMerge;

/** Team F round2 C2: Vietnamese group order Kế < Kinh < Kỹ. */
class TeamF2SortTest {
    @Test
    void vietnameseCollationGroupOrder() {
        assertTrue(ReportGroupMerge.compareValues(
                "Kế toán", "Kinh doanh") < 0);
        assertTrue(ReportGroupMerge.compareValues(
                "Kinh doanh", "Kỹ thuật") < 0);
    }
}
