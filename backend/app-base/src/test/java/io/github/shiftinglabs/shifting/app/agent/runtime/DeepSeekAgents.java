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
package io.github.shiftinglabs.shifting.app.agent.runtime;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.shiftinglabs.codej.Agent;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Real DeepSeek agents over a canned balance answer, for tests outside this package. */
public final class DeepSeekAgents
{
    private DeepSeekAgents() {}

    public static DeepSeekAgent answering(AgentLaneId lane, String balanceBody)
    {
        HttpClient client = mock(HttpClient.class);
        @SuppressWarnings("unchecked")
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body()).thenReturn(balanceBody);
        try {
            doReturn(response).when(client).send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class));
        }
        catch (Exception failure) {
            throw new AssertionError(failure);
        }
        return new DeepSeekAgent(lane, mock(Agent.class), () -> Optional.of("secret"), URI.create("https://deepseek.test/models"), client, new ObjectMapper());
    }
}
