package com.example.graduationprocessbe.service;

import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import java.io.ByteArrayOutputStream;
import static org.junit.jupiter.api.Assertions.*;

class EmailWordServiceTest {
    private final EmailWordService service = new EmailWordService();

    @Test void importsSplitVariablesFormattingAndTables() throws Exception {
        try (var doc = new XWPFDocument(); var out = new ByteArrayOutputStream()) {
            var p = doc.createParagraph();
            p.createRun().setText("Chào {{ten");
            var run = p.createRun(); run.setBold(true); run.setText("NguoiNhan}}");
            var t = doc.createTable(1, 2); t.getRow(0).getCell(0).setText("Hạn"); t.getRow(0).getCell(1).setText("{{hanChot}}");
            doc.write(out);
            var result = service.read(file(out.toByteArray()));
            assertTrue(result.body().contains("{{tenNguoiNhan}}"));
            assertTrue(result.body().contains("<table"));
            assertTrue(result.body().contains("{{hanChot}}"));
        }
    }

    @Test void exportsEditableWordAndRoundTripsContent() throws Exception {
        byte[] bytes = service.export("<h2>Thông báo</h2><p><strong>Chào {{tenNguoiNhan}}</strong></p><table><tr><td>{{tenDot}}</td></tr></table>");
        var result = service.read(file(bytes));
        assertTrue(result.body().contains("<h2>Thông báo</h2>"));
        assertTrue(result.body().contains("<strong>Chào {{tenNguoiNhan}}</strong>"));
        assertTrue(result.body().contains("{{tenDot}}"));
    }

    @Test void rejectsInvalidEmptyAndUnknownVariables() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> service.read(file(new byte[]{1, 2, 3})));
        assertThrows(IllegalArgumentException.class, () -> service.read(file(service.export("<p></p>"))));
        assertThrows(IllegalArgumentException.class, () -> service.read(file(service.export("<p>{{unknown}}</p>"))));
        assertThrows(IllegalArgumentException.class, () -> service.read(file(service.export("<p>{{tenDot}</p>"))));
    }

    @Test void escapesWordTextBeforeRenderingEmail() throws Exception {
        try (var doc = new XWPFDocument(); var out = new ByteArrayOutputStream()) {
            doc.createParagraph().createRun().setText("<script>alert(1)</script> & nội dung");
            doc.write(out);
            String html = service.read(file(out.toByteArray())).body();
            assertFalse(html.contains("<script>"));
            assertTrue(html.contains("&lt;script&gt;"));
        }
    }

    @Test void repairsPlaceholderBracesSplitAcrossRuns() throws Exception {
        try (var doc = new XWPFDocument(); var out = new ByteArrayOutputStream()) {
            var p = doc.createParagraph(); p.createRun().setText("{");
            var run = p.createRun(); run.setBold(true); run.setText("{tenDot}");
            p.createRun().setText("}"); doc.write(out);
            assertTrue(service.read(file(out.toByteArray())).body().contains("{{tenDot}}"));
        }
    }

    @Test void downloadsLegacyPlainTextDefaultsWithAllParagraphs() throws Exception {
        var result = service.read(file(service.export("Chào {{tenNguoiNhan}},\nHạn nộp: {{hanChot}}\nTrân trọng")));
        assertTrue(result.body().contains("Chào {{tenNguoiNhan}}"));
        assertTrue(result.body().contains("Hạn nộp: {{hanChot}}"));
        assertTrue(result.body().contains("Trân trọng"));
    }

    private MockMultipartFile file(byte[] bytes) {
        return new MockMultipartFile("file", "mau.docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document", bytes);
    }
}
