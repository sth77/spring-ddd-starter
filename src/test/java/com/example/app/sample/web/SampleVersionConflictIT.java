package com.example.app.sample.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.app.ConcurrentAggregateWrites;
import com.example.app.common.model.I18nText;
import com.example.app.person.People;
import com.example.app.person.Person;
import com.example.app.person.PersonCommand.CreatePerson;
import com.example.app.sample.Sample;
import com.example.app.sample.Sample.SampleId;
import com.example.app.sample.SampleCommand.CreateSample;
import com.example.app.sample.SampleCommand.UpdateOwnerName;
import com.example.app.sample.Samples;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import lombok.val;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.RequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * A command through an operations controller is a unit of work ({@code doWith}): a concurrent change is retried
 * away, and a conflict that outlasts the retries answers 409, so the client can reload and try again.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(ConcurrentAggregateWrites.Config.class)
class SampleVersionConflictIT {

    @Autowired
    MockMvc mockMvc;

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
    void update_whenAConcurrentChangeCommitsOnce_answers200AndKeepsBothChanges() throws Exception {
        // arrange
        val sampleId = newSample();
        val loads = changeOwnerNameConcurrently(sampleId, 1);

        // act
        val result = mockMvc.perform(update(sampleId));

        // assert
        result.andExpect(status().isOk());
        assertThat(loads.get()).isEqualTo(2);
        val stored = new TransactionTemplate(transactionManager).execute(status -> samples.getRequired(sampleId));
        assertThat(stored).isNotNull();
        assertThat(stored.getOwnerName()).isEqualTo("Renamed meanwhile 1");
        assertThat(stored.getDescription()).isEqualTo("Updated description");
    }

    @Test
    void update_whenEveryAttemptConflicts_answers409() throws Exception {
        // arrange
        val sampleId = newSample();
        val loads = changeOwnerNameConcurrently(sampleId, Integer.MAX_VALUE);

        // act
        val result = mockMvc.perform(update(sampleId));

        // assert
        result.andExpect(status().isConflict())
                .andExpect(jsonPath("$.title").value("Version conflict"));
        assertThat(loads.get()).isEqualTo(4);
    }

    private RequestBuilder update(SampleId sampleId) {
        return post("/api/samples/" + sampleId.uuidValue() + "/update")
                .with(user("testuser").roles("USER"))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {
                            "name": {"en": "Updated", "de": "Aktualisiert"},
                            "description": "Updated description"
                        }
                        """);
    }

    /** On each of the first {@code conflictingLoads} read-write loads, another transaction renames the owner. */
    private AtomicInteger changeOwnerNameConcurrently(SampleId sampleId, int conflictingLoads) {
        val other = new TransactionTemplate(transactionManager);
        other.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return ConcurrentAggregateWrites.arm(Sample.class, sampleId, conflictingLoads, load -> other
                .executeWithoutResult(status -> {
                    val sample = samples.getRequired(sampleId);
                    sample.updateOwnerName(UpdateOwnerName.of("Renamed meanwhile " + load));
                    samples.save(sample);
                }));
    }

    private SampleId newSample() {
        val owner = people.save(Person.create(CreatePerson.builder()
                .name("Conflict " + UUID.randomUUID())
                .build()));
        return samples.save(Sample.create(CreateSample.builder()
                .name(I18nText.en("Original"))
                .description("Original description")
                .owner(owner)
                .build()))
                .getId();
    }
}
