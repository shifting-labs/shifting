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

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.codej.Model;
import io.github.shiftinglabs.shifting.agent.core.InvalidAgentRequestException;
import io.github.shiftinglabs.shifting.agent.spi.AgentCapabilities;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentProviderStatus;
import io.github.shiftinglabs.shifting.app.agent.runtime.LaneAgents;
import io.github.shiftinglabs.shifting.app.service.credentials.SecretMasker;
import io.github.shiftinglabs.shifting.app.service.settings.ModelCatalogs.Catalog;
import io.github.shiftinglabs.shifting.core.domain.ModelApiKey;
import io.github.shiftinglabs.shifting.core.store.AppSettingsStore;
import io.github.shiftinglabs.shifting.core.store.ModelApiKeyStore;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.agent.spi.AgentLaneId.DEEPSEEK_KEY_PREFIX;
import static java.util.Objects.requireNonNull;

/**
 * Model and credential configuration behind Settings: the model and effort
 * each agent type runs with, stored API keys, and per-workspace, per-type
 * overrides.
 *
 * <p>Resolution runs workspace override, then the global value for that agent
 * type, then — for Review only — the Development value, then the provider
 * catalog's own default. Every one of those fallbacks is applied here and
 * never written back, so "Review is the same as Development" stays an absent
 * row rather than a frozen copy.
 *
 * <p>Lane catalogs and the provider checks that fill them come from
 * {@link ModelCatalogs}; saved API keys get a fixed catalog here.
 */
@Service
public class ModelSettingsService
{
    public static final String WORKSPACE_AGENT_MODEL_PREFIX = "workspace.agentModel.";

    private static final String AGENT_MODEL_PREFIX = "model.agent.";
    private static final String API_KEY_ID_PREFIX = "key:";
    private static final Pattern ALIAS = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,63}");

    private static final Map<String, List<String>> KEY_PROVIDER_MODELS = ImmutableMap.of(
            "DeepSeek", ImmutableList.of("deepseek-flash", "deepseek-v4-pro"),
            "OpenAI", ImmutableList.of("gpt-5.2", "gpt-5.2-mini", "gpt-5.1"));

    private final ModelCatalogs catalogs;
    private final LaneAgents lanes;
    private final ModelApiKeyStore apiKeys;
    private final ClaudeAccounts claudeAccounts;
    private final CodexAccounts codexAccounts;
    private final AntigravityAccounts antigravityAccounts;
    private final AppSettingsStore settings;
    private final ObjectMapper mapper;
    private final Clock clock;

    public ModelSettingsService(
            ModelCatalogs catalogs,
            LaneAgents lanes,
            ModelApiKeyStore apiKeys,
            ClaudeAccounts claudeAccounts,
            CodexAccounts codexAccounts,
            AntigravityAccounts antigravityAccounts,
            AppSettingsStore settings,
            ObjectMapper mapper,
            Clock clock)
    {
        this.catalogs = requireNonNull(catalogs, "catalogs is null");
        this.lanes = requireNonNull(lanes, "lanes is null");
        this.apiKeys = requireNonNull(apiKeys, "apiKeys is null");
        this.codexAccounts = requireNonNull(codexAccounts, "codexAccounts is null");
        this.claudeAccounts = requireNonNull(claudeAccounts, "claudeAccounts is null");
        this.antigravityAccounts = requireNonNull(antigravityAccounts, "antigravityAccounts is null");
        this.settings = requireNonNull(settings, "settings is null");
        this.mapper = requireNonNull(mapper, "mapper is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    public ModelSettings get()
    {
        return get(Optional.empty());
    }

    public ModelSettings get(Optional<String> workspaceId)
    {
        requireNonNull(workspaceId, "workspaceId is null");
        List<Provider> providers = catalogs.providerStatuses().stream()
                .filter(status -> codexAccounts.availableIn(status.laneId().value(), workspaceId))
                .filter(status -> antigravityAccounts.availableIn(status.laneId().value(), workspaceId))
                .filter(status -> !status.laneId().value().startsWith(AgentLaneId.CLAUDE_ACCOUNT_PREFIX)
                        || claudeAccounts.find(status.laneId().value()).filter(account -> account.availableIn(workspaceId)).isPresent())
                .filter(status -> (!status.laneId().usesDeepSeekKey()
                        && !status.laneId().value().startsWith(AgentLaneId.CLAUDE_ACCOUNT_PREFIX))
                        || catalogs.cliCatalog(status.laneId().value()).isPresent())
                .map(this::provider)
                .collect(toImmutableList());
        List<ApiKey> keys = apiKeys.findAll().stream()
                // Gateway tokens belong to their CLI account, not the API keys list.
                .filter(key -> KEY_PROVIDER_MODELS.containsKey(key.provider()))
                .map(this::apiKey)
                .collect(toImmutableList());
        List<KeyProvider> keyProviders = KEY_PROVIDER_MODELS.entrySet().stream()
                .map(entry -> new KeyProvider(entry.getKey(), entry.getValue()))
                .collect(toImmutableList());
        // A repository's page lists only what a repository may override.
        List<AgentModelSetting> agents = (workspaceId.isPresent() ? workspaceTypes().stream() : Stream.of(AgentModelType.values()))
                .map(type -> agentModel(type, workspaceId))
                .collect(toImmutableList());
        return new ModelSettings(agents, providers, keys, keyProviders, catalogs.checkedAt());
    }

    public void validateWorkspaceAccess(String configId, Optional<String> workspaceId)
    {
        claudeAccounts.checkWorkspaceAccess(configId, workspaceId);
        codexAccounts.checkWorkspaceAccess(configId, workspaceId);
        antigravityAccounts.checkWorkspaceAccess(configId, workspaceId);
    }

    /** Validates a provider model selection without changing saved settings. */
    public void validateSelection(String configId, String model, Optional<String> effort, Optional<String> serviceTier)
    {
        ModelOption option = requireSelection(configId, model, effort);
        requireNonNull(serviceTier, "serviceTier is null")
                .ifPresent(value -> checkArgument(option.serviceTiers().stream().anyMatch(tier -> tier.id().equals(value)), "unknown service tier for %s: %s", configId, value));
    }

    /**
     * Refuses images for a model that does not advertise image input, so the catalog gates the
     * turn the same way it gates the composer's attach button.
     */
    public void requireImageInput(AgentLaneId laneId, Optional<String> selectedModel, List<String> mediaTypes)
    {
        String model = selectedModel.orElse("");
        boolean modelAccepted = catalogs.cliCatalog(laneId.value()).stream()
                .flatMap(catalog -> catalog.models().stream())
                .anyMatch(option -> option.id().equals(model) && option.acceptsImages());
        if (!modelAccepted) {
            throw new InvalidAgentRequestException("Model " + model + " does not accept images");
        }
        var supported = lanes.capabilities(laneId).attachmentMediaTypes();
        mediaTypes.stream()
                .filter(mediaType -> !supported.contains(mediaType))
                .findFirst()
                .ifPresent(mediaType -> {
                    throw new InvalidAgentRequestException("Provider " + laneId + " does not accept " + mediaType + " attachments");
                });
    }

    /**
     * The model one agent type runs with, with no workspace in play.
     *
     * <p>Falls back through the Development value and then the lane catalog's
     * own default, so a fresh install answers before anything has been chosen.
     */
    public AgentModelSetting agentModel(AgentModelType type)
    {
        requireNonNull(type, "type is null");
        Optional<StoredOverride> stored = readAgentModel(AGENT_MODEL_PREFIX + type.name());
        if (stored.isPresent()) {
            return resolve(type, true, stored.orElseThrow());
        }
        if (type != AgentModelType.DEVELOPMENT) {
            AgentModelSetting development = agentModel(AgentModelType.DEVELOPMENT);
            return new AgentModelSetting(type, false, development.configId(), development.label(), development.model(), development.modelLabel(), development.effort());
        }
        return catalogDefault(type);
    }

    /** The model one agent type runs with in one workspace: its override, else the global value. */
    public AgentModelSetting agentModel(AgentModelType type, Optional<String> workspaceId)
    {
        requireNonNull(type, "type is null");
        AgentModelSetting selected = requireNonNull(workspaceId, "workspaceId is null")
                .flatMap(id -> readAgentModel(workspaceKey(id, type)))
                .map(stored -> resolve(type, true, stored))
                .orElseGet(() -> {
                    AgentModelSetting global = agentModel(type);
                    return new AgentModelSetting(
                            type, workspaceId.isEmpty() && global.explicit(), global.configId(), global.label(), global.model(), global.modelLabel(), global.effort());
                });
        if (!codexAccounts.availableIn(selected.configId(), workspaceId)) {
            return new AgentModelSetting(type, selected.explicit(), selected.configId(), "Codex account unavailable", selected.model(), selected.modelLabel(), selected.effort());
        }
        if (!claudeAccounts.availableIn(selected.configId(), workspaceId)) {
            return new AgentModelSetting(type, selected.explicit(), selected.configId(), "Claude account unavailable", selected.model(), selected.modelLabel(), selected.effort());
        }
        if (!antigravityAccounts.availableIn(selected.configId(), workspaceId)) {
            return new AgentModelSetting(type, selected.explicit(), selected.configId(), "Antigravity account unavailable", selected.model(), selected.modelLabel(),
                    selected.effort());
        }
        return selected;
    }

    public AgentModelSetting setAgentModel(AgentModelType type, String configId, String model, Optional<String> effort)
    {
        requireNonNull(type, "type is null");
        validateWorkspaceAccess(configId, Optional.empty());
        requireAgentSelection(configId, model, effort);
        JsonSettings.write(settings, mapper, AGENT_MODEL_PREFIX + type.name(), new StoredOverride(configId, model, effort));
        return agentModel(type);
    }

    /** Clears the stored value so the type inherits again. */
    public AgentModelSetting clearAgentModel(AgentModelType type)
    {
        settings.delete(AGENT_MODEL_PREFIX + requireNonNull(type, "type is null").name());
        return agentModel(type);
    }

    public ModelSettings addApiKey(String provider, String alias, String secret)
    {
        checkArgument(KEY_PROVIDER_MODELS.containsKey(requireNonNull(provider, "provider is null")), "unknown API key provider: %s", provider);
        String trimmedAlias = requireNonNull(alias, "alias is null").trim();
        checkArgument(ALIAS.matcher(trimmedAlias).matches(), "Aliases use letters, digits, dots, dashes, or underscores.");
        checkArgument(apiKeys.findAll().stream().noneMatch(key -> key.alias().equals(trimmedAlias)), "An API key named %s already exists.", trimmedAlias);
        ModelApiKey key = new ModelApiKey(trimmedAlias, provider, SecretMasker.mask(secret), clock.instant());
        apiKeys.save(key, secret);
        // Only DeepSeek keys get an agent lane; the other providers have nothing to check.
        if (provider.equals("DeepSeek")) {
            catalogs.checkNewLane(new AgentLaneId(DEEPSEEK_KEY_PREFIX + key.id()));
        }
        return get();
    }

    public ModelSettings removeApiKey(String alias)
    {
        apiKeys.delete(requireNonNull(alias, "alias is null"));
        return get();
    }

    public AgentModelSetting setWorkspaceOverride(String workspaceId, AgentModelType type, String configId, String model, Optional<String> effort)
    {
        requireNonNull(workspaceId, "workspaceId is null");
        checkArgument(requireNonNull(type, "type is null").workspaceScoped(), "%s has no workspace override", type);
        validateWorkspaceAccess(configId, Optional.of(workspaceId));
        requireAgentSelection(configId, model, effort);
        JsonSettings.write(settings, mapper, workspaceKey(workspaceId, type), new StoredOverride(configId, model, effort));
        return agentModel(type, Optional.of(workspaceId));
    }

    @Transactional
    public ClaudeAccount addClaudeAccount(String label, String email, Optional<String> workspaceId)
    {
        ClaudeAccount account = claudeAccounts.add(label, email, workspaceId);
        workspaceId.ifPresent(id -> useAccount(id, account.laneId().value()));
        return account;
    }

    @Transactional
    public ClaudeAccount addClaudeGateway(String label, String gatewayUrl, String token, Optional<String> workspaceId)
    {
        ClaudeAccount account = addGateway(claudeAccounts, ClaudeAccounts.GATEWAY_TOKEN_PROVIDER, label, gatewayUrl, token, workspaceId);
        workspaceId.ifPresent(id -> useAccount(id, account.laneId().value()));
        return account;
    }

    /** Removes the account and any gateway token it owns. */
    @Transactional
    public void removeClaudeAccount(String id)
    {
        claudeAccounts.remove(id);
        apiKeys.delete(id);
    }

    @Transactional
    public void restrictClaudeAccount(String id, String workspaceId)
    {
        String laneId = AgentLaneId.CLAUDE_ACCOUNT_PREFIX + id;
        claudeAccounts.restrictToWorkspace(laneId, workspaceId);
        useAccount(workspaceId, laneId);
    }

    public CodexAccount addCodexAccount(String label, String email, Optional<String> workspaceId)
    {
        return codexAccounts.add(label, email, workspaceId);
    }

    @Transactional
    public CodexAccount addCodexGateway(String label, String gatewayUrl, String token, Optional<String> workspaceId)
    {
        return addGateway(codexAccounts, CodexAccounts.GATEWAY_TOKEN_PROVIDER, label, gatewayUrl, token, workspaceId);
    }

    private <A extends CliAccount> A addGateway(CliAccounts<A> accounts, String tokenProvider, String label, String gatewayUrl, String token, Optional<String> workspaceId)
    {
        A account = accounts.addGateway(label, gatewayUrl, workspaceId);
        apiKeys.save(new ModelApiKey(account.id(), account.id(), tokenProvider, SecretMasker.mask(token), clock.instant()), token);
        return account;
    }

    /** Selects a repository account once its models are known, as signing in discovers them. */
    public void selectAccount(CliAccount account)
    {
        if (catalogs.cliCatalog(account.laneId().value()).filter(catalog -> !catalog.models().isEmpty()).isPresent()) {
            account.workspaceId().ifPresent(id -> useAccount(id, account.laneId().value()));
        }
    }

    @Transactional
    public void removeCodexAccount(String id)
    {
        codexAccounts.remove(id);
        apiKeys.delete(id);
        catalogs.removeCatalog(AgentLaneId.CODEX_ACCOUNT_PREFIX + id);
    }

    @Transactional
    public void restrictCodexAccount(String id, String workspaceId)
    {
        String laneId = AgentLaneId.CODEX_ACCOUNT_PREFIX + id;
        codexAccounts.restrictToWorkspace(laneId, workspaceId);
        codexAccounts.find(laneId).ifPresent(this::selectAccount);
    }

    public AntigravityAccount addAntigravityAccount(String label, Optional<String> workspaceId)
    {
        return antigravityAccounts.add(label, workspaceId);
    }

    /** Removes the saved choice; the account's profile, with its sign-in and conversations, stays on disk. */
    public void removeAntigravityAccount(String id)
    {
        antigravityAccounts.remove(id);
        catalogs.removeCatalog(AgentLaneId.ANTIGRAVITY_ACCOUNT_PREFIX + id);
    }

    @Transactional
    public void restrictAntigravityAccount(String id, String workspaceId)
    {
        String laneId = AgentLaneId.ANTIGRAVITY_ACCOUNT_PREFIX + id;
        antigravityAccounts.restrictToWorkspace(laneId, workspaceId);
        antigravityAccounts.find(laneId).ifPresent(this::selectAccount);
    }

    private void useAccount(String workspaceId, String laneId)
    {
        Catalog catalog = requireCatalog(laneId);
        for (AgentModelType type : workspaceTypes()) {
            AgentModelSetting current = agentModel(type, Optional.of(workspaceId));
            ModelOption model = catalog.model(current.model()).orElseGet(() -> catalog.model(catalog.defaultModelId()).orElseThrow());
            Optional<String> effort = current.effort().filter(model.efforts()::contains).or(model::defaultEffort);
            setWorkspaceOverride(workspaceId, type, laneId, model.id(), effort);
        }
    }

    public AgentModelSetting clearWorkspaceOverride(String workspaceId, AgentModelType type)
    {
        settings.delete(workspaceKey(requireNonNull(workspaceId, "workspaceId is null"), requireNonNull(type, "type is null")));
        return agentModel(type, Optional.of(workspaceId));
    }

    /** Drops every per-type override for a workspace being deleted. */
    public void clearWorkspaceOverrides(String workspaceId)
    {
        requireNonNull(workspaceId, "workspaceId is null");
        for (AgentModelType type : workspaceTypes()) {
            settings.delete(workspaceKey(workspaceId, type));
        }
    }

    /** The types a workspace may override, in Settings order. */
    public static List<AgentModelType> workspaceTypes()
    {
        return Stream.of(AgentModelType.values()).filter(AgentModelType::workspaceScoped).collect(toImmutableList());
    }

    private static String workspaceKey(String workspaceId, AgentModelType type)
    {
        return WORKSPACE_AGENT_MODEL_PREFIX + workspaceId + "." + type.name();
    }

    /**
     * The lane catalog's own default, used before anything has been chosen.
     * Tolerates a lane whose catalog row has not been seeded or probed yet, so
     * a fresh database answers instead of failing every surface that asks.
     */
    private AgentModelSetting catalogDefault(AgentModelType type)
    {
        String laneId = defaultLaneId();
        Catalog catalog = catalogs.cliCatalog(laneId).orElseGet(() -> new Catalog(catalogs.laneLabel(laneId), ImmutableList.of(), ""));
        Selection selection = defaultSelection(catalog);
        return new AgentModelSetting(type, false, laneId, catalog.label(), selection.model(), catalog.modelLabel(selection.model()), selection.effort());
    }

    /**
     * The lane a fresh install runs with: the first provider the registry
     * reports as available and able to name a model, in the registry's own
     * display order. Naming one lane here is what made a machine with only
     * Codex signed in default to a Claude lane it could not start.
     *
     * <p>Falls back to the seeded Claude catalog when nothing is available, so
     * an install with no signed-in provider still answers with a model rather
     * than a blank row. Saved-key lanes and named accounts need
     * an explicit choice: signing one in must not redirect unrelated repositories.
     */
    private String defaultLaneId()
    {
        return catalogs.providerStatuses().stream()
                .filter(AgentProviderStatus::available)
                .map(status -> status.laneId().value())
                .filter(laneId -> !laneId.startsWith(DEEPSEEK_KEY_PREFIX))
                .filter(laneId -> !laneId.startsWith(AgentLaneId.CLAUDE_ACCOUNT_PREFIX) && !laneId.startsWith(AgentLaneId.CODEX_ACCOUNT_PREFIX)
                        && !laneId.startsWith(AgentLaneId.ANTIGRAVITY_ACCOUNT_PREFIX))
                .filter(laneId -> catalogs.cliCatalog(laneId).filter(catalog -> !catalog.models().isEmpty()).isPresent())
                .findFirst()
                .orElse(ModelCatalogs.CLAUDE_LANE);
    }

    private AgentModelSetting resolve(AgentModelType type, boolean explicit, StoredOverride stored)
    {
        Optional<Catalog> catalog = catalog(stored.configId());
        return new AgentModelSetting(
                type,
                explicit,
                stored.configId(),
                catalog.map(Catalog::label).orElseGet(() -> stored.configId().startsWith(AgentLaneId.CLAUDE_ACCOUNT_PREFIX)
                        ? "Claude account unavailable" : stored.configId()),
                stored.model(),
                catalog.map(value -> value.modelLabel(stored.model())).orElse(stored.model()),
                stored.effort());
    }

    private Optional<StoredOverride> readAgentModel(String key)
    {
        return settings.get(key).flatMap(value -> readJson(value, StoredOverride.class));
    }

    /**
     * Saved keys without an execution driver cannot run agent work.
     */
    private void requireAgentSelection(String configId, String model, Optional<String> effort)
    {
        requireSelection(configId, model, effort);
        checkArgument(!configId.startsWith(API_KEY_ID_PREFIX), "Choose a provider with an agent execution driver.");
    }

    private Provider provider(AgentProviderStatus status)
    {
        String id = status.laneId().value();
        Catalog catalog = catalogs.cliCatalog(id)
                .orElseGet(() -> new Catalog(catalogs.laneLabel(id), ImmutableList.of(), ""));
        Selection selection = defaultSelection(catalog);
        return new Provider(
                id,
                catalog.label(),
                claudeAccounts.find(id).flatMap(ClaudeAccount::workspaceId).or(() -> codexAccounts.find(id).flatMap(CodexAccount::workspaceId))
                        .or(() -> antigravityAccounts.find(id).flatMap(AntigravityAccount::workspaceId)),
                status.readiness(),
                status.version(),
                status.diagnostic(),
                status.signInCommand(),
                status.capabilities(),
                catalog.models(),
                selection.model(),
                selection.effort().orElse(""));
    }

    private ApiKey apiKey(ModelApiKey key)
    {
        String id = API_KEY_ID_PREFIX + key.alias();
        List<String> models = KEY_PROVIDER_MODELS.getOrDefault(key.provider(), ImmutableList.of());
        Selection selection = defaultSelection(catalog(id).orElseThrow());
        return new ApiKey(id, key.alias(), key.provider(), key.maskedHint(), key.createdAt(), models, selection.model());
    }

    private static Selection defaultSelection(Catalog catalog)
    {
        return new Selection(catalog.defaultModelId(), catalog.model(catalog.defaultModelId()).flatMap(ModelOption::defaultEffort));
    }

    private Catalog requireCatalog(String configId)
    {
        return catalog(configId)
                .orElseThrow(() -> new IllegalArgumentException("unknown model configuration: " + configId));
    }

    private ModelOption requireSelection(String configId, String model, Optional<String> effort)
    {
        requireNonNull(effort, "effort is null");
        ModelOption option = requireCatalog(configId)
                .model(requireNonNull(model, "model is null"))
                .orElseThrow(() -> new IllegalArgumentException("unknown model for " + configId + ": " + model));
        effort.ifPresent(value -> checkArgument(option.efforts().contains(value), "unknown effort for %s: %s", configId, value));
        return option;
    }

    /** One model as an agent type would run it, named as Settings names it; nothing is saved. */
    public AgentModelSetting described(AgentModelType type, String configId, String model)
    {
        return resolve(requireNonNull(type, "type is null"), true, new StoredOverride(configId, model, Optional.empty()));
    }

    /** The efforts a model takes, lowest first; none when it takes none or its catalog does not list it. */
    public List<String> efforts(String configId, String model)
    {
        return catalog(configId).flatMap(value -> value.model(model)).map(ModelOption::efforts).orElse(ImmutableList.of());
    }

    /** A model's name in its lane's catalog, or its id when the catalog does not list it. */
    public String modelLabel(AgentLaneId laneId, String model)
    {
        return catalog(laneId.value()).map(value -> value.modelLabel(model)).orElse(model);
    }

    private Optional<Catalog> catalog(String configId)
    {
        requireNonNull(configId, "configId is null");
        if (!configId.startsWith(API_KEY_ID_PREFIX)) {
            return catalogs.cliCatalog(configId);
        }
        String alias = configId.substring(API_KEY_ID_PREFIX.length());
        return apiKeys.findAll().stream()
                .filter(key -> key.alias().equals(alias))
                .findFirst()
                .map(key -> {
                    List<ModelOption> models = KEY_PROVIDER_MODELS
                            .getOrDefault(key.provider(), ImmutableList.<String>of()).stream()
                            .map(name -> new ModelOption(name, name, "", ImmutableList.of(), Optional.empty()))
                            .collect(toImmutableList());
                    return new Catalog(key.provider() + " · " + key.alias(), models, models.isEmpty() ? "" : models.getFirst().id());
                });
    }

    /** A corrupt row reads as absent so one bad setting cannot fail every surface that asks. */
    private <T> Optional<T> readJson(String value, Class<T> type)
    {
        try {
            return Optional.of(mapper.readValue(value, type));
        }
        catch (JsonProcessingException corrupt) {
            return Optional.empty();
        }
    }

    public record ModelSettings(
            List<AgentModelSetting> agents,
            List<Provider> providers,
            List<ApiKey> apiKeys,
            List<KeyProvider> keyProviders,
            Optional<Instant> checkedAt) {}

    public record Provider(
            String id,
            String label,
            Optional<String> workspaceId,
            AgentProviderStatus.Readiness readiness,
            Optional<String> version,
            String diagnostic,
            Optional<String> signInCommand,
            AgentCapabilities capabilities,
            List<ModelOption> models,
            String selectedModel,
            String selectedEffort) {}

    public record ApiKey(
            String id,
            String alias,
            String provider,
            String maskedKey,
            Instant createdAt,
            List<String> models,
            String selectedModel) {}

    public record KeyProvider(String name, List<String> models) {}

    public record ModelOption(
            String id,
            String name,
            String description,
            List<String> efforts,
            Optional<String> defaultEffort,
            List<String> inputModalities,
            List<Model.ServiceTier> serviceTiers)
    {
        public ModelOption
        {
            serviceTiers = ImmutableList.copyOf(serviceTiers);
        }

        public ModelOption(String id, String name, String description, List<String> efforts, Optional<String> defaultEffort, List<String> inputModalities)
        {
            this(id, name, description, efforts, defaultEffort, inputModalities, ImmutableList.of());
        }

        /** A text-only model. */
        public ModelOption(String id, String name, String description, List<String> efforts, Optional<String> defaultEffort)
        {
            this(id, name, description, efforts, defaultEffort, ImmutableList.of("text"));
        }

        public boolean acceptsImages()
        {
            return inputModalities.contains("image");
        }
    }

    private record Selection(String model, Optional<String> effort) {}

    private record StoredOverride(String configId, String model, Optional<String> effort) {}
}
