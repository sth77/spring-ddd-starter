package com.example.app.common.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.example.app.person.People;
import com.example.app.person.Person;
import com.example.app.person.Person.PersonId;
import com.example.app.person.PersonCommand.CreatePerson;
import com.example.app.person.PersonCommand.UpdatePersonName;
import com.example.app.sample.Sample;
import com.example.app.sample.Sample.SampleId;
import com.example.app.sample.SampleCommand.CreateSample;
import com.example.app.sample.SampleCommand.PublishSample;
import com.example.app.sample.SampleCommand.UpdateSample;
import com.example.app.sample.Samples;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.metamodel.EntityType;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;
import lombok.val;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Optimistic locking on every aggregate: {@code AbstractAggregate.version} is a JPA version attribute, so
 * Hibernate checks and increments it on every update, and saving a stale copy fails instead of overwriting a
 * concurrent change.
 */
@SpringBootTest
class OptimisticLockingIT {

    @Autowired
    EntityManagerFactory entityManagerFactory;

    @Autowired
    PlatformTransactionManager transactionManager;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    People people;

    @Autowired
    Samples samples;

    @Test
    void metamodel_whenEntityExtendsAbstractAggregate_declaresAVersionAttribute() {
        // arrange
        val aggregateTypes = entityManagerFactory.getMetamodel()
                .getEntities()
                .stream()
                .filter(type -> AbstractAggregate.class.isAssignableFrom(type.getJavaType()))
                .toList();

        // act
        val unversioned = aggregateTypes.stream()
                .filter(type -> !type.hasVersionAttribute())
                .map(EntityType::getName)
                .toList();

        // assert
        assertThat(aggregateTypes).isNotEmpty();
        assertThat(unversioned).isEmpty();
    }

    @Test
    void save_whenSampleWasChangedConcurrently_failsAndKeepsTheConcurrentChange() {
        // arrange
        val sampleId = newSample("Original");

        // act
        val thrown = catchThrowable(() -> commitConcurrently(
                () -> samples.getRequired(sampleId),
                sample -> {
                    sample.publish(PublishSample.create());
                    samples.save(sample);
                },
                sample -> {
                    sample.update(UpdateSample.builder()
                            .name(I18nText.en("Stale"))
                            .description("Stale description")
                            .build());
                    samples.save(sample);
                }));

        // assert
        assertThat(thrown).isInstanceOf(ObjectOptimisticLockingFailureException.class);
        val stored = inTransaction(() -> samples.getRequired(sampleId));
        assertThat(stored.getState()).isEqualTo(Sample.SampleState.PUBLISHED);
        assertThat(stored.getName().en()).isEqualTo("Original");
    }

    @Test
    void save_whenPersonFieldChanges_incrementsTheVersion() {
        // arrange
        val personId = newPerson().getId();
        val before = version("person", personId.uuidValue());

        // act
        inTransaction(() -> people.save(people.getRequired(personId)
                .updateName(new UpdatePersonName("Renamed " + UUID.randomUUID()))));

        // assert
        assertThat(version("person", personId.uuidValue())).isEqualTo(before + 1);
    }

    /**
     * Loads the aggregate in an outer transaction, lets an inner transaction load, change and commit it, then
     * changes and commits the outer, now stale, copy.
     */
    private <T> void commitConcurrently(Supplier<T> load, Consumer<T> concurrentChange, Consumer<T> staleChange) {
        val inner = new TransactionTemplate(transactionManager);
        inner.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        new TransactionTemplate(transactionManager).executeWithoutResult(outer -> {
            val stale = load.get();
            inner.executeWithoutResult(status -> concurrentChange.accept(load.get()));
            staleChange.accept(stale);
        });
    }

    private <T> T inTransaction(Supplier<T> work) {
        val result = new TransactionTemplate(transactionManager).execute(status -> work.get());
        assertThat(result).isNotNull();
        return result;
    }

    private int version(String table, UUID id) {
        val version = jdbc.queryForObject("select version from " + table + " where id = ?", Integer.class, id);
        return version == null ? -1 : version;
    }

    private Person newPerson() {
        return inTransaction(() -> people.save(Person.create(CreatePerson.builder()
                .name("Lock " + UUID.randomUUID())
                .build())));
    }

    private SampleId newSample(String name) {
        val owner = newPerson();
        return inTransaction(() -> samples.save(Sample.create(CreateSample.builder()
                .name(I18nText.en(name))
                .description("Locked")
                .owner(owner)
                .build())))
                .getId();
    }
}
