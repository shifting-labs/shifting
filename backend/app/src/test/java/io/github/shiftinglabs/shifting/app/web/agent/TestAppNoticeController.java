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
package io.github.shiftinglabs.shifting.app.web.agent;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.app.config.WriteVersion;
import io.github.shiftinglabs.shifting.app.discussion.ReviewFixService;
import io.github.shiftinglabs.shifting.app.home.PullDecisions;
import io.github.shiftinglabs.shifting.app.notices.AppNoticeService;
import io.github.shiftinglabs.shifting.app.notices.HomeNotices;
import io.github.shiftinglabs.shifting.app.service.InMemoryAppSettingsStore;
import io.github.shiftinglabs.shifting.app.service.epic.EpicNextWork;
import io.github.shiftinglabs.shifting.app.service.rules.AgentRuleService;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup;

class TestAppNoticeController
{
    @Test
    void answersUnchangedNoticesWithoutRebuildingThemUntilAWritePickOrCountdown()
            throws Exception
    {
        AppNoticeService notices = mock(AppNoticeService.class);
        EpicNextWork next = mock(EpicNextWork.class);
        WriteVersion writes = new WriteVersion();
        when(notices.alerts()).thenReturn(ImmutableList.of());
        AgentRuleService rules = mock(AgentRuleService.class);
        ReviewFixService reviewFixes = mock(ReviewFixService.class);
        HomeNotices home = new HomeNotices(notices, new InMemoryAppSettingsStore(), Clock.fixed(Instant.parse("2026-11-10T15:00:00Z"), ZoneOffset.UTC));
        PullDecisions pulls = mock(PullDecisions.class);
        when(pulls.quiet(any())).thenAnswer(call -> call.getArgument(0));
        var mvc = standaloneSetup(new AppNoticeController(home, pulls, writes, next, rules, reviewFixes)).build();

        String etag = mvc.perform(get("/agent/notices")).andExpect(status().isOk()).andExpect(content().json("[]"))
                .andReturn().getResponse().getHeader("ETag");
        mvc.perform(get("/agent/notices").header("If-None-Match", etag)).andExpect(status().isNotModified());
        // A running agent's log and the pull request sync write all day, and no notice shows them.
        writes.written("agent_event_outbox");
        writes.written("pr_detail");
        mvc.perform(get("/agent/notices").header("If-None-Match", etag)).andExpect(status().isNotModified());
        // A card the Assistant read, or a turn that looks stuck, is known only in memory.
        when(notices.unsaved()).thenReturn(1);
        etag = mvc.perform(get("/agent/notices").header("If-None-Match", etag)).andExpect(status().isOk()).andReturn().getResponse().getHeader("ETag");
        writes.written("agent_turn");
        String written = mvc.perform(get("/agent/notices").header("If-None-Match", etag)).andExpect(status().isOk())
                .andReturn().getResponse().getHeader("ETag");
        when(next.revision()).thenReturn(1L);
        String picked = mvc.perform(get("/agent/notices").header("If-None-Match", written)).andExpect(status().isOk()).andExpect(header().exists("ETag"))
                .andReturn().getResponse().getHeader("ETag");
        when(rules.revision()).thenReturn(1L);
        String ruled = mvc.perform(get("/agent/notices").header("If-None-Match", picked)).andExpect(status().isOk())
                .andReturn().getResponse().getHeader("ETag");
        // A held reply reaching its countdown changes no row.
        when(reviewFixes.revision()).thenReturn(1L);
        String counted = mvc.perform(get("/agent/notices").header("If-None-Match", ruled)).andExpect(status().isOk())
                .andReturn().getResponse().getHeader("ETag");
        // A clear is saved in app settings too.
        mvc.perform(post("/agent/notices/cleared").contentType(MediaType.APPLICATION_JSON).content("{\"id\":\"finished:1\"}")).andExpect(status().isOk());
        mvc.perform(get("/agent/notices").header("If-None-Match", counted)).andExpect(status().isOk());
        assertThat(home.cleared()).containsExactly("finished:1");
        verify(pulls, never()).dismissRest(any(), any());
        // A dismissed card also clears what it stood for on its pull request; an answered one leaves that to its answer.
        mvc.perform(post("/agent/notices/cleared").contentType(MediaType.APPLICATION_JSON).content("{\"id\":\"failed:1\",\"whole\":true}")).andExpect(status().isOk());
        verify(pulls).dismissRest("failed:1", "failed:1");

        verify(notices, times(9)).alerts();
    }
}
