package com.example.graduationprocessbe.controller;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.example.graduationprocessbe.dto.ApiResponseWrapper;
import com.example.graduationprocessbe.dto.request.*;
import com.example.graduationprocessbe.dto.response.*;
import com.example.graduationprocessbe.entity.User;
import com.example.graduationprocessbe.service.*;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.TestingAuthenticationToken;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("Controller nghiệp vụ: Thesis, Task, Dashboard, Notification, Message, Attachment, Analytics, Report")
class ThesisControllersTest {

    static final String STEP_ATTACH_NAME = "12345678-1234-1234-1234-123456789012_file.pdf";

    @Mock ThesisProcessService processService;
    @Mock ThesisService thesisService;
    @Mock AuditLogService auditLogService;
    @Mock JdbcTemplate jdbc;
    @Mock WorkflowPresentationService presentation;
    @Mock CurrentUserService currentUserService;
    @Mock ThesisAttachmentService attachments;
    @Mock ThesisMessageService messages;
    @Mock DashboardService dashboard;
    @Mock NotificationCenterService center;
    @Mock EmailWordService emailWord;
    @Mock OverviewEmailService overviewEmail;
    @Mock SemesterAnalyticsService analytics;
    @Mock PdfTemplateService pdfService;

    private User user(String id, String type) {
        User u = new User();
        u.setId(id);
        u.setUserType(type);
        u.setEmail(id + "@x.com");
        return u;
    }

    private void loginAs(User u) {
        when(currentUserService.getCurrentUser()).thenReturn(Optional.ofNullable(u));
    }

    private void facultyCount(Integer n) {
        when(jdbc.queryForObject(contains("user_roles"), eq(Integer.class), any(), any())).thenReturn(n);
    }

    @Nested
    @DisplayName("ThesisController")
    class Theses {
        ThesisController c;

        @BeforeEach
        void init() {
            c = new ThesisController(processService, thesisService, auditLogService, jdbc, presentation, currentUserService);
        }

        @Test
        @DisplayName("Các endpoint ủy quyền cho service")
        void delegates() {
            c.createThesis(mock(CreateThesisRequest.class));
            c.submitProposal("t", Map.of("content", "abc"));
            verify(processService).submitProposal("t", "abc");
            c.confirmGuidance("t", new ThesisController.GuidanceDecision(true, "ok"));
            verify(processService).confirmGuidance("t", true, "ok");
            c.retryRegistration("t");
            verify(processService).resubmitRegistration("t");
            c.getThesis("t");
            c.update("t", mock(UpdateThesisRequest.class));
            c.delete("t");
            verify(thesisService).delete("t");
            c.getThesisTasks("t");
            c.getHistory("t");
            verify(thesisService).getHistory("t");
            c.signProposal("t", Map.of("signature", "sig"));
            verify(processService).signProposal("t", "sig");
            c.proposalSignatures("t");
            c.getMembers("t");
            c.addMember("t", "u");
            c.removeMember("t", "u");
            c.lockMember("t", "u", Map.of("locked", true));
            verify(thesisService).setMemberLocked("t", "u", true);
            c.lockMember("t", "u", Map.of());
            verify(thesisService).setMemberLocked("t", "u", false);
            c.changeLeader("t", Map.of("userId", "n"));
            verify(thesisService).changeLeader("t", "n");
        }

        @Test
        @DisplayName("Sinh viên chỉ tìm được đề tài của mình")
        void searchStudent() {
            loginAs(user("s1", "STUDENT"));
            c.search("k", "other", "lec", "st", "stg", "ph", 1, 10, null, "desc");
            verify(thesisService).search("k", "s1", "lec", "st", "stg", "ph", 1, 10, null, "desc");
        }

        @Test
        @DisplayName("Giảng viên thường bị giới hạn theo lecturerId, giảng viên có vai trò khoa thì không")
        void searchLecturer() {
            loginAs(user("l1", "LECTURER"));
            facultyCount(0);
            c.search(null, null, "x", null, null, "ph", 1, 10, null, "desc");
            verify(thesisService).search(null, null, "l1", null, null, "ph", 1, 10, null, "desc");

            facultyCount(1);
            c.search(null, null, "x", null, null, "ph", 1, 10, null, "desc");
            verify(thesisService).search(null, null, "x", null, null, "ph", 1, 10, null, "desc");

            facultyCount(null);
            c.search(null, null, "y", null, null, "ph", 1, 10, null, "desc");
            verify(thesisService, times(2)).search(null, null, "l1", null, null, "ph", 1, 10, null,             "desc");
                    }

                    @Test
                    @DisplayName("Admin tìm theo bộ lọc gốc; chưa đăng nhập thì lỗi")
        void searchOther() {
            loginAs(user("a1", "ADMIN"));
            c.search(null, "s", "l", null, null, null, 1, 10, null, "desc");
            verify(thesisService).search(null, "s", "l", null, null, null, 1, 10, null, "desc");
            loginAs(null);
            assertThrows(Exception.class, () -> c.search(null, null, null, null, null, null, 1, 10, null, "desc"));
        }

        @Test
        @DisplayName("Audit log: không có process instance trả trang rỗng")
        void auditLogs() {
            ThesisResponse t = mock(ThesisResponse.class);
            when(processService.getThesis("t")).thenReturn(t);
            ResponseEntity<ApiResponseWrapper<com.example.graduationprocessbe.dto.PageResponse<AuditLogResponse>>> empty = c.getAuditLogs("t", 1, 10, null, "desc");
            assertEquals(0, empty.getBody().getData().getContent().size());
            verifyNoInteractions(auditLogService);

            when(t.getProcessInstanceId()).thenReturn("pi");
            c.getAuditLogs("t", 2, 5, "x", "asc");
            verify(auditLogService).search("pi", null, null, null, null, 2, 5, "x", "asc");
        }

        @Test
        @DisplayName("Submissions và feedback bổ sung step_name")
        void submissionsFeedback() {
            ThesisResponse t = mock(ThesisResponse.class);
            when(t.getProcessInstanceId()).thenReturn("pi");
            when(processService.getThesis("t")).thenReturn(t);
            when(presentation.stepLabel("pi", "s1")).thenReturn("Bước 1");
            List<Map<String, Object>> rows = new ArrayList<>();
            Map<String, Object> row = new HashMap<>();
            row.put("step_key", "s1");
            rows.add(row);
            when(jdbc.queryForList(contains("thesis_submissions"), any(Object[].class))).thenReturn(rows);
            assertEquals("Bước 1", c.submissions("t").getBody().getData().get(0).get("step_name"));

            List<Map<String, Object>> fb = new ArrayList<>();
            Map<String, Object> frow = new HashMap<>();
            frow.put("step_key", "s1");
            fb.add(frow);
            when(jdbc.queryForList(contains("thesis_feedback"), any(Object[].class))).thenReturn(fb);
            assertEquals("Bước 1", c.feedback("t").getBody().getData().get(0).get("step_name"));
        }

        @Test
        @DisplayName("Lịch bảo vệ")
        void defense() {
            c.defenseSchedule("t");
            verify(processService).getThesis("t");
            verify(jdbc).queryForList(contains("defense_schedules"), eq("t"));
        }

        @Test
        @DisplayName("Reviews: danh sách bước không hợp lệ bị từ chối")
        void reviewsInvalid() {
            assertThrows(IllegalArgumentException.class, () -> c.reviews(List.of()));
            assertThrows(IllegalArgumentException.class, () -> c.reviews(java.util.Collections.nCopies(21, "s")));
        }

        @Test
        @DisplayName("Reviews: admin thấy tất cả, giảng viên chỉ thấy của mình")
        void reviewsScope() {
            loginAs(user("a1", "ADMIN"));
            c.reviews(List.of("s1", "s2"));
            verify(jdbc).queryForList(org.mockito.AdditionalMatchers.not(contains("t.lecturer_id=?")), any(Object[].class));

            loginAs(user("l1", "LECTURER"));
            facultyCount(0);
            c.reviews(List.of("s1"));
            verify(jdbc).queryForList(contains("t.lecturer_id=?"), any(Object[].class));

            loginAs(user("l2", "LECTURER"));
            facultyCount(2);
            c.reviews(List.of("s1"));
            verify(jdbc, times(2)).queryForList(org.mockito.AdditionalMatchers.not(contains("t.lecturer_id=?")), any(Object[].class));
        }
    }

    @Nested
    @DisplayName("TaskController")
    class Tasks {
        @Test
        @DisplayName("Tìm, lấy, nhận, hoàn thành task (body có thể null)")
        void tasks() {
            TaskController c = new TaskController(processService);
            c.findTasks("a", "FACULTY");
            verify(processService).findTasks("a", "FACULTY");
            c.getTask("t");
            c.claimTask("t", "u");
            verify(processService).claimTask("t", "u");
            c.completeTask("t", null);
            verify(processService).completeTask("t", null);
            CompleteTaskRequest req = mock(CompleteTaskRequest.class);
            Map<String, Object> vars = Map.of("k", "v");
            when(req.getVariables()).thenReturn(vars);
            c.completeTask("t", req);
            verify(processService).completeTask("t", vars);
        }
    }

    @Nested
    @DisplayName("Dashboard / Analytics / Message / Notification")
    class Misc {
        @Test
        @DisplayName("Dashboard xác định quyền khoa từ authority và từ chối khi chưa đăng nhập")
        void dashboard() {
            DashboardController c = new DashboardController(dashboard, currentUserService);
            User u = user("u", "ADMIN");
            loginAs(u);
            var admin = new TestingAuthenticationToken("a", "b", "ROLE_ADMIN");
            var staff = new TestingAuthenticationToken("a", "b", "ROLE_FACULTY_STAFF");
            var student = new TestingAuthenticationToken("a", "b", "ROLE_STUDENT");
            c.get("r", admin);
            verify(dashboard).dashboard(u, true, "r");
            c.get(null, staff);
            verify(dashboard).dashboard(u, true, null);
            c.get(null, student);
            verify(dashboard).dashboard(u, false, null);
            c.preview(null, student);
            verify(dashboard).previewReminder(u, false, null);
            c.send(null, admin);
            verify(dashboard).sendReminder(u, true, null);

            loginAs(null);
            assertThrows(AccessDeniedException.class, () -> c.get(null, admin));
        }

        @Test
        @DisplayName("Analytics chỉ dành cho ADMIN/FACULTY_STAFF; tách danh sách compare")
        void analyticsRbac() {
            SemesterAnalyticsController c = new SemesterAnalyticsController(analytics);
            assertThrows(AccessDeniedException.class, () -> c.semester(null, null, null, null, null, null));
            var student = new TestingAuthenticationToken("a", "b", "ROLE_STUDENT");
            assertThrows(AccessDeniedException.class, () -> c.semester(null, null, null, null, null, student));
            verifyNoInteractions(analytics);

            var staff = new TestingAuthenticationToken("a", "b", "ROLE_FACULTY_STAFF");
            c.semester("r1", " a, b ,, ", "l", "stage", "HIGH", staff);
            c.semester("r1", null, null, null, null, staff);
            c.semester("r1", "  ", null, null, null, new TestingAuthenticationToken("a", "b", "ROLE_ADMIN"));
            verify(analytics).analytics(new SemesterAnalyticsService.Filters("r1", List.of("a", "b"), "l", "stage", "HIGH"));
            verify(analytics, times(2)).analytics(new SemesterAnalyticsService.Filters("r1", List.of(), null, null, null));
        }

        @Test
        @DisplayName("Tin nhắn: phát hiện quyền khoa khi đăng")
        void messageController() {
            ThesisMessageController c = new ThesisMessageController(messages, currentUserService);
            User u = user("u", "STUDENT");
            loginAs(u);
            c.list("t");
            verify(messages).list("t", u);
            c.post("t", new ThesisMessageController.MessageInput("hi", "ALL"),
                    new TestingAuthenticationToken("a", "b", "ROLE_FACULTY_STAFF"));
            verify(messages).post("t", u, "hi", "ALL", true);
            c.post("t", new ThesisMessageController.MessageInput("hi", "ALL"),
                    new TestingAuthenticationToken("a", "b", "ROLE_STUDENT"));
            verify(messages).post("t", u, "hi", "ALL", false);
            loginAs(null);
            assertThrows(AccessDeniedException.class, () -> c.list("t"));
        }

        @Test
        @DisplayName("Thông báo: inbox, đánh dấu đã đọc, quản trị mẫu")
        void notifications() {
            NotificationController c = new NotificationController(center, currentUserService, emailWord, overviewEmail);
            loginAs(user("u", "STUDENT"));
            c.inbox(true, 0, 20);
            verify(center).inbox("u", true, 0, 20);
            c.unreadCount();
            verify(center).unreadCount("u");
            c.read("n");
            verify(center).markRead("u", "n");
            c.readAll();
            verify(center).markAllRead("u");
            c.templates();
            c.variables();
            c.saveTemplate("code", null);
            verify(center).saveTemplate("code", null, "u");
            c.resetTemplate("code");
            verify(center).resetTemplate("code", "u");
            c.testTemplate("code");
            verify(center).sendTest("code", "u@x.com");
            c.preview(null);
            c.deliveries("FAILED", "q", "r");
            verify(center).deliveries("FAILED", "q", "r");
            c.deliveryStats();
            c.retry("d");
            verify(center).retry("d");
            loginAs(null);
            assertThrows(AccessDeniedException.class, () -> c.unreadCount());
        }
    }

    @Nested
    @DisplayName("ThesisAttachmentController")
    class Attachments {
        ThesisAttachmentController c;

        @BeforeEach
        void init() {
            c = new ThesisAttachmentController(processService, attachments, jdbc, currentUserService);
        }

        @Test
        @DisplayName("Upload thành công trả url và tên tệp")
        void upload() throws Exception {
            loginAs(user("s1", "STUDENT"));
            when(jdbc.queryForObject(anyString(), eq(Integer.class), any(), any())).thenReturn(0);
            when(attachments.store(eq("t"), any())).thenReturn(STEP_ATTACH_NAME);
            MockMultipartFile f = new MockMultipartFile("file", "file.pdf", "application/pdf", new byte[] {1});
            var body = c.upload("t", f).getBody().getData();
            assertEquals("file.pdf", body.get("fileName"));
            assertNotNull(body.get("url"));
        }

        @Test
        @DisplayName("Thành viên bị trưởng nhóm khóa không được nộp")
        void uploadLocked() throws Exception {
            loginAs(user("s1", "STUDENT"));
            when(jdbc.queryForObject(anyString(), eq(Integer.class), any(), any())).thenReturn(1);
            MockMultipartFile f = new MockMultipartFile("file", "file.pdf", "application/pdf", new byte[] {1});
            assertThrows(AccessDeniedException.class, () -> c.upload("t", f));
            verify(attachments, never()).store(any(), any());
        }

        @Test
        @DisplayName("Upload: count null coi như không khóa")
        void uploadNullCount() throws Exception {
            loginAs(user("s1", "STUDENT"));
            when(attachments.store(eq("t"), any())).thenReturn(STEP_ATTACH_NAME);
            MockMultipartFile f = new MockMultipartFile("file", "file.pdf", "application/pdf", new byte[] {1});
            assertEquals(HttpStatus.OK, c.upload("t", f).getStatusCode());
        }

        @Test
        @DisplayName("Tải xuống kiểm tra quyền đọc đề tài và trả PDF inline")
        void download() {
            Resource r = new ByteArrayResource(new byte[] {1});
            when(attachments.load("t", STEP_ATTACH_NAME)).thenReturn(r);
            ResponseEntity<Resource> res = c.download("t", STEP_ATTACH_NAME);
            verify(processService).getThesis("t");
            assertEquals("application/pdf", res.getHeaders().getContentType().toString());
            assertTrue(res.getHeaders().getContentDisposition().isInline());
        }
    }

    @Nested
    @DisplayName("PdfReportController")
    class Reports {
        @Test
        @DisplayName("Tải báo cáo và chuyển docx sang PDF")
        void reports() {
            PdfReportController c = new PdfReportController(pdfService);
            when(pdfService.generateThesisReport("t")).thenReturn(new byte[] {1, 2});
            ResponseEntity<byte[]> r = c.download("t");
            assertEquals(2, r.getHeaders().getContentLength());
            assertEquals("no-store", r.getHeaders().getCacheControl());
            assertTrue(r.getHeaders().getContentDisposition().getFilename().contains("report-t"));

            when(pdfService.convertDocxToPdf(any())).thenReturn(new byte[] {9});
            assertArrayEquals(new byte[] {9}, c.convert(new byte[] {1}).getBody());
        }
    }
}
