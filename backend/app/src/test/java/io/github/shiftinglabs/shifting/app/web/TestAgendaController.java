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

import io.github.shiftinglabs.shifting.app.agenda.AgendaRecaps;
import io.github.shiftinglabs.shifting.app.agenda.AgendaService;
import io.github.shiftinglabs.shifting.app.agenda.AgendaSettings;
import io.github.shiftinglabs.shifting.app.agenda.AimParts;
import io.github.shiftinglabs.shifting.app.agenda.Lessons;
import io.github.shiftinglabs.shifting.app.agenda.Plans;
import io.github.shiftinglabs.shifting.app.agenda.QueueFixes;
import io.github.shiftinglabs.shifting.app.home.PullDecisions;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup;

class TestAgendaController
{
    private final QueueFixes fixes = mock(QueueFixes.class);
    private final PullDecisions pulls = mock(PullDecisions.class);
    private final MockMvc http = standaloneSetup(new AgendaController(mock(AgendaService.class), mock(AgendaRecaps.class), mock(AgendaSettings.class), mock(Lessons.class), fixes,
            pulls, mock(Plans.class), mock(AimParts.class)))
            .setControllerAdvice(new GlobalExceptionHandler())
            .setMessageConverters(new MappingJackson2HttpMessageConverter(Jackson2ObjectMapperBuilder.json().build()))
            .build();

    @Test
    void aFixTakesTheUsersOwnWordsWhenTheyTypedSome()
            throws Exception
    {
        http.perform(post("/api/agenda/today/fix").contentType(MediaType.APPLICATION_JSON).content("""
                {"ref": "pr:owner/repo#612", "words": "Only the linux build"}
                """)).andExpect(status().isOk());
        http.perform(post("/api/agenda/today/fix").contentType(MediaType.APPLICATION_JSON).content("""
                {"ref": "pr:owner/repo#613"}
                """)).andExpect(status().isOk());

        verify(fixes).fix("pr:owner/repo#612", Optional.of("Only the linux build"), Optional.empty());
        verify(fixes).fix("pr:owner/repo#613", Optional.empty(), Optional.empty());
    }

    @Test
    void aFixCarriesTheAnswerToItsTasksOpenQuestion()
            throws Exception
    {
        when(pulls.questionNote("pr:owner/repo#612", Optional.of("Keep it"))).thenReturn(Optional.of("You asked: “Keep the flag?” The user answers: Keep it"));
        http.perform(post("/api/agenda/today/fix").contentType(MediaType.APPLICATION_JSON).content("""
                {"ref": "pr:owner/repo#612", "answer": "Keep it"}
                """)).andExpect(status().isOk());

        verify(fixes).fix("pr:owner/repo#612", Optional.empty(), Optional.of("You asked: “Keep the flag?” The user answers: Keep it"));
    }

    @Test
    void gotItClearsWhatTheCardStoodForFirst()
            throws Exception
    {
        http.perform(post("/api/agenda/today/got-it").contentType(MediaType.APPLICATION_JSON).content("""
                {"ref": "pr:owner/repo#612"}
                """)).andExpect(status().isOk());

        verify(pulls).dismissRest("wait:pr:owner/repo#612", "wait:pr:owner/repo#612");
    }

    @Test
    void refusesBlankWords()
            throws Exception
    {
        http.perform(post("/api/agenda/today/fix").contentType(MediaType.APPLICATION_JSON).content("""
                {"ref": "pr:owner/repo#612", "words": "   "}
                """)).andExpect(status().isBadRequest());

        verify(fixes, never()).fix(any(), any(), any());
    }
}
