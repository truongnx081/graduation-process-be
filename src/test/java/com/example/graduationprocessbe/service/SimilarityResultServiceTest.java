package com.example.graduationprocessbe.service;

import com.example.graduationprocessbe.dto.response.TaskResponse;
import com.example.graduationprocessbe.entity.User;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.access.AccessDeniedException;
import java.math.BigDecimal;
import java.util.Optional;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SimilarityResultServiceTest {
    @Test void acceptsBoundariesAndRejectsInvalidPercentages() {
        for (String value : new String[]{"0", "100", "15.25", "99.990"})
            assertDoesNotThrow(() -> SimilarityResultService.validatePercentage(new BigDecimal(value)));
        for (String value : new String[]{"-0.01", "100.01", "15.251"})
            assertThrows(IllegalArgumentException.class, () -> SimilarityResultService.validatePercentage(new BigDecimal(value)));
        assertThrows(IllegalArgumentException.class, () -> SimilarityResultService.validatePercentage(null));
    }

    @Test void requiresPdfContentNotOnlyFileExtension() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> SimilarityResultService.readReport(new MockMultipartFile("file", "x.pdf", "application/pdf", "not pdf".getBytes())));
        assertThrows(IllegalArgumentException.class, () -> SimilarityResultService.readReport(new MockMultipartFile("file", new byte[0])));
        assertArrayEquals("%PDF-1.7\n".getBytes(), SimilarityResultService.readReport(pdf()));
    }

    @Test void rejectsUnclaimedTaskBeforeWritingResult() {
        var process = mock(ThesisProcessService.class); var jdbc = mock(JdbcTemplate.class);
        var task = new TaskResponse(); task.setTaskDefinitionKey("plagiarismCheck"); task.setCanComplete(false);
        when(process.getTask("task")).thenReturn(task);
        var service = new SimilarityResultService(process, mock(CurrentUserService.class), jdbc);
        assertThrows(AccessDeniedException.class, () -> service.saveAndComplete("task", BigDecimal.TEN, pdf()));
        verifyNoInteractions(jdbc);
        verify(process, never()).completeTask(anyString(), anyMap());
    }

    @Test void recordsExternalScoreBeforeAdvancingWithoutThreshold() throws Exception {
        var process = mock(ThesisProcessService.class); var jdbc = mock(JdbcTemplate.class); var current = mock(CurrentUserService.class);
        var task = new TaskResponse(); task.setTaskDefinitionKey("plagiarismCheck"); task.setThesisId("thesis"); task.setCanComplete(true);
        when(process.getTask("task")).thenReturn(task);
        var user = new User(); user.setId("actor"); when(current.getCurrentUser()).thenReturn(Optional.of(user));
        new SimilarityResultService(process, current, jdbc).saveAndComplete("task", new BigDecimal("100"), pdf());
        var order = inOrder(jdbc, process);
        order.verify(jdbc).update(startsWith("INSERT INTO thesis_similarity_results"), anyString(), eq("thesis"), eq("task"), eq(new BigDecimal("100")), eq("report.pdf"), any(byte[].class), eq("actor"));
        order.verify(process).completeTask("task", java.util.Map.of("approved", true));
    }

    private MockMultipartFile pdf() { return new MockMultipartFile("file", "report.pdf", "application/pdf", "%PDF-1.7\n".getBytes()); }
}
