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
import com.fasterxml.jackson.datatype.jdk8.Jdk8Module;
import io.github.shiftinglabs.shifting.agent.core.AutomationLevel;
import io.github.shiftinglabs.shifting.agent.core.DevelopmentAutomation;
import io.github.shiftinglabs.shifting.agent.spi.AgentCapabilities;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentProviderStatus;
import io.github.shiftinglabs.shifting.agent.spi.AgentUnavailableException;
import io.github.shiftinglabs.shifting.app.agent.runtime.LaneAgents;
import io.github.shiftinglabs.shifting.app.service.InMemoryAppSettingsStore;
import io.github.shiftinglabs.shifting.app.service.credentials.CredentialService;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TestSetupSettingsService
{
    private static final AgentLaneId LANE = new AgentLaneId("claude");

    private final InMemoryAppSettingsStore store = new InMemoryAppSettingsStore();
    private final ModelSettingsService models = mock(ModelSettingsService.class);
    private final ModelCatalogs catalogs = mock(ModelCatalogs.class);
    private final LaneAgents lanes = mock(LaneAgents.class);
    private final ObjectMapper mapper = new ObjectMapper().registerModule(new Jdk8Module());
    private final AppSettingsService appSettings = new AppSettingsService(store, mapper, Clock.systemUTC(), lanes);
    private final SetupSettingsService setup = new SetupSettingsService(store, appSettings, models, catalogs, lanes, mapper);

    @Test
    void newInstallResumesAfterSigningInAndNeverRestartsAfterCompletion()
    {
        setup.initialize();
        assertThat(setup.preferences()).isEqualTo(new SetupPreferences(SetupPreferences.Step.APPEARANCE, false));
        assertThat(appSettings.developmentAutomation()).isEqualTo(DevelopmentAutomation.DEFAULT);

        setup.save(new SetupPreferences(SetupPreferences.Step.GITHUB, false));
        store.put(CredentialService.GITHUB_ACCOUNT_SETTING, "7");
        SetupSettingsService restarted = new SetupSettingsService(store, appSettings, models, catalogs, lanes, mapper);
        restarted.initialize();
        assertThat(restarted.preferences()).isEqualTo(new SetupPreferences(SetupPreferences.Step.GITHUB, false));

        restarted.save(new SetupPreferences(SetupPreferences.Step.COMPLETE, false));
        store.delete(CredentialService.GITHUB_ACCOUNT_SETTING);
        assertThat(new SetupSettingsService(store, appSettings, models, catalogs, lanes, mapper).preferences())
                .isEqualTo(new SetupPreferences(SetupPreferences.Step.COMPLETE, false));
    }

    @Test
    void existingInstallKeepsAssistantAndPreviousAutomationDefaults()
    {
        store.put(CredentialService.GITHUB_ACCOUNT_SETTING, "7");
        setup.initialize();

        assertThat(setup.preferences()).isEqualTo(new SetupPreferences(SetupPreferences.Step.COMPLETE, true));
        assertThat(appSettings.developmentAutomation()).isEqualTo(new DevelopmentAutomation(true, AutomationLevel.CI_FIX, Optional.empty()));
    }

    @Test
    void initializationDoesNotReplaceSavedAutomationChoices()
    {
        DevelopmentAutomation saved = new DevelopmentAutomation(true, AutomationLevel.CI_FIX, Optional.empty());
        appSettings.saveDevelopmentAutomation(saved);
        store.put(CredentialService.GITHUB_ACCOUNT_SETTING, "7");

        setup.initialize();

        assertThat(appSettings.developmentAutomation()).isEqualTo(saved);
    }

    @Test
    void assistantEnablementRequiresAnAvailableGlobalModel()
    {
        readyAgent();
        SetupPreferences enabled = new SetupPreferences(SetupPreferences.Step.FEATURES, true);
        when(lanes.status(eq(LANE), any())).thenReturn(new AgentProviderStatus(LANE, AgentProviderStatus.Readiness.AUTHENTICATION_REQUIRED,
                Optional.empty(), "Sign in first", AgentCapabilities.none()));
        assertThatThrownBy(() -> setup.save(enabled)).isInstanceOf(AgentUnavailableException.class).hasMessageContaining("Sign in first");
        assertThat(setup.preferences().assistantEnabled()).isFalse();

        readyAgent();
        assertThat(setup.save(enabled)).isEqualTo(enabled);
        verify(models, atLeastOnce()).validateWorkspaceAccess("claude", Optional.empty());
    }

    @Test
    void enablingTrustsTheLastProviderCheckWhileRunsProbeAgain()
    {
        readyAgent();
        when(catalogs.lastCheckedReady(LANE)).thenReturn(true);

        assertThat(setup.save(new SetupPreferences(SetupPreferences.Step.FEATURES, true)).assistantEnabled()).isTrue();
        verify(lanes, never()).status(eq(LANE), any());

        setup.requireUsableDevelopmentAgent();
        verify(lanes).status(eq(LANE), any());
    }

    @Test
    void repositoryOnlyAccountCannotEnableGlobalFeatures()
    {
        readyAgent();
        doThrow(new AgentUnavailableException("Account belongs to a repository")).when(models).validateWorkspaceAccess("claude", Optional.empty());

        assertThatThrownBy(() -> setup.save(new SetupPreferences(SetupPreferences.Step.FEATURES, true)))
                .isInstanceOf(AgentUnavailableException.class).hasMessageContaining("repository");
        assertThat(setup.preferences().assistantEnabled()).isFalse();
    }

    @Test
    void losingTheProviderDoesNotResetConsentOrBlockDisablingAssistant()
    {
        readyAgent();
        setup.save(new SetupPreferences(SetupPreferences.Step.FEATURES, true));
        when(lanes.status(eq(LANE), any())).thenThrow(new AgentUnavailableException("Agent removed"));

        assertThat(setup.save(new SetupPreferences(SetupPreferences.Step.COMPLETE, true)).assistantEnabled()).isTrue();
        assertThat(setup.save(new SetupPreferences(SetupPreferences.Step.COMPLETE, false)).assistantEnabled()).isFalse();
    }

    private void readyAgent()
    {
        when(models.agentModel(AgentModelType.DEVELOPMENT, Optional.empty()))
                .thenReturn(new AgentModelSetting(AgentModelType.DEVELOPMENT, true, "claude", "Claude", "sonnet", "Sonnet", Optional.empty()));
        when(lanes.status(eq(LANE), any())).thenReturn(new AgentProviderStatus(LANE, AgentProviderStatus.Readiness.READY, Optional.empty(), "Ready", AgentCapabilities.none()));
    }
}
