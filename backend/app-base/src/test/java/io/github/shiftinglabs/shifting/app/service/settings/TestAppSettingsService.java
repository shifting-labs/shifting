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
import io.github.shiftinglabs.shifting.agent.core.AutomationLevel;
import io.github.shiftinglabs.shifting.agent.core.DevelopmentAutomation;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentUnavailableException;
import io.github.shiftinglabs.shifting.app.agent.runtime.LaneAgents;
import io.github.shiftinglabs.shifting.app.service.InMemoryAppSettingsStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Clock;
import java.time.Duration;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class TestAppSettingsService
{
    private final InMemoryAppSettingsStore store = new InMemoryAppSettingsStore();
    private final LaneAgents lanes = mock(LaneAgents.class);
    private final AppSettingsService settings = new AppSettingsService(store, new ObjectMapper().findAndRegisterModules(), Clock.systemUTC(), lanes);

    @Test
    void automationDefaultsInheritTheDevelopmentAgentWithoutWritingSettings()
    {
        assertThat(settings.developmentAutomation()).isEqualTo(DevelopmentAutomation.DEFAULT);
        assertThat(settings.developmentAutomation().ciLaneId()).isEmpty();
        assertThat(store.snapshot()).isEmpty();
        verifyNoInteractions(lanes);
    }

    @Test
    void setupKeepsExistingChoicesAndStartsFreshInstallsAtDraftPr()
    {
        settings.initializeAutomation(false);
        assertThat(settings.developmentAutomation()).isEqualTo(new DevelopmentAutomation(true, AutomationLevel.DRAFT_PR, Optional.empty()));
        settings.initializeAutomation(true);
        assertThat(settings.developmentAutomation().autoCiFix()).isFalse();

        store.delete("agent.developmentAutomation");
        settings.initializeAutomation(true);
        assertThat(settings.developmentAutomation()).isEqualTo(new DevelopmentAutomation(true, AutomationLevel.CI_FIX, Optional.empty()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"claude", "codex"})
    void automationRoundTripsTheLevelAndExplicitCiRepairAgent(String laneId)
    {
        AgentLaneId lane = new AgentLaneId(laneId);
        DevelopmentAutomation chosen = new DevelopmentAutomation(false, AutomationLevel.CI_FIX, Optional.of(lane));

        settings.saveDevelopmentAutomation(chosen);

        assertThat(settings.developmentAutomation()).isEqualTo(chosen.forDevelopment());
        assertThat(store.snapshot()).containsKey("agent.developmentAutomation");
        // A person's tasks publish at least a draft pull request, so Commit alone is saved as Draft PR.
        settings.saveDevelopmentAutomation(DevelopmentAutomation.LOCAL_ONLY);
        assertThat(settings.developmentAutomation()).isEqualTo(DevelopmentAutomation.DEFAULT);
    }

    @Test
    void savedCommitOnlyChoiceReadsAsDraftPrThatCommits()
    {
        store.put("agent.developmentAutomation", "{\"autoCommit\":false,\"autoDraftPr\":false,\"autoCiFix\":false,\"ciLaneId\":null,\"reviewSummary\":false}");
        assertThat(settings.developmentAutomation()).isEqualTo(new DevelopmentAutomation(true, AutomationLevel.DRAFT_PR, Optional.empty()));
        store.put("agent.developmentAutomation", "{\"autoCommit\":true,\"level\":\"COMMIT\",\"ciLaneId\":null}");
        assertThat(settings.developmentAutomation()).isEqualTo(DevelopmentAutomation.DEFAULT);
    }

    @Test
    void automationRejectsAnUnknownCiLaneAndCorruptStorageWithoutEnablingDefaults()
    {
        AgentLaneId lane = new AgentLaneId("removed");
        when(lanes.require(lane)).thenThrow(new AgentUnavailableException("This agent lane was removed"));
        assertThatThrownBy(() -> settings.saveDevelopmentAutomation(new DevelopmentAutomation(true, AutomationLevel.CI_FIX, Optional.of(lane))))
                .isInstanceOf(AgentUnavailableException.class).hasMessageContaining("was removed");
        assertThat(store.snapshot()).isEmpty();
        store.put("agent.developmentAutomation", "{\"autoCommit\":true}");
        assertThatThrownBy(settings::developmentAutomation).isInstanceOf(IllegalStateException.class);
        store.put("agent.developmentAutomation", "{\"autoCommit\":true,\"autoDraftPr\":true,\"autoCiFix\":true,\"ciLaneId\":null}");
        assertThat(settings.developmentAutomation()).isEqualTo(new DevelopmentAutomation(true, AutomationLevel.CI_FIX, Optional.empty()));
    }

    @Test
    void preferencesDefaultAndRoundTripAsOneRow()
    {
        assertThat(settings.preferences()).isEqualTo(AppPreferences.DEFAULT);
        assertThat(settings.taskRuntimeRetention()).isEqualTo(Duration.ofDays(7));
        assertThat(settings.recentRetentionDays()).isEqualTo(14);

        settings.savePreferences(new AppPreferences(30, 21, AppTheme.LIGHT, 30, 120, 5));

        assertThat(settings.taskRuntimeRetention()).isEqualTo(Duration.ofDays(30));
        assertThat(settings.recentRetentionDays()).isEqualTo(21);
        assertThat(settings.preferences().focusWindowDays()).isEqualTo(5);
        assertThat(store.snapshot()).containsKey("app.preferences");
        assertThat(store.get("app.preferences").orElseThrow()).doesNotContain("refreshIntervalMinutes");
    }

    @Test
    void oldPreferencesKeepTheirValuesAndDefaultToThirtyWarmPullRequestsAnHourBeforeMergingAndTwoFocusDays()
    {
        store.put("app.preferences", "{\"taskRetentionDays\":30,\"recentRetentionDays\":21,\"refreshIntervalMinutes\":15,\"theme\":\"LIGHT\"}");
        assertThat(settings.preferences()).isEqualTo(new AppPreferences(30, 21, AppTheme.LIGHT, 30, 60, 2));
    }

    @Test
    void smallerWarmCountRoundTripsAndInvalidCountsAreRejected()
    {
        AppPreferences fewer = new AppPreferences(7, 14, AppTheme.SYSTEM, 10, 0, 2);
        settings.savePreferences(fewer);
        assertThat(settings.preferences()).isEqualTo(fewer);
        assertThatThrownBy(() -> new AppPreferences(7, 14, AppTheme.SYSTEM, 11, 60, 2))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("prWarmCount");
        assertThatThrownBy(() -> new AppPreferences(7, 14, AppTheme.SYSTEM, 10, 45, 2))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("autoMergeDelayMinutes");
        assertThatThrownBy(() -> new AppPreferences(7, 14, AppTheme.SYSTEM, 10, 60, 8)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("focusWindowDays");
    }

    @Test
    void anUnreadableOrOutOfRangePreferenceRowFallsBackToTheDefault()
    {
        store.put("app.preferences", "{\"taskRetentionDays\":0,\"recentRetentionDays\":14,\"refreshIntervalMinutes\":6,\"theme\":\"SYSTEM\"}");

        assertThat(settings.preferences()).isEqualTo(AppPreferences.DEFAULT);

        store.put("app.preferences", "not json");

        assertThat(settings.preferences()).isEqualTo(AppPreferences.DEFAULT);
    }
}
