package io.rcagent;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

/** Package-boundary rules for the feature-first backend layout. */
@AnalyzeClasses(packages = "io.rcagent", importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {
    @ArchTest
    static final ArchRule commonDependsOnNoOtherFeature = noClasses()
            .that().resideInAPackage("io.rcagent.common..")
            .should().dependOnClassesThat().resideInAnyPackage(
                    "io.rcagent",
                    "io.rcagent.agent..",
                    "io.rcagent.alert..",
                    "io.rcagent.alias..",
                    "io.rcagent.attachment..",
                    "io.rcagent.auth..",
                    "io.rcagent.knowledge..",
                    "io.rcagent.outbox..",
                    "io.rcagent.remediation..",
                    "io.rcagent.task..",
                    "io.rcagent.telemetry..");

    @ArchTest
    static final ArchRule signalReadsDoNotDependOnIngestionOrCorrelation = noClasses()
            .that().resideInAnyPackage(
                    "io.rcagent.telemetry.logs..",
                    "io.rcagent.telemetry.metrics..",
                    "io.rcagent.telemetry.traces..",
                    "io.rcagent.telemetry.changes..")
            .should().dependOnClassesThat().resideInAnyPackage(
                    "io.rcagent.telemetry.ingest..",
                    "io.rcagent.telemetry.signals..");

    @ArchTest
    static final ArchRule storageAndReadDoNotDependOnSignalOrIngestionPackages = noClasses()
            .that().resideInAnyPackage(
                    "io.rcagent.telemetry.storage..",
                    "io.rcagent.telemetry.read..")
            .should().dependOnClassesThat().resideInAnyPackage(
                    "io.rcagent.telemetry.logs..",
                    "io.rcagent.telemetry.metrics..",
                    "io.rcagent.telemetry.traces..",
                    "io.rcagent.telemetry.changes..",
                    "io.rcagent.telemetry.ingest..",
                    "io.rcagent.telemetry.signals..");

    @ArchTest
    static final ArchRule ingestionDoesNotDependOnCorrelation = noClasses()
            .that().resideInAPackage("io.rcagent.telemetry.ingest..")
            .should().dependOnClassesThat().resideInAPackage("io.rcagent.telemetry.signals..");

    @ArchTest
    static final ArchRule knowledgeDoesNotDependOnAgent = noClasses()
            .that().resideInAPackage("io.rcagent.knowledge..")
            .should().dependOnClassesThat().resideInAPackage("io.rcagent.agent..");

    @ArchTest
    static final ArchRule taskAndAlertDoNotDependOnDiagnosisFeatures = noClasses()
            .that().resideInAnyPackage("io.rcagent.task..", "io.rcagent.alert..")
            .should().dependOnClassesThat().resideInAnyPackage(
                    "io.rcagent.agent..",
                    "io.rcagent.knowledge..",
                    "io.rcagent.remediation..");

    @ArchTest
    static final ArchRule remediationDoesNotDependOnDiagnosisOrAlert = noClasses()
            .that().resideInAPackage("io.rcagent.remediation..")
            .should().dependOnClassesThat().resideInAnyPackage(
                    "io.rcagent.agent..",
                    "io.rcagent.knowledge..",
                    "io.rcagent.alert..");
}
