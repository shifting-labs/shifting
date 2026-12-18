/*
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.shiftinglabs.shifting.persistence.sqlite.converter;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.core.domain.AreaNaming;
import io.github.shiftinglabs.shifting.core.domain.Epic;
import io.github.shiftinglabs.shifting.core.domain.EpicProposal;
import io.github.shiftinglabs.shifting.core.domain.WorkItem;
import io.github.shiftinglabs.shifting.core.domain.WorkItemContextLink;
import io.github.shiftinglabs.shifting.core.domain.WorkItemEvent;
import io.github.shiftinglabs.shifting.core.review.ReviewCoverage;
import io.github.shiftinglabs.shifting.core.review.ReviewValidation;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS;
import static org.assertj.core.api.Assertions.assertThat;

class TestJsonColumns
{
    /**
     * A background thread in the packaged jar can carry a context class loader that reaches no
     * service file, which is how a stored CI Autofix attempt once became unwritable.
     */
    @Test
    void writesOptionalAndInstantWithoutADiscoverableModule()
            throws Exception
    {
        ClassLoader original = Thread.currentThread().getContextClassLoader();
        Thread.currentThread().setContextClassLoader(new ClassLoader(null) {});
        try {
            ObjectMapper mapper = JsonColumns.mapper().disable(WRITE_DATES_AS_TIMESTAMPS);
            assertThat(mapper.writeValueAsString(Optional.of("value"))).isEqualTo("\"value\"");
            assertThat(mapper.writeValueAsString(Optional.empty())).isEqualTo("null");
            assertThat(mapper.writeValueAsString(Instant.parse("2026-09-21T17:20:16Z"))).isEqualTo("\"2026-09-21T17:20:16Z\"");
        }
        finally {
            Thread.currentThread().setContextClassLoader(original);
        }
    }

    @Test
    void keepsAProposalsContextAndReadsProposalsSavedBeforeIt()
            throws Exception
    {
        ObjectMapper mapper = JsonColumns.mapper();
        Epic detailed = epic(new EpicProposal("proposal-1", "Invalidate cached metadata on DDL", "ALTER TABLE reads the table again",
                "Drop a table's cached metadata when DDL changes it.", Optional.of("Stale metadata survives ALTER TABLE."), Optional.empty(), Optional.of("1. ALTER a table")));
        assertThat(mapper.readValue(mapper.writeValueAsString(detailed), Epic.class)).isEqualTo(detailed);

        EpicProposal plain = new EpicProposal("proposal-1", "Tune the cache", "Reads are faster", "", Optional.empty(), Optional.empty(), Optional.empty());
        String older = mapper.writeValueAsString(epic(plain))
                .replace(",\"description\":\"\"", "").replace(",\"background\":null", "").replace(",\"evidence\":null", "").replace(",\"reproduceSteps\":null", "");
        assertThat(older).doesNotContain("description", "background", "evidence", "reproduceSteps");
        assertThat(mapper.readValue(older, Epic.class)).isEqualTo(epic(plain));
    }

    /** Each list and optional here was added after rows were saved without it; a row may also hold it as null. */
    @Test
    void readsAListSavedAsNullOrLeftOutAsEmpty()
            throws Exception
    {
        ObjectMapper mapper = JsonColumns.mapper();
        WorkItemConverter workItems = new WorkItemConverter();
        Instant now = Instant.parse("2026-09-21T17:20:16Z");
        Epic epic = epic(new EpicProposal("proposal-1", "Tune the cache", "Reads are faster", "", Optional.empty(), Optional.empty(), Optional.empty()));
        WorkItem item = new WorkItem("work-1", "workspace", "Fix", WorkItem.Kind.DEVELOP, "Covers the bug", WorkItem.CompletionRule.MERGED_DELIVERY,
                WorkItem.State.PLANNED, 0, ImmutableList.of(), ImmutableList.of(new WorkItemEvent("op", "input", "CREATED", "Accepted", now)), now, now,
                WorkItem.Priority.NORMAL, ImmutableList.of("work-2"), Optional.of("epic"), 0, ImmutableList.of(new WorkItemContextLink("work-3", "Related")), Optional.empty());
        AreaNaming naming = new AreaNaming(LocalDate.parse("2026-09-21"), now, Optional.empty(), ImmutableMap.of("area", "Area"),
                ImmutableList.of(new AreaNaming.Explore("acme/warehouse:plugin/storage", "Next to your storage work")));
        ReviewCoverage coverage = new ReviewCoverage(true, ImmutableList.of(), ImmutableList.of("No local build"), now);
        ReviewValidation validation = new ReviewValidation(1, ImmutableList.of(), coverage, ImmutableList.of(), ImmutableList.of(), "Nothing to select", ImmutableList.of(),
                Optional.empty());

        for (String stored : nullAndLeftOut(mapper, epic, "proposals")) {
            assertThat(mapper.readValue(stored, Epic.class).proposals()).isEmpty();
        }
        for (String stored : nullAndLeftOut(mapper, item, "blockedBy")) {
            assertThat(workItems.convertToEntityAttribute(stored).blockedBy()).isEmpty();
        }
        for (String stored : nullAndLeftOut(mapper, item, "contextLinks")) {
            assertThat(workItems.convertToEntityAttribute(stored).contextLinks()).isEmpty();
        }
        for (String stored : nullAndLeftOut(mapper, naming, "explore")) {
            assertThat(mapper.readValue(stored, AreaNaming.class).explore()).isEmpty();
        }
        for (String stored : nullAndLeftOut(mapper, coverage, "warnings")) {
            assertThat(mapper.readValue(stored, ReviewCoverage.class).warnings()).isEmpty();
        }
        for (String stored : nullAndLeftOut(mapper, validation, "threadVerdicts")) {
            assertThat(mapper.readValue(stored, ReviewValidation.class)).isEqualTo(validation);
        }
        for (String stored : nullAndLeftOut(mapper, validation, "readiness")) {
            assertThat(mapper.readValue(stored, ReviewValidation.class)).isEqualTo(validation);
        }
    }

    private static List<String> nullAndLeftOut(ObjectMapper mapper, Object value, String field)
    {
        ObjectNode stored = mapper.valueToTree(value);
        assertThat(stored.has(field)).isTrue();
        ObjectNode leftOut = stored.deepCopy();
        leftOut.remove(field);
        return ImmutableList.of(stored.putNull(field).toString(), leftOut.toString());
    }

    private static Epic epic(EpicProposal proposal)
    {
        return Epic.of("ISSUE:github.com:1", "workspace").withProposals(ImmutableList.of(proposal));
    }
}
