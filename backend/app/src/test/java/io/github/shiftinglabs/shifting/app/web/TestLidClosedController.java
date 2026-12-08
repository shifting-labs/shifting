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

import io.github.shiftinglabs.shifting.app.power.LidClosed;
import io.github.shiftinglabs.shifting.app.power.LidClosedService;
import io.github.shiftinglabs.shifting.app.power.LidClosedStatus;
import io.github.shiftinglabs.shifting.app.power.LidClosedStatus.Stop;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;

import java.util.OptionalInt;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup;

class TestLidClosedController
{
    private final LidClosedService service = mock(LidClosedService.class);
    private final MockMvc mvc = standaloneSetup(new LidClosedController(service)).setControllerAdvice(new GlobalExceptionHandler())
            .setMessageConverters(new MappingJackson2HttpMessageConverter(Jackson2ObjectMapperBuilder.json().build()))
            .build();

    @Test
    void statusReadsAsTheRendererParsesIt()
            throws Exception
    {
        when(service.status()).thenReturn(new LidClosedStatus(LidClosed.FINISH_TASKS, true, true, Stop.NONE, OptionalInt.empty(), 2));

        mvc.perform(get("/api/lid-closed"))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"mode":"FINISH_TASKS","permitted":true,"holding":true,"stoppedBy":"NONE","batteryPercent":null,"runningTasks":2}
                        """, true));
    }

    @Test
    void savingAModeAnswersTheStatusWithTheBatteryThatStoppedIt()
            throws Exception
    {
        when(service.mode(LidClosed.STAY_AWAKE)).thenReturn(new LidClosedStatus(LidClosed.STAY_AWAKE, true, false, Stop.BATTERY, OptionalInt.of(18), 0));

        mvc.perform(put("/api/lid-closed").contentType(MediaType.APPLICATION_JSON).content("{\"mode\":\"STAY_AWAKE\"}"))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"mode":"STAY_AWAKE","permitted":true,"holding":false,"stoppedBy":"BATTERY","batteryPercent":18,"runningTasks":0}
                        """, true));
    }

    @Test
    void anUnknownModeIsRefused()
            throws Exception
    {
        mvc.perform(put("/api/lid-closed").contentType(MediaType.APPLICATION_JSON).content("{\"mode\":\"NAP\"}")).andExpect(status().is4xxClientError());
        mvc.perform(put("/api/lid-closed").contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().is4xxClientError());
        verifyNoInteractions(service);
    }
}
