package com.example.graduationprocessbe.controller;

import com.example.graduationprocessbe.dto.ApiResponseWrapper;
import com.example.graduationprocessbe.entity.User;
import com.example.graduationprocessbe.service.CurrentUserService;
import com.example.graduationprocessbe.service.NotificationCenterService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

import static com.example.graduationprocessbe.util.ApiResponses.ok;

@RestController
@RequestMapping("/api/notifications")
@RequiredArgsConstructor
public class NotificationController {
    private final NotificationCenterService center;
    private final CurrentUserService currentUser;
    private final com.example.graduationprocessbe.service.EmailWordService word;
    private final com.example.graduationprocessbe.service.OverviewEmailService overview;

    @GetMapping("/campaign-templates/overview/{roundId}") @PreAuthorize("hasAuthority('SCHEDULE_CREATE')")
    public ResponseEntity<ApiResponseWrapper<Map<String,Object>>> overview(@PathVariable String roundId) { return ok(overview.prepare(roundId)); }

    @GetMapping("/campaign-templates") @PreAuthorize("hasAuthority('SCHEDULE_CREATE')")
    public ResponseEntity<ApiResponseWrapper<List<Map<String,Object>>>> campaignTemplates() { return ok(center.campaignTemplates()); }

    @PostMapping("/admin/templates/import-word") @PreAuthorize("hasRole('ADMIN') and hasAnyAuthority('VIEW_CAU_HINH_THONG_BAO','VIEW_MAU_THONG_BAO')")
    public ResponseEntity<ApiResponseWrapper<com.example.graduationprocessbe.service.EmailWordService.Imported>> importWord(
            @RequestParam("file") org.springframework.web.multipart.MultipartFile file) throws java.io.IOException {
        return ok(word.read(file));
    }

    @PutMapping("/admin/templates/{code}/word") @PreAuthorize("hasRole('ADMIN') and hasAnyAuthority('VIEW_CAU_HINH_THONG_BAO','VIEW_MAU_THONG_BAO')")
    public ResponseEntity<ApiResponseWrapper<Void>> saveWord(@PathVariable String code, @RequestParam String subject,
            @RequestParam String priority, @RequestParam("file") org.springframework.web.multipart.MultipartFile file) throws java.io.IOException {
        center.saveWord(code, subject, priority, file, me().getId()); return ok(null);
    }

    @GetMapping("/admin/templates/{code}/word") @PreAuthorize("hasAnyAuthority('VIEW_CAU_HINH_THONG_BAO','VIEW_MAU_THONG_BAO')")
    public ResponseEntity<byte[]> downloadWord(@PathVariable String code) throws java.io.IOException {
        return ResponseEntity.ok().contentType(org.springframework.http.MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.wordprocessingml.document"))
                .header(org.springframework.http.HttpHeaders.CONTENT_DISPOSITION, org.springframework.http.ContentDisposition.attachment()
                        .filename("email-template.docx").build().toString()).body(center.downloadWord(code));
    }

    @GetMapping
    public ResponseEntity<ApiResponseWrapper<Map<String,Object>>> inbox(@RequestParam(defaultValue="false") boolean unreadOnly,
                                                                        @RequestParam(defaultValue="0") int page,
                                                                        @RequestParam(defaultValue="20") int size) {
        return ok(center.inbox(me().getId(),unreadOnly,page,size));
    }
    @GetMapping("/unread-count")
    public ResponseEntity<ApiResponseWrapper<Integer>> unreadCount() { return ok(center.unreadCount(me().getId())); }
    @PutMapping("/{id}/read")
    public ResponseEntity<ApiResponseWrapper<Void>> read(@PathVariable String id) { center.markRead(me().getId(),id); return ok(null); }
    @PutMapping("/read-all")
    public ResponseEntity<ApiResponseWrapper<Void>> readAll() { center.markAllRead(me().getId()); return ok(null); }

    @GetMapping("/admin/templates") @PreAuthorize("hasAnyAuthority('VIEW_CAU_HINH_THONG_BAO','VIEW_MAU_THONG_BAO')")
    public ResponseEntity<ApiResponseWrapper<List<Map<String,Object>>>> templates() { return ok(center.templates()); }
    @GetMapping("/admin/variables") @PreAuthorize("hasAnyAuthority('VIEW_CAU_HINH_THONG_BAO','VIEW_MAU_THONG_BAO')")
    public ResponseEntity<ApiResponseWrapper<List<String>>> variables() { return ok(center.variables()); }
    @PutMapping("/admin/templates/{code}") @PreAuthorize("hasAnyAuthority('VIEW_CAU_HINH_THONG_BAO','VIEW_MAU_THONG_BAO')")
    public ResponseEntity<ApiResponseWrapper<Void>> saveTemplate(@PathVariable String code,@RequestBody NotificationCenterService.TemplateInput input) {
        center.saveTemplate(code,input,me().getId()); return ok(null);
    }
    @PostMapping("/admin/templates/{code}/reset") @PreAuthorize("hasAnyAuthority('VIEW_CAU_HINH_THONG_BAO','VIEW_MAU_THONG_BAO')")
    public ResponseEntity<ApiResponseWrapper<Void>> resetTemplate(@PathVariable String code) {
        center.resetTemplate(code,me().getId()); return ok(null);
    }
    @PostMapping("/admin/templates/{code}/test") @PreAuthorize("hasAnyAuthority('VIEW_CAU_HINH_THONG_BAO','VIEW_MAU_THONG_BAO')")
    public ResponseEntity<ApiResponseWrapper<Void>> testTemplate(@PathVariable String code) {
        center.sendTest(code,me().getEmail()); return ok(null);
    }
    @PostMapping("/admin/preview") @PreAuthorize("hasAnyAuthority('VIEW_CAU_HINH_THONG_BAO','VIEW_MAU_THONG_BAO')")
    public ResponseEntity<ApiResponseWrapper<Map<String,String>>> preview(@RequestBody NotificationCenterService.PreviewInput input) {
        return ok(center.preview(input));
    }
    @GetMapping("/admin/deliveries") @PreAuthorize("hasAuthority('VIEW_CAU_HINH_THONG_BAO')")
    public ResponseEntity<ApiResponseWrapper<List<Map<String,Object>>>> deliveries(@RequestParam(required=false) String status,
                                                                                   @RequestParam(required=false) String q,
                                                                                   @RequestParam(required=false) String roundId) {
        return ok(center.deliveries(status,q,roundId));
    }
    @GetMapping("/admin/deliveries/stats") @PreAuthorize("hasAuthority('VIEW_CAU_HINH_THONG_BAO')")
    public ResponseEntity<ApiResponseWrapper<Map<String,Object>>> deliveryStats() { return ok(center.deliveryStats()); }
    @PostMapping("/admin/deliveries/{id}/retry") @PreAuthorize("hasAuthority('VIEW_CAU_HINH_THONG_BAO')")
    public ResponseEntity<ApiResponseWrapper<Void>> retry(@PathVariable String id) { center.retry(id); return ok(null); }

    private User me() {
        return currentUser.getCurrentUser().orElseThrow(() -> new AccessDeniedException("Chưa đăng nhập"));
    }
}
