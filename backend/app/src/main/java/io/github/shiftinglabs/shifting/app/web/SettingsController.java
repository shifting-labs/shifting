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

import io.github.shiftinglabs.shifting.app.service.settings.AgentModelType;
import io.github.shiftinglabs.shifting.app.service.settings.AppPreferences;
import io.github.shiftinglabs.shifting.app.service.settings.AppSettingsService;
import io.github.shiftinglabs.shifting.app.service.settings.CliAccount;
import io.github.shiftinglabs.shifting.app.service.settings.CodexAccount;
import io.github.shiftinglabs.shifting.app.service.settings.ModelCatalogs;
import io.github.shiftinglabs.shifting.app.service.settings.ModelSettingsService;
import io.github.shiftinglabs.shifting.app.service.settings.ModelSettingsService.ModelSettings;
import io.github.shiftinglabs.shifting.app.service.settings.QuietHours;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static java.util.Objects.requireNonNull;

@RestController
@RequestMapping("/api/settings")
public class SettingsController
{
    private final ModelSettingsService models;
    private final ModelCatalogs catalogs;
    private final AppSettingsService settings;
    private final WorkspaceStore workspaces;

    public SettingsController(ModelSettingsService models, ModelCatalogs catalogs, AppSettingsService settings, WorkspaceStore workspaces)
    {
        this.models = requireNonNull(models, "models is null");
        this.catalogs = requireNonNull(catalogs, "catalogs is null");
        this.settings = requireNonNull(settings, "settings is null");
        this.workspaces = requireNonNull(workspaces, "workspaces is null");
    }

    /**
     * @param workspaceId resolves each agent type through that workspace's
     * overrides, so a composer opened inside a workspace is seeded with the
     * model its next task will actually launch with.
     */
    @GetMapping("/models")
    public ModelSettings models(@RequestParam Optional<String> workspaceId)
    {
        return models.get(workspaceId);
    }

    @PostMapping("/models/refresh")
    public ModelSettings refreshModels(@RequestParam(defaultValue = "false") boolean force, @RequestParam Optional<String> workspaceId)
    {
        catalogs.refreshCatalogs(force);
        return models.get(workspaceId);
    }

    @PutMapping("/models/agents/{type}")
    public ModelSettings setAgentModel(@PathVariable AgentModelType type, @RequestBody SelectionRequest request)
    {
        models.setAgentModel(type, request.configId(), request.model(), request.effort());
        return models.get();
    }

    /** Clears the type's stored value so it inherits again: Review from Development, Development from the catalog. */
    @DeleteMapping("/models/agents/{type}")
    public ModelSettings clearAgentModel(@PathVariable AgentModelType type)
    {
        models.clearAgentModel(type);
        return models.get();
    }

    @PostMapping("/api-keys")
    public ModelSettings addApiKey(@RequestBody ApiKeyRequest request)
    {
        checkText(request.key(), "key");
        return models.addApiKey(request.provider(), request.alias(), request.key());
    }

    @PostMapping("/claude-accounts")
    public ModelSettings addClaudeAccount(@RequestBody AccountRequest request)
    {
        Optional<String> workspaceId = checkAccount(request);
        return added(models.addClaudeAccount(request.label(), request.email(), workspaceId), workspaceId);
    }

    @PostMapping("/claude-accounts/gateway")
    public ModelSettings addClaudeGateway(@RequestBody GatewayRequest request)
    {
        Optional<String> workspaceId = checkGateway(request);
        return added(models.addClaudeGateway(request.label(), request.gatewayUrl(), request.token(), workspaceId), workspaceId);
    }

    @PostMapping("/codex-accounts")
    public ModelSettings addCodexAccount(@RequestBody AccountRequest request)
    {
        Optional<String> workspaceId = checkAccount(request);
        return added(models.addCodexAccount(request.label(), request.email(), workspaceId), workspaceId);
    }

    @PostMapping("/codex-accounts/gateway")
    public ModelSettings addCodexGateway(@RequestBody GatewayRequest request)
    {
        Optional<String> workspaceId = checkGateway(request);
        CodexAccount account = models.addCodexGateway(request.label(), request.gatewayUrl(), request.token(), workspaceId);
        catalogs.checkNewLane(account.laneId());
        models.selectAccount(account);
        return models.get(workspaceId);
    }

    @PostMapping("/antigravity-accounts")
    public ModelSettings addAntigravityAccount(@RequestBody AntigravityAccountRequest request)
    {
        checkText(request.label(), "account name");
        Optional<String> workspaceId = requestedWorkspace(request.workspaceId());
        return added(models.addAntigravityAccount(request.label(), workspaceId), workspaceId);
    }

    @PutMapping("/antigravity-accounts/{id}/workspace")
    public ModelSettings restrictAntigravityAccount(@PathVariable String id, @RequestBody AccountWorkspaceRequest request)
    {
        requireWorkspace(request.workspaceId());
        models.restrictAntigravityAccount(id, request.workspaceId());
        return models.get(Optional.of(request.workspaceId()));
    }

    @DeleteMapping("/antigravity-accounts/{id}")
    public ModelSettings removeAntigravityAccount(@PathVariable String id)
    {
        models.removeAntigravityAccount(id);
        return models.get();
    }

    private Optional<String> checkAccount(AccountRequest request)
    {
        checkText(request.label(), "account name");
        checkText(request.email(), "account email");
        return requestedWorkspace(request.workspaceId());
    }

    private Optional<String> checkGateway(GatewayRequest request)
    {
        checkText(request.label(), "account name");
        checkText(request.gatewayUrl(), "gateway URL");
        checkText(request.token(), "gateway token");
        return requestedWorkspace(request.workspaceId());
    }

    private Optional<String> requestedWorkspace(Optional<String> workspaceId)
    {
        workspaceId.ifPresent(this::requireWorkspace);
        return workspaceId;
    }

    private ModelSettings added(CliAccount account, Optional<String> workspaceId)
    {
        // After the account's transaction commits, so the check never holds the database connection.
        catalogs.checkNewLane(account.laneId());
        return models.get(workspaceId);
    }

    @PutMapping("/codex-accounts/{id}/workspace")
    public ModelSettings restrictCodexAccount(@PathVariable String id, @RequestBody AccountWorkspaceRequest request)
    {
        requireWorkspace(request.workspaceId());
        models.restrictCodexAccount(id, request.workspaceId());
        return models.get(Optional.of(request.workspaceId()));
    }

    @DeleteMapping("/codex-accounts/{id}")
    public ModelSettings removeCodexAccount(@PathVariable String id)
    {
        models.removeCodexAccount(id);
        return models.get();
    }

    @PutMapping("/claude-accounts/{id}/workspace")
    public ModelSettings restrictClaudeAccount(@PathVariable String id, @RequestBody AccountWorkspaceRequest request)
    {
        requireWorkspace(request.workspaceId());
        models.restrictClaudeAccount(id, request.workspaceId());
        return models.get(Optional.of(request.workspaceId()));
    }

    private void requireWorkspace(String workspaceId)
    {
        checkText(workspaceId, "workspaceId");
        checkArgument(workspaces.findById(workspaceId).isPresent(), "Unknown workspace");
    }

    @DeleteMapping("/api-keys/{alias}")
    public ModelSettings removeApiKey(@PathVariable String alias)
    {
        return models.removeApiKey(alias);
    }

    @DeleteMapping("/claude-accounts/{id}")
    public ModelSettings removeClaudeAccount(@PathVariable String id)
    {
        // Settings already hide a removed account's lane, so nothing needs checking again.
        models.removeClaudeAccount(id);
        return models.get();
    }

    @GetMapping("/app")
    public AppPreferences preferences()
    {
        return settings.preferences();
    }

    @PutMapping("/app")
    public AppPreferences savePreferences(@RequestBody AppPreferences request)
    {
        return settings.savePreferences(request);
    }

    @GetMapping("/development-automation")
    public DevelopmentAutomationDto developmentAutomation()
    {
        return DevelopmentAutomationDto.from(settings.developmentAutomation());
    }

    @PutMapping("/development-automation")
    public DevelopmentAutomationDto saveDevelopmentAutomation(@RequestBody DevelopmentAutomationDto request)
    {
        return DevelopmentAutomationDto.from(settings.saveDevelopmentAutomation(request.toDomain()));
    }

    @GetMapping("/quiet-hours")
    public QuietHours quietHours()
    {
        return settings.quietHours();
    }

    @PutMapping("/quiet-hours")
    public QuietHours saveQuietHours(@RequestBody QuietHours request)
    {
        return settings.saveQuietHours(request);
    }

    public record SelectionRequest(String configId, String model, Optional<String> effort) {}

    public record ApiKeyRequest(String provider, String alias, String key) {}

    public record AccountRequest(String label, String email, Optional<String> workspaceId) {}

    public record GatewayRequest(String label, String gatewayUrl, String token, Optional<String> workspaceId) {}

    public record AntigravityAccountRequest(String label, Optional<String> workspaceId) {}

    public record AccountWorkspaceRequest(String workspaceId) {}
}
