package com.example.spike.report.api;

/**
 * Một dòng phân quyền báo cáo ở biên API (subject/action/effect),
 * để module khác deploy báo cáo đóng gói không chạm domain nội bộ.
 */
public record ReportAclEntry(String subjectType, String subjectId,
                             String action, String effect) {
}
