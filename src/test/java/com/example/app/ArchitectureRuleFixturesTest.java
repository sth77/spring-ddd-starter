package com.example.app;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.lang.EvaluationResult;
import java.util.List;
import lombok.val;
import org.junit.jupiter.api.Test;

/**
 * Proves that the rules of {@link ArchitectureTests} report what they are meant to, against the fixtures in the
 * {@code archfixtures} test packages, which break and keep each rule on purpose.
 */
class ArchitectureRuleFixturesTest {

    @Test
    void appAndWebPackagesDeclareTheirRing_whenAppAndWebPackagesAreUnmarked_reportsOnlyThosePackages() {
        // arrange
        val rootPackage = "archfixtures.appandwebpackagesdeclaretheirring";
        val classes = new ClassFileImporter().importPackages(rootPackage);
        val rule = ArchitectureTests.appAndWebPackagesDeclareTheirRing(rootPackage);

        // act
        val result = rule.evaluate(classes);

        // assert
        assertThat(details(result)).containsExactlyInAnyOrder(
                "Package <archfixtures.appandwebpackagesdeclaretheirring.unmarked.app>"
                        + " is not annotated with @ApplicationRing",
                "Package <archfixtures.appandwebpackagesdeclaretheirring.unmarked.web>"
                        + " is not annotated with @InfrastructureRing");
    }

    @Test
    void appAndWebPackagesDeclareTheirRing_whenTheRootItselfIsNamedApp_doesNotReportTheRoot() {
        // arrange
        val rootPackage = "archfixtures.appandwebpackagesdeclaretheirring.unmarked.app";
        val classes = new ClassFileImporter().importPackages(rootPackage);
        val rule = ArchitectureTests.appAndWebPackagesDeclareTheirRing(rootPackage);

        // act
        val result = rule.evaluate(classes);

        // assert
        assertThat(result.hasViolation()).isFalse();
    }

    @Test
    void ringRuleField_whenComparedWithFactory_coversTheApplicationRoot() {
        // arrange
        val expected = ArchitectureTests.appAndWebPackagesDeclareTheirRing(SampleApplication.class.getPackageName());

        // act
        val description = ArchitectureTests.appAndWebPackagesDeclareTheirRing.getDescription();

        // assert
        assertThat(description).isEqualTo(expected.getDescription());
    }

    @Test
    void retriesUseRetriable_whenSpringResilienceAnnotationsAreUsed_reportsEach() {
        // arrange
        val classes = fixtures("archfixtures.retriesuseretriable");

        // act
        val result = ArchitectureTests.retriesUseRetriable.evaluate(classes);

        // assert
        assertThat(details(result))
                .anyMatch(v -> v.contains("archfixtures.retriesuseretriable.SpringRetried.save()"))
                .anyMatch(v -> v.contains("archfixtures.retriesuseretriable.SpringRetriedClass"))
                .anyMatch(v -> v.contains("archfixtures.retriesuseretriable.ConcurrencyLimited.save()"));
    }

    @Test
    void applicationServicesAreProxyable_whenComponentsOrTheirMethodsAreFinal_reportsOnlyThoseInTheApplicationRing() {
        // arrange
        val classes = fixtures("archfixtures.applicationservicesareproxyable");

        // act
        val result = ArchitectureTests.applicationServicesAreProxyable.evaluate(classes);

        // assert
        assertThat(details(result))
                .hasSize(6)
                .anyMatch(v -> v.contains("archfixtures.applicationservicesareproxyable.app.FinalService>"))
                .anyMatch(v -> v.contains("archfixtures.applicationservicesareproxyable.app.RecordComponent>"))
                .anyMatch(v -> v.contains("archfixtures.applicationservicesareproxyable.app.sub.FinalSubService>"))
                .anyMatch(v -> v.contains("archfixtures.applicationservicesareproxyable.app.FinalInheritingService>"))
                .anyMatch(v -> v.contains("app.FinalMethodService> has the final method")
                        && v.contains("app.FinalMethodService.save()"))
                .anyMatch(v -> v.contains("app.FinalMethodInheritingService> has the final method")
                        && v.contains("app.FinalMethodBase.save()"));
    }

    @Test
    void transactionalEventListenersLeaveTheCompletedTransaction_whenListenersJoinIt_reportsOnlyThose() {
        // arrange
        val classes = fixtures("archfixtures.transactionaleventlisteners");

        // act
        val result = ArchitectureTests.transactionalEventListenersLeaveTheCompletedTransaction.evaluate(classes);

        // assert
        assertThat(details(result))
                .hasSize(3)
                .anyMatch(v -> v.contains("app.JoiningListeners.byDefault("))
                .anyMatch(v -> v.contains("app.JoiningListeners.required("))
                .anyMatch(v -> v.contains("app.JoiningListeners.afterRollback("));
    }

    private static JavaClasses fixtures(String packageName) {
        return new ClassFileImporter().importPackages(packageName);
    }

    private static List<String> details(EvaluationResult result) {
        return result.getFailureReport().getDetails();
    }
}
