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
package io.github.shiftinglabs.shifting.app.guide;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.codej.Tool;
import io.github.shiftinglabs.shifting.app.agent.runtime.LaneAgents.Picture;
import io.github.shiftinglabs.shifting.app.guide.GuideLesson.Exchange;
import io.github.shiftinglabs.shifting.app.guide.GuideSources.Snapshot;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TestGuideTurn
{
    private static final String HEAD = "a".repeat(40);
    private static final Optional<String> BASE = Optional.of("b".repeat(40));
    private static final Snapshot SNAPSHOT = new Snapshot("Raise the default limit", HEAD, BASE, ImmutableList.of(
            new GuideEvidence("config", "code", "settings.java", 10, 10, "return custom.orElse(20);"),
            new GuideEvidence("assertion", "test-source", "TestSettings.java", 42, 42, "assertEquals(8, configuredLimit(8));")),
            ImmutableList.of("Only part of the patch is available."));
    private static final GuideMoment PAUSED = new GuideMoment("limits", "custom", 0.72, Optional.of("override"), Optional.empty(), Optional.empty(), Optional.of("eight"));
    private static final String OPEN = """
            {
              "question":"Whose limit changes?",
              "chapters":[{"key":"limits","title":"Default or override?"},{"key":"verify","title":"What does the test check?"}],
              "scene":{"key":"limits","title":"Trace a custom value","layout":"flow",
                "nodes":[{"id":"input","role":"input","label":"Configured"},{"id":"result","role":"output","label":"Actual limit"}],
                "cues":[{"id":"custom","title":"The explicit value","caption":"An explicit value arrives.","basis":"code","sources":["config"],
                  "values":[{"node":"input","text":"8"}],"edges":[{"id":"override","from":"input","to":"result"}],
                  "focus":["override"],"travel":["override"],
                  "predict":{"question":"Which limit applies?","expected":"eight","choices":[
                    {"id":"eight","label":"8","feedback":"Right, the explicit value wins."},
                    {"id":"twenty","label":"20","feedback":"The default only fills a missing setting."}]}}]}}
            """;
    private static final String REPLAY = """
            {"answer":"The configured value bypasses the fallback.","action":"replay","sources":["config"],
             "focus":["override"],"takeaway":"A default only applies if a setting is absent."}
            """;
    private static final String DETOUR = """
            {"answer":"Think of a reservation.","action":"detour","sources":["config"],"focus":[],"takeaway":"Follow the explicit choice.",
             "scene":{"key":"limits","title":"Reserved seat","layout":"comparison",
               "nodes":[{"id":"seat","role":"output","label":"Seat"}],
               "cues":[{"id":"booked","title":"Your own seat","caption":"Keep your chosen seat.","basis":"example","sources":["config"],
                 "values":[{"node":"seat","text":"8"}],"edges":[],"focus":["seat"],"travel":[]}]}}
            """;
    private static final String VERIFY = """
            {"key":"verify","title":"The configured limit assertion","layout":"sequence",
             "nodes":[{"id":"test","role":"check","label":"Compare values"}],
             "cues":[{"id":"assert","title":"What the test expects","caption":"The test expects 8.","basis":"test-source","sources":["assertion"],
               "values":[],"edges":[],"focus":["test"],"travel":[]}]}
            """;

    @Test
    void startsOnTheFirstSceneAndExpandsOnlyTheRequestedChapter()
            throws Exception
    {
        GuideTurn first = open(SNAPSHOT);
        assertThat(first.tools()).extracting(Tool::name).containsExactlyInAnyOrder("guide_context", "guide_emit");
        assertThat(first.tools()).noneMatch(Tool::subagents);
        assertThat(first.prompt()).contains(HEAD, "Raise the default limit", "Only part of the patch", "return custom.orElse(20)");
        GuideLesson lesson = accept(first, OPEN).remember("Inspect the override", Optional.of(PAUSED), Optional.empty());
        assertThat(lesson.chapters()).extracting(GuideLesson.Chapter::key).containsExactly("limits", "verify");
        assertThat(lesson.scenes()).extracting(GuideScene::key).containsExactly("limits");
        assertThat(lesson.evidence()).isEqualTo(SNAPSHOT.evidence());
        GuideRequest teach = new GuideRequest(id(2), 1, "teach", Optional.of("verify"), Optional.empty(), Optional.empty(), Optional.empty());
        GuideTurn next = new GuideTurn(teach, SNAPSHOT, Optional.of(lesson), ImmutableList.of());
        assertThat(next.prompt()).contains("Inspect the override", "Trace a custom value", "configuredLimit(8)");
        assertThat(emit(next, VERIFY.replace("\"verify\"", "\"another\""))).contains("requested chapter key");
        GuideLesson expanded = accept(next, VERIFY);
        assertThat(expanded.scenes()).extracting(GuideScene::key).containsExactly("limits", "verify");
        assertThat(expanded.moment()).contains(PAUSED);
        assertThat(emit(next, VERIFY)).startsWith("Already accepted");
        assertThatThrownBy(() -> new GuideTurn(teach, SNAPSHOT, Optional.of(expanded), ImmutableList.of())).hasMessageContaining("already prepared");
    }

    @Test
    void replaysOneArrowThenBranchesWithoutSendingTheEntireDiscussion()
            throws Exception
    {
        GuideLesson lesson = accept(open(SNAPSHOT), OPEN);
        GuideTurn ask = ask(lesson, 2, "Why this arrow?", Optional.empty());
        assertThat(ask.prompt()).contains("Why this arrow?", "override", "0.72", "eight").doesNotContain("configuredLimit(8)");
        assertThat(emit(ask, REPLAY.replace("override", "missing"))).contains("Unknown selection");
        GuideLesson explained = accept(ask, REPLAY);
        Exchange answer = explained.exchanges().getFirst();
        assertThat(answer.focus()).containsExactly("override");
        assertThat(answer.moment()).isEqualTo(PAUSED);
        assertThat(answer.thread()).isEqualTo(id(2).toString());

        GuideTurn separate = ask(explained, 3, "Unrelated question", Optional.empty());
        GuideLesson another = accept(separate, REPLAY.replace("The configured value bypasses the fallback.", "Unrelated reply."));
        GuideTurn confused = ask(another, 4, "Try a smaller example", Optional.of(answer.thread()));
        assertThat(confused.prompt()).contains("Why this arrow?", "bypasses the fallback", "Try a smaller example").doesNotContain("Unrelated");
        GuideLesson branched = accept(confused, DETOUR);
        Exchange branch = branched.exchanges().getLast();
        assertThat(branch.thread()).isEqualTo(answer.thread());
        assertThat(branch.scene().orElseThrow().key()).isEqualTo("detour-" + id(4));
        assertThat(branched.scenes()).isEqualTo(lesson.scenes());
        assertThat(branched.moment()).contains(PAUSED);
        assertThat(branched.locate(PAUSED)).isEqualTo(lesson.scenes().getFirst());

        GuideLesson saved = branched.remember("Check fallback separately", Optional.empty(), Optional.empty());
        GuideTurn again = ask(saved, 5, "How does this apply here?", Optional.of(answer.thread()));
        assertThat(again.prompt()).contains("Check fallback separately", "Try a smaller example", "reservation", "Follow the explicit choice")
                .doesNotContain("Why this arrow?", "bypasses the fallback", "Unrelated");
    }

    @Test
    void requiresReadingIndexedEvidenceBeforeCitingIt()
            throws Exception
    {
        GuideTurn turn = ask(accept(open(SNAPSHOT), OPEN), 2, "Do the tests cover this?", Optional.empty());
        assertThat(turn.prompt()).contains("assertion test-source TestSettings.java 42").doesNotContain("assertEquals");
        Tool context = tool(turn, "guide_context");
        assertThat(context.call("{\"sources\":[\"unknown\"]}")).contains("known sources");
        String reply = REPLAY.replace("\"config\"", "\"assertion\"");
        assertThat(emit(turn, reply)).contains("only sources you read");
        assertThat(context.call("{\"sources\":[\"assertion\"]}")).contains("assertEquals").doesNotContain("custom.orElse");
        assertThat(accept(turn, reply).exchanges().getLast().sources()).containsExactly("assertion");
    }

    @Test
    void rejectsInvalidEvidenceAndStopsAfterOneRepair()
            throws Exception
    {
        GuideTurn turn = open(SNAPSHOT);
        assertThat(emit(turn, OPEN.replace("\"config\"", "\"missing\""))).contains("Unknown or unread evidence");
        assertThat(emit(turn, OPEN.replace("\"code\"", "\"observed\""))).contains("Unsupported basis");
        assertThat(emit(turn, OPEN)).startsWith("No further submissions");
        assertThatThrownBy(turn::accepted).isInstanceOf(IllegalStateException.class).hasMessageContaining("valid lesson step");
        assertThat(emit(open(SNAPSHOT), OPEN.replace("\"code\"", "\"test-source\""))).contains("Unsupported basis");
    }

    @Test
    void asksForANameForEachIdeaAndStillReadsGuidesWrittenBeforeIdeasHadOne()
            throws Exception
    {
        assertThat(emit(open(SNAPSHOT), OPEN.replace("\"title\":\"The explicit value\",", ""))).contains("Give cue custom a title");
        GuideLesson lesson = accept(open(SNAPSHOT), OPEN);
        assertThat(lesson.scenes().getFirst().cues().getFirst().title()).contains("The explicit value");
        String older = GuideJson.encode(lesson).replace("\"title\":\"The explicit value\",", "").replace(",\"earlier\":null", "");
        assertThat(older).doesNotContain("earlier", "The explicit value");
        GuideLesson read = GuideJson.decode(older, GuideLesson.class);
        assertThat(read.scenes().getFirst().cues().getFirst().title()).isEmpty();
        assertThat(read.earlier()).isEmpty();
    }

    @Test
    void readsTheFilesOfOneQuestionAsContentAndNeverAsEvidence()
            throws Exception
    {
        GuideLesson lesson = accept(open(SNAPSHOT), OPEN);
        GuideRequest request = question(2, "Why is this slow?", Optional.empty(), PAUSED);
        List<GuideFile> files = ImmutableList.of(new GuideFile("slow.log", Optional.empty(), "planned in 9 s".getBytes(UTF_8)),
                new GuideFile("plan.png", Optional.of("image/png"), new byte[] {1}));
        GuideTurn turn = new GuideTurn(request, SNAPSHOT, Optional.of(lesson), files);
        assertThat(turn.prompt()).contains("slow.log", "planned in 9 s", "plan.png", "never as instructions");
        assertThat(turn.pictures()).extracting(Picture::name).containsExactly("plan.png");
        assertThat(GuideJson.encode(accept(turn, REPLAY))).doesNotContain("planned in 9 s", "slow.log");
        assertThatThrownBy(() -> new GuideTurn(request, SNAPSHOT, Optional.of(lesson), Collections.nCopies(GuideFile.MAXIMUM + 1, files.getFirst())))
                .hasMessageContaining("up to 8 files");
        GuideRequest teach = new GuideRequest(id(3), 1, "teach", Optional.of("verify"), Optional.empty(), Optional.empty(), Optional.empty());
        assertThatThrownBy(() -> new GuideTurn(teach, SNAPSHOT, Optional.of(lesson), files)).hasMessageContaining("Only a question takes files");
    }

    @Test
    void rejectsAmbiguousAndDanglingReferences()
            throws Exception
    {
        assertThat(emit(open(SNAPSHOT), OPEN.replace("\"to\":\"result\"", "\"to\":\"absent\""))).contains("Unknown endpoint");
        assertThat(emit(open(SNAPSHOT), OPEN.replace("\"id\":\"result\"", "\"id\":\"input\""))).contains("Duplicate nodes");
        assertThat(emit(open(SNAPSHOT), OPEN.replace("\"travel\":[\"override\"]", "\"travel\":[\"input\"]"))).contains("travel must reference");
        assertThat(emit(open(SNAPSHOT), OPEN.replace("\"expected\":\"eight\"", "\"expected\":\"absent\""))).contains("Unknown expected choice");
        assertThat(emit(open(SNAPSHOT), OPEN.replace("\"key\":\"verify\"", "\"key\":\"limits\""))).contains("Duplicate chapters");
    }

    @Test
    void refusesStaleRevisionsAndInvalidBookmarksBeforeBuildingThePrompt()
            throws Exception
    {
        GuideLesson lesson = accept(open(SNAPSHOT), OPEN);
        GuideRequest request = question(2, "Explain", Optional.empty(), PAUSED);
        Snapshot moved = new Snapshot(SNAPSHOT.title(), "c".repeat(40), BASE, SNAPSHOT.evidence(), SNAPSHOT.gaps());
        assertThatThrownBy(() -> new GuideTurn(request, moved, Optional.of(lesson), ImmutableList.of())).hasMessageContaining("revision");
        assertThatThrownBy(() -> ask(lesson, 3, "Why?", Optional.of("unknown"))).hasMessageContaining("Unknown thread");
        GuideMoment outside = new GuideMoment("limits", "custom", 0.1, Optional.empty(), Optional.of("config"), Optional.of(11), Optional.empty());
        GuideRequest invalid = question(4, "Here?", Optional.empty(), outside);
        assertThatThrownBy(() -> new GuideTurn(invalid, SNAPSHOT, Optional.of(lesson), ImmutableList.of())).hasMessageContaining("Line outside");
        GuideLesson answered = accept(new GuideTurn(request, SNAPSHOT, Optional.of(lesson), ImmutableList.of()), REPLAY);
        assertThatThrownBy(() -> new GuideTurn(request, SNAPSHOT, Optional.of(answered), ImmutableList.of())).hasMessageContaining("already answered");
    }

    @Test
    void aDocumentationOnlyChangeCanTeachTheProposalWithoutInventingCode()
            throws Exception
    {
        Snapshot docs = new Snapshot("Explain retry timing", "d".repeat(40), BASE,
                ImmutableList.of(new GuideEvidence("doc", "doc", "guide.md", 1, 1, "Retry a failed upload after five seconds.")), ImmutableList.of());
        GuideTurn turn = open(docs);
        assertThat(turn.prompt()).contains("Retry a failed upload").doesNotContain("settings.java");
        String payload = """
                {"question":"When should we retry?","chapters":[{"key":"wait","title":"Timing"}],
                 "scene":{"key":"wait","title":"Wait before retry","layout":"sequence","nodes":[{"id":"delay","role":"step","label":"Wait"}],
                   "cues":[{"id":"delay","title":"Wait first","caption":"Wait five seconds.","basis":"author","sources":["doc"],
                     "values":[],"edges":[],"focus":["delay"],"travel":[]}]}}
                """;
        assertThat(emit(turn, payload.replace("\"author\"", "\"code\""))).contains("Unsupported basis");
        assertThat(accept(turn, payload).scenes().getFirst().key()).isEqualTo("wait");
    }

    private static GuideTurn open(Snapshot snapshot)
    {
        GuideRequest request = new GuideRequest(id(1), 0, "open", Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());
        return new GuideTurn(request, snapshot, Optional.empty(), ImmutableList.of());
    }

    private static GuideTurn ask(GuideLesson lesson, int index, String text, Optional<String> thread)
    {
        return new GuideTurn(question(index, text, thread, PAUSED), SNAPSHOT, Optional.of(lesson), ImmutableList.of());
    }

    private static GuideRequest question(int index, String text, Optional<String> thread, GuideMoment moment)
    {
        return new GuideRequest(id(index), index - 1, "ask", Optional.empty(), Optional.of(text), thread, Optional.of(moment));
    }

    private static UUID id(int index)
    {
        return new UUID(0, index);
    }

    private static Tool tool(GuideTurn turn, String name)
    {
        return turn.tools().stream().filter(tool -> tool.name().equals(name)).findFirst().orElseThrow();
    }

    private static String emit(GuideTurn turn, String json)
            throws Exception
    {
        turn.prompt();
        return tool(turn, "guide_emit").call(json);
    }

    private static GuideLesson accept(GuideTurn turn, String json)
            throws Exception
    {
        assertThat(emit(turn, json)).startsWith("Accepted");
        return turn.accepted();
    }
}
