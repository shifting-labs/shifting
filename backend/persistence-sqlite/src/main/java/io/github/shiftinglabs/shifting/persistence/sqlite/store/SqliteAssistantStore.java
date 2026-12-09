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
package io.github.shiftinglabs.shifting.persistence.sqlite.store;

import io.github.shiftinglabs.shifting.core.domain.AgendaTarget;
import io.github.shiftinglabs.shifting.core.domain.AssistantAction;
import io.github.shiftinglabs.shifting.core.domain.AssistantConversation;
import io.github.shiftinglabs.shifting.core.domain.AssistantFollow;
import io.github.shiftinglabs.shifting.core.domain.AssistantItem;
import io.github.shiftinglabs.shifting.core.domain.AssistantReceipt;
import io.github.shiftinglabs.shifting.core.domain.CompanionSourceDeletion;
import io.github.shiftinglabs.shifting.core.store.AssistantDelivery;
import io.github.shiftinglabs.shifting.core.store.AssistantItems;
import io.github.shiftinglabs.shifting.core.store.AssistantStore;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.AssistantActionEntity;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.AssistantConversationEntity;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.AssistantFollowEntity;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.AssistantItemEntity;
import io.github.shiftinglabs.shifting.persistence.sqlite.repository.AssistantActionJpaRepository;
import io.github.shiftinglabs.shifting.persistence.sqlite.repository.AssistantAssessmentJpaRepository;
import io.github.shiftinglabs.shifting.persistence.sqlite.repository.AssistantConversationJpaRepository;
import io.github.shiftinglabs.shifting.persistence.sqlite.repository.AssistantFollowJpaRepository;
import io.github.shiftinglabs.shifting.persistence.sqlite.repository.AssistantItemJpaRepository;
import io.github.shiftinglabs.shifting.persistence.sqlite.repository.TalkShareJpaRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.stream.Stream;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.persistence.sqlite.entity.AssistantItemEntity.Delivery.QUEUED;
import static io.github.shiftinglabs.shifting.persistence.sqlite.entity.AssistantItemEntity.Delivery.RUNNING;
import static java.util.Comparator.comparing;
import static java.util.Objects.requireNonNull;

@Repository
public class SqliteAssistantStore
        implements AssistantStore
{
    private final AssistantConversationJpaRepository conversations;
    private final AssistantItemJpaRepository items;
    private final AssistantActionJpaRepository actions;
    private final AssistantFollowJpaRepository follows;
    private final AssistantAssessmentJpaRepository assessments;
    private final TalkShareJpaRepository shares;
    private final SqliteCompanionSources sources;

    public SqliteAssistantStore(AssistantConversationJpaRepository conversations, AssistantItemJpaRepository items, AssistantActionJpaRepository actions,
            AssistantFollowJpaRepository follows, AssistantAssessmentJpaRepository assessments, TalkShareJpaRepository shares, SqliteCompanionSources sources)
    {
        this.conversations = requireNonNull(conversations, "conversations is null");
        this.items = requireNonNull(items, "items is null");
        this.actions = requireNonNull(actions, "actions is null");
        this.follows = requireNonNull(follows, "follows is null");
        this.assessments = requireNonNull(assessments, "assessments is null");
        this.shares = requireNonNull(shares, "shares is null");
        this.sources = requireNonNull(sources, "sources is null");
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<AssistantConversation> find(String conversationId)
    {
        return conversations.findById(conversationId).map(AssistantConversationEntity::toDomain);
    }

    @Override
    @Transactional
    public void save(AssistantConversation conversation)
    {
        AssistantConversationEntity entity = conversations.findById(conversation.id()).orElseGet(() -> new AssistantConversationEntity(conversation));
        entity.update(conversation);
        conversations.save(entity);
    }

    @Override
    @Transactional(readOnly = true)
    public List<AssistantConversation> conversations(int limit)
    {
        return conversations.findAllByOrderByUpdatedAtDesc(PageRequest.of(0, limit)).stream().map(AssistantConversationEntity::toDomain).collect(toImmutableList());
    }

    @Override
    @Transactional(readOnly = true)
    public List<AssistantConversation> recentConversations(Instant since, int limit)
    {
        checkArgument(limit > 0 && limit <= 51, "Conversation page limit must be between 1 and 51");
        return conversations.findRecentOrPending(since, PageRequest.of(0, limit)).stream().map(AssistantConversationEntity::toDomain).collect(toImmutableList());
    }

    @Override
    @Transactional(readOnly = true)
    public boolean hasPendingItems(String conversationId)
    {
        return items.existsByConversationIdAndDeliveryIsNotNull(conversationId);
    }

    @Override
    @Transactional(readOnly = true)
    public List<AssistantItem> items(String conversationId)
    {
        return items.findByConversationIdOrderByOrdinalAsc(conversationId).stream().map(AssistantItemEntity::toDomain).collect(toImmutableList());
    }

    @Override
    @Transactional(readOnly = true)
    public AssistantItems latestItems(String conversationId, int limit)
    {
        checkArgument(limit > 0 && limit <= 50, "Assistant history limit must be between 1 and 50");
        List<AssistantItemEntity> latest = items.findByConversationIdOrderByOrdinalDesc(conversationId, PageRequest.of(0, limit + 1));
        return new AssistantItems(latest.subList(0, Math.min(limit, latest.size())).reversed().stream()
                .map(AssistantItemEntity::toDomain).collect(toImmutableList()), latest.size() > limit);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<AssistantDelivery> delivery(String conversationId, String key)
    {
        return items.findDelivery(conversationId, key).map(item -> new AssistantDelivery(item.toDomain(), item.delivery().isPresent()));
    }

    @Override
    @Transactional
    public void add(AssistantItem item)
    {
        // Append and the follow relationship commit together. Publication retries keep the original ordinal.
        if (items.existsById(item.id())) {
            return;
        }
        items.save(new AssistantItemEntity(item, items.countByConversationId(item.conversationId())));
        item.receipt().filter(receipt -> receipt.outcome() == AssistantReceipt.Outcome.DONE
                        && (receipt.operation() == AssistantReceipt.Operation.START_TASK || receipt.operation() == AssistantReceipt.Operation.REPLY_TO_TASK))
                .flatMap(AssistantReceipt::target).filter(target -> target.kind() == AgendaTarget.Kind.TASK).flatMap(AgendaTarget::id)
                .ifPresent(task -> {
                    AssistantFollow follow = new AssistantFollow(item.conversationId(), task, item.at(), 0, item.receipt().flatMap(AssistantReceipt::words).orElse(item.text()));
                    AssistantFollowEntity saved = follows.findById(follow.id()).orElseGet(() -> new AssistantFollowEntity(follow));
                    AssistantFollow previous = saved.toDomain();
                    saved.update(new AssistantFollow(previous.conversationId(), previous.taskId(), previous.since(), previous.afterSequence(),
                            follow.context(), previous.ruleRun()));
                    follows.save(saved);
                });
    }

    @Override
    @Transactional
    public void addCommand(AssistantItem message, AssistantItem receipt)
    {
        checkArgument(message.kind() == AssistantItem.Kind.USER && receipt.kind() == AssistantItem.Kind.RECEIPT, "a command needs its user message and receipt");
        checkArgument(message.conversationId().equals(receipt.conversationId()), "receipt belongs to another conversation");
        checkArgument(!message.id().equals(receipt.id()), "message and receipt must be distinct");
        if (!items.existsById(message.id())) {
            add(message);
            add(receipt);
        }
    }

    @Override
    @Transactional
    public void addAction(AssistantAction action)
    {
        actions.save(new AssistantActionEntity(action));
    }

    @Override
    @Transactional
    public void enqueue(AssistantItem message)
    {
        checkArgument(message.kind() == AssistantItem.Kind.USER, "only a user's message can be queued");
        AssistantItemEntity entity = items.findById(message.id()).orElseGet(() -> new AssistantItemEntity(message, items.countByConversationId(message.conversationId())));
        if (entity.delivery().isEmpty()) {
            entity.delivery(Optional.of(QUEUED));
        }
        items.save(entity);
    }

    @Override
    @Transactional(readOnly = true)
    public List<AssistantItem> queued()
    {
        return items.findByDeliveryOrderByConversationIdAscOrdinalAsc(QUEUED).stream().map(AssistantItemEntity::toDomain).collect(toImmutableList());
    }

    @Override
    @Transactional(readOnly = true)
    public List<AssistantItem> interrupted()
    {
        return items.findByDeliveryOrderByConversationIdAscOrdinalAsc(RUNNING).stream().map(AssistantItemEntity::toDomain).collect(toImmutableList());
    }

    @Override
    @Transactional
    public boolean begin(String itemId)
    {
        Optional<AssistantItemEntity> entity = items.findById(itemId).filter(value -> value.delivery().filter(QUEUED::equals).isPresent());
        entity.ifPresent(value -> value.delivery(Optional.of(RUNNING)));
        return entity.isPresent();
    }

    @Override
    @Transactional
    public void complete(String itemId, AssistantItem outcome)
    {
        items.findById(itemId).filter(value -> value.delivery().filter(RUNNING::equals).isPresent()).ifPresent(value -> {
            checkArgument(value.toDomain().conversationId().equals(outcome.conversationId()), "outcome belongs to another conversation");
            add(outcome);
            value.delivery(Optional.empty());
        });
    }

    @Override
    @Transactional
    public void cancelQueued(String conversationId)
    {
        items.findByConversationIdAndDelivery(conversationId, QUEUED).forEach(value -> value.delivery(Optional.empty()));
    }

    @Override
    @Transactional(readOnly = true)
    public List<AssistantAction> actions(String itemId)
    {
        return actions.findByItemId(itemId).stream().map(AssistantActionEntity::toDomain).sorted(comparing(AssistantAction::at)).collect(toImmutableList());
    }

    @Override
    @Transactional
    public void deleteBefore(Instant updatedBefore, LocalDate actionsBefore)
    {
        delete(updatedBefore, Optional.empty());
        actions.deleteByDayLessThan(actionsBefore.toString());
    }

    @Override
    @Transactional
    public void deleteMatchingBefore(Instant updatedBefore, Predicate<List<AssistantItem>> matching)
    {
        delete(updatedBefore, Optional.of(matching));
    }

    // A conversation a follow, a queued message or an interrupted reply still needs stays.
    private void delete(Instant updatedBefore, Optional<Predicate<List<AssistantItem>>> matching)
    {
        List<String> retained = Stream.concat(follows.findAll().stream().flatMap(entity -> entity.toDomain().conversationId().stream()),
                Stream.concat(queued().stream(), interrupted().stream()).map(AssistantItem::conversationId)).collect(toImmutableList());
        List<AssistantConversationEntity> old = conversations.findByUpdatedAtBefore(updatedBefore).stream()
                .filter(conversation -> !retained.contains(conversation.getId()))
                .filter(conversation -> matching.map(test -> test.test(items(conversation.getId()))).orElse(true)).collect(toImmutableList());
        old.forEach(conversation -> sources.record(CompanionSourceDeletion.Kind.CONVERSATION, conversation.getId(), Optional.empty()));
        List<String> oldIds = old.stream().map(AssistantConversationEntity::getId).collect(toImmutableList());
        items.deleteByConversationIdIn(oldIds);
        assessments.deleteByConversationIdIn(oldIds);
        shares.deleteByTalkIn(oldIds);
        conversations.deleteAll(old);
    }
}
