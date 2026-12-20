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
import io.github.shiftinglabs.shifting.app.assistant.AssistantService;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.Conversation;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.Conversations;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.Message;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.Messages;
import io.github.shiftinglabs.shifting.core.domain.AssistantConversation;
import io.github.shiftinglabs.shifting.core.domain.AssistantFile;
import io.github.shiftinglabs.shifting.core.domain.AssistantItem;
import io.github.shiftinglabs.shifting.core.store.AssistantItems;
import io.github.shiftinglabs.shifting.core.store.AssistantStore;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.app.companion.CompanionReadBounds.fits;
import static io.github.shiftinglabs.shifting.app.companion.CompanionReadBounds.identity;
import static io.github.shiftinglabs.shifting.app.companion.CompanionReadBounds.text;
import static java.util.Objects.requireNonNull;
import static java.util.stream.Collectors.joining;

/** Recent bounded display data only: provider sessions, tools, and action authority stay on the Mac. */
@Service
public class CompanionConversationReader
{
    private final AssistantStore store;
    private final AssistantService assistant;
    private final CompanionNavigationReader navigation;
    private final CompanionAssistantPresentation presentation;
    private final ObjectMapper mapper;
    private final Clock clock;

    public CompanionConversationReader(AssistantStore store, AssistantService assistant, CompanionNavigationReader navigation,
            CompanionAssistantPresentation presentation, ObjectMapper mapper, Clock clock)
    {
        this.store = requireNonNull(store, "store is null");
        this.assistant = requireNonNull(assistant, "assistant is null");
        this.navigation = requireNonNull(navigation, "navigation is null");
        this.presentation = requireNonNull(presentation, "presentation is null");
        this.mapper = requireNonNull(mapper, "mapper is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    public Conversations conversations()
    {
        List<AssistantConversation> source = store.recentConversations(clock.instant().minus(Duration.ofDays(7)), 51);
        List<Conversation> selected = new ArrayList<>();
        boolean truncated = source.size() > 50;
        long now = clock.millis();
        for (AssistantConversation conversation : source.stream().limit(50).toList()) {
            Conversation row = conversation(conversation, now);
            if (row.expiresAt() <= now) {
                continue;
            }
            truncated |= !row.title().equals(conversation.title());
            selected.add(row);
            if (!fits(mapper, new Conversations(1, now, selected, false))) {
                selected.removeLast();
                truncated = true;
            }
        }
        return new Conversations(1, now, selected, truncated);
    }

    public Messages messages(String id, int limit)
    {
        checkArgument(identity(id), "Invalid conversation ID");
        checkArgument(limit > 0 && limit <= 50, "Assistant history limit must be between 1 and 50");
        AssistantConversation source = store.find(id)
                .orElseThrow(() -> new CompanionReadUnavailable(HttpStatus.NOT_FOUND, "Assistant conversation was not found"));
        long now = clock.millis();
        Conversation conversation = conversation(source, now);
        if (conversation.expiresAt() <= now) {
            throw new CompanionReadUnavailable(HttpStatus.NOT_FOUND, "This inactive conversation is no longer available on the phone");
        }
        AssistantItems tail = store.latestItems(id, limit);
        List<Message> selected = new ArrayList<>();
        boolean truncated = tail.hasEarlier() || !conversation.title().equals(source.title());
        // Fill newest first, dropping old display text before the current reply when the JSON budget is reached.
        for (AssistantItem item : tail.items().reversed()) {
            if (!identity(item.id())) {
                truncated = true;
                continue;
            }
            var destination = navigation.navigation(item);
            String display = CompanionNavigationReader.mobileOpen(item) ? destination.isPresent()
                    ? item.text().replaceFirst("^Opened ", "Open ") : "This destination is available on the Mac."
                    : item.files().isEmpty() ? item.text() : item.text() + "\n\nAdded " + item.files().stream().map(AssistantFile::title).collect(joining(", "));
            String text = text(display, 16 * 1024);
            var details = presentation.read(item);
            boolean shortened = !text.equals(display) || details.truncated();
            var links = new ArrayList<>(details.references());
            Message message;
            while (true) {
                message = new Message(item.id(), item.kind().name(), text, item.at().toEpochMilli(), shortened, destination,
                        links, details.proposal(), details.result(), details.report());
                if (fits(mapper, new Messages(1, now, conversation, ImmutableList.of(message), false))) {
                    break;
                }
                shortened = true;
                if (!links.isEmpty()) {
                    links.removeLast();
                }
                else {
                    // A large structured proposal must not hide the newest message entirely.
                    checkArgument(!text.isEmpty(), "Assistant display data exceeded its budget");
                    text = text(text, text.getBytes(StandardCharsets.UTF_8).length / 2);
                }
            }
            truncated |= shortened;
            selected.addFirst(message);
            if (!fits(mapper, new Messages(1, now, conversation, selected, false))) {
                selected.removeFirst();
                truncated = true;
            }
        }
        return new Messages(1, now, conversation, selected, truncated);
    }

    private Conversation conversation(AssistantConversation value, long now)
    {
        long expiresAt = store.hasPendingItems(value.id()) ? now + Duration.ofDays(1).toMillis() : value.updatedAt().plus(Duration.ofDays(7)).toEpochMilli();
        return new Conversation(value.id(), text(value.title(), 2000), value.updatedAt().toEpochMilli(), expiresAt, assistant.runningReplyId(value.id()));
    }
}
