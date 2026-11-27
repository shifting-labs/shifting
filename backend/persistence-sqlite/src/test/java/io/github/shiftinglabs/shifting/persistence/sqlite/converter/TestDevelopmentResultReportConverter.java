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
package io.github.shiftinglabs.shifting.persistence.sqlite.converter;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.agent.spi.DevelopmentLearningCommit;
import io.github.shiftinglabs.shifting.agent.spi.DevelopmentLearningSummary;
import io.github.shiftinglabs.shifting.agent.spi.DevelopmentQuestion;
import io.github.shiftinglabs.shifting.agent.spi.DevelopmentResultReport;
import io.github.shiftinglabs.shifting.agent.spi.ReviewThreadReply;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TestDevelopmentResultReportConverter
{
    private final DevelopmentResultReportConverter converter = new DevelopmentResultReportConverter();

    @Test
    void retainsLearningSummaryAndAcceptsReadinessWithoutOne()
    {
        DevelopmentLearningSummary summary = new DevelopmentLearningSummary("Explain the change",
                ImmutableList.of(new DevelopmentLearningCommit("a".repeat(40), "Commit title", "What the commit does")),
                Optional.empty(), "Read the tests; execution was unavailable", ImmutableList.of("No local test results"));
        DevelopmentResultReport report = new DevelopmentResultReport(true, Optional.empty(), Optional.of(summary));
        assertThat(converter.convertToEntityAttribute(converter.convertToDatabaseColumn(report))).isEqualTo(report);
        DevelopmentResultReport replied = new DevelopmentResultReport(true, Optional.empty(), Optional.empty(),
                ImmutableList.of(new ReviewThreadReply(11, "Renamed it.", true), new ReviewThreadReply(21, "The order is part of the API.", false)));
        assertThat(converter.convertToEntityAttribute(converter.convertToDatabaseColumn(replied))).isEqualTo(replied);
        DevelopmentResultReport asked = new DevelopmentResultReport(false, Optional.of("Two callers still read the old setting name."), Optional.empty(), ImmutableList.of(),
                Optional.of(new DevelopmentQuestion("Keep the old setting name?", ImmutableList.of("Keep it", "Remove it"))));
        assertThat(converter.convertToEntityAttribute(converter.convertToDatabaseColumn(asked))).isEqualTo(asked);
        assertThat(converter.convertToEntityAttribute("{\"readyForDelivery\":false,\"message\":\"Waiting for a choice\"}"))
                .isEqualTo(new DevelopmentResultReport(false, Optional.of("Waiting for a choice")));
        assertThat(converter.convertToEntityAttribute("{\"readyForDelivery\":true}"))
                .isEqualTo(new DevelopmentResultReport(true, Optional.empty()));
        assertThatThrownBy(() -> converter.convertToEntityAttribute("{\"message\":\"No readiness\"}"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> converter.convertToEntityAttribute("{\"readyForDelivery\":null}"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
