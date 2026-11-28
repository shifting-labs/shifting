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
package io.github.shiftinglabs.shifting.app.service.settings;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.shiftinglabs.shifting.app.service.InMemoryAppSettingsStore;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TestAntigravityAccounts
{
    @Test
    void keepsNamedProfilesAndTheirScopeAcrossRestart()
    {
        InMemoryAppSettingsStore store = new InMemoryAppSettingsStore();
        AntigravityAccounts accounts = new AntigravityAccounts(store, new ObjectMapper());
        AntigravityAccount work = accounts.add(" Work ", Optional.of("repository"));
        AntigravityAccount personal = accounts.add("Personal", Optional.empty());
        assertThat(work.label()).isEqualTo("Work");
        assertThat(work.laneId().value()).isEqualTo("antigravity-account-" + work.id());
        assertThat(work.laneId().usesAntigravity()).isTrue();
        assertThat(store.get("model.antigravityAccounts").orElseThrow()).doesNotContain("email", "gatewayUrl");

        AntigravityAccounts restarted = new AntigravityAccounts(store, new ObjectMapper());
        assertThat(restarted.list()).containsExactly(work, personal);
        assertThat(restarted.availableIn(work.laneId().value(), Optional.of("other"))).isFalse();
        assertThat(restarted.availableIn(personal.laneId().value(), Optional.of("other"))).isTrue();
        restarted.restrictToWorkspace(personal.laneId().value(), "repository");
        assertThat(restarted.find(personal.laneId().value()).orElseThrow().workspaceId()).contains("repository");
        assertThatThrownBy(() -> restarted.add("work", Optional.empty())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> restarted.add("Mail", "me@example.com", Optional.empty())).isInstanceOf(IllegalArgumentException.class);

        restarted.remove(work.id());
        assertThat(restarted.find(work.laneId().value())).isEmpty();
    }
}
