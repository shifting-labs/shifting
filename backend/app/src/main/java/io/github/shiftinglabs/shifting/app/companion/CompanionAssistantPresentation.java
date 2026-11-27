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

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.app.assistant.AssistantRow;
import io.github.shiftinglabs.shifting.app.assistant.AssistantService;
import io.github.shiftinglabs.shifting.app.companion.CompanionAssistantContract.Proposal;
import io.github.shiftinglabs.shifting.app.companion.CompanionAssistantContract.Reference;
import io.github.shiftinglabs.shifting.app.companion.CompanionAssistantContract.Report;
import io.github.shiftinglabs.shifting.app.companion.CompanionAssistantContract.Result;
import io.github.shiftinglabs.shifting.core.domain.AgendaTarget;
import io.github.shiftinglabs.shifting.core.domain.AssistantItem;
import io.github.shiftinglabs.shifting.core.domain.AssistantReceipt;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static io.github.shiftinglabs.shifting.app.companion.CompanionReadBounds.identity;
import static io.github.shiftinglabs.shifting.app.companion.CompanionReadBounds.text;
import static java.util.Objects.requireNonNull;

/** Stored proposals and outcomes are display data, not another command or approval path. */
@Service
public class CompanionAssistantPresentation
{
    private final AssistantService assistant;
    private final CompanionAssistantReferences references;

    public CompanionAssistantPresentation(AssistantService assistant, CompanionAssistantReferences references)
    {
        this.assistant = requireNonNull(assistant, "assistant is null");
        this.references = requireNonNull(references, "references is null");
    }

    record Display(List<Reference> references, Optional<Proposal> proposal, Optional<Result> result, Optional<Report> report, boolean truncated)
    {
        Display
        {
            references = ImmutableList.copyOf(references);
        }
    }

    Display read(AssistantItem item)
    {
        List<AgendaTarget> targets = new ArrayList<>();
        boolean truncated = false;
        if (item.list().isPresent()) {
            var list = item.list().orElseThrow();
            // Desktop PR list refs have only repo/number, which cannot select an account when repository names collide.
            var scoped = list.refs().stream().filter(ref -> !ref.startsWith("pr:")).limit(10).toList();
            var rows = assistant.displayRows(scoped);
            scoped.stream().map(ref -> Optional.ofNullable(rows.get(ref))).flatMap(Optional::stream).map(AssistantRow::target).forEach(targets::add);
            truncated = list.refs().size() > targets.size();
        }
        item.targets().entrySet().stream().sorted(Map.Entry.comparingByKey()).limit(10).map(Map.Entry::getValue).forEach(targets::add);
        truncated |= item.targets().size() > 10;
        // OPEN already has a recipient-bound navigation result. A generic link must not bypass that check.
        item.receipt().filter(receipt -> receipt.operation() != AssistantReceipt.Operation.OPEN).flatMap(AssistantReceipt::target).ifPresent(targets::add);
        item.report().map(report -> report.target()).ifPresent(targets::add);
        List<Reference> links = new ArrayList<>();
        for (AgendaTarget target : targets.stream().distinct().limit(10).toList()) {
            var reference = references.resolve(target);
            reference.map(CompanionAssistantReferences.Resolved::reference).ifPresent(links::add);
            truncated |= reference.map(CompanionAssistantReferences.Resolved::truncated).orElse(true);
        }
        truncated |= targets.stream().distinct().count() > 10;
        var createdDraft = item.draft().filter(draft -> identity(draft.workspaceId()) && identity(draft.workItemId()))
                .flatMap(draft -> references.resolve(AgendaTarget.of(AgendaTarget.Kind.WORK, draft.workspaceId(), draft.workItemId())));
        truncated |= createdDraft.map(CompanionAssistantReferences.Resolved::truncated).orElse(false);
        if (createdDraft.isPresent() && !links.contains(createdDraft.orElseThrow().reference())) {
            if (links.size() < 10) {
                links.add(createdDraft.orElseThrow().reference());
            }
            else {
                truncated = true;
            }
        }
        Optional<Proposal> proposal = item.draft().filter(draft -> identity(draft.workspaceId()) && identity(draft.workItemId())).map(draft -> {
            String body = text(draft.body(), 8192);
            String repository = text(draft.repository(), 1600);
            return new Proposal("DRAFT", body, Optional.of(repository), Optional.of(draft.workspaceId()), Optional.of(draft.workItemId()),
                    !body.equals(draft.body()) || !repository.equals(draft.repository()));
        });
        if (item.rule().isPresent()) {
            // Rule files may contain executable or local-path configuration; the phone shows the offered reason and leaves editing to the Mac.
            proposal = Optional.of(new Proposal("RULE", "", Optional.empty(), Optional.empty(), Optional.empty(), true));
        }
        Optional<Result> result = item.receipt().map(receipt -> new Result(receipt.operation().name(), receipt.outcome().name(), receipt.detail().map(value -> text(value, 2000))));
        Optional<Report> report = item.report().map(value -> new Report(value.state().name(), value.assessment().map(assessment -> text(assessment, 4000)),
                value.outcome().map(outcome -> text(outcome, 2000)), value.offer().map(Enum::name), value.sourceTurnId().filter(CompanionReadBounds::identity)));
        truncated |= proposal.map(Proposal::truncated).orElse(false) || item.draft().isPresent() && proposal.isEmpty()
                || item.receipt().map(receipt -> !receipt.detail().equals(result.orElseThrow().detail())).orElse(false)
                || item.report().map(value -> !value.assessment().equals(report.orElseThrow().assessment()) || !value.outcome().equals(report.orElseThrow().outcome())
                        || !value.sourceTurnId().equals(report.orElseThrow().sourceTurnId())).orElse(false);
        return new Display(links, proposal, result, report, truncated);
    }
}
