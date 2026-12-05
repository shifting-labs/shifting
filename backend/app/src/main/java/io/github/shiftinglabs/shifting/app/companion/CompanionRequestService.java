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
package io.github.shiftinglabs.shifting.app.companion;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.Authorization;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.FindingAction;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.HomeAction;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.Receipt;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.Receipts;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.Request;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.SignedRequest;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.SubmitReview;
import io.github.shiftinglabs.shifting.core.domain.CompanionRequest;
import io.github.shiftinglabs.shifting.core.store.CompanionRequestStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.Signature;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.app.companion.CompanionHttpContract.base64;
import static io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.CLOUD_RECEIPT_LIFETIME;
import static io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.DAY;
import static io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.HARD_LIFETIME;
import static io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.RECEIPT_LIFETIME;
import static io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.SIGN_IN_RECEIPT_LIFETIME;
import static io.github.shiftinglabs.shifting.app.config.AsyncConfig.IO_EXECUTOR;
import static java.util.Objects.requireNonNull;

@Service
public class CompanionRequestService
{
    private static final Logger log = LoggerFactory.getLogger(CompanionRequestService.class);
    private static final byte[] DOMAIN = "Shifting.remoteRequest.v1\n".getBytes(StandardCharsets.UTF_8);
    private final CompanionPairingService pairing;
    private final CompanionRequestStore store;
    private final CompanionRequestLedger ledger;
    private final CompanionCommandExecutor commands;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final ExecutorService executor;
    private final Set<String> running = ConcurrentHashMap.newKeySet();
    private volatile boolean ready;

    public CompanionRequestService(CompanionPairingService pairing, CompanionRequestStore store, CompanionRequestLedger ledger, CompanionCommandExecutor commands,
            ObjectMapper mapper, Clock clock, @Qualifier(IO_EXECUTOR) ExecutorService executor)
    {
        this.pairing = requireNonNull(pairing, "pairing is null");
        this.store = requireNonNull(store, "store is null");
        this.ledger = requireNonNull(ledger, "ledger is null");
        this.commands = requireNonNull(commands, "commands is null");
        this.mapper = requireNonNull(mapper, "mapper is null");
        this.clock = requireNonNull(clock, "clock is null");
        this.executor = requireNonNull(executor, "executor is null");
    }

    /** Signature and live pairing are checked independently of the native transport before one durable acceptance. */
    public synchronized Receipt accept(SignedRequest signed)
    {
        byte[] payload = base64(signed.payload(), 96 * 1024);
        Authorization authorization = ledger.decode(payload, Authorization.class);
        byte[] requestBytes = base64(authorization.request(), 64 * 1024);
        Request request = ledger.decode(requestBytes, Request.class);
        String hash = CompanionRequestLedger.hash(payload);
        CompanionRequest accepted = pairing.authorized(authorization.grantId(), grant -> {
            checkArgument(grant.phoneId().equals(request.phoneId()) && grant.macId().equals(request.destinationMacId())
                    && grant.accountScope().equals(request.accountScope()), "Remote request belongs to another pairing");
            verify(grant.phonePublicKey(), payload, base64(signed.signature(), 128));
            Optional<CompanionRequest> previous = store.find(request.requestId());
            if (previous.isPresent()) {
                CompanionRequestLedger.same(previous.orElseThrow(), hash, grant.grantId());
                return previous.orElseThrow();
            }
            request.current(clock.millis());
            long now = clock.millis();
            // A refusal must still produce a receipt; otherwise the helper resends the request until it expires.
            boolean busy = store.countActive() >= 128;
            Map<String, String> actions = !busy && request.operation() instanceof CompanionRequestContract.AssistantMessage
                    ? ImmutableMap.of("assistant-reply", "executing") : ImmutableMap.of();
            CompanionRequest value = new CompanionRequest(request.requestId(), grant.grantId(), request.phoneId(), request.destinationMacId(), request.accountScope(),
                    hash, authorization.request(), request.expiresAt(), now, now, 1, busy ? CompanionRequest.State.REJECTED : CompanionRequest.State.ACCEPTED,
                    busy ? "The Mac is busy with other phone requests. Send this again after they finish." : "Accepted by the Mac",
                    Optional.empty(), actions, 0, 0, 0);
            store.insert(value);
            return value;
        });
        dispatch();
        return receipt(accepted);
    }

    @EventListener(ApplicationReadyEvent.class)
    public void recover()
    {
        // A reserved call may already have reached its provider. Its original request is retained, never replayed by startup.
        store.pending(128).stream().filter(value -> value.state() == CompanionRequest.State.EXECUTING)
                .forEach(value -> ledger.settle(value.id(), CompanionRequest.State.UNCERTAIN,
                        "The Mac restarted before the outcome was confirmed. Check the result before resubmitting.",
                        value.result()));
        ready = true;
    }

    /** Admission and each settled run start what is ready, so this only clears old receipts and covers a start that failed. */
    @Scheduled(fixedDelay = 30_000)
    public void sweep()
    {
        if (!ready) {
            return;
        }
        store.deleteSettledBefore(clock.millis() - RECEIPT_LIFETIME, clock.millis());
        store.deleteChangedBefore(clock.millis() - HARD_LIFETIME);
        dispatch();
    }

    /** Starts every admitted request that may run now. One caller at a time, so two calls never start one card's answers side by side. */
    public synchronized void dispatch()
    {
        if (!ready) {
            return;
        }
        List<CompanionRequest> pending = store.pending(128).stream().sorted(Comparator.comparingLong(CompanionRequest::acceptedAt)).toList();
        // Home answers to one card run one at a time, in the order they came, as do the review draft's changes for one pull request.
        Set<String> busy = new HashSet<>();
        for (CompanionRequest value : pending) {
            if (value.state() != CompanionRequest.State.ACCEPTED || running.contains(value.id())) {
                lane(value).ifPresent(busy::add);
            }
        }
        Map<String, CompanionRequest> next = new LinkedHashMap<>();
        for (CompanionRequest value : pending) {
            if (value.state() != CompanionRequest.State.ACCEPTED || running.contains(value.id())) {
                continue;
            }
            Optional<String> lane = lane(value);
            if (lane.isEmpty()) {
                start(value);
                continue;
            }
            if (!busy.contains(lane.orElseThrow())) {
                next.putIfAbsent(lane.orElseThrow(), value);
            }
        }
        next.values().forEach(this::start);
    }

    private void start(CompanionRequest value)
    {
        if (running.size() < 16 && running.add(value.id())) {
            try {
                executor.execute(() -> execute(value.id()));
            }
            catch (RuntimeException rejected) {
                running.remove(value.id());
            }
        }
    }

    /** The Home answer a request carries; a request that can't be read runs as any other, and its run settles it. */
    /** The requests that must run in order share a lane: one Home card's answers, or one pull request's review draft. */
    private Optional<String> lane(CompanionRequest value)
    {
        try {
            return switch (ledger.request(value).operation()) {
                case HomeAction action -> Optional.of("card:" + action.card());
                case FindingAction action -> Optional.of("pull:" + action.target().workspaceId() + ":" + action.target().number());
                case SubmitReview submit -> Optional.of("pull:" + submit.target().workspaceId() + ":" + submit.target().number());
                default -> Optional.empty();
            };
        }
        catch (RuntimeException unreadable) {
            return Optional.empty();
        }
    }

    private void execute(String id)
    {
        boolean ran = false;
        try {
            CompanionRequest accepted = store.find(id).orElseThrow();
            // dispatch() may hold a pending list read before an earlier run of this request settled.
            if (accepted.state() != CompanionRequest.State.ACCEPTED) {
                return;
            }
            Request request = ledger.request(accepted);
            try {
                // Durable admission preserves a long-lived request through transport expiry, but revocation still stops work that has not begun.
                if (!(request.operation() instanceof CompanionRequestContract.AssistantMessage || request.operation() instanceof CompanionRequestContract.StartTask)) {
                    request.current(clock.millis());
                }
                pairing.authorized(accepted.grantId(), grant -> {
                    checkArgument(grant.phoneId().equals(accepted.phoneId()) && grant.accountScope().equals(accepted.accountScope()), "Pairing changed");
                    return ledger.settle(id, CompanionRequest.State.EXECUTING, "The Mac is dispatching this request", Optional.empty());
                });
            }
            catch (IllegalArgumentException | IllegalStateException | ResponseStatusException refused) {
                log.warn("Rejected companion request {} before dispatch", id, refused);
                ledger.settle(id, CompanionRequest.State.REJECTED,
                        "The request expired or this phone is no longer paired. Send a new request after checking the Mac.", Optional.empty());
                ran = true;
                return;
            }
            ran = true;
            try {
                CompanionCommandExecutor.Outcome outcome = commands.execute(request, accepted);
                ledger.settle(id, outcome.uncertain() ? CompanionRequest.State.UNCERTAIN : CompanionRequest.State.COMPLETED, outcome.message(), Optional.of(outcome.result()));
            }
            catch (CompanionCommandExecutor.Refused refused) {
                // A refusal with a cause puts a user-facing message over an unexpected failure.
                if (refused.getCause() != null) {
                    log.warn("Refused companion request {}", id, refused);
                }
                ledger.settle(id, CompanionRequest.State.REJECTED, refused.getMessage(), Optional.empty());
            }
            catch (RuntimeException unknown) {
                log.warn("Companion request {} has an unconfirmed outcome", id, unknown);
                ledger.settle(id, CompanionRequest.State.UNCERTAIN,
                        "The outcome was not confirmed. Check the task or pull request before sending another request.", Optional.empty());
            }
        }
        finally {
            running.remove(id);
            // A request that settled lets the next answer to its card, or one held back by the limit, start now rather than at the
            // sweep. One found already settled starts nothing, so a stale pending list can't loop.
            if (ran) {
                dispatch();
            }
        }
    }

    public Receipts receipts()
    {
        CompanionHttpContract.State state = pairing.state();
        if (!state.enabled()) {
            return new Receipts(1, ImmutableList.of(), false);
        }
        List<String> grants = state.grants().stream().filter(grant -> grant.status() == CompanionHttpContract.Grant.Status.ACTIVE).map(CompanionHttpContract.Grant::grantId)
                .collect(toImmutableList());
        List<CompanionRequest> found = store.awaitingPublication(grants, Math.floorDiv(clock.millis(), DAY) * DAY + CLOUD_RECEIPT_LIFETIME, 33);
        List<Receipt> kept = new ArrayList<>();
        boolean truncated = found.size() > 32;
        for (CompanionRequest value : found.stream().limit(32).toList()) {
            Receipt next = receipt(value);
            if (next.expiresAt() <= clock.millis()) {
                continue;
            }
            kept.add(next);
            try {
                if (mapper.writeValueAsBytes(new Receipts(1, kept, truncated)).length > 240 * 1024) {
                    kept.removeLast();
                    truncated = true;
                    break;
                }
            }
            catch (JsonProcessingException failure) {
                throw new IllegalStateException("Could not encode request receipts", failure);
            }
        }
        return new Receipts(1, kept, truncated);
    }

    public CompanionRequestContract.Acknowledged acknowledge(CompanionRequestContract.Acknowledgements acknowledgements)
    {
        int count = 0;
        for (CompanionRequestContract.Acknowledgement ack : acknowledgements.acknowledgements()) {
            Optional<CompanionRequest> found = store.find(ack.requestId());
            if (found.isEmpty() || found.orElseThrow().revision() != ack.revision()) {
                continue;
            }
            CompanionRequest current = found.orElseThrow();
            checkArgument(current.wireHash().equals(ack.wireHash()), "Receipt acknowledgement names different input");
            long currentExpiry = receipt(current).expiresAt();
            checkArgument(ack.expiresAt() > clock.millis() && (current.protectedOutcome()
                    ? ack.expiresAt() <= currentExpiry && ack.expiresAt() % DAY == 0 : ack.expiresAt() == currentExpiry), "Receipt lease was not offered");
            // A stale acknowledgement must not hide a newer outcome; a lost acknowledgement only republishes the same signed receipt.
            if (store.replace(current.published(ack.expiresAt(), clock.millis()), ack.revision())) {
                count++;
            }
        }
        return new CompanionRequestContract.Acknowledged(count);
    }

    Receipt receipt(CompanionRequest value)
    {
        long settled = value.result().flatMap(CompanionRequest.Result::sealed).isPresent() ? SIGN_IN_RECEIPT_LIFETIME : CLOUD_RECEIPT_LIFETIME;
        long expires = value.protectedOutcome() ? Math.floorDiv(clock.millis(), DAY) * DAY + CLOUD_RECEIPT_LIFETIME
                : Math.max(Math.addExact(value.updatedAt(), settled), Math.addExact(value.requestExpiresAt(), 1));
        String status = value.state() == CompanionRequest.State.EXECUTING ? "accepted" : value.state().name().toLowerCase(Locale.ROOT);
        String message = value.state() == CompanionRequest.State.COMPLETED && value.protectedOutcome()
                ? "Assistant accepted the message; an action is still running or its outcome needs checking" : value.message();
        return new Receipt(1, value.id(), value.grantId(), value.phoneId(), value.macId(), value.accountScope(), value.wireHash(), value.requestExpiresAt(), value.revision(),
                status, value.protectedOutcome(), message, value.acceptedAt(), value.updatedAt(), expires, value.result().map(CompanionRequestContract.Result::of));
    }

    private static void verify(String key, byte[] payload, byte[] signature)
    {
        try {
            Signature verifier = Signature.getInstance("SHA256withECDSA");
            verifier.initVerify(CompanionPairingService.publicKey(key));
            verifier.update(DOMAIN);
            verifier.update(payload);
            checkArgument(verifier.verify(signature), "Invalid remote request signature");
        }
        catch (GeneralSecurityException invalid) {
            throw new IllegalArgumentException("Invalid remote request signature");
        }
    }
}
