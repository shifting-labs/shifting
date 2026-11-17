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
package com.bytequay.app.companion;

import com.bytequay.app.activity.AreaProfiles;
import com.bytequay.app.agenda.AgendaService;
import com.bytequay.app.agenda.AgendaView;
import com.bytequay.app.companion.CompanionAssistantContract.Attention;
import com.bytequay.app.companion.CompanionAssistantContract.Today;
import com.bytequay.app.companion.CompanionAssistantContract.TodayItem;
import com.bytequay.app.notices.AppNotice;
import com.bytequay.app.notices.AppNoticeService;
import com.bytequay.core.domain.AgendaTarget;
import com.bytequay.core.domain.AssistantReport;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

import static com.bytequay.app.companion.CompanionReadBounds.fits;
import static com.bytequay.app.companion.CompanionReadBounds.identity;
import static com.bytequay.app.companion.CompanionReadBounds.text;
import static java.util.Objects.requireNonNull;

/** Reads the same stored agenda and current notices as the Mac; showing a card performs no action. */
@Service
public class CompanionAssistantReader
{
    private final AgendaService agenda;
    private final AreaProfiles areas;
    private final AppNoticeService notices;
    private final CompanionAssistantReferences references;
    private final ObjectMapper mapper;
    private final Clock clock;

    public CompanionAssistantReader(AgendaService agenda, AreaProfiles areas, AppNoticeService notices, CompanionAssistantReferences references, ObjectMapper mapper,
            Clock clock)
    {
        this.agenda = requireNonNull(agenda, "agenda is null");
        this.areas = requireNonNull(areas, "areas is null");
        this.notices = requireNonNull(notices, "notices is null");
        this.references = requireNonNull(references, "references is null");
        this.mapper = requireNonNull(mapper, "mapper is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    public Today today()
    {
        AgendaView source = agenda.today(Optional.empty());
        long now = clock.millis();
        List<TodayItem> items = new ArrayList<>();
        List<Attention> attention = new ArrayList<>();
        boolean truncated = source.items().size() > 20;
        for (AgendaView.Item item : source.items().stream().limit(20).toList()) {
            if (!identity(item.ref())) {
                truncated = true;
                continue;
            }
            String title = text(item.title(), 2000);
            String action = text(item.action(), 256);
            String reason = text(item.why(), 2000);
            Optional<String> doneText = item.doneText().map(value -> text(value, 2000));
            boolean shortened = !title.equals(item.title()) || !action.equals(item.action()) || !reason.equals(item.why()) || !doneText.equals(item.doneText());
            var reference = references.resolve(item.target());
            shortened |= reference.map(CompanionAssistantReferences.Resolved::truncated).orElse(false);
            truncated |= shortened;
            // The phone knows a pick as open, done or set aside; tomorrow and "less like this" both set it aside.
            String status = item.status().equals("open") || item.status().equals("done") ? item.status() : "dismissed";
            items.add(new TodayItem(item.ref(), title, action, reason, status, doneText, reference.map(CompanionAssistantReferences.Resolved::reference), shortened));
        }
        // Results as the Mac shows them, with the Assistant's read; a finish that asks nothing and needs nothing stays off the phone too.
        List<AppNotice> current = notices.taskAlerts().stream().filter(notice -> notice.kind() != AppNotice.Kind.TURN_FINISHED || AppNoticeService.reaches(notice))
                .filter(notice -> notice.expiresAt().filter(expiry -> expiry.toEpochMilli() <= now).isEmpty())
                .sorted(Comparator.comparing((AppNotice notice) -> notice.delivery() != AssistantReport.Delivery.INTERRUPT)
                        .thenComparing(AppNotice::occurredAt, Comparator.reverseOrder()))
                .toList();
        truncated |= current.size() > 20;
        for (AppNotice notice : current.stream().limit(20).toList()) {
            if (!identity(notice.id())) {
                truncated = true;
                continue;
            }
            String title = text(notice.title(), 2000);
            String message = text(notice.message(), 4000);
            boolean shortened = !title.equals(notice.title()) || !message.equals(notice.message());
            truncated |= shortened;
            String state = notice.report().map(report -> report.state().name()).orElseGet(() -> AppNotice.state(notice.kind()).name());
            AgendaTarget target = notice.workItemId().filter(ignored -> state.equals("PROPOSAL"))
                    .map(id -> AgendaTarget.of(AgendaTarget.Kind.WORK, notice.workspaceId(), id))
                    .orElseGet(() -> AgendaTarget.of(AgendaTarget.Kind.TASK, notice.workspaceId(), notice.taskId()));
            var reference = references.resolve(target);
            shortened |= reference.map(CompanionAssistantReferences.Resolved::truncated).orElse(false);
            truncated |= shortened;
            attention.add(new Attention(notice.id(), title, message, state, notice.occurredAt().toEpochMilli(), notice.expiresAt().map(Instant::toEpochMilli),
                    reference.map(CompanionAssistantReferences.Resolved::reference), shortened));
        }
        Optional<String> lately = areas.current().summary();
        Optional<String> summary = lately.map(value -> text(value, 8192));
        truncated |= !summary.equals(lately);
        while (true) {
            Today result = new Today(1, now, source.day(), "READY", true, Optional.of(source.generatedAt().toEpochMilli()), summary, Optional.empty(),
                    items, attention, truncated);
            if (fits(mapper, result)) {
                return result;
            }
            truncated = true;
            if (!items.isEmpty()) {
                items.removeLast();
            }
            else if (!attention.isEmpty()) {
                attention.removeLast();
            }
            else {
                throw new IllegalStateException("Assistant summary exceeded its display budget");
            }
        }
    }
}
