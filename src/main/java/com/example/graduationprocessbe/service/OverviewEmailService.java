package com.example.graduationprocessbe.service;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class OverviewEmailService {
    public static final String CODE = "CAMPAIGN_OVERVIEW";
    private final JdbcTemplate jdbc;

    public static String insertTable(String body, String table) {
        var doc = org.jsoup.Jsoup.parseBodyFragment(body);
        var markers = doc.select("p").stream().filter(p -> "{{bangQuyTrinh}}".equals(p.text().trim())).toList();
        if (markers.size() != 1 || markers.getFirst().parents().stream().anyMatch(p -> p.tagName().equals("table")))
            throw new IllegalArgumentException("Mẫu tổng quan cần {{bangQuyTrinh}} đúng một lần trong đoạn riêng bên ngoài bảng. Hãy upload mẫu mới hoặc khôi phục mặc định để lấy quy trình từ dữ liệu đợt.");
        markers.getFirst().before(table).remove();
        String result = doc.body().html();
        if (result.contains("{{bangQuyTrinh}}")) throw new IllegalArgumentException("Chỉ dùng một key {{bangQuyTrinh}} trong mẫu");
        return result;
    }

    public Map<String,Object> prepare(String roundId) {
        if (!Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM thesis_rounds WHERE id=?)", Boolean.class, roundId)))
            throw new IllegalArgumentException("Không tìm thấy đợt đồ án");
        var templates = jdbc.queryForList("SELECT subject,body,priority FROM notification_templates WHERE code=?", CODE);
        if (templates.isEmpty()) throw new IllegalArgumentException("Chưa khởi tạo mẫu email tổng quan quy trình");
        // Validate before querying the plan: a saved static table must never bypass round data.
        insertTable((String) templates.getFirst().get("body"), "<table></table>");
        var steps = jdbc.queryForList("SELECT ws.label,w.opens_at,w.closes_at FROM thesis_rounds r " +
                "JOIN workflow_templates wt ON wt.process_definition_id=r.workflow_definition_id " +
                "JOIN workflow_steps ws ON ws.template_id=wt.id LEFT JOIN round_step_windows w ON w.round_id=r.id AND w.step_key=ws.step_key " +
                "WHERE r.id=? ORDER BY ws.sort_order,ws.step_key", roundId);
        if (steps.isEmpty()) throw new IllegalArgumentException("Đợt chưa có các bước quy trình");
        var table = new StringBuilder("<table><tbody><tr><th>Bước</th><th>Nội dung thực hiện</th><th>Thời gian</th><th>Ghi chú / Biểu mẫu</th></tr>");
        int index = 0;
        for (var step : steps) table.append("<tr><td>").append(++index).append("</td><td>")
                .append(WorkflowMailService.escape((String)step.get("label"))).append("</td><td>")
                .append(timeRange(step.get("opens_at"), step.get("closes_at"))).append("</td><td></td></tr>");
        table.append("</tbody></table>");
        var template = templates.getFirst();
        return Map.of("subject", template.get("subject"), "message", insertTable((String)template.get("body"), table.toString()), "priority", template.get("priority"));
    }

    public static String sampleBody(String body) {
        if (body == null || !body.contains("{{bangQuyTrinh}}")) return body;
        return insertTable(body, "<table><tbody><tr><th>Bước</th><th>Nội dung thực hiện</th><th>Thời gian</th><th>Ghi chú / Biểu mẫu</th></tr><tr><td>1</td><td>Nộp đề cương (dữ liệu minh họa)</td><td>01/11/2026 08:00 – 15/11/2026 17:00</td><td></td></tr></tbody></table>");
    }

    static String timeRange(Object start, Object end) {
        if (start == null && end == null) return "Chưa thiết lập";
        if (start == null) return "Đến " + date(end);
        if (end == null) return "Từ " + date(start);
        return start.equals(end) ? date(start) : date(start) + " – " + date(end);
    }

    private static String date(Object value) {
        return value == null ? "Chưa thiết lập" : RoundReminderService.format(RoundReminderService.asOffset(value));
    }
}
