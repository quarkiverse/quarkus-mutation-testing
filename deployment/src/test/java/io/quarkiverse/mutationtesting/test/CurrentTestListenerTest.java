package io.quarkiverse.mutationtesting.test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.platform.engine.discovery.DiscoverySelectors.selectClass;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.platform.launcher.LauncherDiscoveryRequest;
import org.junit.platform.launcher.core.LauncherConfig;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;

import io.quarkiverse.mutationtesting.runtime.ActiveMutant;
import io.quarkiverse.mutationtesting.runtime.Mutant;
import io.quarkiverse.mutationtesting.runtime.MutantCoverage;
import io.quarkiverse.mutationtesting.runtime.MutantInvocations;
import io.quarkiverse.mutationtesting.runtime.MutationReport;
import io.quarkiverse.mutationtesting.runtime.MutationReport.Entry;
import io.quarkiverse.mutationtesting.runtime.MutationReport.Status;
import io.quarkiverse.mutationtesting.runtime.PitXmlReport;

public class CurrentTestListenerTest {

    static String seenByTheTest;

    @AfterEach
    void clearProperties() {
        System.clearProperty(MutantInvocations.REPORT_PROPERTY);
        System.clearProperty(MutantInvocations.PIT_XML_PROPERTY);
        System.clearProperty(MutantInvocations.REPORT_FORMATS_PROPERTY);
    }

    @Test
    public void runningTestClassIsKnownWhileOneOfItsTestsRuns() {
        LauncherDiscoveryRequest request = LauncherDiscoveryRequestBuilder.request()
                .selectors(selectClass(InheritingCase.class)).build();

        LauncherConfig withoutSessionListeners = LauncherConfig.builder()
                .enableLauncherSessionListenerAutoRegistration(false).build();

        LauncherFactory.create(withoutSessionListeners).execute(request);

        assertThat(seenByTheTest).isEqualTo(InheritingCase.class.getName());
        assertThat(System.getProperty(MutantCoverage.CURRENT_TEST_PROPERTY)).isNull();
    }

    @Test
    public void testPlanFinishedMergesConfiguredPitMutationsXml(@TempDir Path tempDir) throws IOException {
        Path report = tempDir.resolve("mutation-testing/mutations.tsv");
        MutationReport.write(report, List.of(new Entry(
                new Mutant("com.acme.OrderService", "save", "()V", "jakarta.transaction.Transactional",
                        ActiveMutant.ON_METHOD),
                Status.KILLED, "com.acme.OrderTest#saves()")));
        Path pitReports = tempDir.resolve("pit-reports/202601010200");
        Files.createDirectories(pitReports);
        Files.writeString(pitReports.resolve(PitXmlReport.FILE),
                "<mutations>\n<mutation detected='false' status='SURVIVED'><mutatedClass>com.acme.Helper</mutatedClass></mutation>\n</mutations>",
                StandardCharsets.UTF_8);

        System.setProperty(MutantInvocations.REPORT_PROPERTY, report.toString());
        System.setProperty(MutantInvocations.PIT_XML_PROPERTY, tempDir.resolve("pit-reports").toString());

        LauncherDiscoveryRequest request = LauncherDiscoveryRequestBuilder.request()
                .selectors(selectClass(BaseCase.class)).build();
        LauncherConfig withoutSessionListeners = LauncherConfig.builder()
                .enableLauncherSessionListenerAutoRegistration(false).build();
        LauncherFactory.create(withoutSessionListeners).execute(request);

        List<String> written = Files.readAllLines(report.resolveSibling(PitXmlReport.FILE), StandardCharsets.UTF_8);
        assertThat(written).containsExactly(
                "<?xml version=\"1.0\" encoding=\"UTF-8\"?>",
                "<mutations>",
                "<mutation detected='false' status='SURVIVED'><mutatedClass>com.acme.Helper</mutatedClass></mutation>",
                "<mutation detected='true' status='KILLED' numberOfTestsRun='0'><sourceFile>OrderService.java</sourceFile>"
                        + "<mutatedClass>com.acme.OrderService</mutatedClass><mutatedMethod>save</mutatedMethod>"
                        + "<methodDescription>()V</methodDescription><lineNumber>1</lineNumber>"
                        + "<mutator>RemoveTransactionAnnotation</mutator><indexes><index>0</index></indexes>"
                        + "<blocks><block>0</block></blocks><killingTest>com.acme.OrderTest#saves()</killingTest>"
                        + "<description>removed @Transactional from the method</description></mutation>",
                "</mutations>");
        assertThat(System.getProperty(MutantInvocations.PIT_XML_PROPERTY)).isNull();
    }

    @Test
    public void testPlanFinishedRespectsConfiguredReportFormats(@TempDir Path tempDir) throws IOException {
        Path report = tempDir.resolve("mutation-testing/mutations.tsv");
        MutationReport.write(report, List.of(new Entry(
                new Mutant("com.acme.OrderService", "save", "()V", "jakarta.transaction.Transactional",
                        ActiveMutant.ON_METHOD),
                Status.KILLED, "com.acme.OrderTest#saves()")));

        System.setProperty(MutantInvocations.REPORT_PROPERTY, report.toString());
        System.setProperty(MutantInvocations.REPORT_FORMATS_PROPERTY, "console");

        PrintStream previousOut = System.out;
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        try {
            System.setOut(new PrintStream(captured, true, StandardCharsets.UTF_8));
            LauncherFactory.create(LauncherConfig.builder()
                    .enableLauncherSessionListenerAutoRegistration(false).build())
                    .execute(LauncherDiscoveryRequestBuilder.request().selectors(selectClass(BaseCase.class)).build());
        } finally {
            System.setOut(previousOut);
        }

        assertThat(captured.toString(StandardCharsets.UTF_8)).contains("Mutation testing: 1 mutants, 1 killed");
        assertThat(report.resolveSibling(PitXmlReport.FILE)).doesNotExist();

        System.setProperty(MutantInvocations.REPORT_PROPERTY, report.toString());
        System.setProperty(MutantInvocations.REPORT_FORMATS_PROPERTY, "xml");
        ByteArrayOutputStream xmlOnlyOut = new ByteArrayOutputStream();
        try {
            System.setOut(new PrintStream(xmlOnlyOut, true, StandardCharsets.UTF_8));
            LauncherFactory.create(LauncherConfig.builder()
                    .enableLauncherSessionListenerAutoRegistration(false).build())
                    .execute(LauncherDiscoveryRequestBuilder.request().selectors(selectClass(BaseCase.class)).build());
        } finally {
            System.setOut(previousOut);
        }

        assertThat(xmlOnlyOut.toString(StandardCharsets.UTF_8)).doesNotContain("Mutation testing:");
        assertThat(report.resolveSibling(PitXmlReport.FILE)).exists();
    }

    static class BaseCase {

        @Test
        void remember() {
            seenByTheTest = System.getProperty(MutantCoverage.CURRENT_TEST_PROPERTY);
        }
    }

    static class InheritingCase extends BaseCase {
    }
}
