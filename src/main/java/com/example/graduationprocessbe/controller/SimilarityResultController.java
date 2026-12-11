package com.example.graduationprocessbe.controller;

import com.example.graduationprocessbe.dto.ApiResponseWrapper;
import com.example.graduationprocessbe.service.SimilarityResultService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.*;
import static com.example.graduationprocessbe.util.ApiResponses.ok;

@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class SimilarityResultController {
    private final SimilarityResultService service;

    @PostMapping("/tasks/{taskId}/similarity-result")
    public ResponseEntity<ApiResponseWrapper<Void>> save(@PathVariable String taskId,
            @RequestParam BigDecimal percentage, @RequestParam("file") MultipartFile file) throws IOException {
        service.saveAndComplete(taskId, percentage, file);
        return ok(null);
    }

    @GetMapping("/theses/{id}/similarity-results")
    public ResponseEntity<ApiResponseWrapper<List<Map<String,Object>>>> list(@PathVariable String id) { return ok(service.list(id)); }

    @GetMapping("/theses/{id}/similarity-results/{resultId}/file")
    public ResponseEntity<byte[]> file(@PathVariable String id, @PathVariable String resultId) {
        var file = service.file(id, resultId);
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename((String)file.get("file_name"), StandardCharsets.UTF_8).build().toString())
                .body((byte[])file.get("content"));
    }
}
