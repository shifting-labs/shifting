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
package io.github.shiftinglabs.shifting.remote.server;

import io.github.shiftinglabs.shifting.remote.server.repository.AccountRepository;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TestDailyCounts
{
    @Test
    void countsADayThenStartsAgain()
    {
        AccountRepository accounts = mock(AccountRepository.class);
        when(accounts.count()).thenReturn(3L);
        DailyCounts counts = new DailyCounts(accounts);
        UUID mac = UUID.randomUUID();
        counts.connected(mac);
        counts.connected(mac);
        counts.connected(UUID.randomUUID());
        for (int index = 0; index < 3; index++) {
            counts.message("a");
        }
        counts.push("a");
        counts.message("b");
        for (int index = 0; index < 5; index++) {
            counts.push("c");
        }
        counts.minute(12, 90_000);
        counts.minute(7, 4_096);
        assertThat(counts.today()).isEqualTo("Today: 3 accounts, 2 devices connected, 4 messages, 6 pushes; busiest, messages/pushes: c 0/5, a 3/1, b 1/0; " +
                "most from one device in a minute: 12 messages, 87 KB");

        counts.log();
        assertThat(counts.today()).isEqualTo("Today: 3 accounts, 0 devices connected, 0 messages, 0 pushes; busiest, messages/pushes: none; " +
                "most from one device in a minute: 0 messages, 0 KB");
    }
}
