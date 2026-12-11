package com.example.graduationprocessbe.controller;

import com.example.graduationprocessbe.dto.ApiResponseWrapper;
import com.example.graduationprocessbe.entity.User;
import com.example.graduationprocessbe.service.CurrentUserService;
import com.example.graduationprocessbe.service.DashboardService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

import static com.example.graduationprocessbe.util.ApiResponses.ok;

/** Dashboard data is scoped by the caller's role on the server; the client never chooses the scope. */
@RestController
@RequestMapping("/api/dashboard")
@RequiredArgsConstructor
public class DashboardController {
    private final DashboardService dashboard;
    private final CurrentUserService currentUser;

    @GetMapping
    public ResponseEntity<ApiResponseWrapper<Map<String, Object>>> get(@RequestParam(required = false) String roundId, Authentication auth) {
        return ok(dashboard.dashboard(me(), isFaculty(auth), roundId));
    }

    /** The round the dashboard opens on for this caller; the header progress strip uses the same one. */
    @GetMapping("/current-round")
    public ResponseEntity<ApiResponseWrapper<Map<String, Object>>> currentRound(Authentication auth) {
        String id = dashboard.currentRoundId(me(), isFaculty(auth));
        var result = new java.util.HashMap<String, Object>();
        result.put("roundId", id);
        return ok(result);
    }

    @PostMapping("/reminders/preview")
    public ResponseEntity<ApiResponseWrapper<Map<String, Object>>> preview(@RequestBody DashboardService.ReminderInput in, Authentication auth) {
        return ok(dashboard.previewReminder(me(), isFaculty(auth), in));
    }

    @PostMapping("/reminders/send")
    public ResponseEntity<ApiResponseWrapper<Map<String, Object>>> send(@RequestBody DashboardService.ReminderInput in, Authentication auth) {
        return ok(dashboard.sendReminder(me(), isFaculty(auth), in));
    }

    private User me() {
        return currentUser.getCurrentUser().orElseThrow(() -> new AccessDeniedException("Chưa đăng nhập"));
    }

    private static boolean isFaculty(Authentication auth) {
        return auth.getAuthorities().stream().anyMatch(a ->
                a.getAuthority().equals("ROLE_ADMIN") || a.getAuthority().equals("ROLE_FACULTY_STAFF"));
    }
}
