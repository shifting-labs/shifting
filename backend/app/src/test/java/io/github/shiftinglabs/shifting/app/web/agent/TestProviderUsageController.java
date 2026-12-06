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

import io.github.shiftinglabs.shifting.app.service.settings.ProviderUsageService;
import io.github.shiftinglabs.shifting.app.service.settings.TokenUsageService;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class TestProviderUsageController
{
    @Test
    void readsTokensInTheGivenZoneAndRejectsAnUnknownOne()
    {
        TokenUsageService tokens = mock(TokenUsageService.class);
        ProviderUsageController controller = new ProviderUsageController(mock(ProviderUsageService.class), tokens);

        controller.tokens("Asia/Shanghai");

        verify(tokens).tokens(ZoneId.of("Asia/Shanghai"));
        assertThatThrownBy(() -> controller.tokens("Nowhere/City"))
                .isInstanceOfSatisfying(ResponseStatusException.class, failure -> assertThat(failure.getStatusCode().value()).isEqualTo(400));
        assertThatThrownBy(() -> controller.tokens("!!")).isInstanceOf(ResponseStatusException.class);
    }
}
