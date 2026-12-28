package com.upgradeguard.validation.service;

import com.upgradeguard.validation.dto.ValidationResultStatus;
import com.upgradeguard.validation.dto.ValidationStage;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ValidationResultClassifierTest {

    private final ValidationResultClassifier classifier = new ValidationResultClassifier();

    @Test
    void shouldClassifyAllValidationOutcomesExplicitly() {
        assertEquals(ValidationResultStatus.PASSED,
                classifier.classify(new ContainerCommandExecutor.ExecutionOutcome(0, "BUILD SUCCESS", 10, false, false, false, null), List.of()).status());

        ValidationResultClassifier.Classification compile = classifier.classify(
                new ContainerCommandExecutor.ExecutionOutcome(1, "[ERROR] COMPILATION ERROR\n[ERROR] cannot find symbol", 10, false, false, false, null),
                List.of(ValidationStage.COMPILE)
        );
        assertEquals(ValidationResultStatus.COMPILATION_FAILED, compile.status());
        assertEquals(ValidationStage.COMPILE, compile.failedStage());

        ValidationResultClassifier.Classification testFail = classifier.classify(
                new ContainerCommandExecutor.ExecutionOutcome(1, "[ERROR] There are test failures.\n[ERROR] maven-surefire-plugin", 10, false, false, false, null),
                List.of(ValidationStage.TEST)
        );
        assertEquals(ValidationResultStatus.TEST_FAILED, testFail.status());
        assertEquals(ValidationStage.TEST, testFail.failedStage());

        ValidationResultClassifier.Classification depFail = classifier.classify(
                new ContainerCommandExecutor.ExecutionOutcome(1, "[ERROR] Could not resolve dependencies for project", 10, false, false, false, null),
                List.of(ValidationStage.DEPENDENCY_RESOLUTION)
        );
        assertEquals(ValidationResultStatus.DEPENDENCY_RESOLUTION_FAILED, depFail.status());
        assertEquals(ValidationStage.DEPENDENCY_RESOLUTION, depFail.failedStage());

        assertEquals(ValidationResultStatus.TIMED_OUT,
                classifier.classify(new ContainerCommandExecutor.ExecutionOutcome(null, "", 300000, true, false, false, "timed out"), List.of()).status());

        assertEquals(ValidationResultStatus.CANCELLED,
                classifier.classify(new ContainerCommandExecutor.ExecutionOutcome(null, "", 500, false, true, false, "cancelled"), List.of()).status());

        assertEquals(ValidationResultStatus.INFRASTRUCTURE_FAILED,
                classifier.classify(new ContainerCommandExecutor.ExecutionOutcome(null, "", 50, false, false, true, "docker missing"), List.of()).status());

        assertEquals(ValidationResultStatus.INFRASTRUCTURE_FAILED,
                classifier.classify(new ContainerCommandExecutor.ExecutionOutcome(125, "docker: Error response from daemon: pull access denied", 50, false, false, false, null), List.of()).status());
    }
}
