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

import io.github.shiftinglabs.shifting.app.memory.MemoryLearning;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup;

class TestDailyLearningController
{
    private final MemoryLearning learning = mock(MemoryLearning.class);
    private final MockMvc mvc = standaloneSetup(new DailyLearningController(learning)).build();

    @Test
    void readsAndSavesTheDailyCap()
            throws Exception
    {
        when(learning.daily()).thenReturn(new MemoryLearning.Daily(1_000_000, 420_000));
        mvc.perform(get("/api/memory/daily-learning"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cap").value(1_000_000))
                .andExpect(jsonPath("$.usedToday").value(420_000));
        when(learning.saveCap(0)).thenReturn(new MemoryLearning.Daily(0, 420_000));
        mvc.perform(put("/api/memory/daily-learning").contentType(MediaType.APPLICATION_JSON).content("{\"cap\":0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cap").value(0));
        verify(learning).saveCap(0);
        mvc.perform(put("/api/memory/daily-learning").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
    }
}
