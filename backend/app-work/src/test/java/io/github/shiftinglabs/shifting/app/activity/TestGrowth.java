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
package io.github.shiftinglabs.shifting.app.activity;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.core.domain.AgendaItem;
import io.github.shiftinglabs.shifting.core.domain.Gain;
import io.github.shiftinglabs.shifting.core.domain.GainRecord;
import io.github.shiftinglabs.shifting.core.store.GainStore;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TestGrowth
{
    private static final Instant START = Instant.parse("2026-09-01T09:00:00Z");
    private static final String STORAGE = "owner/repo:plugin/storage";

    @Test
    void masteryNeverFadesAndMilestonesMarkFirstsAndRoundNumbers()
    {
        // An agent let go on is unblocked too, but the 10th counts people's changes only.
        List<GainRecord> unblocked = ImmutableList.<GainRecord>builder()
                .addAll(IntStream.rangeClosed(1, 9).mapToObj(day -> record("owner/repo:plugin/catalog", Gain.Kind.UNBLOCKED, "owner/repo#" + (100 + day), 2, day)).iterator())
                .add(record("owner/repo:plugin/catalog", Gain.Kind.UNBLOCKED, "task:7f3c", 1, 10))
                .add(record("owner/repo:plugin/catalog", Gain.Kind.UNBLOCKED, "owner/repo#110", 1, 11))
                .build();
        List<GainRecord> records = ImmutableList.<GainRecord>builder()
                .add(record("owner/repo:plugin/storage", Gain.Kind.LEARNED, "memory:m1", 1, 0))
                .add(record("owner/repo:plugin/storage", Gain.Kind.SHIPPED, "owner/repo#12", 7, 40))
                .add(record("owner/repo:plugin/storage", Gain.Kind.SHIPPED, "owner/repo#13", 3, 41))
                .addAll(unblocked)
                .build();

        List<AreaGrowth> areas = Growth.grow(records, START.plus(Duration.ofDays(60)));

        AreaGrowth catalog = areas.getFirst();
        assertThat(catalog.area()).isEqualTo("owner/repo:plugin/catalog");
        assertThat(catalog.mastery()).isEqualTo(20);
        assertThat(catalog.level()).isEqualTo(AreaGrowth.Level.CONTRIBUTOR);
        assertThat(catalog.counts()).containsExactly(entry(Gain.Kind.UNBLOCKED, 11));
        assertThat(catalog.milestones()).extracting(AreaGrowth.Milestone::kind, AreaGrowth.Milestone::subject)
                .containsExactly(tuple("first-gain", "owner/repo#101"), tuple("contributor", "owner/repo#105"),
                        tuple("unblocked-10", "owner/repo#110"));

        // The first merged change in an area counts two more: 1 + (7 + 2) + 3; at 9 it keeps its story.
        AreaGrowth storage = areas.get(1);
        assertThat(storage.mastery()).isEqualTo(13);
        assertThat(storage.milestones()).extracting(AreaGrowth.Milestone::kind).containsExactly("first-gain", "first-merge", "contributor", "story");
        assertThat(storage.first()).isEqualTo(START);
        assertThat(storage.last()).isEqualTo(START.plus(Duration.ofDays(41)));
        assertThat(storage.months()).containsExactly(entry(month(START), 1), entry(month(START.plus(Duration.ofDays(40))), 12));
    }

    @Test
    void aLevelNamesTheTotalAndGoToAlsoOthersAsking()
    {
        assertThat(Growth.level(9, 0)).isEqualTo(AreaGrowth.Level.NEW);
        assertThat(Growth.level(Growth.CONTRIBUTOR, 0)).isEqualTo(AreaGrowth.Level.CONTRIBUTOR);
        assertThat(Growth.level(Growth.REGULAR, 0)).isEqualTo(AreaGrowth.Level.REGULAR);
        assertThat(Growth.level(Growth.GO_TO, Growth.GO_TO_ASKERS - 1)).isEqualTo(AreaGrowth.Level.REGULAR);
        assertThat(Growth.level(Growth.GO_TO, Growth.GO_TO_ASKERS)).isEqualTo(AreaGrowth.Level.GO_TO);
    }

    @Test
    void goToNeedsThreePeopleAskingInNinetyDaysAndIsAMilestoneOnce()
    {
        // Fifteen changes of effort 8 and the first merge's 2: mastery 122.
        List<GainRecord> records = ImmutableList.<GainRecord>builder()
                .addAll(IntStream.rangeClosed(1, 15).mapToObj(day -> record(STORAGE, Gain.Kind.SHIPPED, "owner/repo#" + day, 8, day)).collect(toImmutableList()))
                .add(ask("owner/repo#40", Optional.of("riley"), 20))
                .add(ask("owner/repo#41", Optional.of("Riley"), 21))
                .add(ask("owner/repo#42", Optional.of("sam"), 22))
                .add(ask("owner/repo#43", Optional.empty(), 23))
                .add(ask("owner/repo#44", Optional.of("kai"), 30))
                .build();

        AreaGrowth two = Growth.grow(records.subList(0, records.size() - 1), START.plus(Duration.ofDays(29))).getFirst();
        assertThat(two.mastery()).isEqualTo(122);
        assertThat(two.askers()).isEqualTo(2);
        assertThat(two.level()).isEqualTo(AreaGrowth.Level.REGULAR);

        AreaGrowth three = Growth.grow(records, START.plus(Duration.ofDays(30))).getFirst();
        assertThat(three.askers()).isEqualTo(3);
        assertThat(three.level()).isEqualTo(AreaGrowth.Level.GO_TO);
        assertThat(three.milestones()).extracting(AreaGrowth.Milestone::kind, AreaGrowth.Milestone::subject).contains(tuple("go-to", "owner/repo#44"));

        // Once the first asks are over 90 days old it lapses; asked again, it is Go-to without a second milestone.
        assertThat(Growth.grow(records, START.plus(Duration.ofDays(115))).getFirst().level()).isEqualTo(AreaGrowth.Level.REGULAR);
        List<GainRecord> again = ImmutableList.<GainRecord>builder().addAll(records)
                .add(ask("owner/repo#45", Optional.of("riley"), 116))
                .add(ask("owner/repo#46", Optional.of("sam"), 117))
                .build();
        AreaGrowth back = Growth.grow(again, START.plus(Duration.ofDays(117))).getFirst();
        assertThat(back.level()).isEqualTo(AreaGrowth.Level.GO_TO);
        assertThat(back.milestones()).extracting(AreaGrowth.Milestone::kind).containsOnlyOnce("go-to");
    }

    @Test
    void theUsualSizeIsTheMedianOfWhatTheUserFinishedThereInNinetyDays()
    {
        List<GainRecord> records = ImmutableList.of(
                sized(Gain.Kind.SHIPPED, "owner/repo#70", 5000, -40),
                sized(Gain.Kind.SHIPPED, "owner/repo#71", 40, 10),
                sized(Gain.Kind.UNBLOCKED, "owner/repo#72", 2000, 20),
                sized(Gain.Kind.SHIPPED, "owner/repo#73", 120, 30),
                sized(Gain.Kind.UNBLOCKED, "owner/repo#74", 640, 40),
                sized(Gain.Kind.SHIPPED, "owner/repo#75", 200, 50));

        // 40, 120, 200, 640 and 2,000 lines: 200 is M. The 5,000-line change is over 90 days old by then.
        assertThat(Growth.grow(records, START.plus(Duration.ofDays(60))).getFirst().usualSize()).contains(AgendaItem.Size.M);
        assertThat(Growth.grow(records.subList(0, 1), START.plus(Duration.ofDays(60))).getFirst().usualSize()).isEmpty();
    }

    private static GainRecord sized(Gain.Kind kind, String subject, int lines, int day)
    {
        return new GainRecord(STORAGE, new Gain(kind, START.plus(Duration.ofDays(day)), subject, "Title", Optional.of("owner/repo"), 3,
                Optional.of(new Gain.Facts(lines, 2, 1, 0)), Optional.empty()));
    }

    @Test
    void anAskMarksItsAreaWithoutEffortAndALargeChangeKeepsItsStory()
    {
        AreaGrowth storage = Growth.grow(ImmutableList.of(
                ask("owner/repo#47", Optional.empty(), 0),
                ask("owner/repo#48", Optional.of("riley"), 0),
                ask("owner/repo#49", Optional.of("sam"), 1),
                record("owner/repo:plugin/storage", Gain.Kind.SHIPPED, "owner/repo#12", 7, 2)), START.plus(Duration.ofDays(2))).getFirst();

        // The change's 7 and the first merge's 2; asks earn nothing, a bot's is no one asking, and only the first person's is a milestone.
        assertThat(storage.mastery()).isEqualTo(9);
        assertThat(storage.first()).isEqualTo(START);
        assertThat(storage.milestones()).extracting(AreaGrowth.Milestone::kind, AreaGrowth.Milestone::subject).containsExactly(
                tuple("asked", "owner/repo#48"), tuple("first-gain", "owner/repo#12"), tuple("first-merge", "owner/repo#12"), tuple("story", "owner/repo#12"));
    }

    @Test
    void eachAreasFirstMergeCarriesItsBonusForEveryReader()
    {
        List<GainRecord> sized = Growth.withFirstMerges(ImmutableList.of(
                record("owner/repo:plugin/storage", Gain.Kind.UNBLOCKED, "owner/repo#10", 2, 0),
                record("owner/repo:plugin/storage", Gain.Kind.SHIPPED, "owner/repo#12", 7, 1),
                record("owner/repo:plugin/storage", Gain.Kind.SHIPPED, "owner/repo#13", 3, 2),
                record("owner/repo:plugin/catalog", Gain.Kind.SHIPPED, "owner/repo#14", 1, 3)));

        // Recaps, stories and lesson drafts read these, so a first merge shows the effort its done card showed.
        assertThat(sized).extracting(record -> record.gain().subject(), record -> record.gain().effort()).containsExactly(
                tuple("owner/repo#10", 2), tuple("owner/repo#12", 9), tuple("owner/repo#13", 3), tuple("owner/repo#14", 3));
    }

    @Test
    void countsWhoseChangesTheUsersReviewsUnblockedInNinetyDays()
    {
        List<GainRecord> records = ImmutableList.of(
                review("owner/repo#60", "sam", -40),
                review("owner/repo#61", "riley", 50),
                review("owner/repo#62", "Riley", 55),
                ask("owner/repo#63", Optional.of("kai"), 56),
                review("owner/repo#64", "riley", 58));
        GainStore store = mock(GainStore.class);
        when(store.all()).thenReturn(records);

        // sam's review is over 90 days old by then, and an ask is no review.
        assertThat(new Growth(store, Clock.fixed(START, ZoneOffset.UTC)).reviewed(START.plus(Duration.ofDays(60)))).containsExactly(entry("riley", 3));
    }

    private static GainRecord review(String subject, String from, int day)
    {
        return new GainRecord(STORAGE, new Gain(Gain.Kind.UNBLOCKED, START.plus(Duration.ofDays(day)), subject, "Title", Optional.of("owner/repo"), 2, Optional.empty(),
                Optional.of(from)));
    }

    private static GainRecord ask(String subject, Optional<String> from, int day)
    {
        return new GainRecord(STORAGE, new Gain(Gain.Kind.ASKED, START.plus(Duration.ofDays(day)), subject, "Title", Optional.of("owner/repo"), 1, Optional.empty(), from));
    }

    private static GainRecord record(String area, Gain.Kind kind, String subject, int effort, int day)
    {
        return new GainRecord(area, new Gain(kind, START.plus(Duration.ofDays(day)), subject, "Title", Optional.of("owner/repo"), effort, Optional.empty(), Optional.empty()));
    }

    private static String month(Instant at)
    {
        return YearMonth.from(at.atZone(ZoneId.systemDefault())).toString();
    }
}
