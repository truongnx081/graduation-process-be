package com.example.graduationprocessbe.service;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import java.util.List;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
class WorkflowStepEmailTest {
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final NotificationService service = new NotificationService(jdbc, mock(WorkflowMailService.class),
            mock(ApplicationEventPublisher.class), mock(PlatformTransactionManager.class));
    private NotificationService.Notice notice(String category) {
        return NotificationService.Notice.of("TASK_NEXT", category, "round", "reviewProposal", "event",
                List.of("student"), Map.of(), "/tasks");
    }
    @Test void disabledStepSuppressesEveryAutomaticCategory() {
        when(jdbc.queryForObject(anyString(), eq(Boolean.class), eq("round"), eq("reviewProposal"))).thenReturn(true);
        for (String category : List.of("TASK", "RESULT", "DEADLINE", "DEFENSE"))
            assertFalse(service.stepEmailEnabled(notice(category)));
    }
    @Test void enabledOrMissingStepPreservesEmailBehaviour() {
        when(jdbc.queryForObject(anyString(), eq(Boolean.class), eq("round"), eq("reviewProposal"))).thenReturn(false);
        assertTrue(service.stepEmailEnabled(notice("TASK")));
    }
    @Test void manualCampaignBypassesStepPreference() {
        assertTrue(service.stepEmailEnabled(notice("CAMPAIGN")));
        verifyNoInteractions(jdbc);
    }
}
