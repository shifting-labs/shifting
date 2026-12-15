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

import io.github.shiftinglabs.shifting.app.guide.GuideMoment;
import io.github.shiftinglabs.shifting.app.guide.GuideRequest;
import io.github.shiftinglabs.shifting.app.guide.GuideService;
import io.github.shiftinglabs.shifting.app.guide.GuideService.Subject;
import io.github.shiftinglabs.shifting.app.guide.GuideView;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Optional;
import java.util.UUID;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup;

class TestGuideController
{
    private static final Subject SUBJECT = new Subject("active", "owner/project", 7, "a".repeat(40));
    private static final String URL = "/api/workspaces/active/guides?repo=owner/project&number=7&head=" + SUBJECT.head();
    private static final UUID REQUEST = UUID.randomUUID();
    private static final GuideView IDLE = new GuideView(0, Optional.empty(), Optional.empty(), Optional.empty());

    private final GuideService guides = mock(GuideService.class);
    private final MockMvc http = standaloneSetup(new GuideController(guides)).setControllerAdvice(new GlobalExceptionHandler()).build();

    @Test
    void opensPollsAndStopsOnTheWorkspaceAndRevisionInTheRoute()
            throws Exception
    {
        GuideView running = new GuideView(0, Optional.empty(), Optional.of(REQUEST), Optional.empty());
        when(guides.start(SUBJECT, new GuideRequest(REQUEST, 0, "open", Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty()))).thenReturn(running);
        when(guides.view(SUBJECT)).thenReturn(running);
        when(guides.stop(SUBJECT, REQUEST)).thenReturn(IDLE);

        http.perform(post(URL).contentType(MediaType.APPLICATION_JSON).content("""
                {"requestId":"%s","version":0,"action":"open"}
                """.formatted(REQUEST)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.running").value(REQUEST.toString()));
        http.perform(get(URL).param("workspaceId", "another"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.running").value(REQUEST.toString()));
        http.perform(delete(URL).param("requestId", REQUEST.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(0))
                .andExpect(jsonPath("$.running").isEmpty());
    }

    @Test
    void bindsTheSelectedLineAndFractionalPlaybackPositionAndAllowsRecallWithoutAMoment()
            throws Exception
    {
        GuideMoment moment = new GuideMoment("routing", "redirect", 0.72, Optional.of("arrow"), Optional.of("code"), Optional.of(23), Optional.empty());
        http.perform(post(URL).contentType(MediaType.APPLICATION_JSON).content("""
                {"requestId":"%s","version":3,"action":"ask","question":"Why here?",
                 "moment":{"scene":"routing","cue":"redirect","progress":0.72,"selected":"arrow","source":"code","line":23}}
                """.formatted(REQUEST)))
                .andExpect(status().isOk());
        verify(guides).start(SUBJECT, new GuideRequest(REQUEST, 3, "ask", Optional.empty(), Optional.of("Why here?"), Optional.empty(), Optional.of(moment)));

        http.perform(put(URL).contentType(MediaType.APPLICATION_JSON).content("""
                {"version":4,"recall":"Keep both outputs","moment":{"scene":"routing","cue":"redirect","progress":0.72,"selected":"arrow","source":"code","line":23}}
                """)).andExpect(status().isOk());
        verify(guides).remember(SUBJECT, 4, "Keep both outputs", Optional.of(moment), Optional.empty());

        http.perform(put(URL).contentType(MediaType.APPLICATION_JSON).content("""
                {"version":5,"recall":"Inspect the result"}
                """)).andExpect(status().isOk());
        verify(guides).remember(SUBJECT, 5, "Inspect the result", Optional.empty(), Optional.empty());
    }

    @Test
    void rejectsUnpinnedReadsAndInvalidPlaybackPositionsBeforeCallingTheService()
            throws Exception
    {
        http.perform(get("/api/workspaces/active/guides?repo=owner/project&number=7")).andExpect(status().isBadRequest());
        http.perform(put(URL).contentType(MediaType.APPLICATION_JSON).content("""
                {"version":4,"recall":"Review","moment":{"scene":"routing","cue":"redirect","progress":1.5}}
                """)).andExpect(status().isBadRequest());
        verifyNoInteractions(guides);
    }
}
