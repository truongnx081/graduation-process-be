package com.example.graduationprocessbe.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Timestamp;
import java.time.OffsetDateTime;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("Trung tâm thông báo và nhắc hạn")
class NotificationCenterAndReminderTest {
    @Mock JdbcTemplate jdbc;
    @Mock WorkflowMailService mail;
    @Mock EmailWordService word;
    @Mock NotificationService notifications;

    @Nested
    @DisplayName("NotificationCenterService")
    class Center {
        NotificationCenterService service;

        @BeforeEach
        void setUp() {
            service = new NotificationCenterService(jdbc, mail, word);
        }

        @Test
        @DisplayName("Given hộp thư When xem Then giới hạn size và đếm chưa đọc")
        void inbox() {
            when(jdbc.queryForObject(contains("count(*) FROM notifications"), eq(Integer.class), any(Object[].class))).thenReturn(7);
            Map<String, Object> result = service.inbox("u", true, -3, 1000);
            assertEquals(7, result.get("total"));
            assertEquals(7, result.get("unread"));
            verify(jdbc).queryForList(contains("AND read_at IS NULL ORDER BY"), eq("u"), eq(100), eq(0));
        }

        @Test
        @DisplayName("Given count trả null When xem hộp thư Then coi là 0")
        void inboxNullCounts() {
            Map<String, Object> result = service.inbox("u", false, 2, 0);
            assertEquals(0, result.get("total"));
            assertEquals(0, result.get("unread"));
            verify(jdbc).queryForList(anyString(), eq("u"), eq(1), eq(2));
        }

        @Test
        @DisplayName("Given thông báo When đánh dấu đã đọc Then cập nhật theo người dùng")
        void markRead() {
            service.markRead("u", "n");
            service.markAllRead("u");
            verify(jdbc).update(contains("WHERE id=? AND user_id=?"), eq("n"), eq("u"));
            verify(jdbc).update(contains("WHERE user_id=? AND read_at IS NULL"), eq("u"));
        }

        @Test
        @DisplayName("Given mẫu When liệt kê mẫu và biến Then trả dữ liệu, biến được sắp xếp")
        void templatesAndVariables() {
            List<Map<String, Object>> rows = List.of(Map.of("code", "A"));
            when(jdbc.queryForList(contains("FROM notification_templates t"))).thenReturn(rows);
            assertEquals(rows, service.templates());
            List<String> vars = service.variables();
            assertEquals(vars.stream().sorted().toList(), vars);
            assertTrue(vars.contains("tenDot"));
        }

        @Test
        @DisplayName("Given mẫu không hợp lệ When lưu Then báo lỗi")
        void saveTemplateInvalid() {
            var ok = new NotificationCenterService.TemplateInput("S", "B", null);
            assertThrows(IllegalArgumentException.class, () -> service.saveTemplate("c", null, "u"));
            assertThrows(IllegalArgumentException.class, () -> service.saveTemplate("c", new NotificationCenterService.TemplateInput(null, "B", null), "u"));
            assertThrows(IllegalArgumentException.class, () -> service.saveTemplate("c", new NotificationCenterService.TemplateInput(" ", "B", null), "u"));
            assertThrows(IllegalArgumentException.class, () -> service.saveTemplate("c", new NotificationCenterService.TemplateInput("x".repeat(256), "B", null), "u"));
            assertThrows(IllegalArgumentException.class, () -> service.saveTemplate("c", new NotificationCenterService.TemplateInput("S", null, null), "u"));
            assertThrows(IllegalArgumentException.class, () -> service.saveTemplate("c", new NotificationCenterService.TemplateInput("S", " ", null), "u"));
            assertThrows(IllegalArgumentException.class, () -> service.saveTemplate("c", new NotificationCenterService.TemplateInput("S", "B", "URGENT"), "u"));
            assertThrows(IllegalArgumentException.class, () -> service.saveTemplate("c", new NotificationCenterService.TemplateInput("{{bad}}", "B", "HIGH"), "u"));
            assertThrows(IllegalArgumentException.class, () -> service.saveTemplate("c", new NotificationCenterService.TemplateInput("S", "{{bad}}", "HIGH"), "u"));
            assertThrows(IllegalArgumentException.class, () -> service.saveTemplate("missing", ok, "u"));
        }

        @Test
        @DisplayName("Given mẫu hợp lệ When lưu Then ghi với mức ưu tiên mặc định NORMAL")
        void saveTemplateOk() {
            when(jdbc.update(contains("UPDATE notification_templates SET word_content=CASE"), any(Object[].class))).thenReturn(1);
            service.saveTemplate("c", new NotificationCenterService.TemplateInput(" Chào {{tenDot}} ", " nội dung ", " "), "u");
            verify(jdbc).update(contains("SET word_content=CASE"), eq("nội dung"), eq("nội dung"), eq("Chào {{tenDot}}"), eq("nội dung"), eq("NORMAL"), eq("u"), eq("c"));
        }

        @Test
        @DisplayName("Given mã mẫu When khôi phục mặc định Then cập nhật hoặc báo lỗi nếu không có")
        void reset() {
            assertThrows(IllegalArgumentException.class, () -> service.resetTemplate("c", "u"));
            when(jdbc.update(contains("default_subject"), any(Object[].class))).thenReturn(1);
            assertDoesNotThrow(() -> service.resetTemplate("c", "u"));
        }

        @Test
        @DisplayName("Given nội dung xem trước When preview Then render biến mẫu và HTML mail")
        void preview() {
            when(mail.render(anyString(), anyString(), eq("/tasks"))).thenReturn("<html/>");
            var result = service.preview(new NotificationCenterService.PreviewInput("Đợt {{tenDot}}", "Hi {{tenNguoiNhan}}"));
            assertEquals("Đợt Đợt ĐATN HK1 2026-2027", result.get("subject"));
            assertEquals("Hi Nguyễn Văn A", result.get("body"));
            assertEquals("<html/>", result.get("html"));
            assertThrows(IllegalArgumentException.class, () -> service.preview(null));
            assertThrows(IllegalArgumentException.class, () -> service.preview(new NotificationCenterService.PreviewInput("{{zzz}}", "b")));
        }

        @Test
        @DisplayName("Given email và mẫu When gửi thử Then gửi ngay với tiêu đề [Gửi thử]")
        void sendTest() {
            assertThrows(IllegalArgumentException.class, () -> service.sendTest("c", null));
            assertThrows(IllegalArgumentException.class, () -> service.sendTest("c", " "));
            assertThrows(IllegalArgumentException.class, () -> service.sendTest("c", "a@b.vn"));
            Map<String, Object> row = Map.of("subject", "Chào {{tenNguoiNhan}}", "body", "Nội dung {{phong}}");
            List<Map<String, Object>> rows = List.of(row);
            when(jdbc.queryForList(contains("SELECT subject,body FROM notification_templates"), any(Object[].class))).thenReturn(rows);
            service.sendTest("c", "a@b.vn");
            verify(mail).sendNow("a@b.vn", "[Gửi thử] Chào Nguyễn Văn A", "Nội dung A2-301", "/tasks");
        }

        @Test
        @DisplayName("Given bộ lọc When tra lịch sử gửi Then ghép điều kiện tương ứng")
        void deliveries() {
            service.deliveries(null, null, null);
            service.deliveries("FAILED", " Bob ", "r1");
            ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
            ArgumentCaptor<Object[]> args = ArgumentCaptor.forClass(Object[].class);
            verify(jdbc, times(2)).queryForList(sql.capture(), args.capture());
            assertFalse(sql.getAllValues().get(0).contains("o.status=?"));
            assertTrue(sql.getAllValues().get(1).contains("o.status=?"));
            assertArrayEquals(new Object[]{"FAILED", "r1", "%Bob%", "%Bob%"}, args.getAllValues().get(1));
        }

        @Test
        @DisplayName("Given các dòng thống kê When lấy deliveryStats Then gom theo trạng thái")
        void stats() {
            List<Map<String, Object>> rows = List.of(Map.of("status", "SENT", "total", 3L), Map.of("status", "FAILED", "total", 1L));
            when(jdbc.queryForList(contains("GROUP BY status"))).thenReturn(rows);
            assertEquals(Map.of("SENT", 3L, "FAILED", 1L), service.deliveryStats());
        }

        @Test
        @DisplayName("Given email không ở trạng thái FAILED When gửi lại Then báo lỗi, ngược lại thành công")
        void retry() {
            assertThrows(IllegalArgumentException.class, () -> service.retry("id"));
            when(jdbc.update(contains("status='PENDING'"), any(Object[].class))).thenReturn(1);
            assertDoesNotThrow(() -> service.retry("id"));
        }
    }

    @Nested
    @DisplayName("RoundReminderService")
    class Reminder {
        RoundReminderService service;
        final OffsetDateTime now = OffsetDateTime.now();

        @BeforeEach
        void setUp() {
            service = new RoundReminderService(jdbc, notifications);
            when(notifications.roundAudience(anyString(), any())).thenReturn(List.of("u1"));
        }

        Map<String, Object> window(Object opens, Object closes, int beforeOpen, int before, int after, String role) {
            var w = new HashMap<String, Object>();
            w.put("round_id", "r");
            w.put("step_key", "s");
            w.put("opens_at", opens);
            w.put("closes_at", closes);
            w.put("round_name", "Đợt");
            w.put("step_name", "Mốc");
            w.put("assignee_role", role);
            w.put("before_open_hours", beforeOpen);
            w.put("before_hours", before);
            w.put("after_hours", after);
            return w;
        }

        List<NotificationService.Notice> run(Map<String, Object> window) {
            List<Map<String, Object>> rows = List.of(window);
            when(jdbc.queryForList(contains("FROM round_step_windows w"))).thenReturn(rows);
            service.collectDueReminders();
            ArgumentCaptor<NotificationService.Notice> captor = ArgumentCaptor.forClass(NotificationService.Notice.class);
            verify(notifications, atLeast(0)).publish(captor.capture());
            return captor.getAllValues();
        }

        @Test
        @DisplayName("Given mốc sắp mở When quét Then gửi nhắc STEP_UPCOMING")
        void upcoming() {
            var notices = run(window(now.plusHours(2), now.plusHours(40), 5, 0, 0, "STUDENT"));
            assertEquals(List.of("STEP_UPCOMING"), notices.stream().map(NotificationService.Notice::templateCode).toList());
            assertEquals("/student/progress", notices.getFirst().link());
        }

        @Test
        @DisplayName("Given mốc vừa mở và sắp đến hạn When quét Then gửi STEP_OPEN và STEP_BEFORE")
        void openAndBefore() {
            var notices = run(window(Timestamp.from(now.minusHours(10).toInstant()), Timestamp.from(now.plusHours(10).toInstant()),
                    0, 48, 0, "LECTURER"));
            assertEquals(List.of("STEP_OPEN", "STEP_BEFORE"), notices.stream().map(NotificationService.Notice::templateCode).toList());
            assertEquals("/lecturer/advising/proposals", notices.getFirst().link());
            assertTrue(notices.get(1).eventKey().startsWith("BEFORE_48H:"));
        }

        @Test
        @DisplayName("Given mốc quá hạn When quét Then gửi STEP_OVERDUE với liên kết mặc định")
        void overdue() {
            var notices = run(window(now.minusDays(10), now.minusHours(30), 0, 0, 24, "FACULTY_STAFF"));
            assertEquals(List.of("STEP_OVERDUE"), notices.stream().map(NotificationService.Notice::templateCode).toList());
            assertEquals("/tasks", notices.getFirst().link());
        }

        @Test
        @DisplayName("Given mốc đã quá lâu hoặc chưa tới When quét Then không gửi gì")
        void nothingDue() {
            assertTrue(run(window(now.minusDays(20), now.minusDays(10), 0, 48, 24, "STUDENT")).isEmpty());
        }

        @Test
        @DisplayName("Given lỗi khi gửi When quét Then bắt lỗi và tiếp tục")
        void errorSwallowed() {
            doThrow(new IllegalStateException("boom")).when(notifications).publish(any());
            assertDoesNotThrow(() -> run(window(now.minusHours(1), now.plusHours(100), 0, 0, 0, null)));
        }

        @Test
        @DisplayName("Given thời điểm kiểu Timestamp hoặc OffsetDateTime When chuyển đổi Then ra OffsetDateTime; định dạng theo giờ VN")
        void helpers() {
            OffsetDateTime t = OffsetDateTime.parse("2026-01-01T00:00:00Z");
            assertSame(t, RoundReminderService.asOffset(t));
            assertEquals(t.toInstant(), RoundReminderService.asOffset(Timestamp.from(t.toInstant())).toInstant());
            assertEquals("01/01/2026 07:00", RoundReminderService.format(t));
        }
    }
}
