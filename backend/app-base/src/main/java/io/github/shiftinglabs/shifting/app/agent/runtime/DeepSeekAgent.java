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

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.codej.Agent;
import io.github.shiftinglabs.codej.AgentStatus;
import io.github.shiftinglabs.codej.Limits;
import io.github.shiftinglabs.codej.Model;
import io.github.shiftinglabs.codej.Session;
import io.github.shiftinglabs.codej.SessionOptions;
import io.github.shiftinglabs.codej.SessionRef;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentProviderStatus;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.StringJoiner;
import java.util.function.Supplier;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static java.util.Objects.requireNonNull;

/** A DeepSeek key's lane: Codex over the key, with the key's own check that it works and lists the model, its two models, and its balance. */
public final class DeepSeekAgent
        implements Agent
{
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(6);
    private static final String DEFAULT_MODEL = "deepseek-flash";
    private static final Set<String> SUPPORTED_MODELS = ImmutableSet.of(DEFAULT_MODEL, "deepseek-v4-pro");

    private final AgentLaneId lane;
    private final Agent codex;
    private final Supplier<Optional<String>> secret;
    private final URI modelsEndpoint;
    private final HttpClient client;
    private final ObjectMapper mapper;

    DeepSeekAgent(AgentLaneId lane, Agent codex, Supplier<Optional<String>> secret, ObjectMapper mapper)
    {
        this(lane, codex, secret, URI.create("https://api.deepseek.com/models"), HttpClient.newBuilder()
                .connectTimeout(REQUEST_TIMEOUT)
                .followRedirects(HttpClient.Redirect.NEVER)
                .build(), mapper);
    }

    DeepSeekAgent(AgentLaneId lane, Agent codex, Supplier<Optional<String>> secret, URI modelsEndpoint, HttpClient client, ObjectMapper mapper)
    {
        this.lane = requireNonNull(lane, "lane is null");
        this.codex = requireNonNull(codex, "codex is null");
        this.secret = requireNonNull(secret, "secret is null");
        this.modelsEndpoint = requireNonNull(modelsEndpoint, "modelsEndpoint is null");
        this.client = requireNonNull(client, "client is null");
        this.mapper = requireNonNull(mapper, "mapper is null");
    }

    @Override
    public AgentStatus status()
    {
        return codex.status();
    }

    /** The lane's status: Codex's, then whether the key works and lists a supported model. */
    AgentProviderStatus check()
    {
        return checkModels(Optional.empty());
    }

    /** As {@link #check()}; the key must also list {@code model}, or the default model when empty. */
    AgentProviderStatus check(Optional<String> model)
    {
        return checkModels(Optional.of(model.orElse(DEFAULT_MODEL)));
    }

    private AgentProviderStatus checkModels(Optional<String> model)
    {
        AgentProviderStatus local = LaneAgents.status(lane, codex.status());
        if (!local.available()) {
            return local;
        }
        Optional<String> currentSecret = secret.get().filter(value -> !value.isBlank());
        if (currentSecret.isEmpty()) {
            return status(local, AgentProviderStatus.Readiness.AUTHENTICATION_REQUIRED, "DeepSeek key removed or unavailable");
        }
        try {
            HttpRequest request = HttpRequest.newBuilder(modelsEndpoint)
                    .timeout(REQUEST_TIMEOUT)
                    .header("Accept", "application/json")
                    .header("Authorization", "Bearer " + currentSecret.orElseThrow())
                    .GET()
                    .build();
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() == 401 || response.statusCode() == 403) {
                return status(local, AgentProviderStatus.Readiness.AUTHENTICATION_REQUIRED, "DeepSeek rejected this API key. Replace it in Models settings.");
            }
            if (response.statusCode() == 402) {
                return status(local, AgentProviderStatus.Readiness.TEMPORARILY_UNAVAILABLE,
                        "DeepSeek account has insufficient balance. Check the account balance before retrying.");
            }
            if (response.statusCode() != 200) {
                return status(local, AgentProviderStatus.Readiness.TEMPORARILY_UNAVAILABLE, "DeepSeek model check failed (HTTP " + response.statusCode() + "). Try again later.");
            }
            Optional<List<ListedModel>> data = Optional.ofNullable(mapper.readValue(response.body(), ModelList.class)).map(ModelList::data);
            if (data.isEmpty()) {
                return status(local, AgentProviderStatus.Readiness.TEMPORARILY_UNAVAILABLE, "DeepSeek returned an unreadable model list. Try again later.");
            }
            Set<String> listed = data.orElseThrow().stream()
                    .filter(Objects::nonNull)
                    .map(ListedModel::id)
                    .filter(SUPPORTED_MODELS::contains)
                    .collect(toImmutableSet());
            if (listed.isEmpty()) {
                return status(local, AgentProviderStatus.Readiness.UNSUPPORTED, "This DeepSeek key lists none of Shifting's supported models.");
            }
            if (model.isPresent() && !listed.contains(model.orElseThrow())) {
                return status(local, AgentProviderStatus.Readiness.UNSUPPORTED, "This DeepSeek key does not list the selected model " + model.orElseThrow() + ".");
            }
            return status(local, AgentProviderStatus.Readiness.READY, "DeepSeek API key and model are available");
        }
        catch (JsonProcessingException failure) {
            return status(local, AgentProviderStatus.Readiness.TEMPORARILY_UNAVAILABLE, "DeepSeek returned an unreadable model list. Try again later.");
        }
        catch (IOException failure) {
            return status(local, AgentProviderStatus.Readiness.TEMPORARILY_UNAVAILABLE, "Cannot reach DeepSeek to check the API key. Try again later.");
        }
        catch (IllegalArgumentException failure) {
            return status(local, AgentProviderStatus.Readiness.AUTHENTICATION_REQUIRED, "The saved DeepSeek API key is malformed. Replace it in Models settings.");
        }
        catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            return status(local, AgentProviderStatus.Readiness.TEMPORARILY_UNAVAILABLE, "DeepSeek model check was interrupted. Try again.");
        }
    }

    private AgentProviderStatus status(AgentProviderStatus local, AgentProviderStatus.Readiness readiness, String diagnostic)
    {
        return new AgentProviderStatus(lane, readiness, local.version(), diagnostic, local.capabilities());
    }

    @Override
    public Limits limits()
    {
        Balance balance = balance();
        if (balance.amounts().isEmpty()) {
            return unavailable(balance.message().orElseThrow());
        }
        StringJoiner amounts = new StringJoiner(", ");
        balance.amounts().forEach(amount -> amounts.add(amount.currency() + " " + amount.amount().toPlainString()));
        return unavailable("Available balance: " + amounts + "." + balance.message().map(message -> " " + message).orElse(""));
    }

    /** What the key has left to spend: its amounts when DeepSeek answered, with a note when calls are refused, else what went wrong. */
    public Balance balance()
    {
        try {
            Optional<String> currentSecret = secret.get().filter(value -> !value.isBlank());
            if (currentSecret.isEmpty()) {
                return Balance.failed("DeepSeek key removed or unavailable. Check Models settings.");
            }
            HttpRequest request = HttpRequest.newBuilder(modelsEndpoint.resolve("/user/balance"))
                    .timeout(REQUEST_TIMEOUT)
                    .header("Accept", "application/json")
                    .header("Authorization", "Bearer " + currentSecret.orElseThrow())
                    .GET()
                    .build();
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() == 401 || response.statusCode() == 403) {
                return Balance.failed("DeepSeek rejected this API key. Replace it in Models settings.");
            }
            checkArgument(response.statusCode() == 200, "Balance request failed");
            Balances body = mapper.readValue(response.body(), Balances.class);
            checkArgument(body != null && body.available() != null && body.balances() != null && !body.balances().isEmpty(), "Invalid balance response");
            ImmutableList.Builder<Money> amounts = ImmutableList.builder();
            for (Balance.Reported balance : body.balances()) {
                checkArgument(balance != null && ("USD".equals(balance.currency()) || "CNY".equals(balance.currency())), "Invalid balance currency");
                String total = balance.total();
                checkArgument(total != null && total.matches("-?\\d{1,16}(\\.\\d{1,16})?"), "Invalid balance amount");
                amounts.add(new Money(new BigDecimal(total), balance.currency()));
            }
            return new Balance(amounts.build(), body.available() ? Optional.empty() : Optional.of("Insufficient balance for API calls. Top up your DeepSeek account."));
        }
        catch (IOException | RuntimeException failure) {
            return Balance.failed("DeepSeek balance unavailable. Check this account in Settings and try again.");
        }
        catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            return Balance.failed("DeepSeek balance check interrupted. Try again.");
        }
    }

    private static Limits unavailable(String message)
    {
        return new Limits(Optional.empty(), ImmutableList.of(), Optional.of(message));
    }

    @Override
    public List<Model> models()
    {
        return codex.models().stream().filter(model -> SUPPORTED_MODELS.contains(model.id())).toList();
    }

    @Override
    public Session startSession(SessionOptions options)
    {
        return codex.startSession(options);
    }

    @Override
    public Session resumeSession(SessionRef ref, SessionOptions options)
    {
        return codex.resumeSession(ref, options);
    }

    @Override
    public Set<Path> unconfirmedDirectories()
    {
        return codex.unconfirmedDirectories();
    }

    @Override
    public void close()
    {
        codex.close();
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record ModelList(List<ListedModel> data) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record ListedModel(String id) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record Balances(@JsonProperty("is_available") Boolean available, @JsonProperty("balance_infos") List<Balance.Reported> balances) {}

    /**
     * A key's balance.
     *
     * @param amounts what is left in each currency; empty when it couldn't be read
     * @param message why it couldn't be read, or that calls are refused for a balance too low
     */
    public record Balance(List<Money> amounts, Optional<String> message)
    {
        public Balance
        {
            amounts = ImmutableList.copyOf(amounts);
            requireNonNull(message, "message is null");
            checkArgument(!amounts.isEmpty() || message.isPresent(), "a balance without amounts needs a message");
        }

        static Balance failed(String message)
        {
            return new Balance(ImmutableList.of(), Optional.of(message));
        }

        @JsonIgnoreProperties(ignoreUnknown = true)
        private record Reported(String currency, @JsonProperty("total_balance") String total) {}
    }

    public record Money(BigDecimal amount, String currency)
    {
        public Money
        {
            requireNonNull(amount, "amount is null");
            requireNonNull(currency, "currency is null");
        }
    }
}
