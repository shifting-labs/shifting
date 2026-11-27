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
package io.github.shiftinglabs.shifting.app.story;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.agent.spi.AgentCapabilities;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentProviderStatus;
import io.github.shiftinglabs.shifting.app.agent.runtime.LaneAgents;
import io.github.shiftinglabs.shifting.app.artifact.ArtifactService;
import io.github.shiftinglabs.shifting.app.service.ai.TextOnlyHelper;
import io.github.shiftinglabs.shifting.app.service.settings.AgentModelSetting;
import io.github.shiftinglabs.shifting.app.service.settings.AgentModelType;
import io.github.shiftinglabs.shifting.app.service.settings.ModelSettingsService;
import io.github.shiftinglabs.shifting.core.domain.Gain;
import io.github.shiftinglabs.shifting.core.domain.Story;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TestStoryWriter
{
    private static final ZoneId ZONE = ZoneId.systemDefault();
    private static final String COMMIT = "a".repeat(40);
    private static final Story STORY = new Story("change:owner/repo#41", Story.Kind.CHANGE, ImmutableList.of(new Story.Item("owner/repo#41", "Push down LIKE predicates")),
            Story.State.DRAFT);
    private static final StoryFacts FACTS = new StoryFacts(Story.Kind.CHANGE, "Push down LIKE predicates", "owner/repo",
            ImmutableList.of(new StoryFacts.Item("owner/repo#41", "Push down LIKE predicates", at("2026-11-14T10:00"), 9, Optional.of(new Gain.Facts(640, 11, 2, 1)),
                    Optional.of("riley"))),
            ImmutableList.of(
                    new StoryFacts.Moment(at("2026-11-14T10:00"), StoryFacts.Kind.MERGED, "#41 merged", Optional.empty()),
                    new StoryFacts.Moment(at("2026-11-02T09:00"), StoryFacts.Kind.STARTED, "You started the pushdown task", Optional.empty()),
                    new StoryFacts.Moment(at("2026-11-04T15:00"), StoryFacts.Kind.ASKED, "You asked what other databases push down <for LIKE>",
                            Optional.of("Two connectors push LIKE down only with a known collation."))));

    private final ArtifactService artifacts = mock(ArtifactService.class);
    private final ModelSettingsService models = mock(ModelSettingsService.class);
    private final LaneAgents lanes = mock(LaneAgents.class);
    private final TextOnlyHelper textOnly = mock(TextOnlyHelper.class);
    private final StoryWriter writer = new StoryWriter(artifacts, models, lanes, textOnly);

    @Test
    void givesTheModelEachItemAndMomentOldestFirst()
    {
        String prompt = StoryWriter.prompt(FACTS);

        assertThat(prompt).contains(
                "- #41 Push down LIKE predicates: finished Nov 14, effort 9 of 14 (640 changed lines, 11 days open, 2 review rounds, 1 failed checks fixed); unblocked riley",
                "- Nov 4, asked: You asked what other databases push down <for LIKE> Then: Two connectors push LIKE down only with a known collation.");
        assertThat(prompt.indexOf("Nov 2, started")).isLessThan(prompt.indexOf("Nov 4, asked")).isLessThan(prompt.indexOf("Nov 14, merged"));
    }

    @Test
    void withoutAModelKeepsAPlainPageThatFollowsThePageRules()
    {
        when(models.agentModel(AgentModelType.DEVELOPMENT, Optional.of("ws1"))).thenThrow(new IllegalStateException("No model is set"));

        writer.write("ws1", COMMIT, STORY, FACTS);

        ArgumentCaptor<String> html = ArgumentCaptor.forClass(String.class);
        verify(artifacts).saveStory(eq("ws1"), eq("Push down LIKE predicates"), html.capture(), eq(COMMIT), eq(STORY));
        assertThat(ArtifactService.pageProblem("Push down LIKE predicates", html.getValue())).isEmpty();
        assertThat(html.getValue()).contains("<h2>Timeline</h2>", "<li><strong>Nov 2.</strong> You started the pushdown task</li>",
                "push down &lt;for LIKE&gt;", "<h2>What you learned</h2>");
    }

    @Test
    void keepsTheModelsPageWhenItFollowsTheRulesAndAPlainOneWhenItDoesNot()
    {
        when(models.agentModel(AgentModelType.DEVELOPMENT, Optional.of("ws1")))
                .thenReturn(new AgentModelSetting(AgentModelType.DEVELOPMENT, true, "claude", "Claude Code", "opus", "Opus 5.5", Optional.empty()));
        when(lanes.status(any(), any())).thenReturn(new AgentProviderStatus(AgentLaneId.CODEX_CLI, AgentProviderStatus.Readiness.READY, Optional.of("test"), "ready",
                AgentCapabilities.none()));
        String page = "<!doctype html><html><head><link rel=\"stylesheet\" href=\"theme.css\"></head><body><main><span class=\"eyebrow\">Story</span>"
                + "<h1>SQL Server <em>pushdown</em> &amp; joins</h1><aside class=\"in-short\"><p>Two weeks.</p></aside></main></body></html>";
        when(textOnly.answer(any(AgentModelSetting.class), anyString(), eq(StoryWriter.INSTRUCTIONS), anyString(), any(), eq("story"))).thenReturn("```html\n" + page + "\n```");

        writer.write("ws1", COMMIT, STORY, FACTS);

        verify(artifacts).saveStory("ws1", "SQL Server pushdown & joins", page, COMMIT, STORY);

        // A page reaching outside the reader is refused by the page rules, so the plain page is kept instead.
        when(textOnly.answer(any(AgentModelSetting.class), anyString(), eq(StoryWriter.INSTRUCTIONS), anyString(), any(), eq("story")))
                .thenReturn(page.replace("</main>", "<a href=\"https://example.com/pr/41\">#41</a></main>"));

        writer.write("ws1", COMMIT, STORY, FACTS);

        verify(artifacts).saveStory(eq("ws1"), eq("Push down LIKE predicates"), any(), eq(COMMIT), eq(STORY));
    }

    private static Instant at(String local)
    {
        return LocalDateTime.parse(local).atZone(ZONE).toInstant();
    }
}
