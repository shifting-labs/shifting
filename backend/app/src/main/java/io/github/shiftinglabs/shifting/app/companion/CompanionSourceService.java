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

import io.github.shiftinglabs.shifting.app.companion.CompanionSourceContract.Acknowledged;
import io.github.shiftinglabs.shifting.app.companion.CompanionSourceContract.Acknowledgements;
import io.github.shiftinglabs.shifting.app.companion.CompanionSourceContract.Checkpoint;
import io.github.shiftinglabs.shifting.app.companion.CompanionSourceContract.Marker;
import io.github.shiftinglabs.shifting.app.companion.CompanionSourceContract.Reference;
import io.github.shiftinglabs.shifting.app.companion.CompanionSourceContract.Sources;
import io.github.shiftinglabs.shifting.core.store.CompanionSourceStore;
import org.springframework.stereotype.Service;

import java.time.Clock;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Objects.requireNonNull;

@Service
public class CompanionSourceService
{
    private final CompanionPairingService pairing;
    private final CompanionSourceStore sources;
    private final Clock clock;

    public CompanionSourceService(CompanionPairingService pairing, CompanionSourceStore sources, Clock clock)
    {
        this.pairing = requireNonNull(pairing, "pairing is null");
        this.sources = requireNonNull(sources, "sources is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    public Sources current()
    {
        return pairing.publishing(state -> {
            String mac = state.macId().orElseThrow();
            String scope = state.accountScope().orElseThrow();
            sources.prune(clock.millis());
            var pending = sources.awaitingPublication(scope, clock.millis(), 32).stream().map(value -> Marker.from(mac, scope, value)).collect(toImmutableList());
            var checkpoint = sources.checkpoint(scope).map(value -> new Checkpoint(1, mac, scope, value.source(), value.recent().stream()
                    .map(marker -> new Reference(marker.id(), marker.source().revision())).collect(toImmutableList())));
            return new Sources(1, mac, scope, sources.current(), pending, checkpoint);
        });
    }

    public Acknowledged acknowledge(Acknowledgements request)
    {
        return pairing.publishing(state -> {
            checkArgument(state.macId().filter(request.macId()::equals).isPresent() && state.accountScope().filter(request.accountScope()::equals).isPresent(),
                    "Deletion acknowledgement belongs to another Mac or account");
            var publications = request.publications().stream()
                    .map(value -> new CompanionSourceStore.Publication(value.deletionId(), value.revision(), value.issuedAt(), value.expiresAt())).collect(toImmutableList());
            return new Acknowledged(sources.acknowledge(request.accountScope(), publications, clock.millis()));
        });
    }
}
