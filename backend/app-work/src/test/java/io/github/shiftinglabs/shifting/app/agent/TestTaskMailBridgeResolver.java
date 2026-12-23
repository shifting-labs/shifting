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

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskDefaults;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.AgentTurnSettings;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TaskWorktree;
import io.github.shiftinglabs.shifting.agent.core.TitleSource;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.agent.spi.TaskMailBridge.Mail;
import io.github.shiftinglabs.shifting.agent.spi.TaskPublicationBridge.Prepared;
import io.github.shiftinglabs.shifting.integration.google.GoogleAccount;
import io.github.shiftinglabs.shifting.integration.google.GoogleMailbox;
import io.github.shiftinglabs.shifting.integration.google.GoogleOutgoingMail;
import io.github.shiftinglabs.shifting.integration.google.GoogleStatus;
import io.github.shiftinglabs.shifting.integration.google.GoogleWorkspace;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.nio.file.Path;
import java.time.Duration;
import java.util.Optional;

import static io.github.shiftinglabs.shifting.agent.core.AgentTaskFixtures.created;
import static java.time.Instant.EPOCH;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class TestTaskMailBridgeResolver
{
    private static final AgentTurnSettings SETTINGS = new AgentTurnSettings(Optional.of("model"), Optional.empty(), AgentPermissionPolicy.AUTO,
            Duration.ofMinutes(10), ImmutableList.of(), Optional.empty(), Optional.empty());
    private static final GoogleAccount HOME = account("p1", "riley@example.com", GoogleAccount.State.READY);
    private static final GoogleAccount WORK = account("p2", "riley@example.org", GoogleAccount.State.READY);
    private final TaskId id = TaskId.random();
    private final AgentTask task = created(id, true, "Fix statistics", TitleSource.USER, AgentLaneId.CODEX_CLI,
            new TaskWorktree(id, "workspace", new RepositoryIdentity("owner", "repo"), Path.of("/tmp", id.toString()), "shifting/task/" + id, "a".repeat(40)),
            AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO), EPOCH);
    private final AgentTurn turn = AgentTurn.accepted(TurnId.random(), id, "second", SETTINGS, EPOCH);
    private final ObjectProvider<TaskPublicationService> provider = mock();
    private final TaskPublicationService publications = mock(TaskPublicationService.class);
    private final AgentTurnStore turns = mock(AgentTurnStore.class);
    private final GoogleWorkspace google = mock(GoogleWorkspace.class);
    private final GoogleMailbox mailbox = mock(GoogleMailbox.class);
    private final TaskMailBridgeResolver resolver = new TaskMailBridgeResolver(provider, turns, google, mailbox);

    @BeforeEach
    void setUp()
    {
        when(provider.getObject()).thenReturn(publications);
        when(publications.offered(id)).thenReturn(Optional.of(task));
        when(publications.requireTask(id, turn.id())).thenReturn(task);
        when(turns.findActive(id)).thenReturn(Optional.of(turn));
        accounts(HOME);
    }

    @Test
    void theCardShowsTheWholeEmailAndOnlyAllowingItSends()
    {
        Prepared prepared = prepare(new Mail(Optional.empty(), ImmutableList.of("dev@lists.example.org"), ImmutableList.of("sam@example.com"),
                "[DISCUSS] Statistics", "Hi all,\n\nReason: a question."));
        assertThat(prepared.description()).isEqualTo("""
                From: riley@example.com
                To: dev@lists.example.org
                Cc: sam@example.com
                Subject: [DISCUSS] Statistics

                Hi all,

                Reason: a question.""");
        assertThat(prepared.authorization()).isEmpty();
        verifyNoInteractions(mailbox);

        assertThat(prepared.execute().get()).isEqualTo("Sent from riley@example.com to dev@lists.example.org.");
        verify(mailbox).send("p1", new GoogleOutgoingMail(ImmutableList.of("dev@lists.example.org"), ImmutableList.of("sam@example.com"), "[DISCUSS] Statistics",
                "Hi all,\n\nReason: a question.", Optional.empty(), Optional.empty()));
        verifyNoMoreInteractions(mailbox);
    }

    @Test
    void offersNothingWithoutAnAccountOrTheUsersOwnTurn()
    {
        accounts();
        assertThat(resolver.resolve(id.toString())).isEmpty();
        accounts(HOME);
        assertThat(resolver.resolve(id.toString())).isPresent();
        when(turns.findActive(id)).thenReturn(Optional.of(turn.requestCancellation(EPOCH)));
        assertThat(resolver.resolve(id.toString())).isEmpty();
        when(turns.findActive(id)).thenReturn(Optional.of(AgentTurn.accepted(TurnId.random(), id, AgentTurn.ASSISTANT_CONTINUATION_PREFIX + "first", SETTINGS, EPOCH)));
        assertThat(resolver.resolve(id.toString())).isEmpty();
    }

    @Test
    void severalAccountsNeedTheSenderNamed()
    {
        accounts(HOME, WORK);
        assertThatThrownBy(() -> prepare(mail(Optional.empty(), "dev@example.net"))).hasMessageContaining("riley@example.com, riley@example.org");
        assertThatThrownBy(() -> prepare(mail(Optional.of("someone@example.net"), "dev@example.net"))).hasMessageContaining("connected Google accounts");
        prepare(mail(Optional.of("Riley@example.org"), "dev@example.net")).execute().get();
        verify(mailbox).send("p2", new GoogleOutgoingMail(ImmutableList.of("dev@example.net"), ImmutableList.of(), "Hello", "Text", Optional.empty(), Optional.empty()));
    }

    @Test
    void refusesBeforeTheCardWhatCouldNotBeSent()
    {
        assertThatThrownBy(() -> prepare(mail(Optional.empty(), "dev"))).hasMessage("dev is not an email address.");
        accounts(account("p1", "riley@example.com", GoogleAccount.State.EXPIRED));
        assertThatThrownBy(() -> prepare(mail(Optional.empty(), "dev@example.net"))).hasMessageContaining("reconnect");
        verifyNoInteractions(mailbox);
    }

    @Test
    void sendsNothingWhenTheTurnOrTheAccountChangedWhileTheCardWaited()
    {
        Prepared prepared = prepare(mail(Optional.empty(), "dev@example.net"));
        accounts(account("p9", "riley@example.com", GoogleAccount.State.READY));
        assertThatThrownBy(() -> prepared.execute().get()).hasMessageContaining("Nothing was sent");
        accounts(HOME);
        when(publications.requireTask(id, turn.id())).thenThrow(new IllegalStateException("The user turn ended"));
        assertThatThrownBy(() -> prepared.execute().get()).hasMessage("The user turn ended");
        verifyNoInteractions(mailbox);
    }

    private Prepared prepare(Mail mail)
    {
        return resolver.resolve(id.toString()).orElseThrow().prepare().apply(mail);
    }

    private static Mail mail(Optional<String> from, String to)
    {
        return new Mail(from, ImmutableList.of(to), ImmutableList.of(), "Hello", "Text");
    }

    private void accounts(GoogleAccount... accounts)
    {
        GoogleStatus.Connector connector = new GoogleStatus.Connector(GoogleStatus.ConnectorState.READY, 0, Optional.empty());
        when(google.status()).thenReturn(new GoogleStatus(connector, ImmutableList.copyOf(accounts), Optional.empty()));
    }

    private static GoogleAccount account(String profile, String email, GoogleAccount.State state)
    {
        return new GoogleAccount(profile, "people/" + profile, email, "Riley", state, Optional.empty());
    }
}
