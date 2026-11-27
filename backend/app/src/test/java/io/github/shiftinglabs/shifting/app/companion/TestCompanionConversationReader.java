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

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.app.assistant.AssistantService;
import io.github.shiftinglabs.shifting.core.domain.AssistantConversation;
import io.github.shiftinglabs.shifting.core.domain.AssistantDraft;
import io.github.shiftinglabs.shifting.core.domain.AssistantItem;
import io.github.shiftinglabs.shifting.core.store.AssistantItems;
import io.github.shiftinglabs.shifting.core.store.AssistantStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.IntStream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TestCompanionConversationReader
{
    private static final String ID = "d8d2cb88-1636-48bd-8221-e45d0d3fdf9e";
    private static final Instant NOW = Instant.ofEpochSecond(1_800_000_000);
    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();
    private final AssistantStore store = mock(AssistantStore.class);
    private final AssistantService assistant = mock(AssistantService.class);
    private final CompanionConversationReader reader = new CompanionConversationReader(store, assistant, mock(CompanionNavigationReader.class),
            new CompanionAssistantPresentation(assistant, mock(CompanionAssistantReferences.class)), MAPPER,
            Clock.fixed(NOW, ZoneOffset.UTC));

    @ParameterizedTest
    @ValueSource(longs = {-1, 0, 1})
    void inactivityDeadlineIsExactButPendingInputKeepsItsContext(long millisecondsUntilExpiry)
    {
        var conversation = AssistantConversation.start(ID, "Conversation", NOW.minus(Duration.ofDays(7)).plusMillis(millisecondsUntilExpiry));
        when(store.find(ID)).thenReturn(Optional.of(conversation));
        when(store.recentConversations(NOW.minus(Duration.ofDays(7)), 51)).thenReturn(ImmutableList.of(conversation));
        when(store.latestItems(ID, 1)).thenReturn(new AssistantItems(ImmutableList.of(), false));
        assertThat(reader.conversations().conversations()).hasSize(millisecondsUntilExpiry > 0 ? 1 : 0);
        if (millisecondsUntilExpiry > 0) {
            assertThat(reader.messages(ID, 1).conversation().expiresAt()).isEqualTo(NOW.toEpochMilli() + millisecondsUntilExpiry);
        }
        else {
            assertThatThrownBy(() -> reader.messages(ID, 1)).isInstanceOf(CompanionReadUnavailable.class);
        }
        when(store.hasPendingItems(ID)).thenReturn(true);
        assertThat(reader.messages(ID, 1).conversation().expiresAt()).isEqualTo(NOW.plus(Duration.ofDays(1)).toEpochMilli());
        assertThat(reader.conversations().conversations()).hasSize(1);
    }

    @Test
    void latestMessagesKeepRunningIdentityButNeverReadWholeHistoryOrServePrivateState()
            throws Exception
    {
        when(store.find(ID)).thenReturn(Optional.of(AssistantConversation.start(ID, "Conversation", NOW)));
        when(assistant.runningReplyId(ID)).thenReturn(Optional.of("running-user-message"));
        AssistantItem user = AssistantItem.user(ID, NOW, "Please investigate", ImmutableList.of("private-visible-reference"), Optional.empty(), "private-delivery-key");
        AssistantItem reply = AssistantItem.reply(ID, NOW.plusSeconds(1), "The latest result", ImmutableMap.of());
        when(store.latestItems(ID, 2)).thenReturn(new AssistantItems(ImmutableList.of(user, reply), true));

        var result = reader.messages(ID, 2);
        assertThat(result.messages()).extracting(CompanionReadContract.Message::text).containsExactly("Please investigate", "The latest result");
        assertThat(result.conversation().runningReplyId()).contains("running-user-message");
        assertThat(result.truncated()).isTrue();
        assertThat(MAPPER.writeValueAsString(result)).doesNotContain("private-visible-reference", "private-delivery-key", "session", "targets", "reportCursor");
        verify(store, never()).items(ID);
    }

    @Test
    void keepsNewestMessagesWhenActualJsonEscapingReachesTheBudget()
            throws Exception
    {
        when(store.find(ID)).thenReturn(Optional.of(AssistantConversation.start(ID, "Conversation", NOW)));
        when(store.latestItems(ID, 50)).thenReturn(new AssistantItems(IntStream.range(0, 50)
                .mapToObj(index -> AssistantItem.reply(ID, NOW.plusSeconds(index), "\u0001".repeat(20_000), ImmutableMap.of())).collect(toImmutableList()), false));
        var result = reader.messages(ID, 50);
        assertThat(MAPPER.writeValueAsBytes(result).length).isLessThanOrEqualTo(128 * 1024);
        assertThat(result.messages()).hasSizeLessThan(50).last().satisfies(message -> {
            assertThat(message.at()).isEqualTo(NOW.plusSeconds(49).toEpochMilli());
            assertThat(message.truncated()).isTrue();
        });
        assertThat(result.truncated()).isTrue();
    }

    @Test
    void oversizedStructuredProposalKeepsTheNewestMessageWithOmissionsDisclosed()
            throws Exception
    {
        when(store.find(ID)).thenReturn(Optional.of(AssistantConversation.start(ID, "Conversation", NOW)));
        AssistantItem draft = AssistantItem.draft(ID, NOW, "\u0001".repeat(20000),
                new AssistantDraft("workspace", "example/project", "\u0001".repeat(9000), "work"));
        when(store.latestItems(ID, 1)).thenReturn(new AssistantItems(ImmutableList.of(draft), false));
        var result = reader.messages(ID, 1);
        assertThat(result.messages()).singleElement().satisfies(message -> {
            assertThat(message.truncated()).isTrue();
            assertThat(message.proposal()).isPresent();
            assertThat(message.proposal().orElseThrow().body()).hasSize(8192);
        });
        assertThat(MAPPER.writeValueAsBytes(result).length).isLessThanOrEqualTo(128 * 1024);
    }

    @Test
    void oldInactiveMessagesAreUnavailableButQueuedOrRunningReplyRemainsVisible()
    {
        when(store.find(ID)).thenReturn(Optional.of(AssistantConversation.start(ID, "Old conversation", NOW.minus(Duration.ofDays(8)))));
        assertThatThrownBy(() -> reader.messages(ID, 2)).isInstanceOf(CompanionReadUnavailable.class);
        verify(store, never()).latestItems(ID, 2);
        when(store.hasPendingItems(ID)).thenReturn(true);
        when(store.latestItems(ID, 2)).thenReturn(new AssistantItems(ImmutableList.of(), false));
        assertThat(reader.messages(ID, 2).conversation().id()).isEqualTo(ID);
    }

    @Test
    void conversationIndexIsLimitedWithoutLoadingMessages()
    {
        when(store.recentConversations(NOW.minus(Duration.ofDays(7)), 51)).thenReturn(IntStream.range(0, 51)
                .mapToObj(index -> AssistantConversation.start(UUID.randomUUID().toString(), "Conversation " + index, NOW)).collect(toImmutableList()));
        var result = reader.conversations();
        assertThat(result.conversations()).hasSize(50);
        assertThat(result.truncated()).isTrue();
        verify(store).recentConversations(NOW.minus(Duration.ofDays(7)), 51);
    }
}
