package com.example.graduationprocessbe.service;

import com.example.graduationprocessbe.entity.User;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Collectors;

/** Role-scoped dashboard aggregation. Progress, status and risk are computed here so every role sees the same numbers. */
@Service
@RequiredArgsConstructor
public class DashboardService {
    private static final long URGENT_DAYS = 3, WARNING_DAYS = 7, LECTURER_WAITING_HOURS = 72, IDLE_DAYS = 7;
    private static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final String FALLBACK_TEMPLATE = "core-template-faculty-v4";

    private final JdbcTemplate jdbc;
    private final AuditLogService audit;

    public record ReminderInput(List<String> groupIds, String target, String subject, String body) {}

    record Step(String key, String label, String kind, String role) {}

    static Map<String, Object> m(Object... kv) {
        var map = new LinkedHashMap<String, Object>();
        for (int i = 0; i < kv.length; i += 2) map.put((String) kv[i], kv[i + 1]);
        return map;
    }

    // ---------------------------------------------------------------- entry point

    public Map<String, Object> dashboard(User me, boolean faculty, String roundId) {
        String role = faculty ? "FACULTY" : "LECTURER".equals(me.getUserType()) ? "LECTURER" : "STUDENT";
        var rounds = jdbc.queryForList("SELECT id, code, name, active, registration_opens_at, registration_closes_at FROM thesis_rounds ORDER BY active DESC, code DESC");
        String chosen = resolveRound(me, role, roundId);
        var result = m("role", role, "now", Instant.now().toString(), "rounds", rounds, "roundId", chosen);
        if (chosen == null) return result;
        List<Group> groups = loadGroups(chosen, role.equals("LECTURER") ? me.getId() : null, role.equals("STUDENT") ? me.getId() : null);
        result.put("notifications", notifications(me.getId()));
        switch (role) {
            case "STUDENT" -> result.putAll(student(me, groups, chosen));
            case "LECTURER" -> result.putAll(lecturer(groups));
            default -> result.putAll(faculty(groups, chosen));
        }
        return result;
    }

    /** The round shown by default to this caller, without loading any dashboard data. */
    public String currentRoundId(User me, boolean faculty) {
        String role = faculty ? "FACULTY" : "LECTURER".equals(me.getUserType()) ? "LECTURER" : "STUDENT";
        return resolveRound(me, role, null);
    }

    private String resolveRound(User me, String role, String requested) {
        if (requested != null && !requested.isBlank()) {
            Integer n = jdbc.queryForObject("SELECT count(*) FROM thesis_rounds WHERE id=?", Integer.class, requested);
            if (n != null && n > 0) return requested;
        }
        String sql = switch (role) {
            case "STUDENT" -> "SELECT m.thesis_round_id FROM members m JOIN thesis_rounds r ON r.id=m.thesis_round_id WHERE m.user_id=? ORDER BY r.active DESC, r.code DESC LIMIT 1";
            case "LECTURER" -> "SELECT t.phase_id FROM theses t JOIN thesis_rounds r ON r.id=t.phase_id WHERE t.lecturer_id=? GROUP BY t.phase_id, r.active ORDER BY r.active DESC, count(*) DESC LIMIT 1";
            default -> "SELECT r.id FROM thesis_rounds r LEFT JOIN theses t ON t.phase_id=r.id WHERE ?::text IS NOT NULL GROUP BY r.id, r.active ORDER BY r.active DESC, count(t.id) DESC LIMIT 1";
        };
        return jdbc.queryForList(sql, String.class, me.getId()).stream().findFirst().orElse(null);
    }

    // ---------------------------------------------------------------- group model

    static class Group {
        String id, title, roundId, lecturerId, lecturerName, processInstanceId, currentKey, taskKey;
        List<Map<String, Object>> members = new ArrayList<>();
        List<Step> steps;
        Instant dueAt, waitingSince, lastActivity;
        int index; // position of the current step, steps.size() when completed
        String status, risk, waitingOn;
        int progress;
        String reason;
        Step current() { return index >= 0 && index < steps.size() ? steps.get(index) : null; }
        boolean completed() { return "COMPLETED".equals(currentKey); }
    }


    private List<Step> stepsFor(Map<String, List<Step>> stepCache, String definitionId) {
        String key = definitionId == null ? "" : definitionId;
        return stepCache.computeIfAbsent(key, k -> {
            String template = jdbc.queryForList("SELECT id FROM workflow_templates WHERE process_definition_id=?", String.class, k)
                    .stream().findFirst().orElse(FALLBACK_TEMPLATE);
            return jdbc.queryForList("SELECT step_key, label, kind, assignee_role FROM workflow_steps WHERE template_id=? ORDER BY sort_order", template)
                    .stream().map(r -> new Step((String) r.get("step_key"), (String) r.get("label"), (String) r.get("kind"), (String) r.get("assignee_role")))
                    .toList();
        });
    }

    List<Group> loadGroups(String roundId, String lecturerId, String studentId) {
        var args = new ArrayList<Object>(List.of(roundId));
        String scope = "";
        if (lecturerId != null) { scope = " AND t.lecturer_id=?"; args.add(lecturerId); }
        if (studentId != null) { scope = " AND EXISTS(SELECT 1 FROM members mm WHERE mm.thesis_id=t.id AND mm.user_id=?)"; args.add(studentId); }
        var rows = jdbc.queryForList("""
                SELECT t.id, t.title, t.current_status, t.process_instance_id, t.lecturer_id, l.full_name AS lecturer_name,
                       t.phase_id AS round_id, r.workflow_definition_id,
                       tk.task_def_key_ AS task_key, tk.due_date_ AS due_at, tk.create_time_ AS waiting_since,
                       (SELECT max(x) FROM (SELECT submitted_at x FROM thesis_submissions WHERE thesis_id=t.id
                          UNION ALL SELECT reviewed_at FROM thesis_feedback WHERE thesis_id=t.id) a) AS last_activity
                FROM theses t JOIN thesis_rounds r ON r.id=t.phase_id
                LEFT JOIN users l ON l.id=t.lecturer_id
                LEFT JOIN act_ru_task tk ON tk.proc_inst_id_=t.process_instance_id
                WHERE t.phase_id=?""" + scope + " ORDER BY t.title", args.toArray());
        var members = jdbc.queryForList("""
                SELECT m.thesis_id, u.id, u.full_name, u.username FROM members m JOIN users u ON u.id=m.user_id
                WHERE m.thesis_round_id=? ORDER BY u.username""", roundId).stream()
                .collect(Collectors.groupingBy(r -> (String) r.get("thesis_id")));
        Instant now = Instant.now();
        var out = new ArrayList<Group>();
        var stepCache = new HashMap<String, List<Step>>();
        for (var r : rows) {
            Group g = new Group();
            g.id = (String) r.get("id"); g.title = (String) r.get("title"); g.roundId = (String) r.get("round_id");
            g.lecturerId = (String) r.get("lecturer_id"); g.lecturerName = (String) r.get("lecturer_name");
            g.processInstanceId = (String) r.get("process_instance_id");
            g.currentKey = (String) r.get("current_status"); g.taskKey = (String) r.get("task_key");
            g.dueAt = instant(r.get("due_at")); g.waitingSince = instant(r.get("waiting_since")); g.lastActivity = instant(r.get("last_activity"));
            g.steps = stepsFor(stepCache, (String) r.get("workflow_definition_id"));
            for (var mem : members.getOrDefault(g.id, List.of()))
                g.members.add(m("id", mem.get("id"), "fullName", mem.get("full_name"), "username", mem.get("username")));
            classify(g, now);
            out.add(g);
        }
        return out;
    }

    static Instant instant(Object v) { return v instanceof Timestamp t ? t.toInstant() : null; }

    private void classify(Group g, Instant now) {
        int n = g.steps.size();
        String key = g.completed() ? null : (g.taskKey != null ? g.taskKey : g.currentKey);
        g.index = g.completed() ? n : indexOf(g.steps, key);
        Step cur = g.current();
        g.progress = g.completed() ? 100 : n == 0 || g.index < 0 ? 0 : Math.min(99, g.index * 100 / n);
        g.waitingOn = g.completed() ? null : cur == null ? "STUDENT" : "STUDENT".equals(cur.role()) ? "STUDENT" : "LECTURER".equals(cur.role()) ? "LECTURER" : "FACULTY";
        g.risk = "NORMAL"; g.reason = null;
        if (g.completed()) { g.status = "COMPLETED"; return; }
        if (g.lecturerId == null) { g.risk = "CRITICAL"; g.reason = "Chưa có giảng viên hướng dẫn"; }
        if (g.dueAt != null && g.dueAt.isBefore(now)) {
            g.risk = "CRITICAL";
            g.reason = "Quá hạn " + Math.max(1, Duration.between(g.dueAt, now).toDays()) + " ngày: " + label(cur);
        } else if (g.dueAt != null && Duration.between(now, g.dueAt).toDays() < URGENT_DAYS && !"LECTURER".equals(g.waitingOn)) {
            if (!"CRITICAL".equals(g.risk)) g.risk = "WARNING";
            g.reason = g.reason != null ? g.reason : "Còn " + daysLeft(g.dueAt, now) + " ngày, chưa hoàn thành: " + label(cur);
        }
        if (!"STUDENT".equals(g.waitingOn) && g.waitingSince != null
                && Duration.between(g.waitingSince, now).toHours() > LECTURER_WAITING_HOURS && "NORMAL".equals(g.risk)) {
            g.risk = "WARNING";
            g.reason = "Chờ " + ("LECTURER".equals(g.waitingOn) ? "giảng viên" : "Khoa") + " xử lý " + Duration.between(g.waitingSince, now).toDays() + " ngày: " + label(cur);
        }
        if ("NORMAL".equals(g.risk) && g.lastActivity != null && Duration.between(g.lastActivity, now).toDays() >= IDLE_DAYS) {
            g.risk = "WARNING"; g.reason = Duration.between(g.lastActivity, now).toDays() + " ngày không có hoạt động";
        }
        boolean overdue = g.dueAt != null && g.dueAt.isBefore(now);
        g.status = overdue ? "OVERDUE" : !"NORMAL".equals(g.risk) ? "AT_RISK"
                : "STUDENT".equals(g.waitingOn) ? (g.index == 0 && g.lastActivity == null ? "NOT_STARTED" : "WAITING_FOR_STUDENT")
                : "WAITING_FOR_LECTURER";
        if ("AT_RISK".equals(g.status) && g.lecturerId == null) g.status = "AT_RISK";
    }

    static int indexOf(List<Step> steps, String key) {
        for (int i = 0; i < steps.size(); i++) if (steps.get(i).key().equals(key)) return i;
        return -1;
    }

    private static String label(Step s) { return s == null ? "-" : s.label(); }
    private static long daysLeft(Instant due, Instant now) { return Math.max(0, Duration.between(now, due).toDays()); }

    private Map<String, Object> groupView(Group g) {
        Step cur = g.current();
        return m("id", g.id, "title", g.title, "lecturerId", g.lecturerId, "lecturerName", g.lecturerName, "members", g.members,
                "stageKey", g.completed() ? "COMPLETED" : g.currentKey, "stageName", g.completed() ? "Hoàn thành" : label(cur),
                "stageIndex", g.completed() ? g.steps.size() : g.index + 1, "stageTotal", g.steps.size(),
                "dueAt", g.dueAt == null ? null : g.dueAt.toString(), "status", g.status, "risk", g.risk, "reason", g.reason,
                "waitingOn", g.waitingOn, "progressPercent", g.progress,
                "lastActivityAt", g.lastActivity == null ? null : g.lastActivity.toString(),
                "pendingForLecturer", "LECTURER".equals(g.waitingOn) ? 1 : 0);
    }

    // ---------------------------------------------------------------- student

    private Map<String, Object> student(User me, List<Group> groups, String roundId) {
        if (groups.isEmpty()) return m("project", null);
        Group g = groups.get(0);
        Instant now = Instant.now();
        var stages = new ArrayList<Map<String, Object>>();
        for (int i = 0; i < g.steps.size(); i++) {
            Step s = g.steps.get(i);
            String st = i < g.index || g.completed() ? "COMPLETED" : i > g.index ? "LOCKED"
                    : "OVERDUE".equals(g.status) ? "OVERDUE" : s.key().startsWith("revise") ? "REVISION_REQUIRED"
                    : "STUDENT".equals(s.role()) ? "IN_PROGRESS" : "SUBMITTED";
            stages.add(m("key", s.key(), "name", s.label(), "sequence", i + 1, "status", st, "role", s.role(),
                    "dueAt", i == g.index && g.dueAt != null ? g.dueAt.toString() : null));
        }
        var deadlines = new ArrayList<Map<String, Object>>();
        if (!g.completed() && g.dueAt != null && g.current() != null)
            deadlines.add(deadline("task", g.current().label(), g.dueAt, now));
        if (!g.completed()) {
            for (var w : jdbc.queryForList("SELECT step_key, closes_at FROM round_step_windows WHERE round_id=? AND closes_at IS NOT NULL ORDER BY closes_at", roundId)) {
                int idx = indexOf(g.steps, (String) w.get("step_key"));
                if (idx < g.index || idx < 0 || !"STUDENT".equals(g.steps.get(idx).role())) continue;
                if (idx == g.index && g.dueAt != null) continue;
                deadlines.add(deadline("w-" + w.get("step_key"), g.steps.get(idx).label(), instant(w.get("closes_at")), now));
            }
        }
        deadlines.sort(Comparator.comparing(d -> (String) d.get("dueAt")));
        var actions = new ArrayList<Map<String, Object>>();
        var feedback = jdbc.queryForList("""
                SELECT f.step_key, f.approved, f.comment, f.reviewed_at FROM thesis_feedback f WHERE f.thesis_id=? ORDER BY f.reviewed_at DESC LIMIT 1""", g.id);
        if (!g.completed() && "STUDENT".equals(g.waitingOn) && g.current() != null) {
            boolean revise = g.current().key().startsWith("revise");
            String sev = g.dueAt != null && g.dueAt.isBefore(now) ? "CRITICAL" : "WARNING".equals(g.risk) ? "WARNING" : "NORMAL";
            actions.add(m("id", "step", "type", revise ? "REVISE_SUBMISSION" : "SUBMIT_DOCUMENT", "title", (revise ? "Chỉnh sửa và nộp lại: " : "Hoàn thành: ") + g.current().label(),
                    "description", revise && !feedback.isEmpty() ? feedback.get(0).get("comment") : null,
                    "dueAt", g.dueAt == null ? null : g.dueAt.toString(), "severity", sev, "actionUrl", "/student/progress"));
        }
        if (!g.completed() && !"STUDENT".equals(g.waitingOn))
            actions.add(m("id", "wait", "type", "RESPOND_MESSAGE", "title", "Đang chờ " + ("LECTURER".equals(g.waitingOn) ? "giảng viên" : "Khoa") + " xử lý: " + label(g.current()),
                    "description", "Bạn chưa cần thực hiện thao tác nào ở bước này.", "dueAt", null, "severity", "NORMAL", "actionUrl", "/student/progress"));
        int unread = jdbc.queryForObject("SELECT count(*) FROM notifications WHERE user_id=? AND read_at IS NULL", Integer.class, me.getId());
        if (unread > 0) actions.add(m("id", "unread", "type", "RESPOND_MESSAGE", "title", "Đọc " + unread + " thông báo mới",
                "description", null, "dueAt", null, "severity", "NORMAL", "actionUrl", "/notifications"));
        actions.sort(Comparator.comparingInt(a -> severityRank((String) a.get("severity"))));

        var subs = jdbc.queryForList("""
                SELECT s.id, s.step_key, s.submitted_at, s.attachment_url,
                  (SELECT f.approved FROM thesis_feedback f WHERE f.thesis_id=s.thesis_id AND f.reviewed_at>=s.submitted_at ORDER BY f.reviewed_at LIMIT 1) AS approved,
                  (SELECT f.comment FROM thesis_feedback f WHERE f.thesis_id=s.thesis_id AND f.reviewed_at>=s.submitted_at ORDER BY f.reviewed_at LIMIT 1) AS comment
                FROM thesis_submissions s WHERE s.thesis_id=? ORDER BY s.submitted_at DESC LIMIT 5""", g.id);
        var recent = new ArrayList<Map<String, Object>>();
        for (var s : subs) {
            int idx = indexOf(g.steps, (String) s.get("step_key"));
            Object approved = s.get("approved");
            recent.add(m("id", s.get("id"), "artifact", idx >= 0 ? g.steps.get(idx).label() : s.get("step_key"),
                    "submittedAt", instant(s.get("submitted_at")).toString(), "hasAttachment", s.get("attachment_url") != null,
                    "status", approved == null ? "PENDING" : (Boolean) approved ? "APPROVED" : "REVISION_REQUIRED", "feedback", s.get("comment")));
        }
        return m("project", groupView(g), "stages", stages, "upcomingDeadlines", deadlines.stream().limit(5).toList(),
                "requiredActions", actions, "recentSubmissions", recent);
    }

    private Map<String, Object> deadline(String id, String title, Instant due, Instant now) {
        String status = due.isBefore(now) ? "OVERDUE" : Duration.between(now, due).toDays() <= WARNING_DAYS ? "DUE_SOON" : "UPCOMING";
        return m("id", id, "title", title, "dueAt", due.toString(), "status", status);
    }

    private static int severityRank(String s) { return "CRITICAL".equals(s) ? 0 : "WARNING".equals(s) ? 1 : 2; }

    private List<Map<String, Object>> notifications(String userId) {
        return jdbc.queryForList("SELECT id, title, body AS preview, link AS \"actionUrl\", priority, category, read_at IS NULL AS unread, created_at AS \"createdAt\" FROM notifications WHERE user_id=? ORDER BY created_at DESC LIMIT 5", userId)
                .stream().map(r -> { var x = new LinkedHashMap<>(r); Instant at = instant(r.get("createdAt")); x.put("createdAt", at == null ? null : at.toString()); return (Map<String, Object>) x; })
                .toList();
    }

    // ---------------------------------------------------------------- lecturer

    private Map<String, Object> lecturer(List<Group> groups) {
        var views = groups.stream().map(this::groupView).toList();
        var queue = new ArrayList<Map<String, Object>>();
        Instant now = Instant.now();
        for (Group g : groups) {
            if (g.completed()) continue;
            Step cur = g.current();
            if ("LECTURER".equals(g.waitingOn)) {
                long hours = g.waitingSince == null ? 0 : Duration.between(g.waitingSince, now).toHours();
                boolean overdue = g.dueAt != null && g.dueAt.isBefore(now);
                queue.add(m("id", g.id + ":review", "groupId", g.id, "kind", "REVIEW", "title", "Chờ bạn xử lý: " + label(cur),
                        "detail", g.title + (hours >= 24 ? " · đã chờ " + hours / 24 + " ngày" : ""),
                        "severity", overdue ? "CRITICAL" : hours > LECTURER_WAITING_HOURS ? "WARNING" : "NORMAL",
                        "primaryLabel", "Xử lý", "primaryUrl", reviewUrl(cur == null ? "" : cur.key()), "canRemind", false));
            } else if (!"NORMAL".equals(g.risk) && g.reason != null) {
                queue.add(m("id", g.id + ":risk", "groupId", g.id, "kind", g.dueAt != null && g.dueAt.isBefore(now) ? "OVERDUE" : "AT_RISK",
                        "title", g.reason, "detail", g.title, "severity", g.risk,
                        "primaryLabel", "Nhắc nhóm", "primaryUrl", null, "canRemind", true));
            }
        }
        queue.sort(Comparator.comparingInt(a -> severityRank((String) a.get("severity"))));
        long soon = groups.stream().filter(g -> "WARNING".equals(g.risk) && g.dueAt != null).count();
        var kpi = m("total", groups.size(), "dueSoon", soon,
                "overdue", groups.stream().filter(g -> "OVERDUE".equals(g.status)).count(),
                "pending", groups.stream().filter(g -> !g.completed() && "LECTURER".equals(g.waitingOn)).count(),
                "completed", groups.stream().filter(Group::completed).count());
        return m("groups", views, "attentionQueue", queue, "kpi", kpi);
    }

    private static String reviewUrl(String key) {
        return switch (key) {
            case "advisorSignature" -> "/lecturer/advising/proposals";
            case "confirmGuidance" -> "/lecturer/advising/guidance";
            default -> "/lecturer/advising/documents";
        };
    }

    // ---------------------------------------------------------------- faculty

    private Map<String, Object> faculty(List<Group> groups, String roundId) {
        Instant now = Instant.now();
        var views = groups.stream().map(this::groupView).toList();
        long total = groups.size();
        var kpi = m("total", total,
                "onTrack", groups.stream().filter(g -> !g.completed() && "NORMAL".equals(g.risk)).count(),
                "atRisk", groups.stream().filter(g -> "WARNING".equals(g.risk)).count(),
                "overdue", groups.stream().filter(g -> "CRITICAL".equals(g.risk)).count(),
                "waitingLecturer", groups.stream().filter(g -> !g.completed() && "LECTURER".equals(g.waitingOn)).count(),
                "completed", groups.stream().filter(Group::completed).count());

        List<Step> steps = groups.isEmpty() ? List.of() : groups.get(0).steps;
        var distribution = new ArrayList<Map<String, Object>>();
        for (Step s : steps) {
            long c = groups.stream().filter(g -> !g.completed() && g.current() != null && g.current().key().equals(s.key())).count();
            distribution.add(m("key", s.key(), "name", s.label(), "count", c));
        }
        distribution.add(m("key", "COMPLETED", "name", "Hoàn thành", "count", groups.stream().filter(Group::completed).count()));

        var deadlines = new ArrayList<Map<String, Object>>();
        for (var w : jdbc.queryForList("SELECT step_key, closes_at FROM round_step_windows WHERE round_id=? AND closes_at IS NOT NULL", roundId)) {
            int idx = indexOf(steps, (String) w.get("step_key"));
            if (idx < 0 || !"STUDENT".equals(steps.get(idx).role())) continue;
            Instant closes = instant(w.get("closes_at"));
            long done = groups.stream().filter(g -> g.completed() || g.index > idx).count();
            long late = closes.isBefore(now) ? total - done : 0;
            deadlines.add(m("stepKey", steps.get(idx).key(), "title", steps.get(idx).label(), "dueAt", closes.toString(),
                    "submittedCount", done, "requiredCount", total, "lateCount", late));
        }
        deadlines.sort(Comparator.comparing(d -> (String) d.get("dueAt")));

        var bottlenecks = new ArrayList<Map<String, Object>>();
        var stale = groups.stream().filter(g -> !g.completed() && !"STUDENT".equals(g.waitingOn) && g.waitingSince != null
                && Duration.between(g.waitingSince, now).toHours() > LECTURER_WAITING_HOURS).toList();
        if (!stale.isEmpty()) bottlenecks.add(m("id", "waiting72", "title", stale.size() + " hồ sơ đang chờ " +
                stale.stream().map(g -> g.waitingOn.equals("LECTURER") ? g.lecturerId : "FACULTY").distinct().count() + " bên xử lý quá 72 giờ",
                "filter", m("waiting", "LECTURER"), "count", stale.size()));
        long noLecturer = groups.stream().filter(g -> g.lecturerId == null && !g.completed()).count();
        if (noLecturer > 0) bottlenecks.add(m("id", "nolecturer", "title", noLecturer + " nhóm chưa có giảng viên hướng dẫn", "filter", m("risk", "CRITICAL"), "count", noLecturer));
        groups.stream().filter(g -> "OVERDUE".equals(g.status) && g.current() != null)
                .collect(Collectors.groupingBy(g -> g.current().key(), Collectors.counting())).entrySet().stream()
                .max(Map.Entry.comparingByValue()).ifPresent(e -> bottlenecks.add(m("id", "stage-" + e.getKey(),
                        "title", e.getValue() + " nhóm trễ hạn tại bước \"" + label(steps.get(indexOf(steps, e.getKey()))) + "\"",
                        "filter", m("stage", e.getKey(), "risk", "CRITICAL"), "count", e.getValue())));

        var lecturers = groups.stream().filter(g -> g.lecturerId != null).collect(Collectors.toMap(g -> g.lecturerId, g -> g.lecturerName, (a, b) -> a, LinkedHashMap::new))
                .entrySet().stream().sorted(Map.Entry.comparingByValue()).map(e -> m("id", e.getKey(), "name", e.getValue())).toList();
        return m("groups", views, "kpi", kpi, "stageDistribution", distribution, "deadlines", deadlines, "bottlenecks", bottlenecks,
                "lecturers", lecturers, "steps", steps.stream().map(s -> m("key", s.key(), "name", s.label())).toList());
    }

    // ---------------------------------------------------------------- reminders

    public Map<String, Object> previewReminder(User me, boolean faculty, ReminderInput in) {
        var recipients = recipients(me, faculty, in);
        String target = target(in);
        return m("recipientCount", recipients.size(), "sample", recipients.stream().limit(5).map(r -> r.get("full_name")).toList(),
                "subject", "STUDENT".equals(target) ? "Nhắc nhở hoàn thành hồ sơ đồ án" : "Nhắc nhở xử lý hồ sơ đồ án",
                "body", "STUDENT".equals(target)
                        ? "Hồ sơ đồ án của nhóm bạn đang đến hạn hoặc đã quá hạn. Vui lòng đăng nhập hệ thống và hoàn thành bước hiện tại sớm nhất."
                        : "Có hồ sơ đồ án đang chờ bạn xử lý. Vui lòng đăng nhập hệ thống để xem và phản hồi.");
    }

    @Transactional
    public Map<String, Object> sendReminder(User me, boolean faculty, ReminderInput in) {
        String subject = in.subject() == null ? "" : in.subject().trim();
        String body = in.body() == null ? "" : in.body().trim();
        if (subject.isEmpty() || body.isEmpty()) throw new IllegalArgumentException("Tiêu đề và nội dung nhắc nhở không được để trống");
        if (subject.length() > 255 || body.length() > 2000) throw new IllegalArgumentException("Nội dung nhắc nhở quá dài");
        var recipients = recipients(me, faculty, in);
        if (recipients.isEmpty()) throw new IllegalArgumentException("Không có người nhận hợp lệ");
        String bucket = DateTimeFormatter.ofPattern("yyyyMMddHH").withZone(ZONE).format(Instant.now());
        int sent = 0;
        for (var r : recipients) {
            // One reminder per recipient and group per hour prevents double submits and spam.
            sent += jdbc.update("""
                    INSERT INTO notifications(id, user_id, title, body, link, priority, category, ref_key)
                    VALUES (?,?,?,?,?,'HIGH','TASK',?) ON CONFLICT (user_id, ref_key) DO NOTHING""",
                    UUID.randomUUID().toString(), r.get("user_id"), subject, body,
                    "STUDENT".equals(target(in)) ? "/student/progress" : "/lecturer/advising/documents",
                    "reminder:" + r.get("thesis_id") + ":" + bucket);
        }
        for (var gid : new LinkedHashSet<>(in.groupIds())) {
            jdbc.queryForList("SELECT process_instance_id FROM theses WHERE id=?", String.class, gid).stream().findFirst()
                    .ifPresent(pi -> audit.record(pi, me, "DASHBOARD_REMINDER", "dashboard",
                            Map.of("target", target(in), "subject", subject, "recipients", recipients.size())));
        }
        return m("sent", sent, "skipped", recipients.size() - sent);
    }

    private String target(ReminderInput in) { return "LECTURER".equals(in.target()) ? "LECTURER" : "STUDENT"; }

    private List<Map<String, Object>> recipients(User me, boolean faculty, ReminderInput in) {
        if (in.groupIds() == null || in.groupIds().isEmpty()) return List.of();
        if (in.groupIds().size() > 500) throw new IllegalArgumentException("Tối đa 500 nhóm mỗi lần nhắc");
        boolean lecturer = "LECTURER".equals(me.getUserType());
        if (!faculty && !(lecturer && "STUDENT".equals(target(in)))) throw new AccessDeniedException("Không có quyền gửi nhắc nhở này");
        String ids = String.join(",", Collections.nCopies(in.groupIds().size(), "?"));
        var args = new ArrayList<Object>(in.groupIds());
        String scope = "";
        if (!faculty) { scope = " AND t.lecturer_id=?"; args.add(me.getId()); }
        String sql = "STUDENT".equals(target(in))
                ? "SELECT m.thesis_id, u.id AS user_id, u.full_name FROM members m JOIN theses t ON t.id=m.thesis_id JOIN users u ON u.id=m.user_id WHERE t.id IN (" + ids + ")" + scope
                : "SELECT t.id AS thesis_id, u.id AS user_id, u.full_name FROM theses t JOIN users u ON u.id=t.lecturer_id WHERE t.id IN (" + ids + ")" + scope;
        var rows = jdbc.queryForList(sql, args.toArray());
        if (!faculty && rows.isEmpty()) throw new AccessDeniedException("Nhóm không thuộc phạm vi hướng dẫn của bạn");
        return rows;
    }
}
