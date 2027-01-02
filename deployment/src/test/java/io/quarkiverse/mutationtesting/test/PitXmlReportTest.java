package io.quarkiverse.mutationtesting.test;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.StringReader;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.List;

import javax.xml.parsers.DocumentBuilderFactory;

import jakarta.validation.Constraint;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.xml.sax.InputSource;

import io.quarkiverse.mutationtesting.runtime.ActiveMutant;
import io.quarkiverse.mutationtesting.runtime.Mutant;
import io.quarkiverse.mutationtesting.runtime.MutationReport.Entry;
import io.quarkiverse.mutationtesting.runtime.MutationReport.Status;
import io.quarkiverse.mutationtesting.runtime.PitXmlReport;

class PitXmlReportTest {

    private static final String SERVICE = "com.acme.OrderService";

    private static final String ROLLS_BACK = "com.acme.OrderTest#cancelRollsBack()";

    private static final String REFUNDS = "com.acme.OrderTest#refunds(int, java.lang.String)";

    @Test
    void everyMutantThatCanBeSwitchedIsWrittenAsPitWritesIt() {
        List<Entry> entries = List.of(
                new Entry(new Mutant(SERVICE, "cancel", "()V", "jakarta.transaction.Transactional",
                        ActiveMutant.ON_METHOD), Status.KILLED, ROLLS_BACK),
                new Entry(new Mutant(SERVICE, "refund", "(Ljava/lang/String;)V",
                        "jakarta.validation.constraints.NotBlank", 0), Status.SURVIVED, "com.acme.OrderTest"),
                new Entry(new Mutant(SERVICE, "refund", "(Ljava/lang/String;)V",
                        "jakarta.validation.constraints.Size", 0), Status.UNDECIDED, REFUNDS),
                new Entry(new Mutant(SERVICE, "find", "()V", "jakarta.annotation.security.RolesAllowed",
                        ActiveMutant.ON_METHOD), Status.NO_COVERAGE, ""),
                new Entry(new Mutant(SERVICE, "list", "()V", "io.quarkus.security.Authenticated",
                        ActiveMutant.ON_METHOD), Status.NOT_SWITCHED, "SAME_KIND_ON_CLASS"),
                new Entry(new Mutant(SERVICE, "ping", "()V", "jakarta.transaction.Transactional",
                        ActiveMutant.ON_METHOD), Status.SUPPRESSED, "read-only"));
        List<String> sources = List.of(
                SERVICE + "\tcancel\t()V\tOrderService.java\t21",
                SERVICE + "\trefund\t(Ljava/lang/String;)V\tOrderService.java\t30",
                SERVICE + "\tfind\t()V\tOrderService.java\t35",
                SERVICE + "\tlist\t()V\tOrderService.java\t40");
        List<String> coverage = List.of(
                "com.acme.OrderTest\t" + SERVICE + "#cancel\t" + ROLLS_BACK,
                "com.acme.OrderTest\t" + SERVICE + "#cancel\tcom.acme.OrderTest#cancels()",
                "com.acme.OrderTest\t" + SERVICE + "#refund\t" + REFUNDS);

        assertThat(PitXmlReport.lines(entries, sources, coverage)).containsExactly(
                "<?xml version=\"1.0\" encoding=\"UTF-8\"?>",
                "<mutations>",
                "<mutation detected='true' status='KILLED' numberOfTestsRun='2'><sourceFile>OrderService.java</sourceFile>"
                        + "<mutatedClass>com.acme.OrderService</mutatedClass><mutatedMethod>cancel</mutatedMethod>"
                        + "<methodDescription>()V</methodDescription><lineNumber>21</lineNumber>"
                        + "<mutator>RemoveTransactionAnnotation</mutator><indexes><index>0</index></indexes>"
                        + "<blocks><block>0</block></blocks><killingTest>" + ROLLS_BACK + "</killingTest>"
                        + "<description>removed @Transactional from the method</description></mutation>",
                "<mutation detected='false' status='SURVIVED' numberOfTestsRun='1'><sourceFile>OrderService.java</sourceFile>"
                        + "<mutatedClass>com.acme.OrderService</mutatedClass><mutatedMethod>refund</mutatedMethod>"
                        + "<methodDescription>(Ljava/lang/String;)V</methodDescription><lineNumber>30</lineNumber>"
                        + "<mutator>RemoveValidationAnnotation</mutator><indexes><index>0</index></indexes>"
                        + "<blocks><block>0</block></blocks><killingTest/>"
                        + "<description>removed @NotBlank from parameter 0</description></mutation>",
                "<mutation detected='false' status='NOT_STARTED' numberOfTestsRun='1'><sourceFile>OrderService.java</sourceFile>"
                        + "<mutatedClass>com.acme.OrderService</mutatedClass><mutatedMethod>refund</mutatedMethod>"
                        + "<methodDescription>(Ljava/lang/String;)V</methodDescription><lineNumber>30</lineNumber>"
                        + "<mutator>RemoveValidationAnnotation</mutator><indexes><index>1</index></indexes>"
                        + "<blocks><block>0</block></blocks><killingTest/>"
                        + "<description>removed @Size from parameter 0</description></mutation>",
                "<mutation detected='false' status='NO_COVERAGE' numberOfTestsRun='0'><sourceFile>OrderService.java</sourceFile>"
                        + "<mutatedClass>com.acme.OrderService</mutatedClass><mutatedMethod>find</mutatedMethod>"
                        + "<methodDescription>()V</methodDescription><lineNumber>35</lineNumber>"
                        + "<mutator>RemoveSecurityAnnotation</mutator><indexes><index>0</index></indexes>"
                        + "<blocks><block>0</block></blocks><killingTest/>"
                        + "<description>removed @RolesAllowed from the method</description></mutation>",
                "</mutations>");
    }

    @Test
    void theMutantThatDropsTheRolesHasAMutatorOfItsOwn() {
        List<Entry> entries = List.of(new Entry(new Mutant(SERVICE, "find", "()V", ActiveMutant.ANY_USER_FOR_ROLES,
                ActiveMutant.ON_METHOD), Status.SURVIVED, "com.acme.OrderTest"));

        assertThat(PitXmlReport.lines(entries, List.of(), List.of()).get(2))
                .contains("<mutator>ReplaceRolesAllowedWithAuthenticated</mutator>",
                        "<description>replaced @RolesAllowed with @Authenticated on the method</description>");
    }

    @Test
    void aMutantThatTheLimitOfTheRunLeftOutIsNotStartedAndRanNoTest() {
        List<Entry> entries = List.of(new Entry(new Mutant(SERVICE, "cancel", "()V",
                "jakarta.transaction.Transactional", ActiveMutant.ON_METHOD), Status.NOT_RUN, "com.acme.OrderTest"));
        List<String> coverage = List.of("com.acme.OrderTest\t" + SERVICE + "#cancel\t" + ROLLS_BACK);

        assertThat(PitXmlReport.lines(entries, List.of(), coverage).get(2))
                .startsWith("<mutation detected='false' status='NOT_STARTED' numberOfTestsRun='0'>");
    }

    @Test
    void theTestsOfAClassThatIsNotRepeatedDoNotCountAsRunForAMutant() {
        List<Entry> entries = List.of(new Entry(new Mutant(SERVICE, "cancel", "()V",
                "jakarta.transaction.Transactional", ActiveMutant.ON_METHOD), Status.KILLED, ROLLS_BACK));
        List<String> coverage = List.of(
                "com.acme.OrderTest\t" + SERVICE + "#cancel\t" + ROLLS_BACK,
                "com.acme.SlowOrderTest\t" + SERVICE + "#cancel");

        assertThat(PitXmlReport.lines(entries, List.of(), coverage).get(2))
                .startsWith("<mutation detected='true' status='KILLED' numberOfTestsRun='1'>");
    }

    @Test
    void whatIsNotPlainTextInXmlIsEscaped() {
        List<Entry> entries = List.of(new Entry(new Mutant("com.acme.Order", "<init>", "(Ljava/lang/String;)V",
                "jakarta.validation.constraints.NotBlank", 0), Status.KILLED, "com.acme.OrderTest#rejects('a' & <b>)"));

        assertThat(PitXmlReport.lines(entries, List.of(), List.of()).get(2))
                .contains("<sourceFile>Order.java</sourceFile>", "<lineNumber>1</lineNumber>",
                        "<mutatedMethod>&lt;init&gt;</mutatedMethod>",
                        "<killingTest>com.acme.OrderTest#rejects(&apos;a&apos; &amp; &lt;b&gt;)</killingTest>");
    }

    @Test
    void mergesPitMutationsIntoOneValidMutationsXmlDocument() throws Exception {
        List<String> ownLines = PitXmlReport.lines(List.of(
                new Entry(new Mutant(SERVICE, "cancel", "()V", "jakarta.transaction.Transactional",
                        ActiveMutant.ON_METHOD), Status.KILLED, ROLLS_BACK)),
                List.of(), List.of());
        List<String> pitLines = List.of(
                "<?xml version=\"1.0\" encoding=\"UTF-8\"?>",
                "<mutations partial=\"true\">",
                "<mutation detected='true' status='KILLED' numberOfTestsRun='1'>",
                "    <sourceFile>OrderService.java</sourceFile>",
                "    <mutatedClass>com.acme.OrderService</mutatedClass>",
                "</mutation>",
                "<mutation detected='false' status='SURVIVED' numberOfTestsRun='2'><mutatedMethod>total</mutatedMethod></mutation>",
                "</mutations>");

        List<String> merged = PitXmlReport.merge(ownLines, pitLines);

        assertThat(merged).containsExactly(
                "<?xml version=\"1.0\" encoding=\"UTF-8\"?>",
                "<mutations partial=\"true\">",
                "<mutation detected='true' status='KILLED' numberOfTestsRun='1'>",
                "    <sourceFile>OrderService.java</sourceFile>",
                "    <mutatedClass>com.acme.OrderService</mutatedClass>",
                "</mutation>",
                "<mutation detected='false' status='SURVIVED' numberOfTestsRun='2'><mutatedMethod>total</mutatedMethod></mutation>",
                ownLines.get(2),
                "</mutations>");
        assertThat(DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(new InputSource(new StringReader(String.join("\n", merged))))
                .getElementsByTagName("mutation").getLength()).isEqualTo(3);
    }

    @Test
    void resolvesDirectFileDirectDirectoryLatestTimestampedDirectoryAndMissingPath(@TempDir Path tempDir)
            throws IOException {
        List<String> ownLines = List.of(
                "<?xml version=\"1.0\" encoding=\"UTF-8\"?>",
                "<mutations>",
                "<mutation detected='true' status='KILLED' numberOfTestsRun='1'><mutatedClass>A</mutatedClass></mutation>",
                "</mutations>");

        assertThat(PitXmlReport.merge(ownLines, tempDir.resolve("missing"))).isEqualTo(ownLines);

        Path olderDir = tempDir.resolve("reports/202601010100");
        Path newerDir = tempDir.resolve("reports/202601010200");
        Files.createDirectories(olderDir);
        Files.createDirectories(newerDir);
        Path olderXml = olderDir.resolve("mutations.xml");
        Path newerXml = newerDir.resolve("mutations.xml");
        Files.writeString(olderXml, "<mutations><mutation detected='false' status='SURVIVED'/></mutations>",
                StandardCharsets.UTF_8);
        Files.writeString(newerXml, "<mutations><mutation detected='true' status='KILLED'/></mutations>",
                StandardCharsets.UTF_8);
        Files.setLastModifiedTime(olderXml, FileTime.fromMillis(1_000));
        Files.setLastModifiedTime(newerXml, FileTime.fromMillis(2_000));

        assertThat(PitXmlReport.resolvePitXml(tempDir.resolve("reports"))).isEqualTo(newerXml);
        assertThat(PitXmlReport.resolvePitXml(olderDir)).isEqualTo(olderXml);
        assertThat(PitXmlReport.resolvePitXml(olderXml)).isEqualTo(olderXml);

        assertThat(PitXmlReport.merge(ownLines, tempDir.resolve("reports"))).containsExactly(
                "<?xml version=\"1.0\" encoding=\"UTF-8\"?>",
                "<mutations>",
                "<mutation detected='true' status='KILLED'/>",
                "<mutation detected='true' status='KILLED' numberOfTestsRun='1'><mutatedClass>A</mutatedClass></mutation>",
                "</mutations>");
    }

    @Test
    void writesInterceptorBindingMutantsUnderRemoveInterceptorBinding() {
        List<Entry> entries = List.of(new Entry(new Mutant(SERVICE, "cancel", "()V",
                "io.quarkus.cache.CacheResult", ActiveMutant.ON_METHOD), Status.SURVIVED, "com.acme.OrderTest"));
        List<String> sources = List.of(SERVICE + "\tcancel\t()V\tOrderService.java\t21");

        assertThat(PitXmlReport.lines(entries, sources, List.of()).get(2))
                .contains("<mutator>RemoveInterceptorBinding</mutator>",
                        "<description>removed @CacheResult from the method</description>");
    }

    @Test
    void writesConstraintsOutsideJakartaValidationUnderRemoveValidationAnnotation() {
        String length = "org.hibernate.validator.constraints.Length";
        List<Entry> entries = List.of(
                survived(new Mutant(SERVICE, "note", "(Ljava/lang/String;)V", length, 0)),
                survived(new Mutant(SERVICE, "code", "Ljava/lang/String;", length, ActiveMutant.ON_FIELD)),
                survived(new Mutant(SERVICE, "codes", "()Ljava/util/List;", length + "<0>", ActiveMutant.ON_METHOD)),
                survived(new Mutant(SERVICE, "code", "()Ljava/lang/String;", OrderCode.class.getName(),
                        ActiveMutant.ON_METHOD)),
                survived(new Mutant(SERVICE, "code", "()Ljava/lang/String;", OrderCode.List.class.getName(),
                        ActiveMutant.ON_METHOD)),
                survived(new Mutant(SERVICE, "code", "()Ljava/lang/String;", OrderCodes.class.getName(),
                        ActiveMutant.ON_METHOD)));

        assertThat(PitXmlReport.lines(entries, List.of(), List.of()).subList(2, 8))
                .allSatisfy(line -> assertThat(line).contains("<mutator>RemoveValidationAnnotation</mutator>"));
    }

    @Test
    void writesMethodBodyMutantsUnderReplaceMethodBody() {
        List<Entry> entries = List.of(
                new Entry(new Mutant(SERVICE, "cancel", "()V", "method-body(void)",
                        ActiveMutant.ON_METHOD_BODY), Status.SURVIVED, "com.acme.OrderTest"),
                new Entry(new Mutant(SERVICE, "total", "()I", "method-body(0)",
                        ActiveMutant.ON_METHOD_BODY), Status.KILLED, ROLLS_BACK));
        List<String> sources = List.of(
                SERVICE + "\tcancel\t()V\tOrderService.java\t21",
                SERVICE + "\ttotal\t()I\tOrderService.java\t28");

        List<String> xml = PitXmlReport.lines(entries, sources, List.of());
        assertThat(xml.get(2)).contains("<mutator>ReplaceMethodBody</mutator>",
                "<description>removed body of void method</description>");
        assertThat(xml.get(3)).contains("<mutator>ReplaceMethodBody</mutator>",
                "<description>replaced body of method with 0</description>");
    }

    @Test
    void aMutantThatTimedOutIsDetectedWithoutAKillingTest() {
        List<Entry> entries = List.of(new Entry(new Mutant(SERVICE, "cancel", "()V",
                "jakarta.transaction.Transactional", ActiveMutant.ON_METHOD), Status.TIMED_OUT, ROLLS_BACK));

        assertThat(PitXmlReport.lines(entries, List.of(), List.of()).get(2))
                .contains("detected='true' status='TIMED_OUT'", "<killingTest/>");
    }

    @Test
    void omitsLikelyEquivalentMutantsFromMutationsXml() {
        List<Entry> entries = List.of(
                new Entry(new Mutant(SERVICE, "list", "()Ljava/util/List;", "jakarta.transaction.Transactional",
                        ActiveMutant.ON_METHOD), Status.LIKELY_EQUIVALENT, "no transactional write observed"),
                new Entry(new Mutant(SERVICE, "cancel", "()V", "jakarta.transaction.Transactional",
                        ActiveMutant.ON_METHOD), Status.KILLED, ROLLS_BACK));

        assertThat(PitXmlReport.lines(entries, List.of(), List.of()))
                .hasSize(4)
                .noneMatch(line -> line.contains("list"));
    }

    private static Entry survived(Mutant mutant) {
        return new Entry(mutant, Status.SURVIVED, "com.acme.OrderTest");
    }

    @Constraint(validatedBy = {})
    @Retention(RetentionPolicy.RUNTIME)
    @interface OrderCode {

        @Retention(RetentionPolicy.RUNTIME)
        @interface List {

            OrderCode[] value();
        }
    }

    @Retention(RetentionPolicy.RUNTIME)
    @interface OrderCodes {

        OrderCode[] value();
    }
}
