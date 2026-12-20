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
import io.github.shiftinglabs.codej.Agent;
import io.github.shiftinglabs.codej.Codex;
import io.github.shiftinglabs.codej.Input;
import io.github.shiftinglabs.codej.Session;
import io.github.shiftinglabs.codej.SessionOptions;
import io.github.shiftinglabs.codej.TurnOptions;
import io.github.shiftinglabs.codej.TurnResult;
import io.github.shiftinglabs.shifting.app.guide.GuideScene.Cue;
import io.github.shiftinglabs.shifting.app.guide.GuideSources.Snapshot;
import io.github.shiftinglabs.shifting.core.domain.DiffFile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Explicit opt-in only. Sends a supplied public patch to the signed-in CLI and writes generated lessons to an external directory. */
@EnabledIfSystemProperty(named = "guide.live", matches = "true")
class TestGuideLive
{
    @Test
    void teachAndInterrupt(@TempDir Path scratch)
            throws Exception
    {
        Path directory = Path.of(System.getProperty("guide.directory"));
        Patch patch = GuideJson.decode(Files.readString(directory.resolve("pull.json")), Patch.class);
        Snapshot sources = GuideSources.collect(patch.title(), patch.description(), patch.head(), patch.base(), patch.files());
        try (Agent agent = Codex.builder().executable(Path.of(System.getProperty("guide.executable"))).home(Path.of(System.getProperty("guide.home")))
                .stateDirectory(scratch.resolve("state")).build()) {
            GuideRequest open = new GuideRequest(UUID.randomUUID(), 0, "open", Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());
            GuideLesson initial = run(agent, scratch, directory, "opening", new GuideTurn(open, sources, Optional.empty(), ImmutableList.of()));
            assertThat(initial.head()).isEqualTo(patch.head());
            assertThat(initial.chapters().size()).isGreaterThan(1);
            GuideRequest next = new GuideRequest(UUID.randomUUID(), 1, "teach", Optional.of(initial.chapters().get(1).key()), Optional.empty(), Optional.empty(), Optional.empty());
            GuideLesson expanded = run(agent, scratch, directory, "chapter", new GuideTurn(next, sources, Optional.of(initial), ImmutableList.of()));
            GuideScene scene = expanded.scenes().getLast();
            Cue cue = scene.cues().stream().filter(value -> !value.travel().isEmpty()).findFirst().orElseThrow();
            String arrow = cue.travel().getFirst();
            GuideMoment moment = new GuideMoment(scene.key(), cue.id(), 0.72, Optional.of(arrow), Optional.empty(), Optional.empty(), Optional.empty());
            GuideRequest ask = new GuideRequest(UUID.randomUUID(), 2, "ask", Optional.empty(),
                    Optional.of("Why is this arrow necessary? Replay just this arrow and explain what could go wrong without it."), Optional.empty(), Optional.of(moment));
            GuideLesson answer = run(agent, scratch, directory, "answer", new GuideTurn(ask, sources, Optional.of(expanded), ImmutableList.of()));
            assertThat(answer.exchanges().getLast().action()).isEqualTo("replay");
            assertThat(answer.exchanges().getLast().focus()).containsExactly(arrow);
            GuideRequest follow = new GuideRequest(UUID.randomUUID(), 3, "ask", Optional.empty(),
                    Optional.of("I still don't get it. Show me a smaller example with two name tags in a new diagram. Can equal names keep different spellings?"),
                    Optional.of(ask.requestId().toString()), Optional.of(moment));
            GuideLesson detour = run(agent, scratch, directory, "detour", new GuideTurn(follow, sources, Optional.of(answer), ImmutableList.of()));
            assertThat(detour.exchanges().getLast().action()).isEqualTo("detour");
            assertThat(detour.exchanges().getLast().scene()).isPresent();
            assertThat(detour.moment()).contains(moment);
            assertThat(detour.scenes()).isEqualTo(expanded.scenes());
        }
    }

    private static GuideLesson run(Agent agent, Path scratch, Path directory, String name, GuideTurn turn)
            throws IOException, InterruptedException
    {
        String prompt = turn.prompt();
        SessionOptions.Builder options = GuideTeacher.configure(SessionOptions.in(Files.createDirectory(scratch.resolve(name))), turn);
        Optional.ofNullable(System.getProperty("guide.model")).ifPresent(options::model);
        try (Session session = agent.startSession(options.build())) {
            TurnResult result = session.start(Input.text(prompt), TurnOptions.defaults().withTimeLimit(Duration.ofMinutes(6)), _ -> {}).await();
            assertThat(result).isInstanceOf(TurnResult.Completed.class);
            GuideLesson lesson = turn.accepted();
            Files.writeString(directory.resolve(name + ".json"), GuideJson.encode(lesson));
            return lesson;
        }
    }

    private record Patch(String title, String description, String head, Optional<String> base, List<DiffFile> files) {}
}
