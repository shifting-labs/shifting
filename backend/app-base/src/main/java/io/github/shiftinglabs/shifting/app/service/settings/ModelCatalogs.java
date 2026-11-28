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
import io.github.shiftinglabs.codej.Model;
import io.github.shiftinglabs.shifting.agent.spi.AgentCapabilities;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentProviderStatus;
import io.github.shiftinglabs.shifting.app.agent.runtime.LaneAgents;
import io.github.shiftinglabs.shifting.app.service.settings.ModelSettingsService.ModelOption;
import io.github.shiftinglabs.shifting.core.store.AppSettingsStore;
import io.github.shiftinglabs.shifting.core.store.ModelApiKeyStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.agent.spi.AgentLaneId.DEEPSEEK_KEY_PREFIX;
import static java.util.Objects.requireNonNull;

/**
 * Each agent lane's model catalog and the provider checks that fill it.
 *
 * <p>CLI catalogs live in the settings store. Startup and background settings
 * refreshes probe each available driver ({@code model/list} for Codex) and rewrite its catalog row;
 * Claude Code cannot enumerate models, so its row is seeded with the CLI
 * aliases ({@code opus}, {@code fable}, ...). The isolated DeepSeek key lane
 * uses Shifting's fixed two-model catalog. Model ids are the values providers
 * accept on session start; display names resolve through the catalog.
 */
@Service
public class ModelCatalogs
{
    static final String CLAUDE_LANE = "claude";

    private static final Logger log = LoggerFactory.getLogger(ModelCatalogs.class);

    private static final String CATALOG_PREFIX = "model.catalog.";
    private static final Duration REFRESH_INTERVAL = Duration.ofMinutes(5);

    // Bootstrap data written into the settings store; after that the stored
    // row is the only source the read paths consult. Claude Code has no
    // model-list surface, so aliases are the stable contract — and the
    // display names are the version-free alias tiers, because the CLI
    // resolves each alias to its newest model and a versioned label would go
    // stale the day a new model ships. Bump the seed version to roll a new
    // seed out over an existing row.
    private static final List<String> CLAUDE_EFFORTS = ImmutableList.of("Low", "Medium", "High", "Extra", "Max");
    private static final StoredCatalog CLAUDE_SEED = new StoredCatalog(
            "seed-2",
            "opus",
            ImmutableList.of(
                    new ModelOption("fable", "Fable", "For your toughest challenges", CLAUDE_EFFORTS, Optional.of("High")),
                    new ModelOption("opus", "Opus", "For complex tasks", CLAUDE_EFFORTS, Optional.of("High")),
                    new ModelOption("sonnet", "Sonnet", "Most efficient for everyday tasks", CLAUDE_EFFORTS, Optional.of("High")),
                    new ModelOption("haiku", "Haiku", "Fastest for quick answers", CLAUDE_EFFORTS, Optional.of("High"))));
    private static final List<ModelOption> DEEPSEEK_MODELS = ImmutableList.of(
            new ModelOption("deepseek-flash", "DeepSeek Flash", "Fast coding model", ImmutableList.of("low", "high"), Optional.of("high")),
            new ModelOption("deepseek-v4-pro", "DeepSeek V4 Pro", "Complex coding model", ImmutableList.of("low", "high"), Optional.of("high")));

    private final LaneAgents lanes;
    private final ModelApiKeyStore apiKeys;
    private final CodexAccounts codexAccounts;
    private final AntigravityAccounts antigravityAccounts;
    private final AppSettingsStore settings;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final AtomicReference<List<AgentProviderStatus>> providerStatuses = new AtomicReference<>(ImmutableList.of());
    private volatile Optional<Instant> checkedAt = Optional.empty();

    public ModelCatalogs(LaneAgents lanes, ModelApiKeyStore apiKeys, CodexAccounts codexAccounts, AntigravityAccounts antigravityAccounts, AppSettingsStore settings,
            ObjectMapper mapper, Clock clock)
    {
        this.lanes = requireNonNull(lanes, "lanes is null");
        this.apiKeys = requireNonNull(apiKeys, "apiKeys is null");
        this.codexAccounts = requireNonNull(codexAccounts, "codexAccounts is null");
        this.antigravityAccounts = requireNonNull(antigravityAccounts, "antigravityAccounts is null");
        this.settings = requireNonNull(settings, "settings is null");
        this.mapper = requireNonNull(mapper, "mapper is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    /**
     * Writes the seeded catalogs for providers that cannot enumerate models.
     * An existing row is rewritten only when this build ships a newer seed
     * version, so probe-free catalogs still pick up app updates.
     */
    public void seedCatalogs()
    {
        boolean current = storedCatalog(CLAUDE_LANE)
                .map(stored -> stored.version().equals(CLAUDE_SEED.version()))
                .orElse(false);
        if (!current) {
            writeJson(CATALOG_PREFIX + CLAUDE_LANE, CLAUDE_SEED);
        }
    }

    /**
     * Probes only providers that are available and have no catalog yet.
     *
     * <p>A Codex catalog exists only after a successful probe, and the startup refresh skips a
     * provider that was not yet installed or signed in. Without this, fixing the provider leaves
     * the app with no models until it is restarted, and every surface that needs one stays dead
     * while reporting the provider as ready.
     */
    public void refreshMissingCatalogs(List<AgentProviderStatus> statuses)
    {
        providerStatuses.set(ImmutableList.copyOf(statuses));
        // Takes statuses the caller already probed; re-probing to decide whether to probe is waste.
        refreshCatalogs(statuses, true);
    }

    /**
     * Re-probes every available provider's model catalog and rewrites its
     * stored row. A failed or empty probe keeps the stored catalog.
     */
    public void refreshCatalogs()
    {
        refreshCatalogs(true);
    }

    /** Settings reads never wait for CLI or network probes; only refresh requests enter this lock. */
    public synchronized void refreshCatalogs(boolean force)
    {
        if (!force && checkedAt.filter(at -> clock.instant().isBefore(at.plus(REFRESH_INTERVAL))).isPresent()) {
            return;
        }
        List<AgentProviderStatus> statuses = lanes.statuses();
        providerStatuses.set(ImmutableList.copyOf(statuses));
        refreshCatalogs(statuses, false);
        checkedAt = Optional.of(clock.instant());
    }

    /**
     * Checks a lane just added by an account or key and keeps every other provider's last result, so adding one waits on its
     * own check instead of every provider's CLI. Account and key lanes take their models from stored data, not this check.
     */
    public void checkNewLane(AgentLaneId laneId)
    {
        AgentProviderStatus status;
        try {
            status = lanes.status(laneId);
        }
        catch (RuntimeException failure) {
            // Provider errors can include HTTP response bodies; never echo them into settings.
            status = new AgentProviderStatus(laneId, AgentProviderStatus.Readiness.TEMPORARILY_UNAVAILABLE, Optional.empty(), "Could not be checked. Try again.",
                    AgentCapabilities.none());
        }
        if (laneId.value().startsWith(AgentLaneId.CODEX_ACCOUNT_PREFIX) || laneId.value().startsWith(AgentLaneId.ANTIGRAVITY_ACCOUNT_PREFIX)) {
            refreshCatalogs(ImmutableList.of(status), false);
        }
        AgentProviderStatus checked = status;
        providerStatuses.updateAndGet(statuses -> Stream.concat(statuses.stream().filter(value -> !value.laneId().equals(laneId)), Stream.of(checked))
                .collect(toImmutableList()));
    }

    private void refreshCatalogs(List<AgentProviderStatus> statuses, boolean onlyMissing)
    {
        for (AgentProviderStatus status : statuses) {
            if (!status.available()) {
                continue;
            }
            String id = status.laneId().value();
            if (id.startsWith(DEEPSEEK_KEY_PREFIX)) {
                // Its two-model catalog is Shifting-owned and needs no App Server probe per saved key.
                continue;
            }
            if (onlyMissing && storedCatalog(id).isPresent()) {
                continue;
            }
            List<Model> models;
            try {
                models = lanes.require(status.laneId()).models();
            }
            catch (RuntimeException unavailable) {
                log.warn("Model catalog probe failed for {} {}: {}", id, status.version().orElse("unknown"), unavailable.getMessage());
                continue;
            }
            if (models == null || models.isEmpty()) {
                continue;
            }
            List<ModelOption> options = models.stream()
                    .map(model -> new ModelOption(
                            model.id(),
                            model.name(),
                            model.description(),
                            model.efforts(),
                            model.defaultEffort(),
                            model.acceptsImages() ? ImmutableList.of("text", "image") : ImmutableList.of("text"),
                            model.serviceTiers()))
                    .collect(toImmutableList());
            String defaultModelId = models.stream()
                    .filter(Model::isDefault)
                    .findFirst()
                    .orElse(models.getFirst())
                    .id();
            writeJson(CATALOG_PREFIX + id, new StoredCatalog(status.version().orElse(""), defaultModelId, options));
        }
    }

    /** Whether the last provider check, the one Settings shows, found this lane usable. */
    public boolean lastCheckedReady(AgentLaneId laneId)
    {
        return providerStatuses.get().stream().anyMatch(status -> status.laneId().equals(laneId) && status.available());
    }

    /** The last provider check, the one Settings shows. */
    List<AgentProviderStatus> providerStatuses()
    {
        return providerStatuses.get();
    }

    Optional<Instant> checkedAt()
    {
        return checkedAt;
    }

    /** The stored catalog row for a CLI lane; absent until seeded or probed. */
    Optional<Catalog> cliCatalog(String laneId)
    {
        if (laneId.startsWith(AgentLaneId.CODEX_ACCOUNT_PREFIX) && codexAccounts.find(laneId).isEmpty()) {
            return Optional.empty();
        }
        if (laneId.startsWith(AgentLaneId.ANTIGRAVITY_ACCOUNT_PREFIX) && antigravityAccounts.find(laneId).isEmpty()) {
            return Optional.empty();
        }
        if (laneId.startsWith(AgentLaneId.CLAUDE_ACCOUNT_PREFIX)) {
            try {
                String label = lanes.label(new AgentLaneId(laneId));
                return storedCatalog(CLAUDE_LANE).map(stored -> new Catalog(label, stored.models(), stored.defaultModelId()));
            }
            catch (RuntimeException unavailable) {
                return Optional.empty();
            }
        }
        if (laneId.startsWith(DEEPSEEK_KEY_PREFIX)) {
            String keyId = laneId.substring(DEEPSEEK_KEY_PREFIX.length());
            return apiKeys.findById(keyId)
                    .filter(key -> key.provider().equals("DeepSeek"))
                    .map(key -> new Catalog("DeepSeek · " + key.alias(), DEEPSEEK_MODELS, DEEPSEEK_MODELS.getFirst().id()));
        }
        return storedCatalog(laneId)
                .map(stored -> new Catalog(laneLabel(laneId), stored.models(), stored.defaultModelId()));
    }

    /** A lane's display name, falling back to its id so an unregistered or unlabelled driver cannot blank a settings row. */
    String laneLabel(String laneId)
    {
        try {
            return Optional.ofNullable(lanes.label(new AgentLaneId(laneId))).orElse(laneId);
        }
        catch (RuntimeException unknown) {
            return laneId;
        }
    }

    void removeCatalog(String laneId)
    {
        settings.delete(CATALOG_PREFIX + laneId);
    }

    private Optional<StoredCatalog> storedCatalog(String laneId)
    {
        return settings.get(CATALOG_PREFIX + laneId).flatMap(value -> readJson(value, StoredCatalog.class));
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

    private void writeJson(String key, Object value)
    {
        try {
            settings.put(key, mapper.writeValueAsString(value));
        }
        catch (JsonProcessingException failure) {
            throw new IllegalStateException("setting could not be encoded", failure);
        }
    }

    private record StoredCatalog(String version, String defaultModelId, List<ModelOption> models) {}

    record Catalog(String label, List<ModelOption> models, String defaultModelId)
    {
        Optional<ModelOption> model(String id)
        {
            return models.stream().filter(option -> option.id().equals(id)).findFirst();
        }

        String modelLabel(String id)
        {
            return model(id).map(ModelOption::name).orElse(id);
        }
    }
}
