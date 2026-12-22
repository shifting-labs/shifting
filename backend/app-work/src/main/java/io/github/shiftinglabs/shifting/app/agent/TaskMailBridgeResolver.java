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
package io.github.shiftinglabs.shifting.app.agent;

import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.agent.spi.BridgeResolver;
import io.github.shiftinglabs.shifting.agent.spi.TaskMailBridge;
import io.github.shiftinglabs.shifting.agent.spi.TaskPublicationBridge.Prepared;
import io.github.shiftinglabs.shifting.integration.google.GoogleAccount;
import io.github.shiftinglabs.shifting.integration.google.GoogleMailbox;
import io.github.shiftinglabs.shifting.integration.google.GoogleOutgoingMail;
import io.github.shiftinglabs.shifting.integration.google.GoogleWorkspace;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.base.Preconditions.checkState;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Objects.requireNonNull;
import static java.util.stream.Collectors.joining;

/** Sends a task's email from the user's connected Google account, once they allowed the exact message on its card. */
@Component
public class TaskMailBridgeResolver
        implements BridgeResolver<TaskMailBridge>
{
    private final ObjectProvider<TaskPublicationService> publications;
    private final AgentTurnStore turns;
    private final GoogleWorkspace google;
    private final GoogleMailbox mailbox;

    public TaskMailBridgeResolver(ObjectProvider<TaskPublicationService> publications, AgentTurnStore turns, GoogleWorkspace google, GoogleMailbox mailbox)
    {
        this.publications = requireNonNull(publications, "publications is null");
        this.turns = requireNonNull(turns, "turns is null");
        this.google = requireNonNull(google, "google is null");
        this.mailbox = requireNonNull(mailbox, "mailbox is null");
    }

    @Override
    public Optional<TaskMailBridge> resolve(String taskId)
    {
        TaskId id = TaskId.valueOf(taskId);
        if (google.status().accounts().isEmpty()) {
            return Optional.empty();
        }
        return publications.getObject().offered(id).flatMap(_ -> turns.findActive(id)).filter(TaskTurnWords::attended)
                .map(turn -> new TaskMailBridge(mail -> prepare(id, turn.id(), mail)));
    }

    private Prepared prepare(TaskId task, TurnId turn, TaskMailBridge.Mail mail)
    {
        publications.getObject().requireTask(task, turn);
        GoogleAccount account = sender(mail.from());
        GoogleOutgoingMail outgoing = new GoogleOutgoingMail(mail.to(), mail.cc(), mail.subject(), mail.body(), Optional.empty(), Optional.empty());
        outgoing.check();
        String preview = "From: " + account.email() + "\nTo: " + String.join(", ", outgoing.to())
                + (outgoing.cc().isEmpty() ? "" : "\nCc: " + String.join(", ", outgoing.cc()))
                + "\nSubject: " + outgoing.subject() + "\n\n" + outgoing.body();
        // Never authorized by the user's words: they asked before this text existed, and a sent email can't be taken back.
        return new Prepared(preview, () -> {
            publications.getObject().requireTask(task, turn);
            GoogleAccount current = sender(Optional.of(account.email()));
            checkState(current.profile().equals(account.profile()) && current.accountId().equals(account.accountId()), "The Google account changed. Nothing was sent.");
            mailbox.send(account.profile(), outgoing);
            return "Sent from " + account.email() + " to " + String.join(", ", outgoing.to()) + ".";
        }, Optional.empty());
    }

    private GoogleAccount sender(Optional<String> from)
    {
        List<GoogleAccount> accounts = google.status().accounts();
        List<GoogleAccount> matching = accounts.stream().filter(account -> from.stream().allMatch(account.email()::equalsIgnoreCase)).collect(toImmutableList());
        checkArgument(matching.size() == 1, "Give from as one of the connected Google accounts: %s",
                accounts.stream().map(GoogleAccount::email).collect(joining(", ")));
        GoogleAccount account = matching.getFirst();
        checkState(account.state() == GoogleAccount.State.READY, "%s needs the user to reconnect it in Settings → Integrations → Google Workspace.", account.email());
        return account;
    }
}
