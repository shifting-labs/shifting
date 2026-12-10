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
import com.fasterxml.jackson.datatype.jdk8.Jdk8Module;
import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.agent.spi.AgentUnavailableException;
import io.github.shiftinglabs.shifting.core.store.AppSettingsStore;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Objects.requireNonNull;

/** Stores one provider's account names, login emails, gateway URLs, and stable identities in SQLite, never credentials. */
public abstract class CliAccounts<A extends CliAccount>
{
    private final AppSettingsStore settings;
    private final ObjectMapper mapper;
    private final String provider;
    private final String key;
    private final String lanePrefix;
    private final Class<A[]> type;
    private final Factory<A> factory;

    CliAccounts(AppSettingsStore settings, ObjectMapper mapper, String provider, String key, String lanePrefix, Class<A[]> type, Factory<A> factory)
    {
        this.settings = requireNonNull(settings, "settings is null");
        this.mapper = requireNonNull(mapper, "mapper is null").copy().registerModule(new Jdk8Module());
        this.provider = requireNonNull(provider, "provider is null");
        this.key = requireNonNull(key, "key is null");
        this.lanePrefix = requireNonNull(lanePrefix, "lanePrefix is null");
        this.type = requireNonNull(type, "type is null");
        this.factory = requireNonNull(factory, "factory is null");
    }

    public List<A> list()
    {
        return settings.get(key).map(json -> {
            try {
                return ImmutableList.copyOf(mapper.readValue(json, type));
            }
            catch (JsonProcessingException failure) {
                // Losing an account ID would strand its resumable tasks; never overwrite a broken list.
                throw new IllegalStateException(provider + " account settings could not be read", failure);
            }
        }).orElse(ImmutableList.of());
    }

    public A add(String label, String email, Optional<String> workspaceId)
    {
        return add(factory.create(UUID.randomUUID().toString(), label, Optional.of(requireNonNull(email, "email is null")), Optional.empty(), workspaceId));
    }

    public A addGateway(String label, String gatewayUrl, Optional<String> workspaceId)
    {
        return add(factory.create(UUID.randomUUID().toString(), label, Optional.empty(), Optional.of(requireNonNull(gatewayUrl, "gatewayUrl is null")), workspaceId));
    }

    synchronized A add(A account)
    {
        List<A> existing = list();
        checkArgument(existing.stream().noneMatch(value -> value.label().equalsIgnoreCase(account.label())), "A %s account with that name already exists", provider);
        save(ImmutableList.<A>builder().addAll(existing).add(account).build());
        return account;
    }

    public Optional<A> find(String laneId)
    {
        return find(list(), laneId);
    }

    private Optional<A> find(List<A> accounts, String laneId)
    {
        return accounts.stream().filter(account -> account.laneId().value().equals(laneId)).findFirst();
    }

    public boolean availableIn(String laneId, Optional<String> workspaceId)
    {
        return !laneId.startsWith(lanePrefix)
                || find(laneId).filter(account -> account.availableIn(workspaceId)).isPresent();
    }

    public void checkWorkspaceAccess(String laneId, Optional<String> workspaceId)
    {
        if (!availableIn(laneId, workspaceId)) {
            throw new AgentUnavailableException(provider + " account unavailable in this repository");
        }
    }

    /** Restrict an existing global profile without changing its login identity. */
    public synchronized void restrictToWorkspace(String laneId, String workspaceId)
    {
        List<A> accounts = list();
        A account = find(accounts, laneId).orElseThrow(() -> new IllegalArgumentException("Unknown " + provider + " account"));
        checkArgument(account.workspaceId().isEmpty(), "This account already belongs to a repository");
        A scoped = factory.create(account.id(), account.label(), account.email(), account.gatewayUrl(), Optional.of(workspaceId));
        save(accounts.stream().map(value -> value.id().equals(account.id()) ? scoped : value).collect(toImmutableList()));
    }

    /** Removes the saved choice, retaining CLI-owned login files and sessions already in flight. */
    public synchronized void remove(String id)
    {
        CliAccount.checkId(provider, id);
        save(list().stream().filter(account -> !account.id().equals(id)).collect(toImmutableList()));
    }

    private void save(List<A> accounts)
    {
        try {
            settings.put(key, mapper.writeValueAsString(accounts));
        }
        catch (JsonProcessingException failure) {
            throw new IllegalStateException(provider + " account settings could not be saved", failure);
        }
    }

    @FunctionalInterface
    interface Factory<A>
    {
        A create(String id, String label, Optional<String> email, Optional<String> gatewayUrl, Optional<String> workspaceId);
    }
}
