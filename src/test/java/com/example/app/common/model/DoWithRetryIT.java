package com.example.app.common.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.example.app.ConcurrentAggregateWrites;
import com.example.app.person.People;
import com.example.app.person.Person;
import com.example.app.person.PersonCommand.CreatePerson;
import com.example.app.person.PersonCommand.UpdatePersonName;
import com.example.app.sample.Sample;
import com.example.app.sample.Sample.SampleId;
import com.example.app.sample.SampleCommand.CreateSample;
import com.example.app.sample.SampleCommand.UpdateOwnerName;
import com.example.app.sample.SampleCommand.UpdateSample;
import com.example.app.sample.Samples;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import lombok.val;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.request.RequestContextHolder;

/**
 * The {@code doWith} method of a repository is a unit of work: called without a transaction, it begins one and
 * retries a version conflict on a freshly read aggregate; called inside a caller's transaction, it joins it and
 * leaves the retry to the call that began it.
 */
@SpringBootTest
@ExtendWith(OutputCaptureExtension.class)
@Import(ConcurrentAggregateWrites.Config.class)
class DoWithRetryIT {

    @Autowired
    PlatformTransactionManager transactionManager;

    @Autowired
    People people;

    @Autowired
    Samples samples;

    @AfterEach
    void tearDown() {
        ConcurrentAggregateWrites.disarm();
    }

    @Test
    void doWith_whenCalledWithoutTransactionAndAConcurrentChangeCommits_retriesAndKeepsBothChanges() {
        // arrange
        val sampleId = newSample();
        val loads = changeOwnerNameConcurrently(sampleId);

        // act
        samples.doWith(sampleId, sample -> sample.update(UpdateSample.builder()
                .name(I18nText.en("Updated"))
                .description("Updated description")
                .build()));

        // assert
        assertThat(loads.get()).isEqualTo(2);
        val stored = inTransaction(() -> samples.getRequired(sampleId));
        assertThat(stored.getOwnerName()).isEqualTo("Renamed meanwhile 1");
        assertThat(stored.getDescription()).isEqualTo("Updated description");
    }

    @Test
    void doWith_whenCalledInsideATransaction_joinsItAndDoesNotRetry() {
        // arrange
        val sampleId = newSample();
        val loads = changeOwnerNameConcurrently(sampleId);

        // act
        val thrown = catchThrowable(() -> inTransaction(() -> samples.doWith(sampleId,
                sample -> sample.update(UpdateSample.builder()
                        .name(I18nText.en("Stale"))
                        .description("Stale description")
                        .build()))));

        // assert
        assertThat(thrown).isInstanceOf(ObjectOptimisticLockingFailureException.class);
        assertThat(loads.get()).isEqualTo(1);
        val stored = inTransaction(() -> samples.getRequired(sampleId));
        assertThat(stored.getOwnerName()).isEqualTo("Renamed meanwhile 1");
        assertThat(stored.getDescription()).isEqualTo("Original description");
    }

    /** {@code People} declares its own {@code doWith} instead of extending {@code AggregateRepository}. */
    @Test
    void doWith_whenAHandWrittenRepositoryMeetsAConcurrentChange_retries() {
        // arrange
        val personId = newPerson().getId();
        val other = requiresNew();
        val loads = ConcurrentAggregateWrites.arm(Person.class, personId, 1, load -> other.executeWithoutResult(
                status -> people.save(people.getRequired(personId)
                        .updateName(new UpdatePersonName("Renamed meanwhile " + UUID.randomUUID())))));
        val name = "Renamed by doWith " + UUID.randomUUID();

        // act
        people.doWith(personId, person -> person.updateName(new UpdatePersonName(name)));

        // assert
        assertThat(loads.get()).isEqualTo(2);
        assertThat(inTransaction(() -> people.getRequired(personId)).getName()).isEqualTo(name);
    }

    @Test
    void doWith_whenEveryAttemptConflictsWithoutAWebRequest_logsTheGiveUpWithTheRepositoryName(CapturedOutput output) {
        // arrange
        val sampleId = newSample();
        val other = requiresNew();
        ConcurrentAggregateWrites.arm(Sample.class, sampleId, Integer.MAX_VALUE, load -> other.executeWithoutResult(
                status -> {
                    val sample = samples.getRequired(sampleId);
                    sample.updateOwnerName(UpdateOwnerName.of("Renamed meanwhile " + load));
                    samples.save(sample);
                }));
        RequestContextHolder.resetRequestAttributes(); // the Spring test support binds a mock request to the thread

        // act
        val thrown = catchThrowable(() -> samples.doWith(sampleId, sample -> sample.update(UpdateSample.builder()
                .name(I18nText.en("Never"))
                .description("Never stored")
                .build())));

        // assert
        assertThat(thrown).isInstanceOf(ObjectOptimisticLockingFailureException.class);
        assertThat(output.getOut()).containsPattern("ERROR .*Gave up Samples\\.doWith after 3 retries");
    }

    /** On the first read-write load of the sample, another transaction renames its owner name. */
    private AtomicInteger changeOwnerNameConcurrently(SampleId sampleId) {
        val other = requiresNew();
        return ConcurrentAggregateWrites.arm(Sample.class, sampleId, 1, load -> other.executeWithoutResult(status -> {
            val sample = samples.getRequired(sampleId);
            sample.updateOwnerName(UpdateOwnerName.of("Renamed meanwhile " + load));
            samples.save(sample);
        }));
    }

    private TransactionTemplate requiresNew() {
        val template = new TransactionTemplate(transactionManager);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return template;
    }

    private Person newPerson() {
        return inTransaction(() -> people.save(Person.create(CreatePerson.builder()
                .name("DoWith " + UUID.randomUUID())
                .build())));
    }

    private SampleId newSample() {
        val owner = newPerson();
        return inTransaction(() -> samples.save(Sample.create(CreateSample.builder()
                .name(I18nText.en("Original"))
                .description("Original description")
                .owner(owner)
                .build())))
                .getId();
    }

    private <T> T inTransaction(Supplier<T> work) {
        val result = new TransactionTemplate(transactionManager).execute(status -> work.get());
        assertThat(result).isNotNull();
        return result;
    }
}
