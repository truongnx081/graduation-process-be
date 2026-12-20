package com.example.graduationprocessbe.integration;

import com.example.graduationprocessbe.service.CoreWorkflowService;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.TaskService;
import org.flowable.engine.runtime.ProcessInstance;
import org.flowable.task.api.Task;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Real Spring context + real Flowable engine test, run against an isolated
 * database (graduation_process_integration_test, a schema-only copy of the
 * dev database). Unlike the Mockito-based unit tests, this starts the actual
 * ProcessEngine, deploys a real BPMN definition and drives it through
 * RuntimeService/TaskService, so it also catches raw-SQL/schema mistakes
 * (e.g. an unqualified act_* table reference) that mocks cannot detect.
 *
 * Opt-in only: requires -Dspring.profiles.active=integration-test (see
 * src/test/resources/application-integration-test.properties) and a running
 * local Postgres with the isolated database restored from a schema-only dump
 * of the dev database. Not part of the default `mvn test` run.
 */
@SpringBootTest
@ActiveProfiles("integration-test")
class WorkflowEngineIntegrationTest {

    @Autowired
    private CoreWorkflowService workflowService;
    @Autowired
    private RuntimeService runtimeService;
    @Autowired
    private TaskService taskService;
    @Autowired
    private RepositoryService repositoryService;
    @Autowired
    private JdbcTemplate jdbc;

    private String templateId;
    private String deploymentId;
    private String processInstanceId;

    @AfterEach
    void cleanUp() {
        if (processInstanceId != null) {
            runtimeService.createProcessInstanceQuery().processInstanceId(processInstanceId).list()
                    .forEach(p -> runtimeService.deleteProcessInstance(processInstanceId, "test cleanup"));
        }
        if (deploymentId != null) repositoryService.deleteDeployment(deploymentId, true);
        if (templateId != null) {
            jdbc.update("DELETE FROM workflow_steps WHERE template_id=?", templateId);
            jdbc.update("DELETE FROM workflow_templates WHERE id=?", templateId);
        }
    }

    @Test
    void publishesAndRunsATwoStepWorkflowOnTheRealFlowableEngine() {
        templateId = workflowService.createDraft("IT-" + UUID.randomUUID(), null);
        workflowService.replaceSteps(templateId, List.of(
                new CoreWorkflowService.StepInput("submitProposal", "Nộp đề cương", "SUBMIT", "STUDENT",
                        null, null, null, true, null, null),
                new CoreWorkflowService.StepInput("facultyReview", "Khoa duyệt", "REVIEW", "FACULTY_STAFF",
                        null, null, "submitProposal", true, null, null)
        ));

        String definitionId = workflowService.publish(templateId);
        deploymentId = repositoryService.createProcessDefinitionQuery()
                .processDefinitionId(definitionId).singleResult().getDeploymentId();
        assertThat(definitionId).isNotBlank();

        ProcessInstance instance = runtimeService.startProcessInstanceById(definitionId,
                "it-" + UUID.randomUUID(), Map.of("studentId", "it-student-1"));
        processInstanceId = instance.getId();

        Task first = taskService.createTaskQuery().processInstanceId(processInstanceId).singleResult();
        assertThat(first).isNotNull();
        assertThat(first.getTaskDefinitionKey()).isEqualTo("submitProposal");

        taskService.complete(first.getId(), Map.of("approved", true));

        Task second = taskService.createTaskQuery().processInstanceId(processInstanceId).singleResult();
        assertThat(second).isNotNull();
        assertThat(second.getTaskDefinitionKey()).isEqualTo("facultyReview");

        taskService.complete(second.getId(), Map.of("approved", true));

        assertThat(runtimeService.createProcessInstanceQuery().processInstanceId(processInstanceId).count())
                .isZero();

        Long historyCount = jdbc.queryForObject(
                "SELECT count(*) FROM act_hi_procinst WHERE proc_inst_id_=?",
                Long.class, processInstanceId);
        assertThat(historyCount).isEqualTo(1L);
        processInstanceId = null;
    }
}
