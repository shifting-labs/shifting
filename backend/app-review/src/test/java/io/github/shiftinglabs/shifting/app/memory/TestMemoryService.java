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
package io.github.shiftinglabs.shifting.app.memory;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.app.service.InMemoryAppSettingsStore;
import io.github.shiftinglabs.shifting.core.memory.Memory;
import io.github.shiftinglabs.shifting.core.memory.MemoryReport;
import io.github.shiftinglabs.shifting.core.memory.MemorySource;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.app.memory.MemoryFixtures.NOW;
import static io.github.shiftinglabs.shifting.app.memory.MemoryFixtures.pullRequestSource;
import static io.github.shiftinglabs.shifting.app.memory.MemoryFixtures.rule;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TestMemoryService
{
    private final AtomicReference<Instant> now = new AtomicReference<>(NOW);
    private final InMemoryMemoryStore store = new InMemoryMemoryStore();
    private final InMemoryAppSettingsStore settings = new InMemoryAppSettingsStore();
    private final MemoryService memories = new MemoryService(store, settings, new ObjectMapper(), new Clock()
    {
        @Override
        public ZoneId getZone()
        {
            return ZoneId.of("UTC");
        }

        @Override
        public Clock withZone(ZoneId zone)
        {
            return this;
        }

        @Override
        public Instant instant()
        {
            return now.get();
        }
    });

    @Test
    void numbersAreNeverReusedAfterADelete()
    {
        Memory first = create("First rule");
        Memory second = create("Second rule");
        assertThat(ImmutableList.of(first.id(), second.id())).containsExactly("m1", "m2");
        memories.delete("workspace", "m2");
        assertThat(create("Third rule").id()).isEqualTo("m3");
        assertThat(settings.get(MemoryService.LAST_NUMBER)).contains("3");
    }

    @Test
    void editsAreOptimisticAndMakeTheMemoryTheUsers()
    {
        Memory memory = create("Keep the old name working.").reported(new MemoryReport("Wrong", "", "task", NOW));
        store.save(memory);
        assertThatThrownBy(() -> memories.edit("workspace", "m1", 7, "Title", "Text")).isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("changed since you opened it");
        assertThatThrownBy(() -> memories.edit("workspace", "m1", 1, " ", "Text")).hasMessageContaining("memory title must have 1 to 80 characters");

        Memory edited = memories.edit("workspace", "m1", 1, " Legacy config names ", "  Keep the old name\nwith @LegacyConfig.  ");
        assertThat(edited.title()).isEqualTo("Legacy config names");
        assertThat(edited.text()).isEqualTo("Keep the old name with @LegacyConfig.");
        assertThat(edited.origin().user()).isTrue();
        assertThat(edited.reports()).isEmpty();

        Memory restored = memories.restore("workspace", "m1", 2);
        assertThat(restored).extracting(Memory::title, Memory::text).containsExactly("Keep the old name working.", "Keep the old name working.");
        assertThatThrownBy(() -> memories.restore("workspace", "m1", 2)).hasMessageContaining("changed since you opened it");
        assertThatThrownBy(() -> memories.edit("other", "m1", 3, "Title", "Text")).hasMessageContaining("is not in this workspace");
    }

    @Test
    void searchMatchesTitlesAndTextAndRememberedReasonsAreTitledByTheirFinding()
    {
        memories.create("workspace", Memory.Kind.RULE, "Checkpoint publishing", "Publish only after the write succeeds.", ImmutableList.of(),
                ImmutableList.of(pullRequestSource(31354, "alice")), new Memory.Origin(false, "Learn from my PRs", Optional.of("harvest-task")));
        assertThat(memories.search("workspace", Optional.of("CHECKPOINT"), Optional.empty(), 1, Optional.empty()).memories()).extracting(Memory::id).containsExactly("m1");
        assertThat(memories.search("workspace", Optional.of("write succeeds"), Optional.empty(), 1, Optional.empty()).memories()).extracting(Memory::id).containsExactly("m1");

        Memory reason = memories.rememberReason("workspace", "Close on failure can overwrite another writer's checkpoint after a concurrent publish of the same version",
                "We abort the stream instead of closing it.", "plugin/storage/src/main/java/Writer.java",
                new MemorySource.UserPart(MemorySource.Where.RESOLVE, "review", "finding"));
        assertThat(reason.title()).isEqualTo("Close on failure can overwrite another writer's checkpoint after a concurrent…");
        assertThat(reason.text()).isEqualTo("We abort the stream instead of closing it.");
        assertThat(reason.origin().user()).isTrue();
    }

    @Test
    void aRuleIsAskedOftenOnceThreePullRequestsAskedForItAndNobodyReportedIt()
    {
        Memory often = rule("m1", "workspace", "Keep comments short.", ImmutableList.of(), 1, 2, 3);

        assertThat(MemoryService.sourceLabel(often)).isEqualTo("PR #1 @alice · 3 PRs, asked often");
        assertThat(MemoryService.askedOften(often)).isTrue();
        assertThat(MemoryService.askedOften(often.reported(new MemoryReport("Wrong", "", "task", NOW)))).isFalse();
        // One long thread leaves many sources but is one ask.
        assertThat(MemoryService.askedOften(rule("m2", "workspace", "Keep comments short.", ImmutableList.of(), 1, 2, 2, 2))).isFalse();
        assertThat(MemoryService.sourceLabel(rule("m3", "workspace", "Keep comments short.", ImmutableList.of(), 1, 2))).isEqualTo("PR #1 @alice · 2 PRs");
    }

    @Test
    void keepSettlesReportsWithoutChangingTheText()
    {
        create("Rule");
        memories.report("workspace", "m1", "The code changed", "path(x)", "task");
        assertThat(store.find("m1").orElseThrow().reports()).isNotEmpty();
        Memory kept = memories.keep("workspace", "m1");
        assertThat(kept.reports()).isEmpty();
        assertThat(kept.text()).isEqualTo("Rule");
        assertThat(kept.version()).isEqualTo(1);
    }

    @Test
    void aDeleteCanBeUndoneForTenMinutesInItsWorkspace()
    {
        create("Rule");
        memories.delete("workspace", "m1");
        assertThat(store.find("m1")).isEmpty();
        assertThatThrownBy(() -> memories.undoDelete("other", "m1")).hasMessageContaining("can no longer be undone");
        assertThat(memories.undoDelete("workspace", "m1").text()).isEqualTo("Rule");
        assertThat(store.find("m1")).isPresent();

        memories.delete("workspace", "m1");
        now.set(NOW.plus(Duration.ofMinutes(11)));
        assertThatThrownBy(() -> memories.undoDelete("workspace", "m1")).hasMessageContaining("can no longer be undone");
    }

    @Test
    void switchesStayOnUntilTheUserTurnsThemOff()
    {
        assertThat(memories.switches("workspace")).isEqualTo(MemorySwitches.ON);
        memories.saveSwitches("workspace", new MemorySwitches(false, true));
        assertThat(memories.switches("workspace")).isEqualTo(new MemorySwitches(false, true));
        assertThat(memories.switches("other")).isEqualTo(MemorySwitches.ON);
        settings.put(MemoryService.SWITCHES + "broken", "{");
        assertThat(memories.switches("broken")).isEqualTo(MemorySwitches.ON);
    }

    @Test
    void specsBecomeMemoriesThatWidenToNewDirectoriesButNeverChangeTheUsers()
    {
        String spec = "https://github.com/other/project/blob/master/PROTOCOL.md";
        memories.rememberSpecs("workspace", "plugin/storage/", ImmutableList.of(spec, spec), "task-1");
        Memory saved = memories.list("workspace").getFirst();
        assertThat(saved.kind()).isEqualTo(Memory.Kind.SPEC);
        assertThat(saved.title()).isEqualTo("Specification at github.com/other/project/blob/master/PROTOCOL.md");
        assertThat(saved.scope()).containsExactly("plugin/storage/");
        assertThat(saved.origin().description()).isEqualTo("Spec check of plugin/storage/");

        memories.rememberSpecs("workspace", "plugin/storage/", ImmutableList.of(spec), "task-2");
        memories.rememberSpecs("workspace", "lib/storage-common/", ImmutableList.of(spec), "task-3");
        Memory widened = memories.list("workspace").getFirst();
        assertThat(widened.scope()).containsExactly("plugin/storage/", "lib/storage-common/");
        assertThat(widened.previous().orElseThrow().scope()).containsExactly("plugin/storage/");

        memories.edit("workspace", widened.id(), widened.version(), "Storage protocol", "The storage protocol governs these modules.");
        memories.rememberSpecs("workspace", "plugin/files/", ImmutableList.of(spec), "task-4");
        assertThat(memories.list("workspace")).singleElement().satisfies(memory -> assertThat(memory.scope()).doesNotContain("plugin/files/"));
    }

    @Test
    void aFullWorkspaceRetiresTheRuleLearnSavedFromOnePullRequestAskedLongestAgo()
    {
        Instant longAgo = NOW.minus(Duration.ofDays(30));
        // The oldest asks, each kept for a reason: cited, reported, from two pull requests, the user's, on the user's words, a spec.
        store.save(learned("m1001", longAgo, 30001));
        store.countCited(ImmutableList.of("m1001"));
        store.save(learned("m1002", longAgo, 30002).reported(new MemoryReport("Wrong", "", "task", NOW)));
        store.save(learned("m1003", longAgo, 30003, 30004));
        store.save(learned("m1004", longAgo, 30005).edited("Yours", "The user's rule.", longAgo));
        store.save(MemoryFixtures.userWordsRule("m1005", "workspace", "On the user's words.", longAgo));
        store.save(new Memory("m1006", "workspace", Memory.Kind.SPEC, "Spec", "Implements the specification at https://example.com/spec.", ImmutableList.of("plugin/"),
                ImmutableList.of(MemorySource.page("https://example.com/spec", "", longAgo, Optional.empty())),
                new Memory.Origin(false, "Spec check of plugin/", Optional.of("check")), 1, Optional.empty(), 0, 0, ImmutableList.of(), longAgo, longAgo));
        store.save(learned("m1007", NOW.minus(Duration.ofDays(20)), 30006));
        for (int number = 1008; store.list("workspace").size() < MemoryService.MAX_WORKSPACE_MEMORIES; number++) {
            store.save(learned("m" + number, NOW.minus(Duration.ofDays(10)), 30000 + number));
        }

        // A memory that cannot be saved retires nothing.
        assertThatThrownBy(() -> memories.create("workspace", Memory.Kind.RULE, "Bad scope", "Bad scope.", ImmutableList.of("../secrets/"),
                ImmutableList.of(pullRequestSource(31201, "alice")), new Memory.Origin(false, "Learn from my PRs", Optional.of("harvest-task"))))
                .hasMessageContaining("must not contain . or ..");
        assertThat(store.find("m1007")).isPresent();

        MemoryService.Created created = memories.create("workspace", Memory.Kind.RULE, "Newest ask", "The newest ask.", ImmutableList.of(),
                ImmutableList.of(pullRequestSource(31201, "alice")), new Memory.Origin(false, "Learn from my PRs", Optional.of("harvest-task")));
        Memory saved = created.memory();
        assertThat(created.retired()).map(Memory::id).contains("m1007");
        assertThat(store.find("m1007")).isEmpty();
        assertThat(store.list("workspace")).hasSize(MemoryService.MAX_WORKSPACE_MEMORIES).extracting(Memory::id)
                .contains(saved.id(), "m1001", "m1002", "m1003", "m1004", "m1005", "m1006");

        Memory reason = memories.rememberReason("workspace", "Close the reader", "We close it in finally.", "core/A.java",
                new MemorySource.UserPart(MemorySource.Where.RESOLVE, "review", "finding"));
        assertThat(store.list("workspace")).hasSize(MemoryService.MAX_WORKSPACE_MEMORIES).contains(reason);

        // A new memory never pushes out a rule asked after it.
        assertThatThrownBy(() -> memories.create("workspace", Memory.Kind.RULE, "Older ask", "An older ask.", ImmutableList.of(),
                ImmutableList.of(asked(31202, NOW.minus(Duration.ofDays(15)))), new Memory.Origin(false, "Learn from PRs closed then", Optional.of("harvest-task"))))
                .hasMessageContaining("at most 300 memories and none can retire to make room");
    }

    @Test
    void aFullWorkspaceWithNothingToRetireRefusesNewMemoriesButSpecChecksGoOn()
    {
        for (int number = 1; number <= MemoryService.MAX_WORKSPACE_MEMORIES; number++) {
            store.save(learned("m" + number, NOW.minus(Duration.ofDays(1)), 30001, 30002));
        }
        assertThatThrownBy(() -> create("One more")).hasMessageContaining("at most 300 memories and none can retire to make room");
        memories.rememberSpecs("workspace", "plugin/", ImmutableList.of("https://docs.example.com/spec/"), "task");
        assertThat(memories.list("workspace")).hasSize(MemoryService.MAX_WORKSPACE_MEMORIES);
    }

    /** A rule Learn saved from pull request comments written at the given time. */
    private static Memory learned(String id, Instant at, int... pullRequests)
    {
        return new Memory(id, "workspace", Memory.Kind.RULE, "Rule " + id, "Rule " + id + ".", ImmutableList.of(),
                Arrays.stream(pullRequests).mapToObj(number -> asked(number, at)).collect(toImmutableList()),
                new Memory.Origin(false, "Learn from my PRs", Optional.of("harvest-task")), 1, Optional.empty(), 0, 0, ImmutableList.of(), NOW, NOW);
    }

    private static MemorySource asked(int number, Instant at)
    {
        return MemorySource.pullRequest("https://github.com/owner/repository/pull/" + number + "#discussion_r1", "Please document it.", at,
                new MemorySource.PullRequestPart(number, MemorySource.Part.REVIEW_COMMENT, "1", "alice", true, true, true, false));
    }

    private Memory create(String text)
    {
        return memories.create("workspace", Memory.Kind.RULE, text, text, ImmutableList.of(), ImmutableList.of(pullRequestSource(31201, "alice")),
                new Memory.Origin(false, "Learn from my PRs", Optional.of("harvest-task"))).memory();
    }

    @Test
    void foldsRulesLearnSavedIntoOneGeneralRuleWithEveryOneOfTheirSources()
    {
        store.save(MemoryFixtures.rule("m1", "workspace", "Extend the common estimator checks.", ImmutableList.of("sklearn/utils/"), 30001, 30002));
        store.save(MemoryFixtures.rule("m2", "workspace", "Add a case to the existing test.", ImmutableList.of("sklearn/linear_model/"), 30002, 30003));
        store.save(MemoryFixtures.userWordsRule("m3", "workspace", "Keep tests small.", NOW));
        settings.put(MemoryService.LAST_NUMBER, "3");
        Memory.Origin origin = new Memory.Origin(false, "Folded from m1, m2", Optional.of("fold-task"));

        assertThatThrownBy(() -> memories.fold("workspace", ImmutableList.of("m1", "m3"), "Tests", "Extend tests.", ImmutableList.of(), origin))
                .hasMessage("ids: m3 is not a rule Learn saved; only those fold");
        assertThatThrownBy(() -> memories.fold("workspace", ImmutableList.of("m1", "m1"), "Tests", "Extend tests.", ImmutableList.of(), origin))
                .hasMessage("ids: fold 2 to 12 rules");
        MemoryService.Folded folded = memories.fold("workspace", ImmutableList.of("m1", "m2"), "Extend existing tests", "Add a case to an existing or common test.",
                ImmutableList.of("sklearn/"), origin);

        assertThat(folded.rule().id()).isEqualTo("m4");
        assertThat(folded.rule().sources()).extracting(source -> source.pullRequest().orElseThrow().number()).containsExactly(30001, 30002, 30003);
        assertThat(MemoryService.learned(folded.rule())).isTrue();
        assertThat(folded.folded()).extracting(Memory::id).containsExactly("m1", "m2");
        assertThat(memories.list("workspace")).extracting(Memory::id).containsExactlyInAnyOrder("m3", "m4");
    }

    @Test
    void refusesAFoldWhoseSourcesWouldNotFitOneRule()
    {
        int[] first = IntStream.rangeClosed(1, 13).map(number -> 30000 + number).toArray();
        int[] second = IntStream.rangeClosed(14, 25).map(number -> 30000 + number).toArray();
        store.save(MemoryFixtures.rule("m1", "workspace", "First ask.", ImmutableList.of(), first));
        store.save(MemoryFixtures.rule("m2", "workspace", "Second ask.", ImmutableList.of(), second));
        assertThatThrownBy(() -> memories.fold("workspace", ImmutableList.of("m1", "m2"), "Asks", "Both asks.", ImmutableList.of(),
                new Memory.Origin(false, "Folded from m1, m2", Optional.of("fold-task"))))
                .hasMessage("ids: these rules have 25 sources together, and a rule keeps at most 24");
        assertThat(memories.list("workspace")).hasSize(2);
    }

    @Test
    void retiresOnlyLearnedRulesManyTurnsReceivedAndNoneCited()
    {
        Memory unused = MemoryFixtures.rule("m1", "workspace", "Unused ask.", ImmutableList.of());
        store.save(withCounts(unused, 20, 0));
        store.save(withCounts(MemoryFixtures.rule("m2", "workspace", "Cited ask.", ImmutableList.of()), 30, 1));
        store.save(withCounts(MemoryFixtures.rule("m3", "workspace", "New ask.", ImmutableList.of()), 19, 0));
        store.save(withCounts(MemoryFixtures.userWordsRule("m4", "workspace", "Your words.", NOW), 40, 0));

        assertThat(memories.retireUnused("workspace")).extracting(Memory::id).containsExactly("m1");
        assertThat(memories.list("workspace")).extracting(Memory::id).containsExactlyInAnyOrder("m2", "m3", "m4");
    }

    @Test
    void undoBringsTheFoldedRulesBackUnlessTheGeneralRuleIsYoursOrMemoryIsFull()
    {
        store.save(MemoryFixtures.rule("m1", "workspace", "First ask.", ImmutableList.of()));
        store.save(MemoryFixtures.rule("m2", "workspace", "Second ask.", ImmutableList.of(), 30002));
        settings.put(MemoryService.LAST_NUMBER, "2");
        MemoryService.Folded folded = memories.fold("workspace", ImmutableList.of("m1", "m2"), "Asks", "Both asks.", ImmutableList.of(),
                new Memory.Origin(false, "Folded from m1, m2", Optional.of("fold-task")));
        store.save(folded.rule().edited("Asks", "Mine now.", NOW));
        assertThatThrownBy(() -> memories.unfold("workspace", Optional.of("m3"), folded.folded())).hasMessageContaining("Memory m3 is yours now");

        store.save(folded.rule());
        memories.unfold("workspace", Optional.of("m3"), folded.folded());
        assertThat(memories.list("workspace")).extracting(Memory::id).containsExactlyInAnyOrder("m1", "m2");

        for (int number = 10; number < 10 + MemoryService.MAX_WORKSPACE_MEMORIES - 2; number++) {
            store.save(MemoryFixtures.rule("m" + number, "workspace", "Ask " + number + ".", ImmutableList.of()));
        }
        assertThatThrownBy(() -> memories.unfold("workspace", Optional.empty(), ImmutableList.of(MemoryFixtures.rule("m5", "workspace", "Retired.", ImmutableList.of()))))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("delete some to bring these back");
    }

    private static Memory withCounts(Memory memory, int delivered, int cited)
    {
        return new Memory(memory.id(), memory.workspaceId(), memory.kind(), memory.title(), memory.text(), memory.scope(), memory.sources(), memory.origin(),
                memory.version(), memory.previous(), delivered, cited, memory.reports(), memory.createdAt(), memory.updatedAt());
    }
}
