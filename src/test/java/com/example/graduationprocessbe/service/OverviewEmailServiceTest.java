package com.example.graduationprocessbe.service;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class OverviewEmailServiceTest {
    @Test void buildsPlanFromSelectedRoundDataAndEscapesStepNames() {
        var jdbc = org.mockito.Mockito.mock(org.springframework.jdbc.core.JdbcTemplate.class);
        org.mockito.Mockito.when(jdbc.queryForObject(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.eq(Boolean.class), org.mockito.ArgumentMatchers.eq("round-B"))).thenReturn(true);
        org.mockito.Mockito.when(jdbc.queryForList(org.mockito.ArgumentMatchers.startsWith("SELECT subject,body"), org.mockito.ArgumentMatchers.eq(OverviewEmailService.CODE)))
                .thenReturn(java.util.List.of(java.util.Map.<String,Object>of("subject","Kế hoạch {{tenDot}}","body","<p>{{bangQuyTrinh}}</p>","priority","NORMAL")));
        org.mockito.Mockito.when(jdbc.queryForList(org.mockito.ArgumentMatchers.startsWith("SELECT ws.label"), org.mockito.ArgumentMatchers.eq("round-B")))
                .thenReturn(java.util.List.of(java.util.Map.<String,Object>of("label","Bước <riêng> của đợt B")));
        String body = new OverviewEmailService(jdbc).prepare("round-B").get("message").toString();
        assertTrue(body.contains("Bước &lt;riêng&gt; của đợt B"));
        assertTrue(body.contains("Chưa thiết lập"));
        assertFalse(body.contains("31/08/2026"));
        assertFalse(body.contains("{{bangQuyTrinh}}"));
    }

    @Test void rejectsOldStaticTemplateRatherThanSendingItsHardcodedSchedule() {
        var jdbc = org.mockito.Mockito.mock(org.springframework.jdbc.core.JdbcTemplate.class);
        org.mockito.Mockito.when(jdbc.queryForObject(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.eq(Boolean.class), org.mockito.ArgumentMatchers.eq("round"))).thenReturn(true);
        org.mockito.Mockito.when(jdbc.queryForList(org.mockito.ArgumentMatchers.startsWith("SELECT subject,body"), org.mockito.ArgumentMatchers.eq(OverviewEmailService.CODE)))
                .thenReturn(java.util.List.of(java.util.Map.<String,Object>of("subject","Cũ","body","<table><tr><td>31/08/2026</td></tr></table>","priority","NORMAL")));
        assertThrows(IllegalArgumentException.class, () -> new OverviewEmailService(jdbc).prepare("round"));
    }
    @Test void formatsAcademicOverviewWithoutNotificationBanner() {
        String body = OverviewEmailService.sampleBody("<h2>KẾ HOẠCH THỰC HIỆN ĐỒ ÁN TỐT NGHIỆP</h2><p>{{bangQuyTrinh}}</p>");
        assertTrue(WorkflowMailService.isOverviewPlan(body));
        assertFalse(WorkflowMailService.isOverviewPlan("<p>Thông báo khác</p>"));
        String html = WorkflowMailService.renderOverview(body);
        assertTrue(html.contains("Times New Roman"));
        assertTrue(html.contains("text-align:center"));
        assertTrue(html.contains("Ghi chú / Biểu mẫu"));
        assertFalse(html.contains("background:#164e8a"));
        assertEquals("Chưa thiết lập", OverviewEmailService.timeRange(null, null));
    }
    @Test void replacesStandaloneMarkerAndPreservesRecipientVariable() {
        String body = OverviewEmailService.insertTable("<p>Chào {{tenNguoiNhan}}</p><p><strong>{{bangQuyTrinh}}</strong></p>",
                "<table><tr><td>Nộp đề cương</td></tr></table>");
        assertTrue(body.contains("{{tenNguoiNhan}}"));
        assertTrue(body.contains("Nộp đề cương"));
        assertFalse(body.contains("{{bangQuyTrinh}}"));
    }

    @Test void rejectsMissingDuplicateInlineAndNestedMarkers() {
        for (String body : new String[]{"<p>Không có bảng</p>", "<p>{{bangQuyTrinh}}</p><p>{{bangQuyTrinh}}</p>",
                "<p>Bảng: {{bangQuyTrinh}}</p>", "<table><tr><td><p>{{bangQuyTrinh}}</p></td></tr></table>"}) {
            assertThrows(IllegalArgumentException.class, () -> OverviewEmailService.insertTable(body, "<table></table>"));
        }
    }
}
