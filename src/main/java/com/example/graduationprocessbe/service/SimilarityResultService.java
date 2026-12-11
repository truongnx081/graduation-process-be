package com.example.graduationprocessbe.service;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Records a result produced by an external checker; never calculates a similarity score. */
@Service
@RequiredArgsConstructor
public class SimilarityResultService {
    private final ThesisProcessService process;
    private final CurrentUserService currentUser;
    private final JdbcTemplate jdbc;

    public static void validatePercentage(BigDecimal percentage) {
        if (percentage == null || percentage.signum() < 0 || percentage.compareTo(new BigDecimal("100")) > 0
                || percentage.stripTrailingZeros().scale() > 2)
            throw new IllegalArgumentException("Tỷ lệ trùng lặp phải từ 0 đến 100%, tối đa 2 chữ số thập phân");
    }

    public static byte[] readReport(MultipartFile file) throws IOException {
        if (file == null || file.isEmpty() || file.getSize() > 5 * 1024 * 1024)
            throw new IllegalArgumentException("Chọn file PDF kết quả kiểm tra, tối đa 5MB");
        byte[] bytes = file.getBytes();
        if (bytes.length < 5 || !"%PDF-".equals(new String(bytes, 0, 5, StandardCharsets.US_ASCII)))
            throw new IllegalArgumentException("File kết quả phải là PDF");
        return bytes;
    }

    @Transactional(rollbackFor = Exception.class)
    public void saveAndComplete(String taskId, BigDecimal percentage, MultipartFile file) throws IOException {
        validatePercentage(percentage);
        var task = process.getTask(taskId);
        if (!"plagiarismCheck".equals(task.getTaskDefinitionKey())) throw new IllegalArgumentException("Tác vụ không phải bước ghi nhận trùng lặp");
        if (!task.isCanComplete()) throw new AccessDeniedException("Cần nhận tác vụ và có quyền xử lý trước khi lưu");
        byte[] bytes = readReport(file);
        String fileName = Objects.toString(file.getOriginalFilename(), "ket-qua-trung-lap.pdf").replace('\\', '/');
        fileName = fileName.substring(fileName.lastIndexOf('/') + 1);
        if (fileName.length() > 255) throw new IllegalArgumentException("Tên file tối đa 255 ký tự");
        String userId = currentUser.getCurrentUser().orElseThrow(() -> new AccessDeniedException("Cần đăng nhập")).getId();
        jdbc.update("INSERT INTO thesis_similarity_results(id,thesis_id,task_id,percentage,file_name,content,recorded_by) VALUES(?,?,?,?,?,?,?)",
                UUID.randomUUID().toString(), task.getThesisId(), taskId, percentage, fileName, bytes, userId);
        // The published review gateway needs its forward flag. This records completion, not an assessment of the score.
        process.completeTask(taskId, Map.of("approved", true));
    }

    public List<Map<String,Object>> list(String thesisId) {
        process.getThesis(thesisId);
        return jdbc.queryForList("SELECT r.id,r.percentage,r.file_name,r.recorded_at,u.full_name AS recorded_by " +
                "FROM thesis_similarity_results r JOIN users u ON u.id=r.recorded_by WHERE r.thesis_id=? ORDER BY r.recorded_at DESC", thesisId);
    }

    public Map<String,Object> file(String thesisId, String resultId) {
        process.getThesis(thesisId);
        var rows = jdbc.queryForList("SELECT file_name,content FROM thesis_similarity_results WHERE thesis_id=? AND id=?", thesisId, resultId);
        if (rows.isEmpty()) throw new com.example.graduationprocessbe.exception.ResourceNotFoundException("Không tìm thấy kết quả trùng lặp");
        return rows.getFirst();
    }
}
