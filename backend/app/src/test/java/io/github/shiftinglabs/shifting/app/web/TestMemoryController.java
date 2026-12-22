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
package io.github.shiftinglabs.shifting.app.web;

import com.fasterxml.jackson.databind.SerializationFeature;
import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.app.context.ContextBuildRequest;
import io.github.shiftinglabs.shifting.app.context.ContextBuildView;
import io.github.shiftinglabs.shifting.app.memory.ChangeOutcomes;
import io.github.shiftinglabs.shifting.app.memory.FindingOutcomes;
import io.github.shiftinglabs.shifting.app.memory.GrowthNotes;
import io.github.shiftinglabs.shifting.app.memory.MemoryFolds;
import io.github.shiftinglabs.shifting.app.memory.MemoryGuides;
import io.github.shiftinglabs.shifting.app.memory.MemoryHarvestService;
import io.github.shiftinglabs.shifting.app.memory.MemoryPageReader;
import io.github.shiftinglabs.shifting.app.memory.MemoryService;
import io.github.shiftinglabs.shifting.app.memory.MemorySwitches;
import io.github.shiftinglabs.shifting.app.memory.OutcomeNotes;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubHarvestClient.ClosedPull;
import io.github.shiftinglabs.shifting.core.memory.Memory;
import io.github.shiftinglabs.shifting.core.memory.MemorySource;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;
import java.util.OptionalLong;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup;

class TestMemoryController
{
    private static final Instant NOW = Instant.parse("2026-10-02T10:00:00Z");
    private static final Memory MEMORY = new Memory("m12", "workspace", Memory.Kind.RULE, "Table property docs", "Document every new table property.", ImmutableList.of("plugin/"),
            ImmutableList.of(MemorySource.pullRequest("https://github.com/owner/repository/pull/31201#discussion_r1", "Docs, please.", NOW,
                    new MemorySource.PullRequestPart(31201, MemorySource.Part.REVIEW_COMMENT, "1", "alice", true, true, true, false))),
            new Memory.Origin(false, "Learn from my PRs", Optional.of("task-1")), 1, Optional.empty(), 37, 4, ImmutableList.of(), NOW, NOW);
    private static final MemoryPageReader.MemoryPage PAGE = new MemoryPageReader.MemoryPage(
            ImmutableList.of(new MemoryPageReader.Entry(MEMORY, ImmutableList.of("plugin/"))), new MemorySwitches(true, false),
            ImmutableList.of(new MemoryPageReader.GuidelineView("CONTRIBUTING.md", 5120, false, "https://github.com/owner/repository/blob/abc/CONTRIBUTING.md")),
            Optional.of("abc"), new MemoryPageReader.HarvestView(Optional.of(new MemoryHarvestService.Cursor(31201, NOW)), Optional.empty(),
                    Optional.of(LocalDate.parse("2026-10-01")), ImmutableList.of(LocalDate.parse("2026-09-28"))),
            new MemoryPageReader.GuidesView(Optional.empty(), ImmutableList.of("CONTRIBUTING.md")),
            new MemoryFolds.FoldsView(Optional.empty(), ImmutableList.of(new MemoryFolds.EntryView("fold-1", MemoryFolds.Entry.Kind.FOLDED, NOW, Optional.of("m40 · Tests"),
                    ImmutableList.of("m12 · Table property docs", "m13 · Docs")))),
            new MemoryPageReader.Outcomes(ImmutableList.of(new FindingOutcomes.Note("findings:medium:KEEP", OutcomeNotes.Kind.KEEP, "medium", 6, 6, 2, 3, false)),
                    ImmutableList.of(new ChangeOutcomes.Note("changes::CHANGE", OutcomeNotes.Kind.CHANGE, Optional.empty(), 2, 5, OptionalLong.of(670), OptionalLong.of(65),
                            false)), ImmutableList.of(new GrowthNotes.Note("grow:catalog", "catalog", "Contributor, rising", false))));

    private final MemoryService memories = mock(MemoryService.class);
    private final MemoryPageReader pages = mock(MemoryPageReader.class);
    private final MemoryHarvestService harvests = mock(MemoryHarvestService.class);
    private final MemoryGuides guides = mock(MemoryGuides.class);
    private final MemoryFolds folds = mock(MemoryFolds.class);
    private final OutcomeNotes outcomes = mock(OutcomeNotes.class);
    // Spring Boot writes dates as ISO text, as the app's own mapper does.
    private final MockMvc mvc = standaloneSetup(new MemoryController(memories, pages, harvests, guides, folds, outcomes))
            .setMessageConverters(new MappingJackson2HttpMessageConverter(Jackson2ObjectMapperBuilder.json()
                    .featuresToDisable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS).build()))
            .build();

    @Test
    void readsThePageWithItsMemoriesSwitchesAndGuidelines()
            throws Exception
    {
        when(pages.page("workspace")).thenReturn(PAGE);
        mvc.perform(get("/api/workspaces/workspace/memory"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.memories[0].memory.id").value("m12"))
                .andExpect(jsonPath("$.memories[0].memory.sources[0].pullRequest.author").value("alice"))
                .andExpect(jsonPath("$.memories[0].memory.sources[0].section").doesNotExist())
                .andExpect(jsonPath("$.memories[0].memory.origin.taskId").value("task-1"))
                .andExpect(jsonPath("$.memories[0].memory.previous").doesNotExist())
                .andExpect(jsonPath("$.memories[0].memory.delivered").value(37))
                .andExpect(jsonPath("$.memories[0].missingScope[0]").value("plugin/"))
                .andExpect(jsonPath("$.switches.development").value(false))
                .andExpect(jsonPath("$.harvest.learnedThrough").value("2026-10-01"))
                .andExpect(jsonPath("$.harvest.skipped[0]").value("2026-09-28"))
                .andExpect(jsonPath("$.guidelines[0].url").value("https://github.com/owner/repository/blob/abc/CONTRIBUTING.md"))
                .andExpect(jsonPath("$.head").value("abc"))
                .andExpect(jsonPath("$.outcomes.reviews[0].key").value("findings:medium:KEEP"))
                .andExpect(jsonPath("$.outcomes.reviews[0].kind").value("KEEP"))
                .andExpect(jsonPath("$.outcomes.reviews[0].used").value(6))
                .andExpect(jsonPath("$.outcomes.reviews[0].decided").value(6))
                .andExpect(jsonPath("$.outcomes.reviews[0].hidden").value(false))
                .andExpect(jsonPath("$.outcomes.development[0].key").value("changes::CHANGE"))
                .andExpect(jsonPath("$.outcomes.development[0].area").doesNotExist())
                .andExpect(jsonPath("$.outcomes.development[0].count").value(2))
                .andExpect(jsonPath("$.outcomes.development[0].of").value(5))
                .andExpect(jsonPath("$.outcomes.development[0].roughLines").value(670))
                .andExpect(jsonPath("$.outcomes.development[0].otherLines").value(65))
                .andExpect(jsonPath("$.outcomes.growing[0].area").value("catalog"))
                .andExpect(jsonPath("$.outcomes.growing[0].how").value("Contributor, rising"));
    }

    @Test
    void countsTheMemoriesThatNeedTheUserWithoutBuildingThePage()
            throws Exception
    {
        when(pages.needs("workspace")).thenReturn(2L);
        mvc.perform(get("/api/workspaces/workspace/memory/needs")).andExpect(status().isOk()).andExpect(content().string("2"));
        verify(pages, never()).page("workspace");
    }

    @Test
    void everyChangeAnswersWithThePage()
            throws Exception
    {
        when(pages.page("workspace")).thenReturn(PAGE);
        mvc.perform(patch("/api/workspaces/workspace/memory/m12").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedVersion\":1,\"title\":\"New title\",\"text\":\"New text\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.memories[0].memory.id").value("m12"))
                .andExpect(jsonPath("$.memories[0].memory.title").value("Table property docs"));
        verify(memories).edit("workspace", "m12", 1, "New title", "New text");

        mvc.perform(post("/api/workspaces/workspace/memory/m12/restore").contentType(MediaType.APPLICATION_JSON).content("{\"expectedVersion\":2}"))
                .andExpect(status().isOk());
        verify(memories).restore("workspace", "m12", 2);

        mvc.perform(post("/api/workspaces/workspace/memory/m12/keep")).andExpect(status().isOk());
        verify(memories).keep("workspace", "m12");

        mvc.perform(delete("/api/workspaces/workspace/memory/m12")).andExpect(status().isOk());
        verify(memories).delete("workspace", "m12");

        mvc.perform(post("/api/workspaces/workspace/memory/m12/undo-delete")).andExpect(status().isOk());
        verify(memories).undoDelete("workspace", "m12");

        mvc.perform(post("/api/workspaces/workspace/memory/m12/undo-remember")).andExpect(status().isOk());
        verify(memories).undoRemember("workspace", "m12");

        mvc.perform(put("/api/workspaces/workspace/memory/switches").contentType(MediaType.APPLICATION_JSON).content("{\"reviews\":false,\"development\":true}"))
                .andExpect(status().isOk());
        verify(memories).saveSwitches("workspace", new MemorySwitches(false, true));

        mvc.perform(put("/api/workspaces/workspace/memory/outcomes").contentType(MediaType.APPLICATION_JSON).content("{\"key\":\"findings:medium:KEEP\",\"hidden\":true}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.outcomes.reviews[0].group").value("medium")).andExpect(jsonPath("$.outcomes.reviews[0].judged").value(3));
        verify(outcomes).hide("workspace", "findings:medium:KEEP", true);
    }

    @Test
    void learnsFromTheDaysARequestNamesOnlyWithBothEnds()
            throws Exception
    {
        MemoryHarvestService.ClosedDays days = new MemoryHarvestService.ClosedDays(LocalDate.parse("2026-09-01"), LocalDate.parse("2026-09-03"));
        when(harvests.start("workspace", new ContextBuildRequest("key", 0), Optional.empty(), Optional.empty(), Optional.of(days)))
                .thenReturn(new MemoryHarvestService.Started(true, 12, 30, new ContextBuildView(1, false, Optional.empty())));
        mvc.perform(post("/api/workspaces/workspace/memory/harvest").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"requestKey\":\"key\",\"expectedBuildSequence\":0,\"closedFrom\":\"2026-09-01\",\"closedTo\":\"2026-09-03\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.started").value(true))
                .andExpect(jsonPath("$.pulls").value(12));
        mvc.perform(post("/api/workspaces/workspace/memory/harvest").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"requestKey\":\"key\",\"expectedBuildSequence\":0,\"closedFrom\":\"2026-09-01\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void readsTheGuidesThatChanged()
            throws Exception
    {
        when(guides.start("workspace", new ContextBuildRequest("key", 2))).thenReturn(new MemoryGuides.Read(true, 3, 1, new ContextBuildView(3, false, Optional.empty())));
        mvc.perform(post("/api/workspaces/workspace/memory/guides").contentType(MediaType.APPLICATION_JSON).content("{\"requestKey\":\"key\",\"expectedBuildSequence\":2}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.started").value(true))
                .andExpect(jsonPath("$.files").value(3))
                .andExpect(jsonPath("$.removed").value(1));
        mvc.perform(post("/api/workspaces/workspace/memory/guides").contentType(MediaType.APPLICATION_JSON).content("{\"requestKey\":\"key\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void foldsAndUndoesAFold()
            throws Exception
    {
        when(folds.start("workspace", new ContextBuildRequest("key", 2))).thenReturn(new MemoryFolds.Started(true, 1, new ContextBuildView(3, false, Optional.empty())));
        mvc.perform(post("/api/workspaces/workspace/memory/folds").contentType(MediaType.APPLICATION_JSON).content("{\"requestKey\":\"key\",\"expectedBuildSequence\":2}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.started").value(true))
                .andExpect(jsonPath("$.retired").value(1));
        when(pages.page("workspace")).thenReturn(PAGE);
        mvc.perform(post("/api/workspaces/workspace/memory/folds/fold-1/undo"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.folds.entries[0].into").value("m40 · Tests"));
        verify(folds).undo("workspace", "fold-1");
    }

    @Test
    void findsClosedPullRequestsToLearnFrom()
            throws Exception
    {
        when(harvests.findPulls("workspace", "checkpoint null")).thenReturn(ImmutableList.of(new ClosedPull(31354, "Fix checkpoint write", NOW, true)));
        mvc.perform(get("/api/workspaces/workspace/memory/pulls").param("q", "checkpoint null"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].number").value(31354))
                .andExpect(jsonPath("$[0].title").value("Fix checkpoint write"))
                .andExpect(jsonPath("$[0].merged").value(true));
    }
}
