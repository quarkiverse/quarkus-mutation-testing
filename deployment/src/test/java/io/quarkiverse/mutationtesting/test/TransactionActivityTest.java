package io.quarkiverse.mutationtesting.test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import jakarta.inject.Inject;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;

import io.quarkiverse.mutationtesting.runtime.ActiveMutant;
import io.quarkiverse.mutationtesting.runtime.MutantCoverage;
import io.quarkus.test.QuarkusExtensionTest;

public class TransactionActivityTest {

    @RegisterExtension
    static final QuarkusExtensionTest unitTest = new QuarkusExtensionTest()
            .withApplicationRoot(jar -> jar.addClass(TransactionActivityBean.class));

    @Inject
    TransactionActivityBean bean;

    @AfterEach
    void reset() {
        System.clearProperty(ActiveMutant.PROPERTY);
        System.clearProperty(MutantCoverage.TX_ACTIVITY_FILE_PROPERTY);
    }

    @Test
    void recordsTransactionWorkOnlyWhenTransactionEnlistsMarksRollbackOrThrows(@TempDir Path tempDir)
            throws Exception {
        Path activity = tempDir.resolve("transaction-activity.tsv");
        System.setProperty(MutantCoverage.TX_ACTIVITY_FILE_PROPERTY, activity.toString());

        assertThat(bean.readOnly()).isEqualTo("ok");
        bean.enlistResource();
        bean.markRollback();
        assertThatThrownBy(() -> bean.failWithException()).isInstanceOf(IllegalStateException.class);

        String beanName = TransactionActivityBean.class.getName();
        List<String> activityLines = Files.readAllLines(activity, StandardCharsets.UTF_8);
        Set<String> observedTargets = MutantCoverage.transactionObservedTargets(activityLines);
        assertThat(observedTargets).contains(
                beanName + "#readOnly",
                beanName + "#enlistResource",
                beanName + "#markRollback",
                beanName + "#failWithException");
        Set<String> workTargets = MutantCoverage.transactionWorkTargets(activityLines);
        assertThat(workTargets).contains(
                beanName + "#enlistResource",
                beanName + "#markRollback",
                beanName + "#failWithException");
        assertThat(workTargets).doesNotContain(beanName + "#readOnly");
    }
}
